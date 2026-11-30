package com.luogen.filehub.data

import android.os.Environment
import com.luogen.filehub.model.FileItem
import java.io.File

/**
 * 本地目录兜底扫描（文档/下载这类目录），带短缓存：
 * 媒体库还没索引到的新文件靠它找得到，但不用每次都把目录重新走一遍，
 * 免得文档分类越用越慢。
 */
object LocalScan {
    private const val TTL = 10_000L
    private var docAt = 0L
    private var docCache: List<FileItem> = emptyList()

    fun invalidate() {
        docAt = 0L
    }

    fun docs(limit: Int = 600): List<FileItem> {
        val now = System.currentTimeMillis()
        if (now - docAt < TTL) return docCache
        val root = Environment.getExternalStorageDirectory()
        val out = ArrayList<FileItem>()
        fun walk(d: File, depth: Int) {
            if (out.size >= limit) return
            val list = try { d.listFiles() } catch (_: Throwable) { null } ?: return
            for (f in list) {
                if (out.size >= limit) return
                if (f.isDirectory) {
                    if (depth < 3 && !f.name.startsWith(".")) walk(f, depth + 1)
                } else if (f.name.substringAfterLast('.', "").lowercase() in TypeDetect.DOC_EXT) {
                    out.add(
                        FileItem(
                            path = f.absolutePath, name = f.name, size = f.length(),
                            modified = f.lastModified(), mime = ""
                        )
                    )
                }
            }
        }
        listOf("Documents", "Download", "Downloads").forEach { walk(File(root, it), 1) }
        docCache = out
        docAt = now
        return out
    }
}
