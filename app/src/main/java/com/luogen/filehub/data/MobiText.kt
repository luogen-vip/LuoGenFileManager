package com.luogen.filehub.data

import android.content.Context
import java.io.File

/** Mobi / AZW / AZW3 / PRC / PDB：解 PalmDOC 压缩，抽出真正的正文。 */
object MobiText {

    val EXT = setOf("mobi", "azw", "azw3", "prc", "pdb", "fb2")

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXT

    fun page(ctx: Context, f: File): String? {
        val ext = f.name.substringAfterLast('.', "").lowercase()
        if (ext == "fb2") return fb2(ctx, f)
        // MOBI 需要按整包偏移解析，截断会读错；超大文件直接拒绝，别用 readBytes 把内存撑爆
        if (f.length() > 64L * 1024 * 1024) return null
        val bytes = f.readBytes()
        if (bytes.size < 100) return null
        val numRecords = be16(bytes, 76)
        if (numRecords <= 0 || numRecords > 100000) return null
        val offsets = IntArray(numRecords)
        for (i in 0 until numRecords) {
            val at = 78 + i * 8
            if (at + 4 > bytes.size) return null
            offsets[i] = be32(bytes, at)
        }
        fun rec(i: Int): ByteArray {
            val s = offsets[i]
            val e = if (i + 1 < numRecords) offsets[i + 1] else bytes.size
            if (s < 0 || e > bytes.size || s >= e) return ByteArray(0)
            return bytes.copyOfRange(s, e)
        }
        val r0 = rec(0)
        if (r0.size < 16) return null
        val compression = be16(r0, 0)
        val textLen = be32(r0, 4)
        val textRecs = be16(r0, 8)
        val encrypted = be16(r0, 12)
        if (encrypted != 0) {
            return shell(ctx, f, "这本书加了 DRM 保护（加密标记 $encrypted），正文读不出来。", "")
        }
        val sb = StringBuilder()
        var used = 0
        for (i in 1..textRecs) {
            if (i >= numRecords) break
            val chunk = rec(i)
            val piece = when (compression) {
                1 -> chunk
                2 -> palmDoc(chunk)
                17480 -> return shell(ctx, f, "这本书用的是 HUFF/CDIC 压缩，当前版本还解不开。", "")
                else -> return shell(ctx, f, "不认识的压缩方式（$compression）。", "")
            }
            sb.append(String(piece, Charsets.ISO_8859_1))
            used += piece.size
            if (used > textLen + 4096) break
            if (sb.length > 800_000) break
        }
        var text = sb.toString()
        if (textLen in 1 until text.length) text = text.substring(0, textLen)
        // 编码
        val codec = if (r0.size > 32) be32(r0, 28) else 65001
        val raw = text.toByteArray(Charsets.ISO_8859_1)
        val decoded = when (codec) {
            65001 -> String(raw, Charsets.UTF_8)
            1252, 0 -> String(raw, Charsets.ISO_8859_1)
            // 中文 MOBI 常用 936(GBK)，俄文 1251，日文 932，韩文 949，繁体 950。
            // 以前全部按 ISO-8859-1 解，中文书正文整篇乱码。
            936 -> try { String(raw, java.nio.charset.Charset.forName("GB18030")) } catch (_: Throwable) { String(raw, Charsets.ISO_8859_1) }
            1251 -> try { String(raw, java.nio.charset.Charset.forName("windows-1251")) } catch (_: Throwable) { String(raw, Charsets.ISO_8859_1) }
            932 -> try { String(raw, java.nio.charset.Charset.forName("Shift_JIS")) } catch (_: Throwable) { String(raw, Charsets.ISO_8859_1) }
            949 -> try { String(raw, java.nio.charset.Charset.forName("EUC-KR")) } catch (_: Throwable) { String(raw, Charsets.ISO_8859_1) }
            950 -> try { String(raw, java.nio.charset.Charset.forName("Big5")) } catch (_: Throwable) { String(raw, Charsets.ISO_8859_1) }
            else -> String(raw, Charsets.ISO_8859_1)
        }
        val meta = meta(f, r0, bytes)
        val readable = htmlToText(decoded)
        if (readable.isBlank()) return shell(ctx, f, "解开了压缩，但正文是空的或全被识别成标记。", meta)
        return shell(ctx, f, meta, readable)
    }

