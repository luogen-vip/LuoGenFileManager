package com.luogen.filehub.data

import android.os.Environment
import com.luogen.filehub.model.Cat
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

    private var bareAt = 0L
    private var bareCache: Map<Cat, List<FileItem>> = emptyMap()

    fun invalidate() {
        docAt = 0L
        bareAt = 0L
    }

    /**
     * 没有后缀的文件：光看名字认不出类型，但内容认得出。
     * 全盘走一遍（有深度和目录数上限，10 秒缓存），按内容分到对应分类里。
     * 这样「你好.docx 改名成 你好」之后，它照样待在文档分类里，也照样能打开。
     */
    fun extless(cat: Cat): List<FileItem> {
        buildBare()
        return bareCache[cat] ?: emptyList()
    }

    private fun buildBare() {
        val now = System.currentTimeMillis()
        if (now - bareAt < TTL) return
        val root = Environment.getExternalStorageDirectory()
        val map = HashMap<Cat, MutableList<FileItem>>()
        val skipDirs = setOf("Android", "LOST.DIR", "System Volume Information", ".trash", ".thumbnails", ".cache", "obb")
        var dirs = 0
        var seen = 0
        fun walk(d: File, depth: Int) {
            if (dirs > 1200 || seen > 400) return
            val list = try { d.listFiles() } catch (_: Throwable) { null } ?: return
            dirs++
            for (f in list) {
                if (dirs > 1200 || seen > 400) return
                if (f.isDirectory) {
                    val n = f.name
                    if (depth < 4 && n !in skipDirs && !n.equals("Android", true)) walk(f, depth + 1)
                    continue
                }
                val name = f.name
                // 只看「压根没有后缀」的：有后缀就按后缀来（用户自己改成 .txt 就该是 txt）
                if (name.contains('.')) continue
                if (name.length < 2) continue
                val len = try { f.length() } catch (_: Throwable) { 0L }
                if (len <= 0L) continue
                val ext = try { TypeDetect.detectDeep(f) } catch (_: Throwable) { null } ?: continue
                if (ext.isEmpty()) continue
                val c = try { TypeDetect.catOf("x." + ext, TypeDetect.mimeOf("x." + ext)) } catch (_: Throwable) { Cat.FILE }
                if (c == Cat.FILE) continue
                map.getOrPut(c) { ArrayList() }.add(
                    FileItem(
                        path = f.absolutePath, name = name, size = len, modified = f.lastModified(),
                        mime = try { TypeDetect.mimeOf("x." + ext) } catch (_: Throwable) { "" }
                    )
                )
                seen++
            }
        }
        walk(root, 0)
        bareCache = map.mapValues { (_, v) -> v.sortedByDescending { it.modified } }
        bareAt = now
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
            if (out.size >= limit || dirs > 1600) return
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
