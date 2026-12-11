package com.luogen.filehub.data

import android.content.Context
import java.io.File
import java.util.zip.ZipFile

/**
 * 乐谱类预览：
 * - MIDI (.mid/.midi/.rmi)：解析事件，画成钢琴卷帘（音高 × 时间），能播放
 * - MuseScore (.mscz/.mscx) / MusicXML (.musicxml/.mxl)：解析音符，按小节列出
 */
object ScoreView {

    val EXT = setOf("mid", "midi", "rmi", "mscz", "mscx", "musicxml", "mxl")

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXT

    fun canPlay(name: String): Boolean {
        val e = name.substringAfterLast('.', "").lowercase()
        return e == "mid" || e == "midi" || e == "rmi"
    }

    fun page(ctx: Context, f: File): String? {
        // 乐谱解析是整文件读入内存：超过 32MB 先拒绝，避免一个坏文件把 App 撑爆
        if (f.length() > 32L * 1024 * 1024) return null
        val ext = f.name.substringAfterLast('.', "").lowercase()
        val html = when (ext) {
            "mid", "midi", "rmi" -> midiPage(f)
            else -> scorePage(f)
        } ?: return null
        val dir = File(ctx.cacheDir, "scoreview").apply { mkdirs() }
        val out = File(dir, "score_${f.name.hashCode()}.html")
        out.writeText(html)
        return out.absolutePath
    }

    // ---------------- MIDI ----------------
    private class Note(val pitch: Int, val start: Double, val dur: Double, val track: Int)
    private class TrackInfo(val name: String, val notes: Int, val program: Int)

