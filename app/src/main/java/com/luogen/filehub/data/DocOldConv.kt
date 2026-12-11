package com.luogen.filehub.data

import java.io.File

/**
 * 旧版 .doc（Word 97-2003）二进制解析：CFB 复合文档 → WordDocument 流 → 片段表（piece table）取正文。
 * 文字、段落、表格结构能还原；字符级样式（加粗/字号）不做，属于有意的取舍。
 */
internal object DocOldConv {

    fun html(f: File): String {
        if (f.length() > 64L * 1024 * 1024) throw IllegalStateException("旧版 Word 文档超过 64 MB，手机内存放不下")
        val bytes = f.readBytes()
        val zip = Cfb.open(bytes) ?: throw IllegalStateException("不是 Word 复合文档（CFB）结构")
        val wd = zip["WordDocument"] ?: throw IllegalStateException("里面没有 WordDocument 流")
        val flags = u16(wd, 0x0A)
        val tableName = if ((flags and 0x0200) != 0) "1Table" else "0Table"
        val table = zip[tableName] ?: zip["1Table"] ?: zip["0Table"]
        val text = try {
            pieceText(wd, table)
        } catch (_: Throwable) { null } ?: fallbackText(wd)
        val body = toHtml(text)
        return DocHtml.htmlShell(
            f.name,
            body.ifBlank { "<p style=\"color:#8a94a6\">没从这份 .doc 里读出文字（可能正文全是图片或扫描件）</p>" },
            null
        )
    }

    private fun u16(b: ByteArray, o: Int): Int =
        if (o + 2 > b.size) 0 else ((b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8))

    private fun u32(b: ByteArray, o: Int): Long =
        if (o + 4 > b.size) 0 else ((b[o].toLong() and 0xFF) or ((b[o + 1].toLong() and 0xFF) shl 8) or
            ((b[o + 2].toLong() and 0xFF) shl 16) or ((b[o + 3].toLong() and 0xFF) shl 24))

    private fun pieceText(wd: ByteArray, table: ByteArray?): String? {
        if (table == null) return null
        val fcClx = u32(wd, 0x01A2).toInt()
        val lcbClx = u32(wd, 0x01A6).toInt()
        if (fcClx <= 0 || lcbClx <= 0 || fcClx + lcbClx > table.size) return null
        var p = fcClx
        val end = fcClx + lcbClx
        // 跳过 Prc（0x01）
        while (p < end && table[p].toInt() == 0x01) {
            val cb = u16(table, p + 1)
            p += 3 + cb
        }
        if (p >= end || table[p].toInt() != 0x02) return null
        val lcb = u32(table, p + 1).toInt()
        var q = p + 5
        val n = (lcb - 4) / 12
        if (n <= 0) return null
        val cps = IntArray(n + 1) { u32(table, q + it * 4).toInt() }
        var pd = q + (n + 1) * 4
        val sb = StringBuilder()
        for (i in 0 until n) {
            val pcd = pd + i * 8
            if (pcd + 8 > table.size) break
            val fcRaw = u32(table, pcd + 2)
            val chars = (cps[i + 1] - cps[i]).coerceIn(0, 400000)
            if (chars <= 0) continue
            if ((fcRaw and 0x40000000L) != 0L) {
                val off = ((fcRaw and 0x3FFFFFFFL) / 2).toInt()
                for (k in 0 until chars) {
                    val idx = off + k
                    if (idx >= wd.size) break
                    sb.append((wd[idx].toInt() and 0xFF).toChar())
                }
            } else {
                val off = fcRaw.toInt()
                for (k in 0 until chars) {
                    val idx = off + k * 2
                    if (idx + 1 >= wd.size) break
                    sbb2(sb, wd, idx)
                }
            }
        }
        return sb.toString()
    }

