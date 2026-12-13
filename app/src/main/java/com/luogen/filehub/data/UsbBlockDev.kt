package com.luogen.filehub.data

import java.io.IOException

/**
 * 格式化器使用的扇区读写接口。
 *
 * 这里刻意使用 512 字节逻辑扇区：USB 大容量存储绝大多数是 512 字节；
 * 若 U 盘报告 4096 字节，现有 FAT/NTFS/ext 结构不能安全混用，会在进入格式化前拒绝。
 */
interface UsbBlockDev {
    val blockSize: Int
    val blockCount: Long

    fun write(lba: Long, data: ByteArray)
    fun read(lba: Long, blocks: Int): ByteArray
}

typealias UsbFormatProgress = (Int, String) -> Unit

class UsbFormatCancelled : IOException("用户取消了格式化")

/** 把现有 UsbTransport 包成格式化器可用的块设备，并在每次写之前检查取消。 */
class UsbTransportBlockDev(
    private val transport: UsbTransport,
    override val blockSize: Int,
    override val blockCount: Long,
    private val isCancelled: () -> Boolean
) : UsbBlockDev {
    override fun write(lba: Long, data: ByteArray) {
        if (isCancelled()) throw UsbFormatCancelled()
        transport.write(lba, data)
    }

    override fun read(lba: Long, blocks: Int): ByteArray {
        if (isCancelled()) throw UsbFormatCancelled()
        return transport.read(lba, blocks)
    }
}
