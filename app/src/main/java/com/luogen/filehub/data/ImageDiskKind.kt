package com.luogen.filehub.data

import com.luogen.filehub.model.Cat
import java.io.File
import java.io.RandomAccessFile

/**
 * .img 这个名字同时被图片和磁盘镜像使用，不能只看后缀。
 *
 * 这里只做“看文件头”的判断：
 * - 认识 JPEG/PNG/GIF/BMP/WebP/TIFF… 的，就是图片；
 * - 有 MBR/GPT/FAT/ext/NTFS/ISO/WIM/QCOW/VMDK/SquashFS 等结构的，就是磁盘镜像；
 * - 大文件又没有图片魔数、也没有文件系统结构，按未知原始磁盘镜像处理，避免把 256MB 镜像
 *   丢给 BitmapFactory 解成“这张图没能解码出来”。
 */
object ImageDiskKind {

    enum class Kind { PHOTO, GEM, DISK, UNKNOWN }

    // 列表滚动/详情/图标会反复问同一个文件；按 路径+大小+修改时间 缓存，避免反复扫 32MB
    private val kindCache = java.util.concurrent.ConcurrentHashMap<String, Kind>()

    private val photoMagic = setOf(
        "jpg", "jpeg", "png", "gif", "bmp", "webp", "tif", "tiff", "heic", "heif",
        "avif", "ico", "cur", "psd", "xcf", "tga", "qoi", "pnm", "pcx", "dds",
        "jxl", "jp2", "j2k", "exr", "hdr", "ff", "farbfeld", "wbmp", "xbm", "svg"
    )

    fun kindOf(f: File): Kind {
        if (!f.isFile || f.length() <= 0) return Kind.UNKNOWN
        val ext = f.name.substringAfterLast('.', "").lowercase()
        if (ext != "img") return Kind.UNKNOWN
        val key = "${f.absolutePath}|${f.length()}|${f.lastModified()}"
        kindCache[key]?.let { return it }
        val k = kindOfUncached(f)
        if (kindCache.size > 4096) kindCache.clear()
        kindCache[key] = k
        return k
    }

    private fun kindOfUncached(f: File): Kind {
        if (looksGem(f)) return Kind.GEM
        val magic = try { TypeDetect.detectByMagic(f) } catch (_: Throwable) { null }
        if (magic != null && magic in photoMagic) return Kind.PHOTO
        if (magic != null && try { TypeDetect.catOf("probe.$magic") == Cat.IMAGE } catch (_: Throwable) { false }) return Kind.PHOTO
        if (hasDiskStructure(f)) return Kind.DISK
        // 大于 4MB、又没有图片头：绝大多数是 dd/分区镜像，不再是手机照片
        return if (f.length() >= 4L * 1024 * 1024) Kind.DISK else Kind.UNKNOWN
    }

    fun isPhoto(f: File): Boolean = kindOf(f) == Kind.PHOTO
    fun looksGem(f: File): Boolean = gemHeader(f) != null
    fun isDisk(f: File): Boolean = kindOf(f) == Kind.DISK

    /** GEM Raster（Atari/GEM Paint）的 8/9 字节头；只认大小合理、数据起点在文件内的 */
    data class GemHead(val headerBytes: Int, val planes: Int, val width: Int, val height: Int, val patternLen: Int)

    fun gemHeader(f: File): GemHead? {
        if (f.length() < 16 || f.length() > 96L * 1024 * 1024) return null
        val b = try {
            RandomAccessFile(f, "r").use { raf ->
                val n = minOf(32L, f.length()).toInt()
                val x = ByteArray(n)
                raf.readFully(x)
                x
            }
        } catch (_: Throwable) { return null }
        fun be16(o: Int) = ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)
        val version = be16(0)
        if (version !in 1..3) return null
        val words = be16(2)
        if (words < 8 || words > 1024) return null
        val planes = be16(4)
        if (planes !in 1..8) return null
        val pattern = be16(6)
        if (pattern !in 1..4096) return null
        val w = be16(12)
        val h = be16(14)
        if (w <= 0 || h <= 0 || w > 8192 || h > 8192) return null
        if (w.toLong() * h > 12_000_000L) return null
        val headerBytes = words * 2
        if (headerBytes.toLong() + 1 > f.length()) return null
        // 颜色 GEM 的 header 里含调色板；这里只对 1/4/8 平面做解码，其它先不猜
        if (planes !in setOf(1, 4, 8)) return null
        return GemHead(headerBytes, planes, w, h, pattern)
    }

    /** 只看结构，不依赖后缀；.bin/.iso/.dd 也能用 */
    fun hasDiskStructure(f: File): Boolean {
        val len = f.length()
        if (len < 512) return false
        // ISO 结构（含 .img 包着的标准光盘）
        if (len >= 17L * 2048 && Iso9660.detectBase(f) != null) return true
        val head = try {
            RandomAccessFile(f, "r").use { raf ->
                val n = minOf(len, 4096L).toInt()
                val x = ByteArray(n)
                raf.readFully(x)
                x
            }
        } catch (_: Throwable) { return false }
        fun ascii(off: Int, s: String): Boolean {
            if (off + s.length > head.size) return false
            for (i in s.indices) if (head[off + i].toInt() and 0xFF != s[i].code) return false
            return true
        }
        // MBR：结尾 55 AA，且分区表里有非空项
        if (head.size >= 512 && (head[510].toInt() and 0xFF) == 0x55 && (head[511].toInt() and 0xFF) == 0xAA) {
            for (i in 0 until 4) {
                val o = 446 + i * 16
                if (o + 16 <= head.size && (head[o + 4].toInt() and 0xFF) != 0) return true
            }
        }
        // GPT
        if (head.size >= 520 && ascii(512, "EFI PART")) return true
        // FAT / NTFS / exFAT
        if (ascii(54, "FAT12   ") || ascii(54, "FAT16   ") || ascii(82, "FAT32   ")) return true
        if (ascii(3, "NTFS    ") || ascii(3, "EXFAT   ")) return true
        // ext2/3/4：superblock 在 1024，magic 0xEF53
        if (head.size >= 1082 && (head[1080].toInt() and 0xFF) == 0x53 && (head[1081].toInt() and 0xFF) == 0xEF) return true
        // SquashFS / WIM / QCOW2 / VMDK / VHDX
        if (ascii(0, "hsqs") || ascii(0, "MSWIM") || ascii(0, "QFI\u00FB") || ascii(0, "KDMV") || ascii(0, "vhdxfile")) return true
        // VHD：footer 在末尾 512 字节
        try {
            RandomAccessFile(f, "r").use { raf ->
                if (len >= 512) {
                    raf.seek(len - 512)
                    val tail = ByteArray(8)
                    if (raf.read(tail) == 8 && ascii(tail, 0, "conectix")) return true
                }
            }
        } catch (_: Throwable) {}
        return false
    }

    private fun ascii(b: ByteArray, off: Int, s: String): Boolean {
        if (off + s.length > b.size) return false
        for (i in s.indices) if (b[off + i].toInt() and 0xFF != s[i].code) return false
        return true
    }
}
