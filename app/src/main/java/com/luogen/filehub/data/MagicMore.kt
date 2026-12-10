package com.luogen.filehub.data

import java.io.File
import java.io.RandomAccessFile

/**
 * 第二批文件头（魔数）识别：只读前 4KB + ISO 的 PVD 偏移，不做全文件扫描。
 * 目的：后缀被改掉、或者根本没有后缀的文件，也能认出真实类型。
 */
object MagicMore {

    private fun tag(b: ByteArray, n: Int): String {
        val sb = StringBuilder()
        val cnt = minOf(n, b.size)   // 8~18 字节的小文件不能让循环越界
        for (i in 0 until cnt) {
            val c = b[i].toInt() and 0xFF
            sb.append(c.toChar())
        }
        return sb.toString()
    }

    fun detect(f: File): String? {
        if (!f.isFile || f.length() < 8) return null
        val b = try {
            val buf = ByteArray(4096)
            RandomAccessFile(f, "r").use { raf ->
                val n = raf.read(buf)
                if (n <= 0) return null
                buf.copyOf(n)
            }
        } catch (_: Throwable) {
            return null
        }
        fun m(i: Int) = b[i].toInt() and 0xFF
        fun eqs(i: Int, s: String) = tag(b.copyOfRange(i, minOf(b.size, i + s.length)), s.length) == s

        // —— 视频容器 ——
        if (b.size >= 12 && (eqs(4, "ftyp") || eqs(4, "moov") || eqs(4, "mdat"))) {
            val brand = if (b.size >= 12) tag(b.copyOfRange(8, 12), 4) else ""
            return when {
                brand.startsWith("qt") -> "mov"
                brand.startsWith("M4A") -> "m4a"
                brand.startsWith("3g2") -> "3g2"
                brand.startsWith("3gp") -> "3gp"
                brand.startsWith("heic") || brand.startsWith("heix") || brand.startsWith("mif1") ||
                    brand.startsWith("msf1") || brand.startsWith("hevc") -> "heic"
                brand.startsWith("avif") || brand.startsWith("avis") -> "avif"
                else -> "mp4"
            }
        }
        if (eqs(0, "RIFF") && b.size >= 12) {
            return when (tag(b.copyOfRange(8, 12), 4)) {
                "AVI " -> "avi"
                "WAVE" -> "wav"
                "WEBP" -> "webp"
                "ACON" -> "ani"
                "CDXA" -> "dat"
                else -> "riff"
            }
        }
        if (eqs(0, "FLV\u0001") || (m(0) == 0x46 && m(1) == 0x4C && m(2) == 0x56 && m(3) == 1)) return "flv"
        if (m(0) == 0x30 && m(1) == 0x26 && m(2) == 0xB2 && m(3) == 0x75) return "asf"
        if (eqs(0, "FORM") && b.size >= 12) {
            val t = tag(b.copyOfRange(8, 12), 4)
            return when (t) {
                "AIFF", "AIFC" -> "aiff"
                "ILBM" -> "iff"
                "8SVX" -> "iff"
                else -> "iff"
            }
        }
        // —— 音频 ——
        if (eqs(0, "#!AMR")) return "amr"
        if (eqs(0, "MThd")) return "mid"
        if (eqs(0, "Creative Voice File")) return "voc"
        if (eqs(0, "Vgm ")) return "vgm"
        if (eqs(0, "SPC700") || eqs(0, "SNES-SPC700")) return "spc"
        if (eqs(0, "NESM\u001A") || (m(0) == 0x4E && m(1) == 0x45 && m(2) == 0x53 && m(3) == 0x4D)) return "nsf"
        // —— 图片 ——
        if (m(0) == 0xFF && m(1) == 0x4F && m(2) == 0xFF && m(3) == 0x51) return "j2k"
        if (eqs(0, "\u0000\u0000\u0000\u000CjP  ")) return "jp2"
        if (eqs(0, "gimp xcf")) return "xcf"
        if (m(0) == 0x76 && m(1) == 0x2F && m(2) == 0x31 && m(3) == 0x01) return "exr"
        if (eqs(0, "#?RADIANCE") || eqs(0, "#?RGBE")) return "hdr"
        // —— 字体 ——
        if (m(0) == 0x00 && m(1) == 0x01 && m(2) == 0x00 && m(3) == 0x00) return "ttf"
        if (eqs(0, "true") || eqs(0, "typ1")) return "ttf"
        if (eqs(0, "OTTO")) return "otf"
        if (eqs(0, "ttcf")) return "ttc"
        if (eqs(0, "wOFF")) return "woff"
        if (eqs(0, "wOF2")) return "woff2"
        if (eqs(0, "STARTFONT")) return "bdf"
        if (eqs(0, "\u0001fcp")) return "pcf"
        // —— 可执行 / 库 ——
        if (m(0) == 0x7F && m(1) == 0x45 && m(2) == 0x4C && m(3) == 0x46) return "elf"
        if (m(0) == 0xFE && m(1) == 0xED && m(2) == 0xFA) return "macho"
        if (m(0) == 0xCF && m(1) == 0xFA && m(2) == 0xED && m(3) == 0xFE) return "macho"
        if (m(0) == 0xCE && m(1) == 0xFA && m(2) == 0xED && m(3) == 0xFE) return "macho"
        if (m(0) == 0xCA && m(1) == 0xFE && m(2) == 0xBA && m(3) == 0xBE) {
            // Java class 的 major 在 6..7 字节（大端，45..90）；Mach-O FAT 的 nfat_arch 在 4..7 字节
            val major = if (b.size >= 8) ((b[6].toInt() and 0xFF) shl 8) or (b[7].toInt() and 0xFF) else 0
            return if (major in 45..90) "class" else "macho"
        }
        if (eqs(0, "dex\n")) return "dex"
        if (eqs(0, "MZ")) return "exe"
        // —— 文档 / 复合文档 ——
        if (m(0) == 0xD0 && m(1) == 0xCF && m(2) == 0x11 && m(3) == 0xE0) return "ole2"
        if (eqs(0, "%PDF")) return "pdf"
        if (eqs(0, "{\\rtf")) return "rtf"
        if (eqs(0, "SIMPLE  =") || eqs(0, "XTENSION=")) return "fits"
        if (b.size >= 132 && eqs(128, "DICM")) return "dcm"
        if (eqs(0, "-----BEGIN PGP")) return "asc"
        if (eqs(0, "-----BEGIN")) return "pem"
        if (eqs(0, "d8:announce") || eqs(0, "d10:created")) return "torrent"
        // —— 包 / 镜像 / 归档 ——
        if (eqs(0, "MSCF")) return "cab"
        if (b.size >= 7) {
            val method = String(b, 2, 5, Charsets.ISO_8859_1)
            if (method.startsWith("-lh") || method.startsWith("-lz") || method.startsWith("-pm")) return "lha"
        }
        if (m(0) == 0x60 && m(1) == 0xEA) return "arj"
        if (eqs(0, "hsqs")) return "squashfs"
        if (eqs(0, "SQLite format 3")) return "sqlite"
        if (m(0) == 0xD4 && m(1) == 0xC3 && m(2) == 0xB2 && m(3) == 0xA1) return "pcap"
        if (m(0) == 0xA1 && m(1) == 0xB2 && m(2) == 0xC3 && m(3) == 0xD4) return "pcap"
        if (m(0) == 0x0A && m(1) == 0x0D && m(2) == 0x0D && m(3) == 0x0A) return "pcapng"
        if (eqs(0, "GGUF")) return "gguf"
        // ISO9660：卷描述符在 0x8001 处
        try {
            RandomAccessFile(f, "r").use { raf ->
                if (raf.length() > 0x8000 + 8) {
                    raf.seek(0x8001)
                    val cd = ByteArray(5)
                    if (raf.read(cd) == 5 && tag(cd, 5) == "CD001") return "iso"
                }
            }
        } catch (_: Throwable) {
        }
        return null
    }
}
