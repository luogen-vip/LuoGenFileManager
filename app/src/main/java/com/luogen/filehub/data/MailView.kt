package com.luogen.filehub.data

import java.io.File

/**
 * 邮件文件预览：.eml（RFC822 / MIME）解析出主题、收发件人、时间、正文、附件清单。
 * .msg 是 Outlook 的 CFB 复合文档，只能给结构说明，不硬解正文。
 */
object MailView {

    val EXT = setOf("eml", "msg", "mbox", "mbx")

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXT

    class Mail(
        val headers: List<Pair<String, String>>,
        val bodyHtml: String,
        val attachments: List<String>
    )

    fun page(ctx: android.content.Context, f: File): String? {
        val ext = f.name.substringAfterLast('.', "").lowercase()
        if (ext == "msg") return null // 交给 BinaryInfo 的结构页
        val raw = try {
            if (f.length() > 64L * 1024 * 1024) return null
            val bytes = f.readBytes()
            String(bytes, Charsets.UTF_8)
        } catch (_: Throwable) {
            null
        } ?: return null
        if (!raw.contains(":")) return null
        val m = parse(raw) ?: return null
        val sb = StringBuilder()
        sb.append(htmlHead(f.name))
        sb.append("<h1>").append(esc(f.name)).append("</h1>")
        sb.append("<div class=\"k\">邮件</div><table>")
        for ((k, v) in m.headers) {
            if (k.lowercase() in setOf("content-type", "content-transfer-encoding", "mime-version")) continue
            sb.append("<tr><td>").append(esc(k)).append("</td><td>").append(esc(decodeWords(v))).append("</td></tr>")
        }
        sb.append("</table>")
        if (m.attachments.isNotEmpty()) {
            sb.append("<div class=\"k\">附件 ").append(m.attachments.size).append(" 个</div><ul>")
            for (a in m.attachments) sb.append("<li>").append(esc(a)).append("</li>")
            sb.append("</ul>")
        }
        sb.append("<div class=\"k\">正文</div><div class=\"body\">")
        sb.append(sanitize(m.bodyHtml))
        sb.append("</div></body></html>")
        val out = cacheOut(ctx, f)
        AtomicWrite.text(out, sb.toString())
        return out.absolutePath
    }

    private fun cacheOut(ctx: android.content.Context, f: File): File =
        File(File(ctx.cacheDir, "mailview").apply { mkdirs() }, f.name.hashCode().toString() + ".html")

    /**
     * 编辑过原 .eml 之后重新生成预览。
     * 如果文件已经不是合法邮件（用户把内容整段替换成普通文字），就退化成“原文”页，
     * 绝不继续显示上一次的旧邮件缓存。
     */
    fun refresh(ctx: android.content.Context, f: File): String? {
        // .msg 是二进制复合文档，预览页是结构说明而不是缓存 HTML，绝不重写成原文。
        if (f.name.substringAfterLast('.', "").lowercase() == "msg") return null
        val fresh = page(ctx, f)
        if (fresh != null) return fresh
        val raw = try {
            if (f.length() > 64L * 1024 * 1024) return null
            String(f.readBytes(), Charsets.UTF_8)
        } catch (_: Throwable) {
            null
        } ?: return null
        val sb = StringBuilder()
        sb.append(htmlHead(f.name))
        sb.append("<h1>").append(esc(f.name)).append("</h1>")
        sb.append("<div class=\"k\">原文（当前内容不是标准邮件格式）</div>")
        sb.append("<pre class=\"body\" style=\"white-space:pre-wrap\">").append(esc(raw)).append("</pre>")
        sb.append("</body></html>")
        val out = cacheOut(ctx, f)
        AtomicWrite.text(out, sb.toString())
        return out.absolutePath
    }

    /** 邮件正文是外部内容：去掉脚本、内嵌页面和 on* 事件，避免在本地 WebView 里执行 */
    private fun sanitize(html: String): String {
        var h = html
        h = Regex("(?is)<\\s*(script|iframe|object|embed|frame|frameset|link|meta)[^>]*>.*?<\\s*/\\s*\\1\\s*>").replace(h, "")
        h = Regex("(?is)<\\s*(script|iframe|object|embed|frame|frameset|link|meta)[^>]*/?>").replace(h, "")
        h = Regex("(?i)\\son[a-z]+\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)").replace(h, "")
        h = Regex("(?i)javascript\\s*:").replace(h, "")
        return h
    }

    fun parse(rawText: String): Mail? {
        val norm = rawText.replace("\r\n", "\n")
        val split = norm.indexOf("\n\n")
        val head = if (split > 0) norm.substring(0, split) else norm.take(8192)
        val body = if (split > 0) norm.substring(split + 2) else ""
        val headers = ArrayList<Pair<String, String>>()
        var lastKey = ""
        for (line in head.split("\n")) {
            if (line.startsWith(" ") || line.startsWith("\t")) {
                if (headers.isNotEmpty()) {
                    val (k, v) = headers.removeAt(headers.size - 1)
                    headers.add(k to (v + " " + line.trim()))
                }
            } else {
                val c = line.indexOf(':')
                if (c > 0) {
                    lastKey = line.substring(0, c).trim()
                    headers.add(lastKey to line.substring(c + 1).trim())
                }
            }
        }
        if (lastKey.isEmpty()) return null
        val ctype = headers.firstOrNull { it.first.equals("Content-Type", true) }?.second ?: "text/plain"
        val attachments = ArrayList<String>()
        val bodyHtml = extractBody(ctype, headers, body, attachments) ?: ""
        return Mail(headers, bodyHtml, attachments)
    }

