package com.luogen.filehub.data

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

data class IsoEntry(
    val path: String,
    val size: Long,
    val isDir: Boolean,
    val lba: Long,
    val dataLen: Long
)

/** 轻量 ISO9660 / Joliet 读取器，用于浏览与解压 .iso 镜像 */
class Iso9660(private val file: File) {

    private val raf = RandomAccessFile(file, "r")
    // 普通数据盘 2048；PS1/PS2 等 2352 裸扇区镜像也能直接读
    private val sectorSize: Int = detectSectorSize(file) ?: 2048
    // 2352/2336 裸扇区前面有同步头；真正的 2048 用户数据要跳过 16/8 字节
    private val dataOff: Int = when (sectorSize) { 2352 -> 16; 2336 -> 8; else -> 0 }
    private var joliet = false
    private var rootLba = 0L
    private var rootLen = 0L

    /** 镜像起点偏移：.iso 是 0；.img / .nrg / 带引导头的光盘镜像里 ISO 结构可能往后偏 */
    private val base: Long = detectBase(file) ?: 0L

    init {
        if (detectBase(file) == null) throw IllegalArgumentException("不是有效的 ISO/光盘镜像")
        parseVolume()
    }

    companion object {
        /** 2352/2336 裸扇区光盘：PVD 仍在第 16 个扇区，只是每扇区长度不同 */
        fun detectSectorSize(file: File): Int? {
            try {
                RandomAccessFile(file, "r").use { f ->
                    val len = f.length()
                    val head = ByteArray(5)
                    for (ss in intArrayOf(2352, 2336, 2048)) {
                        if (len < 17L * ss) continue
                        f.seek(16L * ss + (if (ss == 2352) 16 else if (ss == 2336) 8 else 0) + 1)
                        if (f.read(head) == 5 && String(head, 0, 5, Charsets.US_ASCII) == "CD001") return ss
                    }
                }
            } catch (_: Throwable) {}
            return null
        }

        /** 在文件里找 ISO9660 的卷描述符（第 16 扇区的 "CD001"），找不到返回 null */
        fun detectBase(file: File): Long? {
            try {
                RandomAccessFile(file, "r").use { f ->
                    val len = f.length()
                    if (len < 17L * 2048) return null
                    // 先看标准位置
                    // 必须只读 5 字节：以前申请 6 字节再判断 read()==5，
                    // 正常文件永远读满 6 字节，导致所有标准 ISO 都被判成“不是有效镜像”。
                    val head = ByteArray(5)
                    // 先认普通 2048，再认 2352/2336 裸扇区光盘
                    for (ss in intArrayOf(2048, 2352, 2336)) {
                        if (len < 17L * ss) continue
                        f.seek(16L * ss + (if (ss == 2352) 16 else if (ss == 2336) 8 else 0) + 1)
                        if (f.read(head) == 5 && String(head, 0, 5, Charsets.US_ASCII) == "CD001") return 0L
                    }
                    // 再扫前 32MB 里每个 2048 扇区边界（.img 带 MBR/引导头、混合镜像的情况）
                    val limit = minOf(len - 17L * 2048, 32L * 1024 * 1024)
                    var off = 2048L
                    while (off <= limit) {
                        f.seek(off + 16L * 2048 + 1)
                        if (f.read(head) == 5 && String(head, 0, 5, Charsets.US_ASCII) == "CD001") return off
                        off += 2048
                    }
                }
            } catch (_: Throwable) {
            }
            return null
        }
    }

    private fun u8(b: Byte): Int = b.toInt() and 0xFF
    private fun u32le(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFF) or ((b[off + 1].toLong() and 0xFF) shl 8) or
            ((b[off + 2].toLong() and 0xFF) shl 16) or ((b[off + 3].toLong() and 0xFF) shl 24)

    private fun parseVolume() {
        var primarySet = false
        var jolietSet = false
        for (s in 16..48) {
            val buf = ByteArray(sectorSize)
            raf.seek(base + s.toLong() * sectorSize + dataOff)
            val n = raf.read(buf)
            if (n < 2048) break
            val type = u8(buf[0])
            val id = String(buf, 1, 5, Charsets.US_ASCII)
            if (id != "CD001") {
                // 少数镜像前面多塞了扇区：继续往后找，找到 255 结束符再停
                if (s > 16 && primarySet) continue else continue
            }
            if (type == 1 && !primarySet) {
                rootLba = u32le(buf, 156 + 2)
                rootLen = u32le(buf, 156 + 10)
                primarySet = true
            }
            if (type == 2) {
                val esc = "${u8(buf[88]).toChar()}${u8(buf[89]).toChar()}${u8(buf[90]).toChar()}"
                if (esc.startsWith("%") || esc.startsWith("/")) {
                    rootLba = u32le(buf, 156 + 2)
                    rootLen = u32le(buf, 156 + 10)
                    jolietSet = true
                }
            }
            if (type == 255) break
        }
        if (jolietSet) joliet = true else if (!primarySet) throw IllegalArgumentException("不是有效的 ISO 镜像")
    }

