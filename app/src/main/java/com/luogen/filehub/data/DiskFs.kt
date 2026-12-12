package com.luogen.filehub.data

import java.io.File
import java.io.RandomAccessFile

/**
 * 裸磁盘镜像（.img/.bin/.dd）里最常见的 FAT12/16/32 浏览。
 * 只读、只列目录、按字节解出单个文件；遇到不认识的卷返回 null，交给上层给明确提示，
 * 不会再把整个镜像丢进 BitmapFactory。
 */
object DiskFs {

    data class Ent(val path: String, val size: Long, val isDir: Boolean, val start: Long)

    class Fat(private val f: File, val base: Long = 0L) {
        private val raf = RandomAccessFile(f, "r")
        val bps: Int
        val spc: Int
        val reserved: Int
        val numFats: Int
        val rootEnts: Int
        val fatSize: Int
        val totalSectors: Long
        val rootCluster: Long
        val isFat32: Boolean
        private var isFat12 = false
        private val clusterBytes: Long
        private val fat = ArrayList<Long>()

        init {
            val b = ByteArray(512)
            raf.seek(base)
            raf.readFully(b)
            fun u16(o: Int) = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
            fun u32(o: Int) = (u16(o).toLong()) or (u16(o + 2).toLong() shl 16)
            bps = u16(11)
            spc = b[13].toInt() and 0xFF
            reserved = u16(14)
            numFats = b[16].toInt() and 0xFF
            rootEnts = u16(17)
            totalSectors = if (u16(19) != 0) u16(19).toLong() else u32(32)
            val f16 = u16(22)
            fatSize = if (f16 != 0) f16 else u32(36).toInt()
            rootCluster = u32(44)
            isFat32 = f16 == 0
            val rootDirSectors = if (isFat32) 0L else ((rootEnts * 32L + bps - 1) / bps)
            val dataSectors = totalSectors - reserved - numFats.toLong() * fatSize - rootDirSectors
            val clusters = if (dataSectors > 0 && spc > 0) dataSectors / spc else 0L
            isFat12 = !isFat32 && clusters in 1..4084
            if (bps !in setOf(512, 1024, 2048, 4096) || spc !in 1..128 || reserved <= 0 ||
                numFats !in 1..4 || fatSize <= 0 || totalSectors <= 0
            ) throw IllegalArgumentException("不是可识别的 FAT 卷")
            clusterBytes = bps.toLong() * spc
            if (clusterBytes <= 0 || clusterBytes > 32L * 1024 * 1024) throw IllegalArgumentException("FAT 簇大小异常")
            loadFat()
        }

        private fun loadFat() {
            val bytes = fatSize.toLong() * bps
            if (bytes <= 0 || bytes > 64L * 1024 * 1024) throw IllegalArgumentException("FAT 表过大")
            val buf = ByteArray(bytes.toInt())
            raf.seek(base + reserved.toLong() * bps)
            raf.readFully(buf)
            if (isFat32) {
                var i = 0
                while (i + 3 < buf.size) {
                    fat.add(((buf[i].toInt() and 0xFF).toLong()) or
                        ((buf[i + 1].toInt() and 0xFF).toLong() shl 8) or
                        ((buf[i + 2].toInt() and 0xFF).toLong() shl 16) or
                        ((buf[i + 3].toInt() and 0xFF).toLong() shl 24))
                    i += 4
                }
            } else if (isFat12) {
                // FAT12 是 12 位紧凑排列：每个簇 1.5 字节，不能按 16 位读
                var n = 0
                while (n < buf.size * 2 / 3) {
                    val o = n * 3 / 2
                    if (o + 1 >= buf.size) break
                    val b0 = buf[o].toInt() and 0xFF
                    val b1 = buf[o + 1].toInt() and 0xFF
                    val v = if (n % 2 == 0) b0 or ((b1 and 0x0F) shl 8) else (b0 shr 4) or (b1 shl 4)
                    fat.add(if (v >= 0xFF8) 0xFFFL else v.toLong())
                    n++
                }
            } else {
                var i = 0
                while (i + 1 < buf.size) {
                    val v = ((buf[i].toInt() and 0xFF).toLong()) or
                        ((buf[i + 1].toInt() and 0xFF).toLong() shl 8)
                    fat.add(if (v >= 0xFFF8L) 0xFFFFL else v)
                    i += 2
                }
            }
        }

