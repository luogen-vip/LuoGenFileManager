package com.luogen.filehub.data

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/** 纯 Kotlin 创建 ext2 / ext3：经典块映射、每组位图与 inode 表，ext3 额外写 4 MB JBD 日志。 */
object UsbExt23 {
    private const val BS = 4096
    private const val INODE = 128
    private const val IPB = BS / INODE
    private const val BPG = 32768
    private const val IPG = 8192
    private const val JBLOCKS = 1024
    private const val GD_SIZE = 32
    private const val ROOT_INO = 2
    private const val LF_INO = 11
    private const val JOURNAL_INO = 8

    private fun hasBackup(g: Int): Boolean {
        if (g == 0 || g == 1) return true
        for (base in intArrayOf(3, 5, 7)) {
            var n = base.toLong()
            while (n < g) n *= base
            if (n == g.toLong()) return true
        }
        return false
    }

    private fun uuidBytes(u: UUID): ByteArray {
        val b = ByteBuffer.allocate(16)
        b.putLong(u.mostSignificantBits); b.putLong(u.leastSignificantBits)
        return b.array()
    }

    private fun putInt(b: ByteArray, o: Int, v: Int) = ByteBuffer.wrap(b, o, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(v)
    private fun putShort(b: ByteArray, o: Int, v: Int) = ByteBuffer.wrap(b, o, 2).order(ByteOrder.LITTLE_ENDIAN).putShort(v.toShort())

    fun format(d: UsbBlockDev, label: String, journal: Boolean, p: FormatProgress, gpt: Boolean = false) {
        UsbFormats.check(d, gpt)
        val dbs = d.blockSize
        val start = UsbFormats.startLba(d)
        val vol = d.blockCount - start
        val total = vol * dbs / BS
        require(total < 0xFFFFFFFFL) { "ext2/3 卷太大" }
        val groups = ((total + BPG - 1) / BPG).toInt()
        val itb = (IPG * INODE / BS).toLong()
        fun gdtBlocks(g: Int): Long = (g * GD_SIZE + BS - 1L) / BS
        val gdt = gdtBlocks(groups)

        val used = HashMap<Long, Int>()
        fun mark(b: Long, n: Long) { var i = 0L; while (i < n) { used[b + i] = 1; i++ } }

        val metaStart = IntArray(groups)
        val blocksInGroup = IntArray(groups) { g -> minOf(BPG.toLong(), total - g.toLong() * BPG).toInt() }
        for (g in 0 until groups) {
            val gs = g.toLong() * BPG
            val ms = gs + (if (hasBackup(g)) 1 + gdt else 0)
            metaStart[g] = ms.toInt()
            mark(gs, if (hasBackup(g)) 1 + gdt else 0)
            mark(ms, 2 + itb)
        }

        val data0 = metaStart[0] + 2 + itb
        val rootBlk = data0
        val lfBlk = data0 + 1
        mark(rootBlk, 1)
        mark(lfBlk, 4)
        val journalStart = lfBlk + 4
        val journalInd = journalStart + JBLOCKS
        if (journal) { mark(journalStart, JBLOCKS.toLong()); mark(journalInd, 1) }
        val used0 = journalInd + 1 - 0

        p(1, "Nettoyage des anciennes tables…")
        UsbFormats.wipeGpt(d)

        fun wblk(n: Long, data: ByteArray) = d.write(start + n * (BS / dbs), data)

        val now = (System.currentTimeMillis() / 1000).toInt()
        val uuid = UUID.randomUUID()
        val uuidB = uuidBytes(uuid)

        // 清零每个组的位图和 inode 表，避免旧 U 盘残留数据。
        for (g in 0 until groups) {
            val ms = metaStart[g].toLong()
            wblk(ms, ByteArray(BS))
            wblk(ms + 1, ByteArray(BS))
            wblk(ms + 2, ByteArray((itb * BS).toInt()))
            p(2 + g * 3 / groups, "Nettoyage des groupes…")
        }

        // 块位图：每个组都真实标记自己的元数据与已用块。
        for (g in 0 until groups) {
            val bm = ByteArray(BS)
            val gs = g.toLong() * BPG
            for (b in used.keys) {
                if (b < gs || b >= gs + blocksInGroup[g]) continue
                val rel = (b - gs).toInt()
                bm[rel / 8] = (bm[rel / 8].toInt() or (1 shl (rel % 8))).toByte()
            }
            for (i in blocksInGroup[g] until BS * 8) bm[i / 8] = (bm[i / 8].toInt() or (1 shl (i % 8))).toByte()
            wblk(metaStart[g].toLong(), bm)
        }

        // inode 位图：只有组 0 有 2(root)、11(lost+found)，ext3 另有 8(journal)。
        for (g in 0 until groups) {
            val bm = ByteArray(BS)
            if (g == 0) for (i in 1..11) setInode(bm, i)
            for (i in IPG until BS * 8) bm[i / 8] = (bm[i / 8].toInt() or (1 shl (i % 8))).toByte()
            wblk(metaStart[g] + 1L, bm)
        }

        val root = ByteArray(BS)
        var o = 0
        o = dirent(root, o, 2, 2, ".", 12)
        o = dirent(root, o, 2, 2, "..", 12)
        dirent(root, o, 11, 2, "lost+found", BS - o)
        wblk(rootBlk, root)
        val lf = ByteArray(BS * 4)
        o = 0
        o = dirent(lf, o, 11, 2, ".", 12)
        dirent(lf, o, 2, 2, "..", BS - o)
        wblk(lfBlk, lf)
        for (i in 1L..3L) {
            val empty = ByteArray(BS)
            putShort(empty, 4, BS)
            wblk(lfBlk + i, empty)
        }

        val it0 = ByteArray((itb * BS).toInt())
        writeInode(it0, ROOT_INO, 0x41ED, 3, BS.toLong(), BS / 512, now, longArrayOf(rootBlk))
        writeInode(it0, LF_INO, 0x41C0, 2, (4 * BS).toLong(), 4 * BS / 512, now,
            longArrayOf(lfBlk, lfBlk + 1, lfBlk + 2, lfBlk + 3))
        if (journal) {
            val jmap = LongArray(15)
            for (i in 0 until 12) jmap[i] = journalStart + i
            jmap[12] = journalInd
            writeInode(it0, JOURNAL_INO, 0x8180, 1, (JBLOCKS * BS).toLong(), (JBLOCKS + 1) * 8, now, jmap)
            val j = ByteArray(JBLOCKS * BS)
            val jb = ByteBuffer.wrap(j).order(ByteOrder.BIG_ENDIAN)
            jb.putInt(0, 0xC03B3998.toInt())
            jb.putInt(4, 3) // JBD v1 superblock
            jb.putInt(8, 0); jb.putInt(12, BS); jb.putInt(16, JBLOCKS)
            jb.putInt(20, 1); jb.putInt(24, 1); jb.putInt(28, 0); jb.putInt(32, 0)
            jb.putInt(36, 0); jb.putInt(40, 0); jb.putInt(44, 0)
            uuidB.copyInto(j, 48)
            jb.putInt(64, 1)
            wblk(journalStart, j)
            val ind = ByteArray(BS)
            for (i in 0 until (JBLOCKS - 12)) putInt(ind, i * 4, (journalStart + 12 + i).toInt())
            wblk(journalInd, ind)
        }
        wblk(metaStart[0] + 2L, it0)

        // 组描述符（无 checksum，ext2 兼容）
        val gdtBuf = ByteArray((gdt * BS).toInt())
        for (g in 0 until groups) {
            var freeBlocks = blocksInGroup[g].toLong()
            val gs = g.toLong() * BPG
            for (b in used.keys) if (b >= gs && b < gs + blocksInGroup[g]) freeBlocks--
            val usedInodes = if (g == 0) 11 else 0
            val o2 = g * GD_SIZE
            putInt(gdtBuf, o2, metaStart[g])
            putInt(gdtBuf, o2 + 4, metaStart[g] + 1)
            putInt(gdtBuf, o2 + 8, metaStart[g] + 2)
            putShort(gdtBuf, o2 + 12, freeBlocks.toInt())
            putShort(gdtBuf, o2 + 14, IPG - usedInodes)
            putShort(gdtBuf, o2 + 16, if (g == 0) 2 else 0)
            putShort(gdtBuf, o2 + 18, 0)
        }

        fun superblock(groupNr: Int, jnl: ByteArray?): ByteArray {
            val a = ByteArray(1024)
            putInt(a, 0, groups * IPG)
            putInt(a, 4, total.toInt())
            putInt(a, 8, 0)
            putInt(a, 12, (total - used.size).toInt())
            putInt(a, 16, groups * IPG - 11)
            putInt(a, 20, 0); putInt(a, 24, 2); putInt(a, 28, 2); putInt(a, 32, BPG); putInt(a, 36, BPG); putInt(a, 40, IPG)
            putInt(a, 44, now); putInt(a, 48, now)
            putShort(a, 52, 0); putShort(a, 54, 0xFFFF)
            putShort(a, 56, 0xEF53); putShort(a, 58, 1); putShort(a, 60, 1)
            putInt(a, 64, now); putInt(a, 72, 0); putInt(a, 76, 0)
            putInt(a, 84, 1); putShort(a, 88, INODE)
            putShort(a, 90, groupNr)
            putInt(a, 92, if (journal) 4 else 0)     // compat: has_journal
            putInt(a, 96, 2)                          // incompat: filetype
            putInt(a, 100, 3)                         // ro: sparse_super | large_file
            uuidB.copyInto(a, 104)
            label.take(16).toByteArray(Charsets.ISO_8859_1).copyInto(a, 120)
            putInt(a, 224, if (journal) JOURNAL_INO else 0)
            putInt(a, 256, 0)
            if (jnl != null) jnl.copyInto(a, 268, 40, 100)
            putShort(a, 348, 32); putShort(a, 350, 32)
            return a
        }

        p(20, "Superblocs et descripteurs…")
        for (g in 0 until groups) {
            if (!hasBackup(g)) continue
            val gs = g.toLong() * BPG
            val sb = ByteArray(BS)
            val s = superblock(g, if (journal) it0.copyOfRange(7 * INODE, 8 * INODE) else null)
            if (g == 0) s.copyInto(sb, 1024) else s.copyInto(sb, 0)
            wblk(gs, sb)
            wblk(gs + 1, gdtBuf)
        }

        // 根目录、lost+found 的实际 inode 表已经写入；其他组的 inode 表保持全零。
        // 分区表放在最后，保证文件系统结构先写完。
        p(95, "Table de partition…")
        UsbFormats.writeTable(d, gpt, start, vol, 0x83, label, UsbFormats.LINUX_FS)
        d.read(0, 1) // 确认控制器仍在线
        p(100, if (journal) "Terminé : ext3" else "Terminé : ext2")
    }

    private fun setInode(bm: ByteArray, ino: Int) {
        val i = (ino - 1) / 8; val b = (ino - 1) % 8
        bm[i] = (bm[i].toInt() or (1 shl b)).toByte()
    }

    private fun writeInode(table: ByteArray, ino: Int, mode: Int, links: Int, size: Long, blocks512: Int, now: Int, map: LongArray) {
        val off = ((ino - 1) / IPB) * BS + ((ino - 1) % IPB) * INODE
        putShort(table, off, mode); putShort(table, off + 2, 0)
        putInt(table, off + 4, size.toInt())
        putInt(table, off + 8, now); putInt(table, off + 12, now); putInt(table, off + 16, now)
        putInt(table, off + 20, 0); putShort(table, off + 24, 0); putShort(table, off + 26, links)
        putInt(table, off + 28, blocks512); putInt(table, off + 32, 0)
        for (i in 0 until 15) putInt(table, off + 40 + i * 4, if (i < map.size) map[i].toInt() else 0)
        putInt(table, off + 100, 0); putInt(table, off + 104, 0)
        putInt(table, off + 108, (size ushr 32).toInt())
    }

    private fun dirent(b: ByteArray, o: Int, ino: Long, type: Int, name: String, len: Int): Int {
        putInt(b, o, ino.toInt()); putShort(b, o + 4, len)
        b[o + 6] = name.length.toByte(); b[o + 7] = type.toByte()
        name.toByteArray().copyInto(b, o + 8)
        return o + len
    }
}
