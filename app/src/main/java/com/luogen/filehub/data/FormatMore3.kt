package com.luogen.filehub.data

import android.content.Context
import java.io.File
import java.io.RandomAccessFile

/**
 * 第五批预览引擎
 *  - KTX / KTX2：游戏/引擎里用的纹理容器
 *  - PCAP / PCAPNG：抓包文件，列出前几个包和时间、协议
 *  - PYC：Python 编译缓存，读魔数和源文件大小
 *  - QCOW2 / VMDK：虚拟机磁盘
 *  - LAS：激光点云
 */
object FormatMore3 {

    val EXT = setOf("ktx", "ktx2", "pcap", "cap", "pcapng", "pyc", "pyo", "qcow2", "vmdk", "las")

    fun supports(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in EXT

    fun page(ctx: Context, f: File): File? = try {
        when (f.name.substringAfterLast('.', "").lowercase()) {
            "ktx", "ktx2" -> ktxPage(ctx, f)
            "pcap", "cap" -> pcapPage(ctx, f)
            "pcapng" -> pcapngPage(ctx, f)
            "pyc", "pyo" -> pycPage(ctx, f)
            "qcow2" -> qcow2Page(ctx, f)
            "vmdk" -> vmdkPage(ctx, f)
            "las" -> lasPage(ctx, f)
            else -> null
        }
    } catch (_: Throwable) {
        null
    }

    private fun esc(s: String): String = DocHtml.esc(s)

    private fun save(ctx: Context, f: File, tag: String, body: String, note: String?): File {
        val html = DocHtml.htmlShell(f.name, body, note)
        val dir = File(ctx.cacheDir, "fmt3").apply { mkdirs() }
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

    private fun le32(b: ByteArray, o: Int): Long {
        var v = 0L
        for (i in 3 downTo 0) v = (v shl 8) or (b[o + i].toLong() and 0xFF)
        return v
    }

    private fun be32(b: ByteArray, o: Int): Long {
        var v = 0L
        for (i in 0 until 4) v = (v shl 8) or (b[o + i].toLong() and 0xFF)
        return v
    }

    private fun be64(b: ByteArray, o: Int): Long {
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (b[o + i].toLong() and 0xFF)
        return v
    }

    private fun le64(b: ByteArray, o: Int): Long {
        var v = 0L
        for (i in 7 downTo 0) v = (v shl 8) or (b[o + i].toLong() and 0xFF)
        return v
    }

    // ================= KTX =================

    private fun ktxPage(ctx: Context, f: File): File {
        val b = ByteArray(80).let {
            RandomAccessFile(f, "r").use { raf -> raf.read(it) }
            it
        }
        val id = String(b, 0, minOf(12, b.size), Charsets.ISO_8859_1)
        val rows = ArrayList<Pair<String, String>>()
        if (id.startsWith("\u00ABKTX 11")) {
            val le = le32(b, 12) == 0x04030201L
            fun u32(o: Int) = if (le) le32(b, o) else be32(b, o)
            rows.add("格式" to "KTX 纹理（OpenGL 用）")
            rows.add("字节序" to if (le) "小端" else "大端")
            val w = u32(36)
            val h = u32(40)
            val d = u32(44)
            val faces = u32(52)
            val levels = u32(56)
            rows.add("尺寸" to (w.toString() + " × " + h + if (d > 0) " × " + d else ""))
            rows.add("mipmap 层数" to levels.toString())
            if (faces > 0) rows.add("面数" to faces.toString())
            val glType = u32(16)
            val glFormat = u32(24)
            rows.add("像素类型" to glTypeName(glType))
            rows.add("像素格式" to glFormatName(glFormat))
        } else if (id.startsWith("\u00ABKTX 20")) {
            rows.add("格式" to "KTX2 纹理（Vulkan 用）")
            // KTX2 强制小端
            val vk = le32(b, 12)
            val w = le32(b, 20)
            val h = le32(b, 24)
            val d = le32(b, 28)
            val layers = le32(b, 32)
            val faces = le32(b, 36)
            val levels = le32(b, 40)
            val sc = le32(b, 44)
            rows.add("尺寸" to (w.toString() + " × " + h + if (d > 0) " × " + d else ""))
            rows.add("Vulkan 格式" to vk.toString())
            rows.add("层级 / 面 / 层" to (levels.toString() + " / " + faces + " / " + layers))
            rows.add("超压缩" to when (sc.toInt()) {
                0 -> "无"
                1 -> "BasisLZ"
                2 -> "zstd"
                3 -> "zlib"
                else -> "方式 " + sc
            })
        } else {
            return save(ctx, f, "ktx", "<p>不是 KTX/KTX2 纹理文件。</p>", null)
        }
        rows.add("文件大小" to sizeText(f.length()))
        val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
        body.append("<p class=\"ph\">纹理内容是压缩过的像素块，这里读的是容器头里的规格信息。</p>")
        return save(ctx, f, "ktx", body.toString(), null)
    }

    private fun glTypeName(t: Long): String = when (t.toInt()) {
        0x1401 -> "无符号字节"
        0x1403 -> "无符号短整型"
        0x1405 -> "无符号整型"
        0x1406 -> "浮点"
        0x140B -> "半精度浮点"
        else -> "0x" + java.lang.Long.toHexString(t)
    }

    private fun glFormatName(t: Long): String = when (t.toInt()) {
        0x1903 -> "RED"
        0x8227 -> "RG"
        0x1907 -> "RGB"
        0x1908 -> "RGBA"
        0x1909 -> "LUMINANCE"
        0x190A -> "LUMINANCE_ALPHA"
        else -> "0x" + java.lang.Long.toHexString(t)
    }

    // ================= PCAP =================

    private fun pcapPage(ctx: Context, f: File): File {
        RandomAccessFile(f, "r").use { raf ->
            val h = ByteArray(24)
            if (raf.read(h) < 24) return save(ctx, f, "pcap", "<p>文件太短，不是抓包文件。</p>", null)
            val m0 = h[0].toInt() and 0xFF
            val m1 = h[1].toInt() and 0xFF
            val m2 = h[2].toInt() and 0xFF
            val m3 = h[3].toInt() and 0xFF
            val isLe = (m0 == 0xD4 && m1 == 0xC3 && m2 == 0xB2 && m3 == 0xA1) ||
                (m0 == 0x4D && m1 == 0x3C && m2 == 0xB2 && m3 == 0xA1)
            val isBe = (m0 == 0xA1 && m1 == 0xB2 && m2 == 0xC3 && m3 == 0xD4) ||
                (m0 == 0xA1 && m1 == 0xB2 && m2 == 0x3C && m3 == 0x4D)
            val nano = (m0 == 0x4D) || (m0 == 0xA1 && m1 == 0xB2 && m2 == 0x3C)
            if (!isLe && !isBe) {
                return save(ctx, f, "pcap", "<p>不是标准 pcap 抓包文件（魔数不对）。</p>", null)
            }
            val le = isLe
            fun u16(o: Int): Long = if (le) ((h[o].toLong() and 0xFF) or ((h[o + 1].toLong() and 0xFF) shl 8))
            else (((h[o].toLong() and 0xFF) shl 8) or (h[o + 1].toLong() and 0xFF))
            fun u32(o: Int): Long = if (le) le32(h, o) else be32(h, o)
            val vmaj = u16(4)
            val vmin = u16(6)
            val snaplen = u32(16)
            val link = u32(20)
            val rows = ArrayList<Pair<String, String>>()
            rows.add("格式" to "pcap 抓包文件（Wireshark / tcpdump）")
            rows.add("版本" to (vmaj.toString() + "." + vmin))
            rows.add("时间精度" to if (nano) "纳秒" else "微秒")
            rows.add("抓包长度上限" to snaplen.toString())
            rows.add("链路类型" to linkType(link))
            rows.add("文件大小" to sizeText(f.length()))

            val pkts = ArrayList<Triple<Double, Long, String>>()
            var count = 0L
            var total = 0L
            val ph = ByteArray(16)
            var offset = 24L
            while (offset + 16 <= f.length() && count < 5000) {
                raf.seek(offset)
                if (raf.read(ph) < 16) break
                val sec = if (le) le32(ph, 0) else be32(ph, 0)
                val frac = if (le) le32(ph, 4) else be32(ph, 4)
                val incl = if (le) le32(ph, 8) else be32(ph, 8)
                val orig = if (le) le32(ph, 12) else be32(ph, 12)
                total += incl
                if (pkts.size < 30) {
                    val data = ByteArray(minOf(incl, 512L).toInt().coerceAtLeast(0))
                    if (data.isNotEmpty()) raf.read(data)
                    val ts = sec.toDouble() + if (nano) frac / 1e9 else frac / 1e6
                    pkts.add(Triple(ts, orig, protoOf(data, link)))
                }
                offset += 16 + incl
                count++
            }
            rows.add("包数量（统计到前 5000 个）" to count.toString())
            rows.add("数据总量" to sizeText(total))
            val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
            if (pkts.isNotEmpty()) {
                body.append("<h4>前 ").append(pkts.size).append(" 个包</h4><table><tr><th>时间</th><th>长度</th><th>协议</th></tr>")
                val base = pkts[0].first
                pkts.forEach { (ts, len, proto) ->
                    val rel = ts - base
                    body.append("<tr><td>+").append(String.format("%.3f s", rel)).append("</td><td>")
                        .append(len).append(" 字节</td><td>").append(esc(proto)).append("</td></tr>")
                }
                body.append("</table>")
            }
            return save(ctx, f, "pcap", body.toString(), "只读包头，不解密流量内容")
        }
    }

    private fun linkType(v: Long): String = when (v.toInt()) {
        0 -> "BSD loopback"
        1 -> "以太网"
        101 -> "原始 IP"
        105 -> "IEEE 802.11"
        113 -> "Linux 抓包（SLL）"
        276 -> "Linux 抓包（SLL2）"
        else -> "类型 " + v
    }

    private fun protoOf(data: ByteArray, link: Long): String {
        if (data.isEmpty()) return "空包"
        when (link.toInt()) {
            1 -> {
                if (data.size < 14) return "以太网帧"
                val et = ((data[12].toInt() and 0xFF) shl 8) or (data[13].toInt() and 0xFF)
                return when (et) {
                    0x0800 -> "IPv4" + ipProto(data, 14)
                    0x86DD -> "IPv6"
                    0x0806 -> "ARP"
                    0x8100 -> "VLAN"
                    else -> "以太网 0x" + Integer.toHexString(et)
                }
            }
            101, 113, 276 -> return "IP" + ipProto(data, 0)
        }
        return "链路类型 " + link
    }

    private fun ipProto(data: ByteArray, at: Int): String {
        if (data.size < at + 20) return ""
        val p = data[at + 9].toInt() and 0xFF
        val name = when (p) {
            1 -> "ICMP"
            6 -> "TCP"
            17 -> "UDP"
            2 -> "IGMP"
            47 -> "GRE"
            50 -> "ESP"
            51 -> "AH"
            else -> "协议 " + p
        }
        return " · " + name
    }

    // ================= PCAPNG =================

    private fun pcapngPage(ctx: Context, f: File): File {
        RandomAccessFile(f, "r").use { raf ->
            val rows = ArrayList<Pair<String, String>>()
            rows.add("格式" to "pcapng 抓包文件（Wireshark 默认格式）")
            rows.add("文件大小" to sizeText(f.length()))
            val counts = LinkedHashMap<String, Int>()
            var link = -1L
            var packets = 0L
            var offset = 0L
            val head = ByteArray(12)
            while (offset + 12 <= f.length() && packets < 200000) {
                raf.seek(offset)
                if (raf.read(head) < 12) break
                val type = le32(head, 0)
                val len = le32(head, 4)
                if (len < 12 || offset + len > f.length()) break
                when (type) {
                    0x0A0D0D0AL -> {
                        counts["段头"] = (counts["段头"] ?: 0) + 1
                        val b = ByteArray(minOf(len, 64L).toInt())
                        raf.seek(offset); raf.read(b)
                        if (b.size >= 32) {
                            val vmaj = (b[12].toInt() and 0xFF).toLong() or ((b[13].toLong() and 0xFF) shl 8)
                            val vmin = (b[14].toInt() and 0xFF).toLong() or ((b[15].toLong() and 0xFF) shl 8)
                            rows.add("格式版本" to (vmaj.toString() + "." + vmin))
                        }
                    }
                    0x00000001L -> {
                        counts["接口描述"] = (counts["接口描述"] ?: 0) + 1
                        val b = ByteArray(minOf(len, 40L).toInt())
                        raf.seek(offset); raf.read(b)
                        if (b.size >= 20) link = ((b[8].toLong() and 0xFF) or ((b[9].toLong() and 0xFF) shl 8))
                    }
                    0x00000006L -> {
                        counts["增强包"] = (counts["增强包"] ?: 0) + 1
                        packets++
                    }
                    0x00000003L -> { counts["旧式包"] = (counts["旧式包"] ?: 0) + 1; packets++ }
                    0x00000005L -> counts["接口统计"] = (counts["接口统计"] ?: 0) + 1
                    0x00000004L -> counts["名称解析"] = (counts["名称解析"] ?: 0) + 1
                    else -> counts["块 0x" + java.lang.Long.toHexString(type)] =
                        (counts["块 0x" + java.lang.Long.toHexString(type)] ?: 0) + 1
                }
                // 块长度按 4 字节对齐
                offset += (len + 3) / 4 * 4
            }
            if (link >= 0) rows.add("链路类型" to linkType(link))
            rows.add("包数量" to packets.toString())
            val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
            body.append("<h4>块统计</h4>").append(kv(counts.map { it.key to it.value.toString() }))
            return save(ctx, f, "pcapng", body.toString(), "按块遍历，不改动原文件")
        }
    }

    // ================= PYC =================

    private fun pycPage(ctx: Context, f: File): File {
        RandomAccessFile(f, "r").use { raf ->
            val b = ByteArray(16)
            val n = raf.read(b)
            if (n < 8) return save(ctx, f, "pyc", "<p>文件太短。</p>", null)
            val magic = le32(b, 0)
            val rows = ArrayList<Pair<String, String>>()
            rows.add("格式" to "Python 编译缓存（.pyc）")
            rows.add("魔数" to ("0x" + java.lang.Long.toHexString(magic).uppercase()))
            rows.add("Python 版本线索" to pyVersionHint(magic))
            if (n >= 16) {
                val flags = le32(b, 4)
                rows.add("标志位" to ("0x" + java.lang.Long.toHexString(flags)))
                if ((flags and 1L) == 0L) {
                    val srcSize = le32(b, 12)
                    rows.add("源文件大小" to sizeText(srcSize))
                    rows.add("校验方式" to "时间戳 + 源文件大小")
                } else {
                    rows.add("校验方式" to "源码哈希（PEP 552）")
                }
            }
            rows.add("文件大小" to sizeText(f.length()))
            val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
            body.append("<p class=\"ph\">pyc 是 Python 字节码，版本必须和解释器一致才能反编译。这里只读文件头。</p>")
            return save(ctx, f, "pyc", body.toString(), null)
        }
    }

    private fun pyVersionHint(magic: Long): String = when (magic.toInt()) {
        0x0A0D0D0A -> "未知"
        3425 -> "Python 3.9"
        3439 -> "Python 3.10"
        3495 -> "Python 3.11"
        3531 -> "Python 3.12"
        3571 -> "Python 3.13"
        else -> "魔数 " + magic + "（可对照 Python 版本的 importlib.util.MAGIC_NUMBER）"
    }

    // ================= QCOW2 =================

    private fun qcow2Page(ctx: Context, f: File): File {
        RandomAccessFile(f, "r").use { raf ->
            val b = ByteArray(80)
            raf.read(b)
            if (!(b[0] == 'Q'.code.toByte() && b[1] == 'F'.code.toByte() && b[2] == 'I'.code.toByte() && b[3] == 0xFB.toByte())) {
                return save(ctx, f, "qcow", "<p>不是 QCOW2 磁盘镜像。</p>", null)
            }
            val ver = be32(b, 4)
            val backingOff = be64(b, 8)
            val backingSize = be32(b, 16)
            val clusterBits = be32(b, 20)
            val size = be64(b, 24)
            val crypt = be32(b, 32)
            val rows = ArrayList<Pair<String, String>>()
            rows.add("格式" to "QCOW2 虚拟机磁盘（QEMU/KVM）")
            rows.add("版本" to ver.toString())
            rows.add("虚拟磁盘容量" to sizeText(size))
            rows.add("簇大小" to sizeText(1L shl clusterBits.toInt()))
            rows.add("加密" to if (crypt == 0L) "未加密" else "已加密（方式 " + crypt + "）")
            if (backingOff > 0 && backingSize > 0) {
                raf.seek(backingOff)
                val bb = ByteArray(minOf(backingSize, 512L).toInt())
                raf.read(bb)
                val name = String(bb, Charsets.UTF_8).trim()
                if (name.isNotBlank()) rows.add("后备文件" to name)
            }
            rows.add("文件大小" to sizeText(f.length()))
            val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
            body.append("<p class=\"ph\">这是虚拟机磁盘的元数据头，里面的分区需要挂载才能看。</p>")
            return save(ctx, f, "qcow", body.toString(), null)
        }
    }

    private fun vmdkPage(ctx: Context, f: File): File {
        RandomAccessFile(f, "r").use { raf ->
            val b = ByteArray(512)
            val n = raf.read(b)
            val magic = if (n >= 4) String(b, 0, 4, Charsets.ISO_8859_1) else ""
            if (magic == "KDMV") {
                val version = le32(b, 4)
                val flags = le32(b, 8)
                val capacity = le64(b, 12)
                val grain = le64(b, 20)
                val descOff = le64(b, 28)
                val descSize = le64(b, 36)
                val rows = ArrayList<Pair<String, String>>()
                rows.add("格式" to "VMDK 稀疏磁盘（VMware）")
                rows.add("版本" to version.toString())
                rows.add("标称容量" to (sizeText(capacity * 512) + "（" + capacity + " 个扇区）"))
                rows.add("粒度" to (grain.toString() + " 个扇区"))
                rows.add("标志位" to ("0x" + java.lang.Long.toHexString(flags)))
                if (descOff > 0 && descSize > 0) {
                    raf.seek(descOff)
                    val db = ByteArray(minOf(descSize, 2048L).toInt())
                    raf.read(db)
                    rows.add("描述符大小" to sizeText(descSize))
                }
                rows.add("文件大小" to sizeText(f.length()))
                val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
                body.append("<p class=\"ph\">VMDK 把磁盘切成小块存，这里是稀疏头信息。</p>")
                return save(ctx, f, "vmdk", body.toString(), null)
            }
            // 描述符型 vmdk 是纯文本
            val txt = String(b, 0, n, Charsets.UTF_8)
            if (txt.contains("Disk DescriptorFile") || txt.contains("# Disk")) {
                val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>")
                body.append("<p class=\"ph\">这是 VMDK 的文本描述符，不是数据本体。</p><pre>")
                    .append(esc(txt.take(8000))).append("</pre>")
                return save(ctx, f, "vmdk", body.toString(), null)
            }
            return save(ctx, f, "vmdk", "<p>不是 VMDK 磁盘文件。</p>", null)
        }
    }

    // ================= LAS =================

    private fun lasPage(ctx: Context, f: File): File {
        RandomAccessFile(f, "r").use { raf ->
            val b = ByteArray(256)
            val n = raf.read(b)
            if (n < 96 || String(b, 0, 4, Charsets.ISO_8859_1) != "LASF") {
                return save(ctx, f, "las", "<p>不是 LAS 点云文件。</p>", null)
            }
            val vmaj = b[24].toInt() and 0xFF
            val vmin = b[25].toInt() and 0xFF
            val headerSize = (b[94].toInt() and 0xFF) or ((b[95].toInt() and 0xFF) shl 8)
            val pointOffset = le32(b, 96)
            val format = b[104].toInt() and 0xFF
            val count = le32(b, 107)
            val rows = ArrayList<Pair<String, String>>()
            rows.add("格式" to "LAS 激光点云")
            rows.add("版本" to (vmaj.toString() + "." + vmin))
            rows.add("点数量" to count.toString())
            rows.add("点格式" to ("格式 " + format))
            rows.add("点数据起始" to sizeText(pointOffset))
            rows.add("头长度" to (headerSize.toString() + " 字节"))
            if (n >= 256) {
                fun d(o: Int): Double = java.lang.Double.longBitsToDouble(le64(b, o))
                val sx = d(131); val sy = d(139); val sz = d(147)
                val ox = d(155); val oy = d(163); val oz = d(171)
                rows.add("坐标比例" to String.format("%.4f / %.4f / %.4f", sx, sy, sz))
                rows.add("坐标偏移" to String.format("%.2f / %.2f / %.2f", ox, oy, oz))
                val maxX = d(179); val minX = d(187)
                val maxY = d(195); val minY = d(203)
                val maxZ = d(211); val minZ = d(219)
                rows.add("范围 X" to String.format("%.2f ~ %.2f", minX, maxX))
                rows.add("范围 Y" to String.format("%.2f ~ %.2f", minY, maxY))
                rows.add("范围 Z" to String.format("%.2f ~ %.2f", minZ, maxZ))
            }
            rows.add("文件大小" to sizeText(f.length()))
            val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
            body.append("<p class=\"ph\">点云是几百万个三维点，这里读文件头里的数量和范围。</p>")
            return save(ctx, f, "las", body.toString(), null)
        }
    }

    // 这些是纹理/抓包/字节码/虚拟磁盘/点云，不是文档；不再塞进文档筛选器
    val DOC_EXT = emptySet<String>()

    val LABELS: Map<String, String> = mapOf(
        "ktx" to "纹理 · KTX", "ktx2" to "纹理 · KTX2",
        "pcap" to "抓包文件 · PCAP", "cap" to "抓包文件 · PCAP", "pcapng" to "抓包文件 · pcapng",
        "pyc" to "Python 字节码 · PYC", "pyo" to "Python 优化字节码",
        "qcow2" to "虚拟机磁盘 · QCOW2", "vmdk" to "虚拟机磁盘 · VMDK",
        "las" to "激光点云 · LAS"
    )

    fun labelOf(ext: String): String? = LABELS[ext.lowercase()]
}
