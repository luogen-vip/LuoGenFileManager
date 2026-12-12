package com.luogen.filehub.data

import android.content.Context
import android.net.Uri
import java.io.IOException
import java.io.InputStream

/**
 * 只读检查用户选的镜像，确认它确实有光盘/分区结构，不是改后缀的普通文件。
 * 不把整张 ISO 读进内存，只读关键扇区。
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
        if (meta.size < 1L * 1024 * 1024) return Result(false, message = "镜像只有 ${meta.size} 字节，太小，不像可写盘的镜像")
        return try {
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                probeStream(input, meta)
            } ?: Result(false, message = "无法打开这个镜像文件")
        } catch (e: Throwable) {
            Result(false, message = "读取镜像失败：${e.message ?: "未知错误"}")
        }
    }

    private fun probeStream(input: InputStream, meta: UsbImageMeta.Meta): Result {
        var pos = 0L
        fun read(offset: Long, len: Int): ByteArray {
            if (offset < pos) throw IOException("镜像流不能回退读取")
            var skip = offset - pos
            while (skip > 0) {
                val step = input.skip(skip)
                if (step <= 0) {
                    // 某些 content:// 流 skip 返回 0，退化成逐字节读，避免无限循环
                    if (input.read() < 0) throw IOException("镜像长度不足")
                    skip--
                } else skip -= step
            }
            val out = ByteArray(len)
            var off = 0
            while (off < len) {
                val n = input.read(out, off, len - off)
                if (n <= 0) break
                off += n
            }
            pos = offset + off
            return if (off == len) out else out.copyOf(off)
        }

        val first = read(0, 512)
        val mbrSig = first.size >= 512 && (first[510].toInt() and 0xFF) == 0x55 && (first[511].toInt() and 0xFF) == 0xAA
        var mbrParts = 0
        var gpt = false
        if (mbrSig) {
            for (i in 0 until 4) {
                val off = 446 + i * 16
                val type = first[off + 4].toInt() and 0xFF
                val sectors = u32(first, off + 12)
                if (type != 0 && sectors > 0) mbrParts++
                if (type == 0xEE) gpt = true
            }
            if (!gpt) {
                try {
                    val h = read(512, 512)
                    if (h.size >= 512 && String(h, 0, 8, Charsets.ISO_8859_1) == "EFI PART") gpt = true
                } catch (_: Throwable) {}
            }
        }
        val volumeFs = detectVolumeFs(first)
        val vrs = try { read(32768, 8) } catch (_: Throwable) { ByteArray(0) }
        val iso6 = if (vrs.size >= 6) vrs.copyOf(6) else ByteArray(0)
        val cd = iso6.size >= 6 && String(iso6, 0, 5, Charsets.ISO_8859_1) == "CD001"
        val udf = vrs.size >= 6 && (
            (vrs[1].toInt() and 0xFF) == 'B'.code || (vrs[1].toInt() and 0xFF) == 'N'.code
            ) && (
            String(vrs, 1, 5, Charsets.ISO_8859_1) == "BEA01" ||
                String(vrs, 1, 5, Charsets.ISO_8859_1) == "NSR02" ||
                String(vrs, 1, 5, Charsets.ISO_8859_1) == "NSR03"
            )
        if (!cd && !gpt && mbrParts <= 0 && volumeFs.isEmpty()) {
            return Result(
                false,
                message = "没有识别到光盘结构（CD001/UDF）、分区表（MBR/GPT）或文件系统引导扇区。这可能只是改了后缀的普通文件，不能当镜像写盘。"
            )
        }
        val kind = when {
            cd -> "光盘镜像 · ISO/光盘结构"
            udf -> "光盘镜像 · UDF"
            gpt -> "磁盘镜像 · GPT 分区"
            mbrParts > 0 -> "磁盘镜像 · MBR 分区"
            volumeFs.isNotEmpty() -> "磁盘镜像 · $volumeFs 卷"
            else -> "未知镜像"
        }
        val note = buildString {
            if (udf && !cd) append("这是 UDF 光盘结构；Windows ISO 原样写 U 盘通常只能被 UEFI 或专用工具识别，传统 BIOS 启动不保证。")
            else if (cd) append("Linux/PE 等 ISO 通常可以按原样写盘；Windows 官方 ISO 若带 UDF，传统 BIOS 启动不保证，建议优先用 Rufus 等工具做启动盘。")
            if (gpt) append("检测到 GPT 分区表。")
            else if (mbrParts > 0) append("检测到 MBR 分区表，共 $mbrParts 个主分区。")
            else if (volumeFs.isNotEmpty()) append("检测到 $volumeFs 文件系统引导扇区；这是卷/分区镜像，不是带 MBR 的整盘镜像，写入后可挂载，但不一定可直接启动。")
        }
        return Result(true, kind, note, udf, cd, meta.size)
    }

    private fun detectVolumeFs(first: ByteArray): String {
        if (first.size < 512) return ""
        val sig = (first[510].toInt() and 0xFF) == 0x55 && (first[511].toInt() and 0xFF) == 0xAA
        if (!sig) return ""
        val ntfs = String(first, 3, 4, Charsets.ISO_8859_1)
        if (ntfs == "NTFS") return "NTFS"
        val exfat = String(first, 3, 5, Charsets.ISO_8859_1)
        if (exfat == "EXFAT") return "exFAT"
        if (first.size >= 90) {
            val fat32 = String(first, 82, 5, Charsets.ISO_8859_1)
            if (fat32 == "FAT32") return "FAT32"
            val fat = String(first, 54, 5, Charsets.ISO_8859_1)
            if (fat == "FAT16" || fat == "FAT12" || fat == "FAT  ") return "FAT"
        }
        return ""
    }

    private fun u32(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFF) or
            ((b[off + 1].toLong() and 0xFF) shl 8) or
            ((b[off + 2].toLong() and 0xFF) shl 16) or
            ((b[off + 3].toLong() and 0xFF) shl 24)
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
