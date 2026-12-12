package com.luogen.filehub.data

import kotlin.math.ceil

/**
 * 无 root 的 FAT32 真格式化。
 *
 * 不调用系统 mkfs，而是按 FAT32 规范写 MBR + BPB + FSInfo + 两份 FAT + 根目录，
 * 所以它不依赖 root、Shizuku 或电脑。只做 FAT32；exFAT/NTFS/ext 需要系统 mkfs，
 * 本版本不提供假按钮。
 */
object UsbFat32 {
    data class Result(val ok: Boolean, val message: String, val verified: Boolean = false)
    data class Progress(val stage: String, val done: Long, val total: Long)
    data class Options(val label: String, val clusterSectors: Int = 0)

    private const val SECTOR = 512
    private const val PART_START = 2048L
    private const val RESERVED = 32L
    private const val FATS = 2L

    fun autoClusterSectors(partitionBytes: Long): Int = when {
        partitionBytes <= 8L * 1024 * 1024 * 1024 -> 8      // 4 KB
        partitionBytes <= 16L * 1024 * 1024 * 1024 -> 16    // 8 KB
        partitionBytes <= 32L * 1024 * 1024 * 1024 -> 32    // 16 KB
        else -> 64                                          // 32 KB
    }

    fun format(
        transport: UsbTransport,
        capacity: UsbCapacity,
        options: Options,
        isCancelled: () -> Boolean,
        onProgress: (Progress) -> Unit
    ): Result {
        if (capacity.blockSize != SECTOR) {
            return Result(false, "这个 U 盘的逻辑扇区是 ${capacity.blockSize} 字节，不是 512；本版本不做跨扇区格式化，避免写坏")
        }
        val totalSectors = capacity.sectors
        if (totalSectors <= PART_START + 65536L) {
            return Result(false, "U 盘容量太小，FAT32 至少需要约 64 MB 可用空间")
        }
        val partSectors = totalSectors - PART_START
        if (partSectors > 0xFFFFFFFFL) {
            return Result(false, "分区超过 2 TB，FAT32/MBR 不支持；请改用 GPT/exFAT 工具")
        }
        val partBytes = partSectors * SECTOR
        val clusterSectors = if (options.clusterSectors > 0) options.clusterSectors else autoClusterSectors(partBytes)
        if (clusterSectors !in intArrayOf(1, 2, 4, 8, 16, 32, 64, 128)) {
            return Result(false, "簇大小必须是 1/2/4/8/16/32/64/128 个扇区")
        }

        var fatSectors = 1L
        var clusters = 0L
        var iterations = 0
        while (true) {
            val dataSectors = partSectors - RESERVED - FATS * fatSectors
            if (dataSectors <= 0) return Result(false, "U 盘容量太小，放不下 FAT32 的 FAT 表")
            clusters = dataSectors / clusterSectors
            val need = ceil((clusters + 2.0) * 4.0 / SECTOR.toDouble()).toLong()
            if (need == fatSectors) break
            fatSectors = need
            iterations++
            if (iterations > 31) return Result(false, "FAT 表大小计算没有收敛，已停止以免写坏 U 盘")
        }
        if (clusters < 65525L) {
            return Result(false, "按当前簇大小只有 $clusters 个簇，低于 FAT32 下限 65525；请增大 U 盘容量或减小簇大小")
        }
        if (clusters > 0x0FFFFFF5L) return Result(false, "簇数量超过 FAT32 上限，无法格式化")
        if (fatSectors <= 0 || fatSectors > 0xFFFFFFFFL) return Result(false, "FAT 表大小异常")

        val label = sanitizeLabel(options.label)
        val volumeId = (System.currentTimeMillis() and 0xFFFFFFFFL)
        val boot = buildBootSector(partSectors, clusterSectors, fatSectors, label, volumeId)
        val fsinfo = buildFsInfo((clusters - 1).coerceAtLeast(0), 2)
        val mbr = buildMbr(partSectors)
        val fat = buildFirstFatSector()
        val rootBytes = clusterSectors.toLong() * SECTOR
        val totalWork = SECTOR.toLong() * 7 + fatSectors * SECTOR * FATS + rootBytes

        var done = 0L
        fun progress(stage: String) {
            onProgress(Progress(stage, done, totalWork))
        }
        fun writeOne(lba: Long, data: ByteArray, stage: String) {
            if (isCancelled()) throw Cancelled
            transport.write(lba, data)
            done += data.size.toLong()
            progress(stage)
        }
        try {
            writeOne(0, mbr, "写入分区表")
            writeOne(PART_START, boot, "写入 FAT32 引导扇区")
            writeOne(PART_START + 1, fsinfo, "写入 FSInfo")
            writeOne(PART_START + 6, boot, "写入备份引导扇区")
            writeOne(PART_START + 7, fsinfo, "写入备份 FSInfo")
            // 两份 FAT 全部清零后再写 FAT[0..2]
            val fatStart = PART_START + RESERVED
            zeroRange(transport, fatStart, fatSectors * SECTOR, "清零 FAT 表", isCancelled) { bytes ->
                done += bytes
                progress("清零 FAT 表")
            }
            writeOne(fatStart, fat, "写入 FAT 起始项")
            zeroRange(transport, fatStart + fatSectors, fatSectors * SECTOR, "清零第二份 FAT 表", isCancelled) { bytes ->
                done += bytes
                progress("清零第二份 FAT 表")
            }
            writeOne(fatStart + fatSectors, fat, "写入第二份 FAT 起始项")
            val rootStart = fatStart + FATS * fatSectors
            zeroRange(transport, rootStart, rootBytes, "清零根目录", isCancelled) { bytes ->
                done += bytes
                progress("清零根目录")
            }
            transport.sync()
        } catch (e: Cancelled) {
            return Result(false, "格式化已停止")
        } catch (e: Throwable) {
            return Result(false, "格式化失败：${e.message ?: "USB 传输中断"}")
        }

        // 只校验关键结构，不逐字节回读整张 FAT（大 U 盘会等很久）
        return try {
            val readMbr = transport.read(0, 1)
            val readBoot = transport.read(PART_START, 1)
            val readFs = transport.read(PART_START + 1, 1)
            if (!readMbr.copyOf(SECTOR).contentEquals(mbr) ||
                !readBoot.copyOf(SECTOR).contentEquals(boot) ||
                !readFs.copyOf(SECTOR).contentEquals(fsinfo)
            ) {
                Result(false, "格式化写后校验失败：分区表/引导扇区回读不一致")
            } else {
                Result(true, "FAT32 格式化完成：簇 ${clusterSectors * SECTOR / 1024} KB，卷标「${String(label).trim()}」，已校验分区表与引导扇区", true)
            }
        } catch (e: Throwable) {
            Result(false, "格式化已写入，但回读校验失败：${e.message ?: "USB 读取失败"}")
        }
    }

