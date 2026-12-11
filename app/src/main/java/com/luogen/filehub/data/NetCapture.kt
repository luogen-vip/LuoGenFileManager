package com.luogen.filehub.data

import android.content.Context
import org.json.JSONObject
import java.io.File

/** 抓包：.har（JSON，直接列请求）、.pcap / .pcapng（逐包解析头部，列出时间、长度、协议）。 */
object NetCapture {

    val EXT = setOf("har", "pcap", "pcapng", "cap")

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXT

    fun page(ctx: Context, f: File): String? {
        val ext = f.name.substringAfterLast('.', "").lowercase()
        val rows: List<List<String>>
        val summary: String
        if (ext == "har") {
            if (f.length() > 64L * 1024 * 1024) return null
            val json = try { JSONObject(f.readText()) } catch (_: Throwable) { return null }
            val entries = json.optJSONObject("log")?.optJSONArray("entries") ?: return null
            summary = "HAR · ${entries.length()} 个请求"
            val list = ArrayList<List<String>>()
            for (i in 0 until minOf(entries.length(), 500)) {
                val e = entries.optJSONObject(i) ?: continue
                val req = e.optJSONObject("request")
                val res = e.optJSONObject("response")
                list.add(
                    listOf(
                        req?.optString("method", "") ?: "",
                        req?.optString("url", "") ?: "",
                        (res?.optInt("status", 0) ?: 0).toString(),
                        e.optInt("time", 0).toString() + " ms",
                        (res?.optJSONObject("content")?.optInt("size", 0) ?: 0).toString()
                    )
                )
            }
            rows = list
            return render(ctx, f, summary, listOf("方法", "地址", "状态", "耗时", "大小"), rows, "这是浏览器导出的抓包记录，接口地址、状态码、耗时都在上面。")
        }
        if (f.length() > 128L * 1024 * 1024) return null
        val b = try { f.readBytes() } catch (_: Throwable) { return null }
        if (b.size < 24) return null
        val magic = leInt(b, 0)
        val list = ArrayList<List<String>>()
        if (magic == 0xA1B2C3D4.toInt() || magic == 0xD4C3B2A1.toInt() ||
            magic == 0xA1B23C4D.toInt() || magic == 0x4D3CB2A1.toInt()
        ) {
            val bigEndian = magic == 0xA1B2C3D4.toInt() || magic == 0xA1B23C4D.toInt()
            val nano = magic == 0xA1B23C4D.toInt() || magic == 0x4D3CB2A1.toInt()
            fun r32(o: Int): Int = if (bigEndian) beInt(b, o) else leInt(b, o)
            val linkType = r32(20)
            var p = 24
            var idx = 0
            var total = 0L
            while (p + 16 <= b.size && idx < 400) {
                val sec = r32(p).toLong() and 0xFFFFFFFFL
                val frac = r32(p + 4).toLong() and 0xFFFFFFFFL
                val caplen = r32(p + 8)
                val len = r32(p + 12)
                if (caplen < 0 || caplen > b.size) break
                val data = p + 16
                total += len.toLong() and 0xFFFFFFFFL
                var proto = "未知"
                var detail = ""
                if (data + 34 <= b.size) {
                    val ether = ((b[data + 12].toInt() and 0xFF) shl 8) or (b[data + 13].toInt() and 0xFF)
                    when (ether) {
                        0x0800 -> {
                            proto = "IPv4"
                            val ihl = (b[data + 14].toInt() and 0x0F) * 4
                            val ipProto = b[data + 23].toInt() and 0xFF
                            val src = ipStr(b, data + 26); val dst = ipStr(b, data + 30)
                            val pname = when (ipProto) { 6 -> "TCP"; 17 -> "UDP"; 1 -> "ICMP"; else -> "IP/$ipProto" }
                            proto = pname
                            detail = "$src → $dst"
                            if (data + ihl + 20 <= b.size) {
                                val sp = ((b[data + ihl].toInt() and 0xFF) shl 8) or (b[data + ihl + 1].toInt() and 0xFF)
                                val dp = ((b[data + ihl + 2].toInt() and 0xFF) shl 8) or (b[data + ihl + 3].toInt() and 0xFF)
                                detail += " :$sp → :$dp"
                            }
                        }
                        0x86DD -> { proto = "IPv6"; detail = "IPv6 数据包" }
                        0x0806 -> { proto = "ARP"; detail = "地址解析" }
                    }
                }
                val ts = sec + frac / (if (nano) 1_000_000_000.0 else 1000.0)
                list.add(
                    listOf(
                        idx.toString(),
                        String.format("%.3f", ts),
                        (len.toLong() and 0xFFFFFFFFL).toString(),
                        proto,
                        detail
                    )
                )
                p = data + caplen
                idx++
            }
            summary = "PCAP · 链路类型 $linkType · 已解析 ${list.size} 个包 · 总字节 $total"
            return render(ctx, f, summary, listOf("#", "时间", "长度", "协议", "地址/端口"), list, "这是网络抓包文件，列出每个包的协议与地址；正文载荷不做解码。")
        }
        // pcapng：块结构
        if (magic == 0x0A0D0D0A) {
            var p = 0
            var count = 0
            var sum = 0L
            while (p + 12 <= b.size && count < 400) {
                val type = leInt(b, p)
                val len = leInt(b, p + 4)
                if (len <= 0 || p + len > b.size) break
                if (type == 0x00000006) { // Enhanced Packet
                    count++
                    sum += (leInt(b, p + 20).toLong() and 0xFFFFFFFFL)
                    list.add(listOf(count.toString(), "块 @$p", (leInt(b, p + 20).toLong() and 0xFFFFFFFFL).toString(), "EPB", ""))
                }
                p += len
            }
            summary = "PCAPNG · 已解析 $count 个增强包"
            return render(ctx, f, summary, listOf("#", "位置", "长度", "类型", ""), list, "这是新版抓包格式，按块列出数据包。")
        }
        return null
    }

    private fun render(
        ctx: Context,
        f: File,
        summary: String,
        headers: List<String>,
        rows: List<List<String>>,
        note: String
    ): String {
        val sb = StringBuilder()
        sb.append(MailView.htmlHead(f.name))
        sb.append("<h1>").append(MailView.esc(f.name)).append("</h1>")
        sb.append("<div class=\"k\">").append(MailView.esc(summary)).append("</div>")
        sb.append("<div style=\"overflow:auto\"><table style=\"font-size:11px\">")
        sb.append("<tr>").append(headers.joinToString("") { "<th style=\"text-align:left;color:#8c93a8;font-weight:400;padding:4px\">${MailView.esc(it)}</th>" }).append("</tr>")
        for (r in rows) {
            sb.append("<tr>").append(r.joinToString("") { "<td style=\"padding:4px;border-bottom:1px solid #1c2130;word-break:break-all\">${MailView.esc(it)}</td>" }).append("</tr>")
        }
        sb.append("</table></div>")
        sb.append("<div class=\"k\">").append(MailView.esc(note)).append("</div>")
        sb.append("</body></html>")
        val out = File(File(ctx.cacheDir, "netview").apply { mkdirs() }, f.name.hashCode().toString() + ".html")
        out.writeText(sb.toString())
        return out.absolutePath
    }

    private fun beInt(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or
            ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)

    private fun leInt(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)

    private fun ipStr(b: ByteArray, o: Int): String =
        "${b[o].toInt() and 0xFF}.${b[o + 1].toInt() and 0xFF}.${b[o + 2].toInt() and 0xFF}.${b[o + 3].toInt() and 0xFF}"
}
