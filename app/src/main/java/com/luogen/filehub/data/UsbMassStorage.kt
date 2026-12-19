package com.luogen.filehub.data

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 无 root 的 USB 大容量存储访问（Bulk-Only Transport + SCSI）。
 *
 * 这里只做三件事：读设备/容量/分区表、按扇区读、按扇区写。
 * 不碰系统已挂载的文件系统；真正写入前由界面强制要求先在系统里安全移除 U 盘，
 * 避免内核页缓存和 USB 直写同时作用在同一块盘上。
 */
data class UsbCapacity(val sectors: Long, val blockSize: Int) {
    val bytes: Long get() = sectors * blockSize.toLong()
}

data class UsbIdentity(val vendor: String = "", val product: String = "", val revision: String = "")

data class UsbPartition(
    val index: Int,
    val scheme: String,
    val type: String,
    val startLba: Long,
    val sectors: Long,
    val name: String = ""
) {
    val bytes: Long get() = sectors * 512L
}

data class UsbDeviceInfo(
    val capacity: UsbCapacity? = null,
    val identity: UsbIdentity = UsbIdentity(),
    val partitions: List<UsbPartition> = emptyList(),
    val scheme: String = "",
    val error: String = ""
)

object UsbMassStorage {

    fun manager(ctx: Context): UsbManager =
        ctx.getSystemService(Context.USB_SERVICE) as UsbManager

    fun isMassStorage(device: UsbDevice?): Boolean {
        if (device == null) return false
        for (i in 0 until device.interfaceCount) {
            if (device.getInterface(i).interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE) return true
        }
        return false
    }

    fun devices(ctx: Context): List<UsbDevice> = try {
        manager(ctx).deviceList.values.filter { isMassStorage(it) }
            .sortedBy { it.deviceName }
    } catch (_: Throwable) { emptyList() }

    fun hasDevice(ctx: Context): Boolean = devices(ctx).isNotEmpty()

    fun hasPermission(ctx: Context, device: UsbDevice): Boolean =
        try { manager(ctx).hasPermission(device) } catch (_: Throwable) { false }

    /** 打开设备并占用 Mass Storage 接口；调用方必须 close()。 */
    fun open(ctx: Context, device: UsbDevice): UsbTransport {
        val mgr = manager(ctx)
        if (!mgr.hasPermission(device)) throw IOException("还没有授予这个 U 盘的 USB 访问权限")
        val usbInterface = (0 until device.interfaceCount)
            .map { device.getInterface(it) }
            .firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE }
            ?: throw IOException("这个 USB 设备不是大容量存储设备")
        val epIn = (0 until usbInterface.endpointCount)
            .map { usbInterface.getEndpoint(it) }
            .firstOrNull { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == UsbConstants.USB_DIR_IN }
            ?: throw IOException("U 盘没有可用的批量读端点")
        val epOut = (0 until usbInterface.endpointCount)
            .map { usbInterface.getEndpoint(it) }
            .firstOrNull { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == UsbConstants.USB_DIR_OUT }
            ?: throw IOException("U 盘没有可用的批量写端点")
        val conn = mgr.openDevice(device) ?: throw IOException("无法打开 U 盘（可能被系统或其他应用占用）")
        val claimed = try { conn.claimInterface(usbInterface, true) } catch (_: Throwable) { false }
        if (!claimed) {
            try { conn.close() } catch (_: Throwable) {}
            throw IOException("无法占用 U 盘接口。请先在系统设置里安全移除 U 盘，再回来重试")
        }
        try { conn.setInterface(usbInterface) } catch (_: Throwable) {}
        return UsbTransport(device, conn, usbInterface, epIn, epOut)
    }

    /** 只读探测：容量、厂商、分区表。会短暂占用接口，必须保证 U 盘未被系统挂载。 */
    fun probe(ctx: Context, device: UsbDevice): UsbDeviceInfo {
        val t = try { open(ctx, device) } catch (e: Throwable) {
            return UsbDeviceInfo(error = e.message ?: "打开 U 盘失败")
        }
        return try {
            val cap = t.capacity()
            val id = t.identity()
            val parts = t.partitions()
            UsbDeviceInfo(
                capacity = cap,
                identity = id,
                partitions = parts,
                scheme = when {
                    parts.any { it.scheme == "GPT" } -> "GPT"
                    parts.isNotEmpty() -> "MBR"
                    else -> "无分区表"
                }
            )
        } catch (e: Throwable) {
            UsbDeviceInfo(error = e.message ?: "读取 U 盘信息失败")
        } finally {
            t.close()
        }
    }
}