    private object Cancelled : Throwable("已取消")

    private fun zeroRange(
        transport: UsbTransport,
        startLba: Long,
        bytes: Long,
        stage: String,
        isCancelled: () -> Boolean,
        onBytes: (Long) -> Unit
    ) {
        val buf = ByteArray(1024 * 1024)
        var left = bytes
        var lba = startLba
        while (left > 0) {
            if (isCancelled()) throw Cancelled
            val n = minOf(left, buf.size.toLong()).toInt()
            transport.write(lba, if (n == buf.size) buf else ByteArray(n))
            lba += n / SECTOR
            left -= n
            onBytes(n.toLong())
        }
    }

    private fun buildMbr(partSectors: Long): ByteArray {
        val b = ByteArray(SECTOR)
        val entry = 446
        b[entry] = 0x80.toByte()
        val (h1, s1, c1) = chs(PART_START)
        b[entry + 1] = h1.toByte()
        b[entry + 2] = ((c1 shr 8) or (s1 shl 6)).toByte()
        b[entry + 3] = c1.toByte()
        b[entry + 4] = 0x0C.toByte() // FAT32 LBA
        val endLba = PART_START + partSectors - 1
        val (h2, s2, c2) = chs(endLba)
        b[entry + 5] = h2.toByte()
        b[entry + 6] = ((c2 shr 8) or (s2 shl 6)).toByte()
        b[entry + 7] = c2.toByte()
        putLe32(b, entry + 8, PART_START)
        putLe32(b, entry + 12, partSectors)
        b[510] = 0x55
        b[511] = 0xAA.toByte()
        return b
    }

