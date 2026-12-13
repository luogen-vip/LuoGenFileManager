package com.luogen.filehub.data

import java.io.IOException

enum class UsbFs(val title: String) {
    FAT32("FAT32"),
    FAT16("FAT16"),
    EXFAT("exFAT"),
    NTFS("NTFS"),
    EXT2("ext2"),
    EXT3("ext3"),
    EXT4("ext4");

    companion object {
        fun from(value: String?): UsbFs = entries.firstOrNull { it.name == value } ?: FAT32
    }
}

enum class UsbPartTable(val title: String) {
    MBR("MBR"),
    GPT("GPT")
}

/**
 * 多格式格式化总入口。全部在用户态通过 USB SCSI 写结构，不调用 root，
 * 也不依赖系统 mkfs；NTFS 使用一份已校验的 mkntfs 模板扩展。
 */
object UsbFormatEngine {
    fun format(
        transport: UsbTransport,
        capacity: UsbCapacity,
        fs: UsbFs,
        table: UsbPartTable,
        label: String,
        clusterSectors: Int,
        ntfsTemplate: ByteArray,
        isCancelled: () -> Boolean,
        onProgress: UsbFormatProgress
    ): String {
        if (capacity.blockSize != 512) {
            throw IOException("这个 U 盘报告的逻辑扇区是 ${capacity.blockSize} 字节；当前格式化引擎只对 512 字节扇区做完整校验，未开始写入。")
        }
        if (capacity.sectors < 64L * 1024 * 1024 / 512) {
            throw IOException("U 盘容量小于 64 MB，格式化引擎拒绝在这么小的盘上创建文件系统")
        }
        val dev = UsbTransportBlockDev(transport, 512, capacity.sectors, isCancelled)
        val gpt = table == UsbPartTable.GPT
        when (fs) {
            UsbFs.FAT32 -> UsbFormats.formatFat32(dev, label, gpt, clusterSectors, onProgress)
            UsbFs.FAT16 -> UsbFormats.formatFat16(dev, label, gpt, onProgress)
            UsbFs.EXFAT -> UsbFormats.formatExFat(dev, label, gpt, onProgress)
            UsbFs.NTFS -> {
                if (ntfsTemplate.size < 1024) throw IOException("内置 NTFS 模板损坏，未开始写入")
                UsbNtfs.format(dev, label, gpt, ntfsTemplate, onProgress)
            }
            UsbFs.EXT2 -> UsbExt23.format(dev, label, false, onProgress, gpt)
            UsbFs.EXT3 -> UsbExt23.format(dev, label, true, onProgress, gpt)
            UsbFs.EXT4 -> UsbExt4.format(dev, label, gpt, onProgress)
        }
        transport.sync()
        return "已创建 ${fs.title} 单分区（${table.title} 分区表），卷标 ${label.ifBlank { "（空）" }}"
    }
}
