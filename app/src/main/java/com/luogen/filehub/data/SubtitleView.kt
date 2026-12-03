package com.luogen.filehub.data

import android.content.Context
import java.io.File

/** 字幕 / 歌词：解析时间轴，按「时间 + 文本」列表展示，顺带标出总时长与条数。 */
object SubtitleView {

    val EXT = setOf("srt", "vtt", "ass", "ssa", "sbv", "lrc", "itt", "ttml", "dfxp", "smi", "sami", "cc", "scc", "stl")

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXT

    class Cue(val start: Double, val end: Double, val text: String)

    fun page(ctx: Context, f: File): String? {
        val raw = try { f.readText() } catch (_: Throwable) { return null }
        val ext = f.name.substringAfterLast('.', "").lowercase()
        val cues = when (ext) {
            "ass", "ssa" -> parseAss(raw)
            "lrc" -> parseLrc(raw)
            "vtt", "sbv", "itt", "ttml", "dfxp", "smi", "sami" -> parseSrtLike(raw)
            else -> parseSrt(raw)
        }
        if (cues.isEmpty()) return null
        val sb = StringBuilder()
        sb.append(MailView.htmlHead(f.name))
        sb.append("<h1>").append(MailView.esc(f.name)).append("</h1>")
        val total = cues.maxOfOrNull { it.end } ?: 0.0
        sb.append("<div class=\"k\">").append(ext.uppercase()).append(" · ")
            .append(cues.size).append(" 条 · 总时长 ").append(fmt(total)).append("</div>")
        sb.append("<table>")
        cues.take(2000).forEach { c ->
            sb.append("<tr><td>").append(fmt(c.start)).append("<br><span style=\"color:#5a6474\">")
                .append(fmt(c.end)).append("</span></td><td>")
                .append(MailView.esc(c.text).replace("\n", "<br>")).append("</td></tr>")
        }
        sb.append("</table>")
        if (cues.size > 2000) sb.append("<div class=\"k\">只显示前 2000 条</div>")
        sb.append("</body></html>")
        val out = File(File(ctx.cacheDir, "subview").apply { mkdirs() }, f.name.hashCode().toString() + ".html")
        out.writeText(sb.toString())
        return out.absolutePath
    }

    private fun parseSrt(raw: String): List<Cue> {
        val out = ArrayList<Cue>()
        val blocks = raw.replace("\r\n", "\n").split(Regex("\n\\s*\n"))
        val timeRe = Regex("(\\d{1,2}):(\\d{1,2}):(\\d{1,2})[,.](\\d{1,3})\\s*-->\\s*(\\d{1,2}):(\\d{1,2}):(\\d{1,2})[,.](\\d{1,3})")
        for (b in blocks) {
            val m = timeRe.find(b) ?: continue
            val g = m.groupValues
            val start = g[1].toInt() * 3600 + g[2].toInt() * 60 + g[3].toInt() + g[4].padEnd(3, '0').toInt() / 1000.0
            val end = g[5].toInt() * 3600 + g[6].toInt() * 60 + g[7].toInt() + g[8].padEnd(3, '0').toInt() / 1000.0
            val text = b.substring(m.range.last + 1).trim()
            if (text.isNotEmpty()) out.add(Cue(start, end, text))
        }
        return out
    }

    private fun parseSrtLike(raw: String): List<Cue> {
        // WebVTT / SBV / TTML 都可能是 00:00:01.000 --> ... 或 begin="..." end="..."
        val out = parseSrt(raw).toMutableList()
        if (out.isNotEmpty()) return out
        val re = Regex("begin=\"([^\"]+)\"[^>]*end=\"([^\"]+)\"[^>]*>([^<]*)<")
        for (m in re.findAll(raw)) {
            val s = clock(m.groupValues[1]); val e = clock(m.groupValues[2])
            val t = m.groupValues[3].trim()
            if (t.isNotEmpty()) out.add(Cue(s, e, t))
        }
        if (out.isNotEmpty()) return out
        // SBV: 0:00:01.000,0:00:04.000
        val re2 = Regex("(\\d{1,2}:\\d{2}:\\d{2}\\.\\d{3}),(\\d{1,2}:\\d{2}:\\d{2}\\.\\d{3})\\n([\\s\\S]*?)(?=\\n\\d|\\z)")
        for (m in re2.findAll(raw)) {
            out.add(Cue(clock(m.groupValues[1]), clock(m.groupValues[2]), m.groupValues[3].trim()))
        }
        return out
    }

    private fun parseAss(raw: String): List<Cue> {
        val out = ArrayList<Cue>()
        val lines = raw.replace("\r\n", "\n").split("\n")
        var textIdx = 9
        var startIdx = 1
        var endIdx = 2
        var inEvents = false
        val clockRe = Regex("(\\d+):(\\d{1,2}):(\\d{1,2})[.:](\\d{1,2})")
        for (line in lines) {
            val l = line.trim()
            if (l.startsWith("[Events]", true)) { inEvents = true; continue }
            if (l.startsWith("[")) { inEvents = false }
            if (!inEvents) continue
            if (l.startsWith("Format:", true)) {
                val fields = l.substringAfter(':').split(',').map { it.trim().lowercase() }
                fields.forEachIndexed { i, f ->
                    when (f) {
                        "start" -> startIdx = i
                        "end" -> endIdx = i
                        "text" -> textIdx = i
                    }
                }
                continue
            }
            if (!l.startsWith("Dialogue:", true)) continue
            val parts = l.substringAfter(':').split(',')
            if (parts.size <= maxOf(textIdx, maxOf(startIdx, endIdx))) continue
            val s = clock(parts[startIdx]); val e = clock(parts[endIdx])
            val t = parts.drop(textIdx).joinToString(",").replace(Regex("\\{[^}]*}"), "").replace("\\N", "\n").trim()
            if (t.isNotEmpty()) out.add(Cue(s, e, t))
        }
        return out
    }

    private fun parseLrc(raw: String): List<Cue> {
        val out = ArrayList<Cue>()
        val re = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]\\s*([^\\[]*)")
        for (m in re.findAll(raw)) {
            val s = m.groupValues[1].toInt() * 60 + m.groupValues[2].toInt() + (m.groupValues[3].takeIf { it.isNotEmpty() }?.padEnd(3, '0')?.toInt() ?: 0) / 1000.0
            val t = m.groupValues[4].trim()
            if (t.isNotEmpty()) out.add(Cue(s, s + 4.0, t))
        }
        return out.sortedBy { it.start }
    }

    private fun clock(s: String): Double {
        val t = s.trim()
        val m = Regex("(\\d+):(\\d{1,2}):(\\d{1,2})[.:](\\d{1,3})").find(t)
        if (m != null) {
            val g = m.groupValues
            return g[1].toInt() * 3600 + g[2].toInt() * 60 + g[3].toInt() + g[4].padEnd(3, '0').toInt() / 1000.0
        }
        val m2 = Regex("(\\d{1,2}):(\\d{2})\\.(\\d{1,3})").find(t)
        if (m2 != null) return m2.groupValues[1].toInt() * 60 + m2.groupValues[2].toInt() + m2.groupValues[3].padEnd(3, '0').toInt() / 1000.0
        return 0.0
    }

    private fun fmt(t: Double): String {
        val s = t.toInt()
        return String.format("%02d:%02d", s / 60, s % 60)
    }
}
