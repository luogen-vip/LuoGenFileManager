package com.luogen.filehub.data

import android.content.Context
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipFile

/**
 * 第三批预览引擎：这一批不靠“当文本显示”，而是真读二进制结构，
 * 把里面能看懂的信息排成页面 —— 苹果 plist/描述文件、Windows PE/快捷方式、
 * RPM 包、BT 种子、Sketch 设计稿、iWork 文稿、OFD 版式文档、WebAssembly 模块。
 */
object FormatMore {

    val EXT = setOf(
        "plist", "bplist", "mobileprovision", "provisionprofile", "entitlements",
        "exe", "dll", "sys", "ocx", "cpl", "drv", "scr", "mui", "efi",
        "lnk", "rpm", "srpm", "torrent", "sketch", "pages", "numbers", "keynote",
        "ofd", "wasm", "db"
    ) + FormatMore2.EXT + FormatMore3.EXT + FormatMore4.EXT + FormatMore5.EXT + FormatMore6.EXT

    /** 这些放进「文档」分类：本身是可读内容的容器，不是纯二进制程序 */
    val DOC_EXT = setOf(
        "plist", "bplist", "mobileprovision", "provisionprofile", "entitlements",
        "lnk", "torrent", "sketch", "pages", "numbers", "keynote", "ofd", "wasm"
    ) + FormatMore3.DOC_EXT + FormatMore4.DOC_EXT + FormatMore5.DOC_EXT

