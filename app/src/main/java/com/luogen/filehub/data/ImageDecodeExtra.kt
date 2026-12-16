package com.luogen.filehub.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.RandomAccessFile

/**
 * 系统图库不认的老式 / 专业位图，自己解：
 * QOI、TGA、PNM/PBM/PGM/PPM/PAM、farbfeld、WBMP、XBM、PCX、DDS(DXT1/DXT5)。
 * 解不出来就返回 null，由上层兜底（十六进制 / 文本），绝不白屏。
 */
object ImageDecodeExtra {

    // 这些老格式都要整文件读进来再解；先卡 96 MB，避免一个畸形/超大文件直接 OOM
    private const val MAX_INPUT_BYTES = 96L * 1024 * 1024
    private fun readImage(f: File): ByteArray? = try {
        if (f.length() > MAX_INPUT_BYTES) null else f.readBytes()
    } catch (_: Throwable) { null }

    val EXT = setOf("qoi", "tga", "targa", "pbm", "pgm", "ppm", "pnm", "pam", "pfm", "ff", "farbfeld", "wbmp", "xbm", "pcx", "dds")

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXT

    fun decode(f: File): Bitmap? {
        if (!f.exists() || f.length() <= 0) return null
        val head = ByteArray(minOf(64L, f.length()).toInt())
        try {
            RandomAccessFile(f, "r").use { raf -> raf.readFully(head) }
        } catch (_: Throwable) {
            return null
        }
        return try {
            // GEM Raster 也用 .img；先把真正的 GEM 头认出来，再走普通位图分支
            if (f.name.substringAfterLast('.', "").lowercase() == "img") {
                ImageDiskKind.gemHeader(f)?.let { return decodeGem(f, it) }
            }
            when {
                head.size >= 4 && head[0] == 'q'.code.toByte() && head[1] == 'o'.code.toByte() &&
                    head[2] == 'i'.code.toByte() && head[3] == 'f'.code.toByte() -> decodeQoi(f)
                head.size >= 4 && head[0] == 'f'.code.toByte() && head[1] == 'a'.code.toByte() &&
                    head[2] == 'r'.code.toByte() && head[3] == 'b'.code.toByte() -> decodeFarbfeld(f)
                // P1..P6 是 ASCII 字符 '1'..'6'（0x31..0x36），不是数字 1..6；
                // 以前写成 in 1..6 永远不成立，所有 PNM/PPM/PGM/PBM 都被判成"解不出来"
                head.size >= 3 && (head[0].toInt() and 0xFF) == 0x50 && (head[1].toInt() and 0xFF) == 0x37 -> decodePam(f)
                head.size >= 2 && (head[0].toInt() and 0xFF) == 0x50 && (head[1].toInt() and 0xFF) in 0x31..0x36 -> decodePnm(f)
                head.size >= 4 && head[0] == 'D'.code.toByte() && head[1] == 'D'.code.toByte() &&
                    head[2] == 'S'.code.toByte() && head[3] == ' '.code.toByte() -> decodeDds(f)
                // WBMP type0 的真实文件头是 00 00（不是 PCX 的 0A）；必须在 PCX 之前认。
                head.size >= 4 && (head[0].toInt() and 0xFF) == 0x00 && (head[1].toInt() and 0xFF) == 0x00 -> decodeWbmp(f)
                head.size >= 128 && (head[0].toInt() and 0xFF) == 0x0A && (head[1].toInt() and 0xFF) in 0..5 &&
                    (head[2].toInt() and 0xFF) == 1 && (head[3].toInt() and 0xFF) in 1..8 -> decodePcx(f)
                head.size >= 18 && (head[2].toInt() and 0xFF) in intArrayOf(1, 2, 3, 9, 10, 11) &&
                    (head[1].toInt() and 0xFF) == 0 -> decodeTga(f)
                looksLikeXbm(f) -> decodeXbm(f)
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * 尺寸上限：边长 8192 且总像素 1200 万。
     * 以前只限边长，8192×8192 的 TGA/PCX 会申请 256MB 位图 → 低端机直接 OOM 闪退。
     */
    private fun okSize(w: Int, h: Int): Boolean =
        w > 0 && h > 0 && w <= 8192 && h <= 8192 && w.toLong() * h <= 12_000_000L

    // ---------------- QOI ----------------
    private fun decodeQoi(f: File): Bitmap? {
        val data = readImage(f) ?: return null
        if (data.size < 22) return null
        var p = 4
        val w = beInt(data, p); p += 4
        val h = beInt(data, p); p += 4
        p += 2 // channels, colorspace
        if (!okSize(w, h)) return null
        val px = IntArray(w * h)
        val index = IntArray(64)
        var r = 0; var g = 0; var b = 0; var a = 255
        var run = 0
        var i = 0
        while (i < px.size) {
            if (run > 0) {
                run--
            } else {
                if (p >= data.size) break
                val b1 = data[p++].toInt() and 0xFF
                when {
                    b1 == 0xFE -> { // RGB
                        r = data[p++].toInt() and 0xFF
                        g = data[p++].toInt() and 0xFF
                        b = data[p++].toInt() and 0xFF
                    }
                    b1 == 0xFF -> { // RGBA
                        r = data[p++].toInt() and 0xFF
                        g = data[p++].toInt() and 0xFF
                        b = data[p++].toInt() and 0xFF
                        a = data[p++].toInt() and 0xFF
                    }
                    b1 and 0xC0 == 0x00 -> { // INDEX
                        val v = index[b1]
                        a = (v ushr 24) and 0xFF
                        r = (v ushr 16) and 0xFF
                        g = (v ushr 8) and 0xFF
                        b = v and 0xFF
                    }
                    b1 and 0xC0 == 0x40 -> { // DIFF
                        r = (r + ((b1 ushr 4) and 0x03) - 2) and 0xFF
                        g = (g + ((b1 ushr 2) and 0x03) - 2) and 0xFF
                        b = (b + (b1 and 0x03) - 2) and 0xFF
                    }
                    b1 and 0xC0 == 0x80 -> { // LUMA
                        val b2 = data[p++].toInt() and 0xFF
                        val dg = (b1 and 0x3F) - 32
                        r = (r + dg + ((b2 ushr 4) and 0x0F) - 8) and 0xFF
                        g = (g + dg) and 0xFF
                        b = (b + dg + (b2 and 0x0F) - 8) and 0xFF
                    }
                    else -> run = b1 and 0x3F // RUN
                }
                index[((r * 3 + g * 5 + b * 7 + a * 11) % 64)] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
            px[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
            i++
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    // ---------------- farbfeld ----------------
    private fun decodeFarbfeld(f: File): Bitmap? {
        val data = readImage(f) ?: return null
        if (data.size < 16) return null
        val w = beInt(data, 8)
        val h = beInt(data, 12)
        if (!okSize(w, h)) return null
        if (data.size < 16 + w * h * 8) return null
        val px = IntArray(w * h)
        var p = 16
        for (i in px.indices) {
            val r = ((data[p].toInt() and 0xFF) shl 8) or (data[p + 1].toInt() and 0xFF)
            val g = ((data[p + 2].toInt() and 0xFF) shl 8) or (data[p + 3].toInt() and 0xFF)
            val b = ((data[p + 4].toInt() and 0xFF) shl 8) or (data[p + 5].toInt() and 0xFF)
            val a = ((data[p + 6].toInt() and 0xFF) shl 8) or (data[p + 7].toInt() and 0xFF)
            px[i] = ((a shr 8) shl 24) or ((r shr 8) shl 16) or ((g shr 8) shl 8) or (b shr 8)
            p += 8
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    // ---------------- PNM (P1..P6) ----------------
    private fun decodePnm(f: File): Bitmap? {
        val data = readImage(f) ?: return null
        var p = 0
        fun skipWs() {
            while (p < data.size) {
                val c = data[p].toInt() and 0xFF
                if (c == '#'.code) {
                    while (p < data.size && (data[p].toInt() and 0xFF) != 10) p++
                } else if (c == 32 || c == 9 || c == 10 || c == 13) p++ else break
            }
        }
        fun token(): String {
            skipWs()
            val sb = StringBuilder()
            while (p < data.size) {
                val c = data[p].toInt() and 0xFF
                if (c == 32 || c == 9 || c == 10 || c == 13) break
                sb.append(c.toChar()); p++
            }
            return sb.toString()
        }
        val magic = token()
        if (magic.length != 2 || magic[0] != 'P') return null
        val type = magic[1] - '0'
        val w = token().toIntOrNull() ?: return null
        val h = token().toIntOrNull() ?: return null
        if (!okSize(w, h)) return null
        val maxv = if (type == 1 || type == 4) 1 else (token().toIntOrNull() ?: return null)
        if (maxv <= 0) return null
        val px = IntArray(w * h)
        when (type) {
            1, 2 -> { // ASCII bitmap / grayscale
                for (i in px.indices) {
                    val v = token().toIntOrNull() ?: 0
                    val g = if (type == 1) (if (v == 0) 255 else 0) else (v * 255 / maxv).coerceIn(0, 255)
                    px[i] = (255 shl 24) or (g shl 16) or (g shl 8) or g
                }
            }
            3 -> { // ASCII RGB
                for (i in px.indices) {
                    val r = (token().toIntOrNull() ?: 0) * 255 / maxv
                    val g = (token().toIntOrNull() ?: 0) * 255 / maxv
                    val b = (token().toIntOrNull() ?: 0) * 255 / maxv
                    px[i] = (255 shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
                }
            }
            4 -> { // binary bitmap
                p++ // 单个空白
                val rowBytes = (w + 7) / 8
                if (data.size < p + rowBytes * h) return null
                for (y in 0 until h) for (x in 0 until w) {
                    val bit = (data[p + y * rowBytes + x / 8].toInt() shr (7 - (x % 8))) and 1
                    val g = if (bit == 0) 255 else 0
                    px[y * w + x] = (255 shl 24) or (g shl 16) or (g shl 8) or g
                }
            }
            5 -> { // binary grayscale
                p++
                val bytesPer = if (maxv > 255) 2 else 1
                if (data.size < p + w * h * bytesPer) return null
                for (i in px.indices) {
                    val v = if (bytesPer == 2) beShort(data, p + i * 2) else (data[p + i].toInt() and 0xFF)
                    val g = (v * 255 / maxv).coerceIn(0, 255)
                    px[i] = (255 shl 24) or (g shl 16) or (g shl 8) or g
                }
            }
            6 -> { // binary RGB
                p++
                val bytesPer = if (maxv > 255) 2 else 1
                val stride = 3 * bytesPer
                if (data.size < p + w * h * stride) return null
                for (i in px.indices) {
                    val o = p + i * stride
                    val r = if (bytesPer == 2) beShort(data, o) else (data[o].toInt() and 0xFF)
                    val g = if (bytesPer == 2) beShort(data, o + 2) else (data[o + 1].toInt() and 0xFF)
                    val b = if (bytesPer == 2) beShort(data, o + 4) else (data[o + 2].toInt() and 0xFF)
                    px[i] = (255 shl 24) or
                        (((r * 255 / maxv).coerceIn(0, 255)) shl 16) or
                        (((g * 255 / maxv).coerceIn(0, 255)) shl 8) or
                        ((b * 255 / maxv).coerceIn(0, 255))
                }
            }
            else -> return null
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    // ---------------- PAM (P7) ----------------
    private fun decodePam(f: File): Bitmap? {
        val data = readImage(f) ?: return null
        var p = 0
        val headers = HashMap<String, String>()
        while (p < data.size) {
            val line = StringBuilder()
            while (p < data.size && (data[p].toInt() and 0xFF) != 10) {
                line.append((data[p].toInt() and 0xFF).toChar()); p++
            }
            p++
            val l = line.toString().trim()
            if (l.isEmpty() || l.startsWith("#")) continue
            if (l == "ENDHDR") break
            val sp = l.indexOf(' ')
            if (sp > 0) headers[l.substring(0, sp).uppercase()] = l.substring(sp + 1).trim()
        }
        val w = headers["WIDTH"]?.toIntOrNull() ?: return null
        val h = headers["HEIGHT"]?.toIntOrNull() ?: return null
        val depth = headers["DEPTH"]?.toIntOrNull() ?: 4
        val maxv = headers["MAXVAL"]?.toIntOrNull() ?: 255
        if (!okSize(w, h)) return null
        val bytesPer = if (maxv > 255) 2 else 1
        if (data.size < p + w * h * depth * bytesPer) return null
        val px = IntArray(w * h)
        for (i in px.indices) {
            val o = p + i * depth * bytesPer
            fun sample(k: Int): Int {
                val off = o + k * bytesPer
                val v = if (bytesPer == 2) beShort(data, off) else (data[off].toInt() and 0xFF)
                return (v * 255 / maxv).coerceIn(0, 255)
            }
            val r = sample(0)
            val g = if (depth >= 3) sample(1) else r
            val b = if (depth >= 3) sample(2) else r
            val a = if (depth >= 2 && depth != 3) sample(depth - 1) else 255
            px[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    // ---------------- WBMP ----------------
    private fun decodeWbmp(f: File): Bitmap? {
        val data = readImage(f) ?: return null
        var p = 2
        fun mb(): Int {
            var v = 0
            while (p < data.size) {
                val b = data[p++].toInt() and 0xFF
                v = (v shl 7) or (b and 0x7F)
                if (b and 0x80 == 0) break
            }
            return v
        }
        val w = mb()
        val h = mb()
        if (!okSize(w, h)) return null
        val rowBytes = (w + 7) / 8
        if (data.size < p + rowBytes * h) return null
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val bit = (data[p + y * rowBytes + x / 8].toInt() shr (7 - (x % 8))) and 1
            val g = if (bit == 0) 255 else 0
            px[y * w + x] = (255 shl 24) or (g shl 16) or (g shl 8) or g
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    // ---------------- XBM ----------------
    private fun looksLikeXbm(f: File): Boolean = try {
        val head = f.inputStream().use { ins ->
            val b = ByteArray(512)
            val n = ins.read(b)
            String(b, 0, maxOf(n, 0), Charsets.ISO_8859_1)
        }
        head.contains("#define") && head.contains("_width") && head.contains("_height")
    } catch (_: Throwable) {
        false
    }

    private fun decodeXbm(f: File): Bitmap? {
        val text = TextRead.prefix(f, 4 * 1024 * 1024) ?: return null
        fun num(key: String): Int? = Regex("$key\\s+(\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull()
        val w = num("_width") ?: return null
        val h = num("_height") ?: return null
        if (!okSize(w, h)) return null
        val hex = Regex("0[xX][0-9a-fA-F]{2}").findAll(text).map { it.value.substring(2).toInt(16) }.toList()
        val rowBytes = (w + 7) / 8
        if (hex.size < rowBytes * h) return null
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val bit = (hex[y * rowBytes + x / 8] shr (x % 8)) and 1
            val g = if (bit == 1) 0 else 255
            px[y * w + x] = (255 shl 24) or (g shl 16) or (g shl 8) or g
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    // ---------------- PCX ----------------
    private fun decodePcx(f: File): Bitmap? {
        val data = readImage(f) ?: return null
        if (data.size < 128) return null
        val encoding = data[2].toInt() and 0xFF
        val bitsPerPixel = data[3].toInt() and 0xFF
        var xmin = leShort(data, 4); var ymin = leShort(data, 6)
        val xmax = leShort(data, 8); val ymax = leShort(data, 10)
        val planes = data[65].toInt() and 0xFF
        var bytesPerLine = leShort(data, 66)
        if ((bitsPerPixel != 8 && bitsPerPixel != 1) || (planes != 1 && planes != 3)) return null
        val w = xmax - xmin + 1
        val h = ymax - ymin + 1
        if (!okSize(w, h)) return null
        if (bytesPerLine <= 0) bytesPerLine = w
        // RLE 解出原始扫描行
        val total = bytesPerLine * planes * h
        val raw = ByteArray(total)
        var p = 128
        var o = 0
        while (o < total && p < data.size) {
            val b = data[p++].toInt() and 0xFF
            if (encoding == 1 && b and 0xC0 == 0xC0) {
                val n = b and 0x3F
                if (p >= data.size) break
                val v = data[p++]
                for (k in 0 until n) {
                    if (o >= total) break
                    raw[o++] = v
                }
            } else {
                raw[o++] = b.toByte()
            }
        }
        val px = IntArray(w * h)
        // 1bpp（单色/16 色）PCX：每字节 8 个像素，颜色取头部 16 色调色板
        if (bitsPerPixel == 1 && planes == 1) {
            val pal = ByteArray(48)
            if (data.size >= 64) System.arraycopy(data, 16, pal, 0, 48)
            for (y in 0 until h) for (x in 0 until w) {
                val byte = raw[y * bytesPerLine + x / 8].toInt() and 0xFF
                val bit = (byte shr (7 - (x % 8))) and 1
                px[y * w + x] = (255 shl 24) or ((pal[bit * 3].toInt() and 0xFF) shl 16) or
                    ((pal[bit * 3 + 1].toInt() and 0xFF) shl 8) or (pal[bit * 3 + 2].toInt() and 0xFF)
            }
            return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        }
        if (planes == 3) {
            val off = IntArray(3)
            for (i in 0 until 3) {
                val at = raw.size - 769
                if (at > 0 && (data[at].toInt() and 0xFF) == 0x0C) {
                    val pal = ByteArray(768)
                    System.arraycopy(data, at + 1, pal, 0, 768)
                    // 每行 3 平面 8bpp：每像素只有 1 字节色号（旧式 8bit 调色板）
                    val idx = IntArray(w * h)
                    for (y in 0 until h) for (x in 0 until w) {
                        idx[y * w + x] = raw[(y * 3 + 0) * bytesPerLine + x].toInt() and 0xFF
                    }
                    for (i2 in px.indices) {
                        val vi = (idx[i2] * 3).coerceAtMost(765)
                        px[i2] = (255 shl 24) or ((pal[vi].toInt() and 0xFF) shl 16) or
                            ((pal[vi + 1].toInt() and 0xFF) shl 8) or (pal[vi + 2].toInt() and 0xFF)
                    }
                    return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
                }
                off[i] = i * bytesPerLine
            }
            for (y in 0 until h) for (x in 0 until w) {
                val base = y * bytesPerLine * 3
                val r = raw[base + x].toInt() and 0xFF
                val g = raw[base + bytesPerLine + x].toInt() and 0xFF
                val b2 = raw[base + bytesPerLine * 2 + x].toInt() and 0xFF
                px[y * w + x] = (255 shl 24) or (r shl 16) or (g shl 8) or b2
            }
            return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        }
        // 8bpp 单平面 + 末 769 字节调色板
        val palAt = data.size - 769
        val pal = ByteArray(768)
        if (palAt > 128 && (data[palAt].toInt() and 0xFF) == 0x0C) {
            System.arraycopy(data, palAt + 1, pal, 0, 768)
        } else {
            for (i in 0 until 256) {
                pal[i * 3] = i.toByte(); pal[i * 3 + 1] = i.toByte(); pal[i * 3 + 2] = i.toByte()
            }
        }
        for (y in 0 until h) for (x in 0 until w) {
            val idx = raw[y * bytesPerLine + x].toInt() and 0xFF
            px[y * w + x] = (255 shl 24) or ((pal[idx * 3].toInt() and 0xFF) shl 16) or
                ((pal[idx * 3 + 1].toInt() and 0xFF) shl 8) or (pal[idx * 3 + 2].toInt() and 0xFF)
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    // ---------------- TGA ----------------
    private fun decodeTga(f: File): Bitmap? {
        val data = readImage(f) ?: return null
        if (data.size < 18) return null
        val idLen = data[0].toInt() and 0xFF
        val cmapType = data[1].toInt() and 0xFF
        val imgType = data[2].toInt() and 0xFF
        val cmapFirst = leShort(data, 3)
        val cmapLen = leShort(data, 5)
        val cmapBits = data[7].toInt() and 0xFF
        val w = leShort(data, 12)
        val h = leShort(data, 14)
        val bpp = data[16].toInt() and 0xFF
        val desc = data[17].toInt() and 0xFF
        if (!okSize(w, h)) return null
        var p = 18 + idLen
        var palette: IntArray? = null
        if (cmapType == 1 && cmapLen > 0) {
            val entryBytes = (cmapBits + 7) / 8
            if (data.size < p + cmapLen * entryBytes) return null
            palette = IntArray(cmapFirst + cmapLen)
            for (i in 0 until cmapLen) {
                val o = p + i * entryBytes
                val c = when (cmapBits) {
                    24 -> (255 shl 24) or ((data[o + 2].toInt() and 0xFF) shl 16) or
                        ((data[o + 1].toInt() and 0xFF) shl 8) or (data[o].toInt() and 0xFF)
                    32 -> ((data[o + 3].toInt() and 0xFF) shl 24) or ((data[o + 2].toInt() and 0xFF) shl 16) or
                        ((data[o + 1].toInt() and 0xFF) shl 8) or (data[o].toInt() and 0xFF)
                    else -> (255 shl 24)
                }
                palette[cmapFirst + i] = c
            }
            p += cmapLen * entryBytes
        }
        val px = IntArray(w * h)
        val bytesPer = (bpp + 7) / 8
        if (bytesPer <= 0) return null
        var idx = 0
        fun put(color: Int) {
            if (idx < px.size) px[idx++] = color
        }
        fun readPixel(at: Int): Int {
            return when (imgType) {
                1, 9 -> {
                    val ci = if (bpp == 16) leShort(data, at) else (data[at].toInt() and 0xFF)
                    palette?.getOrNull(ci) ?: 0
                }
                3, 11 -> {
                    val g = data[at].toInt() and 0xFF
                    (255 shl 24) or (g shl 16) or (g shl 8) or g
                }
                else -> when (bpp) {
                    32 -> ((data[at + 3].toInt() and 0xFF) shl 24) or ((data[at + 2].toInt() and 0xFF) shl 16) or
                        ((data[at + 1].toInt() and 0xFF) shl 8) or (data[at].toInt() and 0xFF)
                    24 -> (255 shl 24) or ((data[at + 2].toInt() and 0xFF) shl 16) or
                        ((data[at + 1].toInt() and 0xFF) shl 8) or (data[at].toInt() and 0xFF)
                    16 -> {
                        val v = leShort(data, at)
                        val r = ((v shr 10) and 0x1F) * 255 / 31
                        val g = ((v shr 5) and 0x1F) * 255 / 31
                        val b = (v and 0x1F) * 255 / 31
                        (255 shl 24) or (r shl 16) or (g shl 8) or b
                    }
                    else -> 0
                }
            }
        }
        val rle = imgType >= 9
        while (idx < px.size && p < data.size) {
            if (rle) {
                val hdr = data[p++].toInt() and 0xFF
                val n = (hdr and 0x7F) + 1
                if (hdr and 0x80 != 0) {
                    val c = readPixel(p)
                    p += bytesPer
                    repeat(n) { put(c) }
                } else {
                    repeat(n) {
                        if (p + bytesPer <= data.size) {
                            put(readPixel(p))
                            p += bytesPer
                        }
                    }
                }
            } else {
                if (p + bytesPer > data.size) break
                put(readPixel(p))
                p += bytesPer
            }
        }
        // 原点在左下角时上下翻转
        if (desc and 0x20 == 0) {
            for (y in 0 until h / 2) {
                for (x in 0 until w) {
                    val a = y * w + x
                    val b2 = (h - 1 - y) * w + x
                    val t = px[a]; px[a] = px[b2]; px[b2] = t
                }
            }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    // ---------------- GEM Raster (Atari ST / GEM Paint .img) ----------------
    /**
     * GEM Raster 的 1/4/8 平面 RLE。很多 .img 其实不是照片，而是 Atari/GEM 位图；
     * 系统 BitmapFactory 完全不认，必须自己按 GEM 的 bit-run 规则解。
     */
    private fun decodeGem(f: File, h: ImageDiskKind.GemHead): Bitmap? {
        val data = readImage(f) ?: return null
        if (!okSize(h.width, h.height)) return null
        val rowBytes = (h.width + 7) / 8
        // 4 平面的 GEM 头后面就是 16 色调色板（每色 0x0RGB，4 位/通道）
        val pal = if (h.planes == 4 && h.headerBytes >= 16 + 32) {
            IntArray(16) { i ->
                val o = 16 + i * 2
                val v = ((data[o].toInt() and 0xFF) shl 8) or (data[o + 1].toInt() and 0xFF)
                val r = ((v shr 8) and 0x0F) * 17
                val g = ((v shr 4) and 0x0F) * 17
                val b = (v and 0x0F) * 17
                (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        } else GEM16
        val px = IntArray(h.width * h.height)
        var p = h.headerBytes
        var y = 0
        while (y < h.height && p < data.size) {
            val planes = ArrayList<ByteArray>(h.planes)
            var repeat = 0
            for (pl in 0 until h.planes) {
                if (p >= data.size) break
                var start = p
                var rep = 0
                if (start + 3 < data.size &&
                    (data[start].toInt() and 0xFF) == 0 && (data[start + 1].toInt() and 0xFF) == 0 &&
                    (data[start + 2].toInt() and 0xFF) == 0xFF
                ) {
                    rep = data[start + 3].toInt() and 0xFF
                    start += 4
                }
                val row = ByteArray(rowBytes)
                var bit = 0
                var q = start
                while (bit < rowBytes * 8 && q < data.size) {
                    val b = data[q++].toInt() and 0xFF
                    when {
                        b == 0x80 -> { // literal run
                            if (q >= data.size) break
                            val n = data[q++].toInt() and 0xFF
                            var k = 0
                            while (k < n && bit < rowBytes * 8 && q < data.size) {
                                putGemByte(row, bit, data[q++].toInt() and 0xFF)
                                bit += 8
                                k++
                            }
                        }
                        b == 0x00 -> { // pattern
                            if (q >= data.size) break
                            val n = data[q++].toInt() and 0xFF
                            if (n <= 0) break
                            var k = 0
                            while (bit < rowBytes * 8) {
                                if (q + (k % n) >= data.size) break
                                putGemByte(row, bit, data[q + (k % n)].toInt() and 0xFF)
                                bit += 8
                                k++
                                if (k >= n * h.patternLen) break
                            }
                            q += n
                            // 如果 pattern 没填满一行，继续读后续编码
                        }
                        else -> { // black/white bit run
                            val n = b and 0x7F
                            val black = (b and 0x80) != 0
                            var k = 0
                            while (k < n && bit < rowBytes * 8) {
                                if (black) row[bit / 8] = (row[bit / 8].toInt() or (0x80 ushr (bit % 8))).toByte()
                                bit++
                                k++
                            }
                        }
                    }
                }
                p = q
                if (rep > 0) repeat = maxOf(repeat, rep)
                planes.add(row)
            }
            if (planes.size < h.planes) break
            val times = repeat + 1
            repeat(times.coerceAtMost(h.height - y)) {
                for (x in 0 until h.width) {
                    val idx = when (h.planes) {
                        1 -> {
                            val bit = (planes[0][x / 8].toInt() ushr (7 - (x % 8))) and 1
                            if (bit == 0) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
                        }
                        4 -> {
                            var v = 0
                            for (pl in 0 until 4) v = (v shl 1) or ((planes[pl][x / 8].toInt() ushr (7 - (x % 8))) and 1)
                            pal[v and 15]
                        }
                        else -> {
                            var g = 0
                            for (pl in 0 until minOf(8, planes.size)) {
                                g = (g shl 1) or ((planes[pl][x / 8].toInt() ushr (7 - (x % 8))) and 1)
                            }
                            (0xFF shl 24) or (g shl 16) or (g shl 8) or g
                        }
                    }
                    px[(y + it) * h.width + x] = idx
                }
            }
            y += times
        }
        if (y <= 0) return null
        return Bitmap.createBitmap(px, h.width, h.height, Bitmap.Config.ARGB_8888)
    }

    private fun putGemByte(row: ByteArray, bit: Int, b: Int) {
        if (bit / 8 >= row.size) return
        row[bit / 8] = b.toByte()
    }

    private val GEM16 = intArrayOf(
        0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFF0000AA.toInt(), 0xFF00AA00.toInt(),
        0xFFAA0000.toInt(), 0xFF00AAAA.toInt(), 0xFFAA00AA.toInt(), 0xFFAA5500.toInt(),
        0xFFAAAAAA.toInt(), 0xFFFF5555.toInt(), 0xFF55FF55.toInt(), 0xFFFFFF55.toInt(),
        0xFF5555FF.toInt(), 0xFFFF55FF.toInt(), 0xFF55FFFF.toInt(), 0xFFFFFFFF.toInt()
    )

    // ---------------- DDS (DXT1 / DXT3 / DXT5) ----------------
    private fun decodeDds(f: File): Bitmap? {
        val data = readImage(f) ?: return null
        if (data.size < 128) return null
        val h = leInt(data, 12)
        val w = leInt(data, 16)
        if (!okSize(w, h)) return null
        val fourcc = String(data, 84, 4, Charsets.ISO_8859_1)
        val linear = leInt(data, 80)
        if (linear and 0x4 == 0 && fourcc == "DX10") return null
        val blockBytes = when (fourcc) {
            "DXT1" -> 8
            "DXT3", "DXT5" -> 16
            else -> {
                // 未压缩 32bpp
                if (bppOf(data) == 32 && data.size >= 128 + w * h * 4) {
                    val px = IntArray(w * h)
                    for (y in 0 until h) for (x in 0 until w) {
                        val o = 128 + (y * w + x) * 4
                        px[y * w + x] = ((data[o + 3].toInt() and 0xFF) shl 24) or
                            ((data[o + 2].toInt() and 0xFF) shl 16) or
                            ((data[o + 1].toInt() and 0xFF) shl 8) or (data[o].toInt() and 0xFF)
                    }
                    return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
                }
                return null
            }
        }
        val bw = (w + 3) / 4
        val bh = (h + 3) / 4
        if (data.size < 128 + bw * bh * blockBytes) return null
        val px = IntArray(w * h)
        val colors = IntArray(4)
        var p = 128
        for (by in 0 until bh) for (bx in 0 until bw) {
            // DXT3/DXT5 的 16 字节块是「前 8 字节 alpha、后 8 字节颜色」；
            // DXT1 没有 alpha 半块，颜色仍在 p。颜色索引紧跟 c0/c1，即颜色段 +4。
            val colorOff = if (fourcc == "DXT1") p else p + 8
            val alphaOff = p
            val c0 = leShort(data, colorOff)
            val c1 = leShort(data, colorOff + 2)
            colors[0] = rgb565(c0)
            colors[1] = rgb565(c1)
            if (fourcc == "DXT1" && c0 <= c1) {
                colors[2] = mix(colors[0], colors[1], 1, 1, 2, 0)
                colors[3] = 0
            } else {
                colors[2] = mix(colors[0], colors[1], 2, 1, 3, 255)
                colors[3] = mix(colors[0], colors[1], 1, 2, 3, 255)
            }
            val bitsOff = colorOff + 4
            for (i in 0 until 16) {
                val x = bx * 4 + (i % 4)
                val y = by * 4 + (i / 4)
                if (x >= w || y >= h) continue
                var color: Int
                if (fourcc == "DXT1") {
                    val bits = leInt(data, bitsOff)
                    color = colors[(bits shr (2 * i)) and 3]
                } else {
                    // colorOff/alphaOff 已按规范分开，颜色索引在颜色段 +4
                    val bits = leInt(data, bitsOff)
                    color = colors[(bits shr (2 * i)) and 3]
                    if (fourcc == "DXT5") {
                        color = (alphaDxt5(data, alphaOff, i) shl 24) or (color and 0x00FFFFFF)
                    } else {
                        val ab = data[alphaOff + i / 2].toInt() and 0xFF
                        val a = if (i % 2 == 0) (ab and 0x0F) * 17 else (ab shr 4) * 17
                        color = (a shl 24) or (color and 0x00FFFFFF)
                    }
                }
                px[y * w + x] = color
            }
            p += blockBytes
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun alphaDxt5(data: ByteArray, off: Int, i: Int): Int {
        val a0 = data[off].toInt() and 0xFF
        val a1 = data[off + 1].toInt() and 0xFF
        val table = IntArray(8)
        table[0] = a0; table[1] = a1
        if (a0 > a1) {
            for (k in 2..7) table[k] = ((8 - k) * a0 + (k - 1) * a1) / 7
        } else {
            for (k in 2..5) table[k] = ((6 - k) * a0 + (k - 1) * a1) / 5
            table[6] = 0; table[7] = 255
        }
        val bitPos = i * 3
        val byteAt = off + 2 + bitPos / 8
        if (byteAt + 1 >= data.size) return 255
        val v = ((data[byteAt].toInt() and 0xFF) or ((data[byteAt + 1].toInt() and 0xFF) shl 8)) shr (bitPos % 8)
        return table[v and 7]
    }

    private fun rgb565(c: Int): Int {
        val r = ((c shr 11) and 0x1F) * 255 / 31
        val g = ((c shr 5) and 0x3F) * 255 / 63
        val b = (c and 0x1F) * 255 / 31
        return (255 shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun mix(c0: Int, c1: Int, w0: Int, w1: Int, div: Int, alpha: Int): Int {
        val r = (((c0 shr 16) and 0xFF) * w0 + ((c1 shr 16) and 0xFF) * w1) / div
        val g = (((c0 shr 8) and 0xFF) * w0 + ((c1 shr 8) and 0xFF) * w1) / div
        val b = ((c0 and 0xFF) * w0 + (c1 and 0xFF) * w1) / div
        return (alpha shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun bppOf(data: ByteArray): Int = leShort(data, 88)

    // ---------------- 小工具 ----------------
    private fun beInt(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or
            ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)

    private fun beShort(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)

    private fun leInt(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)

    private fun leShort(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    /** 解码后统一落成缓存 PNG，方便复用系统的图片查看器（缩放、分享、EXIF 面板） */
    fun decodeToCache(ctx: android.content.Context, f: File): String? {
        val bmp = decode(f) ?: return null
        return try {
            val dir = File(ctx.cacheDir, "imgx")
            if (!dir.exists()) dir.mkdirs()
            val out = File(dir, f.name.hashCode().toString() + "_" + f.length() + ".png")
            if (!out.exists()) {
                java.io.FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            bmp.recycle()
            out.absolutePath
        } catch (_: Throwable) {
            try { bmp.recycle() } catch (_: Throwable) {}
            null
        }
    }
}