        private fun eoc(v: Long) = when {
            isFat32 -> v >= 0x0FFFFFF8L
            isFat12 -> v >= 0xFF8L
            else -> v >= 0xFFF8L
        }

        private fun chain(start: Long): List<Long> {
            val out = ArrayList<Long>()
            var c = start
            var guard = 0
            while (c > 0 && c < fat.size && !eoc(fat[c.toInt()]) && guard++ < 2_000_000) {
                out.add(c)
                c = fat[c.toInt()]
                if (out.size > 1_000_000) break
            }
            if (c > 0 && out.isEmpty()) out.add(c)
            return out
        }

        private fun clusterOff(c: Long): Long {
            val dataStart = base + (reserved.toLong() + numFats.toLong() * fatSize) * bps
            val rootDirSectors = if (isFat32) 0L else ((rootEnts * 32L + bps - 1) / bps)
            return dataStart + rootDirSectors * bps + (c - 2) * clusterBytes
        }

        fun list(): List<Ent> {
            val out = ArrayList<Ent>()
            if (isFat32) {
                walkDir(rootCluster, "", out, 0)
            } else {
                val rootOff = base + (reserved.toLong() + numFats.toLong() * fatSize) * bps
                walkRoot(rootOff, rootEnts * 32L, "", out, 0)
            }
            return out
        }

        private fun walkRoot(off: Long, bytes: Long, prefix: String, out: ArrayList<Ent>, depth: Int) {
            if (depth > 8) return
            val buf = ByteArray(bytes.toInt())
            raf.seek(off)
            val n = raf.read(buf)
            var i = 0
            var lfn = StringBuilder()
            while (i + 32 <= n) {
                val first = buf[i].toInt() and 0xFF
                if (first == 0) break
                if (first == 0xE5) { i += 32; lfn = StringBuilder(); continue }
                val attr = buf[i + 11].toInt() and 0xFF
                if ((attr and 0x0F) == 0x0F) {
                    // LFN 片段，从后往前拼
                    val seq = first and 0x1F
                    val part = StringBuilder()
                    for (k in 0 until 5) part.append((buf[i + 1 + k * 2].toInt() and 0xFF).toChar())
                    for (k in 0 until 6) part.append((buf[i + 14 + k * 2].toInt() and 0xFF).toChar())
                    for (k in 0 until 2) part.append((buf[i + 28 + k * 2].toInt() and 0xFF).toChar())
                    val clean = part.toString().split('\u0000')[0]
                    lfn.insert(0, clean)
                    if (seq and 0x40 != 0) { /* 最后一片 */ }
                    i += 32
                    continue
                }
                val nameRaw = StringBuilder()
                for (k in 0 until 8) {
                    val c = buf[i + k].toInt() and 0xFF
                    if (c != 0x20 && c != 0) nameRaw.append(c.toChar())
                }
                var ext = StringBuilder()
                for (k in 0 until 3) {
                    val c = buf[i + 8 + k].toInt() and 0xFF
                    if (c != 0x20 && c != 0) ext.append(c.toChar())
                }
                var name = lfn.toString().ifEmpty { nameRaw.toString() + if (ext.isNotEmpty()) ".$ext" else "" }
                lfn = StringBuilder()
                if (name.isEmpty() || name == "." || name == ".." || (attr and 0x08) != 0) { i += 32; continue }
                val hiWord = ((buf[i + 20].toInt() and 0xFF) shl 8) or (buf[i + 21].toInt() and 0xFF)
                val loWord = (buf[i + 26].toInt() and 0xFF) or ((buf[i + 27].toInt() and 0xFF) shl 8)
                val cluster = (hiWord.toLong() shl 16) or loWord.toLong()
                val size = ((buf[i + 28].toInt() and 0xFF).toLong()) or
                    ((buf[i + 29].toInt() and 0xFF).toLong() shl 8) or
                    ((buf[i + 30].toInt() and 0xFF).toLong() shl 16) or
                    ((buf[i + 31].toInt() and 0xFF).toLong() shl 24)
                val isDir = (attr and 0x10) != 0
                val path = if (prefix.isEmpty()) name else "$prefix/$name"
                out.add(Ent(path, size, isDir, cluster))
                if (isDir && cluster >= 2) walkDir(cluster, path, out, depth + 1)
                i += 32
            }
        }

