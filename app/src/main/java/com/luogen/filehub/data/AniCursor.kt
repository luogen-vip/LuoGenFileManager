package com.luogen.filehub.data

import android.graphics.Bitmap
import java.io.File

/**
 * Windows 动态光标 .ani：RIFF/ACON 里塞了一串 ICO 帧。
 * 这里把每一帧解出来缓存成 PNG，交给图片查看器按多图浏览（左右滑就是动起来的样子）。
 */
object AniCursor {

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() == "ani"

    /** 返回帧文件列表（已缓存），失败返回空 */
    fun framesToCache(ctx: android.content.Context, f: File, maxFrames: Int = 120): List<String> {
        return try {
            if (f.length() > 32L * 1024 * 1024) return emptyList()
            val data = f.readBytes()
            if (data.size < 32) return emptyList()
            if (String(data, 0, 4, Charsets.ISO_8859_1) != "RIFF") return emptyList()
            if (String(data, 8, 4, Charsets.ISO_8859_1) != "ACON") return emptyList()
            var p = 12
            var rate = 6
            val icons = ArrayList<ByteArray>()
            while (p + 8 <= data.size) {
                val id = String(data, p, 4, Charsets.ISO_8859_1)
                val size = leInt(data, p + 4)
                if (size < 0 || p + 8 + size > data.size) break
                val body = p + 8
                when (id) {
                    "rate" -> if (size >= 4) rate = leInt(data, body).coerceIn(1, 60)
                    "LIST" -> {
                        if (size >= 4 && String(data, body, 4, Charsets.ISO_8859_1) == "fram") {
                            var q = body + 4
                            val end = body + size
                            while (q + 8 <= end) {
                                val sid = String(data, q, 4, Charsets.ISO_8859_1)
                                val ssize = leInt(data, q + 4)
                                if (ssize <= 0 || q + 8 + ssize > end) break
                                if (sid == "icon") icons.add(data.copyOfRange(q + 8, q + 8 + ssize))
                                q += 8 + ssize + (ssize and 1)
                            }
                        }
                    }
                }
                p = body + size + (size and 1)
            }
            if (icons.isEmpty()) return emptyList()
            val dir = File(ctx.cacheDir, "ani")
            if (!dir.exists()) dir.mkdirs()
            val out = ArrayList<String>()
            for ((i, bytes) in icons.withIndex()) {
                if (i >= maxFrames) break
                val bmp = IcoDecoder.decodeBytes(bytes) ?: continue
                val file = File(dir, f.name.hashCode().toString() + "_" + i + ".png")
                java.io.FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bmp.recycle()
                out.add(file.absolutePath)
            }
            // 顺着把帧率也暴露给界面
            lastRate = rate
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /** 上次解析到的帧间隔（jiffies，1/60 秒） */
    var lastRate: Int = 6

    private fun leInt(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)
}