    private fun midiPage(f: File): String? {
        if (f.length() > 128L * 1024 * 1024) return null
        val b = try { f.readBytes() } catch (_: Throwable) { return null }
        if (b.size < 14 || ascii(b, 0, 4) != "MThd") return null
        val div = ((b[12].toInt() and 0xFF) shl 8) or (b[13].toInt() and 0xFF)
        if (div <= 0) return null
        val ticksPerBeat = div
        var p = 14
        val notes = ArrayList<Note>()
        val tracks = ArrayList<TrackInfo>()
        // 速度表：tick -> 微秒/四分音符
        val tempos = ArrayList<Pair<Long, Int>>()
        tempos.add(0L to 500000)
        var trackIdx = 0
        while (p + 8 <= b.size) {
            val id = ascii(b, p, 4)
            val len = be32(b, p + 4)
            if (len < 0 || p + 8 + len > b.size) break
            if (id == "MTrk") {
                var q = p + 8
                val end = p + 8 + len
                var tick = 0L
                var running = 0
                var name = "轨道 ${trackIdx + 1}"
                var program = 0
                val open = HashMap<Int, Pair<Long, Int>>() // channel*128+note -> tick, velocity
                var noteCount = 0
                while (q < end) {
                    // delta
                    var delta = 0L
                    while (q < end) {
                        val c = b[q].toInt() and 0xFF
                        q++
                        delta = (delta shl 7) or (c and 0x7F).toLong()
                        if (c and 0x80 == 0) break
                    }
                    tick += delta
                    if (q >= end) break
                    var status = b[q].toInt() and 0xFF
                    if (status and 0x80 != 0) q++ else status = running
                    running = status
                    val type = status and 0xF0
                    val ch = status and 0x0F
                    when (type) {
                        0x80, 0x90 -> {
                            if (q + 1 >= end) break
                            val note = b[q].toInt() and 0x7F
                            val vel = b[q + 1].toInt() and 0x7F
                            q += 2
                            val key = ch * 128 + note
                            if (type == 0x90 && vel > 0) {
                                open[key] = tick to note
                            } else {
                                val o = open.remove(key)
                                if (o != null) {
                                    val startBeat = o.first.toDouble() / ticksPerBeat
                                    val endBeat = tick.toDouble() / ticksPerBeat
                                    notes.add(Note(note, startBeat, (endBeat - startBeat).coerceAtLeast(0.02), trackIdx))
                                    noteCount++
                                }
                            }
                        }
                        0xC0 -> { if (q < end) { program = b[q].toInt() and 0x7F; q++ } }
                        0xB0, 0xA0, 0xE0 -> q += 2
                        0xD0 -> q += 1
                        0xFF -> {
                            if (q >= end) break
                            val meta = b[q].toInt() and 0xFF
                            q++
                            var mlen = 0
                            while (q < end) {
                                val c = b[q].toInt() and 0xFF
                                q++
                                mlen = (mlen shl 7) or (c and 0x7F)
                                if (c and 0x80 == 0) break
                            }
                            if (meta == 0x51 && mlen == 3 && q + 3 <= end) {
                                val us = ((b[q].toInt() and 0xFF) shl 16) or ((b[q + 1].toInt() and 0xFF) shl 8) or (b[q + 2].toInt() and 0xFF)
                                tempos.add(tick to us)
                            } else if (meta == 0x03 && mlen in 1..80 && q + mlen <= end) {
                                name = String(b, q, mlen, Charsets.UTF_8).trim()
                            }
                            q += mlen
                        }
                        else -> { /* 系统信息，尽量跳过 */ q += 1 }
                    }
                }
                tracks.add(TrackInfo(name, noteCount, program))
                trackIdx++
            }
            p += 8 + len
        }
        if (notes.isEmpty()) return null
        tempos.sortBy { it.first }

        fun beatToSec(beat: Double): Double {
            var t = 0.0
            var lastTick = 0L
            var usPerBeat = 500000
            for ((tk, us) in tempos) {
                val tkBeat = tk.toDouble() / ticksPerBeat
                if (tkBeat >= beat) break
                t += (tkBeat - lastTick.toDouble() / ticksPerBeat) * usPerBeat / 1_000_000.0
                lastTick = tk
                usPerBeat = us
            }
            t += (beat - lastTick.toDouble() / ticksPerBeat) * usPerBeat / 1_000_000.0
            return t
        }

        val maxBeat = notes.maxOf { it.start + it.dur }
        val totalSec = beatToSec(maxBeat)
        val bpm = (60_000_000.0 / tempos.first().second)

        val sb = StringBuilder()
        sb.append(htmlHead("MIDI 乐谱"))
        sb.append("<h2>").append(MailView.esc(f.name)).append("</h2>")
        sb.append("<div class=\"k\">MIDI · ").append(notes.size).append(" 个音符 · ")
            .append(tracks.size).append(" 个轨道 · 约 ").append(String.format("%.1f", bpm)).append(" BPM · ")
            .append(String.format("%d:%02d", (totalSec / 60).toInt(), (totalSec % 60).toInt())).append("</div>")
        // 钢琴卷帘
        val w = 1000.0
        val rowH = 6.0
        val lo = notes.minOf { it.pitch }
        val hi = notes.maxOf { it.pitch }
        val rows = (hi - lo + 1).coerceAtLeast(1)
        val h = rows * rowH + 20
        sb.append("<svg viewBox=\"0 0 ").append(w.toInt()).append(" ").append(h.toInt()).append("\" style=\"background:#151a24;border-radius:12px\">")
        val colors = intArrayOf(0x7FB2FF, 0x8FE3B0, 0xFFC97A, 0xE39BFF, 0x7FE3DE, 0xFF9AA2)
        for (n in notes.take(6000)) {
            val x = n.start / maxBeat * w
            val wid = (n.dur / maxBeat * w).coerceAtLeast(2.0)
            val y = (hi - n.pitch) * rowH + 10
            val col = colors[n.track % colors.size]
            sb.append("<rect x=\"").append(String.format("%.1f", x)).append("\" y=\"").append(String.format("%.1f", y))
                .append("\" width=\"").append(String.format("%.1f", wid)).append("\" height=\"")
                .append(String.format("%.1f", rowH * 0.85)).append("\" rx=\"1.4\" fill=\"#")
                .append(String.format("%06X", col)).append("\"/>")
        }
        sb.append("</svg>")
        sb.append("<div class=\"k\" style=\"margin-top:12px\">横轴是时间，纵轴是音高，每一行代表一个半音；颜色区分轨道。</div>")
        sb.append("<div class=\"sec\">轨道</div>")
        for (t in tracks) {
            sb.append("<div class=\"row\"><span>").append(MailView.esc(t.name)).append("</span>")
            sb.append("<span class=\"k\">").append(t.notes).append(" 音符 · 音色 ").append(t.program).append("</span></div>")
        }
        sb.append("</body></html>")
        return sb.toString()
    }

