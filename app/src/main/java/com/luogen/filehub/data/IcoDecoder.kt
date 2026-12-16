package com.luogen.filehub.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.RandomAccessFile

/**
 * ICO / CUR 图标解码：PNG 内嵌的直接解，BMP(DIB) 的手工拼像素。
 * 手机相册/图库一般都不认 ICO，这里补上，点开就能当图片看。
 */
object IcoDecoder {

    val EXT = setOf("ico", "cur", "icns")

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXT

    fun decode(f: File): Bitmap? {
        if (f.name.substringAfterLast('.', "").lowercase() == "icns") return decodeIcns(f)
        return try {
            RandomAccessFile(f, "r").use { raf ->
                val reserved = readUShort(raf)
                val type = readUShort(raf)
                val count = readUShort(raf)
                if (reserved != 0 || (type != 1 && type != 2) || count <= 0 || count > 64) return null
                var bestOff = -1L
                var bestLen = 0
                var bestSize = -1
                repeat(count) {
                    val w = raf.readUnsignedByte().let { if (it == 0) 256 else it }
                    val h = raf.readUnsignedByte().let { if (it == 0) 256 else it }
                    raf.readUnsignedByte()   // colors
                    raf.readUnsignedByte()   // reserved
                    readUShort(raf)          // planes / hotspot x
                    readUShort(raf)          // bpp / hotspot y
                    val size = readInt(raf)
                    val off = readInt(raf).toLong() and 0xFFFFFFFFL
                    val px = w * h
                    if (px > bestSize && size > 0) {
                        bestSize = px
                        bestOff = off
                        bestLen = size
                    }
                }
                if (bestOff < 0) return null
                val bytes = ByteArray(bestLen)
                raf.seek(bestOff)
                raf.readFully(bytes)
                decodeEntry(bytes)
            }
        } catch (_: Throwable) {
            null
        }
    }

    /** 解一整段 ICO/CUR 文件字节（ANI 的每一帧就是这样一段） */
    fun decodeBytes(data: ByteArray): Bitmap? {
        return try {
            if (data.size < 6) return null
            fun u16(o: Int) = (data[o].toInt() and 0xFF) or ((data[o + 1].toInt() and 0xFF) shl 8)
            fun i32(o: Int) = (data[o].toInt() and 0xFF) or ((data[o + 1].toInt() and 0xFF) shl 8) or
                ((data[o + 2].toInt() and 0xFF) shl 16) or ((data[o + 3].toInt() and 0xFF) shl 24)
            val count = u16(4)
            if (u16(0) != 0 || count <= 0 || count > 64) return null
            var bestOff = -1
            var bestLen = 0
            var bestSize = -1
            for (i in 0 until count) {
                val e = 6 + i * 16
                if (e + 16 > data.size) break
                val w = (data[e].toInt() and 0xFF).let { if (it == 0) 256 else it }
                val h = (data[e + 1].toInt() and 0xFF).let { if (it == 0) 256 else it }
                val len = i32(e + 8)
                val off = i32(e + 12)
                if (len > 0 && off >= 0 && off + len <= data.size && w * h > bestSize) {
                    bestSize = w * h; bestOff = off; bestLen = len
                }
            }
            if (bestOff < 0) return null
            decodeEntry(data.copyOfRange(bestOff, bestOff + bestLen))
        } catch (_: Throwable) {
            null
        }
    }

