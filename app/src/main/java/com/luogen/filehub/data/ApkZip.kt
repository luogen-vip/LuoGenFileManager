package com.luogen.filehub.data

import java.io.File
import java.io.RandomAccessFile
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * 按原样把 APK（zip）里的条目重新铺一遍：既能换成新的 AndroidManifest.xml，也能丢掉旧签名文件，
 * 同时把每个条目的数据起始位置对齐（4 字节；.so 对齐到 4096）。
 *
 * 为什么不用 ZipInputStream 全部重压缩：
 *  · 重压缩会把 .so 变成压缩存储，Android 10+ 上这类包加载 native 库可能直接失败；
 *  · 重压缩也慢，而且会改变对齐。
 * 这里直接拷贝原来的压缩数据（字节完全一致），只有被替换的那一两个条目才重新压缩。
 */
object ApkZip {

    class Entry(
        val name: String,
        val flags: Int,
        val method: Int,
        val time: Int,
        val date: Int,
        val crc: Long,
        val csize: Long,
        val usize: Long,
        val localAt: Long,
        val dataAt: Long
    )

    class Eocd(val at: Long, val cdOffset: Long, val cdSize: Long, val count: Int)

    private const val SIG_LOCAL = 0x04034b50L
    private const val SIG_CD = 0x02014b50L
    private const val SIG_EOCD = 0x06054b50L
    private const val PAD_ID = 0xd935

    /** 旧签名相关文件，重签前必须清掉，否则校验会直接判“签名无效” */
    fun isSignatureFile(name: String): Boolean {
        if (!name.startsWith("META-INF/")) return false
        val up = name.uppercase()
        return up == "META-INF/MANIFEST.MF" || up.endsWith(".SF") || up.endsWith(".RSA") ||
            up.endsWith(".DSA") || up.endsWith(".EC")
    }

    fun eocd(raf: RandomAccessFile): Eocd? {
        val len = raf.length()
        val tail = minOf(len, 66 * 1024L).toInt()
        val buf = ByteArray(tail)
        raf.seek(len - tail)
        raf.readFully(buf)
        var i = tail - 22
        while (i >= 0) {
            if (u32(buf, i) == SIG_EOCD) {
                val cdSize = u32(buf, i + 12)
                val cdOff = u32(buf, i + 16)
                val count = (buf[i + 10].toInt() and 0xff) or ((buf[i + 11].toInt() and 0xff) shl 8)
                if (cdOff > 0 && cdOff < len) return Eocd(len - tail + i, cdOff, cdSize, count)
            }
            i--
        }
        return null
    }

    fun entries(raf: RandomAccessFile, e: Eocd): List<Entry> {
        val buf = ByteArray(e.cdSize.toInt())
        raf.seek(e.cdOffset)
        raf.readFully(buf)
        val out = ArrayList<Entry>(e.count)
        var p = 0
        while (p + 46 <= buf.size) {
            if (u32(buf, p) != SIG_CD) break
            val flags = u16(buf, p + 8)
            val method = u16(buf, p + 10)
            val time = u16(buf, p + 12)
            val date = u16(buf, p + 14)
            val crc = u32(buf, p + 16)
            val csize = u32(buf, p + 20)
            val usize = u32(buf, p + 24)
            val nameLen = u16(buf, p + 28)
            val extraLen = u16(buf, p + 30)
            val commentLen = u16(buf, p + 32)
            val lho = u32(buf, p + 42)
            val name = String(buf, p + 46, nameLen, Charsets.UTF_8)
            // 本地头里的名字长度/额外长度才是数据真正的起点
            val hdr = ByteArray(30)
            raf.seek(lho)
            raf.readFully(hdr)
            if (u32(hdr, 0) != SIG_LOCAL) throw IllegalStateException("本地文件头损坏：$name")
            val lName = u16(hdr, 26)
            val lExtra = u16(hdr, 28)
            out.add(Entry(name, flags, method, time, date, crc, csize, usize, lho, lho + 30 + lName + lExtra))
            p += 46 + nameLen + extraLen + commentLen
        }
        return out
    }

    /**
     * 重新铺一遍 zip。
     * @param replace 条目名 → 新内容（未压缩）。写进去时按 DEFLATED 存
     * @param add     额外要追加的条目（比如 v1 签名需要的 META-INF/MANIFEST.MF 等）
     * @param drop    是否丢掉这个条目
     */
    fun rebuild(
        src: File,
        dst: File,
        replace: Map<String, ByteArray>,
        drop: (String) -> Boolean,
        add: Map<String, ByteArray> = emptyMap()
    ) {
        RandomAccessFile(src, "r").use { raf ->
            val e = eocd(raf) ?: throw IllegalStateException("这个包不是标准 zip，读不到目录区")
            val list = entries(raf, e)
            RandomAccessFile(dst, "rw").use { out ->
                out.setLength(0)
                val cd = java.io.ByteArrayOutputStream()
                var written = 0L
                var count = 0
                val buf = ByteArray(256 * 1024)

                for (en in list) {
                    if (drop(en.name)) continue
                    val repl = replace[en.name]
                    val data: ByteArray
                    val method: Int
                    val crc: Long
                    val usize: Long
                    if (repl != null) {
                        data = deflate(repl)
                        method = 8
                        crc = crcOf(repl)
                        usize = repl.size.toLong()
                    } else {
                        method = en.method
                        crc = en.crc
                        usize = en.usize
                        data = ByteArray(0) // 直接在下面按 csize 拷贝
                    }
                    val csize = if (repl != null) data.size.toLong() else en.csize

                    written = writeOne(
                        out = out, cd = cd, name = en.name, flags = en.flags and 0x08.inv(),
                        method = method, time = en.time, date = en.date,
                        crc = crc, csize = csize, usize = usize, written = written,
                        data = if (repl != null) data else null, src = if (repl != null) null else en,
                        raf = raf, buf = buf
                    )
                    count++
                }

                // 追加条目（v1 签名文件）：时间用 1980-01-01，够用且稳定
                for ((name, body) in add) {
                    val data = deflate(body)
                    written = writeOne(
                        out = out, cd = cd, name = name, flags = 0,
                        method = 8, time = 0, date = 0x21,
                        crc = crcOf(body), csize = data.size.toLong(), usize = body.size.toLong(),
                        written = written, data = data, src = null, raf = raf, buf = buf
                    )
                    count++
                }

                val cdOffset = written
                out.write(cd.toByteArray())
                val cdSize = cd.size().toLong()

                val end = ByteArray(22)
                put32(end, 0, SIG_EOCD)
                put16(end, 8, count)
                put16(end, 10, count)
                put32(end, 12, cdSize)
                put32(end, 16, cdOffset)
                out.write(end)
            }
        }
    }