    fun supports(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in EXT

    fun page(ctx: Context, f: File): File? =
        FormatMore2.page(ctx, f) ?: FormatMore3.page(ctx, f) ?: FormatMore4.page(ctx, f)
            ?: FormatMore5.page(ctx, f) ?: FormatMore6.page(ctx, f) ?: try {
        when (f.name.substringAfterLast('.', "").lowercase()) {
            "plist", "bplist", "entitlements" -> plistPage(ctx, f)
            "mobileprovision", "provisionprofile" -> provisionPage(ctx, f)
            "exe", "dll", "sys", "ocx", "cpl", "drv", "scr", "mui", "efi" -> pePage(ctx, f)
            "lnk" -> lnkPage(ctx, f)
            "rpm", "srpm" -> rpmPage(ctx, f)
            "torrent" -> torrentPage(ctx, f)
            "sketch" -> sketchPage(ctx, f)
            "pages", "numbers", "keynote" -> iworkPage(ctx, f)
            "ofd" -> ofdPage(ctx, f)
            "wasm" -> wasmPage(ctx, f)
            else -> null
        }
    } catch (_: Throwable) {
        null
    }

    private fun esc(s: String): String = DocHtml.esc(s)

    private fun save(ctx: Context, f: File, tag: String, title: String, body: String, note: String?): File {
        val html = DocHtml.htmlShell(title, body, note)
        val dir = File(ctx.cacheDir, "fmt").apply { mkdirs() }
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

    // ======================= 苹果 plist =======================

    private fun plistPage(ctx: Context, f: File): File {
        val bytes = TextRead.bytes(f, 8 * 1024 * 1024)
            ?: return save(ctx, f, "plist", f.name, "<p>属性列表文件读取失败或超过 8 MB。</p>", null)
        val isBin = bytes.size > 40 && String(bytes, 0, 8) == "bplist00"
        val body = StringBuilder()
        if (isBin) {
            body.append("<p class=\"ph\">二进制属性列表（bplist），下面是解析出来的内容。</p>")
            val text = try { BPlist(bytes).render() } catch (e: Throwable) { "解析失败：" + (e.message ?: e.javaClass.simpleName) }
            body.append("<pre>").append(esc(text)).append("</pre>")
        } else {
            val text = String(bytes, Charsets.UTF_8)
            body.append("<p class=\"ph\">XML 属性列表，下面是原始内容。</p>")
            body.append("<pre>").append(esc(text.take(200000))).append("</pre>")
        }
        return save(ctx, f, "plist", f.name, body.toString(), null)
    }

    /** bplist 解析器：只做「能看懂」的层级展开，不做修改 */
    private class BPlist(private val b: ByteArray) {
        private val offsetSize: Int
        private val refSize: Int
        private val numObjects: Long
        private val top: Long
        private val table: Long

        init {
            val n = b.size
            offsetSize = b[n - 26].toInt() and 0xFF
            refSize = b[n - 25].toInt() and 0xFF
            numObjects = be((n - 24).toLong(), 8)
            top = be((n - 16).toLong(), 8)
            table = be((n - 8).toLong(), 8)
        }

        private fun u8(i: Long): Int = if (i in 0 until b.size.toLong()) b[i.toInt()].toInt() and 0xFF else 0

        private fun be(at: Long, len: Int): Long {
            var v = 0L
            for (i in 0 until len) v = (v shl 8) or u8(at + i).toLong()
            return v
        }

        private fun at(obj: Long): Long {
            if (obj < 0 || obj >= numObjects) return 0
            return be(table + obj * offsetSize, offsetSize)
        }

        private fun lenOf(info: Int, off: Long): Pair<Long, Long> {
            if (info != 0xF) return info.toLong() to (off + 1)
            val m = u8(off + 1)
            val n = 1 shl (m and 0xF)
            var v = 0L
            for (i in 0 until n) v = (v shl 8) or u8(off + 2 + i).toLong()
            return v to (off + 2 + n)
        }

        fun render(): String {
            val sb = StringBuilder()
            walk(top, 0, sb, 0)
            return sb.toString()
        }

        private fun walk(obj: Long, depth: Int, sb: StringBuilder, budgetRef: Int): Int {
            var budget = budgetRef
            if (depth > 30 || budget > 20000) return budget
            val off = at(obj)
            val marker = u8(off)
            val type = marker ushr 4
            val info = marker and 0xF
            when (type) {
                0x0 -> sb.append(
                    when (info) {
                        0x8 -> "false"
                        0x9 -> "true"
                        else -> "null"
                    }
                )
                0x1 -> {
                    val n = 1 shl info
                    var v = 0L
                    for (i in 0 until n) v = (v shl 8) or u8(off + 1 + i).toLong()
                    sb.append(v)
                }
                0x2 -> {
                    val n = 1 shl info
                    var v = 0.0
                    if (n == 4) {
                        v = java.lang.Float.intBitsToFloat(be(off + 1, 4).toInt()).toDouble()
                    } else {
                        v = java.lang.Double.longBitsToDouble(be(off + 1, 8))
                    }
                    sb.append(v)
                }
                0x3 -> {
                    val sec = java.lang.Double.longBitsToDouble(be(off + 1, 8))
                    val ms = (sec + 978307200.0) * 1000.0
                    sb.append(java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date(ms.toLong())))
                }
                0x4 -> {
                    val (len, p) = lenOf(info, off)
                    sb.append("&lt;").append(len).append(" 字节数据 ")
                    val take = minOf(len, 16L)
                    for (i in 0 until take) sb.append(String.format("%02X ", u8(p + i)))
                    if (len > 16) sb.append("…")
                    sb.append("&gt;")
                }
                0x5 -> {
                    val (len, p) = lenOf(info, off)
                    val s = StringBuilder()
                    for (i in 0 until minOf(len, 4096L)) s.append(u8(p + i).toChar())
                    sb.append(esc(s.toString()))
                }
                0x6 -> {
                    val (len, p) = lenOf(info, off)
                    val s = StringBuilder()
                    for (i in 0 until minOf(len, 4096L)) {
                        val c = (u8(p + i * 2) shl 8) or u8(p + i * 2 + 1)
                        s.append(c.toChar())
                    }
                    sb.append(esc(s.toString()))
                }
                0xA -> {
                    val (cnt, p) = lenOf(info, off)
                    val n = minOf(cnt, 500L)
                    sb.append("[\n")
                    for (i in 0 until n) {
                        sb.append("  ".repeat(depth + 1)).append("- ")
                        budget = walk(be(p + i * refSize, refSize), depth + 1, sb, budget + 1)
                        sb.append("\n")
                    }
                    if (cnt > n) sb.append("  ".repeat(depth + 1)).append("… 还有 ").append(cnt - n).append(" 项\n")
                    sb.append("  ".repeat(depth)).append("]")
                }
                0xD -> {
                    val (cnt, p) = lenOf(info, off)
                    val n = minOf(cnt, 500L)
                    sb.append("{\n")
                    for (i in 0 until n) {
                        val keyObj = be(p + i * refSize, refSize)
                        val valObj = be(p + (cnt + i) * refSize, refSize)
                        sb.append("  ".repeat(depth + 1))
                        val ko = at(keyObj)
                        val km = u8(ko)
                        val kt = km ushr 4
                        val kinfo = km and 0xF
                        if (kt == 0x5) {
                            val (kl, kp) = lenOf(kinfo, ko)
                            val ks = StringBuilder()
                            for (j in 0 until minOf(kl, 200L)) ks.append(u8(kp + j).toChar())
                            sb.append(esc(ks.toString()))
                        } else if (kt == 0x6) {
                            val (kl, kp) = lenOf(kinfo, ko)
                            val ks = StringBuilder()
                            for (j in 0 until minOf(kl, 200L)) {
                                ks.append(((u8(kp + j * 2) shl 8) or u8(kp + j * 2 + 1)).toChar())
                            }
                            sb.append(esc(ks.toString()))
                        } else sb.append("key")
                        sb.append(" = ")
                        budget = walk(valObj, depth + 1, sb, budget + 1)
                        sb.append("\n")
                    }
                    if (cnt > n) sb.append("  ".repeat(depth + 1)).append("… 还有 ").append(cnt - n).append(" 项\n")
                    sb.append("  ".repeat(depth)).append("}")
                }
                else -> sb.append("（未支持的对象类型 0x").append(Integer.toHexString(type)).append("）")
            }
            return budget
        }
    }

    private fun provisionPage(ctx: Context, f: File): File {
        val all = TextRead.bytes(f, 32 * 1024 * 1024)
            ?: return save(ctx, f, "provision", f.name, "<p>描述文件超过 32 MB 或读取失败。</p>", null)
        val text = String(all, Charsets.ISO_8859_1)
        val start = text.indexOf("<?xml")
        val body = StringBuilder()
        if (start >= 0) {
            val end = text.indexOf("</plist>", start)
            val cut = if (end > 0) text.substring(start, end + 8) else text.substring(start)
            val fields = listOf("Name", "AppIDName", "TeamName", "TeamIdentifier", "application-identifier",
                "ExpirationDate", "CreationDate", "UUID", "Platform", "get-task-allow", "aps-environment")
            val rows = ArrayList<Pair<String, String>>()
            fields.forEach { k ->
                val re = Regex("<key>" + Regex.escape(k) + "</key>\\s*<([^>/]+)>([^<]*)<")
                val m = re.find(cut)
                if (m != null) {
                    var v = m.groupValues[2].trim()
                    if (k == "ExpirationDate" || k == "CreationDate") v = prettyAppleDate(v, cut)
                    rows.add(k to v)
                } else if (cut.contains("<key>" + k + "</key>")) {
                    val trueRe = Regex("<key>" + Regex.escape(k) + "</key>\\s*<(true|false)/>")
                    trueRe.find(cut)?.let { rows.add(k to it.groupValues[1]) }
                }
            }
            body.append("<p class=\"ph\">iOS/macOS 描述文件（CMS 签名，里面包着一份属性列表）</p>")
            if (rows.isNotEmpty()) body.append(kv(rows))
            body.append("<h4>完整 plist</h4><pre>").append(esc(cut.take(120000))).append("</pre>")
        } else {
            body.append("<p>没有找到内嵌的属性列表，可能是别的类型的签名文件。</p>")
            body.append("<p class=\"ph\">文件头：").append(esc(String(all, 0, minOf(32, all.size), Charsets.ISO_8859_1))).append("</p>")
        }
        return save(ctx, f, "prov", f.name, body.toString(), null)
    }

    private fun prettyAppleDate(raw: String, cut: String): String {
        val re = Regex("<key>" + Regex.escape(if (raw == "CreationDate") "CreationDate" else "ExpirationDate") + "</key>\\s*<date>([^<]+)<")
        val m = re.find(cut) ?: return raw
        return m.groupValues[1] + "（UTC）"
    }

    // ======================= Windows PE =======================

    private fun pePage(ctx: Context, f: File): File {
        RandomAccessFile(f, "r").use { raf ->
            val sb = StringBuilder()
            val rows = ArrayList<Pair<String, String>>()
            val head = ByteArray(64)
            raf.readFully(head)
            val peOff = le(head, 0x3C, 4)
            if (peOff <= 0 || peOff > raf.length() - 24) {
                return save(ctx, f, "pe", f.name, "<p>不是标准的 Windows PE 文件（找不到 PE 头）。</p>", null)
            }
            raf.seek(peOff.toLong())
            val sig = ByteArray(4); raf.readFully(sig)
            if (sig[0] != 0x50.toByte() || sig[1] != 0x45.toByte()) {
                return save(ctx, f, "pe", f.name, "<p>不是标准的 Windows PE 文件（PE 签名不对）。</p>", null)
            }
            val coff = ByteArray(20); raf.readFully(coff)
            val machine = le(coff, 0, 2)
            val sections = le(coff, 2, 2)
            val stamp = le(coff, 4, 4)
            val optSize = le(coff, 16, 2)
            val chars = le(coff, 18, 2)
            val opt = ByteArray(optSize.coerceAtMost(512)); raf.readFully(opt, 0, opt.size)
            val magic = le(opt, 0, 2)
            val entry = le(opt, 16, 4)
            val imageBase = if (magic == 0x20B) leLong(opt, 24) else le(opt, 28, 4).toLong()
            val subsystem = le(opt, if (magic == 0x20B) 68 else 68, 2)
            val dllChars = le(opt, if (magic == 0x20B) 70 else 70, 2)
            val dirCount = le(opt, if (magic == 0x20B) 108 else 92, 4)
            val dirBase = if (magic == 0x20B) 112 else 96
            fun dir(i: Int): Pair<Long, Long> =
                if (i < dirCount && dirBase + i * 8 + 8 <= opt.size)
                    le(opt, dirBase + i * 8, 4).toLong() to le(opt, dirBase + i * 8 + 4, 4).toLong()
                else 0L to 0L

            val machineName = when (machine) {
                0x14c -> "x86（32 位 Intel）"
                0x8664 -> "x64（AMD64）"
                0xAA64 -> "ARM64"
                0x1c0, 0x1c4 -> "ARM"
                0x200 -> "IA64"
                0x5064 -> "RISC-V"
                else -> "0x" + Integer.toHexString(machine)
            }
            val subName = when (subsystem) {
                1 -> "原生（驱动）"
                2 -> "Windows 图形界面（GUI）"
                3 -> "控制台（CUI）"
                7 -> "POSIX 控制台"
                9 -> "Windows CE"
                10 -> "EFI 应用"
                11 -> "EFI 引导服务驱动"
                12 -> "EFI 运行期驱动"
                14 -> "Xbox"
                16 -> "Windows 引导应用"
                else -> subsystem.toString()
            }
            rows.add("类型" to when {
                (chars and 0x2000) != 0 -> "动态链接库 DLL"
                (chars and 0x0002) != 0 -> "可执行程序 EXE"
                (chars and 0x1000) != 0 -> "系统文件 SYS"
                else -> "PE 模块"
            })
            rows.add("架构" to machineName)
            rows.add("子系统" to subName)
            rows.add("区段数量" to sections.toString())
            rows.add("入口点" to ("0x" + java.lang.Long.toHexString(entry.toLong())))
            rows.add("映像基址" to ("0x" + java.lang.Long.toHexString(imageBase)))
            rows.add("编译时间" to java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(stamp.toLong() * 1000)))
            val comDir = dir(14)
            if (comDir.first != 0L) rows.add(".NET 程序" to "是（托管程序，含 CLR 头）") else rows.add(".NET 程序" to "否（原生代码）")
            if ((dllChars and 0x0040) != 0) rows.add("ASLR" to "已启用")
            if ((dllChars and 0x0100) != 0) rows.add("DEP/NX" to "已启用")
            sb.append("<h3>").append(esc(f.name)).append("</h3>")
            sb.append(kv(rows))

            // 区段表
            val secTable = StringBuilder("<table><tr><th>区段</th><th>虚拟地址</th><th>虚拟大小</th><th>文件偏移</th><th>文件大小</th></tr>")
            val secStart = peOff + 24 + optSize
            val secData = ByteArray(sections.coerceAtMost(96) * 40)
            raf.seek(secStart.toLong())
            raf.readFully(secData, 0, minOf(secData.size, (raf.length() - secStart).toInt().coerceAtLeast(0)))
            for (i in 0 until minOf(sections, 40)) {
                val p = i * 40
                if (p + 40 > secData.size) break
                var nm = ""
                for (j in 0 until 8) {
                    val c = secData[p + j].toInt() and 0xFF
                    if (c == 0) break
                    nm += c.toChar()
                }
                val vsize = le(secData, p + 8, 4)
                val vaddr = le(secData, p + 12, 4)
                val rawSize = le(secData, p + 16, 4)
                val rawPtr = le(secData, p + 20, 4)
                secTable.append("<tr><td>").append(esc(nm)).append("</td><td>0x")
                    .append(java.lang.Long.toHexString(vaddr.toLong())).append("</td><td>").append(vsize)
                    .append("</td><td>0x").append(java.lang.Long.toHexString(rawPtr.toLong()))
                    .append("</td><td>").append(rawSize).append("</td></tr>")
            }
            sb.append("<h4>区段</h4>").append(secTable.append("</table>"))

            // 导入的 DLL
            val importDir = dir(1)
            if (importDir.first != 0L && importDir.second > 0) {
                val offs = rvaToOff(importDir.first, secData, sections, optSize, magic)
                if (offs > 0) {
                    val list = ArrayList<String>()
                    var i = 0
                    while (i < 128) {
                        // 每个描述符都必须按表位置读：读完名字后文件指针已经跑到字符串区了，
                        // 以前直接接着 read 会把名字区当成下一条描述符，读出一堆乱码
                        raf.seek(offs + i * 20L)
                        val ent = ByteArray(20)
                        if (raf.read(ent) < 20) break
                        val nameRva = le(ent, 12, 4)
                        if (nameRva == 0) break
                        val nOff = rvaToOff(nameRva.toLong(), secData, sections, optSize, magic)
                        if (nOff > 0) {
                            raf.seek(nOff)
                            val buf = ByteArray(128)
                            val n = raf.read(buf)
                            var s = ""
                            for (k in 0 until n) {
                                if (buf[k].toInt() == 0) break
                                s += (buf[k].toInt() and 0xFF).toChar()
                            }
                            dllNameOf(s)?.let { name -> if (!list.contains(name)) list.add(name) }
                        }
                        i++
                    }
                    if (list.isNotEmpty()) {
                        sb.append("<h4>依赖的 DLL（").append(list.size).append(" 个）</h4><pre>")
                            .append(esc(list.joinToString("\n"))).append("</pre>")
                    }
                }
            }

            // 版本信息里的可读字符串
            val verDir = dir(2)
            if (verDir.first != 0L) {
                val offs = rvaToOff(verDir.first, secData, sections, optSize, magic)
                if (offs > 0) {
                    raf.seek(offs)
                    val buf = ByteArray(minOf(4096L, raf.length() - offs).toInt().coerceAtLeast(0))
                    raf.read(buf)
                    val u = String(buf, Charsets.UTF_16LE)
                    val keys = listOf("CompanyName", "FileDescription", "FileVersion", "ProductName", "ProductVersion", "OriginalFilename", "InternalName", "LegalCopyright")
                    val found = ArrayList<Pair<String, String>>()
                    keys.forEach { k ->
                        val idx = u.indexOf(k)
                        if (idx >= 0) {
                            val tail = u.substring(idx + k.length)
                            val raw = tail.trimStart('\u0000', ' ', '\t').takeWhile { it != '\u0000' }.take(160)
                            val v = cleanAscii(raw)
                            if (v.length in 1..120 && v.any { it.isLetterOrDigit() }) found.add(k to v)
                        }
                    }
                    if (found.isNotEmpty()) sb.append("<h4>版本信息</h4>").append(kv(found))
                }
            }
            return save(ctx, f, "pe", f.name, sb.toString(), "PE 结构解析：架构、子系统、区段、依赖库都是直接读文件头得到的")
        }
    }

