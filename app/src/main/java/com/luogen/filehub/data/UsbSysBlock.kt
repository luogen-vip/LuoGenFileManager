package com.luogen.filehub.data

import android.hardware.usb.UsbDevice
import java.io.File

/**
 * 只从 /sys/block 读 USB 大容量存储的标称容量。
 *
 * 关键点：绝不为了“读容量”去 claimInterface。Android 的 usb-storage 驱动一旦被
 * UsbDeviceConnection 强制 detach，close 之后内核会重新绑定，vold 往往会把刚安全移除的
 * 卷再次挂载，通知栏于是又弹出两个 U 盘卷。容量是 sysfs 的只读信息，不需要碰驱动。
 */
object UsbSysBlock {
    private data class Disk(
        val name: String,
        val model: String,
        val vendor: String,
        val sectors512: Long,
        val logical: Int
    )

    private fun readText(f: File): String = try { f.readText().trim() } catch (_: Throwable) { "" }

    private fun disks(): List<Disk> {
        val root = File("/sys/block")
        if (!root.isDirectory) return emptyList()
        return root.listFiles().orEmpty().mapNotNull { f ->
            val name = f.name
            // 手机内部存储通常是 mmcblk/dm-*；USB 大容量存储通常是 sd*。
            if (!name.startsWith("sd")) return@mapNotNull null
            val size = readText(File(f, "size")).toLongOrNull() ?: return@mapNotNull null
            if (size <= 0) return@mapNotNull null
            val logical = readText(File(f, "queue/logical_block_size")).toIntOrNull() ?: 512
            Disk(
                name = name,
                model = readText(File(f, "device/model")),
                vendor = readText(File(f, "device/vendor")),
                sectors512 = size,
                logical = if (logical > 0) logical else 512
            )
        }
    }

    /** 返回整个 U 盘（不是单个分区）的原始容量；找不到就返回 error，不会打开 USB 接口。 */
    fun info(device: UsbDevice?): UsbDeviceInfo {
        val list = disks()
        if (list.isEmpty()) return UsbDeviceInfo(error = "系统 /sys/block 里没有找到 USB 磁盘；可能还没插好，或系统把接口交给了别的驱动")
        val product = device?.productName.orEmpty()
        val vendor = device?.manufacturerName.orEmpty()
        val pick = when {
            list.size == 1 -> list.first()
            else -> list.firstOrNull { d ->
                (product.length >= 3 && (d.model.contains(product, true) || product.contains(d.model, true))) ||
                    (vendor.length >= 3 && (d.vendor.contains(vendor, true) || vendor.contains(d.vendor, true)))
            } ?: return UsbDeviceInfo(error = "找到多个 USB 磁盘（${list.joinToString { it.name }}），但无法和当前设备对应；请拔掉其它 U 盘/读卡器后重试")
        }
        val bytes = pick.sectors512 * 512L
        val block = pick.logical.coerceAtLeast(512)
        return UsbDeviceInfo(
            capacity = UsbCapacity((bytes / block).coerceAtLeast(0), block),
            identity = UsbIdentity(pick.vendor, pick.model, ""),
            scheme = "",
            error = ""
        )
    }
}