    private fun decodeEntry(bytes: ByteArray): Bitmap? {
        // 内嵌 PNG
        if (bytes.size > 8 && (bytes[0].toInt() and 0xFF) == 0x89 && bytes[1].toInt() == 0x50) {
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
        if (bytes.size < 40) return null
        val headerSize = leInt(bytes, 0)
        val width = leInt(bytes, 4)
        val doubleHeight = leInt(bytes, 8)
        val bpp = leShort(bytes, 14)
        val height = doubleHeight / 2
        if (headerSize < 40 || width <= 0 || height <= 0 || width > 1024 || height > 1024) return null
        val pixelStart = headerSize
        val need32 = width * height * 4
        val need24 = ((width * 3 + 3) / 4) * 4 * height
        val need16 = ((width * 2 + 3) / 4) * 4 * height
        if (bpp == 32 && bytes.size >= pixelStart + need32) {
            val px = IntArray(width * height)
            var p = pixelStart
            for (y in height - 1 downTo 0) {
                for (x in 0 until width) {
                    val b = bytes[p].toInt() and 0xFF
                    val g = bytes[p + 1].toInt() and 0xFF
                    val r = bytes[p + 2].toInt() and 0xFF
                    val a = bytes[p + 3].toInt() and 0xFF
                    px[y * width + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                    p += 4
                }
            }
            return Bitmap.createBitmap(px, width, height, Bitmap.Config.ARGB_8888)
        }
        if (bpp == 8) {
            // 256 色调色板（BGRA 各 1 字节）紧跟在 BITMAPINFOHEADER 后面
            val palStart = headerSize
            val rowBytes = ((width + 3) / 4) * 4
            val pixStart = palStart + 1024
            if (bytes.size < pixStart + rowBytes * height) return null
            val px = IntArray(width * height)
            for (y in 0 until height) {
                val srcRow = height - 1 - y
                for (x in 0 until width) {
                    val idx = bytes[pixStart + srcRow * rowBytes + x].toInt() and 0xFF
                    val o = palStart + idx * 4
                    val b = bytes[o].toInt() and 0xFF
                    val g = bytes[o + 1].toInt() and 0xFF
                    val r = bytes[o + 2].toInt() and 0xFF
                    px[y * width + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            // AND 掩码：1 = 透明
            val maskStart = pixStart + rowBytes * height
            val maskRow = ((width + 31) / 32) * 4
            if (bytes.size >= maskStart + maskRow * height) {
                for (y in 0 until height) {
                    val srcRow = height - 1 - y
                    for (x in 0 until width) {
                        val bit = (bytes[maskStart + srcRow * maskRow + x / 8].toInt() shr (7 - (x % 8))) and 1
                        if (bit == 1) px[y * width + x] = px[y * width + x] and 0x00FFFFFF
                    }
                }
            }
            return Bitmap.createBitmap(px, width, height, Bitmap.Config.ARGB_8888)
        }
        if (bpp == 24 && bytes.size >= pixelStart + need24) {
            val px = IntArray(width * height)
            var p = pixelStart
            for (y in height - 1 downTo 0) {
                for (x in 0 until width) {
                    val b = bytes[p].toInt() and 0xFF
                    val g = bytes[p + 1].toInt() and 0xFF
                    val r = bytes[p + 2].toInt() and 0xFF
                    px[y * width + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    p += 3
                }
                p += ((width * 3 + 3) / 4) * 4 - width * 3
            }
            // 32bpp 之外的图标没 alpha，用 AND 掩码补透明
            val maskStart = pixelStart + need24
            val rowBytes = ((width + 31) / 32) * 4
            if (bpp == 24 && bytes.size >= maskStart + rowBytes * height) {
                var q = maskStart
                for (y in height - 1 downTo 0) {
                    for (x in 0 until width) {
                        val bit = (bytes[q + x / 8].toInt() shr (7 - (x % 8))) and 1
                        if (bit == 1) px[y * width + x] = px[y * width + x] and 0x00FFFFFF
                    }
                    q += rowBytes
                }
            }
            return Bitmap.createBitmap(px, width, height, Bitmap.Config.ARGB_8888)
        }
        return null
    }

    /** macOS .icns：只取里面最大的 PNG 段 */
    private fun decodeIcns(f: File): Bitmap? {
        return try {
            RandomAccessFile(f, "r").use { raf ->
                val magic = ByteArray(4).also { raf.readFully(it) }
                if (String(magic, Charsets.ISO_8859_1) != "icns") return null
                readIntBE(raf) // 总长度（ICNS 全是大端）
                var best: Bitmap? = null
                while (raf.filePointer + 8 <= raf.length()) {
                    val type = ByteArray(4).also { raf.readFully(it) }
                    val len = readIntBE(raf)
                    // 长度字段坏了就别继续按它分配内存
                    // len 含 8 字节块头；这里 remaining 是读完块头后的剩余，最后一个块
                    // len-8 == remaining，不能误判成越界而跳过最大图。
                    if (len < 8 || len - 8L > raf.length() - raf.filePointer) break
                    val payloadLen = len - 8
                    if (payloadLen <= 0) break
                    val data = ByteArray(payloadLen)
                    raf.readFully(data)
                    val bmp = BitmapFactory.decodeByteArray(data, 0, data.size)
                    if (bmp != null && (best == null || bmp.width * bmp.height > best!!.width * best!!.height)) {
                        best = bmp
                    }
                }
                best
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun readUShort(raf: RandomAccessFile): Int {
        val b1 = raf.readUnsignedByte()
        val b2 = raf.readUnsignedByte()
        return (b2 shl 8) or b1
    }

    private fun readIntBE(raf: RandomAccessFile): Int {
        val b1 = raf.readUnsignedByte()
        val b2 = raf.readUnsignedByte()
        val b3 = raf.readUnsignedByte()
        val b4 = raf.readUnsignedByte()
        return (b1 shl 24) or (b2 shl 16) or (b3 shl 8) or b4
    }

    private fun readInt(raf: RandomAccessFile): Int {
        val b1 = raf.readUnsignedByte()
        val b2 = raf.readUnsignedByte()
        val b3 = raf.readUnsignedByte()
        val b4 = raf.readUnsignedByte()
        return (b4 shl 24) or (b3 shl 16) or (b2 shl 8) or b1
    }

    private fun leInt(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)

    private fun leShort(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
}