    private fun rvaToOff(rva: Long, secData: ByteArray, sections: Int, optSize: Int, magic: Int): Long {
        for (i in 0 until minOf(sections, 40)) {
            val p = i * 40
            if (p + 40 > secData.size) break
            val vaddr = le(secData, p + 12, 4).toLong()
            val vsize = le(secData, p + 8, 4).toLong()
            val rawPtr = le(secData, p + 20, 4).toLong()
            val rawSize = le(secData, p + 16, 4).toLong()
            val span = maxOf(vsize, rawSize)
            if (rva >= vaddr && rva < vaddr + span) return rawPtr + (rva - vaddr)
        }
        return 0
    }

    // ======================= Windows 快捷方式 =======================

    private fun lnkPage(ctx: Context, f: File): File {
        val b = TextRead.bytes(f, 8 * 1024 * 1024)
            ?: return save(ctx, f, "lnk", f.name, "<p>快捷方式文件超过 8 MB 或读取失败。</p>", null)
        if (b.size < 76) return save(ctx, f, "lnk", f.name, "<p>不是有效的快捷方式文件。</p>", null)
        val flags = le(b, 0x14, 4)
        val rows = ArrayList<Pair<String, String>>()
        rows.add("文件类型" to "Windows 快捷方式（.lnk）")
        var pos = 76
        if ((flags and 0x1) != 0) {
            // 有目标 ID 列表：先跳过
            if (pos + 2 <= b.size) {
                val sz = le(b, pos, 2)
                pos += 2 + sz
            }
        }
        if ((flags and 0x2) != 0 && pos + 0x1C <= b.size) {
            val liSize = le(b, pos, 4)
            val liFlags = le(b, pos + 8, 4)
            val volOff = le(b, pos + 12, 4)
            val baseOff = le(b, pos + 16, 4)
            val netOff = le(b, pos + 20, 4)
            val sufOff = le(b, pos + 24, 4)
            fun cbytes(at: Int, unicode: Boolean): ByteArray {
                if (at < 0 || at >= liSize) return ByteArray(0)
                val end = minOf(pos + liSize, b.size)
                val out = ArrayList<Byte>()
                var i = pos + at
                if (unicode) {
                    while (i + 1 < end) {
                        val c = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
                        if (c == 0) break
                        out.add((c and 0xFF).toByte()); out.add(((c shr 8) and 0xFF).toByte())
                        i += 2
                    }
                } else {
                    while (i < end && b[i].toInt() != 0) { out.add(b[i]); i++ }
                }
                return out.toByteArray()
            }
            fun cstr(at: Int, unicode: Boolean = false): String {
                val raw = cbytes(at, unicode)
                if (raw.isEmpty()) return ""
                return if (unicode) String(raw, Charsets.UTF_16LE)
                else try { String(raw, java.nio.charset.Charset.forName("GB18030")) } catch (_: Throwable) { String(raw, Charsets.ISO_8859_1) }
            }
            if (baseOff > 0) {
                val base = cstr(baseOff)
                val vol = if (volOff in 1 until liSize) {
                    // VolumeID：size/driveType/serial 各 4 字节，VolumeLabelOffset 在 +12。
                    // 若它等于 0x10，则 +16 处再给一个“Unicode 标签偏移”，标签从 VolumeID 起点加该偏移读。
                    val labelOffPos = pos + volOff + 12
                    val labelOff = if (labelOffPos + 4 <= b.size) le(b, labelOffPos, 4) else 0
                    if (labelOff == 0x10) {
                        val uOffPos = pos + volOff + 16
                        val uOff = if (uOffPos + 4 <= b.size) le(b, uOffPos, 4) else 0
                        if (uOff > 0) cstr(volOff + uOff, unicode = true) else ""
                    } else if (labelOff > 0) cstr(volOff + labelOff) else ""
                } else ""
                val suf = if (sufOff > 0) cstr(sufOff) else ""
                if (base.isNotBlank()) rows.add("目标程序" to (base + suf))
                if (vol.isNotBlank()) rows.add("所在磁盘" to vol)
            }
            if (netOff > 0 && netOff + 20 < liSize) {
                val dev = cstr(netOff + 20)
                if (dev.isNotBlank()) rows.add("网络路径" to dev)
            }
            pos += liSize
        }
        if ((flags and 0x4) != 0 && pos + 2 <= b.size) {
            val n = le(b, pos, 2)
            val safeN = minOf(n, 260, ((b.size - pos - 2) / 2).coerceAtLeast(0))
            val s = StringBuilder()
            for (i in 0 until safeN) {
                val c = (b[pos + 2 + i * 2].toInt() and 0xFF) or ((b[pos + 3 + i * 2].toInt() and 0xFF) shl 8)
                if (c == 0) break
                s.append(c.toChar())
            }
            val note = cleanAscii(s.toString())
            if (note.isNotBlank()) rows.add("说明" to note)
        }
        val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
        body.append("<p class=\"ph\">快捷方式只记录“指向哪里”，本身不含程序内容。</p>")
        return save(ctx, f, "lnk", f.name, body.toString(), null)
    }