    /** 写一条本地头 + 数据 + 中央目录项，返回写完后的偏移 */
    private fun writeOne(
        out: RandomAccessFile,
        cd: java.io.ByteArrayOutputStream,
        name: String,
        flags: Int,
        method: Int,
        time: Int,
        date: Int,
        crc: Long,
        csize: Long,
        usize: Long,
        written: Long,
        data: ByteArray?,
        src: Entry?,
        raf: RandomAccessFile,
        buf: ByteArray
    ): Long {
        var w = written
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        val align = if (name.endsWith(".so", true)) 4096 else 4
        val baseLen = 30 + nameBytes.size
        val need = ((align - ((w + baseLen) % align)) % align).toInt()
        val extraLen = when {
            need == 0 -> 0
            need >= 4 -> need
            else -> need + align
        }

        val lho = w
        val hdr = ByteArray(baseLen + extraLen)
        put32(hdr, 0, SIG_LOCAL)
        put16(hdr, 4, 20)
        put16(hdr, 6, flags)
        put16(hdr, 8, method)
        put16(hdr, 10, time)
        put16(hdr, 12, date)
        put32(hdr, 14, crc)
        put32(hdr, 18, csize)
        put32(hdr, 22, usize)
        put16(hdr, 26, nameBytes.size)
        put16(hdr, 28, extraLen)
        System.arraycopy(nameBytes, 0, hdr, 30, nameBytes.size)
        if (extraLen > 0) {
            put16(hdr, 30 + nameBytes.size, PAD_ID)
            put16(hdr, 32 + nameBytes.size, extraLen - 4)
        }
        out.write(hdr)
        w += hdr.size

        if (data != null) {
            out.write(data)
            w += data.size
        } else if (src != null) {
            raf.seek(src.dataAt)
            var left = src.csize
            while (left > 0) {
                val n = minOf(left, buf.size.toLong()).toInt()
                raf.readFully(buf, 0, n)
                out.write(buf, 0, n)
                left -= n
                w += n
            }
        }

        val cdHdr = ByteArray(46 + nameBytes.size)
        put32(cdHdr, 0, SIG_CD)
        put16(cdHdr, 4, 20)
        put16(cdHdr, 6, 20)
        put16(cdHdr, 8, flags)
        put16(cdHdr, 10, method)
        put16(cdHdr, 12, time)
        put16(cdHdr, 14, date)
        put32(cdHdr, 16, crc)
        put32(cdHdr, 20, csize)
        put32(cdHdr, 24, usize)
        put16(cdHdr, 28, nameBytes.size)
        put32(cdHdr, 42, lho)
        System.arraycopy(nameBytes, 0, cdHdr, 46, nameBytes.size)
        cd.write(cdHdr)
        return w
    }

    private fun deflate(raw: ByteArray): ByteArray {
        val d = Deflater(Deflater.BEST_COMPRESSION, true)
        d.setInput(raw)
        d.finish()
        val out = java.io.ByteArrayOutputStream(raw.size / 2 + 64)
        val buf = ByteArray(64 * 1024)
        while (!d.finished()) {
            val n = d.deflate(buf)
            if (n > 0) out.write(buf, 0, n) else break
        }
        d.end()
        return out.toByteArray()
    }

    private fun crcOf(raw: ByteArray): Long {
        val c = CRC32()
        c.update(raw)
        return c.value
    }

    private fun u16(b: ByteArray, p: Int): Int =
        (b[p].toInt() and 0xff) or ((b[p + 1].toInt() and 0xff) shl 8)

    private fun u32(b: ByteArray, p: Int): Long =
        (b[p].toLong() and 0xff) or ((b[p + 1].toLong() and 0xff) shl 8) or
            ((b[p + 2].toLong() and 0xff) shl 16) or ((b[p + 3].toLong() and 0xff) shl 24)

    private fun put16(b: ByteArray, p: Int, v: Int) {
        b[p] = (v and 0xff).toByte(); b[p + 1] = ((v shr 8) and 0xff).toByte()
    }

    private fun put32(b: ByteArray, p: Int, v: Long) {
        b[p] = (v and 0xff).toByte()
        b[p + 1] = ((v shr 8) and 0xff).toByte()
        b[p + 2] = ((v shr 16) and 0xff).toByte()
        b[p + 3] = ((v shr 24) and 0xff).toByte()
    }
}