class UsbTransport(
    val device: UsbDevice,
    private val conn: UsbDeviceConnection,
    private val usbInterface: UsbInterface,
    private val epIn: UsbEndpoint,
    private val epOut: UsbEndpoint
) {
    private var tag = 1
    private val timeout = 15000
    private var blockSize = 512

    fun close() {
        try { conn.releaseInterface(usbInterface) } catch (_: Throwable) {}
        try { conn.close() } catch (_: Throwable) {}
    }

    fun capacity(): UsbCapacity {
        val c10 = try {
            val data = command(byteArrayOf(0x25, 0, 0, 0, 0, 0, 0, 0, 0, 0), dataIn = 8)
            if (data.size < 8) throw IOException("READ CAPACITY 返回数据不完整")
            val last = u32(data, 0)
            val bs = u32(data, 4).toInt()
            // SCSI 规定 READ CAPACITY(10) 的 last=0xFFFFFFFF 是“容量溢出”哨兵，
            // 不是 2^32 个扇区；必须落到下面的 READ CAPACITY(16) 分支。
            if (last == 0xFFFFFFFFL) throw IOException("容量超过 2TB，需要 READ CAPACITY(16)")
            UsbCapacity(last + 1L, if (bs > 0) bs else 512)
        } catch (e: Throwable) { null }
        val cap = c10 ?: run {
            val cdb = ByteArray(16)
            cdb[0] = 0x9E.toByte()
            cdb[1] = 0x10
            cdb[10] = 32
            val data = command(cdb, dataIn = 32)
            if (data.size < 12) throw IOException("READ CAPACITY(16) 返回数据不完整")
            val last = u64(data, 0)
            val bs = u32(data, 8).toInt()
            UsbCapacity(last + 1L, if (bs > 0) bs else 512)
        }
        if (cap.sectors <= 0 || cap.blockSize <= 0 || cap.blockSize > 65536) {
            throw IOException("U 盘容量信息异常")
        }
        blockSize = cap.blockSize
        return cap
    }

    fun identity(): UsbIdentity {
        val data = try { command(byteArrayOf(0x12, 0, 0, 0, 36, 0), dataIn = 36) } catch (_: Throwable) { ByteArray(0) }
        if (data.size < 36) {
            return try {
                UsbIdentity(
                    vendor = device.manufacturerName.orEmpty(),
                    product = device.productName.orEmpty(),
                    revision = ""
                )
            } catch (_: Throwable) { UsbIdentity() }
        }
        return UsbIdentity(
            vendor = text(data, 8, 8),
            product = text(data, 16, 16),
            revision = text(data, 32, 4)
        )
    }

    fun read(lba: Long, count: Int): ByteArray {
        if (count <= 0) return ByteArray(0)
        if (lba < 0) throw IOException("扇区地址超出范围")
        if (count > 65535) throw IOException("单次读取扇区过多")
        val dataLen = count * blockSize
        val cdb = if (lba > 0xFFFFFFFFL) {
            // READ CAPACITY(16) 已说明盘大于 2TB，READ(10) 的 32 位 LBA 会溢出。
            ByteArray(16).also {
                it[0] = 0x88.toByte()
                put64(it, 2, lba)
                put32(it, 10, count.toLong())
            }
        } else {
            ByteArray(10).also {
                it[0] = 0x28
                put32(it, 2, lba)
                it[7] = ((count ushr 8) and 0xFF).toByte()
                it[8] = (count and 0xFF).toByte()
            }
        }
        val out = command(cdb, dataIn = dataLen)
        if (out.size < dataLen) throw IOException("读取扇区返回不完整")
        return out
    }

    fun write(lba: Long, data: ByteArray) {
        if (data.isEmpty()) return
        if (data.size % blockSize != 0) throw IOException("写入长度不是扇区大小的整数倍")
        val count = data.size / blockSize
        if (lba < 0) throw IOException("扇区地址超出范围")
        if (count > 65535) throw IOException("单次写入扇区过多")
        val cdb = if (lba > 0xFFFFFFFFL) {
            ByteArray(16).also {
                it[0] = 0x8A.toByte()
                put64(it, 2, lba)
                put32(it, 10, count.toLong())
            }
        } else {
            ByteArray(10).also {
                it[0] = 0x2A
                put32(it, 2, lba)
                it[7] = ((count ushr 8) and 0xFF).toByte()
                it[8] = (count and 0xFF).toByte()
            }
        }
        command(cdb, dataOut = data)
    }

    fun sync() {
        try { command(byteArrayOf(0x35, 0, 0, 0, 0, 0, 0, 0, 0, 0)) } catch (_: Throwable) {}
    }

    fun partitions(): List<UsbPartition> {
        val mbr = read(0, 1)
        if (mbr.size < 512) return emptyList()
        val parts = ArrayList<UsbPartition>()
        val gpt = (0 until 4).any { (mbr[446 + 4 + it * 16].toInt() and 0xFF) == 0xEE }
        if (gpt) {
            try {
                val hdr = read(1, 1)
                if (hdr.size >= 512 && String(hdr, 0, 8, Charsets.ISO_8859_1) == "EFI PART") {
                    val entryLba = u64(hdr, 72)
                    val count = u32(hdr, 80).toInt().coerceAtMost(128)
                    val entrySize = u32(hdr, 84).toInt().coerceAtMost(512)
                    if (entryLba > 0 && count > 0) {
                        val entrySectors = ((count.toLong() * entrySize.toLong()) + blockSize - 1) / blockSize
                        val entry = read(entryLba, entrySectors.toInt().coerceAtMost(64))
                        for (i in 0 until count) {
                            val off = i * entrySize
                            if (off + entrySize > entry.size) break
                            val type = guid(entry, off)
                            if (type.all { it == 0.toByte() }) continue
                            val start = u64(entry, off + 32)
                            val last = u64(entry, off + 40)
                            if (last < start) continue
                            val nameBytes = entry.copyOfRange(off + 56, minOf(off + 128, entry.size))
                            val name = utf16le(nameBytes)
                            parts.add(UsbPartition(i + 1, "GPT", gptTypeName(type), start, last - start + 1, name))
                        }
                    }
                }
            } catch (_: Throwable) {}
        }
        if (parts.isEmpty()) {
            for (i in 0 until 4) {
                val off = 446 + i * 16
                val type = mbr[off + 4].toInt() and 0xFF
                if (type == 0xEE) continue
                val start = u32(mbr, off + 8)
                val sectors = u32(mbr, off + 12)
                if (type == 0 || sectors == 0L) continue
                parts.add(UsbPartition(i + 1, "MBR", mbrTypeName(type), start, sectors))
            }
        }
        return parts
    }

    /** 执行一条 SCSI 命令；dataOut 与 dataIn 只允许二选一。 */
    private fun command(cdb: ByteArray, dataOut: ByteArray? = null, dataIn: Int = 0): ByteArray {
        if (cdb.isEmpty() || cdb.size > 16) throw IOException("SCSI 命令长度异常")
        if (dataOut != null && dataIn > 0) throw IOException("SCSI 命令不能同时读写")
        val dataLen = if (dataIn > 0) dataIn else (dataOut?.size ?: 0)
        val nowTag = tag++
        val cbw = ByteArray(31)
        put32(cbw, 0, 0x43425355L)
        put32(cbw, 4, nowTag.toLong())
        put32(cbw, 8, dataLen.toLong())
        cbw[12] = if (dataIn > 0) 0x80.toByte() else 0
        cbw[13] = 0
        cbw[14] = cdb.size.toByte()
        cdb.copyInto(cbw, 15)
        bulkOut(cbw)
        var input = ByteArray(0)
        if (dataOut != null) {
            bulkOut(dataOut)
        } else if (dataIn > 0) {
            input = bulkInData(dataIn)
        }
        val csw = bulkIn(13)
        if (csw.size < 13 || u32(csw, 0) != 0x53425355L || u32(csw, 4) != nowTag.toLong()) {
            throw IOException("U 盘返回了无效的 SCSI 状态")
        }
        val status = csw[12].toInt() and 0xFF
        val residue = u32(csw, 8)
        if (status != 0) {
            clearHalt()
            val sense = try { requestSense() } catch (_: Throwable) { "" }
            throw IOException("U 盘拒绝了命令 (status=$status${if (residue != 0L) ", residue=$residue" else ""})${if (sense.isNotEmpty()) "：$sense" else ""}")
        }
        if (residue != 0L && dataIn > 0) {
            val valid = (dataIn - residue).toInt().coerceIn(0, dataIn)
            if (valid < dataIn) {
                input = input.copyOf(valid)
            }
        }
        return input
    }

    private fun requestSense(): String {
        val data = command(byteArrayOf(0x03, 0, 0, 0, 18, 0), dataIn = 18)
        if (data.size < 14) return ""
        val key = data[2].toInt() and 0x0F
        val asc = data[12].toInt() and 0xFF
        val ascq = data[13].toInt() and 0xFF
        return "sense=$key/${"%02X".format(asc)}/${"%02X".format(ascq)}"
    }

    private fun bulkOut(data: ByteArray) {
        var off = 0
        while (off < data.size) {
            val n = try { conn.bulkTransfer(epOut, data, off, minOf(65536, data.size - off), timeout) } catch (_: Throwable) { -1 }
            if (n <= 0) {
                clearHalt()
                throw IOException("写入 U 盘时 USB 传输失败（可能已拔出）")
            }
            off += n
        }
    }

    /**
     * 数据相读取：BOT 允许设备少发数据并用 CSW 的 residue 报告。
     * 收到短包就应当结束数据相去读 CSW，不能死等满额直到 15 秒超时。
     */
    private fun bulkInData(length: Int): ByteArray {
        val out = ByteArray(length)
        var off = 0
        while (off < length) {
            val req = minOf(65536, length - off)
            val n = try { conn.bulkTransfer(epIn, out, off, req, timeout) } catch (_: Throwable) { -1 }
            if (n <= 0) {
                // 已经收到一部分：按短包处理，交给 CSW 的 residue 判定
                if (off > 0) break
                clearHalt()
                throw IOException("读取 U 盘时 USB 传输失败（可能已拔出）")
            }
            off += n
            // 短包表示设备这一相已经没有更多数据
            if (n < req) break
        }
        return if (off == length) out else out.copyOf(off)
    }

    private fun bulkIn(length: Int): ByteArray {
        val out = ByteArray(length)
        var off = 0
        while (off < length) {
            val n = try { conn.bulkTransfer(epIn, out, off, minOf(65536, length - off), timeout) } catch (_: Throwable) { -1 }
            if (n <= 0) {
                clearHalt()
                throw IOException("读取 U 盘时 USB 传输失败（可能已拔出）")
            }
            off += n
        }
        return out
    }

    private fun clearHalt() {
        try { conn.controlTransfer(0x02, 0, 0, epIn.address, null, 0, 3000) } catch (_: Throwable) {}
        try { conn.controlTransfer(0x02, 0, 0, epOut.address, null, 0, 3000) } catch (_: Throwable) {}
    }

    private fun text(b: ByteArray, off: Int, len: Int): String {
        if (off + len > b.size) return ""
        return String(b, off, len, Charsets.ISO_8859_1).trim()
    }

    private fun u32(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFF) or
            ((b[off + 1].toLong() and 0xFF) shl 8) or
            ((b[off + 2].toLong() and 0xFF) shl 16) or
            ((b[off + 3].toLong() and 0xFF) shl 24)

    private fun u64(b: ByteArray, off: Int): Long =
        (u32(b, off)) or (u32(b, off + 4) shl 32)

    private fun put64(b: ByteArray, off: Int, v: Long) {
        put32(b, off, v and 0xFFFFFFFFL)
        put32(b, off + 4, v ushr 32)
    }

    private fun put32(b: ByteArray, off: Int, v: Long) {
        b[off] = (v and 0xFF).toByte()
        b[off + 1] = ((v ushr 8) and 0xFF).toByte()
        b[off + 2] = ((v ushr 16) and 0xFF).toByte()
        b[off + 3] = ((v ushr 24) and 0xFF).toByte()
    }

    private fun guid(b: ByteArray, off: Int): ByteArray {
        if (off + 16 > b.size) return ByteArray(16)
        return b.copyOfRange(off, off + 16)
    }

    private fun utf16le(b: ByteArray): String {
        val sb = StringBuilder()
        var i = 0
        while (i + 1 < b.size) {
            val c = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
            if (c == 0) break
            sb.append(c.toChar())
            i += 2
        }
        return sb.toString().trim()
    }

    private fun mbrTypeName(type: Int): String = when (type) {
        0x01 -> "FAT12"
        0x04, 0x06, 0x0E -> "FAT16"
        0x0B, 0x0C -> "FAT32"
        0x07 -> "NTFS/exFAT"
        0x05, 0x0F, 0x85 -> "扩展分区"
        0x82 -> "Linux swap"
        0x83 -> "Linux"
        0xEE -> "GPT 保护分区"
        else -> "类型 0x%02X".format(type)
    }

    private fun gptTypeName(g: ByteArray): String {
        val hex = g.joinToString("") { "%02X".format(it.toInt() and 0xFF) }
        return when {
            hex.startsWith("A2A0D0EBE5B9334487C068B6B72699C7") -> "Microsoft 基本数据"
            hex.startsWith("EBD0A0A2B9E5443387C068B6B72699C7") -> "Microsoft 基本数据"
            hex.startsWith("0FC63DAF848347728E793D69D8477DE4") -> "Linux 文件系统"
            hex.startsWith("AF3DC60F838472478E793D69D8477DE4") -> "Linux 文件系统"
            hex.startsWith("C12A7328F81F11D2BA4B00A0C93EC93B") -> "EFI 系统分区"
            else -> "GPT 分区"
        }
    }
}

