package com.luogen.filehub.data

import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File

/**
 * 视频“能不能播”的预检。
 *
 * 目的很直接：与其把放不了的视频丢给 ExoPlayer 显示黑屏 + 00:00，
 * 不如提前判断出来，用中文告诉用户为什么放不了（编码 / 容器不支持），
 * 再给「详情」「下一个」这些出口。返回 null 表示可以交给播放器。
 */
object VideoProbe {

    /** media3(ExoPlayer) 本身没有这些容器的解封装器，交给它只会黑屏 */
    private val NO_DEMUX_EXT = setOf(
        "avi", "rmvb", "rm", "asf", "wmv", "vob", "mpg", "mpeg", "m1v", "m2v",
        "mpv", "m2p", "dv", "mxf", "wtv", "nsv", "amv", "mve", "fli", "flc",
        "rpl", "bik", "bk2", "usm", "y4m", "ivf"
    )

    /** 系统里基本没有解码器的编码 */
    private val NO_CODEC_MIME = setOf(
        "video/theora", "video/x-theora", "video/x-pn-realvideo",
        "video/x-ms-wmv", "video/x-msvideo", "video/mpeg2"
    )

    fun unsupportedReason(f: File): String? {
        val ext = f.name.substringAfterLast('.', "").lowercase()
        // Ogg 家族先按包头判断：Theora 视频安卓没有解码器
        if (ext in OggProbe.EXT && OggProbe.isOgg(f)) {
            if (OggProbe.kind(f) == com.luogen.filehub.model.Cat.VIDEO) {
                return "这是 Ogg Theora 视频，安卓系统没有 Theora 解码器，内置播放器放不了（可分享或在电脑上转成 MP4）"
            }
        }
        if (ext in NO_DEMUX_EXT) {
            return "安卓内置播放器不支持 ${ext.uppercase()} 这个容器（没有对应的解封装器），可以分享出去用电脑播放/转码"
        }
        // 再用系统读取器看一眼轨道：读不出来 / 视频编码明确不支持，都提前拦住
        var ex: MediaExtractor? = null
        return try {
            ex = MediaExtractor()
            ex.setDataSource(f.absolutePath)
            var videoMime: String? = null
            for (i in 0 until ex.trackCount) {
                val mime = try { ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) } catch (_: Throwable) { null }
                if (mime != null && mime.startsWith("video/")) { videoMime = mime; break }
            }
            if (videoMime == null) {
                "这个文件里没有视频轨（可能只是纯音频），已按音频处理"
            } else if (videoMime in NO_CODEC_MIME) {
                "系统没有 $videoMime 的解码器，内置播放器放不了（可分享或转码）"
            } else null
        } catch (_: Throwable) {
            "系统读不出这个视频容器（多半是不支持的编码/封装，比如 Ogg Theora、RMVB），内置播放器放不了"
        } finally {
            try { ex?.release() } catch (_: Throwable) {}
        }
    }
}
