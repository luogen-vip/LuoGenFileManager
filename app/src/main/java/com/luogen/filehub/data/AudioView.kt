package com.luogen.filehub.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.util.Base64
import java.io.File
import kotlin.math.abs

/**
 * 音频预览：
 * - AIFF / AIFC / AU / WAV：自己读 PCM，画真实波形
 * - OPUS / OGG / FLAC / APE / WV / M4A / MP3：读时长、码率、标签、封面（波形需要解码，属于下一版）
 */
object AudioView {

    val PCM_EXT = setOf("aiff", "aif", "aifc", "au", "snd", "wav", "wave")
    val META_EXT = setOf("opus", "ogg", "oga", "flac", "ape", "wv", "m4a", "m4b", "mp3", "aac", "wma", "amr", "mka")

    fun supports(name: String): Boolean {
        val e = name.substringAfterLast('.', "").lowercase()
        return e in PCM_EXT || e in META_EXT || e in AudioBridge.EXT
    }

    fun page(ctx: Context, f: File): String? {
        val ext = f.name.substringAfterLast('.', "").lowercase()
        // AIFF/CAF 不做“猜波形”（它们的 PCM 布局和 WAV 不同），宁可返回空也不给一张错图
        if (ext == "aiff" || ext == "aif" || ext == "aifc" || ext == "caf") return null
        return if (ext in PCM_EXT) pcmPage(ctx, f, ext) else metaPage(ctx, f)
    }

    // ---------------- PCM 波形 ----------------
    private class PcmInfo(
        val channels: Int,
        val frames: Int,
        val bits: Int,
        val rate: Int,
        val data: ByteArray,
        val bigEndian: Boolean,
        val unsigned8: Boolean,
        val offset: Int
    )

    private fun pcmPage(ctx: Context, f: File, ext: String): String? {
        val info = try {
            when (ext) {
                "aiff", "aif", "aifc" -> readAiff(f)
                "au", "snd" -> readAu(f)
                else -> readWav(f)
            }
        } catch (_: Throwable) { null } ?: return null

        val bytesPer = info.bits / 8
        if (bytesPer <= 0 || info.channels <= 0) return null
        val frameBytes = bytesPer * info.channels
        val totalFrames = minOf(info.frames, (info.data.size - info.offset) / frameBytes.coerceAtLeast(1))
        if (totalFrames <= 0) return null
        val buckets = 480
        val step = (totalFrames / buckets).coerceAtLeast(1)
        val mins = FloatArray(buckets)
        val maxs = FloatArray(buckets)
        val count = IntArray(buckets)
        var fr = 0
        while (fr < totalFrames) {
            val b = (fr / step).coerceAtMost(buckets - 1)
            val at = info.offset + fr * frameBytes
            if (at + bytesPer > info.data.size) break
            val v = sampleAt(info.data, at, info.bits, info.bigEndian, info.unsigned8)
            if (count[b] == 0) { mins[b] = v; maxs[b] = v } else {
                if (v < mins[b]) mins[b] = v
                if (v > maxs[b]) maxs[b] = v
            }
            count[b]++
            fr += step
        }
        var peak = 0.001f
        for (i in 0 until buckets) peak = maxOf(peak, abs(mins[i]), abs(maxs[i]))

        val w = 1000f
        val h = 220f
        val sb = StringBuilder()
        sb.append("<!doctype html><html><head><meta charset=\"utf-8\">")
        sb.append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
        sb.append("<style>body{margin:0;padding:16px;background:#11141b;color:#d7dce6;font-family:sans-serif}")
        sb.append("h2{font-size:16px;margin:0 0 8px}.k{color:#8c93a8;font-size:12px;margin-bottom:14px;line-height:1.7}")
        sb.append("svg{display:block;width:100%;height:auto;background:#151a24;border-radius:12px}</style></head><body>")
        sb.append("<h2>").append(MailView.esc(f.name)).append("</h2>")
        val secs = totalFrames.toDouble() / info.rate.coerceAtLeast(1)
        sb.append("<div class=\"k\">").append(ext.uppercase()).append(" 无损音频 · ")
            .append(String.format("%.2f 秒", secs)).append(" · ").append(info.rate).append(" Hz · ")
            .append(info.channels).append(" 声道 · ").append(info.bits).append(" 位</div>")
        sb.append("<svg viewBox=\"0 0 ").append(w.toInt()).append(" ").append(h.toInt()).append("\">")
        sb.append("<line x1=\"0\" y1=\"110\" x2=\"1000\" y2=\"110\" stroke=\"#2a3243\" stroke-width=\"1\"/>")
        for (i in 0 until buckets) {
            if (count[i] == 0) continue
            val x = i * (w / buckets)
            val y1 = 110 - (maxs[i] / peak) * 100
            val y2 = 110 - (mins[i] / peak) * 100
            sb.append("<rect x=\"").append(String.format("%.1f", x)).append("\" y=\"")
                .append(String.format("%.1f", minOf(y1, y2))).append("\" width=\"")
                .append(String.format("%.1f", w / buckets - 0.6f)).append("\" height=\"")
                .append(String.format("%.1f", abs(y2 - y1).coerceAtLeast(1f)))
                .append("\" fill=\"#7fb2ff\"/>")
        }
        sb.append("</svg>")
        sb.append("<div class=\"k\" style=\"margin-top:12px\">这是文件里真实的 PCM 采样包络，不是装饰图。</div>")
        sb.append("<div class=\"w\" style=\"color:#ffcf8a\">这个格式系统播放器解不了，所以这里只给波形；想听声音可以点右上角分享，用能放它的播放器打开。</div>")
        sb.append("</body></html>")
        val dir = File(ctx.cacheDir, "audioview").apply { mkdirs() }
        val out = File(dir, "audio_${f.name.hashCode()}.html")
        out.writeText(sb.toString())
        return out.absolutePath
    }

