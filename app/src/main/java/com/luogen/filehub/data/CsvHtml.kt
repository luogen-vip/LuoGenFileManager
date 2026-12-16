package com.luogen.filehub.data

import android.content.Context
import java.io.File

/**
 * CSV / TSV / PSV 表格预览：把表格转成一张带表头、能横向滚动的 HTML，
 * 用内置 WebView 显示，比纯文本对齐好读得多（不会因为逗号里有引号就错位）。
 */
object CsvHtml {

    val EXT = setOf("csv", "tsv", "psv", "dif", "slk")

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXT

    fun page(ctx: Context, f: File): File {
        val ext = f.extension.lowercase()
        val sep = when (ext) {
            "tsv" -> '\t'
            "psv" -> '|'
            else -> ','
        }
        val bytes = try {
            java.io.FileInputStream(f).use { ins ->
                val buf = ByteArray(minOf(f.length(), 8L * 1024 * 1024).toInt())
                var n = 0
                while (n < buf.size) {
                    val r = ins.read(buf, n, buf.size - n)
                    if (r <= 0) break
                    n += r
                }
                buf.copyOf(n)
            }
        } catch (_: Throwable) {
            ByteArray(0)
        }
        // Excel「ANSI」导出的中文 CSV 是 GBK；原实现回退 ISO_8859_1 会整篇乱码。
        // 复用工程里的 TextSniff（含 GB18030），按真实编码解码。
        val sniffed = TextSniff.sniff(bytes)
        var text = String(bytes, sniffed.charset)
        text = text.removePrefix("\uFEFF")

        val rows = ArrayList<List<String>>()
        var cur = StringBuilder()
        val row = ArrayList<String>()
        var quoted = false
        var i = 0
        val limitRows = 5000
        while (i < text.length && rows.size < limitRows) {
            val c = text[i]
            when {
                quoted && c == '"' && i + 1 < text.length && text[i + 1] == '"' -> { cur.append('"'); i++ }
                c == '"' -> quoted = !quoted
                !quoted && (c == sep || c == '\n' || c == '\r') -> {
                    row.add(cur.toString()); cur = StringBuilder()
                    if (c != sep) {
                        if (row.any { it.isNotEmpty() } || rows.isEmpty()) rows.add(row.toList())
                        row.clear()
                        if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                    }
                }
                else -> cur.append(c)
            }
            i++
        }
        if (cur.isNotEmpty() || row.isNotEmpty()) {
            row.add(cur.toString())
            rows.add(row.toList())
        }

        val sb = StringBuilder()
        sb.append(
            "<!doctype html><html><head><meta charset=\"utf-8\">" +
                "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
                "<style>body{margin:0;background:#12141a;color:#e6e8ee;font:13px/1.5 -apple-system,'PingFang SC','Microsoft YaHei',sans-serif;}" +
                ".bar{position:sticky;top:0;background:#1b1f29;padding:12px 14px;border-bottom:1px solid #2c3242;font-size:15px;font-weight:600;}" +
                ".bar span{display:block;font-size:12px;font-weight:400;color:#8c93a8;margin-top:4px;}" +
                ".wrap{overflow:auto;}table{border-collapse:collapse;white-space:nowrap;}" +
                "th,td{border:1px solid #2a3040;padding:6px 10px;max-width:340px;overflow:hidden;text-overflow:ellipsis;}" +
                "th{background:#212736;position:sticky;top:0;font-weight:600;color:#bfe3ff;}" +
                "tr:nth-child(even) td{background:#161a23;}" +
                "</style></head><body>"
        )
        sb.append("<div class=\"bar\">").append(esc(f.name))
        sb.append("<span>共 ").append(rows.size).append(" 行")
        if (rows.isNotEmpty()) sb.append("，").append(rows[0].size).append(" 列")
        sb.append("（只显示前 5000 行）</span></div><div class=\"wrap\"><table>")
        rows.forEachIndexed { idx, r ->
            sb.append("<tr>")
            val cells = if (r.size > 60) r.subList(0, 60) else r
            cells.forEach { cell ->
                if (idx == 0) sb.append("<th>").append(esc(cell)).append("</th>")
                else sb.append("<td>").append(esc(cell)).append("</td>")
            }
            sb.append("</tr>")
        }
        sb.append("</table></div></body></html>")

        val out = File(cacheDir(ctx), "csv_" + f.name.hashCode() + "_" + f.length() + ".html")
        out.writeText(sb.toString())
        return out
    }

    private fun cacheDir(ctx: Context): File {
        val d = File(ctx.cacheDir, "csvview")
        if (!d.exists()) d.mkdirs()
        return d
    }

    private fun esc(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
