package com.luogen.filehub.data

import android.content.Context
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * PCM 桥：把系统播放器读不了的「未压缩 PCM 容器」（AIFF / AIFC / CAF lpcm）
 * 无损转成同数据的 WAV（只换头、必要时按样本翻字节序），再交给播放器。
 *
 * 音频内容一个字节都不改，所以不是转码、不损失音质；转出来的文件落在 cache/pcm_bridge，
 * 按「路径 + 大小 + 修改时间」命名，第二次打开直接用缓存。
 */
object PcmBridge {

    private class Spec(
        val channels: Int,
        val bits: Int,
        val rate: Int,
        val frames: Long,
        val dataOffset: Long,
        val dataSize: Long,
        val bigEndian: Boolean,
        val signed8: Boolean
    )

    /** 这个文件是不是「未压缩 PCM 的 AIFF/CAF」，是就能桥接 */
    fun canBridge(f: File): Boolean = specOf(f) != null

    /** 返回可直接播放的文件（原文件，或转换后的 WAV）；不是 PCM 容器就返回 null */
    fun prepare(ctx: Context, f: File): File? {
        val spec = specOf(f) ?: return null
        return try { convert(ctx, f, spec) } catch (_: Throwable) { null }
    }

    private fun specOf(f: File): Spec? = try {
        if (f.length() < 12) null else {
            val head = ByteArray(4)
            RandomAccessFile(f, "r").use { raf ->
                raf.readFully(head)
                when (String(head, Charsets.US_ASCII)) {
                    "FORM" -> parseAiff(raf, f.length())
                    "caff" -> parseCaf(raf, f.length())
                    else -> null
                }
            }
        }
    } catch (_: Throwable) {
        null
    }

    // ---------------- AIFF / AIFC ----------------

    private fun parseAiff(raf: RandomAccessFile, len: Long): Spec? {
        val tag = ByteArray(4)
        raf.readFully(tag)
        val form = String(tag, Charsets.US_ASCII)
        if (form != "AIFF" && form != "AIFC") return null
        var pos = 12L
        var ch = 0
        var bits = 0
        var rate = 0
        var frames = 0L
        var comp = "NONE"
        var ssndData = -1L
        var ssndSize = 0L
        val u32 = ByteArray(4)
        while (pos + 8 <= len) {
            raf.seek(pos)
            raf.readFully(tag)
            raf.readFully(u32)
            val size = u32be(u32).toLong()
            val body = pos + 8
            when (String(tag, Charsets.US_ASCII)) {
                "COMM" -> {
                    val chB = ByteArray(2); raf.readFully(chB); ch = u16be(chB)
                    val frB = ByteArray(4); raf.readFully(frB); frames = u32be(frB).toLong()
                    val bitsB = ByteArray(2); raf.readFully(bitsB); bits = u16be(bitsB)
                    val rateB = ByteArray(10); raf.readFully(rateB); rate = extRate(rateB)
                    if (form == "AIFC") {
                        val cB = ByteArray(4); raf.readFully(cB); comp = String(cB, Charsets.US_ASCII)
                    }
                }
                "SSND" -> {
                    val offB = ByteArray(4); raf.readFully(offB)
                    val off = u32be(offB).toLong()
                    raf.readFully(ByteArray(4)) // blockSize
                    ssndData = body + 8 + off
                    ssndSize = (size - 8 - off).coerceAtLeast(0)
                }
            }
            pos = body + size + (size and 1L)
        }
        if (ch <= 0 || bits <= 0 || rate <= 0 || ssndData < 0 || ssndSize <= 0) return null
        // AIFC 里压缩类型：只接未压缩的，其余（ima4/alaw/ulaw/…)交给上层给提示
        val be = when (comp.uppercase()) {
            "NONE", "TWOS", "" -> true
            "SOWT" -> false
            "RAW " -> false
            else -> return null
        }
        // AIFF 8 位是有符号，WAV 8 位是无符号，需要 +128
        return Spec(ch, bits, rate, frames, ssndData, ssndSize, be, signed8 = bits == 8)
    }

    // ---------------- CAF ----------------

    private fun parseCaf(raf: RandomAccessFile, len: Long): Spec? {
        raf.seek(4)
        raf.readFully(ByteArray(4)) // version+flags
        var pos = 8L
        var ch = 0
        var bits = 0
        var rate = 0
        var bigEndian = false
        var isFloat = false
        var dataOff = -1L
        var dataSize = 0L
        val tag = ByteArray(4)
        val u32 = ByteArray(4)
        val u64 = ByteArray(8)
        while (pos + 12 <= len) {
            raf.seek(pos)
            raf.readFully(tag)
            val sizeB = ByteArray(8); raf.readFully(sizeB)
            var size = be64(sizeB)
            val body = pos + 12
            when (String(tag, Charsets.US_ASCII)) {
                "desc" -> {
                    raf.readFully(u64); val rateD = java.lang.Double.longBitsToDouble(be64(u64))
                    val fmt = ByteArray(4); raf.readFully(fmt)
                    val fmtId = String(fmt, Charsets.US_ASCII)
                    if (fmtId != "lpcm") return null
                    // mFormatID 之后：mFormatFlags(4) mBytesPerPacket(4) mFramesPerPacket(4) mChannelsPerFrame(4) mBitsPerChannel(4)
                    raf.readFully(u32)
                    val flags = u32be(u32)
                    raf.readFully(u32) // bytesPerPacket
                    raf.readFully(u32) // framesPerPacket
                    raf.readFully(u32); ch = u32be(u32)
                    raf.readFully(u32); bits = u32be(u32)
                    rate = rateD.roundToInt()
                    bigEndian = (flags and 0x2) != 0
                    isFloat = (flags and 0x1) != 0
                }
                "data" -> {
                    raf.readFully(u32) // edit count
                    dataOff = body + 4
                    dataSize = (if (size > 0) size - 4 else len - dataOff)
                }
            }
            if (size <= 0) break
            pos = body + size
        }
        if (ch <= 0 || bits <= 0 || rate <= 0 || dataOff < 0 || dataSize <= 0) return null
        if (isFloat) return null // 浮点 CAF 交给上层给提示，不做半截支持
        return Spec(ch, bits, rate, dataSize / (ch * (bits / 8)), dataOff, dataSize, bigEndian, signed8 = bits == 8)
    }

