package com.luogen.filehub.data

import android.content.Context
import java.io.File
import java.util.zip.ZipFile

/**
 * 电子书：.epub 真正解析（container.xml → opf → spine 顺序 → 正文 + 图片），
 * 拼成一页 HTML 交给内置浏览器内核渲染。mobi / azw3 / fb3 / djvu 给结构说明。
 */
object EbookView {

    val EXT = setOf("epub", "epub3", "kepub")

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXT

    fun page(ctx: Context, f: File): String? {
        val dir = File(ctx.cacheDir, "epub/" + f.name.hashCode()).apply { mkdirs() }
        try {
            ZipFile(f).use { zf ->
                val names = zf.entries().toList().filter { !it.isDirectory }.map { it.name }
                val container = names.firstOrNull { it.equals("META-INF/container.xml", true) }
                    ?: return null
                val containerXml = zf.getInputStream(zf.getEntry(container)).use { String(it.readBytes(), Charsets.UTF_8) }
                val opfPath = Regex("full-path=\"([^\"]+)\"").find(containerXml)?.groupValues?.get(1)
                    ?: names.firstOrNull { it.endsWith(".opf") } ?: return null
                val opf = zf.getInputStream(zf.getEntry(opfPath) ?: return null).use { String(it.readBytes(), Charsets.UTF_8) }
                val base = opfPath.substringBeforeLast('/', "")
                val opfDir = base

                // manifest: id -> href
                val manifest = HashMap<String, String>()
                Regex("<item\\s+[^>]*>").findAll(opf).forEach { m ->
                    val tag = m.value
                    val id = Regex("id=\"([^\"]+)\"").find(tag)?.groupValues?.get(1) ?: return@forEach
                    val href = Regex("href=\"([^\"]+)\"").find(tag)?.groupValues?.get(1) ?: return@forEach
                    manifest[id] = href
                }
                val spineIds = Regex("<itemref\\s+[^>]*idref=\"([^\"]+)\"[^>]*>").findAll(opf)
                    .map { it.groupValues[1] }.toList()
                if (spineIds.isEmpty()) return null

                // 先整包解压到缓存（图片靠相对路径引用，必须落地）
                for (n in names) {
                    val target = SafePath.resolve(dir, n) ?: continue
                    if (target.exists()) continue
                    target.parentFile?.mkdirs()
                    try {
                        zf.getInputStream(zf.getEntry(n)).use { ins ->
                            java.io.FileOutputStream(target).use { ins.copyTo(it) }
                        }
                    } catch (_: Throwable) {
                    }
                }

                val title = Regex("<dc:title[^>]*>([^<]*)</dc:title>").find(opf)?.groupValues?.get(1)?.trim()
                    ?: f.nameWithoutExtension
                val author = Regex("<dc:creator[^>]*>([^<]*)</dc:creator>").find(opf)?.groupValues?.get(1)?.trim()
                val chapters = ArrayList<File>()
                for (id in spineIds) {
                    val href = manifest[id] ?: continue
                    val p = if (opfDir.isEmpty()) href else "$opfDir/$href"
                    val target = File(dir, p)
                    if (target.exists() && target.isFile) chapters.add(target)
                }
                if (chapters.isEmpty()) return null

                val sb = StringBuilder()
                sb.append(MailView.htmlHead(title))
                sb.append("<h1>").append(MailView.esc(title)).append("</h1>")
                sb.append("<div class=\"k\">电子书 · ").append(chapters.size).append(" 章")
                if (!author.isNullOrBlank()) sb.append(" · ").append(MailView.esc(author))
                sb.append("</div>")
                var total = 0
                for (ch in chapters) {
                    if (total > 3_000_000) break
                    val raw = try { ch.readText() } catch (_: Throwable) { continue }
                    total += raw.length
                    val body = Regex("<body[^>]*>([\\s\\S]*?)</body>", RegexOption.IGNORE_CASE).find(raw)?.groupValues?.get(1) ?: raw
                    sb.append("<div class=\"chapter\">").append(body).append("</div>")
                }
                sb.append("</body></html>")
                val out = File(ctx.cacheDir, "epubview").apply { mkdirs() }
                    .let { File(it, f.name.hashCode().toString() + ".html") }
                out.writeText(sb.toString())
                return out.absolutePath
            }
        } catch (_: Throwable) {
            return null
        }
    }
}