    private fun sbb2(sb: StringBuilder, b: ByteArray, idx: Int) {
        val ch = ((b[idx].toInt() and 0xFF) or ((b[idx + 1].toInt() and 0xFF) shl 8)).toChar()
        sb.append(ch)
    }

    private fun fallbackText(wd: ByteArray): String {
        val fcMin = u32(wd, 0x18).toInt()
        val ccpText = u32(wd, 0x4C).toInt()
        if (fcMin <= 0 || ccpText <= 0) return ""
        val sb = StringBuilder()
        for (k in 0 until ccpText.coerceAtMost(2_000_000)) {
            val idx = fcMin + k * 2
            if (idx + 1 >= wd.size) break
            sbb2(sb, wd, idx)
        }
        return sb.toString()
    }

    private fun toHtml(t: String): String {
        val sb = StringBuilder()
        val para = StringBuilder()
        var inTable = false

        fun flushPara() {
            val c = para.toString().trim()
            para.setLength(0)
            if (c.isEmpty()) return
            when {
                inTable -> sb.append(esc(c)).append("<br>")
                else -> sb.append("<p>").append(esc(c)).append("</p>")
            }
        }

        var i = 0
        while (i < t.length) {
            val c = t[i]
            when {
                c == '\r' -> { flushPara(); i++ }
                c == '\u0007' -> {
                    flushPara()
                    if (!inTable) { sb.append("<table><tr><td>"); inTable = true } else sb.append("</td><td>")
                    if (i + 1 < t.length && t[i + 1] == '\u0007') { sb.append("</td></tr>"); i++ }
                    i++
                }
                c == '\u000B' -> { para.append("<br>"); i++ }
                c == '\u000C' -> i++
                c == '\u0013' || c == '\u0014' || c == '\u0015' -> i++
                c == '\u0001' || c == '\u0002' || c == '\u0003' || c == '\u0004' || c == '\u0005' || c == '\u0008' -> i++
                else -> { para.append(c); i++ }
            }
        }
        flushPara()
        if (inTable) sb.append("</table>")
        return sb.toString()
    }

    private fun esc(s: String) = DocHtml.esc(s)
}

/** 极简 CFB（OLE2 复合文档）读取，只取流内容 */
internal object Cfb {

