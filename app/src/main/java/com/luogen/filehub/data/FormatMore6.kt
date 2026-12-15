package com.luogen.filehub.data

import android.content.Context
import java.io.File
import java.io.RandomAccessFile

/**
 * 第八批：科研 / 医学 / 专业图像 / 音频容器里那些「系统完全打不开、但信息很关键」的格式。
 * 全部按真实文件头解析，认不出来就返回 null，交回后面的通用预览，绝不硬编一段假信息。
 *
 * FITS 天文数据、HDF5、NetCDF、MATLAB MAT、NRRD / NIfTI 医学影像、VTK 网格、
 * JPEG 2000、DSD 音频（DSF / DFF）、MRC 冷冻电镜体数据。
 */
object FormatMore6 {

    val EXT = setOf(
        "fits", "fit", "fts",
        "h5", "hdf5", "he5",
        "nc", "nc4", "cdf",
        "mat",
        "nrrd", "nhdr",
        "nii", "nii1",
        "vtk",
        "jp2", "j2k", "jpf", "jpx",
        "dsf", "dff",
        "mrc", "mrcs", "stk"
    )

    fun supports(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in EXT

    fun page(ctx: Context, f: File): File? = try {
        pageOrNull(ctx, f)
    } catch (_: Throwable) {
        null
    }

    private fun pageOrNull(ctx: Context, f: File): File? {
        val ext = f.name.substringAfterLast('.', "").lowercase()
        RandomAccessFile(f, "r").use { raf ->
            val head = ByteArray(minOf(4096, f.length().toInt()))
            raf.read(head)
            val h = String(head, Charsets.ISO_8859_1)
            return when {
                h.startsWith("SIMPLE  =") || (h.length > 30 && h.substring(0, 6) == "SIMPLE") -> fits(ctx, f, raf)
                h.startsWith("\u0089HDF\r\n\u001a\n") || h.startsWith("\u0089HDF\r\n") || h.startsWith("HDF") -> hdf5(ctx, f, raf)
                h.startsWith("CDF\u0001") || h.startsWith("CDF\u0002") -> netcdf(ctx, f, raf, head)
                h.contains("MATLAB 5.0 MAT-file") || h.contains("MATLAB 7.3 MAT-file") -> mat(ctx, f, raf, h)
                h.startsWith("NRRD000") -> nrrd(ctx, f, h)
                (h.length > 348 && (h.substring(344, 348) == "n+1\u0000" || h.substring(344, 348) == "ni1\u0000")) -> nifti(ctx, f, head)
                h.startsWith("# vtk DataFile") -> vtk(ctx, f, h)
                h.startsWith("\u0000\u0000\u0000\u000cjP  \r\n\u0087\n") || ext in setOf("jp2", "j2k", "jpf", "jpx") -> jp2(ctx, f, raf)
                ext == "dsf" && h.startsWith("DSD ") -> dsf(ctx, f, raf)
                ext == "dff" && h.startsWith("FRM8") -> dff(ctx, f, raf)
                ext in setOf("mrc", "mrcs", "stk") -> mrc(ctx, f, raf, head)
                else -> null
            }
        }
    }

    private fun esc(s: String): String = DocHtml.esc(s)

    private fun save(ctx: Context, f: File, tag: String, body: String, note: String?): File {
        val html = DocHtml.htmlShell(f.name, body, note)
        val dir = File(ctx.cacheDir, "fmt6").apply { mkdirs() }
        val out = File(dir, tag + "_" + f.name.hashCode() + "_" + f.length() + ".html")
        out.writeText(html)
        return out
    }

    private fun kv(rows: List<Pair<String, String>>): String {
        val sb = StringBuilder("<table>")
        rows.forEach { (k, v) -> sb.append("<tr><th>").append(esc(k)).append("</th><td>").append(esc(v)).append("</td></tr>") }
        return sb.append("</table>").toString()
    }

    private fun sizeText(n: Long): String = when {
        n < 1024 -> "$n B"
        n < 1024 * 1024 -> String.format("%.1f KB", n / 1024.0)
        n < 1024L * 1024 * 1024 -> String.format("%.1f MB", n / (1024.0 * 1024))
        else -> String.format("%.2f GB", n / (1024.0 * 1024 * 1024))
    }

    // ================= FITS 天文数据 =================

    private fun fits(ctx: Context, f: File, raf: RandomAccessFile): File {
        val cards = ArrayList<String>()
        var pos = 0L
        while (cards.size < 90 && pos + 80 <= f.length()) {
            raf.seek(pos)
            val b = ByteArray(80)
            raf.readFully(b)
            val card = String(b, Charsets.ISO_8859_1)
            if (card.startsWith("END     ")) break
            cards.add(card)
            pos += 80
        }
        val rows = ArrayList<Pair<String, String>>()
        var bitpix = ""
        var naxis = 0
        var naxis1 = 0L
        var naxis2 = 0L
        var naxis3 = 0L
        var exts = 0
        for (c in cards) {
            if (c.startsWith("HDUNAME") || c.startsWith("EXTNAME")) exts++
            val key = c.take(8).trim()
            val raw = (if (c.length > 10) c.substring(10) else "").substringBefore('/').trim()
            when (key) {
                "SIMPLE" -> rows.add("主数据单元" to (if (raw == "T") "标准 FITS" else "非标准"))
                "BITPIX" -> bitpix = raw
                "NAXIS" -> naxis = raw.toIntOrNull() ?: 0
                "NAXIS1" -> naxis1 = raw.toLongOrNull() ?: 0
                "NAXIS2" -> naxis2 = raw.toLongOrNull() ?: 0
                "NAXIS3" -> naxis3 = raw.toLongOrNull() ?: 0
                "OBJECT" -> if (raw.isNotBlank()) rows.add("观测目标" to raw)
                "TELESCOP" -> if (raw.isNotBlank()) rows.add("望远镜" to raw)
                "INSTRUME" -> if (raw.isNotBlank()) rows.add("仪器" to raw)
                "DATE-OBS" -> if (raw.isNotBlank()) rows.add("观测时间" to raw)
                "BSCALE" -> if (raw.isNotBlank()) rows.add("数据缩放 BSCALE" to raw)
                "BZERO" -> if (raw.isNotBlank()) rows.add("数据偏移 BZERO" to raw)
                "EXPTIME" -> if (raw.isNotBlank()) rows.add("曝光" to (raw + " 秒"))
            }
        }
        rows.add(0, "格式" to "FITS 天文数据")
        if (bitpix.isNotBlank()) rows.add("位深" to (bitpix + " bit/像素"))
        if (naxis > 0 && naxis1 > 0) {
            val dims = buildString {
                append(naxis1)
                if (naxis2 > 0) append(" × ").append(naxis2)
                if (naxis3 > 0) append(" × ").append(naxis3)
            }
            rows.add("数据尺寸" to (dims + "（" + naxis + " 维）"))
        }
        if (exts > 0) rows.add("扩展单元" to "$exts 个")
        rows.add("文件大小" to sizeText(f.length()))
        val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
        if (cards.isNotEmpty()) {
            body.append("<h4>头部卡片</h4><pre>")
            cards.take(40).forEach { body.append(esc(it.trimEnd())).append('\n') }
            body.append("</pre>")
        }
        body.append("<p class=\"ph\">FITS 是天文观测的标准容器，头部 80 字节一张卡片。</p>")
        return save(ctx, f, "fits", body.toString(), null)
    }

    // ================= HDF5 =================

    private fun hdf5(ctx: Context, f: File, raf: RandomAccessFile): File {
        var base = 0L
        raf.seek(0)
        val sig = ByteArray(8)
        raf.read(sig)
        val ok = sig[0] == 0x89.toByte() && String(sig, 1, 3, Charsets.ISO_8859_1) == "HDF"
        if (!ok) {
            // 老格式允许 512/1024/2048… 的用户块，签名往后挪
            var off = 512L
            var found = false
            while (off < f.length() && off <= 1L shl 20) {
                raf.seek(off)
                val b = ByteArray(8)
                if (raf.read(b) < 8) break
                if (b[0] == 0x89.toByte() && String(b, 1, 3, Charsets.ISO_8859_1) == "HDF") {
                    found = true; base = off; break
                }
                off *= 2
            }
            if (!found) return save(ctx, f, "hdf5", "<p>不是 HDF5 文件。</p>", null)
        }
        raf.seek(base + 8)
        val sb = ByteArray(64)
        raf.read(sb)
        val sbVer = sb[0].toInt() and 0xFF
        val offSize = sb[1].toInt() and 0xFF
        val lenSize = sb[2].toInt() and 0xFF
        val leaf = sb[4].toInt() and 0xFF
        val rootAddr = sb[5].toInt() and 0xFF
        val rows = ArrayList<Pair<String, String>>()
        rows.add("格式" to "HDF5 科学数据容器")
        rows.add("超级块版本" to ("v" + sbVer))
        rows.add("地址字节数" to ("$offSize 字节"))
        rows.add("长度字节数" to ("$lenSize 字节"))
        if (base > 0) rows.add("用户块大小" to (base.toString() + " 字节"))
        else rows.add("用户块大小" to "无")
        if (sbVer <= 2) {
            if (leaf >= 0) rows.add("组叶节点数" to leaf.toString())
            if (rootAddr > 0) rows.add("根组地址" to ("0x" + Integer.toHexString(rootAddr)))
        }
        // 数一下常见对象头签名，给出「里面有多少个数据集/组」的直观量
        val counts = countSignatures(f)
        if (counts.isNotEmpty()) {
            counts.forEach { (k, v) -> rows.add(k to (v.toString() + " 个")) }
        }
        rows.add("文件大小" to sizeText(f.length()))
        val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
        body.append("<p class=\"ph\">HDF5 是科学计算常用容器：里面是一棵数据集/组的树。这里读超级块和对象头统计。</p>")
        return save(ctx, f, "hdf5", body.toString(), null)
    }

    private fun countSignatures(f: File): Map<String, Int> {
        val map = HashMap<String, Int>()
        try {
            val max = minOf(f.length(), 8L * 1024 * 1024)
            RandomAccessFile(f, "r").use { raf ->
                val b = ByteArray(max.toInt())
                raf.read(b)
                var i = 0
                while (i + 4 <= b.size) {
                    val s = String(b, i, 4, Charsets.ISO_8859_1)
                    if (s == "OHDR") {
                        map["对象头（数据集/组）"] = (map["对象头（数据集/组）"] ?: 0) + 1
                    } else if (s == "GCOL") {
                        map["组的链接表"] = (map["组的链接表"] ?: 0) + 1
                    }
                    i++
                }
            }
        } catch (_: Throwable) { }
        return map
    }

    // ================= NetCDF =================

    private fun netcdf(ctx: Context, f: File, raf: RandomAccessFile, head: ByteArray): File? {
        val magic = head[3].toInt() and 0xFF
        if (magic != 1 && magic != 2) {
            // NetCDF-4 本质是 HDF5
            return hdf5(ctx, f, raf)
        }
        raf.seek(0)
        val b = ByteArray(128)
        raf.read(b)
        val rows = ArrayList<Pair<String, String>>()
        rows.add("格式" to (if (magic == 1) "NetCDF 经典格式（32 位偏移）" else "NetCDF 64 位偏移格式"))
        // 记录数、维度数、全局属性数、变量数
        fun readU32(o: Int): Long {
            var v = 0L
            for (i in 0 until 4) v = (v shl 8) or (b[o + i].toLong() and 0xFF)  // 大端
            return v
        }
        val numrecs = readU32(4)
        val dims = readU32(8)
        val gatts = readU32(12)
        val vars = readU32(16)
        rows.add("记录数" to (if (numrecs == 0L) "0（无记录变量）" else numrecs.toString()))
        rows.add("维度" to dims.toString())
        rows.add("变量" to vars.toString())
        rows.add("全局属性" to gatts.toString())
        // 维度名与长度：从 20 字节开始顺序读
        var off = 20
        val dimList = ArrayList<String>()
        var i = 0
        while (i < dims && off + 8 <= b.size) {
            val nameLen = readU32(off).toInt()
            if (nameLen < 0 || nameLen > 2000 || off + 4 + nameLen + 4 > b.size) break
            val name = String(b, off + 4, nameLen, Charsets.ISO_8859_1)
            val len = readU32(off + 4 + nameLen)
            dimList.add(name + " = " + len)
            off += 4 + nameLen + 4
            i++
        }
        if (dimList.isNotEmpty()) rows.add("维度定义" to dimList.joinToString("，"))
        rows.add("文件大小" to sizeText(f.length()))
        val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
        body.append("<p class=\"ph\">NetCDF 常用于气象、海洋数据，结构是「维度 + 变量 + 属性」。</p>")
        return save(ctx, f, "netcdf", body.toString(), null)
    }

    // ================= MATLAB MAT =================

    private fun mat(ctx: Context, f: File, raf: RandomAccessFile, head: String): File {
        val rows = ArrayList<Pair<String, String>>()
        val is73 = head.contains("7.3")
        rows.add("格式" to (if (is73) "MATLAB 7.3（HDF5 底层）" else "MATLAB 5 数据文件"))
        val le = head.length > 128 && head.substring(126, 128) == "IM"
        rows.add("字节序" to (if (le) "小端" else "大端"))
        val ver = head.substring(124, 126)
        rows.add("版本" to ver)
        val names = ArrayList<String>()
        if (!is73) {
            var pos = 128L
            try {
                var guard = 0
                while (guard < 400 && pos + 8 <= f.length()) {
                    raf.seek(pos)
                    val type = readLe32(raf)
                    val bytes = readLe32(raf)
                    if (bytes <= 0 || pos + 8 + bytes > f.length()) break
                    if (type == 14L) {  // miMATRIX
                        var inner = pos + 8
                        // 数组标志（类型 6，长度 8）
                        val flagsType = peekLe32(raf, inner)
                        if (flagsType == 6L) {
                            inner += 8 + 8
                            // 维度（类型 5）：tag 头 8 字节，长度在 tag+4，数据在 tag+8；
                            // 以前把长度当成数据首 4 字节，变量名整体错位 4 字节
                            val dimType = peekLe32(raf, inner)
                            if (dimType == 5L) {
                                val dimBytes = peekLe32(raf, inner + 4)
                                inner += 8 + dimBytes
                                inner = (inner + 7L) and -8L
                                // 名字（类型 1，小数据元素）
                                val nameType = peekLe32(raf, inner)
                                if (nameType == 1L) {
                                    val nameBytes = peekLe32(raf, inner + 4)
                                    if (nameBytes in 1..512) {
                                        val nb = ByteArray(nameBytes.toInt())
                                        raf.seek(inner + 8)
                                        raf.read(nb)
                                        val nm = String(nb, Charsets.ISO_8859_1)
                                        if (nm.isNotBlank()) names.add(nm)
                                    }
                                }
                            }
                        }
                    }
                    pos += 8 + bytes + ((8 - bytes % 8) % 8)
                    guard++
                }
            } catch (_: Throwable) { }
        }
        if (names.isNotEmpty()) rows.add("变量（${names.size}）" to names.take(40).joinToString("，"))
        else if (!is73) rows.add("变量" to "未能从文件头列出（压缩或特殊存储）")
        rows.add("文件大小" to sizeText(f.length()))
        val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
        body.append("<p class=\"ph\">MAT 里存的是 MATLAB 的变量矩阵。7.3 版其实是 HDF5，可以按 HDF5 继续看。</p>")
        return save(ctx, f, "mat", body.toString(), null)
    }

    private fun readLe32(raf: RandomAccessFile): Long {
        val b = ByteArray(4)
        raf.readFully(b)
        return (b[0].toLong() and 0xFF) or ((b[1].toLong() and 0xFF) shl 8) or
            ((b[2].toLong() and 0xFF) shl 16) or ((b[3].toLong() and 0xFF) shl 24)
    }

    private fun peekLe32(raf: RandomAccessFile, at: Long): Long {
        val save = raf.filePointer
        raf.seek(at)
        val v = readLe32(raf)
        raf.seek(save)
        return v
    }

    // ================= NRRD =================

    private fun nrrd(ctx: Context, f: File, head: String): File? {
        val lines = head.lineSequence().take(40).toList()
        val rows = ArrayList<Pair<String, String>>()
        rows.add("格式" to "NRRD 医学/科学影像")
        lines.forEach { line ->
            val k = line.substringBefore(':').trim()
            val v = line.substringAfter(':', "").trim()
            when (k.lowercase()) {
                "type" -> if (v.isNotBlank()) rows.add("数据类型" to v)
                "dimension" -> if (v.isNotBlank()) rows.add("维数" to v)
                "sizes" -> if (v.isNotBlank()) rows.add("各维长度" to v)
                "space" -> if (v.isNotBlank()) rows.add("空间坐标系" to v)
                "space directions" -> if (v.isNotBlank()) rows.add("方向/体素间距" to v)
                "content" -> if (v.isNotBlank()) rows.add("内容说明" to v)
                "encoding" -> if (v.isNotBlank()) rows.add("编码" to v)
            }
        }
        rows.add("文件大小" to sizeText(f.length()))
        val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
        body.append("<p class=\"ph\">NRRD 是 3D 影像（CT/MRI）常用的裸数据容器，头是纯文本。</p>")
        return save(ctx, f, "nrrd", body.toString(), null)
    }

    // ================= NIfTI =================

    private fun nifti(ctx: Context, f: File, head: ByteArray): File {
        val rows = ArrayList<Pair<String, String>>()
        rows.add("格式" to "NIfTI 神经影像")
        val le = true // NIfTI 头默认小端；这里按小端读，读数异常会留空
        fun i16(o: Int): Int = ((head[o].toInt() and 0xFF) or ((head[o + 1].toInt() and 0xFF) shl 8))
        fun i32(o: Int): Int {
            var v = 0
            for (i in 3 downTo 0) v = (v shl 8) or (head[o + i].toInt() and 0xFF)
            return v
        }
        val dims = i16(40)
        val dx = i16(42); val dy = i16(44); val dz = i16(46)
        if (dims in 1..7) rows.add("维数" to dims.toString())
        if (dx > 0) rows.add("尺寸" to (dx.toString() + " × " + dy + " × " + dz))
        val dtype = i16(70)
        rows.add("数据类型" to when (dtype) {
            2 -> "uint8"; 4 -> "int16"; 8 -> "int32"; 16 -> "float32"; 64 -> "float64"; 256 -> "int8"
            512 -> "uint16"; 768 -> "uint32"; 1024 -> "int64"; 1280 -> "uint64"
            else -> "代码 $dtype"
        })
        val pix = Float.fromBits(i32(80))
        if (pix > 0f && !pix.isInfinite()) rows.add("体素间距 X" to String.format("%.3f mm", pix))
        rows.add("文件大小" to sizeText(f.length()))
        val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
        body.append("<p class=\"ph\">NIfTI 是 fMRI / CT 的标准格式。</p>")
        return save(ctx, f, "nifti", body.toString(), null)
    }

    // ================= VTK =================

    private fun vtk(ctx: Context, f: File, head: String): File? {
        val lines = head.lineSequence().take(12).toList()
        if (lines.size < 3) return null
        val rows = ArrayList<Pair<String, String>>()
        rows.add("格式" to "VTK 网格 / 体数据（图可视化）")
        lines.getOrNull(0)?.let { rows.add("版本行" to it.trim()) }
        lines.getOrNull(1)?.let { if (it.isNotBlank()) rows.add("标题" to it.trim()) }
        lines.getOrNull(2)?.let { rows.add("编码" to it.trim()) }
        lines.getOrNull(3)?.let { rows.add("数据集类型" to it.trim()) }
        val pts = Regex("POINTS\\s+([0-9]+)").find(head)
        pts?.let { rows.add("点数量" to it.groupValues[1]) }
        val cells = Regex("CELLS\\s+([0-9]+)").find(head)
        cells?.let { rows.add("单元数量" to it.groupValues[1]) }
        val polys = Regex("POLYGONS\\s+([0-9]+)").find(head)
        polys?.let { rows.add("面数量" to it.groupValues[1]) }
        rows.add("文件大小" to sizeText(f.length()))
        val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
        body.append("<p class=\"ph\">VTK 是 ParaView 常用的网格格式。</p>")
        return save(ctx, f, "vtk", body.toString(), null)
    }

    // ================= JPEG 2000 =================

    private fun jp2(ctx: Context, f: File, raf: RandomAccessFile): File? {
        raf.seek(0)
        val sig = ByteArray(12)
        raf.read(sig)
        val isJp2 = sig[4].toInt() == 'j'.code && sig[5].toInt() == 'P'.code
        val rows = ArrayList<Pair<String, String>>()
        rows.add("格式" to (if (isJp2) "JPEG 2000（JP2 容器）" else "JPEG 2000 码流"))
        var brand = ""
        var w = 0L
        var h = 0L
        var comps = 0
        var bpc = 0
        if (isJp2) {
            var pos = 0L
            var guard = 0
            while (guard < 60 && pos + 8 <= f.length()) {
                raf.seek(pos)
                val len = readBe32(raf)
                val type = String(raf.let { val b = ByteArray(4); it.read(b); b }, Charsets.ISO_8859_1)
                if (len == 1L) break  // 64 位长度，跳过不处理
                val end = if (len == 0L) f.length() else pos + len
                when (type) {
                    "ftyp" -> {
                        val b = ByteArray(4)
                        raf.seek(pos + 8)
                        raf.read(b)
                        brand = String(b, Charsets.ISO_8859_1)
                    }
                    "jp2h" -> {
                        // 里面是 ihdr（高度、宽度、通道数、位深）
                        raf.seek(pos + 8)
                        val b = ByteArray(45)
                        if (raf.read(b) >= 45) {
                            h = be32(b, 8)
                            w = be32(b, 12)
                            comps = be16(b, 16)
                            bpc = b[18].toInt() and 0xFF
                        }
                    }
                }
                if (end <= pos) break
                pos = end
                guard++
            }
        }
        if (brand.isNotBlank()) rows.add("品牌" to brand.trim())
        if (w > 0) rows.add("尺寸" to (w.toString() + " × " + h))
        if (comps > 0) rows.add("通道数" to comps.toString())
        if (bpc > 0) rows.add("位深" to "$bpc bit/通道")
        rows.add("文件大小" to sizeText(f.length()))
        val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
        body.append("<p class=\"ph\">JPEG 2000 用在小波压缩的专业图像/医学影像里。</p>")
        return save(ctx, f, "jp2", body.toString(), null)
    }

    private fun readBe32(raf: RandomAccessFile): Long {
        val b = ByteArray(4)
        raf.readFully(b)
        return be32(b, 0)
    }

    private fun be32(b: ByteArray, o: Int): Long {
        var v = 0L
        for (i in 0 until 4) v = (v shl 8) or (b[o + i].toLong() and 0xFF)
        return v
    }

    private fun be16(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)

    // ================= DSF / DFF（DSD 音频） =================

    private fun dsf(ctx: Context, f: File, raf: RandomAccessFile): File {
        raf.seek(0)
        val b = ByteArray(92)
        raf.read(b)
        val rows = ArrayList<Pair<String, String>>()
        rows.add("格式" to "DSD 音频（DSF 容器）")
        if (b.size >= 28) {
            rows.add("DSD 块大小" to sizeText(le64(b, 4)))
            rows.add("文件声明大小" to sizeText(le64(b, 12)))
        }
        // fmt 块从 28 开始
        if (b.size >= 80) {
            val fmtId = ascii(b, 28, 4)
            if (fmtId == "fmt ") {
                val ver = le32(b, 36)
                val fmtCode = le32(b, 40)
                val chType = le32(b, 44)
                val channels = le32(b, 48)
                val sampleRate = le32(b, 52)
                val bits = le32(b, 56)
                val samples = le64(b, 60)
                rows.add("格式版本" to ver.toString())
                rows.add("编码" to when (fmtCode) {
                    0L -> "DSD 原始（未压缩）"
                    1L -> "DST 无损压缩"
                    else -> "编码 $fmtCode"
                })
                rows.add("通道类型" to when (chType) {
                    1L -> "单声道"; 2L -> "立体声"; 3L -> "3 声道"; 4L -> "4 声道"; 5L -> "5 声道"; 6L -> "6 声道"
                    7L -> "7 声道"; 8L -> "8 声道"
                    else -> "类型 $chType"
                })
                if (channels > 0) rows.add("声道数" to channels.toString())
                if (sampleRate > 0) rows.add("采样率" to ("%,d Hz".format(sampleRate)))
                if (bits > 0) rows.add("位深" to ("$bits bit"))
                if (samples > 0) {
                    rows.add("采样点" to "%,d".format(samples))
                    if (sampleRate > 0) {
                        val sec = samples.toDouble() / sampleRate
                        rows.add("时长" to String.format("%d:%02d.%02d", (sec / 60).toInt(), (sec % 60).toInt(), ((sec * 100) % 100).toInt()))
                    }
                }
            }
        }
        rows.add("文件大小" to sizeText(f.length()))
        val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
        body.append("<p class=\"ph\">DSF 是索尼 DSD 音频的容器（1 bit 超高采样），普通播放器多数放不了，这里读的是声学参数。</p>")
        return save(ctx, f, "dsf", body.toString(), null)
    }

    private fun dff(ctx: Context, f: File, raf: RandomAccessFile): File {
        raf.seek(0)
        val b = ByteArray(256)
        raf.read(b)
        val rows = ArrayList<Pair<String, String>>()
        rows.add("格式" to "DSD 音频（DFF / DSDIFF 容器）")
        if (b.size >= 16) rows.add("块类型" to ascii(b, 12, 4))
        var pos = 16
        var guard = 0
        while (guard < 8 && pos + 12 <= b.size) {
            val id = ascii(b, pos, 4)
            val len = be64(b, pos + 4)
            if (id == "PROP") {
                val sub = ascii(b, pos + 12, 4)
                if (sub == "SND ") {
                    var p = pos + 16
                    var g2 = 0
                    while (g2 < 6 && p + 12 <= b.size) {
                        val sid = ascii(b, p, 4)
                        val slen = be64(b, p + 4)
                        when (sid) {
                            "FS  " -> if (slen >= 4) rows.add("采样率" to ("%,d Hz".format(be32(b, p + 12))))
                            "CHNL" -> if (slen >= 2) {
                                val n = be16(b, p + 12)
                                if (n > 0) rows.add("声道数" to n.toString())
                            }
                            "CMPD" -> if (slen >= 4) {
                                val code = ascii(b, p + 12, 4)
                                rows.add("压缩" to if (code == "DSD ") "DSD 原始（未压缩）" else code)
                            }
                        }
                        if (slen <= 0) break
                        p += 12 + slen.toInt()
                        g2++
                    }
                }
            }
            if (len <= 0) break
            pos += 12 + len.toInt()
            guard++
        }
        rows.add("文件大小" to sizeText(f.length()))
        val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
        body.append("<p class=\"ph\">DFF 是飞利浦系 DSD 容器（DSDIFF 结构）。</p>")
        return save(ctx, f, "dff", body.toString(), null)
    }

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

    private fun be64(b: ByteArray, o: Int): Long {
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (b[o + i].toLong() and 0xFF)
        return v
    }

    private fun ascii(b: ByteArray, o: Int, n: Int): String =
        if (o + n <= b.size) String(b, o, n, Charsets.ISO_8859_1) else ""

    // ================= MRC 冷冻电镜体数据 =================

    private fun mrc(ctx: Context, f: File, raf: RandomAccessFile, head: ByteArray): File? {
        if (head.size < 64) return null
        fun i32(o: Int): Int {
            var v = 0
            for (i in 3 downTo 0) v = (v shl 8) or (head[o + i].toInt() and 0xFF)
            return v
        }
        val nx = i32(0); val ny = i32(4); val nz = i32(8)
        val mode = i32(12)
        if (nx <= 0 || ny <= 0 || nz <= 0 || nx > 200000 || ny > 200000 || nz > 200000) return null
        val rows = ArrayList<Pair<String, String>>()
        rows.add("格式" to "MRC 冷冻电镜 / 电子显微体数据")
        rows.add("尺寸" to "$nx × $ny × $nz（体素）")
        rows.add("数据模式" to when (mode) {
            0 -> "int8"; 1 -> "int16"; 2 -> "float32"; 3 -> "复数 int16"; 4 -> "复数 float32"; 6 -> "uint16"
            else -> "模式 $mode"
        })
        rows.add("文件大小" to sizeText(f.length()))
        val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
        body.append("<p class=\"ph\">MRC 是冷冻电镜三维重建的标准容器。</p>")
        return save(ctx, f, "mrc", body.toString(), null)
    }

    val LABELS: Map<String, String> = mapOf(
        "fits" to "天文数据 · FITS", "fit" to "天文数据 · FITS", "fts" to "天文数据 · FITS",
        "h5" to "科学数据 · HDF5", "hdf5" to "科学数据 · HDF5", "he5" to "科学数据 · HDF5",
        "nc" to "气象数据 · NetCDF", "nc4" to "气象数据 · NetCDF4", "cdf" to "科学数据 · CDF",
        "mat" to "科学数据 · MATLAB MAT",
        "nrrd" to "医学影像 · NRRD", "nhdr" to "医学影像 · NRRD 头",
        "nii" to "神经影像 · NIfTI",
        "vtk" to "网格数据 · VTK",
        "jp2" to "专业图像 · JPEG 2000", "j2k" to "专业图像 · JPEG 2000", "jpf" to "专业图像 · JPEG 2000", "jpx" to "专业图像 · JPEG 2000",
        "dsf" to "DSD 音频 · DSF", "dff" to "DSD 音频 · DFF",
        "mrc" to "电镜数据 · MRC", "mrcs" to "电镜数据 · MRC 栈", "stk" to "电镜数据 · MRC 栈"
    )

    fun labelOf(ext: String): String? = LABELS[ext.lowercase()]
}
