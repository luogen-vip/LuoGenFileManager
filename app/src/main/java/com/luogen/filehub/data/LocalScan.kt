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
        // 媒体库不索引隐藏目录（比如 .archivetemp），这里把隐藏目录也走一遍，
        // 只跳过纯噪音目录和本应用自己的回收站
        val skipDirs = setOf("Android", "LOST.DIR", "System Volume Information", ".trash", ".thumbnails", ".cache")
        var dirs = 0
        fun walk(d: File, depth: Int) {
            if (out.size >= limit || dirs > 900) return
            val list = try { d.listFiles() } catch (_: Throwable) { null } ?: return
            dirs++
            for (f in list) {
                if (out.size >= limit) return
                if (f.isDirectory) {
                    val n = f.name
                    if (depth < 3 && n !in skipDirs && !n.equals("Android", true)) walk(f, depth + 1)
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
        // 先扫常用目录（快、命中率高），再补一遍根目录，把隐藏目录里的也算进来
        listOf("Documents", "Download", "Downloads").forEach { walk(File(root, it), 1) }
        walk(root, 0)
        docCache = out
        docAt = now
        return out
    }
}
