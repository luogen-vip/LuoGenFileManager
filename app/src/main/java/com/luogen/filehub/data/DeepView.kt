package com.luogen.filehub.data

import android.content.Context
import java.io.File
import java.io.RandomAccessFile

/**
 * 有格式、以前只能给“结构说明”的那批文件，现在真去解析内容：
 * - PCAP / PCAPNG 抓包：链路类型、包数、时间范围、前 20 个包的协议摘要
 * - FITS 天文数据：逐条读出头部卡片（SIMPLE/BITPIX/NAXIS/OBJECT/DATE-OBS…）
 * - DICOM 医学影像：患者/检查/设备/分辨率/位深等真实标签
 * - BitTorrent 种子：注释服务器、主文件名、文件清单与各自大小、总大小
 * - GGUF 大模型权重：版本、张量数、元数据键值（架构/量化类型/词表大小…）
 * 全部只读解析，不改文件，不联网。
 */
object DeepView {

    private val EXT = setOf("pcap", "pcapng", "cap", "dmp", "fits", "fit", "fts", "dcm", "dicom", "torrent")

    fun supports(name: String): Boolean {
        val e = name.substringAfterLast('.', "").lowercase()
        if (e in EXT) return true
        if (e == "gguf") return true
        return false
    }

    fun page(ctx: Context, f: File): File? {
        val e = f.name.substringAfterLast('.', "").lowercase()
        val head = readHead(f, 12)
        val isPcap = head.size >= 4 && (
            (head[0] == 0xA1.toByte() && head[1] == 0xB2.toByte() && head[2] == 0xC3.toByte() && head[3] == 0xD4.toByte()) ||
                (head[0] == 0xD4.toByte() && head[1] == 0xC3.toByte() && head[2] == 0xB2.toByte() && head[3] == 0xA1.toByte()) ||
                (head[0] == 0xA1.toByte() && head[1] == 0xB2.toByte() && head[2] == 0x3C.toByte() && head[3] == 0x4D.toByte()) ||
                (head[0] == 0x4D.toByte() && head[1] == 0x3C.toByte() && head[2] == 0xB2.toByte() && head[3] == 0xA1.toByte())
            )
        val isPcapNg = head.size >= 4 && head[0] == 0x0A.toByte() && head[1] == 0x0D.toByte() &&
            head[2] == 0x0D.toByte() && head[3] == 0x0A.toByte()
        val body = when {
            isPcap || (e == "pcap" && head.size >= 4) -> pcap(f)
            isPcapNg || e == "pcapng" -> pcapng(f)
            e == "fits" || e == "fit" || e == "fts" -> fits(f)
            e == "dcm" || e == "dicom" -> dicom(f)
            e == "torrent" -> torrent(f)
            e == "gguf" -> gguf(f)
            else -> return null
        } ?: return null
        val dir = File(ctx.cacheDir, "deepview").apply { mkdirs() }
        val out = File(dir, "dv_" + f.name.hashCode() + "_" + f.length() + ".html")
        out.writeText(DocHtml.htmlShell(f.name, body, "只读解析，未修改文件本身。"))
        return out
    }

