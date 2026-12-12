package com.luogen.filehub.data

import java.io.File
import java.io.RandomAccessFile

/** 只读 WIM 头：确认是不是微软 WIM/ESD，并读出映像数量；不假装能解内部文件 */
object WimProbe {
    data class Info(val images: Int, val parts: Int)

    fun probe(file: File): Info? {
        return try {
            RandomAccessFile(file, "r").use { raf ->
                if (file.length() < 0x30) return null
                val h = ByteArray(0x30)
                raf.readFully(h)
                if (String(h, 0, 8, Charsets.US_ASCII) != "MSWIM\u0000\u0000\u0000") return null
                fun u32(o: Int) = (h[o].toInt() and 0xFF) or ((h[o + 1].toInt() and 0xFF) shl 8) or
                    ((h[o + 2].toInt() and 0xFF) shl 16) or ((h[o + 3].toInt() and 0xFF) shl 24)
                val images = u32(0x2C)
                val parts = (h[0x2A].toInt() and 0xFF) or ((h[0x2B].toInt() and 0xFF) shl 8)
                Info(images.coerceAtLeast(0), parts.coerceAtLeast(1))
            }
        } catch (_: Throwable) { null }
    }
}
