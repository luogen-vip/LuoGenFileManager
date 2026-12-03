package com.luogen.filehub.data

import android.content.Context
import java.io.File

/**
 * 一批“其实都是文本”的文件：直接进代码查看器（自动换行 + 高亮）。
 * 另外日历 .ics、通讯录 .vcf 单独排成卡片页。
 */
object TextExtra {

    /** 当作纯文本/代码打开的后缀 */
    val CODE_EXT = setOf(
        "toml", "ini", "cfg", "conf", "properties", "env", "editorconfig", "gitignore", "gitattributes",
        "npmrc", "yarnrc", "dockerfile", "containerfile", "makefile", "mk", "cmake", "gradle", "kts",
        "sql", "proto", "graphql", "gql", "org", "adoc", "asciidoc", "rst", "tex", "latex", "bib",
        "mdx", "nfo", "log", "diff", "patch", "plt", "bdf", "pcf", "psf", "sln", "csproj", "vbproj",
        "vcxproj", "xcconfig", "plist", "xaml", "storyboard", "xib", "manifest", "desktop",
        "service", "socket", "timer", "rules", "lua", "tcl", "awk", "sed", "vim", "vimrc", "emacs",
        "asm", "s", "nasm", "f90", "f", "for", "pas", "dpr", "lpr", "cob", "cbl", "ada", "adb", "ads",
        "vhd", "vhdl", "sv", "svh", "v", "verilog", "tcl2", "r", "rmd", "jl", "m", "mm", "swift",
        "dart", "scala", "clj", "cljs", "ex", "exs", "erl", "hrl", "hs", "lhs", "ml", "mli", "fs",
        "fsx", "nim", "zig", "cr", "d", "vala", "groovy", "gvy", "psm1", "psd1", "reg", "inf",
        "babelrc", "browserslistrc", "htaccess", "webmanifest", "lock", "sum", "mod", "work", "gitmodules"
    )

    fun isCodeText(name: String): Boolean {
        val e = name.substringAfterLast('.', "").lowercase()
        return e in CODE_EXT
    }

    /** 日历 / 通讯录：排成卡片 */
    fun cardPage(ctx: Context, f: File): String? {
        val e = f.name.substringAfterLast('.', "").lowercase()
        if (e != "ics" && e != "ical" && e != "vcf" && e != "vcard") return null
        val text = try { f.readText() } catch (_: Throwable) { return null }
        val sb = StringBuilder()
        sb.append("<!doctype html><html><head><meta charset=\"utf-8\">")
        sb.append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
        sb.append("<style>body{margin:0;padding:16px;background:#11141b;color:#d7dce6;font-family:sans-serif}")
        sb.append("h2{font-size:16px;margin:0 0 10px}.k{color:#8c93a8;font-size:12px}")
        sb.append(".c{background:#1a1f2b;border-radius:10px;padding:11px 13px;margin-bottom:9px}")
        sb.append(".t{font-size:14px;color:#dfe6f2}.s{font-size:12px;color:#8c93a8;margin-top:4px;line-height:1.6}")
        sb.append("</style></head><body>")
        sb.append("<h2>").append(MailView.esc(f.name)).append("</h2>")
        if (e == "ics" || e == "ical") {
            val events = Regex("(?s)BEGIN:VEVENT(.*?)END:VEVENT").findAll(text).toList()
            sb.append("<div class=\"k\">日历 · ").append(events.size).append(" 个事件</div><br>")
            for (ev in events.take(200)) {
                val b = ev.groupValues[1]
                fun field(k: String) = Regex("(?m)^" + k + "[^:]*:(.*)$").find(b)?.groupValues?.get(1)?.trim() ?: ""
                val title = field("SUMMARY")
                val start = field("DTSTART")
                val end = field("DTEND")
                val loc = field("LOCATION")
                val desc = field("DESCRIPTION")
                sb.append("<div class=\"c\"><div class=\"t\">").append(MailView.esc(title.ifBlank { "（无标题）" })).append("</div>")
                sb.append("<div class=\"s\">").append(MailView.esc(prettyTime(start)))
                if (end.isNotBlank()) sb.append(" → ").append(MailView.esc(prettyTime(end)))
                sb.append("</div>")
                if (loc.isNotBlank()) sb.append("<div class=\"s\">地点：").append(MailView.esc(loc)).append("</div>")
                if (desc.isNotBlank()) sb.append("<div class=\"s\">").append(MailView.esc(desc.take(600))).append("</div>")
                sb.append("</div>")
            }
        } else {
            val cards = Regex("(?s)BEGIN:VCARD(.*?)END:VCARD").findAll(text).toList()
            sb.append("<div class=\"k\">通讯录 · ").append(cards.size).append(" 张名片</div><br>")
            for (c in cards.take(200)) {
                val b = c.groupValues[1]
                fun field(k: String) = Regex("(?m)^" + k + "[^:]*:(.*)$").find(b)?.groupValues?.get(1)?.trim() ?: ""
                val name = field("FN").ifBlank { field("N").replace(';', ' ') }
                sb.append("<div class=\"c\"><div class=\"t\">").append(MailView.esc(name.ifBlank { "（无名字）" })).append("</div>")
                listOf("TEL" to "电话", "EMAIL" to "邮箱", "ORG" to "单位", "TITLE" to "职位", "ADR" to "地址", "NOTE" to "备注").forEach { (k, label) ->
                    val v = field(k)
                    if (v.isNotBlank()) sb.append("<div class=\"s\">").append(label).append("：").append(MailView.esc(v)).append("</div>")
                }
                sb.append("</div>")
            }
        }
        if (sb.length < 400) return null
        sb.append("</body></html>")
        val dir = File(ctx.cacheDir, "cardview").apply { mkdirs() }
        val out = File(dir, "card_${f.name.hashCode()}.html")
        out.writeText(sb.toString())
        return out.absolutePath
    }

    private fun prettyTime(raw: String): String {
        if (raw.isBlank()) return ""
        val t = raw.replace("Z", "").replace("-", "").replace(":", "")
        return try {
            if (t.length >= 13) {
                "${t.substring(0, 4)}-${t.substring(4, 6)}-${t.substring(6, 8)} ${t.substring(9, 11)}:${t.substring(11, 13)}"
            } else if (t.length >= 8) {
                "${t.substring(0, 4)}-${t.substring(4, 6)}-${t.substring(6, 8)}"
            } else raw
        } catch (_: Throwable) { raw }
    }
}
