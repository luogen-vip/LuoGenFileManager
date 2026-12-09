package com.luogen.filehub.data

import com.luogen.filehub.model.Cat
import java.io.File
import java.io.RandomAccessFile

/**
 * Ogg 家族探测：ogg / oga / ogv / ogx / ogm / opus / spx 都是同一个容器格式，
 * 里面装的可能是音频（Vorbis / Opus / Speex / FLAC），也可能是视频（Theora）。
 * 后缀经常被改名改错，所以按包头里的编码标记来判断到底该进哪一个查看器。
 */
object OggProbe {

    val EXT = setOf("ogg", "oga", "ogv", "ogx", "ogm", "opus", "spx")

    private val AUDIO_MARKS = listOf("vorbis", "OpusHead", "Speex", "OpusTags", "fLaC", "FLAC")
    private val VIDEO_MARKS = listOf("theora", "Theora", "OVP80", "daala", "VP8", "VP9", "AV1")

    /** 是不是 Ogg 容器（头 4 字节 OggS） */
    fun isOgg(f: File): Boolean = try {
        if (f.length() < 4) false
        RandomAccessFile(f, "r").use { raf ->
            val b = ByteArray(4)
            raf.readFully(b)
            b[0] == 'O'.code.toByte() && b[1] == 'g'.code.toByte() &&
                b[2] == 'g'.code.toByte() && b[3] == 'S'.code.toByte()
        }
    } catch (_: Throwable) {
        false
    }

    /** 包内到底是视频还是音频；不是 Ogg 或认不出时返回 null */
    fun kind(f: File): Cat? {
        if (!isOgg(f)) return null
        val head = readHead(f, 512 * 1024)
        if (head.isEmpty()) return null
        // 先认视频：同一份文件里两种标记都出现时，视频优先（否则会当音频播，画面全黑）
        for (m in VIDEO_MARKS) if (contains(head, m)) return Cat.VIDEO
        for (m in AUDIO_MARKS) if (contains(head, m)) return Cat.AUDIO
        return null
    }

    /** 这个 Ogg 里有没有视频轨（Theora 等）——系统播放器放不了，需要单独提示 */
    fun hasVideoTrack(f: File): Boolean = kind(f) == Cat.VIDEO

    private fun contains(data: ByteArray, s: String): Boolean {
        val p = s.toByteArray(Charsets.US_ASCII)
        if (p.isEmpty() || data.size < p.size) return false
        outer@ for (i in 0..(data.size - p.size)) {
            for (j in p.indices) if (data[i + j] != p[j]) continue@outer
            return true
        }
        return false
    }

    private fun readHead(f: File, max: Int): ByteArray = try {
        val len = minOf(f.length(), max.toLong()).toInt()
        if (len <= 0) ByteArray(0) else {
            val b = ByteArray(len)
            RandomAccessFile(f, "r").use { raf -> raf.readFully(b) }
            b
        }
    } catch (_: Throwable) {
        ByteArray(0)
    }
}
