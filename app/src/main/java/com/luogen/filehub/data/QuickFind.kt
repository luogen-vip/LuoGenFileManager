package com.luogen.filehub.data

import android.os.Environment
import com.luogen.filehub.model.Cat
import com.luogen.filehub.model.FileItem
import java.io.File

/**
 * 分类搜索的兜底：媒体库索引有延迟（刚下载的文件 mediaStore 里还没有），
 * 所以搜索时除了搜内存里的列表，再真的去磁盘上按名字扫一遍，保证「文件明明在，却搜不到」不会发生。
 */
object QuickFind {

    fun dirsFor(cat: Cat): List<File> {
        val down = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val root = Environment.getExternalStorageDirectory()
        return when (cat) {
            Cat.DOWNLOAD -> listOf(down, File(root, "Download"), File(root, "下载"), File(root, "BaiduNetdisk"), File(root, "Quark"))
            Cat.DOC -> listOf(root)
            Cat.ARCHIVE, Cat.FILE -> listOf(root)
            else -> listOf(root)
        }.filter { it.exists() }
    }

    fun search(cat: Cat, q: String, limit: Int = 400): List<FileItem> {
        if (q.isBlank()) return emptyList()
        val needle = q.trim()
        val out = ArrayList<FileItem>()
        var dirs = 0
        val skip = setOf("Android", ".trash", "LOST.DIR", "System Volume Information", ".thumbnails", ".cache")
        for (rootDir in dirsFor(cat)) {
            val stack = ArrayDeque<Pair<File, Int>>()
            stack.addLast(rootDir to 0)
            while (stack.isNotEmpty() && out.size < limit) {
                val (dir, depth) = stack.removeLast()
                dirs++
                if (dirs > 12000) break
                val list = try { dir.listFiles() } catch (_: Throwable) { null } ?: continue
                for (f in list) {
                    val name = f.name
                    if (f.isDirectory) {
                        if (depth < 8 && name !in skip && !name.startsWith(".")) stack.addLast(f to depth + 1)
                    } else {
                        if (name.contains(needle, true)) {
                            val ext = name.substringAfterLast('.', "")
                            val catOf = try { TypeDetect.catOf(name) } catch (_: Throwable) { Cat.FILE }
                            if (cat == Cat.DOWNLOAD || cat == Cat.FILE || catOf == cat) {
                                out.add(
                                    FileItem(
                                        path = f.absolutePath, name = name, size = f.length(),
                                        modified = f.lastModified(), isDir = false, mime = "",
                                        extra = ext
                                    )
                                )
                            }
                        }
                        if (out.size >= limit) break
                    }
                }
            }
            if (out.size >= limit) break
        }
        return out
    }
}