    private fun readDirData(lba: Long, len: Long): ByteArray {
        // 目录长度来自镜像内部，不能直接拿去分配内存；16MB 足够放下真实目录
        if (len <= 0 || len > 16L * 1024 * 1024) return ByteArray(0)
        val out = ByteArray(len.toInt())
        var written = 0
        var sector = lba
        while (written < out.size) {
            raf.seek(base + sector * sectorSize + dataOff)
            val want = minOf(2048, out.size - written)
            var got = 0
            while (got < want) {
                val n = raf.read(out, written + got, want - got)
                if (n <= 0) return out
                got += n
            }
            written += got
            sector++
        }
        return out
    }

    private fun decodeName(buf: ByteArray, off: Int, len: Int): String {
        if (joliet) {
            val sb = StringBuilder()
            var i = 0
            while (i + 1 < len) {
                val c = ((buf[off + i].toInt() and 0xFF) shl 8) or (buf[off + i + 1].toInt() and 0xFF)
                if (c != 0) sb.append(c.toChar())
                i += 2
            }
            return sb.toString()
        }
        // 非 Joliet 的 ISO 里，中文名常见是按 GBK 字节直接写进目录项；
        // 纯 ASCII 仍按 ASCII，有高位字节才按 GB18030 试，避免把普通英文盘解坏。
        return try {
            val hasHigh = (0 until len).any { (buf[off + it].toInt() and 0xFF) >= 0x80 }
            if (hasHigh) String(buf, off, len, java.nio.charset.Charset.forName("GB18030"))
            else String(buf, off, len, Charsets.US_ASCII)
        } catch (_: Throwable) {
            String(buf, off, len, Charsets.US_ASCII)
        }
    }

    fun listAll(): List<IsoEntry> {
        val out = ArrayList<IsoEntry>()
        val visited = HashSet<Long>()
        walk(rootLba, rootLen, "", out, visited, 0)
        return out
    }

    private fun walk(lba: Long, len: Long, prefix: String, out: MutableList<IsoEntry>, visited: MutableSet<Long>, depth: Int) {
        if (depth > 12 || !visited.add(lba)) return
        val data = readDirData(lba, len)
        var pos = 0
        val children = ArrayList<Triple<String, Triple<Long, Long, Boolean>, Long>>()
        while (pos + 33 < data.size) {
            val recLen = u8(data[pos])
            if (recLen == 0) {
                // 跳到下一个扇区边界
                // 缓冲区里始终是 2048 字节用户数据；物理扇区 2352/2336 已在 readDirData 里剥离
                val next = ((pos / 2048) + 1) * 2048
                if (next >= data.size) break
                pos = next
                continue
            }
            if (pos + recLen > data.size) break
            val ext = u32le(data, pos + 2)
            val dLen = u32le(data, pos + 10)
            val flags = u8(data[pos + 25])
            val nameLen = u8(data[pos + 32])
            val nameStart = pos + 33
            if (nameStart + nameLen <= data.size) {
                var name = decodeName(data, nameStart, nameLen)
                if (name != "\u0000" && name != "\u0001") {
                    name = name.substringBefore(';')
                    if (name.endsWith(".")) name = name.dropLast(1)
                    if (name.isNotEmpty()) {
                        val isDir = (flags and 0x02) != 0
                        children.add(Triple(name, Triple(ext, dLen, isDir), dLen))
                    }
                }
            }
            pos += recLen
        }
        children.forEach { (name, info, _) ->
            val ext = info.first
            val dLen = info.second
            val isDir = info.third
            val path = if (prefix.isEmpty()) name else "$prefix/$name"
            out.add(IsoEntry(path, if (isDir) 0L else dLen, isDir, ext, dLen))
            if (isDir) walk(ext, dLen, path, out, visited, depth + 1)
        }
    }

    fun extractTo(entry: IsoEntry, target: File): Boolean {
        FileOutputStream(target).use { fos ->
            var left = entry.dataLen
            var sector = entry.lba
            val buf = ByteArray(2048)
            while (left > 0) {
                // 2352/2336 裸扇区必须每 2048 字节用户数据后跳过同步头/ECC，
                // 不能把整个文件当成连续字节流读。
                raf.seek(base + sector * sectorSize + dataOff)
                val want = minOf(left, 2048L).toInt()
                var got = 0
                while (got < want) {
                    val n = raf.read(buf, got, want - got)
                    if (n <= 0) {
                        try { target.delete() } catch (_: Throwable) {}
                        return false
                    }
                    got += n
                }
                fos.write(buf, 0, got)
                left -= got
                sector++
            }
        }
        return true
    }

    fun close() {
        try { raf.close() } catch (_: Throwable) {}
    }
}
