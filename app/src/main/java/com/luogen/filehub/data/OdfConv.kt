package com.luogen.filehub.data

import com.luogen.filehub.data.DocHtml.attr
import com.luogen.filehub.data.DocHtml.entryBytes
import com.luogen.filehub.data.DocHtml.entryText
import com.luogen.filehub.data.DocHtml.esc
import com.luogen.filehub.data.DocHtml.imgTag
import java.io.File
import java.util.zip.ZipFile

/** OpenDocument（odt / ods / odp）→ HTML：标题、粗斜体、字号字色、列表、表格、插图 */
internal object OdfConv {

    private class St(val bold: Boolean, val italic: Boolean, val size: String?, val color: String?)

    fun html(f: File): String {
        ZipFile(f).use { z ->
            val content = entryText(z, "content.xml")
                ?: throw IllegalStateException("这个文件里没有 content.xml，不是真正的 OpenDocument 文档")
            val styles = styleMap(z, content)
            val body = Walker(z, styles).run(content)
            return DocHtml.htmlShell(f.name, body.ifBlank { "<p style=\"color:#8a94a6\">这份文档里没有可显示的内容</p>" }, null)
        }
    }

    private fun styleMap(z: ZipFile, content: String): Map<String, St> {
        val m = HashMap<String, St>()
        val parts = listOfNotNull(entryText(z, "styles.xml"), content)
        for (xml in parts) {
            Regex("<style:style\\b[^>]*>.*?</style:style>", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach { r ->
                val block = r.value
                val name = attr(block.substringBefore('>'), "style:name") ?: return@forEach
                val tp = Regex("<style:text-properties[^>]*>").find(block)?.value ?: return@forEach
                val bold = attr(tp, "fo:font-weight") == "bold" || attr(tp, "style:font-weight-asian") == "bold"
                val italic = attr(tp, "fo:font-style") == "italic"
                val size = attr(tp, "fo:font-size")
                val color = attr(tp, "fo:color")?.removePrefix("#")
                m[name] = St(bold, italic, size, color)
            }
        }
        return m
    }

    private class Walker(val z: ZipFile, val styles: Map<String, St>) {
        private val out = StringBuilder()
        private val para = StringBuilder()
        private var paraStyle: St? = null
        private var heading = 0
        private var align: String? = null
        private var inList = false
        private var listOpen = false

        private class Tbl {
            val rows = ArrayList<ArrayList<String>>()
            val row = ArrayList<String>()
            val cell = StringBuilder()
            var span = 1
        }

        private val tbls = ArrayDeque<Tbl>()

        fun run(xml: String): String {
            var i = 0
            while (i < xml.length) {
                val lt = xml.indexOf('<', i)
                if (lt < 0) { text(xml.substring(i), null); break }
                if (lt > i) text(xml.substring(i, lt), null)
                val gt = xml.indexOf('>', lt)
                if (gt < 0) break
                handle(xml.substring(lt + 1, gt))
                i = gt + 1
            }
            flush()
            while (tbls.isNotEmpty()) closeTable()
            return out.toString()
        }

        private var curStyle: St? = null

        private fun emit(s: String) {
            if (tbls.isNotEmpty()) tbls.last().cell.append(s) else out.append(s)
        }

        private fun text(t: String, st: St?) {
            if (t.isEmpty()) return
            val s = st ?: paraStyle
            val css = StringBuilder()
            s?.let {
                if (it.bold) css.append("font-weight:700;")
                if (it.italic) css.append("font-style:italic;")
                it.size?.let { v -> css.append("font-size:").append(v).append(';') }
                it.color?.let { v -> css.append("color:#").append(v).append(';') }
            }
            val body = esc(DocHtml.unesc(t))
            if (tbls.isNotEmpty()) {
                tbls.last().cell.append(if (css.isEmpty()) body else "<span style=\"$css\">$body</span>")
            } else {
                para.append(if (css.isEmpty()) body else "<span style=\"$css\">$body</span>")
            }
        }

        private fun flush() {
            val c = para.toString()
            para.setLength(0)
            if (c.isNotBlank()) {
                val alignCss = align?.let { " style=\"$it\"" } ?: ""
                when {
                    heading in 1..6 -> emit("<h$heading$alignCss>$c</h$heading>")
                    inList -> {
                        if (!listOpen) { emit("<ul>"); listOpen = true }
                        emit("<li$alignCss>$c</li>")
                    }
                    else -> {
                        if (listOpen) { emit("</ul>"); listOpen = false }
                        emit("<p$alignCss>$c</p>")
                    }
                }
            }
            paraStyle = null
            heading = 0
            align = null
            inList = false
        }

        private fun handle(raw0: String) {
            var raw = raw0
            val closing = raw.startsWith("/")
            if (closing) raw = raw.substring(1)
            val selfClose = raw.endsWith("/")
            if (selfClose) raw = raw.dropLast(1)
            val name = raw.substringBefore(' ').trim()
            val tag = raw.trim()

            when (name) {
                "text:p", "text:h" -> {
                    if (!closing) {
                        para.setLength(0)
                        val sn = attr(tag, "text:style-name") ?: attr(tag, "text:cond-style-name")
                        paraStyle = sn?.let { styles[it] }
                        heading = if (name == "text:h") attr(tag, "text:outline-level")?.toIntOrNull() ?: 1 else 0
                        align = when (attr(tag, "fo:text-align")) {
                            "center" -> "text-align:center"
                            "end", "right" -> "text-align:right"
                            "justify" -> "text-align:justify"
                            else -> null
                        }
                    } else flush()
                }
                "text:span" -> {
                    if (!closing) curStyle = attr(tag, "text:style-name")?.let { styles[it] }
                }
                "text:s" -> {
                    val n = attr(tag, "text:c")?.toIntOrNull() ?: 1
                    text(" ".repeat(n), curStyle)
                }
                "text:tab" -> text("    ", curStyle)
                "text:line-break" -> {
                    if (tbls.isNotEmpty()) tbls.last().cell.append("<br>") else para.append("<br>")
                }
                "text:list" -> if (!closing) inList = true
                "text:list-item" -> {}
                "table:table" -> if (!closing) tbls.addLast(Tbl()) else closeTable()
                "table:table-row" -> if (closing) {
                    tbls.lastOrNull()?.let {
                        if (it.cell.isNotEmpty()) { it.row.add(it.cell.toString()); it.cell.setLength(0) }
                        if (it.row.isNotEmpty()) { it.rows.add(ArrayList(it.row)); it.row.clear() }
                    }
                }
                "table:table-cell", "table:covered-table-cell" -> {
                    val t = tbls.lastOrNull() ?: return
                    if (!closing) {
                        t.cell.setLength(0)
                        t.span = attr(tag, "table:number-columns-spanned")?.toIntOrNull() ?: 1
                        if (name == "table:covered-table-cell") t.span = 0
                    } else {
                        if (t.span == 0) return
                        val cs = if (t.span > 1) " colspan=\"${t.span}\"" else ""
                        t.row.add("<td$cs>${t.cell}</td>")
                        t.cell.setLength(0)
                        t.span = 1
                    }
                }
                "draw:image" -> if (!closing) {
                    val href = attr(tag, "xlink:href") ?: return
                    val path = href.removePrefix("./")
                    val bytes = entryBytes(z, path) ?: return
                    if (bytes.size > 6 * 1024 * 1024) return
                    val tagImg = imgTag(bytes, path.substringAfterLast('/'))
                    if (tbls.isNotEmpty()) tbls.last().cell.append(tagImg) else para.append(tagImg)
                }
                else -> {}
            }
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
    }
}

/** rtf → HTML：段落、粗斜体下划线、字号、Unicode 中文、简单表格 */
internal object RtfConv {

    fun html(f: File): String {
        if (f.length() > 64L * 1024 * 1024) throw IllegalStateException("RTF 超过 64 MB")
        val raw = TextRead.bytes(f, 64 * 1024 * 1024)?.toString(Charsets.ISO_8859_1) ?: throw IllegalStateException("RTF 读取失败")
        val body = convert(raw)
        return DocHtml.htmlShell(f.name, body.ifBlank { "<p style=\"color:#8a94a6\">这个 RTF 里没有可显示的文字</p>" }, null)
    }

    private fun convert(src: String): String {
        val out = StringBuilder()
        var bold = false
        var italic = false
        var under = false
        var sizePt = 0f
        var inTable = false
        var skipDepth = 0
        val stack = ArrayDeque<Triple<Boolean, Boolean, Boolean>>()
        var i = 0
        val ignorable = setOf(
            "fonttbl", "colortbl", "stylesheet", "info", "pict", "object", "header", "footer",
            "headerl", "headerr", "footerl", "footerr", "fldinst", "listtable", "listoverridetable",
            "rsidtbl", "generator", "xmlnstbl", "themedata", "colorschememapping", "latentstyles", "datastore"
        )
        fun pushStyle() = stack.addLast(Triple(bold, italic, under))
        fun popStyle() { stack.removeLastOrNull()?.let { bold = it.first; italic = it.second; under = it.third } }

        fun openSpan() {
            val css = StringBuilder()
            if (bold) css.append("font-weight:700;")
            if (italic) css.append("font-style:italic;")
            if (under) css.append("text-decoration:underline;")
            if (sizePt > 0f) css.append("font-size:").append(sizePt.toInt()).append("pt;")
            if (css.isNotEmpty()) out.append("<span style=\"$css\">")
        }

        while (i < src.length) {
            val c = src[i]
            when {
                c == '{' -> {
                    pushStyle()
                    // 判断是否是 \* 或可忽略目标
                    val next = src.substring(i + 1, minOf(i + 40, src.length))
                    val m = Regex("^\\\\\\*?\\\\?([a-zA-Z]+)").find(next)
                    if (next.startsWith("\\*") || (m != null && m.groupValues[1] in ignorable)) {
                        skipDepth = if (skipDepth == 0) 1 else skipDepth + 1
                    }
                    i++
                }
                c == '}' -> {
                    if (skipDepth > 0) skipDepth--
                    popStyle()
                    if (!bold && !italic && !under && sizePt <= 0f) { /* noop */ }
                    i++
                }
                c == '\\' -> {
                    val n = if (i + 1 < src.length) src[i + 1] else ' '
                    when {
                        n == '\\' || n == '{' || n == '}' -> { if (skipDepth == 0) out.append(n); i += 2 }
                        n == '\'' -> {
                            val hex = src.substring(i + 2, minOf(i + 4, src.length))
                            val b = hex.toIntOrNull(16) ?: 0
                            if (skipDepth == 0) out.append(if (b in 32..126) b.toChar() else ' ')
                            i += 4
                        }
                        n.isLetter() -> {
                            var j = i + 1
                            while (j < src.length && src[j].isLetter()) j++
                            val word = src.substring(i + 1, j)
                            var k = j
                            var num = StringBuilder()
                            if (k < src.length && (src[k] == '-' || src[k].isDigit())) {
                                num.append(src[k]); k++
                                while (k < src.length && src[k].isDigit()) { num.append(src[k]); k++ }
                            }
                            if (k < src.length && src[k] == ' ') k++
                            val v = num.toString().toIntOrNull()
                            if (skipDepth == 0) {
                                when (word) {
                                    "par", "sect", "pard" -> { out.append("</p><p>"); if (word == "pard") { bold = false; italic = false; under = false; sizePt = 0f } }
                                    "line" -> out.append("<br>")
                                    "tab" -> out.append("&nbsp;&nbsp;&nbsp;&nbsp;")
                                    "b" -> { bold = v != 0; openSpan() }
                                    "i" -> { italic = v != 0; openSpan() }
                                    "ul" -> { under = v != 0; openSpan() }
                                    "fs" -> { sizePt = (v ?: 24) / 2f }
                                    "u" -> {
                                        var code = v ?: 0
                                        if (code < 0) code += 65536
                                        out.append(esc(code.toChar().toString()))
                                        // Word 会在 \uNNNN 后面补一个替代字符（通常是 ?），要吃掉它
                                        if (k < src.length && src[k] == '?') k++
                                    }
                                    "trowd" -> if (!inTable) { out.append("</p><table>"); inTable = true }
                                    "cell", "cellx" -> if (inTable) out.append("</td><td>")
                                    "row" -> if (inTable) { out.append("</td></tr>"); }
                                    "plain" -> { bold = false; italic = false; under = false; sizePt = 0f }
                                    else -> {}
                                }
                            }
                            i = k
                        }
                        else -> { if (skipDepth == 0) out.append(n); i += 2 }
                    }
                }
                c == '\r' || c == '\n' -> i++
                else -> { if (skipDepth == 0) out.append(esc(c.toString())); i++ }
            }
        }
        var body = out.toString()
        body = body.replace("<p></p>", "")
        if (inTable) body += "</table>"
        return "<p>" + body + "</p>"
    }

    private fun esc(s: String): String = DocHtml.esc(s)
}
