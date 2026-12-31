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

    /**
     * 解成 PCM（16bit 小端），返回 [采样率, 声道数]，失败返回 null。
     *
     * 关键：采样率/声道必须取**解码器实际输出格式**，不能拿容器里音轨声明的值。
     * 之前读的是音轨格式，遇到解码器输出和容器不一致的文件（HE-AAC、屏幕录音常见），
     * 写出来的 WAV/FLAC 头就会标错采样率 —— 播放器按 44.1k 去放 48k 的数据，
     * 声音就变慢变调，时长也跟着错。
     * 另外解码器可能输出 FLOAT / 8bit / 24bit，必须统一转成 16bit 再写文件。
     */
    private fun decodeToPcm(src: File, out: File): Pair<Int, Int>? {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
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
            var rate = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            var ch = if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
            var enc = 2 // ENCODING_PCM_16BIT
            ex.selectTrack(track)
            val c = MediaCodec.createDecoderByType(mime)
            codec = c
            c.configure(fmt, null, null, 0)
            c.start()
            FileOutputStream(out).use { os ->
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                while (!outputDone) {
                    if (!inputDone) {
                        val inIdx = c.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            val buf = c.getInputBuffer(inIdx)!!
                            val n = ex.readSampleData(buf, 0)
                            if (n < 0) {
                                c.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                c.queueInputBuffer(inIdx, 0, n, ex.sampleTime, 0)
                                ex.advance()
                            }
                        }
                    }
                    val outIdx = c.dequeueOutputBuffer(info, 10_000)
                    if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        // 解码器真正吐出来的格式：以这个为准
                        val of = c.outputFormat
                        if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        if (of.containsKey("pcm-encoding")) enc = of.getInteger("pcm-encoding")
                    } else if (outIdx >= 0) {
                        val buf = c.getOutputBuffer(outIdx)!!
                        if (info.size > 0) {
                            val data = ByteArray(info.size)
                            buf.position(info.offset); buf.limit(info.offset + info.size)
                            buf.get(data)
                            os.write(toPcm16(data, enc, ch))
                        }
                        c.releaseOutputBuffer(outIdx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
            return rate to ch
        } catch (_: Throwable) {
            return null
        } finally {
            try { codec?.stop(); codec?.release() } catch (_: Throwable) {}
            try { ex.release() } catch (_: Throwable) {}
        }
    }

    /** 把解码器输出的各种 PCM（float / 8bit / 24bit / 32bit）统一成 16bit 小端 */
    private fun toPcm16(data: ByteArray, encoding: Int, channels: Int): ByteArray {
        if (encoding == 2) return data            // 已经是 16bit
        try {
            when (encoding) {
                4 -> {                                 // ENCODING_PCM_FLOAT
                    val n = data.size / 4
                    val o = ByteArray(n * 2)
                    val bb = java.nio.ByteBuffer.wrap(data).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    for (i in 0 until n) {
                        val v = (bb.getFloat(i * 4) * 32767f).toInt().coerceIn(-32768, 32767)
                        o[i * 2] = (v and 0xff).toByte()
                        o[i * 2 + 1] = ((v shr 8) and 0xff).toByte()
                    }
                    return o
                }
                3 -> {                                 // ENCODING_PCM_8BIT（无符号）
                    val o = ByteArray(data.size * 2)
                    for (i in data.indices) {
                        val v = ((data[i].toInt() and 0xff) - 128) shl 8
                        o[i * 2] = (v and 0xff).toByte()
                        o[i * 2 + 1] = ((v shr 8) and 0xff).toByte()
                    }
                    return o
                }
                21 -> {                                // 24bit packed
                    val n = data.size / 3
                    val o = ByteArray(n * 2)
                    for (i in 0 until n) {
                        val b0 = data[i * 3].toInt() and 0xff
                        val b1 = data[i * 3 + 1].toInt() and 0xff
                        val b2 = data[i * 3 + 2].toInt()
                        val v = (b0 or (b1 shl 8) or (b2 shl 16))
                        o[i * 2] = ((v shr 8) and 0xff).toByte()
                        o[i * 2 + 1] = ((v shr 16) and 0xff).toByte()
                    }
                    return o
                }
                22 -> {                                // 32bit int
                    val n = data.size / 4
                    val o = ByteArray(n * 2)
                    val bb = java.nio.ByteBuffer.wrap(data).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    for (i in 0 until n) {
                        val v = bb.getInt(i * 4) shr 16
                        o[i * 2] = (v and 0xff).toByte()
                        o[i * 2 + 1] = ((v shr 8) and 0xff).toByte()
                    }
                    return o
                }
            }
        } catch (_: Throwable) {}
        @Suppress("UNUSED_EXPRESSION") channels
        return data
    }

    /** 检查有没有音轨：true=有，false=纯视频无音轨，null=读不出来 */
    private fun hasAudioTrack(src: File): Boolean? = try {
        val ex = MediaExtractor()
        ex.setDataSource(src.absolutePath)
        var found = false
        for (i in 0 until ex.trackCount) {
            if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { found = true; break }
        }
        ex.release()
        found
    } catch (_: Throwable) { null }

    /** 任意音频 → 标准 WAV（PCM 16bit），rate=0/ch=0 时沿用源参数 */
    fun toWav(src: File, dest: File, rate: Int = 0, ch: Int = 0): String? {
        val tmp = File(dest.absolutePath + ".pcm")
        val tmp2 = File(dest.absolutePath + ".pcm2")
        try {
            if (hasAudioTrack(src) == false) return "这个视频里没有音轨，提取不出音频"
            val r = decodeToPcm(src, tmp) ?: return "系统解码器不支持这个文件里的音频编码，转不了 WAV"
            var use = tmp
            var rateNow = r.first
            var chNow = r.second
            if ((rate in 8000..48000 && rate != r.first) || (ch in 1..2 && ch != r.second)) {
                val targetRate = if (rate in 8000..48000) rate else r.first
                val targetCh = if (ch in 1..2) ch else r.second
                if (!resample(tmp, tmp2, r.first, r.second, targetRate, targetCh))
                    return "重采样失败：这个音频参数不支持"
                use = tmp2; rateNow = targetRate; chNow = targetCh
            }
            val compileRate = rateNow
            val compileCh = chNow
            val dataLen = use.length()
            FileOutputStream(dest).use { os ->
                val byteRate = compileRate * compileCh * 2
                val hdr = ByteArray(44)
                // 注意：每个字段必须写到各自的偏移，之前所有 str() 都写在 0 号位，
                // 结果 "data" 把 "RIFF" 覆盖掉，生成的是坏文件（时长 0、放不出声）
                val tag = { off: Int, v: String ->
                    val b = v.toByteArray(Charsets.US_ASCII)
                    System.arraycopy(b, 0, hdr, off, 4)
                }
                tag(0, "RIFF")
                le32(hdr, 4, (36 + dataLen).toInt())
                tag(8, "WAVE")
                tag(12, "fmt ")
                le32(hdr, 16, 16); le16(hdr, 20, 1); le16(hdr, 22, compileCh)
                le32(hdr, 24, compileRate); le32(hdr, 28, byteRate)
                le16(hdr, 32, (compileCh * 2)); le16(hdr, 34, 16)
                tag(36, "data"); le32(hdr, 40, dataLen.toInt())
                os.write(hdr)
                use.inputStream().use { it.copyTo(os, 64 * 1024) }
            }
            return null
        } catch (_: Throwable) {
            return "转 WAV 失败：可能存储空间不足"
        } finally {
            try { tmp.delete(); tmp2.delete() } catch (_: Throwable) {}
        }
    }

    /** 任意音频 → M4A（AAC-LC 重新编码）；kbps=0/rate=0/ch=0 时用默认（源参数 + 128k） */
    fun toM4a(src: File, dest: File, kbps: Int = 0, rate: Int = 0, ch: Int = 0): String? {
        val tmp = File(dest.absolutePath + ".pcm")
        val tmp2 = File(dest.absolutePath + ".pcm2")
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        try {
            if (hasAudioTrack(src) == false) return "这个视频里没有音轨，提取不出音频"
            val r = decodeToPcm(src, tmp) ?: return "系统解码器不支持这个文件里的音频编码，转不了 M4A"
            var use = tmp
            var rateNow = r.first
            var chNow = r.second
            if ((rate in 8000..48000 && rate != r.first) || (ch in 1..2 && ch != r.second)) {
                val targetRate = if (rate in 8000..48000) rate else r.first
                val targetCh = if (ch in 1..2) ch else r.second
                if (!resample(tmp, tmp2, r.first, r.second, targetRate, targetCh))
                    return "重采样失败：这个音频参数不支持"
                use = tmp2; rateNow = targetRate; chNow = targetCh
            }
            val encRate = rateNow.coerceIn(8000, 48000)
            val encCh = chNow.coerceIn(1, 2)
            val bitrate = if (kbps in 32..320) kbps * 1000 else 128_000
            if (use.length() > 128L * 1024 * 1024)
                return "音频太长（PCM 超过 128 MB），手机内存放不下，已停止转换"
            val pcm = use.readBytes()
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, encRate, encCh)
            fmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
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
                            pts += n * 1000L / (encRate.toLong() * encCh.toLong() * 2L)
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
            try { tmp.delete(); tmp2.delete() } catch (_: Throwable) {}
        }
    }

    /** 任意音频 → FLAC（用系统 FLAC 编码器；设备没有编码器时明确报错，不假装成功） */
    fun toFlac(src: File, dest: File, rate: Int = 0, ch: Int = 0): String? {
        val tmp = File(dest.absolutePath + ".pcm")
        val tmp2 = File(dest.absolutePath + ".pcm2")
        var codec: MediaCodec? = null
        try {
            if (hasAudioTrack(src) == false) return "这个视频里没有音轨，提取不出音频"
            val r = decodeToPcm(src, tmp) ?: return "系统解码器不支持这个文件里的音频编码，转不了 FLAC"
            var use = tmp
            var rateNow = r.first
            var chNow = r.second
            if ((rate in 8000..48000 && rate != r.first) || (ch in 1..2 && ch != r.second)) {
                val targetRate = if (rate in 8000..48000) rate else r.first
                val targetCh = if (ch in 1..2) ch else r.second
                if (!resample(tmp, tmp2, r.first, r.second, targetRate, targetCh))
                    return "重采样失败：这个音频参数不支持"
                use = tmp2; rateNow = targetRate; chNow = targetCh
            }
            val fmt = try {
                MediaFormat.createAudioFormat("audio/flac", rateNow, chNow)
            } catch (_: Throwable) { return "这个设备没有 FLAC 编码器，转不了 FLAC" }
            codec = try {
                MediaCodec.createEncoderByType("audio/flac")
            } catch (_: Throwable) { return "这个设备没有 FLAC 编码器，转不了 FLAC" }
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            if (use.length() > 128L * 1024 * 1024)
                return "音频太长（PCM 超过 128 MB），手机内存放不下，已停止转换"
            val pcm = use.readBytes()
            java.io.FileOutputStream(dest).use { os ->
                val info = MediaCodec.BufferInfo()
                var pos = 0
                var pts = 0L
                var inputDone = false
                var outputDone = false
                while (!outputDone) {
                    if (!inputDone) {
                        val inIdx = codec.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            val buf = codec.getInputBuffer(inIdx)!!
                            val space = buf.remaining()
                            if (pos >= pcm.size) {
                                codec.queueInputBuffer(inIdx, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                val n = minOf(space, pcm.size - pos)
                                buf.put(pcm, pos, n)
                                codec.queueInputBuffer(inIdx, 0, n, pts, 0)
                                pts += n * 1000L / (rateNow.toLong() * chNow.toLong() * 2L)
                                pos += n
                            }
                        }
                    }
                    val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                    if (outIdx >= 0) {
                        val buf = codec.getOutputBuffer(outIdx)!!
                        if (info.size > 0) {
                            buf.position(info.offset); buf.limit(info.offset + info.size)
                            val data = ByteArray(info.size)
                            buf.get(data)
                            os.write(data)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
            // 系统 FLAC 编码器写出来的 STREAMINFO 里「总样本数」是 0，
            // 播放器 therefore 认为时长未知（界面就显示 0 分 0 秒、进度条拖不动）。
            // 这里把真实帧数补回去，并重算那一个字节的 CRC-8。
            patchFlacTotalSamples(dest, pcm.size.toLong() / (2L * chNow.coerceAtLeast(1)))
            return null
        } catch (_: Throwable) {
            try { dest.delete() } catch (_: Throwable) {}
            return "转 FLAC 失败：这个设备的 FLAC 编码器不接受该参数"
        } finally {
            try { codec?.stop(); codec?.release() } catch (_: Throwable) {}
            try { tmp.delete(); tmp2.delete() } catch (_: Throwable) {}
        }
    }

    /**
     * 把 FLAC 的 STREAMINFO 里「总样本数」补上（36 bit），并重算 CRC-8。
     * 只处理标准结构：fLaC + 第一个元数据块就是 STREAMINFO(34 字节)。
     * 结构不对就原样放过，不冒险写坏文件。
     */
    private fun patchFlacTotalSamples(f: File, total: Long) {
        if (total <= 0 || !f.isFile || f.length() < 43) return
        try {
            java.io.RandomAccessFile(f, "rw").use { raf ->
                val head = ByteArray(43)
                raf.seek(0)
                raf.readFully(head)
                if (String(head, 0, 4, Charsets.ISO_8859_1) != "fLaC") return
                val b0 = head[4].toInt() and 0xff
                val type = b0 and 0x7f
                val len = ((head[5].toInt() and 0xff) shl 16) or
                    ((head[6].toInt() and 0xff) shl 8) or (head[7].toInt() and 0xff)
                if (type != 0 || len != 34) return
                // 格式信息 8 字节在 body(8..41) 内的 10..17 → 文件偏移 18..25
                val o = 18
                val bytes = head.copyOfRange(o, o + 8)
                val existing = (((bytes[3].toLong() and 0x0f) shl 32) or
                    ((bytes[4].toLong() and 0xff) shl 24) or
                    ((bytes[5].toLong() and 0xff) shl 16) or
                    ((bytes[6].toLong() and 0xff) shl 8) or
                    (bytes[7].toLong() and 0xff))
                if (existing == total) return
                val t = total and 0xFFFFFFFFFL
                bytes[3] = ((bytes[3].toInt() and 0xF0) or ((t shr 32) and 0x0F).toInt()).toByte()
                bytes[4] = ((t shr 24) and 0xff).toByte()
                bytes[5] = ((t shr 16) and 0xff).toByte()
                bytes[6] = ((t shr 8) and 0xff).toByte()
                bytes[7] = (t and 0xff).toByte()
                System.arraycopy(bytes, 0, head, o, 8)
                // CRC-8 覆盖 STREAMINFO 的 34 字节 body（文件偏移 8..41），存在偏移 42
                var crc = 0
                for (i in 8..41) {
                    crc = crc xor (head[i].toInt() and 0xff)
                    repeat(8) { crc = if (crc and 0x80 != 0) ((crc shl 1) xor 0x07) and 0xff else (crc shl 1) and 0xff }
                }
                head[42] = crc.toByte()
                raf.seek(0)
                raf.write(head)
            }
        } catch (_: Throwable) {}
    }

    /** PCM 重采样 + 声道转换（16bit 小端）；返回 false 表示参数不支持 */
    private fun resample(src: File, dest: File, inRate: Int, inCh: Int, outRate: Int, outCh: Int): Boolean {
        return try {
            if (inRate <= 0 || inCh !in 1..2 || outRate <= 0 || outCh !in 1..2) return false
            if (src.length() > 128L * 1024 * 1024) return false
            val bytes = src.readBytes()
            val frames = bytes.size / (2 * inCh)
            if (frames <= 0) return false
            val outFramesL = frames.toDouble() * outRate / inRate
            if (outFramesL > Int.MAX_VALUE / 2) return false
            val outFrames = outFramesL.toInt()
            java.io.FileOutputStream(dest).use { os ->
                val buf = ByteArray(outFrames * outCh * 2)
                var w = 0
                for (i in 0 until outFrames) {
                    val pos = i.toDouble() * inRate / outRate
                    val i0 = pos.toInt().coerceIn(0, frames - 1)
                    val i1 = (i0 + 1).coerceIn(0, frames - 1)
                    val frac = pos - i0
                    fun sample(f: Int, c: Int): Double {
                        val idx = (f * inCh + c) * 2
                        return ((bytes[idx].toInt() and 0xFF) or (bytes[idx + 1].toInt() shl 8)).toDouble()
                    }
                    if (outCh == 1) {
                        val a = if (inCh == 1) sample(i0, 0) else (sample(i0, 0) + sample(i0, 1)) / 2.0
                        val b = if (inCh == 1) sample(i1, 0) else (sample(i1, 0) + sample(i1, 1)) / 2.0
                        val v = (a + (b - a) * frac).toInt().coerceIn(-32768, 32767)
                        buf[w++] = (v and 0xFF).toByte(); buf[w++] = ((v shr 8) and 0xFF).toByte()
                    } else {
                        val a0 = sample(i0, 0); val b0 = sample(i1, 0)
                        val v0 = (a0 + (b0 - a0) * frac).toInt().coerceIn(-32768, 32767)
                        buf[w++] = (v0 and 0xFF).toByte(); buf[w++] = ((v0 shr 8) and 0xFF).toByte()
                        val a1 = if (inCh == 1) sample(i0, 0) else sample(i0, 1)
                        val b1 = if (inCh == 1) sample(i1, 0) else sample(i1, 1)
                        val v1 = (a1 + (b1 - a1) * frac).toInt().coerceIn(-32768, 32767)
                        buf[w++] = (v1 and 0xFF).toByte(); buf[w++] = ((v1 shr 8) and 0xFF).toByte()
                    }
                }
                os.write(buf, 0, w)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    // ---------------- 视频 ----------------

    /**
     * 换封装（不重编码）：源里的视频/音频轨道原样搬进 MP4 或 3GP。
     * 画质、码率、时长完全不变，只有容器变了。
     */
    fun remuxWebm(src: File, dest: File): String? = remuxAny(src, dest, MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM)

    fun remux(src: File, dest: File, threeGp: Boolean): String? {
        // MediaMuxer 直到 API 26 才支持 3GP 输出；低版本直接给明确提示，别抛异常
        if (threeGp && android.os.Build.VERSION.SDK_INT < 26)
            return "当前系统版本（Android ${android.os.Build.VERSION.SDK_INT}）不支持 3GP 封装，请改用 MP4"
        return remuxAny(src, dest, if (threeGp) MediaMuxer.OutputFormat.MUXER_OUTPUT_3GPP else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    }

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

    /** ZIP → TAR（流式重打包，不把单个条目整个读进内存） */
    fun zipToTar(src: File, dest: File): String? {
        return try {
            java.util.zip.ZipFile(src).use { zf ->
                FileOutputStream(dest).use { fos ->
                    var total = 0L
                    for (e in zf.entries()) {
                        val size = if (e.isDirectory) 0L else e.size
                        if (size < 0) throw java.io.IOException("压缩包条目大小未知")
                        if (size > 4L * 1024 * 1024 * 1024) throw java.io.IOException("单个条目超过 4 GB")
                        total += size
                        if (total > 16L * 1024 * 1024 * 1024) throw java.io.IOException("解压总量超过 16 GB")
                        tarWriteHeader(fos, e.name, size, e.isDirectory, e.time)
                        if (!e.isDirectory) {
                            var written = 0L
                            zf.getInputStream(e).use { ins ->
                                val buf = ByteArray(64 * 1024)
                                while (true) {
                                    val r = ins.read(buf)
                                    if (r <= 0) break
                                    fos.write(buf, 0, r)
                                    written += r
                                }
                            }
                            if (written != size) throw java.io.IOException("条目长度与声明不一致")
                            val pad = (512 - (size % 512)) % 512
                            if (pad > 0) fos.write(ByteArray(pad.toInt()))
                        }
                    }
                    fos.write(ByteArray(1024))
                }
            }
            null
        } catch (_: Throwable) {
            try { dest.delete() } catch (_: Throwable) {}
            "ZIP 转 TAR 失败：可能压缩包加密/损坏或体积过大"
        }
    }

    /** TAR → ZIP（流式，不按声明大小一次性分配数组） */
    fun tarToZip(src: File, dest: File): String? {
        return try {
            ZipOutputStream(dest.outputStream().buffered()).use { zos ->
                RandomAccessFile(src, "r").use { raf ->
                    val hdr = ByteArray(512)
                    var total = 0L
                    while (true) {
                        if (raf.read(hdr) != 512) break
                        if (hdr.all { it == 0.toByte() }) break
                        val name = String(hdr, 0, 100, Charsets.UTF_8).trimEnd('\u0000')
                        val sizeStr = String(hdr, 124, 12, Charsets.US_ASCII).trim().trim('\u0000').ifBlank { "0" }
                        val size = sizeStr.toLongOrNull(8) ?: 0L
                        if (size < 0 || size > 4L * 1024 * 1024 * 1024) throw java.io.IOException("TAR 条目大小异常")
                        total += size
                        if (total > 16L * 1024 * 1024 * 1024) throw java.io.IOException("TAR 解压总量超过 16 GB")
                        val mode = String(hdr, 100, 8, Charsets.US_ASCII).trim().trim('\u0000')
                        val isDir = mode.startsWith("5") || name.endsWith("/")
                        val entry = ZipEntry(normalizeTarName(name))
                        zos.putNextEntry(entry)
                        if (!isDir) {
                            var left = size
                            val buf = ByteArray(64 * 1024)
                            while (left > 0) {
                                val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                                if (n <= 0) throw java.io.IOException("TAR 数据被截断")
                                zos.write(buf, 0, n)
                                left -= n
                            }
                        }
                        zos.closeEntry()
                        if (!isDir) {
                            val pad = (512 - (size % 512)) % 512
                            if (pad > 0) raf.seek(raf.filePointer + pad)
                        }
                    }
                }
            }
            null
        } catch (_: Throwable) {
            try { dest.delete() } catch (_: Throwable) {}
            "TAR 转 ZIP 失败：可能不是标准 tar 或体积过大"
        }
    }

    private fun normalizeTarName(n: String): String {
        if (n.contains('/') && n.length > 100) return n.substringBefore('/', "") + "/" + n.substringAfter('/')
        return n
    }

    private fun tarWriteHeader(os: FileOutputStream, name: String, size: Long, isDir: Boolean, mtimeSec: Long) {
        val hdr = ByteArray(512)
        val n = name.toByteArray(Charsets.UTF_8).take(100)
        System.arraycopy(n, 0, hdr, 0, n.size)
        val mode = if (isDir) "0000755\u0000" else "0000644\u0000"
        System.arraycopy(mode.toByteArray(), 0, hdr, 100, 8)
        System.arraycopy("0000000\u0000".toByteArray(), 0, hdr, 108, 8) // uid
        System.arraycopy("0000000\u0000".toByteArray(), 0, hdr, 116, 8) // gid
        val sizeOct = String.format("%011o", size) + "\u0000"
        System.arraycopy(sizeOct.toByteArray(), 0, hdr, 124, 12)
        val m = String.format("%011o", mtimeSec) + "\u0000"
        System.arraycopy(m.toByteArray(), 0, hdr, 136, 12)
        System.arraycopy("        ".toByteArray(), 0, hdr, 148, 8)
        hdr[156] = if (isDir) '5'.code.toByte() else '0'.code.toByte()
        System.arraycopy("ustar\u000000".toByteArray(), 0, hdr, 257, 8)
        var sum = 0
        for (b in hdr) sum += (b.toInt() and 0xFF)
        val chk = String.format("%06o\u0000 ", sum)
        System.arraycopy(chk.toByteArray(), 0, hdr, 148, 8)
        os.write(hdr)
    }

    private fun le32(b: ByteArray, off: Int, v: Int) {
        b[off] = (v and 0xFF).toByte(); b[off + 1] = ((v shr 8) and 0xFF).toByte()
        b[off + 2] = ((v shr 16) and 0xFF).toByte(); b[off + 3] = ((v shr 24) and 0xFF).toByte()
    }

    private fun le16(b: ByteArray, off: Int, v: Int) {
        b[off] = (v and 0xFF).toByte(); b[off + 1] = ((v shr 8) and 0xFF).toByte()
    }
}
