package com.luogen.filehub.data

import android.content.Context
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.Inflater
import java.util.zip.ZipFile

/**
 * 第六批预览引擎
 *  - SWF：Flash 动画头（版本、舞台尺寸、帧率、帧数）
 *  - SHP：GIS 矢量图层头（图形类型、范围、记录长度）
 *  - NPY：NumPy 数组（形状、类型、存储顺序）
 *  - EMF / WMF：Windows 矢量图元文件
 *  - VSDX：Visio 绘图（页数、每页形状数）
 *  - CHM：Windows 帮助文档（版本、语言、节数）
 *  - VHD / VHDX：虚拟硬盘（容量、类型）
 *  - IPYNB：Jupyter 笔记本（单元格统计、内核）
 */
object FormatMore4 {

    val EXT = setOf(
        "swf", "shp", "npy", "emf", "wmf", "vsdx", "vsd", "chm", "vhd", "vhdx", "ipynb"
    )

    fun supports(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in EXT

    fun page(ctx: Context, f: File): File? = try {
        when (f.name.substringAfterLast('.', "").lowercase()) {
            "swf" -> swfPage(ctx, f)
            "shp" -> shpPage(ctx, f)
            "npy" -> npyPage(ctx, f)
            "emf", "wmf" -> metaFilePage(ctx, f)
            "vsdx", "vsd" -> vsdxPage(ctx, f)
            "chm" -> chmPage(ctx, f)
            "vhd", "vhdx" -> vhdPage(ctx, f)
            "ipynb" -> ipynbPage(ctx, f)
            else -> null
        }
    } catch (_: Throwable) {
        null
    }

    private fun esc(s: String): String = DocHtml.esc(s)

    private fun save(ctx: Context, f: File, tag: String, body: String, note: String?): File {
        val html = DocHtml.htmlShell(f.name, body, note)
        val dir = File(ctx.cacheDir, "fmt4").apply { mkdirs() }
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

    private fun le64(b: ByteArray, o: Int): Long {
        var v = 0L
        for (i in 7 downTo 0) v = (v shl 8) or (b[o + i].toLong() and 0xFF)
        return v
    }

    private fun be16(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)

    private fun be32(b: ByteArray, o: Int): Long {
        var v = 0L
        for (i in 0 until 4) v = (v shl 8) or (b[o + i].toLong() and 0xFF)
        return v
    }

    // ================= SWF =================

    private fun swfPage(ctx: Context, f: File): File {
        val head = ByteArray(8)
        RandomAccessFile(f, "r").use { raf -> raf.read(head) }
        val sig = String(head, 0, minOf(3, head.size), Charsets.ISO_8859_1)
        if (sig != "FWS" && sig != "CWS" && sig != "ZWS") {
            return save(ctx, f, "swf", "<p>不是 SWF 动画文件。</p>", null)
        }
        val version = head[3].toInt() and 0xFF
        val declared = le32(head, 4)
        val rows = ArrayList<Pair<String, String>>()
        rows.add("格式" to when (sig) {
            "CWS" -> "SWF 动画（zlib 压缩）"
            "ZWS" -> "SWF 动画（LZMA 压缩）"
            else -> "SWF 动画（未压缩）"
        })
        rows.add("版本" to version.toString())
        rows.add("声明长度" to sizeText(declared))
        rows.add("文件大小" to sizeText(f.length()))
        var data: ByteArray? = null
        if (sig == "FWS") {
            data = TextRead.bytes(f, 32 * 1024 * 1024)
        } else if (sig == "CWS") {
            try {
                val raw = TextRead.bytes(f, 32 * 1024 * 1024) ?: throw java.io.IOException("SWF 过大")

                val inf = Inflater()
                inf.setInput(raw, 8, raw.size - 8)
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (!inf.finished()) {
                    val n = inf.inflate(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    if (out.size() > 8 * 1024 * 1024) break
                }
                inf.end()
                data = out.toByteArray()
            } catch (_: Throwable) { }
        }
        val d = data
        if (d != null && d.size >= 17) {
            try {
                val bits = BitCursor(d, 8 * 8 + 0) // 跳过 8 字节头
                val nbits = bits.read(5)
                val xmin = bits.signed(nbits)
                val xmax = bits.signed(nbits)
                val ymin = bits.signed(nbits)
                val ymax = bits.signed(nbits)
                val w = (xmax - xmin) / 20.0
                val h = (ymax - ymin) / 20.0
                rows.add("舞台尺寸" to String.format("%.0f × %.0f 像素", w, h))
                // 矩形之后按字节对齐，再读帧率与帧数
                val p = (bits.pos + 7) / 8
                if (p + 3 <= d.size) {
                    val fps = le16(d, p) / 256.0
                    val frames = le16(d, p + 2)
                    rows.add("帧率" to String.format("%.2f fps", fps))
                    rows.add("总帧数" to frames.toString())
                }
            } catch (_: Throwable) { }
        } else if (sig == "ZWS") {
            rows.add("说明" to "LZMA 压缩的 SWF，这里只显示外层头")
        }
        val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
        body.append("<p class=\"ph\">SWF 是矢量动画容器，这里是文件头和舞台参数。</p>")
        return save(ctx, f, "swf", body.toString(), null)
    }

    /** SWF 的位读取（先按位读 RECT，再按字节对齐） */
    private class BitCursor(private val b: ByteArray, startBit: Int) {
        var pos = startBit
        fun read(n: Int): Int {
            var v = 0
            var left = n
            while (left > 0) {
                val byteIdx = pos / 8
                if (byteIdx >= b.size) throw IllegalStateException("越界")
                val bitInByte = 7 - (pos % 8)
                val bit = (b[byteIdx].toInt() shr bitInByte) and 1
                v = (v shl 1) or bit
                pos++
                left--
            }
            return v
        }
        fun signed(n: Int): Int {
            if (n == 0) return 0
            val v = read(n)
            val sign = 1 shl (n - 1)
            return if (v and sign != 0) v - (1 shl n) else v
        }
    }

    // ================= SHP =================

    private fun shpPage(ctx: Context, f: File): File {
        RandomAccessFile(f, "r").use { raf ->
            val h = ByteArray(100)
            if (raf.read(h) < 100) return save(ctx, f, "shp", "<p>文件太短，不是 Shapefile。</p>", null)
            val code = be32(h, 0)
            if (code != 9994L) return save(ctx, f, "shp", "<p>不是 ESRI Shapefile（文件码不对）。</p>", null)
            val lenWords = be32(h, 24)
            val ver = le32(h, 28)
            val shape = le32(h, 32)
            fun d(o: Int): Double = java.lang.Double.longBitsToDouble(le64(h, o))
            val rows = ArrayList<Pair<String, String>>()
            rows.add("格式" to "ESRI Shapefile 矢量图层")
            rows.add("版本" to ver.toString())
            rows.add("图形类型" to shapeName(shape.toInt()))
            rows.add("图层范围 X" to String.format("%.4f ~ %.4f", d(36), d(44)))
            rows.add("图层范围 Y" to String.format("%.4f ~ %.4f", d(52), d(60)))
            rows.add("文件长度" to sizeText(lenWords * 2))
            rows.add("文件大小" to sizeText(f.length()))
            rows.add("配套文件" to ".shx 索引 / .dbf 属性表 / .prj 坐标系")
            val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
            body.append("<p class=\"ph\">Shapefile 至少由 .shp / .shx / .dbf 三个文件组成，这里是主文件的头。</p>")
            return save(ctx, f, "shp", body.toString(), null)
        }
    }

    private fun shapeName(t: Int): String = when (t) {
        0 -> "空"
        1 -> "点"
        3 -> "折线"
        5 -> "多边形"
        8 -> "多点"
        11 -> "点Z"
        13 -> "折线Z"
        15 -> "多边形Z"
        18 -> "多点Z"
        21 -> "点M"
        23 -> "折线M"
        25 -> "多边形M"
        28 -> "多点M"
        31 -> "多面体"
        else -> "类型 " + t
    }

    // ================= NPY =================

    private fun npyPage(ctx: Context, f: File): File {
        RandomAccessFile(f, "r").use { raf ->
            val b = ByteArray(12)
            if (raf.read(b) < 12) return save(ctx, f, "npy", "<p>文件太短。</p>", null)
            val magic = String(b, 0, 6, Charsets.ISO_8859_1)
            if (magic != "\u0093NUMPY") return save(ctx, f, "npy", "<p>不是 NumPy 数组文件。</p>", null)
            val major = b[6].toInt() and 0xFF
            // NumPy 2.0 起头部长度就是 4 字节；只有 1.x 用 2 字节
            val headerLen: Long = if (major >= 2) {
                val bb = ByteArray(4); raf.read(bb); le32(bb, 0)
            } else le16(b, 8).toLong()
            if (headerLen !in 1L..(16L * 1024 * 1024)) {
                return save(ctx, f, "npy", "<p>头部长度异常，可能不是有效的 NPY 文件。</p>", null)
            }
            val hb = ByteArray(headerLen.toInt())
            var got = 0
            while (got < hb.size) {
                val r = raf.read(hb, got, hb.size - got)
                if (r <= 0) break
                got += r
            }
            val dict = String(hb, Charsets.ISO_8859_1)
            val descr = Regex("'descr'\\s*:\\s*'([^']+)'").find(dict)?.groupValues?.get(1)
                ?: Regex("\"descr\"\\s*:\\s*\"([^\"]+)\"").find(dict)?.groupValues?.get(1)
            val fortran = dict.contains("'fortran_order': True") || dict.contains("\"fortran_order\": True") ||
                dict.contains("'fortran_order':True") || dict.contains("\"fortran_order\":True")
            val shape = Regex("'shape'\\s*:\\s*\\(([^)]*)\\)").find(dict)?.groupValues?.get(1)
                ?: Regex("\"shape\"\\s*:\\s*\\(([^)]*)\\)").find(dict)?.groupValues?.get(1)
            val rows = ArrayList<Pair<String, String>>()
            rows.add("格式" to "NumPy 数组（.npy）")
            rows.add("版本" to ("$major." + (b[7].toInt() and 0xFF)))
            descr?.let { rows.add("元素类型" to dtypeName(it)) }
            shape?.let {
                val parts = it.split(',').map { p -> p.trim() }.filter { p -> p.isNotEmpty() }
                rows.add("形状" to (parts.joinToString(" × ") + if (parts.isEmpty()) "" else
                    "（共 " + parts.fold(1L) { a, p -> a * (p.toLongOrNull() ?: 1L) } + " 个元素）"))
            }
            rows.add("存储顺序" to if (fortran) "列优先（Fortran）" else "行优先（C）")
            rows.add("头部长度" to (headerLen.toString() + " 字节"))
            rows.add("文件大小" to sizeText(f.length()))
            val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
            body.append("<h4>头部原文</h4><pre>").append(esc(dict.take(2000))).append("</pre>")
            return save(ctx, f, "npy", body.toString(), null)
        }
    }

    private fun dtypeName(d: String): String {
        val base = d.trimStart('<', '>', '|', '=')
        val le = when {
            d.startsWith("<") -> "小端"
            d.startsWith(">") -> "大端"
            else -> ""
        }
        val name = when {
            base.startsWith("f8") -> "float64（双精度）"
            base.startsWith("f4") -> "float32（单精度）"
            base.startsWith("f2") -> "float16（半精度）"
            base.startsWith("i8") -> "int64"
            base.startsWith("i4") -> "int32"
            base.startsWith("i2") -> "int16"
            base.startsWith("i1") -> "int8"
            base.startsWith("u8") -> "uint64"
            base.startsWith("u4") -> "uint32"
            base.startsWith("u2") -> "uint16"
            base.startsWith("u1") -> "uint8"
            base.startsWith("b1") -> "bool"
            base.startsWith("c16") -> "complex128"
            base.startsWith("c8") -> "complex64"
            base.startsWith("U") -> "Unicode 字符串"
            base.startsWith("S") -> "字节串"
            else -> base
        }
        return if (le.isEmpty()) name else "$name · $le"
    }

    // ================= EMF / WMF =================

    private fun metaFilePage(ctx: Context, f: File): File {
        RandomAccessFile(f, "r").use { raf ->
            val b = ByteArray(64)
            val n = raf.read(b)
            val sig4 = String(b, 0, minOf(4, n), Charsets.ISO_8859_1)
            val rows = ArrayList<Pair<String, String>>()
            if (n >= 44 && le32(b, 0) == 1L && String(b, 40, 4, Charsets.ISO_8859_1) == " EMF") {
                rows.add("格式" to "EMF 增强型图元文件（Windows 矢量图）")
                val bounds = ints(b, 8)
                rows.add("绘制范围" to ("(" + bounds[0] + "," + bounds[1] + ") ~ (" + bounds[2] + "," + bounds[3] + ")"))
                val frame = ints(b, 24)
                rows.add("参考框（0.01mm）" to ("(" + frame[0] + "," + frame[1] + ") ~ (" + frame[2] + "," + frame[3] + ")"))
                rows.add("版本" to le32(b, 44).toString())
                if (n >= 60) {
                    rows.add("记录数" to le32(b, 52).toString())
                    rows.add("句柄数" to le16(b, 56).toString())
                }
                rows.add("文件大小" to sizeText(f.length()))
                val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
                body.append("<p class=\"ph\">EMF 存的是矢量绘图指令，这里读文件头。</p>")
                return save(ctx, f, "emf", body.toString(), null)
            }
            if (n >= 6 && le32(b, 0) == 0x9AC6CDD7L) {
                rows.add("格式" to "WMF 图元文件（带可放置头）")
                rows.add("单位/英寸" to le16(b, 14).toString())
                val right = le16(b, 10)
                val bottom = le16(b, 12)
                rows.add("边界" to ("0,0 ~ " + right + "," + bottom))
                rows.add("文件大小" to sizeText(f.length()))
                val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
                return save(ctx, f, "wmf", body.toString(), null)
            }
            if (sig4 == "D7CD" || (n >= 6 && (le16(b, 0) == 1 || le16(b, 0) == 2))) {
                rows.add("格式" to "WMF 图元文件（Windows 矢量图）")
                rows.add("类型" to if (le16(b, 0) == 1) "内存" else "文件")
                rows.add("头长度" to (le16(b, 2) * 2).toString() + " 字节")
                rows.add("版本" to ("0x" + Integer.toHexString(le16(b, 4))))
                if (n >= 18) {
                    rows.add("记录数" to le32(b, 8).toString())
                    rows.add("最大记录" to le32(b, 14).toString())
                }
                rows.add("文件大小" to sizeText(f.length()))
                val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
                return save(ctx, f, "wmf", body.toString(), null)
            }
            return save(ctx, f, "meta", "<p>不是 EMF/WMF 图元文件。</p>", null)
        }
    }

    private fun ints(b: ByteArray, o: Int): IntArray {
        val r = IntArray(4)
        for (i in 0 until 4) r[i] = le32(b, o + i * 4).toInt()
        return r
    }

    // ================= VSDX =================

    private fun vsdxPage(ctx: Context, f: File): File {
        ZipFile(f).use { zf ->
            val names = zf.entries().toList().map { it.name }
            val rows = ArrayList<Pair<String, String>>()
            rows.add("格式" to if (f.name.endsWith(".vsd", true)) "Visio 绘图（旧版 .vsd）" else "Visio 绘图（.vsdx 包）")
            val pages = names.filter { it.startsWith("visio/pages/page") && it.endsWith(".xml") }
            rows.add("页数" to pages.size.toString())
            val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
            if (pages.isNotEmpty()) {
                body.append("<h4>各页形状数</h4><table><tr><th>页</th><th>形状数</th></tr>")
                pages.sorted().take(40).forEach { pg ->
                    val t = try {
                        zf.getInputStream(zf.getEntry(pg)).use { TextRead.prefix(it, 8 * 1024 * 1024) }
                    } catch (_: Throwable) { "" }
                    val shapes = Regex("<Shape\\s").findAll(t).count()
                    body.append("<tr><td>").append(esc(pg.substringAfterLast('/'))).append("</td><td>")
                        .append(shapes).append("</td></tr>")
                }
                body.append("</table>")
            }
            val masters = names.filter { it.startsWith("visio/masters/masters") }.size
            if (masters > 0) body.append("<p class=\"ph\">含 ").append(masters).append(" 个母版文件。</p>")
            body.append("<h4>包内结构</h4><pre>").append(esc(names.take(120).joinToString("\n")))
                .append(if (names.size > 120) "\n… 还有 ${names.size - 120} 个" else "").append("</pre>")
            return save(ctx, f, "vsdx", body.toString(), "VSDX 是 zip 容器，页面是 XML")
        }
    }

    // ================= CHM =================

    private fun chmPage(ctx: Context, f: File): File {
        RandomAccessFile(f, "r").use { raf ->
            val b = ByteArray(96)
            if (raf.read(b) < 96 || String(b, 0, 4, Charsets.ISO_8859_1) != "ITSF") {
                return save(ctx, f, "chm", "<p>不是 CHM 帮助文档。</p>", null)
            }
            val rows = ArrayList<Pair<String, String>>()
            rows.add("格式" to "CHM 帮助文档（已编译 HTML）")
            rows.add("版本" to le32(b, 4).toString())
            rows.add("头长度" to le32(b, 8).toString())
            rows.add("语言" to langName(le32(b, 0x18).toInt()))
            rows.add("节数量" to le32(b, 0x44).toString())
            rows.add("文件大小" to sizeText(f.length()))
            val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
            body.append("<p class=\"ph\">CHM 内部是压缩的 LZX 数据块，这里读 ITSF 头。</p>")
            return save(ctx, f, "chm", body.toString(), null)
        }
    }

    private fun langName(lcid: Int): String = when (lcid and 0xFFFF) {
        0x0804 -> "简体中文"
        0x0404 -> "繁体中文（台湾）"
        0x0C04 -> "繁体中文（香港）"
        0x0409 -> "英语（美国）"
        0x0809 -> "英语（英国）"
        0x0411 -> "日语"
        0x0412 -> "韩语"
        0x0407 -> "德语"
        0x040C -> "法语"
        0x0419 -> "俄语"
        else -> "LCID 0x" + Integer.toHexString(lcid)
    }

    // ================= VHD / VHDX =================

    private fun vhdPage(ctx: Context, f: File): File {
        RandomAccessFile(f, "r").use { raf ->
            val head = ByteArray(8)
            raf.read(head)
            val rows = ArrayList<Pair<String, String>>()
            if (String(head, 0, 8, Charsets.ISO_8859_1) == "vhdxfile") {
                rows.add("格式" to "VHDX 虚拟硬盘（Hyper-V）")
                rows.add("文件大小" to sizeText(f.length()))
                val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
                body.append("<p class=\"ph\">VHDX 的容量写在区域表里，需要解包才能读到；这里先认出格式。</p>")
                return save(ctx, f, "vhd", body.toString(), null)
            }
            if (f.length() >= 512) {
                raf.seek(f.length() - 512)
                val b = ByteArray(512)
                raf.read(b)
                if (String(b, 0, 8, Charsets.ISO_8859_1) == "conectix") {
                    val orig = le64(b, 40)
                    val cur = le64(b, 48)
                    val type = le32(b, 60)
                    rows.add("格式" to "VHD 虚拟硬盘（Virtual PC / Hyper-V）")
                    rows.add("磁盘类型" to when (type.toInt()) {
                        2 -> "固定大小"
                        3 -> "动态扩展"
                        4 -> "差异磁盘"
                        else -> "类型 " + type
                    })
                    rows.add("原始容量" to sizeText(orig))
                    rows.add("当前容量" to sizeText(cur))
                    rows.add("创建工具" to String(b, 28, 4, Charsets.ISO_8859_1))
                    rows.add("文件大小" to sizeText(f.length()))
                    val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
                    body.append("<p class=\"ph\">VHD 的元信息在文件末尾 512 字节的页脚里。</p>")
                    return save(ctx, f, "vhd", body.toString(), null)
                }
            }
            return save(ctx, f, "vhd", "<p>不是 VHD/VHDX 虚拟硬盘。</p>", null)
        }
    }

    // ================= IPYNB =================

    private fun ipynbPage(ctx: Context, f: File): File {
        val text = TextRead.prefix(f, 8 * 1024 * 1024) ?: ""
        val rows = ArrayList<Pair<String, String>>()
        rows.add("格式" to "Jupyter 笔记本（.ipynb）")
        val code = Regex("\"cell_type\"\\s*:\\s*\"code\"").findAll(text).count()
        val md = Regex("\"cell_type\"\\s*:\\s*\"markdown\"").findAll(text).count()
        val raw = Regex("\"cell_type\"\\s*:\\s*\"raw\"").findAll(text).count()
        rows.add("单元格总数" to (code + md + raw).toString())
        rows.add("代码单元格" to code.toString())
        rows.add("说明单元格" to md.toString())
        if (raw > 0) rows.add("原始单元格" to raw.toString())
        Regex("\"kernelspec\"\\s*:\\s*\\{[^}]*\"name\"\\s*:\\s*\"([^\"]+)\"").find(text)
            ?.let { rows.add("内核" to it.groupValues[1]) }
        Regex("\"language_info\"\\s*:\\s*\\{[^}]*\"name\"\\s*:\\s*\"([^\"]+)\"").find(text)
            ?.let { rows.add("语言" to it.groupValues[1]) }
        Regex("\"nbformat\"\\s*:\\s*(\\d+)").find(text)?.let { rows.add("nbformat" to it.groupValues[1]) }
        rows.add("文件大小" to sizeText(f.length()))
        val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
        val heads = Regex("\"# [^\"]{1,80}\"").findAll(text).map { it.value.trim('"') }.take(20).toList()
        if (heads.isNotEmpty()) {
            body.append("<h4>前几个标题</h4><ul>")
            heads.forEach { body.append("<li>").append(esc(it.trim())).append("</li>") }
            body.append("</ul>")
        }
        body.append("<p class=\"ph\">笔记本是 JSON 格式，代码和输出都在里面；这里只做结构统计。</p>")
        return save(ctx, f, "ipynb", body.toString(), null)
    }

    // 只保留真正的文档容器；shp/npy/vhd/emf/swf 等交给图片/视频/镜像分类
    val DOC_EXT = setOf("vsdx", "chm", "ipynb")

    val LABELS: Map<String, String> = mapOf(
        "swf" to "Flash 动画 · SWF", "shp" to "GIS 矢量图层 · SHP",
        "npy" to "NumPy 数组", "emf" to "Windows 矢量图 · EMF",
        "wmf" to "Windows 矢量图 · WMF", "vsdx" to "Visio 绘图 · VSDX",
        "chm" to "帮助文档 · CHM", "vhd" to "虚拟硬盘 · VHD",
        "vhdx" to "虚拟硬盘 · VHDX", "ipynb" to "Jupyter 笔记本"
    )

    fun labelOf(ext: String): String? = LABELS[ext.lowercase()]
}
