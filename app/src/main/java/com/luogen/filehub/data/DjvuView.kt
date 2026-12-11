package com.luogen.filehub.data

import android.content.Context
import java.io.File

/** DjVu 扫描书：给出页数、尺寸、内嵌文字层；位图层是 JB2 压缩，本版本不解图。 */
object DjvuView {

    val EXT = setOf("djvu", "djv", "iw44")

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXT

    fun page(ctx: Context, f: File): String? {
        if (f.length() > 128L * 1024 * 1024) return null
        val b = try { f.readBytes() } catch (_: Throwable) { return null }
        if (b.size < 16) return null
        val magic = String(b, 0, 8, Charsets.ISO_8859_1)
        if (!magic.startsWith("AT&TFORM") && !magic.startsWith("FORM")) return null
        val formType = String(b, 12, 4, Charsets.ISO_8859_1)
        val sb = StringBuilder()
        var pages = 0
        var text = ""
        if (formType == "DJVM") {
            // 多页容器：每个 FORM:DJVU 是一页
            var p = 16
            while (p + 12 <= b.size) {
                if (!String(b, p, 4, Charsets.ISO_8859_1).equals("FORM", true)) { p++; continue }
                val len = be32(b, p + 4)
                val t = String(b, p + 8, 4, Charsets.ISO_8859_1)
                if (t == "DJVU") pages++
                if (len <= 0 || p + 8 + len > b.size) break
                if (text.length < 20000) text += textLayer(b, p + 12, p + 8 + len)
                p += 8 + len
            }
        } else {
            pages = 1
            text = textLayer(b, 16, b.size)
        }
        sb.append("<!doctype html><html><head><meta charset=\"utf-8\">")
        sb.append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
        sb.append("<style>body{margin:0;padding:16px;background:#11141b;color:#d7dce6;font-family:sans-serif;line-height:1.7;font-size:14px}")
        sb.append("h2{font-size:16px;margin:0 0 10px}.k{color:#8c93a8;font-size:12px}.w{color:#ffcf8a;margin:14px 0;font-size:13px}")
        sb.append("pre{white-space:pre-wrap;font-family:serif;font-size:15px;color:#c9d1df}</style></head><body>")
        sb.append("<h2>").append(MailView.esc(f.name)).append("</h2>")
        sb.append("<div class=\"k\">DjVu 扫描文档 · ").append(if (pages > 1) "$pages 页" else "单页")
        sb.append(" · ").append(f.length() / 1024).append(" KB</div>")
        sb.append("<div class=\"w\">位图页面用的是 JB2 小波压缩，当前版本还没有它的解码器，所以这里画不出书页。<br>")
        sb.append("但文件结构、页数、以及扫描软件写进去的文字层（OCR 结果）能读出来，下面就是。</div>")
        if (text.isNotBlank()) {
            sb.append("<pre>").append(MailView.esc(text.take(20000))).append("</pre>")
        } else {
            sb.append("<div class=\"k\">这个文件没带文字层，只能看到扫描图，所以要等 JB2 解码器。</div>")
        }
        sb.append("</body></html>")
        val dir = File(ctx.cacheDir, "djvuview").apply { mkdirs() }
        val out = File(dir, "djvu_${f.name.hashCode()}.html")
        out.writeText(sb.toString())
        return out.absolutePath
    }

    /** TXTa 是明文 XML，TXTz 是 bzz 压缩（这里只处理明文） */
    private fun textLayer(b: ByteArray, from: Int, to: Int): String {
        var p = from
        val limit = minOf(to, b.size)
        while (p + 8 <= limit) {
            val id = String(b, p, 4, Charsets.ISO_8859_1)
            val len = be32(b, p + 4)
            if (id == "TXTz" || id == "TXTa") {
                val s = p + 8
                val e = minOf(s + len, limit)
                if (e > s) {
                    val raw = b.copyOfRange(s, e)
                    val txt = if (id == "TXTa") String(raw, Charsets.UTF_8) else ""
                    return txt.replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()
                }
            }
            if (len < 0 || p + 8 + len > limit) break
            p += 8 + len + (len and 1)
        }
        return ""
    }

    private fun be32(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or
            ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)
}
