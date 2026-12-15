package com.luogen.filehub.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.Inflater

/**
 * 网页字体转换：WOFF / WOFF2 / EOT 这些系统字体引擎不认的，先还原成标准 sfnt（TTF/OTF）
 * 落到缓存，再交给 Typeface 渲染。还原不了就给出具体原因，绝不假装成功。
 */
object FontConvert {

    val EXT = setOf("woff", "woff2", "eot")

    class Prep(val path: String?, val note: String)

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXT

    fun prepare(ctx: android.content.Context, f: File): Prep {
        // 后缀不可信：.woff/.eot 可能只是把 TTF 改了名；文件头已经是标准 sfnt 就直接预览，
        // 不要再按网页字体去解，否则会把好字体当成“转换失败”。
        if (FontMeta.isSfnt(f)) return Prep(f.absolutePath, "文件头是标准字体，直接预览（原后缀 .${f.name.substringAfterLast('.', "").lowercase()}）")
        val ext = f.name.substringAfterLast('.', "").lowercase()
        return try {
            when (ext) {
                "woff" -> fromWoff(ctx, f)
                "woff2" -> fromWoff2(ctx, f)
                "eot" -> fromEot(ctx, f)
                else -> Prep(null, "")
            }
        } catch (e: Throwable) {
            Prep(null, "转换失败：${e.message ?: e.javaClass.simpleName}")
        }.let { p ->
            if (p.path == null) p else Prep(p.path, "已从 .$ext 还原为标准字体后预览（原文件没动）")
        }
    }

    private fun cacheFile(ctx: android.content.Context, f: File, bytes: ByteArray, suffix: String): String {
        val dir = File(ctx.cacheDir, "fonts")
        if (!dir.exists()) dir.mkdirs()
        val out = File(dir, f.name.hashCode().toString() + "_" + bytes.size + suffix)
        java.io.FileOutputStream(out).use { it.write(bytes) }
        return out.absolutePath
    }

    // ---------------- WOFF ----------------
    private fun fromWoff(ctx: android.content.Context, f: File): Prep {
        val d = TextRead.bytes(f, 64 * 1024 * 1024) ?: return Prep(null, "字体超过 64 MB 或读取失败")
        if (d.size < 44) return Prep(null, "文件太小，不像 WOFF")
        if (String(d, 0, 4, Charsets.ISO_8859_1) != "wOFF") return Prep(null, "不是 WOFF 文件头")
        val flavor = beInt(d, 4)
        val numTables = beShort(d, 12)
        if (numTables <= 0 || numTables > 512) return Prep(null, "WOFF 表数量异常")
        val tables = ArrayList<Triple<String, Int, ByteArray>>()
        for (i in 0 until numTables) {
            val e = 44 + i * 20
            if (e + 20 > d.size) return Prep(null, "WOFF 目录被截断")
            val tag = String(d, e, 4, Charsets.ISO_8859_1)
            val offset = beInt(d, e + 4)
            val compLen = beInt(d, e + 8)
            val origLen = beInt(d, e + 12)
            val checksum = beInt(d, e + 16)
            if (offset < 0 || compLen < 0 || offset + compLen > d.size) return Prep(null, "WOFF 表数据越界")
            val raw = d.copyOfRange(offset, offset + compLen)
            val data = if (compLen < origLen) inflate(raw, origLen) else raw
            if (data == null || data.size < origLen) return Prep(null, "WOFF 解压失败（表 $tag）")
            tables.add(Triple(tag, checksum, data))
        }
        val sfnt = buildSfnt(flavor, tables)
        val suffix = if (flavor == 0x4F54544F) ".otf" else ".ttf"
        return Prep(cacheFile(ctx, f, sfnt, suffix), "")
    }