object UsbStorageGuard {
    data class Volume(val name: String, val state: String, val fs: String, val total: Long, val free: Long, val source: String = "")
    private data class MountInfo(val fs: String, val source: String)

    fun volumes(ctx: Context): List<Volume> {
        val sm = ctx.getSystemService(android.os.storage.StorageManager::class.java) ?: return emptyList()
        val mounts = readMounts()
        return try {
            sm.storageVolumes.mapNotNull { v ->
                if (!v.isRemovable) return@mapNotNull null
                val desc = try { v.getDescription(ctx) } catch (_: Throwable) { "U 盘" }
                val path = if (android.os.Build.VERSION.SDK_INT >= 30) v.directory?.absolutePath else null
                val mi = if (path != null) mounts.entries.firstOrNull { path.startsWith(it.key) }?.value else null
                val fs = mi?.fs ?: ""
                val total = if (android.os.Build.VERSION.SDK_INT >= 30) {
                    try { v.directory?.let { android.os.StatFs(it.absolutePath).totalBytes } ?: 0L } catch (_: Throwable) { 0L }
                } else 0L
                val free = if (android.os.Build.VERSION.SDK_INT >= 30) {
                    try { v.directory?.let { android.os.StatFs(it.absolutePath).availableBytes } ?: 0L } catch (_: Throwable) { 0L }
                } else 0L
                Volume(desc, v.state, fs, total, free, mi?.source ?: "")
            }
        } catch (_: Throwable) { emptyList() }
    }

