package com.luogen.filehub.data

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import kotlin.math.abs

/**
 * 音频波形包络：能解码的就真解码（MediaCodec），解不动的再退回自己读 PCM。
 * 只取前若干秒，够画一条 1000px 宽的条就够了，不会把整首歌解完。
 */
object AudioPeaks {

    /** 返回长度 = buckets 的 0~1 包络；失败返回 null */
    fun compute(ctx: android.content.Context, f: File, buckets: Int = 180): FloatArray? {
        val viaCodec = try { viaCodec(f, buckets) } catch (_: Throwable) { null }
        if (viaCodec != null) return viaCodec
        return try { AudioView.pcmPeaks(f, buckets) } catch (_: Throwable) { null }
    }

    private fun viaCodec(f: File, buckets: Int): FloatArray? {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(f.absolutePath)
            var track = -1
            var format: MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val fm = ex.getTrackFormat(i)
                val mime = fm.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) { track = i; format = fm; break }
            }
            if (track < 0 || format == null) return null
            ex.selectTrack(track)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            val rate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            val channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2

            val dec = MediaCodec.createDecoderByType(mime)
            codec = dec
            dec.configure(format, null, null, 0)
            dec.start()

            val out = FloatArray(buckets)
            val info = MediaCodec.BufferInfo()
            var totalFrames = 0L
            var finished = false
            var inputDone = false
            // 最多解 30 秒，超出就不画了（波形只是示意包络）
            val capFrames = 30L * rate
            val deadline = System.currentTimeMillis() + 6000
            while (!finished && System.currentTimeMillis() < deadline) {
                if (!inputDone) {
                    val inIdx = dec.dequeueInputBuffer(8000)
                    if (inIdx >= 0) {
                        val buf = dec.getInputBuffer(inIdx) ?: ByteArray(0).let { java.nio.ByteBuffer.allocate(0) }
                        val sz = ex.readSampleData(buf, 0)
                        if (sz < 0) {
                            dec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            dec.queueInputBuffer(inIdx, 0, sz, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                when (val oi = dec.dequeueOutputBuffer(info, 8000)) {
                    MediaCodec.INFO_TRY_AGAIN_LATER -> {}
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {}
                    else -> if (oi >= 0) {
                        if (info.size > 0) {
                            val ob = dec.getOutputBuffer(oi)
                            if (ob != null) {
                                ob.position(info.offset)
                                ob.limit(info.offset + info.size)
                                val sb = ob.asShortBuffer()
                                val n = sb.remaining()
                                val frames = n / channels.coerceAtLeast(1)
                                for (k in 0 until frames) {
                                    var acc = 0f
                                    for (c in 0 until channels) {
                                        if (sb.hasRemaining()) acc += abs(sb.get().toFloat())
                                    }
                                    val v = acc / channels.coerceAtLeast(1) / 32768f
                                    val b = if (durationUs > 0)
                                        ((info.presentationTimeUs.toDouble() / durationUs) * buckets).toInt()
                                    else ((totalFrames.toDouble() / capFrames) * buckets).toInt()
                                    if (b in 0 until buckets && v > out[b]) out[b] = v
                                    totalFrames++
                                }
                            }
                        }
                        dec.releaseOutputBuffer(oi, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) finished = true
                        if (totalFrames > capFrames) finished = true
                    }
                }
            }
            var peak = 0f
            for (v in out) if (v > peak) peak = v
            if (peak <= 0.0001f) return null
            for (i in out.indices) out[i] = (out[i] / peak).coerceIn(0f, 1f)
            return out
        } finally {
            try { codec?.stop() } catch (_: Throwable) {}
            try { codec?.release() } catch (_: Throwable) {}
            try { ex.release() } catch (_: Throwable) {}
        }
    }
}
