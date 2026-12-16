package com.luogen.filehub.data

import com.luogen.filehub.data.DocHtml.attr
import com.luogen.filehub.data.DocHtml.entryBytes
import com.luogen.filehub.data.DocHtml.entryText
import com.luogen.filehub.data.DocHtml.esc
import com.luogen.filehub.data.DocHtml.imgTag
import com.luogen.filehub.data.DocHtml.relsMap
import java.io.File
import java.util.zip.ZipFile

/** docx → 带样式的 HTML：标题层级、粗斜体下划线、字色字号、对齐、项目符号、表格、图片、超链接 */
internal object DocxConv {

    data class Style(val heading: Int, val bold: Boolean, val align: String?)

    fun html(f: File): String {
        ZipFile(f).use { z ->
            val doc = entryText(z, "word/document.xml")
                ?: throw IllegalStateException("这个文件里没有 word/document.xml，不是真正的 Word 文档")
            val rels = relsMap(z, "word/_rels/document.xml.rels")
            val styles = styleMap(z)
            val body = Walker(z, rels, styles).run(doc)
            return DocHtml.htmlShell(f.name, body.ifBlank { "<p style=\"color:#8a94a6\">这份文档里没有可显示的内容</p>" }, null)
        }
    }

    private fun styleMap(z: ZipFile): Map<String, Style> {
        val xml = entryText(z, "word/styles.xml") ?: return emptyMap()
        val m = HashMap<String, Style>()
        Regex("<w:style [^>]*>.*?</w:style>", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach { r ->
            val block = r.value
            val tag = block.substringBefore('>')
            val id = attr(tag, "w:styleId") ?: return@forEach
            val name = Regex("<w:name [^>]*w:val=\"([^\"]*)\"").find(block)?.groupValues?.get(1)
                ?: id
            val lvl = Regex("<w:outlineLvl [^>]*w:val=\"(\\d)\"").find(block)?.groupValues?.get(1)?.toIntOrNull()
            val lower = name.lowercase()
            val headFromName = when {
                lower.startsWith("heading") -> lower.trim().takeLastWhile { it.isDigit() }.toIntOrNull()
                name.startsWith("标题") -> name.trim().takeLastWhile { it.isDigit() }.toIntOrNull()
                else -> null
            }
            val heading = when {
                headFromName != null && headFromName in 1..6 -> headFromName
                lvl != null && lvl in 0..5 -> lvl + 1
                else -> 0
            }
            val bold = Regex("<w:b(?:\\s[^>]*)?/>").containsMatchIn(block) && !block.contains("w:val=\"0\"")
            val align = Regex("<w:jc [^>]*w:val=\"([a-z]+)\"").find(block)?.groupValues?.get(1)
            m[id] = Style(heading, bold, alignCss(align))
        }
        return m
    }

    private fun alignCss(v: String?): String? = when (v) {
        "center" -> "text-align:center"
        "right", "end" -> "text-align:right"
        "both", "distribute" -> "text-align:justify"
        "left", "start" -> null
        else -> null
    }

    private class Walker(
        val z: ZipFile,
        val rels: Map<String, String>,
        val styles: Map<String, Style>
    ) {
        private val out = StringBuilder()
        private val para = StringBuilder()
        private var pStyle: Style? = null
        private var pAlign: String? = null
        private var pList = false
        private var listOpen = false

        private var bold = false
        private var italic = false
        private var under = false
        private var strike = false
        private var szPt = 0f
        private var color: String? = null
        private var inRPr = false
        private var inT = false

        private class Tbl {
            val rows = ArrayList<ArrayList<String>>()
            val row = ArrayList<String>()
            val cell = StringBuilder()
            var span = 1
        }

        private val tbls = ArrayDeque<Tbl>()
        private var imgW = 0
        private var imgH = 0

        fun run(xml: String): String {
            var i = 0
            while (i < xml.length) {
                val lt = xml.indexOf('<', i)
                if (lt < 0) {
                    if (inT) text(xml.substring(i))
                    break
                }
                if (lt > i && inT) text(xml.substring(i, lt))
                val gt = xml.indexOf('>', lt)
                if (gt < 0) break
                handle(xml.substring(lt + 1, gt))
                i = gt + 1
            }
            flushPara()
            if (listOpen) { emit("</ul>"); listOpen = false }
            while (tbls.isNotEmpty()) closeTable()
            return out.toString()
        }

        private fun emit(s: String) {
            if (tbls.isNotEmpty()) tbls.last().cell.append(s) else out.append(s)
        }

        private fun text(t: String) {
            if (t.isEmpty()) return
            val css = StringBuilder()
            if (bold) css.append("font-weight:700;")
            if (italic) css.append("font-style:italic;")
            if (under) css.append("text-decoration:underline;")
            if (strike) css.append("text-decoration:line-through;")
            if (szPt > 0f) css.append("font-size:").append(fmt(szPt)).append("pt;")
            color?.let { css.append("color:#$it;") }
            // docx 的文本里本身带 &amp; 这类实体，先还原再转义，否则会显示成 &amp;amp;
            val body = esc(DocHtml.unesc(t)).replace("  ", "&nbsp;&nbsp;")
            para.append(if (css.isEmpty()) body else "<span style=\"$css\">$body</span>")
        }

        private fun fmt(v: Float): String =
            if (v == v.toInt().toFloat()) v.toInt().toString() else String.format("%.1f", v)

        private fun flushPara() {
            val content = para.toString()
            para.setLength(0)
            val st = pStyle
            val align = pAlign?.let { " style=\"$it\"" } ?: ""
            if (content.isBlank() && st == null && !pList) return
            if (pList) {
                if (!listOpen) { emit("<ul>"); listOpen = true }
                emit("<li$align>$content</li>")
            } else {
                if (listOpen) { emit("</ul>"); listOpen = false }
                val h = st?.heading ?: 0
                val styleTag = if (align.isBlank()) "" else align
                when {
                    h in 1..6 -> emit("<h$h$styleTag>$content</h$h>")
                    else -> emit("<p$styleTag>$content</p>")
                }
            }
            pStyle = null
            pAlign = null
            pList = false
        }

        private fun handle(raw0: String) {
            var raw = raw0
            val closing = raw.startsWith("/")
            if (closing) raw = raw.substring(1)
            val selfClose = raw.endsWith("/")
            if (selfClose) raw = raw.dropLast(1)
            val name = raw.substringBefore(' ').substringBefore('\n').trim()
            val tag = raw.trim()

            when (name) {
                "w:p" -> if (!closing) {
                    para.setLength(0); pStyle = null; pAlign = null; pList = false
                } else flushPara()

                "w:pPr" -> {}
                "w:pStyle" -> if (!closing) pStyle = styles[attr(tag, "w:val")]
                "w:jc" -> if (!closing) pAlign = alignCss(attr(tag, "w:val"))
                "w:numPr" -> if (!closing) pList = true
                "w:numId" -> if (!closing) pList = true

                "w:r" -> if (!closing) {
                    bold = false; italic = false; under = false; strike = false
                    szPt = 0f; color = null
                }
                "w:rPr" -> inRPr = !closing
                "w:b", "w:bCs" -> if (inRPr && !closing) bold = attr(tag, "w:val") !in setOf("0", "false")
                "w:i", "w:iCs" -> if (inRPr && !closing) italic = attr(tag, "w:val") !in setOf("0", "false")
                "w:u" -> if (inRPr && !closing) under = attr(tag, "w:val") != "none"
                "w:strike" -> if (inRPr && !closing) strike = attr(tag, "w:val") !in setOf("0", "false")
                "w:sz" -> if (inRPr && !closing) szPt = (attr(tag, "w:val")?.toFloatOrNull() ?: 0f) / 2f
                "w:color" -> if (inRPr && !closing) {
                    val v = attr(tag, "w:val")
                    if (v != null && v != "auto") color = if (v.length == 8) v.takeLast(6) else v
                }

                "w:t" -> inT = !closing && !selfClose
                "w:tab" -> emitText("&nbsp;&nbsp;&nbsp;&nbsp;")
                "w:br", "w:cr" -> emitText("<br>")
                "w:drawing" -> {}
                "wp:extent" -> if (!closing) {
                    imgW = ((attr(tag, "cx")?.toLongOrNull() ?: 0L) / 9525L).toInt()
                    imgH = ((attr(tag, "cy")?.toLongOrNull() ?: 0L) / 9525L).toInt()
                }
                "a:blip" -> if (!closing) picture(attr(tag, "r:embed"))

                "w:tbl" -> if (!closing) tbls.addLast(Tbl()) else closeTable()
                "w:tr" -> if (!closing) {
                    tbls.lastOrNull()?.let { if (it.cell.isNotEmpty()) { it.row.add(it.cell.toString()); it.cell.setLength(0) } }
                } else {
                    tbls.lastOrNull()?.let {
                        if (it.cell.isNotEmpty()) { it.row.add(it.cell.toString()); it.cell.setLength(0) }
                        if (it.row.isNotEmpty()) { it.rows.add(ArrayList(it.row)); it.row.clear() }
                    }
                }
                "w:tc" -> {
                    val t = tbls.lastOrNull() ?: return
                    if (!closing) { t.cell.setLength(0); t.span = 1 }
                    else {
                        val colspan = if (t.span > 1) " colspan=\"${t.span}\"" else ""
                        t.row.add("<td$colspan>${t.cell}</td>")
                        t.cell.setLength(0)
                        t.span = 1
                    }
                }
                "w:gridSpan" -> if (!closing) tbls.lastOrNull()?.span =
                    attr(tag, "w:val")?.toIntOrNull() ?: 1
                else -> {}
            }
        }

        private fun emitText(s: String) {
            if (tbls.isNotEmpty()) tbls.last().cell.append(s) else para.append(s)
        }

        private fun closeTable() {
            val t = tbls.removeLastOrNull() ?: return
            if (t.cell.isNotEmpty()) { t.row.add(t.cell.toString()); t.cell.setLength(0) }
            if (t.row.isNotEmpty()) { t.rows.add(ArrayList(t.row)); t.row.clear() }
            val sb = StringBuilder("<table>")
            for (r in t.rows) {
                sb.append("<tr>")
                for (c in r) sb.append(c)
                sb.append("</tr>")
            }
            sb.append("</table>")
            emit(sb.toString())
        }

        private fun picture(rid: String?) {
            if (rid == null) return
            val target = rels[rid] ?: return
            val path = if (target.startsWith("word/")) target else "word/" + target
            val bytes = entryBytes(z, path) ?: return
            if (bytes.size > 6 * 1024 * 1024) { emitText("<span class=\"ph\">［图片太大，已省略］</span>"); return }
            val w = if (imgW in 20..1400) imgW else 0
            val style = if (w > 0) "width:${w}px;max-width:100%;" else ""
            emitText(imgTag(bytes, path.substringAfterLast('/'), style))
        }
    }
}