    // ---------------- 转 WAV ----------------

    private fun convert(ctx: Context, src: File, spec: Spec): File {
        val dir = File(ctx.cacheDir, "pcm_bridge")
        if (!dir.exists()) dir.mkdirs()
        val tag = src.absolutePath.hashCode().toString(16) + "_" + src.length() + "_" + src.lastModified()
        val out = File(dir, "$tag.wav")
        val frameBytes = spec.channels * (spec.bits / 8)
        val dataBytes = spec.frames * frameBytes
        if (out.exists() && out.length() >= dataBytes + 44) return out
        val part = File(dir, "$tag.part")
        RandomAccessFile(src, "r").use { raf ->
            RandomAccessFile(part, "rw").use { w ->
                w.setLength(0)
                w.write(wavHeader(spec.channels, spec.rate, spec.bits, dataBytes))
                raf.seek(spec.dataOffset)
                val buf = ByteArray(64 * 1024)
                var left = minOf(dataBytes, spec.dataSize)
                while (left > 0) {
                    val want = minOf(buf.size.toLong(), left).toInt()
                    val n = raf.read(buf, 0, want)
                    if (n <= 0) break
                    if (spec.signed8) {
                        for (i in 0 until n) buf[i] = (buf[i].toInt() + 128).toByte()
                    } else if (spec.bits > 8) {
                        val step = spec.bits / 8
                        val aligned = n - (n % step)
                        if (spec.bigEndian) {
                            var i = 0
                            while (i < aligned) {
                                for (j in 0 until step / 2) {
                                    val a = buf[i + j]
                                    buf[i + j] = buf[i + step - 1 - j]
                                    buf[i + step - 1 - j] = a
                                }
                                i += step
                            }
                        }
                    }
                    w.write(buf, 0, n)
                    left -= n.toLong()
                }
            }
        }
        if (part.length() < dataBytes + 44) throw IOExceptionShort()
        if (out.exists()) out.delete()
        if (!part.renameTo(out)) {
            part.copyTo(out, overwrite = true)
            part.delete()
        }
        return out
    }

    private class IOExceptionShort : java.io.IOException("转换后大小不对")

    private fun wavHeader(ch: Int, rate: Int, bits: Int, dataBytes: Long): ByteArray {
        val b = ByteArray(44)
        fun put(s: String, at: Int) { s.toByteArray(Charsets.US_ASCII).copyInto(b, at) }
        fun le32(v: Long, at: Int) {
            b[at] = (v and 0xFF).toByte(); b[at + 1] = ((v shr 8) and 0xFF).toByte()
            b[at + 2] = ((v shr 16) and 0xFF).toByte(); b[at + 3] = ((v shr 24) and 0xFF).toByte()
        }
        fun le16(v: Int, at: Int) { b[at] = (v and 0xFF).toByte(); b[at + 1] = ((v shr 8) and 0xFF).toByte() }
        put("RIFF", 0); le32(36 + dataBytes, 4); put("WAVE", 8)
        put("fmt ", 12); le32(16, 16); le16(1, 20); le16(ch, 22)
        le32(rate.toLong(), 24); le32(rate.toLong() * ch * (bits / 8), 28)
        le16(ch * (bits / 8), 32); le16(bits, 34)
        put("data", 36); le32(dataBytes, 40)
        return b
    }

    private fun u16be(b: ByteArray): Int = ((b[0].toInt() and 0xFF) shl 8) or (b[1].toInt() and 0xFF)
    private fun u32be(b: ByteArray): Int =
        ((b[0].toInt() and 0xFF) shl 24) or ((b[1].toInt() and 0xFF) shl 16) or
            ((b[2].toInt() and 0xFF) shl 8) or (b[3].toInt() and 0xFF)

    private fun be64(b: ByteArray): Long {
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (b[i].toLong() and 0xFF)
        return v
    }

    /** 80 位扩展精度浮点（AIFF 采样率） */
    private fun extRate(b: ByteArray): Int {
        val exp = (((b[0].toInt() and 0x7F) shl 8) or (b[1].toInt() and 0xFF)) - 16383
        val mant = java.math.BigInteger(b.copyOfRange(2, 10))
        val v = Math.abs(mant.toDouble()) * 2.0.pow(exp - 63)
        return v.roundToInt()
    }
}
