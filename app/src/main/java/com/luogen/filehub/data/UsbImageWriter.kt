package com.luogen.filehub.data

import android.content.Context
import android.net.Uri
import java.io.IOException
import java.io.InputStream
import java.util.zip.CRC32

/**
 * 只读检查用户选的镜像。除了后缀和大小，还会读关键结构并做边界/CRC/容量一致性校验：
 * ISO 的 PVD 块大小与卷空间、UDF 的 AVDP 锚点、MBR 分区是否越界、GPT 头/分区数组 CRC、
 * FAT/NTFS/exFAT 引导扇区里的总扇区是否和文件实际大小对得上。
 */
object UsbImageProbe {
    data class Result(
        val valid: Boolean,
        val kind: String = "",
        val message: String = "",
        val udf: Boolean = false,
        val cd: Boolean = false,
        val size: Long = 0L
    )

    private val rejectExt = setOf(
        "esd", "wim", "swm", "dmg", "vhd", "vhdx", "vmdk", "qcow2", "ova",
        "zip", "rar", "7z", "gz", "xz", "bz2", "zst", "apk", "exe", "msi"
    )

    fun probe(ctx: Context, uri: Uri, meta: UsbImageMeta.Meta): Result {
        val ext = meta.name.substringAfterLast('.', "").lowercase()
        if (ext in rejectExt) {
            return Result(false, message = ".$ext 不是可直接原始写盘的启动镜像（需要先转换/解压/专用工具）")
        }
        if (meta.size <= 0) return Result(false, message = "无法读取镜像大小；请用系统文件选择器重新选择")
        if (meta.size < 64L * 1024) return Result(false, message = "镜像只有 ${meta.size} 字节，连最小的分区/光盘结构都放不下")
        return try {
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                probeStream(input, meta)
            } ?: Result(false, message = "无法打开这个镜像文件")
        } catch (e: Throwable) {
            Result(false, message = "读取镜像失败：${e.message ?: "未知错误"}")
        }
    }

    internal fun probeStream(input: InputStream, meta: UsbImageMeta.Meta): Result {
        val fileSize = meta.size
        if (fileSize < 512) return Result(false, message = "文件小于 512 字节，不是有效镜像")

        // GPT 头、GPT 分区数组、ext 超级块、ISO/UDF 卷描述符、UDF AVDP 锚点都落在文件前 640KB。
        // 一次性顺序读入内存后再解析，彻底去掉“只能前进、不能回退”的流式读取限制。
        val headSize = minOf(fileSize, 640L * 1024L).toInt()
        val head = ByteArray(headSize)
        var headPos = 0
        while (headPos < headSize) {
            val n = input.read(head, headPos, headSize - headPos)
            if (n <= 0) break
            headPos += n
        }
        // 镜像本来就只有这么小，却提前断流：可以确定是坏流，必须在覆盖 U 盘之前拒绝
        if (headPos < headSize && headSize.toLong() == fileSize) {
            return Result(false, message = "镜像读取提前结束（文件只有 $headPos/$fileSize 字节），可能是云盘断流或文件损坏")
        }
        fun read(offset: Long, len: Int): ByteArray {
            if (offset < 0 || len <= 0 || offset >= head.size) return ByteArray(0)
            val from = offset.toInt()
            val to = minOf(head.size, from + len)
            return head.copyOfRange(from, to)
        }

        val first = read(0, 512)
        val signature = first.size >= 512 && (first[510].toInt() and 0xFF) == 0x55 && (first[511].toInt() and 0xFF) == 0xAA
        val total512 = fileSize / 512

        // 先把分区表读完，避免后面按顺序读光盘描述符时发生回退。
        var protective = false
        var mbrError = ""
        var mbrParts = 0
        if (signature) {
            for (i in 0 until 4) {
                val off = 446 + i * 16
                val type = first[off + 4].toInt() and 0xFF
                if (type == 0) continue
                if (type == 0xEE) { protective = true; continue }
                val start = u32(first, off + 8)
                val count = u32(first, off + 12)
                if (start == 0L || count == 0L) {
                    mbrError = "MBR 第 ${i + 1} 个分区起止为 0"
                    break
                }
                if (start + count > total512) {
                    mbrError = "MBR 第 ${i + 1} 个分区越界：起点 $start，长度 $count，文件只有 $total512 个 512 字节扇区"
                    break
                }
                mbrParts++
            }
        }

        var gpt = false
        var gptError = ""
        if (protective) {
            val hdr = read(512, 512)
            val g = checkGpt(hdr, { o, l -> read(o, l) }, total512)
            if (g.error.isNotBlank()) gptError = g.error else { gpt = true; }
        } else if (signature) {
            // 有 55AA 但没有保护分区时，也可能直接是 GPT；读 512 偏移确认，不影响后面的顺序读。
            try {
                val hdr = read(512, 512)
                if (hdr.size >= 8 && String(hdr, 0, 8, Charsets.ISO_8859_1) == "EFI PART") {
                    val g = checkGpt(hdr, { o, l -> read(o, l) }, total512)
                    if (g.error.isNotBlank()) gptError = g.error else gpt = true
                }
            } catch (_: Throwable) {}
        }

        // ext2/3/4 的超级块在 1024 字节处；分区镜像开头没有 MBR，需要单独校验。
        var extVol = VolumeInfo()
        if (fileSize >= 2048L) {
            val sb = read(1024, 1024)
            extVol = checkExt4(sb, fileSize)
        }

        // 光盘/ UDF 的卷识别序列在 32768 字节处；ISO 可能有 boot record，PVD 不一定刚好在第一个扇区。
        var pvd: ByteArray? = null
        var udfVrs = false
        if (fileSize >= 32768L + 5 * 2048L) {
            val desc = read(32768, 5 * 2048)
            for (i in 0 until 5) {
                val block = desc.copyOfRange(i * 2048, (i + 1) * 2048)
                if (block.size < 6) continue
                if (String(block, 1, 5, Charsets.ISO_8859_1) == "CD001") {
                    val type = block[0].toInt() and 0xFF
                    if (type == 1 && pvd == null) pvd = block
                    if (type == 255 && pvd == null) break
                }
                if (String(block, 1, 5, Charsets.ISO_8859_1) in setOf("BEA01", "NSR02", "NSR03")) udfVrs = true
            }
        }

        var udfAnchorError = ""
        if (udfVrs) {
            var avdp: ByteArray? = null
            if (fileSize >= 131072L + 16L) {
                val a = read(131072, 16)
                if (u16(a, 0) == 2L && u32(a, 12) == 256L) avdp = a
            }
            if (avdp == null && fileSize >= 524288L + 16L) {
                val a = read(524288, 16)
                if (u16(a, 0) == 2L && u32(a, 12) == 256L) avdp = a
            }
            // 1KB / 4KB 逻辑块的合法 UDF：AVDP 在逻辑扇区 256
            if (avdp == null && fileSize >= 262144L + 16L) {
                val a = read(262144, 16)
                if (u16(a, 0) == 2L && u32(a, 12) == 256L) avdp = a
            }
            if (avdp == null && fileSize >= 1048576L + 16L) {
                val a = read(1048576, 16)
                if (u16(a, 0) == 2L && u32(a, 12) == 256L) avdp = a
            }
            if (avdp == null) {
                udfAnchorError = "UDF 卷识别序列存在，但 256 号扇区的 AVDP 锚点缺失/位置不对"
            } else if (!udfTagChecksumOk(avdp)) {
                udfAnchorError = "UDF AVDP 锚点校验和不对"
            }
        }

        var isoError = ""
        if (pvd != null) {
            val lbs = u32(pvd, 128)
            val blocks = u32(pvd, 80)
            if (lbs !in setOf(512L, 1024L, 2048L, 4096L)) {
                isoError = "ISO PVD 的逻辑块大小是 $lbs，不是 512/1024/2048/4096"
            } else if (blocks <= 0) {
                isoError = "ISO PVD 的卷空间大小是 0"
            } else {
                val expected = blocks * lbs
                if (expected > fileSize + lbs) {
                    isoError = "ISO PVD 声明卷空间 ${expected} 字节，但文件只有 $fileSize 字节（镜像被截断或不是真 ISO）"
                }
            }
        }

        val volume = detectVolume(first, fileSize)

        if (gptError.isNotBlank()) return Result(false, message = gptError)
        if (extVol.error.isNotBlank()) return Result(false, message = extVol.error)
        if (mbrError.isNotBlank() && volume.fs.isBlank()) return Result(false, message = mbrError)
        if (isoError.isNotBlank()) return Result(false, message = isoError)
        if (udfAnchorError.isNotBlank()) return Result(false, message = udfAnchorError)
        if (volume.error.isNotBlank()) return Result(false, message = volume.error)

        val cd = pvd != null
        val hasConcrete = cd || udfVrs || gpt || mbrParts > 0 || volume.fs.isNotBlank() || extVol.fs.isNotBlank()
        if (!hasConcrete) {
            return Result(
                false,
                message = "没有识别到光盘结构（CD001/UDF）、有效分区表（MBR/GPT）或文件系统引导扇区。这可能只是改了后缀的普通文件，不能当镜像写盘。"
            )
        }

        val kind = when {
            cd && udfVrs -> "光盘镜像 · ISO/UDF"
            cd -> "光盘镜像 · ISO/光盘结构"
            udfVrs -> "光盘镜像 · UDF"
            gpt -> "磁盘镜像 · GPT 分区"
            volume.fs.isNotBlank() -> "磁盘镜像 · ${volume.fs} 卷"
            extVol.fs.isNotBlank() -> "磁盘镜像 · ${extVol.fs} 卷"
            mbrParts > 0 -> "磁盘镜像 · MBR 分区"
            else -> "未知镜像"
        }
        val note = buildString {
            if (cd && pvd != null) {
                append("ISO PVD 校验通过：逻辑块 ${u32(pvd, 128)} 字节，卷空间 ${u32(pvd, 80)} 块。")
            }
            if (udfVrs) append("UDF 卷识别与 AVDP 锚点校验通过。")
            if (cd && udfVrs) append("Windows ISO 常带 UDF；原样写 U 盘传统 BIOS 启动不保证，优先用 Rufus 等工具做启动盘。")
            else if (cd) append("Linux/PE 等 ISO 通常可以按原样写盘。")
            if (gpt) append("GPT 头与分区数组 CRC、分区边界校验通过。")
            else if (mbrParts > 0) append("MBR 分区边界校验通过，共 $mbrParts 个主分区。")
            if (volume.fs.isNotBlank()) append("${volume.fs} 引导扇区总扇区与文件大小一致；这是卷/分区镜像，写入后可挂载，但不一定可直接启动。")
            if (extVol.fs.isNotBlank()) append("${extVol.fs} 超级块块数与文件大小一致；这是 Linux 卷/分区镜像。")
        }
        return Result(true, kind, note, udfVrs, cd, fileSize)
    }

    private data class VolumeInfo(val fs: String = "", val error: String = "")

    private fun detectVolume(first: ByteArray, fileSize: Long): VolumeInfo {
        if (first.size < 512) return VolumeInfo()
        val sig = (first[510].toInt() and 0xFF) == 0x55 && (first[511].toInt() and 0xFF) == 0xAA
        if (!sig) return VolumeInfo()
        val oemNtfs = String(first, 3, 4, Charsets.ISO_8859_1)
        val oemExfat = String(first, 3, 5, Charsets.ISO_8859_1)
        if (oemNtfs == "NTFS") return checkNtfs(first, fileSize)
        if (oemExfat == "EXFAT") return checkExfat(first, fileSize)
        val fat32 = if (first.size >= 90) String(first, 82, 5, Charsets.ISO_8859_1) else ""
        val fat16 = if (first.size >= 62) String(first, 54, 5, Charsets.ISO_8859_1) else ""
        if (fat32 == "FAT32" || fat16 == "FAT16" || fat16 == "FAT12" || fat16 == "FAT  ") {
            return checkFat(first, fileSize)
        }
        return VolumeInfo()
    }

    private fun checkExt4(sb: ByteArray, fileSize: Long): VolumeInfo {
        if (sb.size < 512) return VolumeInfo()
        if (u16(sb, 56) != 0xEF53L) return VolumeInfo()
        val log = u32(sb, 24)
        if (log > 6) return VolumeInfo(error = "ext 超级块的块大小指数不合法")
        val bs = 1024L shl log.toInt()
        var blocks = u32(sb, 4)
        val hi = u32(sb, 0x150)
        if (hi > 0) blocks = blocks or (hi shl 32)
        val inodes = u32(sb, 0)
        if (blocks <= 0 || inodes <= 0) return VolumeInfo(error = "ext 超级块声明块数/inode 数为 0")
        if (blocks * bs > fileSize + bs) {
            return VolumeInfo(error = "ext 超级块声明 $blocks 个块（${blocks * bs} 字节），但文件只有 $fileSize 字节（镜像被截断或不是真 ext 卷）")
        }
        return VolumeInfo("EXT2/EXT3/EXT4")
    }

    private fun checkFat(first: ByteArray, fileSize: Long): VolumeInfo {
        val bps = u16(first, 11)
        val spc = first[13].toInt() and 0xFF
        val reserved = u16(first, 14)
        val fats = first[16].toInt() and 0xFF
        val rootEnt = u16(first, 17)
        val total16 = u16(first, 19)
        val total32 = u32(first, 32)
        val fat16 = u16(first, 22)
        val fat32 = u32(first, 36)
        if (bps !in setOf(512L, 1024L, 2048L, 4096L) || spc == 0 || (spc and (spc - 1)) != 0 ||
            reserved <= 0 || fats !in 1..2) {
            return VolumeInfo(error = "FAT 引导扇区的每扇区字节/每簇扇区/保留扇区不合法")
        }
        val total = if (total16 != 0L) total16 else total32
        val fatSz = if (fat16 != 0L) fat16 else fat32
        if (total <= 0 || fatSz <= 0) return VolumeInfo(error = "FAT 引导扇区的总扇区数或 FAT 大小是 0")
        val volumeBytes = total * bps
        if (volumeBytes > fileSize + bps) {
            return VolumeInfo(error = "FAT 引导扇区声明总容量 $volumeBytes 字节，但文件只有 $fileSize 字节（镜像被截断或不是真 FAT 卷）")
        }
        val rootSectors = (rootEnt * 32L + bps - 1) / bps
        val dataSectors = total - reserved - fats * fatSz - rootSectors
        if (dataSectors <= 0) return VolumeInfo(error = "FAT 的保留区/FAT/根目录已经把卷占满")
        val clusters = dataSectors / spc
        if (clusters <= 0) return VolumeInfo(error = "FAT 数据区没有可用簇")
        val isFat32 = String(first, 82, 5, Charsets.ISO_8859_1) == "FAT32"
        if (isFat32 && clusters < 65525L) {
            return VolumeInfo(error = "卷标写着 FAT32，但只有 $clusters 个簇（FAT32 至少需要 65525 个簇）；这不像真 FAT32")
        }
        return VolumeInfo(if (isFat32) "FAT32" else if (clusters >= 4085) "FAT16" else "FAT12")
    }

    private fun checkNtfs(first: ByteArray, fileSize: Long): VolumeInfo {
        val bps = u16(first, 11)
        val spc = first[13].toInt() and 0xFF
        val total = u64(first, 40)
        val mft = u64(first, 48)
        val mftMirr = u64(first, 56)
        if (bps !in setOf(512L, 1024L, 2048L, 4096L) || spc == 0 || (spc and (spc - 1)) != 0) {
            return VolumeInfo(error = "NTFS 引导扇区的每扇区字节/每簇扇区不合法")
        }
        if (total <= 0 || total * bps > fileSize + bps) {
            return VolumeInfo(error = "NTFS 引导扇区声明总容量 ${total * bps} 字节，但文件只有 $fileSize 字节（镜像被截断或不是真 NTFS 卷）")
        }
        val clusters = total / spc
        if (mft >= clusters || mftMirr >= clusters) return VolumeInfo(error = "NTFS 的 MFT/MFTMirr 起始簇越界")
        return VolumeInfo("NTFS")
    }

    private fun checkExfat(first: ByteArray, fileSize: Long): VolumeInfo {
        val partOff = u64(first, 64)
        val volLen = u64(first, 72)
        val bpsShift = first[108].toInt() and 0xFF
        val spcShift = first[109].toInt() and 0xFF
        val bps = 1L shl bpsShift
        val spc = 1L shl spcShift
        if (bpsShift !in 9..12 || spcShift !in 0..25) return VolumeInfo(error = "exFAT 的扇区/簇位移不合法")
        if (volLen <= 0) return VolumeInfo(error = "exFAT 卷长度是 0")
        val end = (partOff + volLen) * bps
        val volumeEnd = volLen * bps
        if (end > fileSize + bps && volumeEnd > fileSize + bps) {
            return VolumeInfo(error = "exFAT 声明卷结束于 $end 字节，但文件只有 $fileSize 字节（镜像被截断或不是真 exFAT 卷）")
        }
        val fatOff = u32(first, 80)
        val fatLen = u32(first, 84)
        val heapOff = u32(first, 88)
        val clusters = u32(first, 92)
        val root = u32(first, 96)
        if (fatOff < 24 || fatLen <= 0 || heapOff <= fatOff + fatLen || clusters <= 0 || root < 2 || root >= clusters + 2) {
            return VolumeInfo(error = "exFAT 的 FAT/簇堆/根目录位置不合法")
        }
        if (spc <= 0) return VolumeInfo(error = "exFAT 簇大小异常")
        return VolumeInfo("exFAT")
    }

    private data class GptInfo(val error: String = "")

    private fun checkGpt(header: ByteArray, read: (Long, Int) -> ByteArray, total512: Long): GptInfo {
        if (header.size < 92 || String(header, 0, 8, Charsets.ISO_8859_1) != "EFI PART") {
            return GptInfo("检测到 GPT 保护分区，但 512 字节处没有 EFI PART 头")
        }
        val headerSize = u32(header, 12).toInt()
        if (headerSize !in 92..512 || headerSize > header.size) return GptInfo("GPT 头长度 $headerSize 不合法")
        val storedCrc = u32(header, 16)
        val hcopy = header.copyOf(headerSize)
        hcopy[16] = 0; hcopy[17] = 0; hcopy[18] = 0; hcopy[19] = 0
        if (crc32(hcopy, 0, headerSize) != storedCrc) return GptInfo("GPT 头 CRC32 校验失败（头被截断/伪造）")
        val current = u64(header, 24)
        val backup = u64(header, 32)
        val firstUsable = u64(header, 40)
        val lastUsable = u64(header, 48)
        val entryLba = u64(header, 72)
        val count = u32(header, 80).toInt()
        val entrySize = u32(header, 84).toInt()
        val entriesCrc = u32(header, 88)
        if (current != 1L || backup <= 0 || backup >= total512) return GptInfo("GPT 头的主/备 LBA 位置不合法")
        if (entryLba <= 0 || entryLba >= total512 || count !in 1..256 || entrySize !in 128..512) {
            return GptInfo("GPT 分区数组位置/数量/大小不合法")
        }
        if (firstUsable <= 0 || lastUsable >= total512 || firstUsable >= lastUsable) return GptInfo("GPT 可用区间不合法")
        val bytes = count * entrySize
        if (entryLba * 512L + bytes > total512 * 512L) return GptInfo("GPT 分区数组超出文件范围")
        val entries = try { read(entryLba * 512L, bytes.toInt()) } catch (e: Throwable) {
            return GptInfo("读取 GPT 分区数组失败：${e.message ?: "未知错误"}")
        }
        if (entries.size < bytes) return GptInfo("GPT 分区数组读取不完整")
        if (crc32(entries, 0, bytes) != entriesCrc) return GptInfo("GPT 分区数组 CRC32 校验失败（分区表被截断/伪造）")
        var used = 0
        for (i in 0 until count) {
            val off = i * entrySize
            val type = entries.copyOfRange(off, off + 16)
            if (type.all { it == 0.toByte() }) continue
            val start = u64(entries, off + 32)
            val last = u64(entries, off + 40)
            if (start <= 0 || last < start || start < firstUsable || last > lastUsable) {
                return GptInfo("GPT 第 ${i + 1} 个分区边界越界")
            }
            used++
        }
        if (used == 0) return GptInfo("GPT 分区数组里没有任何有效分区")
        return GptInfo()
    }

    private fun udfTagChecksumOk(a: ByteArray): Boolean {
        if (a.size < 16) return false
        var sum = 0
        for (i in 0 until 16) if (i != 4) sum += a[i].toInt() and 0xFF
        return (sum and 0xFF) == (a[4].toInt() and 0xFF)
    }

    private fun crc32(b: ByteArray, off: Int, len: Int): Long {
        val c = CRC32()
        c.update(b, off, len)
        return c.value
    }

    private fun u16(b: ByteArray, off: Int): Long =
        if (off + 2 > b.size) 0 else (b[off].toLong() and 0xFF) or ((b[off + 1].toLong() and 0xFF) shl 8)

    private fun u32(b: ByteArray, off: Int): Long =
        if (off + 4 > b.size) 0 else (b[off].toLong() and 0xFF) or
            ((b[off + 1].toLong() and 0xFF) shl 8) or
            ((b[off + 2].toLong() and 0xFF) shl 16) or
            ((b[off + 3].toLong() and 0xFF) shl 24)

    private fun u64(b: ByteArray, off: Int): Long =
        if (off + 8 > b.size) 0 else u32(b, off) or (u32(b, off + 4) shl 32)
}

