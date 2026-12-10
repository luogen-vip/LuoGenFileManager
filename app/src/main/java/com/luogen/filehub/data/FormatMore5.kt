package com.luogen.filehub.data

import android.content.Context
import java.io.File
import java.io.RandomAccessFile

/**
 * 第七批预览引擎
 *  - PKM / ASTC：手机游戏常见的压缩纹理
 *  - HDR：Radiance 高动态范围图（读分辨率与曝光）
 *  - EXR：OpenEXR 专业图像（读通道、数据窗口、压缩方式）
 *  - XCF：GIMP 工程文件（版本、画布、图层类型）
 *  - RAW：相机原始格式（CR2/NEF/ARW/DNG/ORF/RW2/PEF/SRW，按 TIFF 结构读拍摄参数）
 */
object FormatMore5 {

    val EXT = setOf(
        "pkm", "astc", "hdr", "exr", "xcf",
        "cr2", "cr3", "nef", "nrw", "arw", "srf", "sr2", "dng", "orf", "rw2", "pef", "srw", "raw"
    )

    fun supports(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in EXT

    fun page(ctx: Context, f: File): File? = try {
        when (f.name.substringAfterLast('.', "").lowercase()) {
            "pkm" -> pkmPage(ctx, f)
            "astc" -> astcPage(ctx, f)
            "hdr" -> hdrPage(ctx, f)
            "exr" -> exrPage(ctx, f)
            "xcf" -> xcfPage(ctx, f)
            "cr2", "cr3", "nef", "nrw", "arw", "srf", "sr2", "dng", "orf", "rw2", "pef", "srw", "raw" -> rawPage(ctx, f)
            else -> null
        }
    } catch (_: Throwable) {
        null
    }

    private fun esc(s: String): String = DocHtml.esc(s)

    private fun save(ctx: Context, f: File, tag: String, body: String, note: String?): File {
        val html = DocHtml.htmlShell(f.name, body, note)
        val dir = File(ctx.cacheDir, "fmt5").apply { mkdirs() }
        val out = File(dir, tag + "_" + f.name.hashCode() + "_" + f.length() + ".html")
        out.writeText(html)
        return out
    }

    private fun kv(rows: List<Pair<String, String>>): String {
        val sb = StringBuilder("<table>")
        rows.forEach { (k, v) ->
            sb.append("<tr><th>").append(esc(k)).append("</th><td>").append(esc(v)).append("</td></tr>")
        }
        return sb.append("</table>").toString()
    }

    private fun sizeText(n: Long): String {
        val kb = 1024.0
        return when {
            n < 1024 -> "$n B"
            n < 1024 * 1024 -> String.format("%.1f KB", n / kb)
            n < 1024L * 1024 * 1024 -> String.format("%.1f MB", n / (kb * 1024))
            else -> String.format("%.2f GB", n / (kb * 1024 * 1024))
        }
    }

    private fun le16(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    private fun le32(b: ByteArray, o: Int): Long {
        var v = 0L
        for (i in 3 downTo 0) v = (v shl 8) or (b[o + i].toLong() and 0xFF)
        return v
    }

    // ================= PKM =================

    private fun pkmPage(ctx: Context, f: File): File {
        RandomAccessFile(f, "r").use { raf ->
            val b = ByteArray(20)
            val n = raf.read(b)
            if (n < 16 || String(b, 0, 3, Charsets.ISO_8859_1) != "PKM") {
                return save(ctx, f, "pkm", "<p>不是 PKM 纹理文件。</p>", null)
            }
            val version = (b[3].toInt() and 0xFF).toString() + (b[4].toInt() and 0xFF)
            val rows = ArrayList<Pair<String, String>>()
            rows.add("格式" to "PKM 压缩纹理（ETC1/ETC2 系列）")
            rows.add("版本" to version)
            if (version == "10") {
                rows.add("像素格式" to pkmFormat(le16(b, 6)))
                rows.add("尺寸" to (le16(b, 8).toString() + " × " + le16(b, 10)))
            } else {
                val w = le16(b, 6)
                val h = le16(b, 8)
                rows.add("尺寸" to (w.toString() + " × " + h))
                rows.add("像素格式" to pkmFormat(le16(b, 10)))
            }
            rows.add("文件大小" to sizeText(f.length()))
            val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
            body.append("<p class=\"ph\">PKM 是给 GPU 直接吃的压缩纹理块，这里是容器头。</p>")
            return save(ctx, f, "pkm", body.toString(), null)
        }
    }

    private fun pkmFormat(v: Int): String = when (v) {
        0 -> "ETC1 RGB"
        1 -> "ETC2 RGBA"
        2 -> "ETC2 RGB"
        3 -> "ETC2 RGBA（无 alpha 预乘）"
        5 -> "ETC2 RG11"
        6 -> "ETC2 RG11（有符号）"
        7 -> "ETC2 RGBA（有符号）"
        else -> "格式 " + v
    }

    // ================= ASTC =================

    private fun astcPage(ctx: Context, f: File): File {
        RandomAccessFile(f, "r").use { raf ->
            val b = ByteArray(16)
            val n = raf.read(b)
            if (n < 16 || (le32(b, 0) and 0xFFFFFFFFL) != 0x5CA1AB13L) {
                return save(ctx, f, "astc", "<p>不是 ASTC 纹理文件。</p>", null)
            }
            val bx = b[4].toInt() and 0xFF
            val by = b[5].toInt() and 0xFF
            val bz = b[6].toInt() and 0xFF
            fun u24(o: Int): Long =
                (b[o].toLong() and 0xFF) or ((b[o + 1].toLong() and 0xFF) shl 8) or ((b[o + 2].toLong() and 0xFF) shl 16)
            val w = u24(7)
            val h = u24(10)
            val d = u24(13)
            val rows = ArrayList<Pair<String, String>>()
            rows.add("格式" to "ASTC 压缩纹理")
            rows.add("块大小" to (bx.toString() + " × " + by + " × " + bz))
            rows.add("尺寸" to (w.toString() + " × " + h + if (d > 1) " × " + d else ""))
            rows.add("文件大小" to sizeText(f.length()))
            val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
            body.append("<p class=\"ph\">ASTC 是自适应可分级纹理压缩，块大小决定画质和体积。</p>")
            return save(ctx, f, "astc", body.toString(), null)
        }
    }

    // ================= HDR =================

    private fun hdrPage(ctx: Context, f: File): File {
        val bytes = f.readBytes()
        val text = String(bytes, 0, minOf(bytes.size, 8192), Charsets.UTF_8)
        if (!text.startsWith("#?")) return save(ctx, f, "hdr", "<p>不是 Radiance HDR 图像。</p>", null)
        val rows = ArrayList<Pair<String, String>>()
        rows.add("格式" to "Radiance HDR 高动态范围图")
        val res = Regex("-Y\\s+([0-9]+)\\s+\\+X\\s+([0-9]+)").find(text)
        res?.let { rows.add("尺寸" to (it.groupValues[2] + " × " + it.groupValues[1])) }
        Regex("EXPOSURE=([^\\n\\r]+)").find(text)?.let { rows.add("曝光" to it.groupValues[1].trim()) }
        Regex("GAMMA=([^\\n\\r]+)").find(text)?.let { rows.add("伽马" to it.groupValues[1].trim()) }
        Regex("SOFTWARE=([^\\n\\r]+)").find(text)?.let { rows.add("生成软件" to it.groupValues[1].trim()) }
        rows.add("文件大小" to sizeText(f.length()))
        val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
        body.append("<h4>头部</h4><pre>").append(esc(text.take(2000))).append("</pre>")
        return save(ctx, f, "hdr", body.toString(), "HDR 每个像素是浮点亮度，普通看图软件会显示成很暗")
    }

    // ================= EXR =================

    private fun exrPage(ctx: Context, f: File): File {
        RandomAccessFile(f, "r").use { raf ->
            val b = ByteArray(16)
            raf.read(b)
            if (le32(b, 0) != 0x01312F76L) return save(ctx, f, "exr", "<p>不是 OpenEXR 图像。</p>", null)
            val version = le32(b, 4)
            val rows = ArrayList<Pair<String, String>>()
            rows.add("格式" to "OpenEXR 高动态范围图")
            rows.add("版本" to (version and 0xFF).toString())
            var channels = -1
            var compression = -1
            var dataW = 0L
            var dataH = 0L
            var lineOrder = -1
            var pos = 8L
            try {
                var guard = 0
                while (guard < 200) {
                    raf.seek(pos)
                    val name = readCString(raf)
                    if (name.isEmpty()) break
                    val type = readCString(raf)
                    val size = readU32(raf)
                    val data = raf.filePointer
                    if (data + size > f.length()) break
                    when (name) {
                        "channels" -> {
                            raf.seek(data)
                            var c = 0
                            while (c < 64) {
                                val cn = readCString(raf)
                                if (cn.isEmpty()) break
                                raf.skipBytes(16)
                                c++
                            }
                            channels = c
                        }
                        "compression" -> {
                            raf.seek(data)
                            val v = raf.read()
                            if (v >= 0) compression = v
                        }
                        "lineOrder" -> {
                            raf.seek(data)
                            val v = raf.read()
                            if (v >= 0) lineOrder = v
                        }
                        "dataWindow" -> {
                            if (size >= 16) {
                                raf.seek(data)
                                val xMin = readI32(raf)
                                val yMin = readI32(raf)
                                val xMax = readI32(raf)
                                val yMax = readI32(raf)
                                dataW = (xMax - xMin + 1).toLong()
                                dataH = (yMax - yMin + 1).toLong()
                            }
                        }
                    }
                    pos = data + size
                    guard++
                }
            } catch (_: Throwable) { }
            if (dataW > 0) rows.add("尺寸" to (dataW.toString() + " × " + dataH))
            if (channels > 0) rows.add("通道数量" to channels.toString())
            rows.add("压缩方式" to when (compression) {
                0 -> "无"
                1 -> "RLE"
                2 -> "ZIP（单扫描线）"
                3 -> "ZIP（16 扫描线）"
                4 -> "PIZ"
                5 -> "PXR24"
                6 -> "B44"
                7 -> "B44A"
                8 -> "DWAA"
                9 -> "DWAB"
                else -> if (compression < 0) "—" else "方式 " + compression
            })
            rows.add("扫描顺序" to when (lineOrder) {
                0 -> "从上到下"
                1 -> "随机"
                2 -> "从下到上"
                else -> "—"
            })
            rows.add("文件大小" to sizeText(f.length()))
            val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
            body.append("<p class=\"ph\">EXR 是影视后期常用的浮点图像格式，这里读属性头。</p>")
            return save(ctx, f, "exr", body.toString(), null)
        }
    }

    private fun readCString(raf: RandomAccessFile): String {
        val sb = StringBuilder()
        var i = 0
        while (i < 128) {
            val v = raf.read()
            if (v < 0 || v == 0) break
            sb.append(v.toChar())
            i++
        }
        return sb.toString()
    }

    private fun readU32(raf: RandomAccessFile): Long {
        val b = ByteArray(4); raf.readFully(b); return le32(b, 0)
    }

    private fun readI32(raf: RandomAccessFile): Int = readU32(raf).toInt()

    // ================= XCF =================

    private fun xcfPage(ctx: Context, f: File): File {
        RandomAccessFile(f, "r").use { raf ->
            val b = ByteArray(24)
            raf.read(b)
            val sig = String(b, 0, minOf(9, b.size), Charsets.ISO_8859_1)
            if (!sig.startsWith("gimp xcf")) return save(ctx, f, "xcf", "<p>不是 GIMP 工程文件。</p>", null)
            val rows = ArrayList<Pair<String, String>>()
            rows.add("格式" to "GIMP 工程文件（XCF）")
            rows.add("版本" to String(b, 9, 4, Charsets.ISO_8859_1))
            val w = beInt(b, 13)
            val h = beInt(b, 17)
            val base = beInt(b, 21)
            rows.add("画布" to (w.toString() + " × " + h))
            rows.add("图像模式" to when (base) {
                0 -> "RGB"
                1 -> "灰度"
                2 -> "索引色"
                else -> "模式 " + base
            })
            rows.add("文件大小" to sizeText(f.length()))
            val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
            body.append("<p class=\"ph\">XCF 里保存的是分层工程数据，这里读文件头。</p>")
            return save(ctx, f, "xcf", body.toString(), null)
        }
    }

    private fun beInt(b: ByteArray, o: Int): Int {
        var v = 0
        for (i in 0 until 4) {
            if (o + i >= b.size) break
            v = (v shl 8) or (b[o + i].toInt() and 0xFF)
        }
        return v
    }

    // ================= RAW（TIFF 结构） =================

    private class Tiff(private val raf: RandomAccessFile) {
        var le = true
        fun u16(o: Long): Int {
            raf.seek(o)
            val a = raf.read()
            val b = raf.read()
            return if (le) (((b and 0xFF) shl 8) or (a and 0xFF)) else (((a and 0xFF) shl 8) or (b and 0xFF))
        }
        fun u32(o: Long): Long {
            raf.seek(o)
            val b = ByteArray(4); raf.readFully(b)
            return if (le) le32(b, 0) else {
                var v = 0L
                for (i in 0 until 4) v = (v shl 8) or (b[i].toLong() and 0xFF)
                v
            }
        }
        fun ascii(off: Long, len: Int): String {
            if (len <= 0 || len > 4096) return ""
            raf.seek(off)
            val b = ByteArray(len)
            raf.read(b)
            return String(b, Charsets.ISO_8859_1).trim().trim('\u0000')
        }
        fun typeSize(t: Int): Int = when (t) {
            1, 2, 6, 7 -> 1
            3, 8 -> 2
            4, 9, 11 -> 4
            5, 10, 12 -> 8
            else -> 4
        }
    }

    private data class TagVal(val tag: Int, val type: Int, val count: Long, val value: Long, val base: Long)

    private fun readIfd(t: Tiff, off: Long, out: MutableMap<Int, TagVal>, limit: Int = 300) {
        if (off <= 0 || off > 1L shl 40) return
        val n = t.u16(off)
        if (n < 0 || n > limit) return
        for (i in 0 until n) {
            val e = off + 2 + i * 12L
            val tag = t.u16(e)
            val type = t.u16(e + 2)
            val count = t.u32(e + 4)
            val raw = t.u32(e + 8)
            out[tag] = TagVal(tag, type, count, raw, e + 8)
        }
    }

    private fun tagText(t: Tiff, v: TagVal?): String {
        if (v == null) return ""
        val ts = t.typeSize(v.type)
        val total = ts.toLong() * v.count
        val dataOff = if (total <= 4) v.base else v.value
        return when (v.type) {
            2 -> t.ascii(dataOff, v.count.toInt())
            3 -> t.u16(dataOff).toString()
            4 -> t.u32(dataOff).toString()
            5 -> {
                val num = t.u32(dataOff)
                val den = t.u32(dataOff + 4)
                if (den == 0L) num.toString() else String.format("%.4f", num.toDouble() / den)
            }
            10 -> {
                val num = t.u32(dataOff).toInt()
                val den = t.u32(dataOff + 4).toInt()
                if (den == 0) num.toString() else String.format("%.4f", num.toDouble() / den)
            }
            else -> ""
        }
    }

    private fun rawPage(ctx: Context, f: File): File {
        RandomAccessFile(f, "r").use { raf ->
            val hb = ByteArray(8)
            raf.read(hb)
            val order = String(hb, 0, 2, Charsets.ISO_8859_1)
            if (order != "II" && order != "MM") {
                return save(ctx, f, "raw", "<p>不是 TIFF 结构的相机原始文件。</p>", null)
            }
            val t = Tiff(raf)
            t.le = order == "II"
            val ifd0 = t.u32(4)
            val tags = HashMap<Int, TagVal>()
            readIfd(t, ifd0, tags)
            val exifPtr = (tags[34665]?.value ?: 0L)
            if (exifPtr > 0) {
                val exifTags = HashMap<Int, TagVal>()
                readIfd(t, exifPtr, exifTags)
                exifTags[33434]?.let { tags[33434] = it }
                exifTags[33437]?.let { tags[33437] = it }
                exifTags[34855]?.let { tags[34855] = it }
                exifTags[36867]?.let { tags[36867] = it }
                exifTags[36868]?.let { tags[36868] = it }
                exifTags[37386]?.let { tags[37386] = it }
                exifTags[42036]?.let { tags[42036] = it }
            }
            val rows = ArrayList<Pair<String, String>>()
            val ext = f.name.substringAfterLast('.', "").uppercase()
            rows.add("格式" to ("相机原始照片（$ext · TIFF 结构）"))
            val w = tagText(t, tags[256])
            val h = tagText(t, tags[257])
            if (w.isNotBlank() && h.isNotBlank()) rows.add("传感器尺寸" to (w + " × " + h))
            tagText(t, tags[271]).takeIf { it.isNotBlank() }?.let { rows.add("相机厂商" to it) }
            tagText(t, tags[272]).takeIf { it.isNotBlank() }?.let { rows.add("相机型号" to it) }
            tagText(t, tags[42036]).takeIf { it.isNotBlank() }?.let { rows.add("镜头" to it) }
            tagText(t, tags[36867]).takeIf { it.isNotBlank() }?.let { rows.add("拍摄时间" to it) }
            tagText(t, tags[33434]).takeIf { it.isNotBlank() }?.let { rows.add("快门" to (it + " 秒")) }
            tagText(t, tags[33437]).takeIf { it.isNotBlank() }?.let { rows.add("光圈" to ("f/" + it)) }
            tagText(t, tags[34855]).takeIf { it.isNotBlank() }?.let { rows.add("ISO" to it) }
            tagText(t, tags[37386]).takeIf { it.isNotBlank() }?.let { rows.add("焦距" to (it + " mm")) }
            tagText(t, tags[305]).takeIf { it.isNotBlank() }?.let { rows.add("处理软件" to it) }
            tagText(t, tags[274]).takeIf { it.isNotBlank() }?.let {
                rows.add("方向" to when (it.toIntOrNull()) {
                    1 -> "正常"
                    3 -> "旋转 180°"
                    6 -> "顺时针 90°"
                    8 -> "逆时针 90°"
                    else -> it
                })
            }
            rows.add("文件大小" to sizeText(f.length()))
            val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
            body.append("<p class=\"ph\">RAW 里的原始感光数据需要专门解码；这里读的是 TIFF 拍摄信息，足够判断是哪台机器拍的、什么参数。</p>")
            return save(ctx, f, "raw", body.toString(), null)
        }
    }

    // 相机原片/纹理/EXR/HDR 都属于图片，不再算文档；预览仍由 EXT 负责
    val DOC_EXT = emptySet<String>()

    val LABELS: Map<String, String> = mapOf(
        "pkm" to "游戏纹理 · PKM", "astc" to "游戏纹理 · ASTC",
        "hdr" to "高动态范围图 · HDR", "exr" to "专业图像 · OpenEXR",
        "xcf" to "GIMP 工程 · XCF",
        "cr2" to "相机原片 · Canon CR2", "cr3" to "相机原片 · Canon CR3",
        "nef" to "相机原片 · Nikon NEF", "nrw" to "相机原片 · Nikon NRW",
        "arw" to "相机原片 · Sony ARW", "srf" to "相机原片 · Sony SRF",
        "sr2" to "相机原片 · Sony SR2", "dng" to "相机原片 · Adobe DNG",
        "orf" to "相机原片 · Olympus ORF", "rw2" to "相机原片 · Panasonic RW2",
        "pef" to "相机原片 · Pentax PEF", "srw" to "相机原片 · Samsung SRW",
        "raw" to "相机原片 · RAW"
    )

    fun labelOf(ext: String): String? = LABELS[ext.lowercase()]
}