    // ======================= RPM 包 =======================

    private fun rpmPage(ctx: Context, f: File): File {
        RandomAccessFile(f, "r").use { raf ->
            val lead = ByteArray(96)
            raf.readFully(lead)
            if ((lead[0].toInt() and 0xFF) != 0xED || (lead[1].toInt() and 0xFF) != 0xAB) {
                return save(ctx, f, "rpm", f.name, "<p>不是标准的 RPM 包。</p>", null)
            }
            val rows = ArrayList<Pair<String, String>>()
            rows.add("格式" to "RPM 包（RedHat / CentOS / Fedora / openSUSE）")
            rows.add("包版本" to "${lead[4].toInt() and 0xFF}.${lead[5].toInt() and 0xFF}")
            val sigStart = 96L
            raf.seek(sigStart + 8)
            val sigIndex = ByteArray(8); raf.readFully(sigIndex)
            val sigN = le(sigIndex, 0, 4)
            val sigSize = le(sigIndex, 4, 4)
            val mainStart = sigStart + 16 + sigN * 16L + sigSize
            val pad = (8 - (mainStart % 8)) % 8
            raf.seek(mainStart + pad)
            val hdr = ByteArray(16); raf.readFully(hdr)
            val n = le(hdr, 8, 4)
            val store = le(hdr, 12, 4)
            // 头部计数/存储区长度直接来自文件：不设上限，畸形包能让 ByteArray 申请几个 GB
            if (n !in 1L..1_000_000L || store !in 1L..(64L * 1024 * 1024)) {
                return save(ctx, f, "rpm", f.name, "<p>RPM 头部长度异常，可能已损坏。</p>", null)
            }
            val idx = ByteArray((n * 16).toInt())
            raf.readFully(idx)
            val data = ByteArray(store.toInt())
            raf.readFully(data)

            fun tagStr(tag: Int): String? {
                for (i in 0 until n) {
                    val p = i * 16
                    val t = le(idx, p, 4)
                    if (t != tag) continue
                    val type = le(idx, p + 4, 4)
                    val off = le(idx, p + 8, 4)
                    val cnt = le(idx, p + 12, 4)
                    if (off < 0 || off >= data.size) return null
                    if (type == 6 || type == 8 || type == 9) {
                        val sb = StringBuilder()
                        var k = off
                        while (k < data.size && data[k].toInt() != 0) {
                            sb.append((data[k].toInt() and 0xFF).toChar())
                            k++
                        }
                        return sb.toString()
                    }
                }
                return null
            }
            fun tagInt(tag: Int): Long? {
                for (i in 0 until n) {
                    val p = i * 16
                    if (le(idx, p, 4) != tag) continue
                    val type = le(idx, p + 4, 4)
                    val off = le(idx, p + 8, 4)
                    return when (type) {
                        4 -> if (off + 4 <= data.size) le(data, off, 4).toLong() else null
                        3 -> if (off + 2 <= data.size) le(data, off, 2).toLong() else null
                        else -> null
                    }
                }
                return null
            }
            fun tagCount(tag: Int): Int {
                for (i in 0 until n) {
                    val p = i * 16
                    if (le(idx, p, 4) != tag) continue
                    return le(idx, p + 12, 4)
                }
                return 0
            }
            tagStr(1000)?.let { rows.add("包名" to it) }
            val v = tagStr(1001)
            val rel = tagStr(1002)
            if (v != null) rows.add("版本" to (v + (rel?.let { "-$it" } ?: "")))
            tagStr(1022)?.let { rows.add("架构" to it) }
            tagStr(1014)?.let { rows.add("许可证" to it) }
            tagStr(1016)?.let { rows.add("分组" to it) }
            tagStr(1011)?.let { rows.add("厂商" to it) }
            tagStr(1124)?.let { rows.add("载荷格式" to it) }
            tagStr(1125)?.let { rows.add("压缩方式" to it) }
            tagInt(1009)?.let { rows.add("安装后大小" to (it.toString() + " 字节")) }
            tagInt(1006)?.let {
                rows.add("构建时间" to java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(it * 1000)))
            }
            val fileCount = tagCount(1117)
            if (fileCount > 0) rows.add("文件数量" to fileCount.toString())
            tagStr(1004)?.let { rows.add("简介" to it.take(400)) }
            val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
            tagStr(1005)?.let { body.append("<h4>说明</h4><pre>").append(esc(it.take(4000))).append("</pre>") }
            body.append("<p class=\"ph\">RPM 的内容是压缩的 cpio 载荷，这里列出的是包头里的信息（安装包元数据）。</p>")
            return save(ctx, f, "rpm", f.name, body.toString(), null)
        }
    }

    // ======================= BT 种子 =======================

    private fun torrentPage(ctx: Context, f: File): File {
        val b = TextRead.bytes(f, 4 * 1024 * 1024)
            ?: return save(ctx, f, "torrent", f.name, "<p>种子文件超过 4 MB 或读取失败。</p>", null)
        var pos = 0
        fun parse(): Any? {
            if (pos >= b.size) return null
            return when (b[pos].toInt().toChar()) {
                'i' -> {
                    pos++
                    val s = StringBuilder()
                    while (pos < b.size && b[pos].toInt().toChar() != 'e') {
                        s.append(b[pos].toInt().toChar()); pos++
                    }
                    pos++
                    s.toString().toLongOrNull() ?: 0L
                }
                'l' -> {
                    pos++
                    val list = ArrayList<Any?>()
                    while (pos < b.size && b[pos].toInt().toChar() != 'e') list.add(parse())
                    pos++
                    list
                }
                'd' -> {
                    pos++
                    val map = LinkedHashMap<String, Any?>()
                    while (pos < b.size && b[pos].toInt().toChar() != 'e') {
                        val k = parse() as? String ?: break
                        map[k] = parse()
                    }
                    pos++
                    map
                }
                else -> {
                    val s = StringBuilder()
                    while (pos < b.size && b[pos].toInt().toChar() != ':') {
                        s.append(b[pos].toInt().toChar()); pos++
                    }
                    pos++
                    val len = s.toString().toIntOrNull() ?: 0
                    val bytes = b.copyOfRange(pos, minOf(b.size, pos + len))
                    pos += len
                    String(bytes, Charsets.UTF_8)
                }
            }
        }
        val root = parse() as? Map<*, *> ?: return save(ctx, f, "torrent", f.name, "<p>不是有效的种子文件。</p>", null)
        val rows = ArrayList<Pair<String, String>>()
        (root["info"] as? Map<*, *>)?.let { info ->
            (info["name"] as? String)?.let { rows.add("名称" to it) }
            (info["piece length"] as? Long)?.let { rows.add("分块大小" to (it / 1024).toString() + " KB") }
            val files = info["files"] as? List<*>
            if (files != null) {
                rows.add("文件数量" to files.size.toString())
                var total = 0L
                files.forEach { total += ((it as? Map<*, *>)?.get("length") as? Long) ?: 0L }
                rows.add("总大小" to sizeText(total))
            } else {
                (info["length"] as? Long)?.let { rows.add("总大小" to sizeText(it)) }
            }
        }
        (root["announce"] as? String)?.let { rows.add("主 Tracker" to it) }
        (root["comment"] as? String)?.let { rows.add("备注" to it.take(300)) }
        (root["created by"] as? String)?.let { rows.add("制作工具" to it) }
        (root["creation date"] as? Long)?.let {
            rows.add("创建时间" to java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(it * 1000)))
        }
        val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
        val trackers = ArrayList<String>()
        (root["announce-list"] as? List<*>)?.forEach { t ->
            (t as? List<*>)?.forEach { u -> (u as? String)?.let { trackers.add(it) } }
        }
        if (trackers.isNotEmpty()) {
            body.append("<h4>Tracker 列表</h4><pre>").append(esc(trackers.distinct().joinToString("\n"))).append("</pre>")
        }
        val files = ((root["info"] as? Map<*, *>)?.get("files") as? List<*>)
        if (!files.isNullOrEmpty()) {
            body.append("<h4>包含的文件</h4><table><tr><th>文件</th><th>大小</th></tr>")
            files.take(300).forEach { item ->
                val m = item as? Map<*, *>
                val parts = (m?.get("path") as? List<*>)?.joinToString("/") { p -> p?.toString() ?: "" } ?: ""
                val len = (m?.get("length") as? Long) ?: 0L
                body.append("<tr><td>").append(esc(parts)).append("</td><td>").append(sizeText(len)).append("</td></tr>")
            }
            if (files.size > 300) body.append("<tr><td colspan=2>… 还有 ").append(files.size - 300).append(" 个文件</td></tr>")
            body.append("</table>")
        }
        return save(ctx, f, "torrent", f.name, body.toString(), "种子只是索引，本身不含文件内容")
    }

    // ======================= Sketch 设计稿 =======================

    private fun sketchPage(ctx: Context, f: File): File {
        ZipFile(f).use { zf ->
            val names = zf.entries().toList().map { it.name }
            val rows = ArrayList<Pair<String, String>>()
            rows.add("格式" to "Sketch 设计稿（Sketch for macOS）")
            rows.add("条目数量" to names.size.toString())
            val preview = names.firstOrNull { it == "previews/preview.png" || it == "preview.png" }
                ?: names.firstOrNull { it.startsWith("previews/") && it.endsWith(".png") }
            var img = ""
            if (preview != null) {
                val dir = File(ctx.cacheDir, "sketch").apply { mkdirs() }
                val out = File(dir, f.name.hashCode().toString() + "_preview.png")
                zf.getInputStream(zf.getEntry(preview)).use { ins -> out.outputStream().use { ins.copyTo(it) } }
                img = "<p><img src=\"file://" + out.absolutePath + "\"></p>"
            }
            val doc = names.firstOrNull { it == "document.json" }
            var pageNames = emptyList<String>()
            if (doc != null) {
                val text = zf.getInputStream(zf.getEntry(doc)).use { TextRead.prefix(it, 8 * 1024 * 1024) }
                pageNames = Regex("\"name\":\"([^\"]+)\"").findAll(text).map { it.groupValues[1] }
                    .filter { it.length in 1..40 }.distinct().take(40).toList()
            }
            val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows)).append(img)
            if (pageNames.isNotEmpty()) {
                body.append("<h4>画板 / 图层（前 40 个）</h4><ul>")
                pageNames.forEach { body.append("<li>").append(esc(it)).append("</li>") }
                body.append("</ul>")
            }
            body.append("<h4>文件内的条目</h4><pre>")
                .append(esc(names.take(200).joinToString("\n")))
                .append(if (names.size > 200) "\n… 还有 ${names.size - 200} 个" else "")
                .append("</pre>")
            return save(ctx, f, "sketch", f.name, body.toString(), "Sketch 是 zip 容器，这里展示预览图和内部结构")
        }
    }

    // ======================= iWork（Pages / Numbers / Keynote） =======================

    private fun iworkPage(ctx: Context, f: File): File {
        ZipFile(f).use { zf ->
            val names = zf.entries().toList().map { it.name }
            val rows = ArrayList<Pair<String, String>>()
            val kind = when (f.name.substringAfterLast('.', "").lowercase()) {
                "pages" -> "Pages 文稿"
                "numbers" -> "Numbers 表格"
                else -> "Keynote 演示"
            }
            rows.add("格式" to (kind + "（iWork 包）"))
            rows.add("条目数量" to names.size.toString())
            val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
            val imgEntry = names.firstOrNull { it == "preview.jpg" || it == "Preview.jpg" || it == "QuickLook/Preview.jpg" || it == "preview.png" }
            if (imgEntry != null) {
                val dir = File(ctx.cacheDir, "iwork").apply { mkdirs() }
                val out = File(dir, f.name.hashCode().toString() + "_prev." + imgEntry.substringAfterLast('.'))
                zf.getInputStream(zf.getEntry(imgEntry)).use { ins -> out.outputStream().use { ins.copyTo(it) } }
                body.append("<p><img src=\"file://").append(out.absolutePath).append("\"></p>")
            }
            val pdfEntry = names.firstOrNull { it == "QuickLook/Preview.pdf" || it == "QuickLook/Preview.pdf2" }
            if (pdfEntry != null && imgEntry == null) {
                body.append("<p class=\"ph\">包内有预览 PDF：QuickLook/Preview.pdf。点顶部「其它应用」可交给 PDF 阅读器打开。</p>")
            }
            body.append("<h4>包内结构</h4><pre>").append(esc(names.take(200).joinToString("\n")))
            if (names.size > 200) body.append("\n… 还有 ${names.size - 200} 个")
            body.append("</pre>")
            return save(ctx, f, "iwork", f.name, body.toString(), "iWork 文件是 zip 包，正文是私有格式，这里给出预览图和内部结构")
        }
    }

    // ======================= OFD 版式文档 =======================

    private fun ofdPage(ctx: Context, f: File): File {
        ZipFile(f).use { zf ->
            val names = zf.entries().toList().map { it.name }
            val rows = ArrayList<Pair<String, String>>()
            rows.add("格式" to "OFD 版式文档（国产版式文件标准）")
            val pages = names.filter { Regex("(?i)Pages/Page_\\d+/Content\\.xml").containsMatchIn(it) }
            rows.add("页数" to pages.size.toString())
            val ofd = names.firstOrNull { it.equals("OFD.xml", true) }
            var title = ""
            var docType = ""
            if (ofd != null) {
                val t = zf.getInputStream(zf.getEntry(ofd)).use { TextRead.prefix(it, 8 * 1024 * 1024) }
                Regex("<ofd:DocType>([^<]+)<").find(t)?.let { docType = it.groupValues[1] }
                Regex("<ofd:Title>([^<]+)<").find(t)?.let { title = it.groupValues[1] }
            }
            if (title.isNotBlank()) rows.add("标题" to title)
            if (docType.isNotBlank()) rows.add("文档类型" to docType)
            val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
            val text = StringBuilder()
            pages.take(30).forEach { pg ->
                val t = zf.getInputStream(zf.getEntry(pg)).use { TextRead.prefix(it, 8 * 1024 * 1024) }
                Regex("<ofd:TextCode[^>]*>([^<]*)<").findAll(t).forEach { m ->
                    val s = m.groupValues[1].trim()
                    if (s.isNotBlank()) text.append(s).append("\n")
                }
            }
            if (text.isNotBlank()) {
                body.append("<h4>正文文字（前 ").append(minOf(pages.size, 30)).append(" 页）</h4><pre>")
                body.append(esc(text.toString().take(60000))).append("</pre>")
            } else {
                body.append("<p class=\"ph\">这个 OFD 的页面内容不是文字对象（可能是扫描图或矢量图形），所以没有可提取的文字。</p>")
            }
            body.append("<h4>包内结构</h4><pre>").append(esc(names.take(150).joinToString("\n")))
            if (names.size > 150) body.append("\n… 还有 ${names.size - 150} 个")
            body.append("</pre>")
            return save(ctx, f, "ofd", f.name, body.toString(), "OFD 是 zip 容器，正文是 XML 页面描述")
        }
    }

    // ======================= WebAssembly =======================

    private fun wasmPage(ctx: Context, f: File): File {
        val b = TextRead.bytes(f, 64 * 1024 * 1024)
            ?: return save(ctx, f, "wasm", f.name, "<p>WebAssembly 文件超过 64 MB 或读取失败。</p>", null)
        if (b.size < 8 || (b[0].toInt() and 0xFF) != 0x00 || (b[1].toInt() and 0xFF) != 0x61 ||
            (b[2].toInt() and 0xFF) != 0x73 || (b[3].toInt() and 0xFF) != 0x6D
        ) {
            return save(ctx, f, "wasm", f.name, "<p>不是标准的 WebAssembly 模块。</p>", null)
        }
        val rows = ArrayList<Pair<String, String>>()
        rows.add("格式" to "WebAssembly 二进制模块（.wasm）")
        rows.add("版本" to le(b, 4, 4).toString())
        val counts = LinkedHashMap<String, Int>()
        var pos = 8
        var funcCount = 0
        val imports = ArrayList<String>()
        val exports = ArrayList<String>()
        fun uleb(): Long {
            var v = 0L
            var shift = 0
            while (pos < b.size) {
                val x = b[pos].toInt() and 0xFF
                pos++
                v = v or ((x.toLong() and 0x7F) shl shift)
                if ((x and 0x80) == 0) break
                shift += 7
            }
            return v
        }
        fun name(): String {
            val n = uleb().toInt()
            val s = String(b, pos, minOf(n, b.size - pos), Charsets.UTF_8)
            pos += n
            return s
        }
        while (pos + 1 < b.size) {
            val id = b[pos].toInt() and 0xFF
            pos++
            val size = uleb().toInt()
            val end = minOf(b.size, pos + size)
            when (id) {
                0 -> counts["自定义段"] = (counts["自定义段"] ?: 0) + 1
                1 -> {
                    val n = uleb().toInt()
                    counts["类型"] = n
                }
                2 -> {
                    val n = uleb().toInt()
                    counts["导入"] = n
                    repeat(n) {
                        if (pos >= end) return@repeat
                        val m = name()
                        val f = name()
                        val kind = if (pos < end) b[pos].toInt() and 0xFF else 0
                        pos++
                        when (kind) {
                            0 -> uleb()
                            1 -> {
                                if (pos < end && b[pos].toInt() == 0x70) pos++ else uleb()
                                uleb()
                            }
                            2 -> {
                                if (pos < end && b[pos].toInt() == 0x7F) pos++ else uleb()
                                uleb()
                            }
                            3 -> {
                                pos += 2
                            }
                        }
                        if (m.isNotBlank() || f.isNotBlank()) imports.add("$m.$f")
                    }
                }
                3 -> counts["函数"] = uleb().toInt().also { funcCount = it }
                4 -> counts["表格"] = uleb().toInt()
                5 -> counts["内存"] = uleb().toInt()
                6 -> counts["全局变量"] = uleb().toInt()
                7 -> {
                    val n = uleb().toInt()
                    counts["导出"] = n
                    repeat(n) {
                        val nm = name()
                        val kind = if (pos < end) b[pos].toInt() and 0xFF else 0
                        pos++
                        uleb()
                        val k = when (kind) {
                            0 -> "函数"
                            1 -> "表格"
                            2 -> "内存"
                            3 -> "全局"
                            else -> "其它"
                        }
                        exports.add("$nm（$k）")
                    }
                }
                8 -> counts["起始函数"] = 1
                10 -> counts["代码段"] = 1
                11 -> counts["数据段"] = 1
                12 -> counts["数据计数段"] = 1
                else -> counts["段 $id"] = (counts["段 $id"] ?: 0) + 1
            }
            pos = end
        }
        rows.add("函数数量" to funcCount.toString())
        counts.forEach { (k, v) -> if (v > 0 && k != "函数") rows.add(k to v.toString()) }
        val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
        if (imports.isNotEmpty()) {
            body.append("<h4>导入（").append(imports.size).append("）</h4><pre>")
                .append(esc(imports.take(200).joinToString("\n"))).append("</pre>")
        }
        if (exports.isNotEmpty()) {
            body.append("<h4>导出（").append(exports.size).append("）</h4><pre>")
                .append(esc(exports.take(200).joinToString("\n"))).append("</pre>")
        }
        return save(ctx, f, "wasm", f.name, body.toString(), "WASM 是二进制指令格式，这里按段解析出模块结构")
    }

    // ======================= 小工具 =======================

    private fun le(b: ByteArray, off: Int, len: Int): Int {
        var v = 0L
        for (i in 0 until len) {
            if (off + i >= b.size) break
            v = v or ((b[off + i].toLong() and 0xFF) shl (8 * i))
        }
        return v.toInt()
    }

    private fun leLong(b: ByteArray, off: Int): Long {
        var v = 0L
        for (i in 0 until 8) {
            if (off + i >= b.size) break
            v = v or ((b[off + i].toLong() and 0xFF) shl (8 * i))
        }
        return v
    }

    /** 可读 ASCII 清洗：干掉不可打印字节，明显是二进制噪声就直接返回空 */
    internal fun cleanAscii(raw: String): String {
        if (raw.isEmpty()) return ""
        val good = raw.count { it.code in 32..126 }
        if (raw.length > 3 && good.toDouble() / raw.length < 0.75) return ""
        val sb = StringBuilder()
        raw.forEach { c -> if (c.code in 32..126) sb.append(c) else sb.append(' ') }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    /** DLL / 驱动名只认 ASCII 合法名字，其它一律丢掉，避免把数据区读成乱码 */
    internal fun dllNameOf(raw: String): String? {
        val s = cleanAscii(raw)
        if (s.length !in 3..120) return null
        if (s.contains("  ")) return null
        val ok = Regex("^[A-Za-z0-9_.$@#\\- ]+$")
        if (!ok.matches(s)) return null
        val e = s.substringAfterLast('.', "").lowercase()
        return if (e in setOf("dll", "drv", "ocx", "sys", "exe", "cpl", "mui")) s else null
    }

    fun sizeText(n: Long): String {
        val kb = 1024.0
        return when {
            n < 1024 -> "$n B"
            n < 1024 * 1024 -> String.format("%.1f KB", n / kb)
            n < 1024L * 1024 * 1024 -> String.format("%.1f MB", n / (kb * 1024))
            else -> String.format("%.2f GB", n / (kb * 1024 * 1024))
        }
    }

    val LABELS: Map<String, String> = mapOf(
        "plist" to "苹果属性列表 · Plist", "bplist" to "苹果二进制属性列表",
        "mobileprovision" to "iOS 描述文件", "provisionprofile" to "macOS 描述文件",
        "entitlements" to "苹果权限描述",
        "exe" to "Windows 程序 · EXE", "dll" to "Windows 动态库 · DLL",
        "sys" to "Windows 驱动 · SYS", "ocx" to "Windows 控件 · OCX",
        "cpl" to "Windows 控制面板项", "drv" to "Windows 驱动 · DRV",
        "mui" to "Windows 多语言资源", "efi" to "UEFI 固件程序",
        "lnk" to "Windows 快捷方式", "rpm" to "Linux 安装包 · RPM",
        "srpm" to "源码包 · SRPM", "torrent" to "下载种子 · BitTorrent",
        "sketch" to "设计稿 · Sketch", "pages" to "文稿 · Pages",
        "numbers" to "表格 · Numbers", "keynote" to "演示 · Keynote",
        "ofd" to "版式文档 · OFD", "wasm" to "WebAssembly 模块"
    )

    fun labelOf(ext: String): String? =
        LABELS[ext.lowercase()] ?: FormatMore2.labelOf(ext) ?: FormatMore3.labelOf(ext)
            ?: FormatMore4.labelOf(ext) ?: FormatMore5.labelOf(ext) ?: FormatMore6.labelOf(ext)
}