object UsbImageWriter {
    data class Progress(val stage: String, val written: Long, val total: Long)
    data class Result(val ok: Boolean, val message: String, val verified: Boolean = false)

    /**
     * 从 content:// 流式读取镜像，按 U 盘的逻辑扇区原始写入。
     * 写入前已经由界面/服务校验过容量，确保镜像不会写到容量之外。
     */
    fun write(
        ctx: Context,
        transport: UsbTransport,
        uri: Uri,
        meta: UsbImageMeta.Meta,
        verify: Boolean,
        isCancelled: () -> Boolean,
        onProgress: (Progress) -> Unit
    ): Result {
        val total = meta.size
        if (total <= 0) return Result(false, "镜像大小未知，拒绝写入")
        val cap = transport.capacity()
        if (total > cap.bytes) {
            return Result(false, "镜像 ${total.toSizeText()} 比 U 盘容量 ${cap.bytes.toSizeText()} 大，拒绝写入（不会截断）")
        }
        val block = cap.blockSize
        val blocksPerChunk = 128
        val chunkBytes = block * blocksPerChunk
        var written = 0L
        var lba = 0L
        try {
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                while (written < total) {
                    if (isCancelled()) return Result(false, "任务已停止")
                    val want = minOf(chunkBytes.toLong(), total - written).toInt()
                    val raw = ByteArray(want)
                    var got = 0
                    while (got < want) {
                        val n = input.read(raw, got, want - got)
                        if (n <= 0) throw IOException("镜像读取提前结束，可能文件已损坏")
                        got += n
                    }
                    val blocks = (want + block - 1) / block
                    val buf = ByteArray(blocks * block)
                    raw.copyInto(buf, 0, 0, want)
                    transport.write(lba, buf)
                    lba += blocks
                    written += want
                    onProgress(Progress("写入", written, total))
                }
            } ?: return Result(false, "无法打开镜像文件")
        } catch (e: Throwable) {
            return Result(false, "写入失败：${e.message ?: "USB 传输中断"}（U 盘原有数据可能已被部分覆盖）")
        }
        try { transport.sync() } catch (_: Throwable) {}
        // 镜像比 U 盘小时，U 盘末尾还留着旧的 GPT 备份头/分区数组。
        // 只覆盖前面部分的话，系统可能同时看到“新 MBR + 旧 GPT backup”，出现幽灵分区。
        // 在镜像未占用盘尾时，清掉最后 34 个 LBA（GPT 备份头 + 128 项分区数组所需空间）。
        if (total < cap.bytes && cap.sectors > 34) {
            val tailLba = cap.sectors - 34
            val writtenBlocks = (total + block - 1) / block
            // 镜像可能只差 1~34 个扇区就覆盖到盘尾：不能整体跳过，只清零镜像没覆盖到的部分，
            // 否则新主 GPT + 旧备份 GPT 同时自洽，幽灵分区仍然存在。
            val cleanFrom = maxOf(tailLba, writtenBlocks)
            if (cleanFrom < cap.sectors) {
                try {
                    val blocksToClear = (cap.sectors - cleanFrom).coerceAtMost(34L)
                    transport.write(cleanFrom, ByteArray((blocksToClear * block).toInt()))
                    transport.sync()
                } catch (_: Throwable) {}
            }
        }
        if (!verify) return Result(true, "已写入 ${written.toSizeText()}；未做写后校验")

