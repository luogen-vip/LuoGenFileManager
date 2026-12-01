package com.luogen.filehub.data

import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 把富文本编辑后的 HTML 存成真正的 .docx（段落、加粗/斜体/下划线、标题、列表、表格）。
 * 不覆盖原文件，另存为新文件，避免把用户原稿写坏。
 */
internal object HtmlToDocx {

    fun save(html: String, outFile: File): Boolean = try {
        val body = bodyXml(html)
        val doc = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>$body
<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1134" w:right="1134" w:bottom="1134" w:left="1134"/></w:sectPr></w:body></w:document>"""
        val ct = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
<Default Extension="xml" ContentType="application/xml"/>
<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
</Types>"""
        val rels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>"""
        outFile.parentFile?.mkdirs()
        ZipOutputStream(FileOutputStream(outFile)).use { z ->
            fun put(name: String, text: String) {
                z.putNextEntry(ZipEntry(name))
                z.write(text.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
            put("[Content_Types].xml", ct)
            put("_rels/.rels", rels)
            put("word/document.xml", doc)
        }
        true
    } catch (_: Throwable) { false }

    private fun x(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private class Tbl {
        val rows = ArrayList<ArrayList<String>>()
        val row = ArrayList<String>()
        var cell = StringBuilder()
        var inCell = false
    }

    private fun bodyXml(html: String): String {
        val out = StringBuilder()
        val para = StringBuilder()
        val tbls = ArrayDeque<Tbl>()
        var heading = 0
        var list = false
        var bold = false
        var italic = false
        var under = false

        fun target(): StringBuilder = if (tbls.isNotEmpty() && tbls.last().inCell) tbls.last().cell else para

        fun appendText(t: String) {
            if (t.isBlank()) return
            val rPr = StringBuilder()
            if (bold || heading > 0) rPr.append("<w:b/>")
            if (italic) rPr.append("<w:i/>")
            if (under) rPr.append("<w:u w:val=\"single\"/>")
            if (heading > 0) {
                val sz = when (heading) { 1 -> 44; 2 -> 36; 3 -> 32; 4 -> 28; else -> 26 }
                rPr.append("<w:sz w:val=\"").append(sz).append("\"/>")
            }
            target().append("<w:r>")
            if (rPr.isNotEmpty()) target().append("<w:rPr>").append(rPr).append("</w:rPr>")
            target().append("<w:t xml:space=\"preserve\">").append(x(t)).append("</w:t></w:r>")
        }

        fun flushPara() {
            val runs = para.toString()
            para.setLength(0)
            if (runs.isEmpty() && heading == 0) { heading = 0; list = false; return }
            val dest = if (tbls.isNotEmpty() && tbls.last().inCell) tbls.last().cell else out
            val pPr = StringBuilder()
            if (heading > 0) pPr.append("<w:pStyle w:val=\"Heading").append(heading).append("\"/>")
            if (list) pPr.append("<w:ind w:left=\"425\" w:hanging=\"425\"/>")
            dest.append("<w:p>")
            if (pPr.isNotEmpty()) dest.append("<w:pPr>").append(pPr).append("</w:pPr>")
            if (list && !runs.contains("<w:t")) dest.append("<w:r><w:t>• </w:t></w:r>")
            dest.append(runs).append("</w:p>")
            heading = 0
            list = false
        }

        fun closeTable() {
            val t = tbls.removeLastOrNull() ?: return
            if (t.inCell) { t.row.add("<w:tc><w:tcPr><w:tcW w:w=\"0\" w:type=\"auto\"/></w:tcPr>" + cellXml(t.cell.toString()) + "</w:tc>"); t.cell = StringBuilder() }
            if (t.row.isNotEmpty()) { t.rows.add(ArrayList(t.row)); t.row.clear() }
            val sb = StringBuilder()
            sb.append("<w:tbl><w:tblPr><w:tblW w:w=\"0\" w:type=\"auto\"/><w:tblBorders>")
            for (e in listOf("top", "left", "bottom", "right", "insideH", "insideV"))
                sb.append("<w:").append(e).append(" w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"BFC7D2\"/>")
            sb.append("</w:tblBorders></w:tblPr>")
            for (r in t.rows) {
                sb.append("<w:tr>")
                for (c in r) sb.append(c)
                sb.append("</w:tr>")
            }
            sb.append("</w:tbl><w:p/>")
            if (tbls.isNotEmpty() && tbls.last().inCell) tbls.last().cell.append(sb) else out.append(sb)
        }

        var i = 0
        while (i < html.length) {
            val lt = html.indexOf('<', i)
            if (lt < 0) { appendText(DocHtml.unesc(html.substring(i))); break }
            if (lt > i) appendText(DocHtml.unesc(html.substring(i, lt)))
            val gt = html.indexOf('>', lt)
            if (gt < 0) break
            var tag = html.substring(lt + 1, gt)
            i = gt + 1
            val closing = tag.startsWith("/")
            if (closing) tag = tag.substring(1)
            if (tag.endsWith("/")) tag = tag.dropLast(1)
            val name = tag.substringBefore(' ').trim().lowercase()
            when (name) {
                "p", "div", "h1", "h2", "h3", "h4", "h5", "h6" -> if (closing) flushPara() else {
                    flushPara()
                    heading = if (name.startsWith("h")) name.substring(1).toIntOrNull() ?: 0 else 0
                }
                "li" -> if (closing) { flushPara() } else { flushPara(); list = true }
                "br" -> {
                    val dest = if (tbls.isNotEmpty() && tbls.last().inCell) tbls.last().cell else para
                    dest.append("<w:r><w:br/></w:r>")
                }
                "b", "strong" -> bold = !closing
                "i", "em" -> italic = !closing
                "u" -> under = !closing
                "table" -> if (closing) closeTable() else { flushPara(); tbls.addLast(Tbl()) }
                "tr" -> if (!closing) {
                    val t = tbls.lastOrNull()
                    if (t != null && t.row.isNotEmpty()) { t.rows.add(ArrayList(t.row)); t.row.clear() }
                }
                "td", "th" -> {
                    val t = tbls.lastOrNull() ?: continue
                    if (!closing) {
                        t.inCell = true
                        t.cell = StringBuilder()
                    } else {
                        t.row.add("<w:tc><w:tcPr><w:tcW w:w=\"0\" w:type=\"auto\"/></w:tcPr>" + cellXml(t.cell.toString()) + "</w:tc>")
                        t.cell = StringBuilder()
                        t.inCell = false
                    }
                }
                "style", "script" -> {
                    val end = html.indexOf("</$name", i)
                    if (end > 0) i = end
                }
                else -> {}
            }
        }
        flushPara()
        while (tbls.isNotEmpty()) closeTable()
        return out.toString()
    }

    private fun cellXml(runs: String): String =
        if (runs.contains("<w:p>")) runs else "<w:p>$runs</w:p>"
}