    private fun buildBootSector(
        partSectors: Long,
        clusterSectors: Int,
        fatSectors: Long,
        label: ByteArray,
        volumeId: Long
    ): ByteArray {
        val b = ByteArray(SECTOR)
        b[0] = 0xEB.toByte(); b[1] = 0x58; b[2] = 0x90.toByte()
        ascii(b, 3, "MSDOS5.0", 8)
        putLe16(b, 11, SECTOR)
        b[13] = clusterSectors.toByte()
        putLe16(b, 14, RESERVED.toInt())
        b[16] = FATS.toByte()
        putLe16(b, 17, 0)
        putLe16(b, 19, 0)
        b[21] = 0xF8.toByte()
        putLe16(b, 22, 0)
        putLe16(b, 24, 63)
        putLe16(b, 26, 255)
        putLe32(b, 28, PART_START)
        putLe32(b, 32, partSectors)
        putLe32(b, 36, fatSectors)
        putLe16(b, 40, 0)
        putLe16(b, 42, 0)
        putLe32(b, 44, 2)
        putLe16(b, 48, 1)
        putLe16(b, 50, 6)
        b[64] = 0x80.toByte()
        b[66] = 0x29
        putLe32(b, 67, volumeId)
        label.copyInto(b, 71, 0, minOf(11, label.size))
        ascii(b, 82, "FAT32   ", 8)
        // 简单引导代码：不真正引导，只给磁盘工具一个合法 BPB
        b[90] = 0xFA.toByte()
        b[91] = 0xF4.toByte()
        b[510] = 0x55
        b[511] = 0xAA.toByte()
        return b
    }

    private fun buildFsInfo(freeClusters: Long, nextFree: Long): ByteArray {
        val b = ByteArray(SECTOR)
        putLe32(b, 0, 0x41615252L)
        putLe32(b, 484, 0x61417272L)
        putLe32(b, 488, freeClusters.coerceAtMost(0xFFFFFFFFL))
        putLe32(b, 492, nextFree.coerceAtMost(0xFFFFFFFFL))
        putLe32(b, 508, 0xAA550000L)
        return b
    }

    private fun buildFirstFatSector(): ByteArray {
        val b = ByteArray(SECTOR)
        putLe32(b, 0, 0x0FFFFFF8L)
        putLe32(b, 4, 0x0FFFFFFFL)
        putLe32(b, 8, 0x0FFFFFFFL)
        return b
    }

    private fun sanitizeLabel(raw: String): ByteArray {
        val s = raw.uppercase().replace(Regex("[^A-Z0-9 _-]"), "").take(11)
        val label = if (s.isBlank()) "NO NAME" else s
        return label.padEnd(11, ' ').toByteArray(Charsets.US_ASCII).copyOf(11)
    }

    private fun chs(lba: Long): Triple<Int, Int, Int> {
        val spt = 63
        val heads = 255
        val cylinder = (lba / (spt * heads)).toInt().coerceAtMost(1023)
        val head = ((lba / spt) % heads).toInt()
        val sector = ((lba % spt) + 1).toInt()
        return Triple(head, sector, cylinder)
    }

    private fun putLe16(b: ByteArray, off: Int, v: Int) {
        b[off] = (v and 0xFF).toByte()
        b[off + 1] = ((v ushr 8) and 0xFF).toByte()
    }

    private fun putLe32(b: ByteArray, off: Int, v: Long) {
        b[off] = (v and 0xFF).toByte()
        b[off + 1] = ((v ushr 8) and 0xFF).toByte()
        b[off + 2] = ((v ushr 16) and 0xFF).toByte()
        b[off + 3] = ((v ushr 24) and 0xFF).toByte()
    }

    private fun ascii(b: ByteArray, off: Int, text: String, max: Int) {
        val raw = text.toByteArray(Charsets.US_ASCII)
        raw.copyInto(b, off, 0, minOf(raw.size, max))
    }
}
