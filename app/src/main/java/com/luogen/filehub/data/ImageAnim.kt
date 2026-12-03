package com.luogen.filehub.data

import java.io.File

/**
 * 动图判定：不看后缀看内容。
 * GIF87a/GIF89a、APNG（PNG 里带 acTL 块）、动画 WebP（RIFF 里带 ANIM 或 VP8X 动画标志）。
 */
object ImageAnim {

    fun isAnimated(path: String): Boolean {
        val f = File(path)
        if (!f.exists() || f.length() < 16) return false
        val ext = path.substringAfterLast('.', "").lowercase()
        if (ext !in setOf("gif", "gifv", "apng", "webp", "png", "awebp")) return false
        return try {
            java.io.FileInputStream(f).use { ins ->
                val head = ByteArray(64 * 1024)
                var n = 0
                while (n < head.size) {
                    val r = ins.read(head, n, head.size - n)
                    if (r <= 0) break
                    n += r
                }
                val s = String(head, 0, n, Charsets.ISO_8859_1)
                when {
                    s.startsWith("GIF87a") || s.startsWith("GIF89a") -> true
                    s.startsWith("\u0089PNG") -> s.contains("acTL")
                    s.startsWith("RIFF") && s.length > 16 && s.substring(8, 12) == "WEBP" ->
                        s.contains("ANIM") || (s.contains("VP8X") && (head.getOrNull(20)?.toInt()?.and(0x02) ?: 0) != 0)
                    else -> false
                }
            }
        } catch (_: Throwable) {
            false
        }
    }
}
