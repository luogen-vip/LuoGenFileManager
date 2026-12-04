package com.luogen.filehub.data

import android.os.Environment
import com.luogen.filehub.model.FileItem
import java.io.File

/**
 * 文件夹索引：MediaStore 只索引文件和媒体，**根本不收录文件夹**，
 * 所以全局搜索里一直搜不到文件夹（尤其是刚新建的）。
 * 这里自己走一遍外部存储，把目录名缓存下来，搜索时直接按名字匹配。
 */
object DirIndex {
    private const val TTL = 8_000L
    private const val MAX_DIRS = 30_000
    private const val MAX_DEPTH = 6

    private var at = 0L
    private var cache: List<FileItem> = emptyList()

    fun invalidate() {
        at = 0L
    }

    private fun build() {
        val now = System.currentTimeMillis()
        if (cache.isNotEmpty() && now - at < TTL) return
        val out = ArrayList<FileItem>(4096)
        val root = try { Environment.getExternalStorageDirectory() } catch (_: Throwable) { null } ?: return

        fun walk(dir: File, depth: Int) {
            if (out.size >= MAX_DIRS || depth > MAX_DEPTH) return
            val kids = try { dir.listFiles() } catch (_: Throwable) { null } ?: return
            for (f in kids) {
                if (out.size >= MAX_DIRS) return
                if (!f.isDirectory) continue
                val nm = f.name
                if (nm.startsWith(".")) continue
                if (nm == "Android") {
                    // 应用私有目录跳过，只进去看 media（那里放的是别的 App 存的媒体）
                    val media = File(f, "media")
                    if (media.isDirectory) walk(media, depth + 1)
                    continue
                }
                out.add(
                    FileItem(
                        path = f.absolutePath, name = nm, size = 0L,
                        modified = f.lastModified(), isDir = true
                    )
                )
                walk(f, depth + 1)
            }
        }
        try { if (root.isDirectory) walk(root, 0) } catch (_: Throwable) {}
        cache = out
        at = now
    }

    fun all(): List<FileItem> {
        build()
        return cache
    }

    fun find(key: String, limit: Int = 200): List<FileItem> {
        val k = key.trim()
        if (k.isEmpty()) return emptyList()
        build()
        val out = ArrayList<FileItem>()
        for (d in cache) {
            if (d.name.contains(k, true)) {
                out.add(d)
                if (out.size >= limit) break
            }
        }
        return out
    }
}
