package com.luogen.filehub.data

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 真实的媒体/压缩包转换（不是改后缀）。
 *
 * - 音频：任意系统能解码的音频 → WAV（解成 PCM 16bit 写标准 WAV 头）；→ M4A（解成 PCM 后重新用 AAC 编码再封装）
 * - 视频：MKV/MOV/3GP 等 → MP4 / 3GP（只换封装、不重编码，画质 100% 不变）；VP8/VP9 → WebM
 * - 压缩包：ZIP ↔ TAR（真的解包再按另一种格式重新打包，条目和内容原样）
 *
 * 每一种失败都返回“人话原因”，让界面能告诉用户为什么不能转。
 */
object MediaConv {

    // ---------------- 音频 ----------------

    /** 解成 PCM（16bit 小端），返回 [采样率, 声道数]，失败返回 null */
    private fun decodeToPcm(src: File, out: File): Pair<Int, Int>? {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(src.absolutePath)
            var track = -1
            var fmt: MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { track = i; fmt = f; break }
            }
            if (track < 0 || fmt == null) return null
            val mime = fmt.getString(MediaFormat.KEY_MIME)!!
            val rate = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            val ch = if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
            ex.selectTrack(track)
            val codec = MediaCodec.createDecoderByType(mime)
            codec.configure(fmt, null, null, 0)
            codec.start()
            FileOutputStream(out).use { os ->
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                while (!outputDone) {
                    if (!inputDone) {
                        val inIdx = codec.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            val buf = codec.getInputBuffer(inIdx)!!
                            val n = ex.readSampleData(buf, 0)
                            if (n < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, n, ex.sampleTime, 0)
                                ex.advance()
                            }
                        }
                    }
                    val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                    if (outIdx >= 0) {
                        val buf = codec.getOutputBuffer(outIdx)!!
                        if (info.size > 0) {
                            val data = ByteArray(info.size)
                            buf.position(info.offset); buf.limit(info.offset + info.size)
                            buf.get(data)
                            os.write(data)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
            codec.stop(); codec.release()
            return rate to ch
        } catch (_: Throwable) {
            return null
        } finally {
            try { ex.release() } catch (_: Throwable) {}
        }
    }

    /** 任意音频 → 标准 WAV（PCM 16bit） */
    fun toWav(src: File, dest: File): String? {
        val tmp = File(dest.absolutePath + ".pcm")
        try {
            val r = decodeToPcm(src, tmp) ?: return "系统解码器不支持这个音频的编码，转不了 WAV"
            val rate = r.first
            val ch = r.second.coerceIn(1, 2)
            val dataLen = tmp.length()
            FileOutputStream(dest).use { os ->
                val byteRate = rate * ch * 2
                val hdr = ByteArray(44)
                fun str(s: String) { System.arraycopy(s.toByteArray(), 0, hdr, 0, 4) }
                str("RIFF")
                le32(hdr, 4, (36 + dataLen).toInt())
                str("WAVE"); str("fmt ")
                le32(hdr, 16, 16); le16(hdr, 20, 1); le16(hdr, 22, ch)
                le32(hdr, 24, rate); le32(hdr, 28, byteRate)
                le16(hdr, 32, (ch * 2)); le16(hdr, 34, 16)
                str("data"); le32(hdr, 40, dataLen.toInt())
                os.write(hdr)
                tmp.inputStream().use { it.copyTo(os, 64 * 1024) }
            }
            return null
        } catch (_: Throwable) {
            return "转 WAV 失败：可能存储空间不足"
        } finally {
            try { tmp.delete() } catch (_: Throwable) {}
        }
    }