    fun open(file: ByteArray): Map<String, ByteArray>? {
        if (file.size < 512) return null
        if ((file[0].toInt() and 0xFF) != 0xD0 || (file[1].toInt() and 0xFF) != 0xCF) return null
        val sectorSize = 1 shl le16(file, 0x1E)
        val miniSize = 1 shl le16(file, 0x20)
        if (sectorSize < 128 || sectorSize > 65536) return null
        val numFat = le32(file, 0x2C).toInt()
        val dirStart = le32(file, 0x30).toInt()
        val miniCutoff = le32(file, 0x38).toInt()
        val miniFatStart = le32(file, 0x3C).toInt()
        val numMiniFat = le32(file, 0x40).toInt()
        val difatStart = le32(file, 0x44).toInt()
        val totalSectors = (file.size / sectorSize) + 1

        fun sectorOff(s: Int): Int = (s + 1) * sectorSize

        // DIFAT → FAT 扇区号
        val fatSectors = ArrayList<Int>()
        for (k in 0 until 109) {
            val v = le32(file, 0x4C + k * 4).toInt()
            if (v in 0 until totalSectors) fatSectors.add(v)
        }
        var ds = difatStart
        var guard = 0
        while (ds in 0 until totalSectors && guard < 100000 && fatSectors.size < numFat + 109) {
            val base = sectorOff(ds)
            if (base + sectorSize > file.size) break
            val per = sectorSize / 4 - 1
            for (k in 0 until per) {
                val v = le32(file, base + k * 4).toInt()
                if (v in 0 until totalSectors) fatSectors.add(v)
            }
            ds = le32(file, base + per * 4).toInt()
            guard++
        }

        val fat = ArrayList<Int>(fatSectors.size * (sectorSize / 4) + 8)
        for (fs in fatSectors) {
            val base = sectorOff(fs)
            if (base < 0 || base + sectorSize > file.size) continue
            for (j in 0 until sectorSize / 4) fat.add(le32(file, base + j * 4).toInt())
        }
        if (fat.isEmpty()) return null

        fun chain(start: Int, table: List<Int>): List<Int> {
            val res = ArrayList<Int>()
            var s = start
            var g = 0
            while (s in 0 until table.size && g < 1 shl 18) {
                res.add(s); s = table[s]; g++
            }
            return res
        }

        fun readNormal(start: Int, size: Int, unit: Int, src: ByteArray, table: List<Int>): ByteArray {
            if (size <= 0) return ByteArray(0)
            val cap = minOf(size, 96 * 1024 * 1024)
            val out = ByteArray(cap)
            var p = 0
            for (s in chain(start, table)) {
                val base = if (unit == sectorSize) sectorOff(s) else s * unit
                if (base < 0 || base >= src.size) break
                val len = minOf(unit, src.size - base, out.size - p)
                if (len <= 0) break
                System.arraycopy(src, base, out, p, len)
                p += len
                if (p >= out.size) break
            }
            return if (p == out.size) out else out.copyOf(p)
        }

        // 目录：先按链算长度，避免一次性申请大块内存
        val dirChain = chain(dirStart, fat)
        val dirBytes = readNormal(dirStart, dirChain.size * sectorSize, sectorSize, file, fat)
        if (dirBytes.isEmpty()) return null
        data class Ent(val name: String, val type: Int, val start: Int, val size: Int)
        val entries = ArrayList<Ent>()
        var idx = 0
        while (idx + 128 <= dirBytes.size) {
            val b = idx
            val nameLen = le16(dirBytes, b + 0x40)
            val type = dirBytes[b + 0x42].toInt() and 0xFF
            val start = le32(dirBytes, b + 0x74).toInt()
            val size = le32(dirBytes, b + 0x78).toInt()
            val name = if (nameLen in 2..64) {
                val sb = StringBuilder()
                var k = 0
                while (k < nameLen - 2) {
                    sb.append(((dirBytes[b + k].toInt() and 0xFF) or ((dirBytes[b + k + 1].toInt() and 0xFF) shl 8)).toChar())
                    k += 2
                }
                sb.toString()
            } else ""
            entries.add(Ent(name, type, start, size))
            idx += 128
        }
        val root = entries.firstOrNull { it.type == 5 } ?: return null
        val miniStream = if (root.start >= 0 && root.size > 0)
            readNormal(root.start, root.size, sectorSize, file, fat) else ByteArray(0)

        val miniFat = ArrayList<Int>()
        if (miniFatStart >= 0 && numMiniFat > 0) {
            val mf = readNormal(miniFatStart, numMiniFat * sectorSize, sectorSize, file, fat)
            var p = 0
            while (p + 4 <= mf.size) { miniFat.add(le32(mf, p).toInt()); p += 4 }
        }

        val result = HashMap<String, ByteArray>()
        for (e in entries) {
            if (e.type != 2 || e.size <= 0) continue
            val data = if (e.size < miniCutoff && miniFat.isNotEmpty())
                readNormal(e.start, e.size, miniSize, miniStream, miniFat)
            else readNormal(e.start, e.size, sectorSize, file, fat)
            if (data.isNotEmpty()) result[e.name] = data
        }
        return result
    }

    private fun le16(b: ByteArray, o: Int): Int =
        if (o + 2 > b.size) 0 else ((b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8))

    private fun le32(b: ByteArray, o: Int): Long =
        if (o + 4 > b.size) 0 else ((b[o].toLong() and 0xFF) or ((b[o + 1].toLong() and 0xFF) shl 8) or
            ((b[o + 2].toLong() and 0xFF) shl 16) or ((b[o + 3].toLong() and 0xFF) shl 24))
}