    // ---------------- MuseScore / MusicXML ----------------
    private fun scorePage(f: File): String? {
        val ext = f.name.substringAfterLast('.', "").lowercase()
        val raw: String? = try {
            when (ext) {
                "mscz" -> ZipFile(f).use { zip ->
                    val entry = zip.entries().toList().firstOrNull { it.name.lowercase().endsWith(".mscx") }
                        ?: zip.entries().toList().firstOrNull { it.name.lowercase().endsWith(".xml") }
                    entry?.let { zip.getInputStream(it).use { s -> TextRead.prefix(s, 8 * 1024 * 1024) } }
                }
                "mxl" -> ZipFile(f).use { zip ->
                    val entry = zip.entries().toList().firstOrNull { it.name.lowercase().endsWith(".xml") && !it.name.contains("META-INF") }
                    entry?.let { zip.getInputStream(it).use { s -> TextRead.prefix(s, 8 * 1024 * 1024) } }
                }
                else -> f.readText()
            }
        } catch (_: Throwable) { null }
        val xml = raw ?: return null

        val measures = ArrayList<List<String>>()
        if (xml.contains("<Score") || xml.contains("<Part")) {
            // MuseScore：<Measure> 内 <Chord><pitch><step>..<octave> 或 <Rest/>
            for (m in Regex("(?s)<Measure[^>]*>(.*?)</Measure>").findAll(xml).take(200)) {
                val body = m.groupValues[1]
                val items = ArrayList<String>()
                for (c in Regex("(?s)<Chord[^>]*>(.*?)</Chord>").findAll(body)) {
                    val cb = c.groupValues[1]
                    val step = Regex("<step>(\\w)</step>").find(cb)?.groupValues?.get(1)
                    val oct = Regex("<octave>(\\d)</octave>").find(cb)?.groupValues?.get(1)
                    val dur = Regex("<durationType>(\\w+)</durationType>").find(cb)?.groupValues?.get(1) ?: ""
                    if (step != null) items.add(step + (oct ?: "") + durLabel(dur))
                }
                val rests = Regex("<Rest\\s*/>").findAll(body).count()
                repeat(rests) { items.add("—") }
                measures.add(items)
            }
        } else if (xml.contains("<score-partwise")) {
            for (m in Regex("(?s)<measure[^>]*>(.*?)</measure>").findAll(xml).take(200)) {
                val body = m.groupValues[1]
                val items = ArrayList<String>()
                for (n in Regex("(?s)<note[^>]*>(.*?)</note>").findAll(body)) {
                    val nb = n.groupValues[1]
                    if (nb.contains("<rest")) { items.add("—"); continue }
                    val step = Regex("<step>(\\w)</step>").find(nb)?.groupValues?.get(1) ?: continue
                    val oct = Regex("<octave>(\\d)</octave>").find(nb)?.groupValues?.get(1) ?: ""
                    val type = Regex("<type>(\\w+)</type>").find(nb)?.groupValues?.get(1) ?: ""
                    items.add(step + oct + durLabel(type))
                }
                measures.add(items)
            }
        } else {
            return null
        }
        if (measures.isEmpty()) return null
        val title = Regex("<work-title>(.*?)</work-title>").find(xml)?.groupValues?.get(1)
            ?: Regex("<movement-title>(.*?)</movement-title>").find(xml)?.groupValues?.get(1) ?: ""

        val sb = StringBuilder()
        sb.append(htmlHead("乐谱"))
        sb.append("<h2>").append(MailView.esc(title.ifBlank { f.name })).append("</h2>")
        sb.append("<div class=\"k\">乐谱工程 · ").append(measures.size).append(" 小节</div>")
        measures.forEachIndexed { i, items ->
            sb.append("<div class=\"m\"><div class=\"mn\">第 ").append(i + 1).append(" 小节</div>")
            sb.append("<div class=\"notes\">")
            if (items.isEmpty()) sb.append("<span class=\"nt\">（空）</span>")
            for (it2 in items.take(64)) sb.append("<span class=\"nt\">").append(MailView.esc(it2)).append("</span>")
            sb.append("</div></div>")
        }
        sb.append("<div class=\"k\" style=\"margin-top:14px\">字母是音名（C D E F G A B），后面的数字是八度，括号里是时值。</div>")
        sb.append("</body></html>")
        return sb.toString()
    }

    private fun durLabel(d: String): String = when (d.lowercase()) {
        "whole" -> "(全)"
        "half" -> "(二分)"
        "quarter" -> "(四分)"
        "eighth" -> "(八分)"
        "16th" -> "(十六分)"
        "32nd" -> "(三十二分)"
        else -> ""
    }

    private fun htmlHead(title: String): String =
        "<!doctype html><html><head><meta charset=\"utf-8\">" +
            "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
            "<title>$title</title>" +
            "<style>body{margin:0;padding:16px;background:#11141b;color:#d7dce6;font-family:sans-serif;font-size:14px}" +
            "h2{font-size:16px;margin:0 0 8px}.k{color:#8c93a8;font-size:12px;line-height:1.7}" +
            "svg{display:block;width:100%;height:auto;margin-top:10px}" +
            ".sec{margin:16px 0 8px;color:#8fc3ff;font-size:12px}" +
            ".row{display:flex;justify-content:space-between;padding:8px 12px;background:#1a1f2b;border-radius:8px;margin-bottom:6px}" +
            ".m{padding:10px 12px;background:#1a1f2b;border-radius:10px;margin-bottom:8px}" +
            ".mn{color:#8c93a8;font-size:11px;margin-bottom:6px}" +
            ".notes{display:flex;flex-wrap:wrap;gap:6px}" +
            ".nt{background:#26314a;color:#cfe2ff;border-radius:6px;padding:3px 8px;font-size:13px}" +
            "</style></head><body>"

    private fun ascii(b: ByteArray, off: Int, len: Int): String =
        if (off + len <= b.size) String(b, off, len, Charsets.ISO_8859_1) else ""

    private fun be32(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or
            ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)
}