    // ---------------- WOFF2 ----------------
    private fun fromWoff2(ctx: android.content.Context, f: File): Prep {
        val d = TextRead.bytes(f, 64 * 1024 * 1024) ?: return Prep(null, "字体超过 64 MB 或读取失败")
        if (d.size < 48) return Prep(null, "文件太小，不像 WOFF2")
        if (String(d, 0, 4, Charsets.ISO_8859_1) != "wOF2") return Prep(null, "不是 WOFF2 文件头")
        val flavor = beInt(d, 4)
        val numTables = beShort(d, 12)
        val totalCompressed = beInt(d, 20)
        if (numTables <= 0 || numTables > 512) return Prep(null, "WOFF2 表数量异常")
        var p = 48
        val KNOWN = listOf(
            "cmap", "head", "hhea", "hmtx", "maxp", "name", "OS/2", "post", "cvt ", "fpgm", "glyf",
            "loca", "prep", "CFF ", "VORG", "EBDT", "EBLC", "gasp", "hdmx", "kern", "LTSH", "PCLT",
            "VDMX", "vhea", "vmtx", "BASE", "GDEF", "GPOS", "GSUB", "EBSC", "JSTF", "MATH", "CBDT",
            "CBLC", "COLR", "CPAL", "SVG ", "sbix", "acnt", "avar", "bdat", "bloc", "bsln", "cvar",
            "fdsc", "feat", "fmtx", "fvar", "gvar", "hsty", "just", "lcar", "mort", "morx", "opbd",
            "prop", "trak", "Zapf", "Silf", "Glat", "Gloc", "Feat", "Sill"
        )
        class Entry(val tag: String, val origLen: Int, val transform: Int, val transLen: Int)
        val entries = ArrayList<Entry>()
        for (i in 0 until numTables) {
            if (p >= d.size) return Prep(null, "WOFF2 表目录被截断")
            val flags = d[p++].toInt() and 0xFF
            val tagIndex = flags and 0x3F
            val transform = (flags ushr 6) and 0x03
            val tag = if (tagIndex == 63) {
                if (p + 4 > d.size) return Prep(null, "WOFF2 自定义标签被截断")
                val t = String(d, p, 4, Charsets.ISO_8859_1); p += 4; t
            } else KNOWN.getOrNull(tagIndex) ?: return Prep(null, "WOFF2 未知表序号 $tagIndex")
            val origLen = readBase128(d, p) ?: return Prep(null, "WOFF2 长度字段损坏")
            p = origLen.second
            var transLen = origLen.first
            val transformed = if (tag == "glyf" || tag == "loca") transform == 0 else transform != 0
            if (transformed) {
                val tl = readBase128(d, p) ?: return Prep(null, "WOFF2 变换长度损坏")
                transLen = tl.first
                p = tl.second
            }
            entries.add(Entry(tag, origLen.first, transform, transLen))
        }
        if (p + totalCompressed > d.size) return Prep(null, "WOFF2 压缩数据被截断")
        val compressed = d.copyOfRange(p, p + totalCompressed)
        val raw = try {
            java.io.ByteArrayInputStream(compressed).use { ins ->
                org.brotli.dec.BrotliInputStream(ins).use { TextRead.bytes(it, 64 * 1024 * 1024) }
            }
        } catch (e: Throwable) {
            return Prep(null, "WOFF2 解压失败：${e.message ?: e.javaClass.simpleName}")
        }
        // 有 glyf/loca 变换就必须重建字形，这里先明确告知
        val hasGlyfTransform = entries.any { (it.tag == "glyf" || it.tag == "loca") && it.transform == 0 }
        if (hasGlyfTransform) {
            return Prep(
                null,
                "这个 WOFF2 用了字形压缩（glyf/loca 变换），要完整还原需要重建字形数据，当前版本还不能预览。\n" +
                    "可以先用浏览器或在线工具把它转成 TTF/OTF，我再直接预览。"
            )
        }
        val tables = ArrayList<Triple<String, Int, ByteArray>>()
        var q = 0
        for (e in entries) {
            if (q + e.transLen > raw.size) return Prep(null, "WOFF2 表数据越界（${e.tag}）")
            val bytes = raw.copyOfRange(q, q + e.transLen)
            q += e.transLen
            tables.add(Triple(e.tag, 0, bytes))
        }
        val sfnt = buildSfnt(flavor, tables)
        return Prep(cacheFile(ctx, f, sfnt, ".ttf"), "")
    }