    private fun meta(f: File, r0: ByteArray, all: ByteArray): String {
        val sb = StringBuilder()
        sb.append("文件：").append(f.name).append("　共 ").append(all.size / 1024).append(" KB")
        // 找 MOBI 头的书名（偏移 16 之后 headerLength 内 fullName 偏移 0x54）
        try {
            if (r0.size > 0x60) {
                val headerLen = be32(r0, 20)
                val fullNameOff = be32(r0, 0x54)
                val fullNameLen = be32(r0, 0x58)
                if (fullNameOff > 0 && fullNameOff + fullNameLen <= r0.size && fullNameLen in 1..200) {
                    val name = String(r0, fullNameOff, fullNameLen, Charsets.UTF_8).trim('\u0000', ' ')
                    if (name.isNotBlank()) sb.append("<br>书名：").append(MailView.esc(name))
                }
                if (headerLen > 0) sb.append("<br>MOBI 头长度：").append(headerLen)
            }
        } catch (_: Throwable) {}
        return sb.toString()
    }

    private fun shell(ctx: Context, f: File, info: String, body: String): String {
        val sb = StringBuilder()
        sb.append("<!doctype html><html><head><meta charset=\"utf-8\">")
        sb.append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
        sb.append("<style>body{margin:0;padding:14px 16px 40px;background:#11141b;color:#d7dce6;")
        sb.append("font-family:serif;line-height:1.75;font-size:16px}")
        sb.append(".i{color:#8c93a8;font-size:12px;font-family:sans-serif;margin-bottom:14px;line-height:1.6}")
        sb.append("p{margin:0 0 12px}</style></head><body>")
        sb.append("<div class=\"i\">").append(info).append("</div>")
        if (body.isNotBlank()) {
            for (line in body.split('\n')) {
                val t = line.trim()
                if (t.isNotEmpty()) sb.append("<p>").append(MailView.esc(t)).append("</p>")
            }
        }
        sb.append("</body></html>")
        val dir = File(ctx.cacheDir, "bookview").apply { mkdirs() }
        val tmp = File(dir, "mobi_${f.name.hashCode()}.html")
        AtomicWrite.text(tmp, sb.toString())
        return tmp.absolutePath
    }

    private fun fb2(ctx: Context, f: File): String? {
        val xml = TextRead.prefix(f, 16 * 1024 * 1024) ?: return null
        val title = Regex("<book-title>(.*?)</book-title>", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1) ?: ""
        val body = xml.substringAfter("<body", "").substringBefore("</body>")
        val text = htmlToText(body)
        if (text.isBlank()) return null
        return shell(ctx, f, "FB2 电子书　书名：${MailView.esc(title)}", text)
    }

    /** 去掉标记，留下能读的段落 */
    fun htmlToText(html: String): String {
        var s = html
        s = s.replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ")
        s = s.replace(Regex("(?i)<br\\s*/?>"), "\n")
        s = s.replace(Regex("(?i)</(p|div|h[1-6]|li|tr)>"), "\n")
        s = s.replace(Regex("<[^>]+>"), "")
        s = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
            .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
        s = s.replace(Regex("(?m)^\\s*[0-9A-Fa-f]{2,4}\\s*$"), "")  // 去掉残留的 filepos 标记
        return s.replace(Regex("[ \\t]+"), " ").replace(Regex("\n{3,}"), "\n\n").trim()
    }

    /** PalmDOC (LZ77) 解压 */
    private fun palmDoc(src: ByteArray): ByteArray {
        // 自己维护缓冲区；旧写法每遇到一次回溯就 toByteArray() 一次，整本解压是 O(n²)，主线程必卡死
        var buf = ByteArray(maxOf(1024, src.size * 2))
        var n = 0
        fun ensure(k: Int) {
            if (n + k > buf.size) {
                var cap = buf.size
                while (n + k > cap) cap *= 2
                buf = buf.copyOf(cap)
            }
        }
        var i = 0
        while (i < src.size) {
            val c = src[i].toInt() and 0xFF
            i++
            when {
                c == 0 -> { ensure(1); buf[n++] = 0 }
                c in 1..8 -> {
                    ensure(c)
                    for (k in 0 until c) if (i < src.size) buf[n++] = src[i++]
                }
                c in 0x09..0x7F -> { ensure(1); buf[n++] = c.toByte() }
                c in 0x80..0xBF -> {
                    if (i >= src.size) break
                    val c2 = src[i].toInt() and 0xFF
                    i++
                    val pair = (c shl 8) or c2
                    val dist = (pair shr 3) and 0x07FF
                    val len = (pair and 0x07) + 3
                    var from = n - dist
                    ensure(len)
                    for (k in 0 until len) {
                        // 逐字节拷贝，天然支持重叠区（from 与 n 距离可能小于 len）
                        if (from < 0 || from >= n) break
                        buf[n++] = buf[from++]
                    }
                }
                else -> {
                    ensure(2)
                    buf[n++] = 32
                    buf[n++] = (c xor 0x80).toByte()
                }
            }
        }
        return buf.copyOf(n)
    }

    private fun be16(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)

    private fun be32(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or
            ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)
}