    /** 给播放页画的包络条：PCM 格式直接算，压过的格式交给 AudioPeaks 解码 */
    fun pcmPeaks(f: File, buckets: Int = 180): FloatArray? {
        val ext = f.name.substringAfterLast('.', "").lowercase()
        val info = try {
            when (ext) {
                "aiff", "aif", "aifc" -> readAiff(f)
                "au", "snd" -> readAu(f)
                else -> readWav(f)
            }
        } catch (_: Throwable) { null } ?: return null
        val bytesPer = info.bits / 8
        if (bytesPer <= 0 || info.channels <= 0) return null
        val frameBytes = bytesPer * info.channels
        val totalFrames = minOf(info.frames, (info.data.size - info.offset) / frameBytes.coerceAtLeast(1))
        if (totalFrames <= 0) return null
        val per = (totalFrames / buckets).coerceAtLeast(1)
        val stride = (per / 48).coerceAtLeast(1)
        val out = FloatArray(buckets)
        var fr = 0
        while (fr < totalFrames) {
            val b = (fr / per).coerceIn(0, buckets - 1)
            val at = info.offset + fr * frameBytes
            if (at + bytesPer > info.data.size) break
            val v = abs(sampleAt(info.data, at, info.bits, info.bigEndian, info.unsigned8))
            if (v > out[b]) out[b] = v
            fr += stride
        }
        var peak = 0f
        for (v in out) if (v > peak) peak = v
        if (peak <= 0.0001f) return null
        for (i in out.indices) out[i] = (out[i] / peak).coerceIn(0f, 1f)
        return out
    }

    /** 这些格式系统解码器基本都能放，直接进播放器而不是只给一页文字 */
    private val PLAYABLE_EXT = setOf(
        "mp3", "m4a", "m4b", "aac", "flac", "ogg", "oga", "opus",
        "wav", "wave", "amr", "mka", "m4r", "3gp", "mp2", "mpeg3",
        // 这几个也是 ExoPlayer 能直接解的（3ga/awb 是 amr 家族，spx 是 ogg 家族，mp1/mpga 是老 MPEG 音频）
        "3ga", "awb", "mp1", "mpga",
        // 未压缩 PCM 的 AIFF / CAF 走 PcmBridge 转 WAV 后播放（真支持，不是假放行）
        "aiff", "aif", "aifc", "caf",
        // 后缀写错成 ogv/ogm/ogx 的纯音频 Ogg：类型判定已经按包头改成 AUDIO，这里放行
        "ogv", "ogm", "ogx"
    )