    // ———————————————————————— PCAP ————————————————————————
    private fun pcap(f: File): String? {
        return try {
            RandomAccessFile(f, "r").use { raf ->
                val gh = ByteArray(24)
                if (raf.read(gh) < 24) return null
                val magic = gh[0].toInt() and 0xFF
                val be = magic == 0xA1 || magic == 0xA1.toInt()
                // 纳秒 pcap 有大小端两种四字节魔数；只看 byte[2] 会把小端纳秒
                // 4D 3C B2 A1 误判成微秒，时间戳小数显示错位。
                val nano = if (be)
                    gh[0].toInt() == 0xA1 && gh[1].toInt() == 0xB2 && gh[2].toInt() == 0x3C && gh[3].toInt() == 0x4D
                else
                    gh[0].toInt() == 0x4D && gh[1].toInt() == 0x3C && gh[2].toInt() == 0xB2 && gh[3].toInt() == 0xA1
                fun u32(b: ByteArray, i: Int): Long = if (be)
                    ((b[i].toLong() and 0xFF) shl 24) or ((b[i + 1].toLong() and 0xFF) shl 16) or
                        ((b[i + 2].toLong() and 0xFF) shl 8) or (b[i + 3].toLong() and 0xFF)
                else
                    ((b[i + 3].toLong() and 0xFF) shl 24) or ((b[i + 2].toLong() and 0xFF) shl 16) or
                        ((b[i + 1].toLong() and 0xFF) shl 8) or (b[i].toLong() and 0xFF)

                val link = u32(gh, 20)
                val linkName = when (link) {
                    0L -> "BSD loopback"; 1L -> "以太网 Ethernet"
                    101L -> "原始 IP"; 105L -> "IEEE 802.11 无线"
                    113L -> "Linux SLL"; 276L -> "Linux SLL2"; 9L -> "PPP"
                    else -> "链路类型 $link"
                }
                val sb = StringBuilder()
                sb.append("<h3>抓包文件</h3>")
                sb.append("<p><b>大小：</b>").append(sizeText(f.length()))
                    .append("　<b>链路类型：</b>").append(DocHtml.esc(linkName)).append("</p>")
                sb.append("<p><b>时间精度：</b>").append(if (nano) "纳秒" else "微秒").append("</p>")

                val rec = ByteArray(16)
                var count = 0
                var firstTs = -1L
                var lastTs = -1L
                var totalBytes = 0L
                val sbPackets = StringBuilder()
                while (raf.filePointer + 16 <= f.length()) {
                    if (raf.read(rec) < 16) break
                    val ts = u32(rec, 0)
                    val tsFrac = u32(rec, 4)
                    val incl = u32(rec, 8)
                    val orig = u32(rec, 12)
                    if (incl > f.length() || raf.filePointer + incl > f.length()) break
                    if (firstTs < 0) firstTs = ts
                    lastTs = ts
                    totalBytes += orig
                    if (count < 20) {
                        val data = ByteArray(minOf(incl, 128L).toInt())
                        val base = raf.filePointer
                        raf.read(data)
                        raf.seek(base + incl)
                        val proto = protoOf(data, link)
                        sbPackets.append("<tr><td>").append(count + 1).append("</td><td>")
                            .append(ts).append(".").append(String.format("%06d", tsFrac)).append("</td><td>")
                            .append(orig).append("</td><td>").append(DocHtml.esc(proto)).append("</td></tr>")
                    } else {
                        raf.seek(raf.filePointer + incl)
                    }
                    count++
                }
                sb.append("<p><b>数据包：</b>").append(count).append(" 个　<b>总字节：</b>")
                    .append(sizeText(totalBytes)).append("</p>")
                if (firstTs >= 0) {
                    val span = lastTs - firstTs
                    sb.append("<p><b>时间跨度：</b>").append(span).append(" 秒（")
                        .append(java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA)
                            .format(java.util.Date(firstTs * 1000))).append(" 起）</p>")
                }
                if (count == 0) {
                    sb.append("<p style=\"color:#c0392b\">没有解析到完整的数据包记录（文件可能被截断）。</p>")
                } else {
                    sb.append("<h4>前 ").append(minOf(count, 20)).append(" 个包</h4>")
                    sb.append("<table><tr><th>#</th><th>时间戳</th><th>字节</th><th>协议</th></tr>")
                    sb.append(sbPackets).append("</table>")
                }
                sb.toString()
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun protoOf(d: ByteArray, link: Long): String {
        fun b(i: Int) = if (i < d.size) d[i].toInt() and 0xFF else -1
        return when (link) {
            1L -> {
                if (d.size < 14) return "截断"
                val et = (b(12) shl 8) or b(13)
                when (et) {
                    0x0800 -> ipProto(d, 14)
                    0x86DD -> "IPv6" + ipProto(d, 14 + 40)
                    0x0806 -> "ARP"
                    0x8100 -> "VLAN 标记"
                    else -> "以太网 0x" + Integer.toHexString(et).uppercase()
                }
            }
            101L, 0L, 9L -> ipProto(d, 0)
            else -> "帧长 ${d.size}"
        }
    }

    private fun ipProto(d: ByteArray, off: Int): String {
        fun b(i: Int) = if (i in d.indices) d[i].toInt() and 0xFF else -1
        if (off + 20 > d.size) return "IP（截断）"
        val proto = b(off + 9)
        val src = "${b(off + 12)}.${b(off + 13)}.${b(off + 14)}.${b(off + 15)}"
        val dst = "${b(off + 16)}.${b(off + 17)}.${b(off + 18)}.${b(off + 19)}"
        val name = when (proto) {
            1 -> "ICMP"; 6 -> "TCP"; 17 -> "UDP"; 47 -> "GRE"; 50 -> "ESP"; 58 -> "ICMPv6"
            else -> "IP 协议 $proto"
        }
        return "$name $src → $dst"
    }

    private fun pcapng(f: File): String? {
        return try {
            RandomAccessFile(f, "r").use { raf ->
                var blockCount = 0
                var packetCount = 0
                val types = LinkedHashMap<Int, Int>()
                val hdr = ByteArray(8)
                while (raf.filePointer + 8 <= f.length() && blockCount < 200000) {
                    if (raf.read(hdr) < 8) break
                    val type = ((hdr[0].toInt() and 0xFF)) or ((hdr[1].toInt() and 0xFF) shl 8) or
                        ((hdr[2].toInt() and 0xFF) shl 16) or ((hdr[3].toInt() and 0xFF) shl 24)
                    val len = ((hdr[4].toInt() and 0xFF)) or ((hdr[5].toInt() and 0xFF) shl 8) or
                        ((hdr[6].toInt() and 0xFF) shl 16) or ((hdr[7].toInt() and 0xFF) shl 24)
                    if (len < 12 || raf.filePointer + len - 8 > f.length()) break
                    types[type] = (types[type] ?: 0) + 1
                    if (type == 6) packetCount++
                    raf.seek(raf.filePointer + len - 8)
                    blockCount++
                }
                val sb = StringBuilder()
                sb.append("<h3>PCAPNG 抓包</h3>")
                sb.append("<p><b>大小：</b>").append(sizeText(f.length()))
                    .append("　<b>块数：</b>").append(blockCount)
                    .append("　<b>数据包块：</b>").append(packetCount).append("</p>")
                sb.append("<h4>块类型分布</h4><table><tr><th>块类型</th><th>含义</th><th>数量</th></tr>")
                val names = mapOf(
                    0x0A0D0D0A to "接口头块（SHB）", 1 to "接口描述块", 3 to "简单包块", 6 to "增强包块",
                    5 to "接口统计块", 4 to "名称解析块", 2 to "旧式包块", 0x00000BAD to "自定义块"
                )
                types.forEach { (t, c) ->
                    sb.append("<tr><td>0x").append(Integer.toHexString(t).uppercase()).append("</td><td>")
                        .append(DocHtml.esc(names[t] ?: "未知块")).append("</td><td>").append(c).append("</td></tr>")
                }
                sb.append("</table>")
                sb.toString()
            }
        } catch (_: Throwable) {
            null
        }
    }

    // ———————————————————————— FITS ————————————————————————
    private fun fits(f: File): String? {
        return try {
            RandomAccessFile(f, "r").use { raf ->
                val sb = StringBuilder()
                sb.append("<h3>FITS 天文数据</h3>")
                sb.append("<p><b>大小：</b>").append(sizeText(f.length())).append("</p>")
                var hdu = 0
                var pos = 0L
                while (hdu < 4 && pos + 80 <= f.length()) {
                    raf.seek(pos)
                    val cards = ArrayList<String>()
                    var ended = false
                    var bitpix = 0
                    var naxis = 0
                    val dims = ArrayList<Int>()
                    var blocks = 0
                    while (cards.size < 4000) {
                        val line = ByteArray(80)
                        if (raf.read(line) < 80) { ended = true; break }
                        val s = String(line, Charsets.ISO_8859_1)
                        if (s.startsWith("END")) { ended = true; break }
                        val key = s.substring(0, 8).trim()
                        val valStr = if (s.length > 10) s.substring(10, 30).trim() else ""
                        if (key == "BITPIX") bitpix = valStr.toIntOrNull() ?: 0
                        if (key == "NAXIS") naxis = valStr.toIntOrNull() ?: 0
                        if (key.startsWith("NAXIS") && key.length > 5) valStr.toIntOrNull()?.let { dims.add(it) }
                        if (key.isNotEmpty() && !key.startsWith("COMMENT") && !key.startsWith("HISTORY"))
                            cards.add(s.trimEnd())
                        blocks++
                    }
                    if (cards.isEmpty() && !ended) break
                    hdu++
                    sb.append("<h4>第 ").append(hdu).append(" 个数据单元</h4>")
                    sb.append("<table>")
                    cards.take(30).forEach {
                        val k = it.substring(0, 8).trim()
                        val v = if (it.length > 10) it.substring(10).trim() else ""
                        sb.append("<tr><td><b>").append(DocHtml.esc(k)).append("</b></td><td>")
                            .append(DocHtml.esc(v)).append("</td></tr>")
                    }
                    sb.append("</table>")
                    // 跳过数据区：按 NAXIS 维度算字节数，再补齐到 2880 边界
                    var dataSize = 0L
                    if (naxis > 0 && dims.isNotEmpty()) {
                        var total = 1L
                        dims.forEach { total *= it.toLong() }
                        dataSize = total * (kotlin.math.abs(bitpix).coerceAtLeast(8) / 8L)
                    }
                    pos = pos + blocks * 80L
                    pos += (2880 - (pos % 2880)) % 2880
                    pos += dataSize
                    pos += (2880 - (pos % 2880)) % 2880
                    if (pos >= f.length()) break
                }
                if (hdu == 0) sb.append("<p style=\"color:#c0392b\">头部不是标准 80 列卡片，可能已损坏。</p>")
                else sb.append("<p class=\"ph\">共解析到 ").append(hdu).append(" 个数据单元（最多展示前 4 个）。</p>")
                sb.toString()
            }
        } catch (_: Throwable) {
            null
        }
    }

    // ———————————————————————— DICOM ————————————————————————
    private fun dicom(f: File): String? {
        return try {
            val buf = readHead(f, 65536)
            if (buf.size < 128) return null
            val meta = mapOf(
                intArrayOf(0x0002, 0x0010) to "传输语法",
                intArrayOf(0x0008, 0x0020) to "检查日期",
                intArrayOf(0x0008, 0x0030) to "检查时间",
                intArrayOf(0x0008, 0x0060) to "模态",
                intArrayOf(0x0008, 0x0070) to "设备厂商",
                intArrayOf(0x0008, 0x0080) to "机构名称",
                intArrayOf(0x0008, 0x103E) to "检查描述",
                intArrayOf(0x0010, 0x0010) to "患者姓名",
                intArrayOf(0x0010, 0x0020) to "患者编号",
                intArrayOf(0x0010, 0x0040) to "性别",
                intArrayOf(0x0020, 0x0011) to "序列号",
                intArrayOf(0x0028, 0x0010) to "行数",
                intArrayOf(0x0028, 0x0011) to "列数",
                intArrayOf(0x0028, 0x0100) to "位深"
            )
            fun le16(b: ByteArray, i: Int) = ((b[i].toInt() and 0xFF)) or ((b[i + 1].toInt() and 0xFF) shl 8)
            val found = LinkedHashMap<String, String>()
            for (i in 0 until buf.size - 12) {
                val g = le16(buf, i)
                val el = le16(buf, i + 2)
                val name = meta[intArrayOf(g, el)] ?: continue
                if (name in found) continue
                val vr = String(buf, i + 4, 2, Charsets.ISO_8859_1)
                val len: Int
                val vStart: Int
                if (vr in listOf("OB", "OW", "OF", "SQ", "UT", "UN")) {
                    len = ((buf[i + 8].toInt() and 0xFF)) or ((buf[i + 9].toInt() and 0xFF) shl 8) or
                        ((buf[i + 10].toInt() and 0xFF) shl 16) or ((buf[i + 11].toInt() and 0xFF) shl 24)
                    vStart = i + 12
                } else {
                    len = le16(buf, i + 6)
                    vStart = i + 8
                }
                if (len <= 0 || vStart + len > buf.size || len > 512) continue
                val v = String(buf, vStart, len, Charsets.ISO_8859_1).trim().trimEnd('\u0000')
                if (v.isNotEmpty()) found[name] = v
            }
            if (found.isEmpty()) return null
            val sb = StringBuilder()
            sb.append("<h3>DICOM 医学影像</h3>")
            sb.append("<p><b>大小：</b>").append(sizeText(f.length())).append("</p>")
            sb.append("<table>")
            found.forEach { (k, v) -> sb.append("<tr><td><b>").append(DocHtml.esc(k)).append("</b></td><td>").append(DocHtml.esc(v)).append("</td></tr>") }
            sb.append("</table>")
            if (buf.size > 131 && buf[128] == 'D'.code.toByte()) sb.append("<p class=\"ph\">文件头 128 字节处检测到 DICM 标记。</p>")
            sb.toString()
        } catch (_: Throwable) {
            null
        }
    }

    // ———————————————————————— BitTorrent ————————————————————————
    private fun torrent(f: File): String? {
        return try {
            val b = readHead(f, 512 * 1024)
            val sb = StringBuilder()
            sb.append("<h3>BitTorrent 种子</h3>")
            sb.append("<p><b>大小：</b>").append(sizeText(f.length())).append("</p>")
            val dict = try { Bencode.parse(b, 0) } catch (_: Throwable) { null } as? Map<*, *>
                ?: run { sb.append("<p style=\"color:#c0392b\">不是合法的 bencode 种子文件。</p>"); return sb.toString() }
            (dict["announce"] as? String)?.let { sb.append("<p><b>Tracker：</b>").append(DocHtml.esc(it)).append("</p>") }
            (dict["comment"] as? String)?.let { sb.append("<p><b>注释：</b>").append(DocHtml.esc(it.take(200))).append("</p>") }
            (dict["created by"] as? String)?.let { sb.append("<p><b>创建工具：</b>").append(DocHtml.esc(it)).append("</p>") }
            (dict["creation date"] as? Long)?.let {
                sb.append("<p><b>创建时间：</b>").append(java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.CHINA)
                    .format(java.util.Date(it * 1000))).append("</p>")
            }
            val info = dict["info"] as? Map<*, *>
            if (info != null) {
                (info["name"] as? String)?.let { sb.append("<p><b>名称：</b>").append(DocHtml.esc(it)).append("</p>") }
                val files = info["files"] as? List<*>
                val pieceLen = info["piece length"] as? Long
                if (pieceLen != null) sb.append("<p><b>分块大小：</b>").append(sizeText(pieceLen)).append("</p>")
                if (files != null) {
                    val rows = ArrayList<Pair<String, Long>>()
                    var total = 0L
                    files.forEach { fo ->
                        val m = fo as? Map<*, *> ?: return@forEach
                        val len = (m["length"] as? Long) ?: 0L
                        val path = (m["path"] as? List<*>)?.joinToString("/") { it.toString() } ?: "?"
                        rows.add(path to len)
                        total += len
                    }
                    sb.append("<p><b>文件数：</b>").append(rows.size).append("　<b>总大小：</b>").append(sizeText(total)).append("</p>")
                    sb.append("<table><tr><th>文件</th><th>大小</th></tr>")
                    rows.take(40).forEach { sb.append("<tr><td>").append(DocHtml.esc(it.first)).append("</td><td>").append(sizeText(it.second)).append("</td></tr>") }
                    sb.append("</table>")
                } else {
                    (info["length"] as? Long)?.let { sb.append("<p><b>单文件大小：</b>").append(sizeText(it)).append("</p>") }
                }
            }
            sb.toString()
        } catch (_: Throwable) {
            null
        }
    }

    // ———————————————————————— GGUF ————————————————————————
    private fun gguf(f: File): String? {
        return try {
            RandomAccessFile(f, "r").use { raf ->
                val buf = ByteArray(64 * 1024)
                val n = raf.read(buf)
                if (n < 32) return null
                val sb = StringBuilder()
                sb.append("<h3>GGUF 模型权重</h3>")
                sb.append("<p><b>大小：</b>").append(sizeText(f.length())).append("</p>")
                var p = 4
                fun u32(): Long { val v = le32(buf, p); p += 4; return v }
                fun u64(): Long { val v = le64(buf, p); p += 8; return v }
                fun str(): String {
                    val len = u64().toInt()
                    if (len < 0 || p + len > buf.size) return "?"
                    val s = String(buf, p, len, Charsets.UTF_8)
                    p += len
                    return s
                }
                val version = le32(buf, p); p += 4
                val tensorCount = le64(buf, p); p += 8
                val kvCount = le64(buf, p); p += 8
                sb.append("<table>")
                sb.append("<tr><td><b>格式版本</b></td><td>").append(version).append("</td></tr>")
                sb.append("<tr><td><b>张量数量</b></td><td>").append(tensorCount).append("</td></tr>")
                sb.append("<tr><td><b>元数据项</b></td><td>").append(kvCount).append("</td></tr>")
                val arch = LinkedHashMap<String, String>()
                var shown = 0
                while (shown < 32 && p < buf.size - 8) {
                    val key = try { str() } catch (_: Throwable) { break }
                    if (key == "?") break
                    val type = le32(buf, p); p += 4
                    val valStr: String = when (type) {
                        0L, 1L -> { val v = buf[p].toInt() and 0xFF; p += 1; v.toString() }
                        2L, 3L -> { val v = le16(buf, p); p += 2; v.toString() }
                        4L, 5L, 6L -> { val v = le32(buf, p); p += 4; v.toString() }
                        7L -> { val isBool = buf[p].toInt() != 0; p += 1; if (isBool) "是" else "否" }
                        8L -> str()
                        9L -> { // array
                            val it2 = le32(buf, p); p += 4
                            val cnt = le64(buf, p); p += 8
                            var s = "[数组 类型$it2 共 $cnt 项]"
                            if (it2 == 8L && cnt in 1..400) {
                                s = try {
                                    val arr = ArrayList<String>()
                                    for (i in 0 until cnt.toInt()) {
                                        if (p >= buf.size) break
                                        arr.add(str())
                                    }
                                    arr.joinToString(" ")
                                } catch (_: Throwable) { s }
                            }
                            s
                        }
                        10L, 11L, 12L -> { val v = le64(buf, p); p += 8; v.toString() }
                        else -> "（未知类型 $type）"
                    }
                    if (key.startsWith("general.architecture") || key.contains("context_length") ||
                        key.contains("embedding_length") || key.contains("block_count") ||
                        key.contains("quantization") || key.contains("file_type") || key.contains(".name")
                    ) arch[key] = valStr.take(220)
                    shown++
                    if (p >= buf.size) break
                }
                arch.forEach { (k, v) -> sb.append("<tr><td><b>").append(DocHtml.esc(k)).append("</b></td><td>").append(DocHtml.esc(v)).append("</td></tr>") }
                sb.append("</table>")
                if (arch.isEmpty()) sb.append("<p class=\"ph\">元数据头部已解析，但关键项超出前 64KB 读取范围。</p>")
                sb.toString()
            }
        } catch (_: Throwable) {
            null
        }
    }

    // ———————————————————————— 工具 ————————————————————————
    private fun le16(b: ByteArray, i: Int) = ((b[i].toInt() and 0xFF)) or ((b[i + 1].toInt() and 0xFF) shl 8)
    private fun le32(b: ByteArray, i: Int) = ((b[i].toLong() and 0xFF)) or ((b[i + 1].toLong() and 0xFF) shl 8) or
        ((b[i + 2].toLong() and 0xFF) shl 16) or ((b[i + 3].toLong() and 0xFF) shl 24)
    private fun le64(b: ByteArray, i: Int) = le32(b, i) or (le32(b, i + 4) shl 32)

    private fun readHead(f: File, len: Int): ByteArray = try {
        val buf = ByteArray(len)
        RandomAccessFile(f, "r").use { raf ->
            val n = raf.read(buf)
            if (n <= 0) ByteArray(0) else buf.copyOf(n)
        }
    } catch (_: Throwable) {
        ByteArray(0)
    }

    private fun sizeText(n: Long): String = when {
        n >= 1024L * 1024 * 1024 -> String.format("%.2f GB", n / 1024.0 / 1024.0 / 1024.0)
        n >= 1024L * 1024 -> String.format("%.2f MB", n / 1024.0 / 1024.0)
        n >= 1024 -> String.format("%.1f KB", n / 1024.0)
        else -> "$n 字节"
    }

    /** 极简 bencode 解析（种子文件只用到字典/列表/字符串/整数） */
    private object Bencode {
        fun parse(b: ByteArray, start: Int): Any? {
            var i = start
            fun parseAny(): Any? {
                when (b[i].toInt()) {
                    'i'.code -> {
                        i++
                        val s = StringBuilder()
                        while (i < b.size && b[i].toInt() != 'e'.code) s.append(b[i++].toChar())
                        i++
                        return s.toString().toLongOrNull() ?: 0L
                    }
                    'l'.code -> {
                        i++
                        val list = ArrayList<Any?>()
                        while (i < b.size && b[i].toInt() != 'e'.code) list.add(parseAny())
                        i++
                        return list
                    }
                    'd'.code -> {
                        i++
                        val map = LinkedHashMap<String, Any?>()
                        while (i < b.size && b[i].toInt() != 'e'.code) {
                            val k = parseAny() as? String ?: break
                            if (i >= b.size || b[i].toInt() == 'e'.code) break
                            map[k] = parseAny()
                        }
                        i++
                        return map
                    }
                    else -> {
                        val s = StringBuilder()
                        while (i < b.size && b[i].toInt() != ':'.code) s.append(b[i++].toChar())
                        i++
                        val len = s.toString().toIntOrNull() ?: return null
                        if (i + len > b.size) return null
                        val v = String(b, i, len, Charsets.UTF_8)
                        i += len
                        return v
                    }
                }
            }
            return try { parseAny() } catch (_: Throwable) { null }
        }
    }
}
