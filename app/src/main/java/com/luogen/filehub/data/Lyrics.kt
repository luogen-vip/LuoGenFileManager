package com.luogen.filehub.data

import android.content.Context
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.Charset
import java.util.Locale

/**
 * 歌词：自动找同名 .lrc/.txt/.srt/.ass/.vtt、读音频内嵌歌词（ID3 / FLAC / MP4 / OGG）、
 * 解析普通 LRC、增强型逐字 LRC、SRT、ASS、VTT，以及用户手动上传。
 *
 * 设计原则：
 * - 时间戳只做“显示/跳转”用途，绝不按歌曲时长强行拉伸歌词。歌词和歌曲时长对不上时，
 *   仍然按歌词自己的时间走，用户可以用偏移按钮微调。
 * - 静态歌词（没有任何时间戳）只展示、不自动高亮，用户可手动滑。
 * - 一首歌永远只拿自己那份歌词：切歌时调用方先清空，再按新路径重新加载。
 */
object Lyrics {

    data class Word(val timeMs: Long, val text: String)
    data class Line(val timeMs: Long, val text: String, val words: List<Word> = emptyList())
    data class Doc(
        val lines: List<Line>,
        val offsetMs: Int = 0,
        val source: String = "",
        val title: String = "",
        val raw: String = ""
    ) {
        val timed: Boolean get() = lines.any { it.timeMs >= 0 }
        val static: Boolean get() = !timed
    }

    private const val MAX_TEXT = 1_200_000
    private const val MAX_TAG = 32 * 1024 * 1024

