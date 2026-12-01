package com.luogen.filehub.data

import android.content.Context
import java.io.File
import java.util.zip.ZipFile

/**
 * Office 文档（docx / pptx / xlsx / odt）本身是 zip 包，正文在 XML 里。
 * 这里把文字抽出来，交给内置文本查看器显示，至少能看内容、能搜索、不用甩给别的 App。
 * 说明：只取文字，不保留排版、图片、表格样式。
 */
object OfficeText {

    private val OFFICE_EXT = setOf("docx", "pptx", "xlsx", "odt", "ods", "odp", "docm", "pptm", "xlsm")

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in OFFICE_EXT

    private fun unescape(s: String): String = s
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace("&apos;", "'").replace("&amp;", "&")

    private fun xmlToText(xml: String): String {
        var s = xml
        s = s.replace(Regex("<(w|a):br\\s*/?>"), "\n")
        s = s.replace(Regex("<(w|a):tab\\s*/?>"), "\t")
        s = s.replace(Regex("</(w|a):p>"), "\n")
        s = s.replace(Regex("</(w|a):tr>"), "\n")
        s = s.replace(Regex("</(w|a):tc>"), "\t")
        s = s.replace(Regex("<[^>]+>"), "")
        s = unescape(s)
        // 压缩多余空行，让阅读顺一点
        return s.lineSequence().joinToString("\n") { it.trimEnd() }.replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private fun docxText(f: File): String? = try {
        ZipFile(f).use { z ->
            val e = z.getEntry("word/document.xml")
            if (e == null) null else z.getInputStream(e).use { it.readBytes().toString(Charsets.UTF_8) }.let { xmlToText(it) }
        }
    } catch (_: Throwable) { null }

    private fun pptxText(f: File): String? = try {
        ZipFile(f).use { z ->
            val slides = z.entries().toList()
                .filter { it.name.matches(Regex("ppt/slides/slide\\d+\\.xml")) }
                .sortedBy { it.name.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
            if (slides.isEmpty()) null else {
                val sb = StringBuilder()
                slides.forEachIndexed { i, e ->
                    val text = z.getInputStream(e).use { it.readBytes().toString(Charsets.UTF_8) }
                        .let { xml ->
                            Regex("<a:t>(.*?)</a:t>", RegexOption.DOT_MATCHES_ALL)
                                .findAll(xml).joinToString("\n") { unescape(it.groupValues[1]) }
                        }
                    sb.append("—— 第 ${i + 1} 页 ——\n").append(text.ifBlank { "（这页没有文字）" }).append("\n\n")
                }
                sb.toString().trim()
            }
        }
    } catch (_: Throwable) { null }

    private fun xlsxText(f: File): String? = try {
        ZipFile(f).use { z ->
            val shared = ArrayList<String>()
            z.getEntry("xl/sharedStrings.xml")?.let { e ->
                val xml = z.getInputStream(e).use { it.readBytes().toString(Charsets.UTF_8) }
                Regex("<si>(.*?)</si>", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach { m ->
                    val t = Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL)
                        .findAll(m.groupValues[1]).joinToString("") { unescape(it.groupValues[1]) }
                    shared.add(t)
                }
            }
            val sheets = z.entries().toList()
                .filter { it.name.matches(Regex("xl/worksheets/sheet\\d+\\.xml")) }
                .sortedBy { it.name }
            if (sheets.isEmpty()) null else {
                val sb = StringBuilder()
                sheets.forEach { se ->
                    val xml = z.getInputStream(se).use { it.readBytes().toString(Charsets.UTF_8) }
                    sb.append("—— ${se.name.substringAfterLast('/')} ——\n")
                    Regex("<row[^>]*>(.*?)</row>", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach { row ->
                        val cells = Regex("<c[^>]*?(?:\\s|>)(.*?)</c>|<c[^>]*/>", RegexOption.DOT_MATCHES_ALL)
                            .findAll(row.groupValues[1]).map { cm ->
                                val raw = cm.groupValues[1]
                                val isShared = Regex("t=\"s\"").containsMatchIn(cm.value)
                                val v = Regex("<v>(.*?)</v>", RegexOption.DOT_MATCHES_ALL).find(raw)?.groupValues?.get(1)
                                val inline = Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL).find(raw)?.groupValues?.get(1)
                                when {
                                    inline != null -> unescape(inline)
                                    v == null -> ""
                                    isShared -> v.toIntOrNull()?.let { shared.getOrNull(it) } ?: ""
                                    else -> unescape(v)
                                }
                            }.toList()
                        if (cells.any { it.isNotBlank() }) sb.append(cells.joinToString("\t")).append("\n")
                    }
                    sb.append("\n")
                }
                sb.toString().trim()
            }
        }
    } catch (_: Throwable) { null }

    private fun odtText(f: File): String? = try {
        ZipFile(f).use { z ->
            val e = z.getEntry("content.xml")
            if (e == null) null else {
                val xml = z.getInputStream(e).use { it.readBytes().toString(Charsets.UTF_8) }
                val body = xml.substringAfter("<office:body", xml)
                    .replace(Regex("<text:(p|h)[^>]*>"), "\n")
                xmlToText(body).replace(Regex("\n{3,}"), "\n\n").trim()
            }
        }
    } catch (_: Throwable) { null }

    /** 抽出纯文本；不支持的格式或读不出来返回 null */
    fun extract(f: File): String? {
        val ext = f.name.substringAfterLast('.', "").lowercase()
        val text = when (ext) {
            "docx", "docm" -> docxText(f)
            "pptx", "pptm" -> pptxText(f)
            "xlsx", "xlsm" -> xlsxText(f)
            "odt", "ods", "odp" -> odtText(f)
            else -> null
        }
        return text?.takeIf { it.isNotBlank() }
    }

    /** 把文字写成缓存里的 .txt，交给内置文本查看器打开 */
    fun cacheText(ctx: Context, f: File): File? {
        val text = extract(f) ?: return null
        val dir = File(ctx.cacheDir, "office")
        try { dir.mkdirs() } catch (_: Throwable) {}
        val out = File(dir, f.nameWithoutExtension + "_" + f.length() + ".txt")
        return try {
            out.writeText("〔${f.name}〕文字预览（不含排版/图片）\n\n" + text)
            out
        } catch (_: Throwable) { null }
    }
}
