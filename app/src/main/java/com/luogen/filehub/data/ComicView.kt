package com.luogen.filehub.data

import android.content.Context
import com.github.junrar.Archive
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile

/**
 * 漫画包：.cbz( zip ) / .cbr( rar ) / .cbt( tar ) / .cb7 / .cba
 * 把里面的图片按名字自然排序解到缓存，然后按图片浏览，左右滑翻页。
 */
object ComicView {

    val EXT = setOf("cbz", "cbr", "cbt", "cb7", "cba", "cbz2", "cbr2")

    private val IMG = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "avif", "heic", "jxl")

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXT

    /** 返回解出来的图片路径列表（按页序），失败返回空 */
    fun pages(ctx: Context, f: File, limit: Int = 600): List<String> {
        val ext = f.name.substringAfterLast('.', "").lowercase()
        val names = ArrayList<String>()
        val dir = File(ctx.cacheDir, "comic/" + f.name.hashCode()).apply { mkdirs() }
        val out = ArrayList<String>()
        try {
            when (ext) {
                "cbz", "cbz2" -> {
                    ZipFile(f).use { zf ->
                        val entries = zf.entries().toList()
                            .filter { !it.isDirectory && it.name.substringAfterLast('.', "").lowercase() in IMG }
                        entries.forEach { names.add(it.name) }
                        val sorted = entries.sortedWith(compareBy({ naturalKey(it.name) })).take(limit)
                        for ((i, e) in sorted.withIndex()) {
                            val target = File(dir, String.format("%04d_", i) + File(e.name).name)
                            if (!target.exists()) {
                                zf.getInputStream(e).use { ins ->
                                    FileOutputStream(target).use { ins.copyTo(it) }
                                }
                            }
                            out.add(target.absolutePath)
                        }
                    }
                }
                "cbr", "cbr2" -> {
                    Archive(f).use { ar ->
                        val heads = ar.fileHeaders.filter {
                            !it.isDirectory && it.fileName.substringAfterLast('.', "").lowercase() in IMG
                        }
                        val sorted = heads.sortedWith(compareBy({ naturalKey(it.fileName) })).take(limit)
                        for ((i, h) in sorted.withIndex()) {
                            val target = File(dir, String.format("%04d_", i) + File(h.fileName).name)
                            if (!target.exists()) {
                                ar.getInputStream(h).use { ins ->
                                    FileOutputStream(target).use { ins.copyTo(it) }
                                }
                            }
                            out.add(target.absolutePath)
                        }
                    }
                }
                "cbt" -> {
                    TarArchiveInputStream(f.inputStream().buffered()).use { tin ->
                        var e = tin.nextEntry
                        val list = ArrayList<Pair<String, ByteArray>>()
                        while (e != null) {
                            if (!e.isDirectory && e.name.substringAfterLast('.', "").lowercase() in IMG) {
                                list.add(e.name to tin.readBytes())
                            }
                            e = tin.nextEntry
                        }
                        val sorted = list.sortedWith(compareBy({ naturalKey(it.first) })).take(limit)
                        for ((i, p) in sorted.withIndex()) {
                            val target = File(dir, String.format("%04d_", i) + File(p.first).name)
                            if (!target.exists()) FileOutputStream(target).use { it.write(p.second) }
                            out.add(target.absolutePath)
                        }
                    }
                }
                else -> return emptyList()
            }
        } catch (_: Throwable) {
            return out
        }
        return out
    }

    /** 名字里的数字按数值比较，第 2 页不会排到第 10 页后面 */
    private fun naturalKey(name: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < name.length) {
            val c = name[i]
            if (c.isDigit()) {
                var j = i
                while (j < name.length && name[j].isDigit()) j++
                sb.append(name.substring(i, j).toLongOrNull()?.let { String.format("%012d", it) } ?: name.substring(i, j))
                i = j
            } else {
                sb.append(c.lowercaseChar()); i++
            }
        }
        return sb.toString()
    }
}