        private fun walkDir(start: Long, prefix: String, out: ArrayList<Ent>, depth: Int) {
            if (depth > 8) return
            val data = readClusterChain(start) ?: return
            var i = 0
            var lfn = StringBuilder()
            while (i + 32 <= data.size) {
                val first = data[i].toInt() and 0xFF
                if (first == 0) break
                if (first == 0xE5) { i += 32; lfn = StringBuilder(); continue }
                val attr = data[i + 11].toInt() and 0xFF
                if ((attr and 0x0F) == 0x0F) {
                    val seq = first and 0x1F
                    val part = StringBuilder()
                    for (k in 0 until 5) part.append((data[i + 1 + k * 2].toInt() and 0xFF).toChar())
                    for (k in 0 until 6) part.append((data[i + 14 + k * 2].toInt() and 0xFF).toChar())
                    for (k in 0 until 2) part.append((data[i + 28 + k * 2].toInt() and 0xFF).toChar())
                    lfn.insert(0, part.toString().split('\u0000')[0])
                    i += 32
                    continue
                }
                val nm = StringBuilder()
                for (k in 0 until 8) {
                    val c = data[i + k].toInt() and 0xFF
                    if (c != 0x20 && c != 0) nm.append(c.toChar())
                }
                val ex = StringBuilder()
                for (k in 0 until 3) {
                    val c = data[i + 8 + k].toInt() and 0xFF
                    if (c != 0x20 && c != 0) ex.append(c.toChar())
                }
                val name = lfn.toString().ifEmpty { nm.toString() + if (ex.isNotEmpty()) ".$ex" else "" }
                lfn = StringBuilder()
                if (name.isEmpty() || name == "." || name == ".." || (attr and 0x08) != 0) { i += 32; continue }
                val hiWord = ((data[i + 20].toInt() and 0xFF) shl 8) or (data[i + 21].toInt() and 0xFF)
                val loWord = (data[i + 26].toInt() and 0xFF) or ((data[i + 27].toInt() and 0xFF) shl 8)
                val cluster = (hiWord.toLong() shl 16) or loWord.toLong()
                val size = ((data[i + 28].toInt() and 0xFF).toLong()) or
                    ((data[i + 29].toInt() and 0xFF).toLong() shl 8) or
                    ((data[i + 30].toInt() and 0xFF).toLong() shl 16) or
                    ((data[i + 31].toInt() and 0xFF).toLong() shl 24)
                val isDir = (attr and 0x10) != 0
                val path = if (prefix.isEmpty()) name else "$prefix/$name"
                out.add(Ent(path, size, isDir, cluster))
                if (isDir && cluster >= 2) walkDir(cluster, path, out, depth + 1)
                i += 32
            }
        }

        private fun readClusterChain(start: Long, max: Long = 512L * 1024 * 1024): ByteArray? {
            val ch = chain(start)
            if (ch.isEmpty()) return null
            val total = minOf(max, ch.size * clusterBytes)
            val out = java.io.ByteArrayOutputStream(total.toInt().coerceAtMost(Int.MAX_VALUE))
            for (c in ch) {
                if (out.size() >= total) break
                val buf = ByteArray(clusterBytes.toInt())
                raf.seek(clusterOff(c))
                val n = raf.read(buf)
                if (n > 0) out.write(buf, 0, minOf(n.toLong(), total - out.size()).toInt())
                if (out.size() >= total) break
            }
            return out.toByteArray()
        }

        fun extract(path: String, dest: File): Boolean {
            val e = list().firstOrNull { it.path == path && !it.isDir } ?: return false
            return extract(e, dest)
        }