    private val TS = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val TS3 = Regex("""\[(\d{1,3}):(\d{1,2}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val WORD_TS = Regex("""<(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?>""")
    private val WORD_TS3 = Regex("""<(\d{1,3}):(\d{1,2}):(\d{1,2})(?:[.:](\d{1,3}))?>""")
    private val OFFSET = Regex("""\[offset:([+-]?\d+)]""", RegexOption.IGNORE_CASE)
    private val META = Regex("""\[(ti|ar|al|by|re|ve|length|offset):[^]]*]""", RegexOption.IGNORE_CASE)

    fun forTrack(ctx: Context, path: String): Doc? {
        val identity = try { AudioHub.coverIdentity(path) } catch (_: Throwable) { path }
        // 手动上传优先：用户明确给这首歌指定了歌词，就不该被同名文件抢走
        val manual = manualFile(ctx, identity)
        if (manual.exists()) {
            val d = parseFile(manual, "手动上传")
            if (d != null) return d
        }
        val actual = File(path)
        embedded(actual)?.let { raw ->
            parse(raw, "音频内嵌歌词")?.let { return it }
        }
        val source = sourceFile(path)
        sidecar(source)?.let { (f, label) -> return parseFile(f, label) }
        return null
    }

    /** 音频可能在 LGX 解包缓存里，同名歌词却在原文件旁边，必须按来源路径找 */
    private fun sourceFile(path: String): File {
        val f = File(path)
        val prov = try { Lgx.provenance(f) } catch (_: Throwable) { null }
        val src = prov?.optString("srcPath").orEmpty()
        return if (src.isNotBlank() && File(src).isFile) File(src) else f
    }

    fun parseFile(f: File, source: String): Doc? {
        val bytes = try {
            val n = minOf(f.length(), MAX_TEXT.toLong()).toInt()
            val b = ByteArray(n)
            var got = 0
            java.io.FileInputStream(f).use { ins ->
                while (got < n) {
                    val r = ins.read(b, got, n - got)
                    if (r <= 0) break
                    got += r
                }
            }
            b.copyOf(got)
        } catch (_: Throwable) { return null }
        return parseBytes(bytes, source)
    }

    fun parseBytes(bytes: ByteArray, source: String): Doc? {
        if (bytes.isEmpty()) return null
        val cs = try { TextSniff.sniff(bytes).charset } catch (_: Throwable) { Charsets.UTF_8 }
        val text = try { String(bytes, cs) } catch (_: Throwable) { return null }
        return parse(text, source)
    }

    /** 纯文本解析：LRC / 增强 LRC / SRT / ASS / VTT / 静态歌词都能吃 */
    fun parse(input: String, source: String = ""): Doc? {
        var raw = input.replace("\r\n", "\n").replace('\r', '\n')
        raw = raw.trimStart('\uFEFF')
        if (raw.isBlank()) return null
        var offset = 0
        OFFSET.find(raw)?.groupValues?.get(1)?.toIntOrNull()?.let { offset = it }
        val title = Regex("""\[ti:([^]]*)]""", RegexOption.IGNORE_CASE)
            .find(raw)?.groupValues?.get(1)?.trim().orEmpty()

        // 1) LRC / 增强 LRC：一行可能有多个时间戳，也可能带逐字标签
        var lines = parseLrc(raw)
        if (lines.isEmpty()) lines = parseLrcHms(raw)
        if (lines.isEmpty()) lines = parseSrt(raw)
        if (lines.isEmpty()) lines = parseAss(raw)
        if (lines.isEmpty()) lines = parseVtt(raw)
        if (lines.isEmpty()) lines = parseSbv(raw)
        val timed = lines.isNotEmpty()
        if (!timed) {
            // 2) 没有时间戳：按行做静态歌词，去掉元数据标签
            lines = raw.split('\n')
                .map { it.replace(META, "").trim() }
                .filter { it.isNotEmpty() && !it.startsWith("[") }
                .map { Line(-1L, it) }
        }
        if (lines.isEmpty()) return null
        return Doc(
            lines = lines,
            offsetMs = offset,
            source = source,
            title = title,
            raw = raw.take(MAX_TEXT)
        )
    }

    private fun parseLrc(raw: String): List<Line> {
        val out = ArrayList<Line>()
        for (srcLine in raw.split('\n')) {
            val tags = TS.findAll(srcLine).toList()
            if (tags.isEmpty()) continue
            var text = srcLine
            for (m in tags) text = text.replace(m.value, "")
            val words = parseWords(srcLine, tags.first().let { timeOf(it) })
            for (m in tags) {
                val t = timeOf(m)
                val clean = WORD_TS.replace(text, "").trim()
                if (clean.isEmpty()) continue
                out.add(Line(t, clean, words))
            }
        }
        return out.sortedBy { it.timeMs }
    }

    private fun parseWords(line: String, fallback: Long): List<Word> {
        val ms = WORD_TS.findAll(line).toList()
        if (ms.isEmpty()) return emptyList()
        val out = ArrayList<Word>()
        var cursor = 0
        var lastTime = fallback
        for (m in ms) {
            if (m.range.first > cursor) {
                val part = line.substring(cursor, m.range.first)
                    .replace(TS, "").trim()
                if (part.isNotEmpty()) out.add(Word(lastTime, part))
            }
            val t = timeOf(m)
            lastTime = t
            cursor = m.range.last + 1
        }
        if (cursor < line.length) {
            val part = line.substring(cursor).replace(TS, "").trim()
            if (part.isNotEmpty()) out.add(Word(lastTime, part))
        }
        return out
    }

    /**
     * 少数播放器/字幕组会把 LRC 写成 `[hh:mm:ss.xxx]`，标准 LRC 是 `[mm:ss.xx]`。
     * 两套都吃，不能因为多了一个小时段就把它当普通文本。
     */
    private fun parseLrcHms(raw: String): List<Line> {
        val out = ArrayList<Line>()
        for (srcLine in raw.split('\n')) {
            val tags = TS3.findAll(srcLine).toList()
            if (tags.isEmpty()) continue
            var text = srcLine
            for (m in tags) text = text.replace(m.value, "")
            val words = parseWordsHms(srcLine, timeOfHms(tags.first()))
            for (m in tags) {
                val t = timeOfHms(m)
                val clean = WORD_TS3.replace(text, "").trim()
                if (clean.isEmpty()) continue
                out.add(Line(t, clean, words))
            }
        }
        return out.sortedBy { it.timeMs }
    }

    private fun parseWordsHms(line: String, fallback: Long): List<Word> {
        val ms = WORD_TS3.findAll(line).toList()
        if (ms.isEmpty()) return emptyList()
        val out = ArrayList<Word>()
        var cursor = 0
        var lastTime = fallback
        for (m in ms) {
            if (m.range.first > cursor) {
                val part = line.substring(cursor, m.range.first)
                    .replace(TS3, "").trim()
                if (part.isNotEmpty()) out.add(Word(lastTime, part))
            }
            val t = timeOfHms(m)
            lastTime = t
            cursor = m.range.last + 1
        }
        if (cursor < line.length) {
            val part = line.substring(cursor).replace(TS3, "").trim()
            if (part.isNotEmpty()) out.add(Word(lastTime, part))
        }
        return out
    }

    private fun parseSrt(raw: String): List<Line> {
        val blocks = raw.split(Regex("""\n\s*\n"""))
        val out = ArrayList<Line>()
        val timeRe = Regex("""(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})\s*-->\s*(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})""")
        for (block in blocks) {
            val rows = block.lines().filter { it.isNotBlank() }
            val hit = rows.firstNotNullOfOrNull { timeRe.find(it) } ?: continue
            val start = hms(hit.groupValues[1], hit.groupValues[2], hit.groupValues[3], hit.groupValues[4])
            val idx = rows.indexOfFirst { timeRe.containsMatchIn(it) }
            val text = rows.drop(idx + 1).joinToString("\n")
                .replace(Regex("""<[^>]*>"""), "")
                .replace("&nbsp;", " ")
                .trim()
            if (text.isNotEmpty()) out.add(Line(start, text))
        }
        return out.sortedBy { it.timeMs }
    }

    private fun parseAss(raw: String): List<Line> {
        val out = ArrayList<Line>()
        for (row in raw.split('\n')) {
            val s = row.trim()
            if (!s.startsWith("Dialogue:", true)) continue
            val parts = s.substringAfter(':').split(',', limit = 10)
            if (parts.size < 10) continue
            val t = assTime(parts[1].trim()) ?: continue
            val text = parts[9]
                .replace(Regex("""\{[^}]*}"""), "")
                .replace("\\N", "\n")
                .replace("\\n", "\n")
                .trim()
            if (text.isNotEmpty()) out.add(Line(t, text))
        }
        return out.sortedBy { it.timeMs }
    }

    private fun parseVtt(raw: String): List<Line> {
        if (!raw.contains("WEBVTT", true) && !raw.contains("-->")) return emptyList()
        val out = ArrayList<Line>()
        val re = Regex("""(\d{1,2}:)?(\d{2}):(\d{2})[.](\d{3})\s*-->\s*""", RegexOption.IGNORE_CASE)
        var pending: Long? = null
        val buf = ArrayList<String>()
        fun flush() {
            val t = pending ?: return
            val text = buf.joinToString("\n")
                .replace(Regex("""<[^>]*>"""), "")
                .trim()
            if (text.isNotEmpty()) out.add(Line(t, text))
            pending = null; buf.clear()
        }
        for (row in raw.split('\n')) {
            val s = row.trim()
            if (s.isEmpty()) { flush(); continue }
            val m = re.find(s)
            if (m != null) {
                flush()
                val h = m.groupValues[1].trimEnd(':').toLongOrNull() ?: 0L
                val mm = m.groupValues[2].toLongOrNull() ?: 0L
                val ss = m.groupValues[3].toLongOrNull() ?: 0L
                val frac = m.groupValues[4].padEnd(3, '0').take(3).toLongOrNull() ?: 0L
                pending = h * 3600000 + mm * 60000 + ss * 1000 + frac
            } else if (pending != null) {
                buf.add(s)
            }
        }
        flush()
        return out.sortedBy { it.timeMs }
    }

    /** YouTube SBV：`0:00:01.000,0:00:03.000` 一行时间，下一行正文 */
    private fun parseSbv(raw: String): List<Line> {
        val timeRe = Regex("""^\s*(\d{1,2}):(\d{2}):(\d{2})[.,](\d{1,3})\s*,\s*\d{1,2}:\d{2}:\d{2}[.,]\d{1,3}\s*$""")
        val out = ArrayList<Line>()
        var pending: Long? = null
        val buf = ArrayList<String>()
        fun flush() {
            val t = pending ?: return
            val text = buf.joinToString("\n").trim()
            if (text.isNotEmpty()) out.add(Line(t, text))
            pending = null; buf.clear()
        }
        for (row in raw.split('\n')) {
            val s = row.trim()
            val m = timeRe.find(s)
            if (m != null) {
                flush()
                pending = hms(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4])
            } else if (s.isEmpty()) {
                flush()
            } else if (pending != null) {
                buf.add(s)
            }
        }
        flush()
        return out.sortedBy { it.timeMs }
    }

    private fun timeOf(m: MatchResult): Long {
        val min = m.groupValues[1].toLongOrNull() ?: 0L
        val sec = m.groupValues[2].toLongOrNull() ?: 0L
        return min * 60000 + sec * 1000 + fracMs(m.groupValues.getOrNull(3).orEmpty())
    }

    private fun timeOfHms(m: MatchResult): Long {
        val h = m.groupValues[1].toLongOrNull() ?: 0L
        val min = m.groupValues[2].toLongOrNull() ?: 0L
        val sec = m.groupValues[3].toLongOrNull() ?: 0L
        return h * 3600000 + min * 60000 + sec * 1000 + fracMs(m.groupValues.getOrNull(4).orEmpty())
    }

    private fun fracMs(s: String): Long = when (s.length) {
        0 -> 0L
        1 -> (s.toLongOrNull() ?: 0L) * 100
        2 -> (s.toLongOrNull() ?: 0L) * 10
        else -> s.take(3).toLongOrNull() ?: 0L
    }

    private fun hms(h: String, m: String, s: String, f: String): Long =
        (h.toLongOrNull() ?: 0L) * 3600000 + (m.toLongOrNull() ?: 0L) * 60000 +
            (s.toLongOrNull() ?: 0L) * 1000 + fracMs(f)

    private fun assTime(s: String): Long? {
        val p = s.split(':')
        if (p.size < 3) return null
        val h = p[0].toDoubleOrNull() ?: return null
        val m = p[1].toDoubleOrNull() ?: return null
        val sec = p[2].toDoubleOrNull() ?: return null
        return (h * 3600000 + m * 60000 + sec * 1000).toLong()
    }

    // ---------------- 同名歌词文件 ----------------
    private val SIDECAR_EXT = listOf("lrc", "txt", "srt", "ass", "ssa", "vtt")

    private fun sidecar(audio: File): Pair<File, String>? {
        val dir = audio.parentFile ?: return null
        val base = audio.nameWithoutExtension
        val lower = base.lowercase(Locale.ROOT)
        val files = try { dir.listFiles() ?: return null } catch (_: Throwable) { return null }
        // 1) 同名 + 同扩展，大小写不敏感
        for (ext in SIDECAR_EXT) {
            files.firstOrNull { it.isFile && it.name.equals("$base.$ext", true) }?.let {
                return it to "同名歌词 .${it.extension.lowercase(Locale.ROOT)}"
            }
        }
        // 2) song.lrc / song.zh.lrc / song.lyrics.lrc：名字以歌名开头，避免把别人的歌词配过来
        val near = files.filter { f ->
            f.isFile && f.extension.lowercase(Locale.ROOT) in SIDECAR_EXT &&
                f.nameWithoutExtension.lowercase(Locale.ROOT).let {
                    it == lower || it == "$lower.lyrics" || it.startsWith("$lower.")
                }
        }.sortedBy { it.name.length }
        near.firstOrNull()?.let { return it to "同名歌词 ${it.name}" }
        return null
    }

    // ---------------- 手动上传 ----------------
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("lgfm_lyrics", Context.MODE_PRIVATE)
    private fun key(identity: String): String = try {
        java.security.MessageDigest.getInstance("SHA-256").digest(identity.toByteArray())
            .take(12).joinToString("") { "%02x".format(it) }
    } catch (_: Throwable) { Integer.toHexString(identity.hashCode()) }

    fun manualFile(ctx: Context, identity: String): File =
        File(File(ctx.filesDir, "lyrics"), "manual_${key(identity)}.lrc")

    fun saveManual(ctx: Context, identity: String, text: String): File? {
        return try {
            val f = manualFile(ctx, identity)
            f.parentFile?.mkdirs()
            if (!AtomicWrite.text(f, text)) return null
            prefs(ctx).edit().putString("manual_${key(identity)}", f.absolutePath).apply()
            f
        } catch (_: Throwable) { null }
    }

    fun clearManual(ctx: Context, identity: String) {
        try { manualFile(ctx, identity).delete() } catch (_: Throwable) {}
        try { prefs(ctx).edit().remove("manual_${key(identity)}").apply() } catch (_: Throwable) {}
    }

    fun offset(ctx: Context, identity: String): Int =
        try { prefs(ctx).getInt("offset_${key(identity)}", 0) } catch (_: Throwable) { 0 }

    fun setOffset(ctx: Context, identity: String, ms: Int) {
        try { prefs(ctx).edit().putInt("offset_${key(identity)}", ms.coerceIn(-120000, 120000)).apply() } catch (_: Throwable) {}
    }

    // ---------------- 音频内嵌歌词 ----------------
    fun embedded(f: File): String? {
        if (!f.isFile || f.length() <= 0L) return null
        val ext = f.extension.lowercase(Locale.ROOT)
        try {
            val head = readHead(f, 16)
            if (head.size >= 3 && head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte()) {
                id3(f)?.let { if (it.isNotBlank()) return it }
            }
            when (ext) {
                "flac" -> flac(f)?.let { if (it.isNotBlank()) return it }
                "m4a", "m4b", "mp4", "m4v", "aac" -> mp4(f)?.let { if (it.isNotBlank()) return it }
                "ogg", "oga", "opus", "spx" -> ogg(f)?.let { if (it.isNotBlank()) return it }
            }
            genericTag(f)?.let { if (it.isNotBlank()) return it }
        } catch (_: Throwable) {}
        return null
    }

    private fun readHead(f: File, n: Int): ByteArray {
        val len = minOf(f.length(), n.toLong()).toInt()
        if (len <= 0) return ByteArray(0)
        val b = ByteArray(len)
        RandomAccessFile(f, "r").use { raf ->
            var got = 0
            while (got < len) {
                val r = raf.read(b, got, len - got)
                if (r <= 0) break
                got += r
            }
            if (got == len) return b
            return b.copyOf(got)
        }
    }

    private fun id3(f: File): String? {
        val head = readHead(f, 10)
        if (head.size < 10) return null
        val ver = head[3].toInt() and 0xFF
        val flags = head[5].toInt() and 0xFF
        val size = syncsafe(head, 6)
        if (size <= 0) return null
        val tagLen = minOf(size, MAX_TAG).coerceAtLeast(0)
        val buf = ByteArray(tagLen)
        RandomAccessFile(f, "r").use { raf ->
            raf.seek(10)
            var got = 0
            while (got < tagLen) {
                val r = raf.read(buf, got, tagLen - got)
                if (r <= 0) break
                got += r
            }
            if (got < tagLen) return null
        }
        var p = 0
        if (ver >= 3 && (flags and 0x40) != 0 && buf.size >= 4) {
            p = 4 + be32(buf, 0)
        }
        val idLen = if (ver <= 2) 3 else 4
        val hdr = if (ver <= 2) 6 else 10
        val out = StringBuilder()
        while (p + hdr <= buf.size) {
            val id = String(buf, p, idLen, Charsets.ISO_8859_1)
            if (id.all { it == '\u0000' }) break
            val fsize = when {
                ver <= 2 -> be24(buf, p + 3)
                ver == 3 -> be32(buf, p + 4)
                else -> syncsafe(buf, p + 4)
            }
            if (fsize <= 0) break
            val start = p + hdr
            val end = (start + fsize).coerceAtMost(buf.size)
            if (start >= end) break
            val frame = buf.copyOfRange(start, end)
            when (id) {
                "USLT", "ULT" -> uslt(frame)?.let { if (out.isEmpty()) out.append(it) }
                "SYLT", "SLT" -> sylt(frame)?.let { if (out.isEmpty()) out.append(it) }
                "TXXX", "TXX" -> txxx(frame)?.let { if (out.isEmpty()) out.append(it) }
                "COMM", "COM" -> comm(frame)?.let { if (out.isEmpty()) out.append(it) }
            }
            p = end
        }
        return out.toString().takeIf { it.isNotBlank() }
    }

    private fun uslt(p: ByteArray): String? {
        if (p.size < 4) return null
        val enc = p[0].toInt() and 0xFF
        var i = 4 // enc + 3 byte language
        i = skipDesc(p, i, enc)
        if (i >= p.size) return null
        return decode(p.copyOfRange(i, p.size), enc).trim().takeIf { it.isNotBlank() }
    }

    private fun txxx(p: ByteArray): String? {
        if (p.size < 2) return null
        val enc = p[0].toInt() and 0xFF
        val d = readTerm(p, 1, p.size, enc)
        val desc = decode(p.copyOfRange(1, d.first), enc).uppercase(Locale.ROOT)
        val valBytes = p.copyOfRange(d.second, p.size)
        if (desc.contains("LYRIC") || desc.contains("UNSYNC")) {
            return decode(valBytes, enc).trim().takeIf { it.isNotBlank() }
        }
        return null
    }

    private fun comm(p: ByteArray): String? {
        if (p.size < 5) return null
        val enc = p[0].toInt() and 0xFF
        var i = 4
        val d = readTerm(p, i, p.size, enc)
        val desc = decode(p.copyOfRange(i, d.first), enc).uppercase(Locale.ROOT)
        i = d.second
        if (desc.contains("LYRIC")) {
            return decode(p.copyOfRange(i, p.size), enc).trim().takeIf { it.isNotBlank() }
        }
        return null
    }

    private fun sylt(p: ByteArray): String? {
        if (p.size < 6) return null
        val enc = p[0].toInt() and 0xFF
        val fmt = p[4].toInt() and 0xFF
        var i = 6
        val d = readTerm(p, i, p.size, enc)
        i = d.second
        val sb = StringBuilder()
        while (i + 4 < p.size) {
            val td = readTerm(p, i, p.size, enc)
            val text = decode(p.copyOfRange(i, td.first), enc).trim()
            i = td.second
            if (i + 4 > p.size) break
            val t = be32(p, i); i += 4
            if (text.isEmpty()) continue
            val ms = if (fmt == 2) t.toLong() else t.toLong() * 26L
            sb.append(msToLrc(ms)).append(text).append('\n')
        }
        return sb.toString().takeIf { it.isNotBlank() }
    }

    private fun skipDesc(p: ByteArray, start: Int, enc: Int): Int =
        readTerm(p, start, p.size, enc).second

    /** 返回“终止符终点”和“内容起点”。UTF-16 的终止符是两个 0 字节。 */
    private fun readTerm(p: ByteArray, start: Int, end: Int, enc: Int): Pair<Int, Int> {
        if (enc == 1 || enc == 2) {
            var i = start
            while (i + 1 < end) {
                if (p[i].toInt() == 0 && p[i + 1].toInt() == 0) return i to (i + 2)
                i += 2
            }
            return end to end
        }
        var i = start
        while (i < end) {
            if (p[i].toInt() == 0) return i to (i + 1)
            i++
        }
        return end to end
    }

    private fun decode(b: ByteArray, enc: Int): String {
        if (b.isEmpty()) return ""
        return try {
            when (enc) {
                1 -> {
                    val s = String(b, Charsets.UTF_16)
                    s.trimStart('\uFEFF')
                }
                2 -> String(b, Charsets.UTF_16BE)
                3 -> String(b, Charsets.UTF_8)
                else -> {
                    // ID3v2.3 的“ISO-8859-1”经常被国内软件写成 GBK，按实际字节嗅探更可靠
                    val cs = TextSniff.sniff(b).charset
                    String(b, cs)
                }
            }.replace("\u0000", "").trim()
        } catch (_: Throwable) { "" }
    }

    private fun msToLrc(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        val m = total / 60
        val s = total % 60
        val f = (ms % 1000).coerceIn(0, 999)
        return String.format(Locale.US, "[%02d:%02d.%03d]", m, s, f)
    }

    // ---------------- FLAC / OGG / MP4 / 通用标签 ----------------
    private fun flac(f: File): String? {
        val head = readHead(f, 4)
        if (head.size < 4 || String(head, Charsets.ISO_8859_1) != "fLaC") return null
        RandomAccessFile(f, "r").use { raf ->
            raf.seek(4)
            while (true) {
                val h = ByteArray(4)
                if (raf.read(h) < 4) break
                val last = (h[0].toInt() and 0x80) != 0
                val type = h[0].toInt() and 0x7F
                val len = be24(h, 1)
                if (len < 0) break
                if (type == 4) {
                    val data = ByteArray(len)
                    var got = 0
                    while (got < len) {
                        val r = raf.read(data, got, len - got)
                        if (r <= 0) break
                        got += r
                    }
                    if (got >= 8) vorbisComment(data)?.let { return it }
                } else {
                    raf.seek(raf.filePointer + len)
                }
                if (last) break
            }
        }
        return null
    }

    private fun ogg(f: File): String? {
        val n = minOf(f.length(), 8L * 1024 * 1024).toInt()
        val b = ByteArray(n)
        RandomAccessFile(f, "r").use { raf ->
            var got = 0
            while (got < n) {
                val r = raf.read(b, got, n - got)
                if (r <= 0) break
                got += r
            }
            if (got < n) return@use
        }
        val idx = indexOf(b, byteArrayOf(3, 'v'.code.toByte(), 'o'.code.toByte(), 'r'.code.toByte(), 'b'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte()))
        if (idx < 0) return null
        return vorbisComment(b.copyOfRange(idx + 7, b.size))
    }

    private fun vorbisComment(b: ByteArray): String? {
        if (b.size < 8) return null
        var p = 0
        val vendor = le32(b, p).coerceAtLeast(0); p += 4
        if (vendor > b.size - p) return null
        p += vendor
        if (p + 4 > b.size) return null
        val count = le32(b, p); p += 4
        for (i in 0 until count.coerceAtMost(512)) {
            if (p + 4 > b.size) break
            val len = le32(b, p); p += 4
            if (len < 0 || p + len > b.size) break
            val s = String(b, p, len, Charsets.UTF_8)
            p += len
            val key = s.substringBefore('=', "").uppercase(Locale.ROOT)
            if (key == "LYRICS" || key == "UNSYNCEDLYRICS" || key == "LYRIC") {
                return s.substringAfter('=', "").trim().takeIf { it.isNotBlank() }
            }
        }
        return null
    }

    private fun mp4(f: File): String? {
        val chunks = ArrayList<ByteArray>()
        val len = f.length()
        val headN = minOf(len, 20L * 1024 * 1024).toInt()
        chunks.add(readRange(f, 0, headN))
        if (len > headN) {
            val tailN = minOf(len - headN, 24L * 1024 * 1024).toInt()
            chunks.add(readRange(f, len - tailN, tailN))
        }
        for (b in chunks) {
            val atom = byteArrayOf(0xA9.toByte(), 'l'.code.toByte(), 'y'.code.toByte(), 'r'.code.toByte())
            var from = 0
            while (true) {
                val idx = indexOf(b, atom, from)
                if (idx < 0) break
                var p = idx + 4
                var txt: ByteArray? = null
                // iTunes 结构：©lyr 后面是 [data 原子大小]["data"][flags][locale][正文]。
                // 也有工具直接写正文，所以两种都兼容。
                if (p + 8 <= b.size && String(b, p + 4, 4, Charsets.ISO_8859_1) == "data") {
                    p += 16
                    txt = b.copyOfRange(p, minOf(b.size, p + 4096))
                } else if (p + 8 <= b.size && String(b, p, 4, Charsets.ISO_8859_1) == "data") {
                    p += 16
                    txt = b.copyOfRange(p, minOf(b.size, p + 4096))
                } else {
                    txt = b.copyOfRange(p, minOf(b.size, p + 4096))
                }
                val raw0 = txt ?: break
                val cut = raw0.indexOfFirst { it.toInt() == 0 }
                val raw = if (cut >= 0) raw0.copyOf(cut) else raw0
                val text = decodeTextLoose(raw).trim().takeIf { it.isNotBlank() }
                if (text != null) return text
                from = idx + 1
            }
        }
        return null
    }

    private fun genericTag(f: File): String? {
        val len = f.length()
        val headN = minOf(len, 16L * 1024 * 1024).toInt()
        val tailN = if (len > headN) minOf(len - headN, 16L * 1024 * 1024).toInt() else 0
        val chunks = ArrayList<ByteArray>()
        chunks.add(readRange(f, 0, headN))
        if (tailN > 0) chunks.add(readRange(f, len - tailN, tailN))
        for (b in chunks) {
            // 1) UTF-8/ASCII 键（Vorbis、部分 MKV、ID3 TXXX 原样文本）
            for (key in listOf("UNSYNCEDLYRICS=", "LYRICS=", "LYRIC=", "WM/LYRICS=")) {
                val idx = indexOfAscii(b, key)
                if (idx < 0) continue
                val start = idx + key.length
                var end = start
                while (end < b.size && b[end].toInt() != 0 && b[end].toInt() != 10 && b[end].toInt() != 13) end++
                val text = decodeTextLoose(b.copyOfRange(start, minOf(end, start + MAX_TEXT))).trim()
                if (text.isNotBlank()) return text
            }
            // 2) WMA/ASF 的 WM/Lyrics 字段名和值都是 UTF-16LE，ASCII 扫不到；
            // 这里按 UTF-16LE 键再扫一遍，值一直读到连续两个 0 字节为止。
            for (key in listOf("WM/LYRICS", "UNSYNCEDLYRICS", "LYRICS", "LYRIC")) {
                val kb = key.toByteArray(Charsets.UTF_16LE)
                var from = 0
                while (true) {
                    val idx = indexOf(b, kb, from)
                    if (idx < 0) break
                    var p = idx + kb.size
                    while (p + 1 < b.size && b[p].toInt() == 0 && b[p + 1].toInt() == 0) p += 2
                    var end = p
                    while (end + 1 < b.size) {
                        if (b[end].toInt() == 0 && b[end + 1].toInt() == 0) break
                        end += 2
                    }
                    val text = try {
                        String(b, p, minOf(end - p, MAX_TEXT), Charsets.UTF_16LE)
                    } catch (_: Throwable) { "" }.replace("\u0000", "").trim()
                    if (text.length >= 2 && text.none { it.code < 0x20 && it != '\n' && it != '\r' && it != '\t' }) {
                        return text
                    }
                    from = idx + 1
                }
            }
        }
        return null
    }

    private fun readRange(f: File, off: Long, n: Int): ByteArray {
        if (n <= 0) return ByteArray(0)
        val b = ByteArray(minOf(n.toLong(), f.length() - off).coerceAtLeast(0).toInt())
        RandomAccessFile(f, "r").use { raf ->
            raf.seek(off)
            var got = 0
            while (got < b.size) {
                val r = raf.read(b, got, b.size - got)
                if (r <= 0) break
                got += r
            }
            if (got == b.size) return b
            return b.copyOf(got)
        }
    }

    private fun decodeTextLoose(b: ByteArray): String {
        if (b.isEmpty()) return ""
        val cs = try { TextSniff.sniff(b).charset } catch (_: Throwable) { Charsets.UTF_8 }
        return try { String(b, cs) } catch (_: Throwable) { "" }
    }

    private fun syncsafe(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0x7F) shl 21) or
            ((b[off + 1].toInt() and 0x7F) shl 14) or
            ((b[off + 2].toInt() and 0x7F) shl 7) or
            (b[off + 3].toInt() and 0x7F)

    private fun be32(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 24) or ((b[off + 1].toInt() and 0xFF) shl 16) or
            ((b[off + 2].toInt() and 0xFF) shl 8) or (b[off + 3].toInt() and 0xFF)

    private fun be24(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 16) or ((b[off + 1].toInt() and 0xFF) shl 8) or (b[off + 2].toInt() and 0xFF)

    private fun le32(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or ((b[off + 3].toInt() and 0xFF) shl 24)

    private fun indexOf(b: ByteArray, needle: ByteArray, from: Int = 0): Int {
        if (needle.isEmpty()) return -1
        var i = from.coerceAtLeast(0)
        while (i <= b.size - needle.size) {
            var j = 0
            while (j < needle.size && b[i + j] == needle[j]) j++
            if (j == needle.size) return i
            i++
        }
        return -1
    }

    private fun indexOfAscii(b: ByteArray, s: String): Int =
        indexOf(b, s.toByteArray(Charsets.US_ASCII))
}