    fun mountedRemovable(ctx: Context): List<Volume> =
        volumes(ctx).filter { it.state == android.os.Environment.MEDIA_MOUNTED }

    /** 尽量只把目标 U 盘算进来；手机自带的 SD 卡不应阻止 U 盘直写。 */
    fun mountedForDevice(ctx: Context, device: UsbDevice?): List<Volume> {
        val all = mountedRemovable(ctx)
        if (device == null) return all
        val keys = listOfNotNull(device.productName, device.manufacturerName)
            .map { it.trim() }.filter { it.length >= 3 }
        val words = listOf("usb", "u盘", "otg", "drive", "disk", "flash", "存储")
        var classified = false
        val matched = all.filter { v ->
            val src = v.source.lowercase()
            val isUsb = src.contains("usb") || src.contains(":8,") ||
                src.startsWith("/dev/block/vold/public:8")
            val isSd = src.contains("mmc") || src.contains(":179,") ||
                src.startsWith("/dev/block/vold/public:179")
            if (isUsb || isSd) classified = true
            when {
                isUsb -> true
                isSd -> false
                else -> keys.any { k -> v.name.contains(k, ignoreCase = true) } ||
                    words.any { w -> v.name.contains(w, ignoreCase = true) }
            }
        }
        if (matched.isNotEmpty()) return matched
        // 能按块设备区分时，匹配不到就说明挂着的只是 SD 卡，不阻止 U 盘直写
        return if (classified) emptyList() else all
    }

    private fun readMounts(): Map<String, MountInfo> {
        val out = HashMap<String, MountInfo>()
        try {
            java.io.File("/proc/mounts").forEachLine { line ->
                val p = line.split(' ')
                if (p.size >= 3) out[p[1]] = MountInfo(p[2], p[0])
            }
        } catch (_: Throwable) {}
        return out
    }
}

/** 选择框里的文件元信息；不复制大镜像，直接从 content:// 流式读取。 */
object UsbImageMeta {
    data class Meta(val name: String, val size: Long)

    fun read(ctx: Context, uri: android.net.Uri): Meta {
        var name = "镜像文件"
        var size = -1L
        try {
            ctx.contentResolver.query(
                uri,
                arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE),
                null, null, null
            )?.use { c ->
                if (c.moveToFirst()) {
                    val ni = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    val si = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
                    if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni)
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                }
            }
        } catch (_: Throwable) {}
        if (size <= 0) {
            try {
                ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { fd ->
                    if (fd.length >= 0) size = fd.length
                }
            } catch (_: Throwable) {}
        }
        return Meta(name, size)
    }
}
