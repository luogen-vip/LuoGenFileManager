package com.luogen.filehub.data

import android.content.Context
import java.io.File

/** Windows .lnk / .url、Linux .desktop、macOS .webloc：把目标、参数、图标读出来。 */
object LinkView {

    val EXT = setOf("lnk", "url", "desktop", "webloc", "website", "shortcut", "appref-ms")

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXT

    fun page(ctx: Context, f: File): String? {
        val ext = f.name.substringAfterLast('.', "").lowercase()
        val rows = ArrayList<Pair<String, String>>()
        when (ext) {
            "lnk" -> rows.addAll(parseLnk(f))
            "desktop" -> rows.addAll(parseIni(f))
            "url", "website" -> rows.addAll(parseIni(f))
            "webloc" -> {
                val t = TextRead.prefix(f, 8 * 1024 * 1024) ?: ""
                Regex("<string>([^<]+)</string>").find(t)?.let { rows.add("网址" to it.groupValues[1]) }
            }
            "appref-ms" -> {
                val t = TextRead.prefix(f, 8 * 1024 * 1024) ?: ""
                rows.add("内容" to t.take(500))
            }
            "shortcut" -> return null // macOS 快捷指令是 plist，走结构说明
        }
        if (rows.isEmpty()) return null
        val sb = StringBuilder()
        sb.append(MailView.htmlHead(f.name))
        sb.append("<h1>").append(MailView.esc(f.name)).append("</h1>")
        sb.append("<div class=\"k\">快捷方式</div><table>")
        for ((k, v) in rows) {
            sb.append("<tr><td>").append(MailView.esc(k)).append("</td><td>").append(MailView.esc(v)).append("</td></tr>")
        }
        sb.append("</table></body></html>")
        val out = File(File(ctx.cacheDir, "linkview").apply { mkdirs() }, f.name.hashCode().toString() + ".html")
        out.writeText(sb.toString())
        return out.absolutePath
    }

    private fun parseIni(f: File): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        try {
            f.readLines().forEach { line ->
                val l = line.trim()
                if (l.isEmpty() || l.startsWith("[") || l.startsWith("#") || l.startsWith(";")) return@forEach
                val c = l.indexOf('=')
                if (c > 0) out.add(l.substring(0, c).trim() to l.substring(c + 1).trim())
            }
        } catch (_: Throwable) {
        }
        return out
    }

    private fun parseLnk(f: File): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        if (f.length() > 8L * 1024 * 1024) return out
        val b = try { f.readBytes() } catch (_: Throwable) { return out }
        if (b.size < 76) return out
        if (leInt(b, 0) != 0x4C) return out
        val flags = leInt(b, 0x14)
        var p = 76
        if (flags and 0x01 != 0) {
            val idListSize = leShort(b, p)
            p += 2 + idListSize
        }
        if (flags and 0x02 != 0 && p + 12 <= b.size) {
            val liSize = leInt(b, p)
            val liFlags = leInt(b, p + 8)
            val localBase = if (liFlags and 0x01 != 0) {
                val off = leInt(b, p + 16)
                readZ(b, p + off, ansi = true)
            } else ""
            val suffix = if (liFlags and 0x01 != 0) {
                val off = leInt(b, p + 24)
                readZ(b, p + off, ansi = true)
            } else ""
            val base = if (liFlags and 0x01 != 0) readZ(b, p + leInt(b, p + 16), ansi = true) else ""
            if (base.isNotBlank()) out.add("本地目标" to (base + suffix))
            if (liFlags and 0x02 != 0) {
                out.add("网络目标" to readZ(b, p + leInt(b, p + 20), ansi = true))
            }
            p += liSize.coerceAtLeast(0)
        }
        if (flags and 0x04 != 0) {
            p += leShort(b, p) + 2
        }
        if (flags and 0x08 != 0 && p + 2 <= b.size) {
            val n = leShort(b, p)
            out.add("描述" to String(b, p + 2, n.coerceAtMost(maxOf(0, b.size - p - 2)), Charsets.ISO_8859_1))
            p += 2 + n
        }
        if (flags and 0x20 != 0 && p + 2 <= b.size) {
            val n = leShort(b, p)
            out.add("参数" to String(b, p + 2, n.coerceAtMost(maxOf(0, b.size - p - 2)), Charsets.ISO_8859_1))
            p += 2 + n
        }
        if (flags and 0x40 != 0 && p + 2 <= b.size) {
            val n = leShort(b, p)
            out.add("起始位置" to String(b, p + 2, n.coerceAtMost(maxOf(0, b.size - p - 2)), Charsets.ISO_8859_1))
            p += 2 + n
        }
        if (out.isEmpty()) out.add("说明" to "这是 Windows 快捷方式，但没有解析出可读目标（可能指向了 MSI 或特殊对象）")
        return out
    }

    private fun readZ(b: ByteArray, off: Int, ansi: Boolean): String {
        if (off !in 0 until b.size) return ""
        val sb = StringBuilder()
        var i = off
        if (ansi) {
            while (i < b.size && b[i].toInt() != 0) {
                sb.append((b[i].toInt() and 0xFF).toChar()); i++
            }
            val s = sb.toString()
            val utf = try { String(s.toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8) } catch (_: Throwable) { s }
            return if (utf.count { it == '\uFFFD' } > 2) s else utf
        } else {
            while (i + 1 < b.size && !(b[i].toInt() == 0 && b[i + 1].toInt() == 0)) {
                sb.append((b[i].toInt() and 0xFF).toChar()); i += 2
            }
            return sb.toString()
        }
    }

    private fun leInt(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)

    private fun leShort(b: ByteArray, o: Int): Int =
        if (o + 1 < b.size) (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) else 0
}