    /** 任意音频 → M4A（AAC-LC 重新编码） */
    fun toM4a(src: File, dest: File): String? {
        val tmp = File(dest.absolutePath + ".pcm")
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        try {
            val r = decodeToPcm(src, tmp) ?: return "系统解码器不支持这个音频的编码，转不了 M4A"
            val rate = r.first.coerceIn(8000, 48000)
            val ch = r.second.coerceIn(1, 2)
            val pcm = tmp.readBytes()
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, r.first, r.second)
            fmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            muxer = MediaMuxer(dest.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var trackIdx = -1
            var pcmPos = 0
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var pts = 0L
            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)!!
                        val space = buf.remaining()
                        if (pcmPos >= pcm.size) {
                            codec.queueInputBuffer(inIdx, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val n = minOf(space, pcm.size - pcmPos)
                            buf.put(pcm, pcmPos, n)
                            codec.queueInputBuffer(inIdx, 0, n, pts, 0)
                            pts += n * 1000L / (rate.toLong() * ch.toLong() * 2L)
                            pcmPos += n
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    trackIdx = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                } else if (outIdx >= 0) {
                    val buf = codec.getOutputBuffer(outIdx)!!
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        buf.position(info.offset); buf.limit(info.offset + info.size)
                        if (trackIdx >= 0) muxer.writeSampleData(trackIdx, buf, info)
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                }
            }
            return null
        } catch (_: Throwable) {
            try { dest.delete() } catch (_: Throwable) {}
            return "转 M4A 失败：这个设备的 AAC 编码器不支持该采样率/声道"
        } finally {
            try { codec?.stop(); codec?.release() } catch (_: Throwable) {}
            try { muxer?.stop(); muxer?.release() } catch (_: Throwable) {}
            try { tmp.delete() } catch (_: Throwable) {}
        }
    }

    // ---------------- 视频 ----------------

    /**
     * 换封装（不重编码）：源里的视频/音频轨道原样搬进 MP4 或 3GP。
     * 画质、码率、时长完全不变，只有容器变了。
     */
    fun remuxWebm(src: File, dest: File): String? = remuxAny(src, dest, MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM)

    fun remux(src: File, dest: File, threeGp: Boolean): String? =
        remuxAny(src, dest, if (threeGp) MediaMuxer.OutputFormat.MUXER_OUTPUT_3GPP else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

    private fun remuxAny(src: File, dest: File, format: Int): String? {
        val ex = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            ex.setDataSource(src.absolutePath)
            muxer = MediaMuxer(dest.absolutePath, format)
            val map = HashMap<Int, Int>()
            var hasVideo = false
            for (i in 0 until ex.trackCount) {
                val fmt = ex.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (!mime.startsWith("video/") && !mime.startsWith("audio/")) continue
                val outTrack = try { muxer.addTrack(fmt) } catch (_: Throwable) { -1 }
                if (outTrack < 0) return "这个视频的编码（$mime）装不进目标容器，需要重编码，本机不做重编码"
                map[i] = outTrack
                if (mime.startsWith("video/")) hasVideo = true
            }
            if (!hasVideo) return "这不是视频文件（没有可用的视频轨道）"
            muxer.start()
            val buf = java.nio.ByteBuffer.allocateDirect(512 * 1024)
            val info = MediaCodec.BufferInfo()
            for ((srcTrack, dstTrack) in map) {
                ex.selectTrack(srcTrack)
                while (true) {
                    val n = ex.readSampleData(buf, 0)
                    if (n < 0) break
                    info.offset = 0
                    info.size = n
                    info.presentationTimeUs = ex.sampleTime
                    info.flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                    muxer.writeSampleData(dstTrack, buf, info)
                    ex.advance()
                }
                ex.unselectTrack(srcTrack)
            }
            return null
        } catch (_: Throwable) {
            try { dest.delete() } catch (_: Throwable) {}
            return "换封装失败：这个视频的编码或参数不被目标容器支持"
        } finally {
            try { ex.release() } catch (_: Throwable) {}
            try { muxer?.stop(); muxer?.release() } catch (_: Throwable) {}
        }
    }

    // ---------------- 压缩包 ----------------

    /** ZIP → TAR（真解包再按 tar 重新打包，条目内容原样） */
    fun zipToTar(src: File, dest: File): String? {
        return try {
            FileOutputStream(dest).use { fos ->
                ZipInputStream(src.inputStream().buffered()).use { zis ->
                    var e = zis.nextEntry
                    while (e != null) {
                        val name = e.name
                        val size = if (e.size >= 0) e.size else -1L
                        val data = zis.readBytes()
                        tarWrite(fos, name, if (e.isDirectory) null else data, e.time)
                        zis.closeEntry()
                        e = zis.nextEntry
                        @Suppress("UNUSED_VARIABLE") val ignore = size
                    }
                    // tar 结束：两个全零块
                    fos.write(ByteArray(1024))
                }
            }
            null
        } catch (_: Throwable) {
            try { dest.delete() } catch (_: Throwable) {}
            "ZIP 转 TAR 失败：可能压缩包加密/损坏"
        }
    }

    /** TAR → ZIP */
    fun tarToZip(src: File, dest: File): String? {
        return try {
            ZipOutputStream(dest.outputStream().buffered()).use { zos ->
                RandomAccessFile(src, "r").use { raf ->
                    val hdr = ByteArray(512)
                    while (true) {
                        if (raf.read(hdr) != 512) break
                        if (hdr.all { it == 0.toByte() }) break
                        val name = String(hdr, 0, 100, Charsets.UTF_8).trimEnd('\u0000')
                        val sizeStr = String(hdr, 124, 12, Charsets.US_ASCII).trim().trim('\u0000').ifBlank { "0" }
                        val size = sizeStr.toLongOrNull(8) ?: 0L
                        val mode = String(hdr, 100, 8, Charsets.US_ASCII).trim().trim('\u0000')
                        val isDir = mode.startsWith("5") || name.endsWith("/")
                        val data = ByteArray(size.toInt())
                        raf.readFully(data)
                        val pad = (512 - (size % 512)) % 512
                        if (pad > 0L) raf.seek(raf.filePointer + pad)
                        val entry = ZipEntry(normalizeTarName(name))
                        zos.putNextEntry(entry)
                        if (!isDir) zos.write(data)
                        zos.closeEntry()
                    }
                }
            }
            null
        } catch (_: Throwable) {
            try { dest.delete() } catch (_: Throwable) {}
            "TAR 转 ZIP 失败：可能不是标准 tar"
        }
    }

    private fun normalizeTarName(n: String): String {
        if (n.contains('/') && n.length > 100) return n.substringBefore('/', "") + "/" + n.substringAfter('/')
        return n
    }

    private fun tarWrite(os: FileOutputStream, name: String, data: ByteArray?, mtimeSec: Long) {
        val hdr = ByteArray(512)
        val n = name.toByteArray(Charsets.UTF_8).take(100)
        System.arraycopy(n, 0, hdr, 0, n.size)
        val mode = if (data == null) "0000755\u0000" else "0000644\u0000"
        System.arraycopy(mode.toByteArray(), 0, hdr, 100, 8)
        System.arraycopy("0000000\u0000".toByteArray(), 0, hdr, 108, 8) // uid
        System.arraycopy("0000000\u0000".toByteArray(), 0, hdr, 116, 8) // gid
        val sizeOct = String.format("%011o", data?.size ?: 0) + "\u0000"
        System.arraycopy(sizeOct.toByteArray(), 0, hdr, 124, 12)
        val m = String.format("%011o", mtimeSec) + "\u0000"
        System.arraycopy(m.toByteArray(), 0, hdr, 136, 12)
        System.arraycopy("        ".toByteArray(), 0, hdr, 148, 8)
        hdr[156] = if (data == null) '5'.code.toByte() else '0'.code.toByte()
        System.arraycopy("ustar\u000000".toByteArray(), 0, hdr, 257, 8)
        var sum = 0
        for (b in hdr) sum += (b.toInt() and 0xFF)
        val chk = String.format("%06o\u0000 ", sum)
        System.arraycopy(chk.toByteArray(), 0, hdr, 148, 8)
        os.write(hdr)
        if (data != null) {
            os.write(data)
            val pad = (512 - (data.size % 512)) % 512
            if (pad > 0) os.write(ByteArray(pad))
        }
    }

    private fun le32(b: ByteArray, off: Int, v: Int) {
        b[off] = (v and 0xFF).toByte(); b[off + 1] = ((v shr 8) and 0xFF).toByte()
        b[off + 2] = ((v shr 16) and 0xFF).toByte(); b[off + 3] = ((v shr 24) and 0xFF).toByte()
    }

    private fun le16(b: ByteArray, off: Int, v: Int) {
        b[off] = (v and 0xFF).toByte(); b[off + 1] = ((v shr 8) and 0xFF).toByte()
    }
}
