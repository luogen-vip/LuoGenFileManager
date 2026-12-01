package com.luogen.filehub.data

import com.luogen.filehub.data.DocHtml.attr
import com.luogen.filehub.data.DocHtml.entryText
import com.luogen.filehub.data.DocHtml.esc
import com.luogen.filehub.data.DocHtml.relsMap
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.zip.ZipFile

/** xlsx → HTML 表格：多工作表、合并单元格、粗体、字色、底色、数字/日期格式、换行 */
internal object XlsxConv {

    private class CellStyle(val bold: Boolean, val italic: Boolean, val color: String?, val fill: String?, val numFmt: Int)

    fun html(f: File): String {
        ZipFile(f).use { z ->
            val wb = entryText(z, "xl/workbook.xml")
                ?: throw IllegalStateException("这个文件里没有 xl/workbook.xml，不是真正的 Excel 文档")
            val rels = relsMap(z, "xl/_rels/workbook.xml.rels")
            val shared = sharedStrings(z)
            val cs = cellStyles(z)
            val sb = StringBuilder()
            var count = 0
            Regex("<sheet\\b[^>]*>").findAll(wb).forEach { m ->
                val tag = m.value
                val name = attr(tag, "name") ?: "工作表"
                val rid = attr(tag, "r:id") ?: return@forEach
                val target = rels[rid] ?: return@forEach
                val path = if (target.startsWith("xl/")) target else "xl/" + target
                val xml = entryText(z, path) ?: return@forEach
                count++
                sb.append("<div class=\"sheetName\">").append(esc(name)).append("</div>")
                sb.append(sheetTable(xml, shared, cs))
            }
            if (count == 0) sb.append("<p style=\"color:#8a94a6\">这个工作簿里没有可显示的工作表</p>")
            return DocHtml.htmlShell(f.name, sb.toString(), null)
        }
    }

    private fun sharedStrings(z: ZipFile): List<String> {
        val xml = entryText(z, "xl/sharedStrings.xml") ?: return emptyList()
        val list = ArrayList<String>()
        Regex("<si>(.*?)</si>", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach { m ->
            val block = m.groupValues[1]
            val parts = Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL).findAll(block)
                .map { DocHtml.unesc(it.groupValues[1]) }.toList()
            list.add(parts.joinToString(""))
        }
        return list
    }