    private fun extractBody(ctype: String, headers: List<Pair<String, String>>, body: String, atts: MutableList<String>): String? {
        val lower = ctype.lowercase()
        if (lower.startsWith("multipart/")) {
            val boundary = Regex("boundary=\"?([^\";]+)\"?", RegexOption.IGNORE_CASE).find(ctype)?.groupValues?.get(1) ?: return null
            val parts = body.split("--$boundary")
            val out = StringBuilder()
            for (p in parts) {
                val t = p.trim('\n')
                if (t.startsWith("--")) break
                if (t.isBlank()) continue
                val idx = t.indexOf("\n\n")
                val ph = if (idx > 0) t.substring(0, idx) else ""
                val pb = if (idx > 0) t.substring(idx + 2) else t
                val pct = Regex("Content-Type:\\s*([^\\n;]+)", RegexOption.IGNORE_CASE).find(ph)?.groupValues?.get(1)?.trim() ?: "text/plain"
                val name = Regex("name\\*?=\"?([^\"\\n;]+)\"?", RegexOption.IGNORE_CASE).find(ph)?.groupValues?.get(1)
                val disp = Regex("Content-Disposition:\\s*([^\\n;]+)", RegexOption.IGNORE_CASE).find(ph)?.groupValues?.get(1)?.trim() ?: ""
                if (name != null || disp.startsWith("attachment", true)) {
                    atts.add((name ?: "附件").trim() + " · " + pct)
                    continue
                }
                if (pct.startsWith("multipart/")) {
                    val nested = extractBody(pct, emptyList(), pb, atts)
                    if (!nested.isNullOrBlank()) out.append(nested)
                    continue
                }
                val cte = Regex("Content-Transfer-Encoding:\\s*(\\S+)", RegexOption.IGNORE_CASE).find(ph)?.groupValues?.get(1) ?: ""
                val text = decodeBody(pb, cte)
                if (pct.contains("html", true)) out.append("<div>").append(text).append("</div>")
                else if (text.isNotBlank()) out.append("<pre>").append(esc(text)).append("</pre>")
            }
            return out.toString()
        }
        val cte = headers.firstOrNull { it.first.equals("Content-Transfer-Encoding", true) }?.second ?: ""
        val text = decodeBody(body, cte)
        return if (lower.contains("html")) text else "<pre>" + esc(text) + "</pre>"
    }

    private fun decodeBody(s: String, cte: String): String {
        val t = s.trim()
        val bytes = when {
            cte.contains("base64", true) -> try {
                android.util.Base64.decode(t.replace(Regex("\\s"), ""), android.util.Base64.DEFAULT)
            } catch (_: Throwable) { t.toByteArray() }
            cte.contains("quoted-printable", true) -> decodeQp(t)
            else -> t.toByteArray()
        }
        val utf = String(bytes, Charsets.UTF_8)
        return if (utf.count { it == '\uFFFD' } > 3) String(bytes, Charsets.ISO_8859_1) else utf
    }

    private fun decodeQp(s: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '=' && i + 2 < s.length -> {
                    val hex = s.substring(i + 1, i + 3)
                    if (hex == "\n" || hex.startsWith("\r")) { i += 3 }
                    else {
                        val v = hex.toIntOrNull(16)
                        if (v != null) { out.write(v); i += 3 } else { out.write(c.code); i++ }
                    }
                }
                else -> { out.write(c.code); i++ }
            }
        }
        return out.toByteArray()
    }

    /** =?UTF-8?B?xxxx?= 这类编码词 */
    fun decodeWords(s: String): String {
        if (!s.contains("=?")) return s
        return Regex("=\\?([^?]+)\\?([BbQq])\\?([^?]*)\\?=").replace(s) { m ->
            try {
                val cs = m.groupValues[1].substringBefore('*')
                val mode = m.groupValues[2].uppercase()
                val data = m.groupValues[3]
                val bytes = if (mode == "B") android.util.Base64.decode(data, android.util.Base64.DEFAULT) else decodeQp(data.replace('_', ' '))
                String(bytes, charsetOf(cs))
            } catch (_: Throwable) {
                m.value
            }
        }
    }

    private fun charsetOf(name: String): java.nio.charset.Charset = try {
        java.nio.charset.Charset.forName(name)
    } catch (_: Throwable) {
        Charsets.UTF_8
    }

    fun htmlHead(title: String): String = """
        <!doctype html><html><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1">
        <style>
        body{margin:0;padding:16px;background:#12141a;color:#dce0e8;font-family:sans-serif;word-break:break-word}
        h1{font-size:16px;margin:0 0 6px}
        .k{color:#8c93a8;font-size:12px;margin:16px 0 4px}
        table{width:100%;border-collapse:collapse;font-size:13px}
        td{padding:6px 0;border-bottom:1px solid #232936;vertical-align:top}
        td:first-child{color:#8c93a8;width:34%}
        .body{margin-top:8px;font-size:14px;line-height:1.6;background:#0e1015;border-radius:10px;padding:12px}
        pre{white-space:pre-wrap;font-size:12px;color:#c9d1e0}
        ul{margin:6px 0 0 0;padding-left:20px;font-size:13px;color:#c9d1e0}
        img{max-width:100%;height:auto}
        </style></head><body>
    """.trimIndent()

    fun esc(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
