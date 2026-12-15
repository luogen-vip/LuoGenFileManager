package com.luogen.filehub.data

import android.content.Context
import java.io.File

/**
 * 相机 RAW（CR3/CR2/ARW/NEF/DNG/ORF/RW2/RAF/PEF/SRW）：
 * 这些文件里几乎都嵌了一张全尺寸 JPEG 预览图，直接把它挖出来显示，比等 RAW 解码快得多。
 */
object RawView {

    val EXT = setOf("cr3", "cr2", "arw", "nef", "dng", "orf", "rw2", "raf", "pef", "srw", "3fr", "iiq", "x3f")

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXT

    /** 抽出内嵌 JPEG，返回缓存里的图片路径列表（大的在前） */
    fun extract(ctx: Context, f: File): List<String> {
        val len = f.length()
        if (len <= 0) return emptyList()
        val size = len.coerceAtMost(160L * 1024 * 1024).toInt()
        val buf = ByteArray(size)
        try {
            java.io.RandomAccessFile(f, "r").use { it.readFully(buf) }
        } catch (_: Throwable) {
            return emptyList()
        }
        val found = ArrayList<Triple<Int, Int, Int>>() // start, end, size
        var i = 0
        while (i + 3 < buf.size) {
            if ((buf[i].toInt() and 0xFF) == 0xFF && (buf[i + 1].toInt() and 0xFF) == 0xD8 &&
                (buf[i + 2].toInt() and 0xFF) == 0xFF
            ) {
                // 往后找 EOI
                var j = i + 2
                var end = -1
                while (j + 1 < buf.size) {
                    if ((buf[j].toInt() and 0xFF) == 0xFF && (buf[j + 1].toInt() and 0xFF) == 0xD9) {
                        end = j + 2
                        break
                    }
                    j++
                }
                if (end > i) {
                    val sz = end - i
                    if (sz > 8 * 1024) found.add(Triple(i, end, sz))
                    // 无论这张是不是有效预览，都跳过整段；否则小缩略图会
                    // 让外层从 i+1 重新往后找 EOI，最坏退化成 O(n²)
                    i = end
                    continue
                } else {
                    break
                }
            }
            i++
        }
        if (found.isEmpty()) return emptyList()
        val dir = File(ctx.cacheDir, "rawpreview").apply { mkdirs() }
        val base = f.name.substringBeforeLast('.')
        return found.sortedByDescending { it.third }.take(3).mapIndexed { idx, t ->
            val out = File(dir, "${base}_${idx}.jpg")
            try {
                java.io.FileOutputStream(out).use { os -> os.write(buf, t.first, t.second - t.first) }
            } catch (_: Throwable) {}
            out.absolutePath
        }.filter { File(it).length() > 0 }
    }
}
