package com.luogen.filehub.data

import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import java.io.File

/**
 * 音频“能不能播”的判定 + 桥接。
 *
 * 目标：别把放不了的音频丢进播放器显示 00:00 黑着不动。
 *  - AIFF/AIFC、CAF 里的未压缩 PCM：真支持（转成同数据 WAV 播放）
 *  - WMA/WMV(ASF 封装)、SPX(Speex)、CAF 里的 ALAC/AAC、ALAC 等：明确讲清楚为什么放不了
 *  - 其余格式再用系统读取器看轨道 + 查有没有对应解码器
 */
object AudioBridge {

    /** 明确放不了（不用再交给播放器试）：WMA/WMV(ASF)、SPX、ALAC、压缩的 CAF/AIFC */
    fun hardBlocked(f: File): Boolean {
        val ext = f.name.substringAfterLast('.', "").lowercase()
        when (ext) {
            "wma", "wmv", "asf", "spx", "alac" -> return true
        }
        if (ext in EXT) return !PcmBridge.canBridge(f)
        return false
    }

    /** 名字层面就可以进播放器/桥接的扩展名 */
    val EXT = setOf("aiff", "aif", "aifc", "caf")

    // 结果按「路径+大小+修改时间」缓存：同一首歌反复点不用每次去读头/查解码器
    private val cache = HashMap<String, String?>()
    private val lock = Any()

    /** null = 能播；非 null = 不能播的中文原因 */
    fun reason(f: File): String? = synchronized(lock) {
        val key = f.absolutePath + "|" + f.length() + "|" + f.lastModified()
        if (cache.containsKey(key)) return cache[key]
        val r = reasonUncached(f)
        if (cache.size > 200) cache.clear()
        cache[key] = r
        return r
    }

    private fun reasonUncached(f: File): String? {
        val ext = f.name.substringAfterLast('.', "").lowercase()
        // 名字上就已知系统放不了的
        when (ext) {
            "wma", "wmv", "asf" ->
                return "WMA/WMV 用的是 ASF 封装，内置播放器没有这个解封装器，放不了（可以分享出去用电脑转成 MP3）"
            "spx" ->
                return "SPX 是 Speex 编码，安卓系统没有 Speex 解码器，内置播放器放不了（可分享或转码）"
            "alac" ->
                return "ALAC 无损编码安卓没有通用解码器，放不了（可分享或转码）"
        }
        if (ext in EXT) {
            return if (PcmBridge.canBridge(f)) null
            else when (ext) {
                "caf" -> "这个 CAF 里不是未压缩 PCM（多半是 ALAC/AAC），系统解不了，放不了（可分享或转码）"
                else -> "这个 AIFF 是压缩编码（AIFC 里的 IMA4/μ-law 等），系统解不了，放不了（可分享或转码）"
            }
        }
        if (f.length() <= 0L) return "这个音频是 0 字节的空文件，播放不了"
        // 其余格式：看系统能不能读出音频轨、有没有解码器
        var ex: MediaExtractor? = null
        return try {
            ex = MediaExtractor()
            ex.setDataSource(f.absolutePath)
            var mime: String? = null
            for (i in 0 until ex.trackCount) {
                val m = try { ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) } catch (_: Throwable) { null }
                if (m != null && m.startsWith("audio/")) { mime = m; break }
            }
            when {
                mime == null -> "这个文件里没有音频轨，播放器放不了"
                !hasDecoder(mime) -> "系统没有 $mime 的解码器，内置播放器放不了（可分享或转码）"
                else -> null
            }
        } catch (_: Throwable) {
            "系统读不出这个音频容器（多半是不支持的封装/编码），内置播放器放不了（可分享或转码）"
        } finally {
            try { ex?.release() } catch (_: Throwable) {}
        }
    }


    // 播放器 READY 时 duration 偶尔还是 TIME_UNSET（AMR、部分短视频/录音常见）。
    // 这里用系统读取器补一个真实时长，只用于显示，绝不拿它判断文件损坏。
    private val durationCache = HashMap<String, Long>()
    private val durationLock = Any()

    fun durationMs(f: File): Long = synchronized(durationLock) {
        val key = f.absolutePath + "|" + f.length() + "|" + f.lastModified()
        durationCache[key]?.let { return it }
        var ms = 0L
        try {
            val ex = MediaExtractor()
            try {
                ex.setDataSource(f.absolutePath)
                for (i in 0 until ex.trackCount) {
                    val fmt = ex.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                    if (!mime.startsWith("audio/")) continue
                    if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                        ms = fmt.getLong(MediaFormat.KEY_DURATION) / 1000L
                    }
                    break
                }
            } finally {
                try { ex.release() } catch (_: Throwable) {}
            }
            if (ms <= 0L) {
                val mmr = MediaMetadataRetriever()
                try {
                    mmr.setDataSource(f.absolutePath)
                    ms = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                } finally {
                    try { mmr.release() } catch (_: Throwable) {}
                }
            }
        } catch (_: Throwable) {
            ms = 0L
        }
        if (durationCache.size > 200) durationCache.clear()
        durationCache[key] = ms.coerceAtLeast(0L)
        ms.coerceAtLeast(0L)
    }

    /** 准备可播放路径：PCM 容器先桥接成 WAV，其余原样返回 */
    fun prepare(ctx: android.content.Context, f: File): File {
        if (f.name.substringAfterLast('.', "").lowercase() in EXT) {
            PcmBridge.prepare(ctx, f)?.let { return it }
        }
        return f
    }

    private fun hasDecoder(mime: String): Boolean = try {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        list.codecInfos.any { info ->
            !info.isEncoder && info.supportedTypes.any { it.equals(mime, true) }
        }
    } catch (_: Throwable) {
        // 查不到就放行，让播放器自己去试；总比一律拦死好
        true
    }
}