    fun playable(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in PLAYABLE_EXT

    private fun sampleAt(b: ByteArray, at: Int, bits: Int, bigEndian: Boolean, unsigned8: Boolean): Float = when (bits) {
        8 -> ((if (unsigned8) (b[at].toInt() and 0xFF) - 128 else b[at].toInt()).toFloat()) / 128f
        16 -> {
            val lo: Int
            val hi: Int
            if (bigEndian) { hi = b[at].toInt(); lo = b[at + 1].toInt() and 0xFF }
            else { lo = b[at].toInt() and 0xFF; hi = b[at + 1].toInt() }
            (((hi shl 8) or lo).toShort()).toFloat() / 32768f
        }
        24 -> {
            var v = 0
            if (bigEndian) {
                v = ((b[at].toInt() and 0xFF) shl 16) or ((b[at + 1].toInt() and 0xFF) shl 8) or (b[at + 2].toInt() and 0xFF)
            } else {
                v = ((b[at + 2].toInt() and 0xFF) shl 16) or ((b[at + 1].toInt() and 0xFF) shl 8) or (b[at].toInt() and 0xFF)
            }
            if (v and 0x800000 != 0) v = v or -0x1000000
            v.toFloat() / 8388608f
        }
        32 -> {
            val v = if (bigEndian) be32(b, at) else le32(b, at)
            v.toFloat() / 2147483648f
        }
        else -> 0f
    }

    private fun readAiff(f: File): PcmInfo? {
        if (f.length() > 128L * 1024 * 1024) return null
        val b = f.readBytes()
        if (b.size < 54) return null
        if (ascii(b, 0, 4) != "FORM") return null
        var p = 12
        var channels = 2
        var frames = 0
        var bits = 16
        var rate = 44100
        var dataStart = -1
        var dataLen = 0
        while (p + 8 <= b.size) {
            val id = ascii(b, p, 4)
            val len = be32(b, p + 4)
            if (len < 0) break
            when (id) {
                "COMM" -> {
                    channels = be16(b, p + 8)
                    frames = be32(b, p + 10)
                    bits = be16(b, p + 14)
                    rate = extended80(b, p + 16).toInt().coerceIn(1, 384000)
                }
                "SSND" -> {
                    val off = be32(b, p + 8)
                    dataStart = p + 16 + off
                    dataLen = len - 8 - off
                }
            }
            p += 8 + len + (len and 1)
        }
        if (dataStart < 0 || dataStart >= b.size) return null
        if (frames <= 0) frames = ((minOf(b.size, dataStart + dataLen) - dataStart) / ((bits / 8) * channels.coerceAtLeast(1)))
        val data = b.copyOfRange(dataStart, minOf(b.size, dataStart + if (dataLen > 0) dataLen else b.size - dataStart))
        return PcmInfo(channels, frames, bits, rate, data, true, false, 0)
    }

    private fun readAu(f: File): PcmInfo? {
        if (f.length() > 128L * 1024 * 1024) return null
        val b = f.readBytes()
        if (b.size < 24) return null
        if (ascii(b, 0, 4) != ".snd") return null
        val offset = be32(b, 4)
        val size = be32(b, 8)
        val enc = be32(b, 12)   // 1=μ-law 2=8bit 线性 3=16bit 4=24bit 5=32bit
        val rate = be32(b, 16)
        val ch = be32(b, 20)
        val start = offset.coerceIn(0, b.size)
        val end = if (size > 0) minOf(b.size, start + size) else b.size
        val rawData = b.copyOfRange(start, end)
        var bits = 16
        var data = rawData
        var unsigned8 = false
        when (enc) {
            1 -> { bits = 16; data = ulawToPcm16(rawData) }
            2 -> { bits = 8; unsigned8 = false }
            3 -> bits = 16
            4 -> bits = 24
            5 -> bits = 32
            else -> bits = 16
        }
        val frames = data.size / ((bits / 8) * ch.coerceAtLeast(1))
        return PcmInfo(ch.coerceIn(1, 8), frames, bits, rate.coerceIn(1, 384000), data, true, unsigned8, 0)
    }

    /** G.711 μ-law → 16bit 有符号 PCM（大端，和 .au 其它整数一致） */
    private fun ulawToPcm16(src: ByteArray): ByteArray {
        val out = ByteArray(src.size * 2)
        for (i in src.indices) {
            val u = src[i].toInt() and 0xFF
            val sign = u and 0x80
            val exp = (u shr 4) and 0x07
            val mant = u and 0x0F
            var s = ((mant shl 3) + 0x84) shl exp
            s -= 0x84
            if (sign != 0) s = -s
            val v = s.coerceIn(-32768, 32767)
            out[i * 2] = ((v shr 8) and 0xFF).toByte()
            out[i * 2 + 1] = (v and 0xFF).toByte()
        }
        return out
    }

    private fun readWav(f: File): PcmInfo? {
        if (f.length() > 128L * 1024 * 1024) return null
        val b = f.readBytes()
        if (b.size < 44) return null
        if (ascii(b, 0, 4) != "RIFF" || ascii(b, 8, 4) != "WAVE") return null
        var p = 12
        var ch = 2; var bits = 16; var rate = 44100; var start = -1; var len = 0
        while (p + 8 <= b.size) {
            val id = ascii(b, p, 4)
            val sz = le32(b, p + 4)
            if (sz < 0) break
            when (id) {
                "fmt " -> { ch = le16(b, p + 10); rate = le32(b, p + 12); bits = le16(b, p + 22) }
                "data" -> { start = p + 8; len = sz }
            }
            p += 8 + sz + (sz and 1)
        }
        if (start < 0) return null
        val data = b.copyOfRange(start, minOf(b.size, start + len))
        val frames = data.size / ((bits / 8) * ch.coerceAtLeast(1))
        return PcmInfo(ch.coerceIn(1, 8), frames, bits, rate.coerceIn(1, 384000), data, false, bits == 8, 0)
    }

    // ---------------- 元数据 + 封面 ----------------
    private fun metaPage(ctx: Context, f: File): String? {
        val mmr = MediaMetadataRetriever()
        var duration = 0L
        var bitrate = ""
        var title = ""
        var artist = ""
        var album = ""
        var cover: ByteArray? = null
        try {
            mmr.setDataSource(f.absolutePath)
            duration = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            bitrate = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE) ?: ""
            title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: ""
            artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: ""
            album = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM) ?: ""
            cover = mmr.embeddedPicture
        } catch (_: Throwable) {
        } finally {
            try { mmr.release() } catch (_: Throwable) {}
        }
        if (duration <= 0 && cover == null && title.isBlank()) return null
        val sb = StringBuilder()
        sb.append("<!doctype html><html><head><meta charset=\"utf-8\">")
        sb.append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
        sb.append("<style>body{margin:0;padding:16px;background:#11141b;color:#d7dce6;font-family:sans-serif}")
        sb.append("h2{font-size:16px;margin:0 0 10px}.k{color:#8c93a8;font-size:12px;line-height:1.8}")
        sb.append("img{width:100%;border-radius:14px;margin-bottom:14px;display:block}")
        sb.append(".w{color:#ffcf8a;font-size:12.5px;margin-top:14px;line-height:1.7}</style></head><body>")
        if (cover != null && cover.isNotEmpty()) {
            val b64 = Base64.encodeToString(cover, Base64.NO_WRAP)
            sb.append("<img src=\"data:image/jpeg;base64,").append(b64).append("\"/>")
        }
        sb.append("<h2>").append(MailView.esc(title.ifBlank { f.name })).append("</h2>")
        if (artist.isNotBlank()) sb.append("<div class=\"k\">艺术家：").append(MailView.esc(artist)).append("</div>")
        if (album.isNotBlank()) sb.append("<div class=\"k\">专辑：").append(MailView.esc(album)).append("</div>")
        if (duration > 0) sb.append("<div class=\"k\">时长：").append(fmtMs(duration)).append("</div>")
        if (bitrate.isNotBlank()) sb.append("<div class=\"k\">码率：").append(bitrate.toLongOrNull()?.div(1000) ?: bitrate).append(" kbps</div>")
        sb.append("<div class=\"k\">大小：").append(f.length() / 1024).append(" KB</div>")
        sb.append("<div class=\"w\">这个格式系统播放器解不了，先给你标签和封面；点右上角分享可以用别的播放器打开。</div>")
        sb.append("</body></html>")
        val dir = File(ctx.cacheDir, "audioview").apply { mkdirs() }
        val out = File(dir, "meta_${f.name.hashCode()}.html")
        out.writeText(sb.toString())
        return out.absolutePath
    }

    private fun fmtMs(ms: Long): String {
        val s = ms / 1000
        return "${s / 60}:${String.format("%02d", s % 60)}"
    }

    private fun ascii(b: ByteArray, off: Int, len: Int): String =
        if (off + len <= b.size) String(b, off, len, Charsets.ISO_8859_1) else ""

    private fun be16(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)

    private fun be32(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or
            ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)

    private fun le16(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    private fun le32(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)

    /** AIFF 的 80 位扩展精度采样率 */
    private fun extended80(b: ByteArray, o: Int): Double {
        val exp = (((b[o].toInt() and 0x7F) shl 8) or (b[o + 1].toInt() and 0xFF)) - 16383
        val hi = be32(b, o + 2).toLong() and 0xFFFFFFFFL
        val lo = be32(b, o + 6).toLong() and 0xFFFFFFFFL
        val mant = (hi.toDouble() * 4294967296.0 + lo.toDouble())
        return mant * Math.pow(2.0, (exp - 63).toDouble())
    }
}