    private fun cellStyles(z: ZipFile): List<CellStyle> {
        val xml = entryText(z, "xl/styles.xml") ?: return emptyList()
        val boldFont = ArrayList<Boolean>()
        val italicFont = ArrayList<Boolean>()
        val colorFont = ArrayList<String?>()
        Regex("<font>(.*?)</font>", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach { m ->
            val b = m.groupValues[1]
            boldFont.add(b.contains("<b/>") || b.contains("<b "))
            italicFont.add(b.contains("<i/>") || b.contains("<i "))
            colorFont.add(Regex("<color[^>]*rgb=\"([0-9A-Fa-f]{6,8})\"").find(b)?.groupValues?.get(1)?.takeLast(6))
        }
        val fills = ArrayList<String?>()
        Regex("<fill>(.*?)</fill>", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach { m ->
            val b = m.groupValues[1]
            fills.add(Regex("<fgColor[^>]*rgb=\"([0-9A-Fa-f]{6,8})\"").find(b)?.groupValues?.get(1)?.takeLast(6))
        }
        val res = ArrayList<CellStyle>()
        val xfsBlock = Regex("<cellXfs[^>]*>(.*?)</cellXfs>", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1) ?: ""
        Regex("<xf\\b[^>]*>").findAll(xfsBlock).forEach { m ->
            val t = m.value
            val fontId = attr(t, "fontId")?.toIntOrNull() ?: 0
            val fillId = attr(t, "fillId")?.toIntOrNull() ?: 0
            val numFmt = attr(t, "numFmtId")?.toIntOrNull() ?: 0
            res.add(
                CellStyle(
                    boldFont.getOrElse(fontId) { false },
                    italicFont.getOrElse(fontId) { false },
                    colorFont.getOrNull(fontId),
                    fills.getOrNull(fillId),
                    numFmt
                )
            )
        }
        return res
    }

    private fun colIndex(ref: String): Int {
        var n = 0
        for (c in ref) {
            if (c in 'A'..'Z') n = n * 26 + (c - 'A' + 1)
            else if (c in 'a'..'z') n = n * 26 + (c - 'a' + 1)
            else break
        }
        return (n - 1).coerceAtLeast(0)
    }

    private fun dateText(serial: Double, fmt: String): String? {
        if (serial <= 0 || serial > 80000) return null
        val cal = Calendar.getInstance()
        cal.timeInMillis = 0
        cal.set(1899, 11, 30, 0, 0, 0)
        cal.add(Calendar.DAY_OF_YEAR, serial.toInt())
        return try { SimpleDateFormat(fmt, Locale.CHINA).format(cal.time) } catch (_: Throwable) { null }
    }

    private fun sheetTable(xml: String, shared: List<String>, styles: List<CellStyle>): String {
        val data = HashMap<Long, String>()
        val styleOf = HashMap<Long, CellStyle?>()
        var maxRow = 0
        var maxCol = 0
        var cells = 0
        Regex("<c\\b[^>]*/>|<c\\b[^>]*>.*?</c>", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach { m ->
            if (cells > 60000) return@forEach
            val block = m.value
            val open = block.substringBefore('>')
            val ref = attr(open, "r") ?: return@forEach
            val r = ref.takeWhile { it.isDigit() }.toIntOrNull() ?: return@forEach
            val c = colIndex(ref)
            if (r > 3000 || c > 200) return@forEach
            val t = attr(open, "t") ?: "n"
            var raw: String? = null
            var num: Double? = null
            when (t) {
                "s" -> raw = Regex("<v>(.*?)</v>", RegexOption.DOT_MATCHES_ALL).find(block)?.groupValues?.get(1)
                    ?.toIntOrNull()?.let { shared.getOrNull(it) }
                "inlineStr" -> raw = Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL)
                    .find(block)?.groupValues?.get(1)?.let { DocHtml.unesc(it) }
                "str", "e" -> raw = Regex("<v>(.*?)</v>", RegexOption.DOT_MATCHES_ALL).find(block)
                    ?.groupValues?.get(1)?.let { DocHtml.unesc(it) }
                "b" -> raw = if (Regex("<v>1</v>").containsMatchIn(block)) "TRUE" else "FALSE"
                else -> {
                    val v = Regex("<v>(.*?)</v>", RegexOption.DOT_MATCHES_ALL).find(block)?.groupValues?.get(1)
                    if (v != null) { num = v.toDoubleOrNull(); raw = v }
                }
            }
            if (raw == null || raw.isEmpty()) return@forEach
            val st = attr(open, "s")?.toIntOrNull()?.let { styles.getOrNull(it) }
            if (num != null && st != null) {
                when (st.numFmt) {
                    in 14..17 -> dateText(num, "yyyy-MM-dd")
                    in 18..22 -> dateText(num, "HH:mm")
                    in 45..47 -> {
                        val secs = num * 86400.0
                        String.format(Locale.US, "%02d:%02d:%02d", (secs / 3600).toInt(), ((secs % 3600) / 60).toInt(), (secs % 60).toInt())
                    }
                    9, 10 -> String.format(Locale.US, "%.1f%%", num * 100)
                    else -> raw
                }?.let { raw = it }
            }
            val key = r.toLong() * 1000 + c
            data[key] = raw!!
            styleOf[key] = st
            if (r > maxRow) maxRow = r
            if (c > maxCol) maxCol = c
            cells++
        }
        val merges = ArrayList<IntArray>()
        Regex("<mergeCell[^>]*ref=\"([A-Z]+\\d+):([A-Z]+\\d+)\"").findAll(xml).forEach { m ->
            val a = m.groupValues[1]
            val b = m.groupValues[2]
            val r1 = a.takeWhile { it.isDigit() }.toIntOrNull() ?: return@forEach
            val c1 = colIndex(a)
            val r2 = b.takeWhile { it.isDigit() }.toIntOrNull() ?: return@forEach
            val c2 = colIndex(b)
            merges.add(intArrayOf(r1, c1, r2, c2))
        }
        val skip = HashSet<Long>()
        val spanMap = HashMap<Long, IntArray>()
        for (m in merges) {
            val rs = m[2] - m[0] + 1
            val cs = m[3] - m[1] + 1
            if (rs <= 0 || cs <= 0) continue
            spanMap[m[0].toLong() * 1000 + m[1]] = intArrayOf(rs, cs)
            for (r in m[0]..m[2]) for (c in m[1]..m[3]) {
                if (r != m[0] || c != m[1]) skip.add(r.toLong() * 1000 + c)
            }
        }
        val sb = StringBuilder("<table class=\"sheet\">")
        for (r in 1..maxRow) {
            sb.append("<tr>")
            for (c in 0..maxCol) {
                val key = r.toLong() * 1000 + c
                if (key in skip) continue
                val txt = data[key]
                val st = styleOf[key]
                val span = spanMap[key]
                sb.append("<td")
                if (span != null) {
                    if (span[1] > 1) sb.append(" colspan=\"").append(span[1]).append("\"")
                    if (span[0] > 1) sb.append(" rowspan=\"").append(span[0]).append("\"")
                }
                val css = StringBuilder()
                st?.let {
                    if (it.bold) css.append("font-weight:700;")
                    if (it.italic) css.append("font-style:italic;")
                    it.color?.let { cc -> css.append("color:#$cc;") }
                    it.fill?.let { ff -> if (ff != "FFFFFF") css.append("background:#$ff;") }
                    if (it.numFmt == 9 || it.numFmt == 10) css.append("text-align:right;")
                }
                if (txt != null && txt.toDoubleOrNull() != null && (st == null || st.numFmt == 0)) css.append("text-align:right;")
                if (css.isNotEmpty()) sb.append(" style=\"").append(css).append("\"")
                sb.append(">")
                sb.append(if (txt.isNullOrEmpty()) "&nbsp;" else esc(txt).replace("\n", "<br>"))
                sb.append("</td>")
            }
            sb.append("</tr>")
        }
        sb.append("</table>")
        return sb.toString()
    }
}