        // 写后逐块回读比对，确保不是“看起来写完了，其实中间有坏块/缓存错位”
        try {
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                written = 0L
                lba = 0L
                while (written < total) {
                    if (isCancelled()) return Result(false, "校验已停止")
                    val want = minOf(chunkBytes.toLong(), total - written).toInt()
                    val raw = ByteArray(want)
                    var got = 0
                    while (got < want) {
                        val n = input.read(raw, got, want - got)
                        if (n <= 0) throw IOException("校验时镜像读取提前结束")
                        got += n
                    }
                    val blocks = (want + block - 1) / block
                    val expected = ByteArray(blocks * block)
                    raw.copyInto(expected, 0, 0, want)
                    val actual = transport.read(lba, blocks)
                    if (actual.size < expected.size || !actual.copyOf(expected.size).contentEquals(expected)) {
                        return Result(false, "写后校验失败：第 ${lba} 扇区附近内容不一致，U 盘可能有坏块或写入被中断")
                    }
                    lba += blocks
                    written += want
                    onProgress(Progress("校验", written, total))
                }
            } ?: return Result(false, "写后校验失败：无法重新打开镜像")
        } catch (e: Throwable) {
            return Result(false, "写后校验失败：${e.message ?: "读取 U 盘失败"}")
        }
        return Result(true, "写入并校验通过（${total.toSizeText()}），共 ${lba} 个扇区", verified = true)
    }

    private fun Long.toSizeText(): String {
        if (this < 1024) return "$this B"
        val kb = this / 1024.0
        if (kb < 1024) return "%.1f KB".format(kb)
        val mb = kb / 1024.0
        if (mb < 1024) return "%.1f MB".format(mb)
        return "%.2f GB".format(mb / 1024.0)
    }
}