    // ---------------- EOT ----------------
    private fun fromEot(ctx: android.content.Context, f: File): Prep {
        val d = TextRead.bytes(f, 64 * 1024 * 1024) ?: return Prep(null, "字体超过 64 MB 或读取失败")
        if (d.size < 82) return Prep(null, "文件太小，不像 EOT")
        val flags = leInt(d, 12)
        val compressed = flags and 0x00000004 != 0
        if (compressed) return Prep(null, "这是 MicroType 压缩的 EOT，需要专用解压器才能还原，当前还不能预览")
        // 未压缩 EOT：在头部附近找 sfnt 魔术字
        val magics = listOf(0x00010000, 0x4F54544F, 0x74727565) // 1.0 / OTTO / true
        for (i in 0 until minOf(d.size - 4, 512)) {
            val v = beInt(d, i)
            if (v in magics) {
                val body = d.copyOfRange(i, d.size)
                return Prep(cacheFile(ctx, f, body, if (v == 0x4F54544F) ".otf" else ".ttf"), "")
            }
        }
        return Prep(null, "EOT 里没找到可用的 TTF/OTF 数据")
    }

    // ---------------- 组装 sfnt ----------------
    private fun buildSfnt(flavor: Int, tables: List<Triple<String, Int, ByteArray>>): ByteArray {
        val sorted = tables.sortedBy { it.first }
        val n = sorted.size
        var entrySelector = 0
        while ((1 shl (entrySelector + 1)) <= n) entrySelector++
        val searchRange = (1 shl entrySelector) * 16
        val rangeShift = n * 16 - searchRange

        val out = ByteArrayOutputStream()
        fun w32(v: Int) {
            out.write((v ushr 24) and 0xFF); out.write((v ushr 16) and 0xFF)
            out.write((v ushr 8) and 0xFF); out.write(v and 0xFF)
        }
        fun w16(v: Int) {
            out.write((v ushr 8) and 0xFF); out.write(v and 0xFF)
        }
        w32(flavor); w16(n); w16(searchRange); w16(entrySelector); w16(rangeShift)
        var offset = 12 + n * 16
        val records = ArrayList<ByteArray>()
        for ((tag, checksum, data) in sorted) {
            val rec = ByteArrayOutputStream()
            rec.write(tag.toByteArray(Charsets.ISO_8859_1), 0, 4)
            fun rw32(v: Int) {
                rec.write((v ushr 24) and 0xFF); rec.write((v ushr 16) and 0xFF)
                rec.write((v ushr 8) and 0xFF); rec.write(v and 0xFF)
            }
            rw32(if (checksum != 0) checksum else checksumOf(data))
            rw32(offset)
            rw32(data.size)
            records.add(rec.toByteArray())
            offset += (data.size + 3) / 4 * 4
        }
        for (r in records) out.write(r)
        for ((_, _, data) in sorted) {
            out.write(data)
            val pad = (4 - data.size % 4) % 4
            repeat(pad) { out.write(0) }
        }
        return out.toByteArray()
    }

    private fun checksumOf(data: ByteArray): Int {
        var sum = 0
        var i = 0
        while (i + 4 <= data.size) {
            sum += beInt(data, i)
            i += 4
        }
        if (i < data.size) {
            var v = 0
            var shift = 24
            while (i < data.size) {
                v = v or ((data[i].toInt() and 0xFF) shl shift)
                shift -= 8; i++
            }
            sum += v
        }
        return sum
    }

    private fun inflate(raw: ByteArray, expected: Int): ByteArray? = try {
        val inf = Inflater()
        inf.setInput(raw)
        val out = ByteArray(expected)
        var n = 0
        while (n < expected && !inf.finished()) {
            val r = inf.inflate(out, n, expected - n)
            if (r <= 0) {
                if (inf.needsInput() || inf.needsDictionary()) break
            }
            n += r
        }
        inf.end()
        if (n <= 0) null else if (n == expected) out else out.copyOf(n)
    } catch (_: Throwable) {
        null
    }

    private fun readBase128(d: ByteArray, start: Int): Pair<Int, Int>? {
        var p = start
        var v = 0
        for (i in 0 until 5) {
            if (p >= d.size) return null
            val b = d[p++].toInt() and 0xFF
            if (i == 0 && b == 0x80) return null
            v = (v shl 7) or (b and 0x7F)
            if (b and 0x80 == 0) return v to p
        }
        return null
    }

    private fun beInt(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or
            ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)

    private fun beShort(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)

    private fun leInt(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)
}