        /** 已经拿到目录项时直接解，避免整盘解压时每个文件都重扫一遍目录 */
        fun extract(e: Ent, dest: File): Boolean {
            dest.parentFile?.mkdirs()
            if (e.size <= 0) { dest.writeBytes(ByteArray(0)); return true }
            val ch = chain(e.start)
            if (ch.isEmpty()) return false
            dest.parentFile?.mkdirs()
            java.io.FileOutputStream(dest).use { out ->
                var left = e.size
                for (c in ch) {
                    if (left <= 0) break
                    val n = minOf(clusterBytes, left).toInt()
                    val buf = ByteArray(n)
                    raf.seek(clusterOff(c))
                    val got = raf.read(buf)
                    if (got > 0) { out.write(buf, 0, got); left -= got }
                }
            }
            return true
        }

        fun close() { try { raf.close() } catch (_: Throwable) {} }
    }

    fun open(file: File): Fat? {
        try { return Fat(file, 0L) } catch (_: Throwable) {}
        // MBR / GPT 分区表：逐个分区试 FAT，覆盖“整盘镜像里第一个分区才是 FAT”的情况
        for (start in partitions(file)) {
            try { return Fat(file, start) } catch (_: Throwable) {}
        }
        return null
    }

    /** 返回各分区起始字节偏移（MBR 512 字节表 + GPT 128 字节项） */
    private fun partitions(file: File): List<Long> {
        val out = ArrayList<Long>()
        try {
            RandomAccessFile(file, "r").use { raf ->
                if (file.length() < 512) return out
                val mbr = ByteArray(512)
                raf.seek(0)
                raf.readFully(mbr)
                fun u32(b: ByteArray, o: Int): Long =
                    (b[o].toLong() and 0xFF) or ((b[o + 1].toLong() and 0xFF) shl 8) or
                        ((b[o + 2].toLong() and 0xFF) shl 16) or ((b[o + 3].toLong() and 0xFF) shl 24)
                if ((mbr[510].toInt() and 0xFF) == 0x55 && (mbr[511].toInt() and 0xFF) == 0xAA) {
                    for (i in 0 until 4) {
                        val o = 446 + i * 16
                        val type = mbr[o + 4].toInt() and 0xFF
                        val lba = u32(mbr, o + 8)
                        if (type != 0 && lba > 0 && lba * 512 < file.length()) out.add(lba * 512)
                    }
                }
                // GPT 头在 LBA1；先确认签名，再按分区项数组读
                if (file.length() > 1024) {
                    raf.seek(512)
                    val h = ByteArray(92)
                    raf.readFully(h)
                    val sig = String(h, 0, 8, Charsets.US_ASCII)
                    if (sig == "EFI PART") {
                        val entriesLba = u32(h, 72)
                        val count = u32(h, 80).toInt().coerceAtMost(256)
                        val esz = u32(h, 84).toInt().coerceIn(128, 1024)
                        if (entriesLba > 0) {
                            val buf = ByteArray(count * esz)
                            raf.seek(entriesLba * 512)
                            if (raf.read(buf) > 0) {
                                for (i in 0 until count) {
                                    val o = i * esz
                                    if (o + 48 > buf.size) break
                                    var typeZero = true
                                    for (k in 0 until 16) if (buf[o + k].toInt() != 0) { typeZero = false; break }
                                    if (typeZero) continue
                                    val first = (buf[o + 32].toLong() and 0xFF) or
                                        ((buf[o + 33].toLong() and 0xFF) shl 8) or
                                        ((buf[o + 34].toLong() and 0xFF) shl 16) or
                                        ((buf[o + 35].toLong() and 0xFF) shl 24) or
                                        ((buf[o + 36].toLong() and 0xFF) shl 32) or
                                        ((buf[o + 37].toLong() and 0xFF) shl 40) or
                                        ((buf[o + 38].toLong() and 0xFF) shl 48) or
                                        ((buf[o + 39].toLong() and 0xFF) shl 56)
                                    if (first > 0 && first * 512 < file.length()) out.add(first * 512)
                                }
                            }
                        }
                    }
                }
            }
        } catch (_: Throwable) {}
        return out
    }
}
