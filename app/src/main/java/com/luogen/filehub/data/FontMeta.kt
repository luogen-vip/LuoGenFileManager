package com.luogen.filehub.data

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.charset.Charset

/**
 * 直接读 OpenType / TrueType 的 sfnt 表，不再靠系统 Typeface 猜名字。
 *
 * 只读 name / head / maxp / OS-2 / cmap / fvar / post 这几个小表，
 * 每个表都做长度和偏移校验；坏字体只返回能读到的字段，不抛异常、不整文件读进内存。
 */
object FontMeta {

    data class Axis(val tag: String, val name: String, val min: Float, val max: Float, val default: Float)

    data class NameRec(val id: Int, val language: String, val value: String)

    data class Data(
        val faceIndex: Int,
        val faceCount: Int,
        val flavor: String,
        val tables: List<String>,
        val family: String,
        val subfamily: String,
        val fullName: String,
        val postScript: String,
        val version: String,
        val copyright: String,
        val trademark: String,
        val manufacturer: String,
        val designer: String,
        val description: String,
        val vendorUrl: String,
        val designerUrl: String,
        val license: String,
        val licenseUrl: String,
        val uniqueId: String,
        val typographicFamily: String,
        val typographicSubfamily: String,
        val sampleText: String,
        val wwsFamily: String,
        val wwsSubfamily: String,
        val weight: Int,
        val width: Int,
        val glyphs: Int,
        val chars: Int,
        val unitsPerEm: Int,
        /** Android 内置字体引擎真正能渲染的彩色字体；SVG 彩表不算，避免把 SVG 字体误报成“彩色可显示”。 */
        val color: Boolean,
        /** 实际检测到的彩色相关表：COLR/CPAL/CBDT/CBLC/sbix/SVG。 */
        val colorTables: List<String>,
        val variable: Boolean,
        val axes: List<Axis>,
        val hasCff: Boolean,
        val names: List<NameRec>
    ) {
        val weightName: String get() = weightLabel(weight)
        val widthName: String get() = widthLabel(width)
        val format: String get() = when {
            faceCount > 1 -> "字体集合（TTC/OTC）"
            hasCff -> "OpenType（CFF/OTF）"
            flavor == "OTTO" -> "OpenType（CFF/OTF）"
            flavor == "true" || flavor == "typ1" -> "TrueType"
            else -> "TrueType / OpenType"
        }
        val axesText: String get() = axes.joinToString("、") { "${it.name} ${it.min.toInt()}–${it.max.toInt()}（默认 ${it.default.toInt()}）" }
    }

    fun isSfnt(file: File): Boolean {
        if (!file.isFile || file.length() < 12) return false
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val tag = readAsciiCurrent(raf, 4)
                tag == "OTTO" || tag == "true" || tag == "typ1" || tag == "ttcf" ||
                    (tag.length == 4 && tag[0] == '\u0000' && tag[1] == '\u0001' && tag[2] == '\u0000' && tag[3] == '\u0000')
            }
        } catch (_: Throwable) { false }
    }

    fun faceCount(file: File): Int {
        return try {
            RandomAccessFile(file, "r").use { raf ->
                if (readAscii(raf, 0, 4) != "ttcf") 1
                else {
                    raf.seek(8)
                    val n = readU32(raf)
                    if (n <= 0L || n > 512L) 1 else n.toInt()
                }
            }
        } catch (_: Throwable) { 1 }
    }

    fun read(file: File, faceIndex: Int = 0): Data? {
        if (!file.isFile || file.length() < 12) return null
        return try {
            RandomAccessFile(file, "r").use { raf -> readRaf(raf, faceIndex) }
        } catch (_: Throwable) { null }
    }

    private fun readRaf(raf: RandomAccessFile, index: Int): Data? {
        val len = raf.length()
        val first = readAscii(raf, 0, 4)
        var base = 0L
        var count = 1
        if (first == "ttcf") {
            raf.seek(8)
            val n = readU32(raf)
            if (n <= 0L || n > 512L) return null
            count = n.toInt()
            val idx = index.coerceIn(0, count - 1)
            raf.seek(12L + idx * 4L)
            base = readU32(raf)
            if (base < 0L || base + 12L > len) return null
        }
        raf.seek(base)
        val flavorInt = readU32(raf)
        val flavor = flavorName(flavorInt.toInt())
        val numTables = readU16(raf)
        if (numTables <= 0 || numTables > 512) return null
        val dirStart = base + 12L
        if (dirStart + numTables * 16L > len) return null
        val tables = LinkedHashMap<String, Pair<Long, Int>>()
        raf.seek(dirStart)
        repeat(numTables) {
            val tag = readAsciiCurrent(raf, 4)
            readU32(raf) // checksum
            val off = readU32(raf)
            val size = readU32(raf)
            if (size in 0L..(128L * 1024 * 1024) && off >= 0L && off + size <= len && off + size >= off) {
                tables[tag] = off to size.toInt()
            }
        }
        if (tables.isEmpty()) return null

        val nameRecs = parseName(table(raf, tables["name"]))
        val head = table(raf, tables["head"])
        val os2 = table(raf, tables["OS/2"])
        val maxp = table(raf, tables["maxp"])
        val post = table(raf, tables["post"])
        val fvar = table(raf, tables["fvar"])
        val cmap = table(raf, tables["cmap"])

        fun n(id: Int): String = pickName(nameRecs, id)
        val family = n(16).ifBlank { n(1) }
        val subfamily = n(17).ifBlank { n(2) }
        val full = n(4).ifBlank { listOf(family, subfamily).filter { it.isNotBlank() }.joinToString(" ") }
        val postScript = n(6)
        val version = n(5).ifBlank {
            if (head.size >= 8) fixed16(head, 4).let { "Version ${"%.3f".format(it)}" } else ""
        }
        val units = if (head.size >= 20) u16(head, 18) else 0
        val glyphs = if (maxp.size >= 6) u16(maxp, 4) else 0
        val weight = if (os2.size >= 6) u16(os2, 4) else 400
        val width = if (os2.size >= 8) u16(os2, 6) else 5
        val colorTables = listOf("COLR", "CPAL", "CBDT", "CBLC", "sbix", "SVG ")
            .filter { it in tables }
        // COLR 必须有 CPAL 调色板；CBDT 必须有 CBLC 索引；sbix 自带位图。SVG 彩表 Android 不认。
        val color = ("COLR" in colorTables && "CPAL" in colorTables) ||
            ("CBDT" in colorTables && "CBLC" in colorTables) || "sbix" in colorTables
        val axes = parseFvar(fvar, nameRecs)
        val charCount = parseCmapCount(cmap)

        val allNames = nameRecs
            .filter { it.value.isNotBlank() && it.id in NAME_IDS }
            .distinctBy { Triple(it.id, it.language, it.value) }
            .sortedWith(compareBy({ it.id }, { it.language }))
            .take(256)

        return Data(
            faceIndex = index,
            faceCount = count,
            flavor = flavor,
            tables = tables.keys.sorted(),
            family = family,
            subfamily = subfamily,
            fullName = full,
            postScript = postScript,
            version = version,
            copyright = n(0),
            trademark = n(7),
            manufacturer = n(8),
            designer = n(9),
            description = n(10),
            vendorUrl = n(11),
            designerUrl = n(12),
            license = n(13),
            licenseUrl = n(14),
            uniqueId = n(3),
            typographicFamily = n(16),
            typographicSubfamily = n(17),
            sampleText = n(19),
            wwsFamily = n(21),
            wwsSubfamily = n(22),
            weight = weight,
            width = width,
            glyphs = glyphs,
            chars = charCount,
            unitsPerEm = units,
            color = color,
            colorTables = colorTables,
            variable = axes.isNotEmpty(),
            axes = axes,
            hasCff = "CFF " in tables,
            names = allNames
        )
    }

    private fun table(raf: RandomAccessFile, p: Pair<Long, Int>?): ByteArray {
        if (p == null || p.second <= 0) return ByteArray(0)
        val out = ByteArray(p.second)
        raf.seek(p.first)
        raf.readFully(out)
        return out
    }

    private fun parseName(d: ByteArray): List<NameRec> {
        if (d.size < 6) return emptyList()
        val count = u16(d, 2)
        val stringOff = u16(d, 4)
        if (count <= 0 || count > 2048 || stringOff < 0 || stringOff > d.size) return emptyList()
        val recs = ArrayList<NameRec>()
        for (i in 0 until count) {
            val p = 6 + i * 12
            if (p + 12 > d.size) break
            val platform = u16(d, p)
            val encoding = u16(d, p + 2)
            val language = u16(d, p + 4)
            val id = u16(d, p + 6)
            val length = u16(d, p + 8)
            val off = u16(d, p + 10)
            val start = stringOff + off
            if (start < 0 || start + length > d.size || length <= 0 || length > 8192) continue
            val raw = d.copyOfRange(start, start + length)
            val text = decodeName(raw, platform, encoding).replace("\u0000", "").trim()
            if (text.isNotBlank()) recs.add(NameRec(id, languageLabel(platform, language), text))
        }
        return recs
    }

    private fun pickName(recs: List<NameRec>, id: Int): String {
        val same = recs.filter { it.id == id }
        return same.firstOrNull { it.language.startsWith("中文（简体") }?.value
            ?: same.firstOrNull { it.language.startsWith("中文") }?.value
            ?: same.firstOrNull { it.language.startsWith("英文") }?.value
            ?: same.firstOrNull()?.value
            ?: ""
    }

    private fun decodeName(raw: ByteArray, platform: Int, encoding: Int): String {
        if (platform == 0 || platform == 3) return String(raw, Charsets.UTF_16BE)
        if (platform == 1 && encoding == 0) {
            return try { String(raw, Charset.forName("x-MacRoman")) } catch (_: Throwable) { String(raw, Charsets.ISO_8859_1) }
        }
        return String(raw, Charsets.ISO_8859_1)
    }

    private fun parseFvar(d: ByteArray, names: List<NameRec>): List<Axis> {
        if (d.size < 16) return emptyList()
        val axesOff = u16(d, 4)
        val axisCount = u16(d, 8)
        val axisSize = u16(d, 10)
        if (axisCount <= 0 || axisCount > 64 || axisSize < 20 || axesOff < 0 || axesOff > d.size) return emptyList()
        val out = ArrayList<Axis>()
        for (i in 0 until axisCount) {
            val p = axesOff + i * axisSize
            if (p + 20 > d.size) break
            val tag = String(d, p, 4, Charsets.ISO_8859_1).trimEnd('\u0000')
            val min = fixed16(d, p + 4)
            val max = fixed16(d, p + 8)
            val def = fixed16(d, p + 12)
            val nameId = u16(d, p + 18)
            val name = names.firstOrNull { it.id == nameId }?.value ?: axisName(tag)
            if (max >= min) out.add(Axis(tag, name, min, max, def.coerceIn(min, max)))
        }
        return out
    }

    private fun parseCmapCount(d: ByteArray): Int {
        if (d.size < 4) return 0
        val n = u16(d, 2)
        if (n <= 0 || n > 512) return 0
        var best = 0
        for (i in 0 until n) {
            val p = 4 + i * 8
            if (p + 8 > d.size) break
            val offLong = u32(d, p + 4).toLong() and 0xFFFFFFFFL
            if (offLong <= 0L || offLong + 2L > d.size) continue
            val off = offLong.toInt()
            if (off < 0) continue
            val fmt = u16(d, off)
            val count = when (fmt) {
                0 -> countFormat0(d, off)
                4 -> countFormat4(d, off)
                6 -> countFormat6(d, off)
                12, 13 -> countFormat12(d, off, manyToOne = fmt == 13)
                else -> 0
            }
            if (count > best) best = count
        }
        return best.coerceAtMost(1_200_000)
    }

    /** format 0：256 个字节字形索引，0 表示没有映射 */
    private fun countFormat0(d: ByteArray, off: Int): Int {
        val base = off + 6
        if (base + 256 > d.size) return 0
        var total = 0
        for (i in 0 until 256) if (d[base + i].toInt() and 0xFF != 0) total++
        return total
    }

    /** format 4：逐码位算 glyphId，idRangeOffset 段不能把空洞也算进覆盖数 */
    private fun countFormat4(d: ByteArray, off: Int): Int {
        if (off + 14 > d.size) return 0
        val segX2 = u16(d, off + 6)
        if (segX2 <= 0 || segX2 % 2 != 0) return 0
        val seg = segX2 / 2
        val endBase = off + 14
        val startBase = endBase + segX2 + 2
        val deltaBase = startBase + segX2
        val rangeBase = deltaBase + segX2
        if (rangeBase + segX2 > d.size) return 0
        var total = 0
        for (i in 0 until seg) {
            val end = u16(d, endBase + i * 2)
            val start = u16(d, startBase + i * 2)
            if (end < start) continue
            if (start == 0xFFFF && end == 0xFFFF) continue
            val delta = u16(d, deltaBase + i * 2)
            val range = u16(d, rangeBase + i * 2)
            if (range == 0) {
                var cnt = end - start + 1
                // delta 固定时，只有一个码位会落到 glyph 0（.notdef）
                val zero = (0x10000 - delta) and 0xFFFF
                if (zero in start..end) cnt--
                total += cnt.coerceAtLeast(0)
            } else {
                val rangeAddr = rangeBase + i * 2
                for (cp in start..end) {
                    val gp = rangeAddr + range + (cp - start) * 2
                    if (gp < 0 || gp + 2 > d.size) continue
                    val gid = u16(d, gp)
                    if (gid == 0) continue
                    if (((gid + delta) and 0xFFFF) != 0) total++
                    if (total > 1_200_000) return 1_200_000
                }
            }
            if (total > 1_200_000) return 1_200_000
        }
        return total
    }

    /** format 6：trimmed 字符表，只数字形索引非 0 的项 */
    private fun countFormat6(d: ByteArray, off: Int): Int {
        if (off + 10 > d.size) return 0
        val first = u16(d, off + 6)
        val cnt = u16(d, off + 8)
        if (cnt <= 0 || cnt > 0x10000 || first + cnt > 0x10000) return 0
        val base = off + 10
        if (base + cnt * 2 > d.size) return 0
        var total = 0
        for (i in 0 until cnt) if (u16(d, base + i * 2) != 0) total++
        return total
    }

    /** format 12/13：按 group 逐个算；glyph 0 的码位不算覆盖 */
    private fun countFormat12(d: ByteArray, off: Int, manyToOne: Boolean): Int {
        if (off + 16 > d.size) return 0
        val groupsLong = u32(d, off + 12).toLong() and 0xFFFFFFFFL
        if (groupsLong <= 0L || groupsLong > 200_000L) return 0
        if (off + 16L + groupsLong * 12L > d.size) return 0
        var total = 0L
        for (i in 0 until groupsLong.toInt()) {
            val p = off + 16 + i * 12
            val start = u32(d, p).toLong() and 0xFFFFFFFFL
            val end = u32(d, p + 4).toLong() and 0xFFFFFFFFL
            val glyph = u32(d, p + 8).toLong() and 0xFFFFFFFFL
            if (end < start || start > 0x10FFFFL) continue
            val last = minOf(end, 0x10FFFFL)
            val len = last - start + 1
            if (len <= 0L) continue
            total += when {
                manyToOne -> if (glyph != 0L) len else 0L
                glyph == 0L -> (len - 1).coerceAtLeast(0L)
                else -> len
            }
            if (total > 1_200_000L) return 1_200_000
        }
        return total.toInt()
    }

    /** 把 TTC/OTC 里的某一张字体复制成独立 sfnt，Android 的 Typeface 才能逐张渲染 */
    fun extractFace(src: File, faceIndex: Int, out: File): Boolean {
        if (!src.isFile || src.length() < 12) return false
        return try {
            RandomAccessFile(src, "r").use { raf ->
                val len = raf.length()
                val first = readAscii(raf, 0, 4)
                var base = 0L
                var count = 1
                if (first == "ttcf") {
                    raf.seek(8)
                    val n = readU32(raf)
                    if (n <= 0L || n > 512L) return false
                    count = n.toInt()
                    val idx = faceIndex.coerceIn(0, count - 1)
                    raf.seek(12L + idx * 4L)
                    base = readU32(raf)
                    if (base < 0L || base + 12L > len) return false
                }
                raf.seek(base)
                val flavor = readU32(raf)
                val numTables = readU16(raf)
                if (numTables <= 0 || numTables > 512) return false
                if (base + 12L + numTables * 16L > len) return false
                data class Rec(val tag: String, val off: Long, val len: Int)
                val recs = ArrayList<Rec>()
                raf.seek(base + 12L)
                repeat(numTables) {
                    val tag = readAsciiCurrent(raf, 4)
                    readU32(raf)
                    val off = readU32(raf)
                    val size = readU32(raf)
                    if (size > 0L && size <= 128L * 1024 * 1024 && off >= 0L && off + size <= len) {
                        recs.add(Rec(tag, off, size.toInt()))
                    }
                }
                if (recs.isEmpty()) return false
                val sorted = recs.sortedBy { it.tag }
                val n = sorted.size
                var entrySelector = 0
                while ((1 shl (entrySelector + 1)) <= n) entrySelector++
                val searchRange = (1 shl entrySelector) * 16
                val rangeShift = n * 16 - searchRange

                val dirSize = 12 + n * 16
                var dataOff = dirSize.toLong()
                val offsets = LongArray(n)
                val checksums = IntArray(n)
                for (i in 0 until n) {
                    offsets[i] = dataOff
                    dataOff += (sorted[i].len + 3) / 4 * 4L
                }
                if (dataOff > 256L * 1024 * 1024) return false
                val header = ByteArray(dirSize)
                putU32(header, 0, flavor.toInt())
                putU16(header, 4, n)
                putU16(header, 6, searchRange)
                putU16(header, 8, entrySelector)
                putU16(header, 10, rangeShift)
                for (i in 0 until n) {
                    val r = sorted[i]
                    val p = 12 + i * 16
                    r.tag.toByteArray(Charsets.ISO_8859_1).copyInto(header, p, 0, minOf(4, r.tag.length))
                    val bytes = ByteArray(r.len)
                    raf.seek(r.off)
                    raf.readFully(bytes)
                    checksums[i] = checksum(bytes)
                    putU32(header, p + 4, checksums[i])
                    putU32(header, p + 8, offsets[i].toInt())
                    putU32(header, p + 12, r.len)
                }
                out.parentFile?.mkdirs()
                FileOutputStream(out).use { fos ->
                    fos.write(header)
                    for (i in 0 until n) {
                        // 目录之间可能有对齐空洞，按当前写指针补零到目标偏移
                        var written = dirSize.toLong() + (0 until i).sumOf { ((sorted[it].len + 3) / 4 * 4).toLong() }
                        if (written < offsets[i]) {
                            val pad = (offsets[i] - written).toInt()
                            fos.write(ByteArray(pad))
                            written = offsets[i]
                        }
                        val r = sorted[i]
                        val bytes = ByteArray(r.len)
                        raf.seek(r.off)
                        raf.readFully(bytes)
                        fos.write(bytes)
                        val pad = (4 - r.len % 4) % 4
                        if (pad > 0) fos.write(ByteArray(pad))
                    }
                }
                out.length() == dataOff
            }
        } catch (_: Throwable) {
            out.delete()
            false
        }
    }

    private fun axisName(tag: String): String = when (tag) {
        "wght" -> "字重（wght）"
        "wdth" -> "字宽（wdth）"
        "ital" -> "斜体（ital）"
        "slnt" -> "倾斜（slnt）"
        "opsz" -> "光学尺寸（opsz）"
        "GRAD" -> "渐变（GRAD）"
        "XTRA" -> "字重微调（XTRA）"
        "XOPQ" -> "字形厚度（XOPQ）"
        "YOPQ" -> "竖笔厚度（YOPQ）"
        else -> tag
    }

    private fun weightLabel(w: Int): String = when {
        w <= 100 -> "100 Thin"
        w <= 200 -> "200 ExtraLight"
        w <= 300 -> "300 Light"
        w <= 350 -> "350 SemiLight"
        w <= 450 -> "400 Regular"
        w <= 550 -> "500 Medium"
        w <= 650 -> "600 SemiBold"
        w <= 750 -> "700 Bold"
        w <= 850 -> "800 ExtraBold"
        w <= 950 -> "900 Black"
        else -> "$w Black"
    }

    private fun widthLabel(w: Int): String = when (w) {
        1 -> "50 UltraCondensed"
        2 -> "62 ExtraCondensed"
        3 -> "75 Condensed"
        4 -> "87 SemiCondensed"
        5 -> "100 Normal"
        6 -> "112 SemiExpanded"
        7 -> "125 Expanded"
        8 -> "150 ExtraExpanded"
        9 -> "200 UltraExpanded"
        else -> w.toString()
    }

    private fun languageLabel(platform: Int, lang: Int): String = when (platform) {
        0 -> "Unicode 默认"
        1 -> "Mac 西文"
        3 -> when (lang) {
            0x409 -> "英文（美国）"; 0x809 -> "英文（英国）"; 0x804 -> "中文（简体）"
            0x404 -> "中文（繁体）"; 0x411 -> "日文"; 0x412 -> "韩文"
            0x40C -> "法文"; 0x407 -> "德文"; 0x410 -> "意大利文"; 0x40A -> "西班牙文"
            0x416 -> "葡萄牙文（巴西）"; 0x419 -> "俄文"; 0x413 -> "荷兰文"; 0x415 -> "波兰文"
            0x401 -> "阿拉伯文"; 0x40D -> "希伯来文"; 0x41F -> "土耳其文"
            else -> "Windows 0x${lang.toString(16)}"
        }
        else -> "$platform 0x${lang.toString(16)}"
    }

    private fun flavorName(v: Int): String = when (v) {
        0x4F54544F -> "OTTO"
        0x74777565 -> "true"
        0x74797031 -> "typ1"
        0x00010000 -> "\u0000\u0001\u0000\u0000"
        else -> "0x${v.toUInt().toString(16)}"
    }

    private val NAME_IDS = setOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 18, 19, 21, 22)

    private fun readU16(raf: RandomAccessFile): Int {
        val a = raf.read(); val b = raf.read()
        if (a < 0 || b < 0) throw java.io.EOFException()
        return (a shl 8) or b
    }

    private fun readU32(raf: RandomAccessFile): Long {
        var v = 0L
        repeat(4) {
            val b = raf.read()
            if (b < 0) throw java.io.EOFException()
            v = (v shl 8) or b.toLong()
        }
        return v
    }

    private fun readAscii(raf: RandomAccessFile, at: Long, n: Int): String {
        raf.seek(at)
        return readAsciiCurrent(raf, n)
    }

    private fun readAsciiCurrent(raf: RandomAccessFile, n: Int): String {
        val b = ByteArray(n)
        raf.readFully(b)
        return String(b, Charsets.ISO_8859_1)
    }

    private fun u16(b: ByteArray, o: Int): Int {
        if (o < 0 || o + 2 > b.size) return 0
        return ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)
    }

    private fun u32(b: ByteArray, o: Int): Int {
        if (o < 0 || o + 4 > b.size) return 0
        return ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or
            ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)
    }

    private fun fixed16(b: ByteArray, o: Int): Float {
        if (o < 0 || o + 4 > b.size) return 0f
        val v = u32(b, o)
        return (v shr 16).toFloat() + (v and 0xFFFF).toFloat() / 65536f
    }

    private fun checksum(data: ByteArray): Int {
        var sum = 0
        var i = 0
        while (i + 4 <= data.size) {
            sum += u32(data, i)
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

    private fun putU16(b: ByteArray, o: Int, v: Int) {
        if (o + 2 > b.size) return
        b[o] = ((v ushr 8) and 0xFF).toByte()
        b[o + 1] = (v and 0xFF).toByte()
    }

    private fun putU32(b: ByteArray, o: Int, v: Int) {
        if (o + 4 > b.size) return
        b[o] = ((v ushr 24) and 0xFF).toByte()
        b[o + 1] = ((v ushr 16) and 0xFF).toByte()
        b[o + 2] = ((v ushr 8) and 0xFF).toByte()
        b[o + 3] = (v and 0xFF).toByte()
    }
}
