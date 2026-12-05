package com.luogen.filehub.data

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * 文字编码嗅探：UTF-8 / UTF-16（带 BOM）/ GB18030。
 * 目的：GBK 的中文文本不再显示成乱码，也不是“不支持”，而是正常中文。
 */
object TextSniff {

    private val GB: Charset? = try { Charset.forName("GB18030") } catch (_: Throwable) { null }

    fun decode(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        // BOM
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte())
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte())
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte())
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            try {
                if (GB != null) GB.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPLACE)
                    .onUnmappableCharacter(CodingErrorAction.REPLACE)
                    .decode(ByteBuffer.wrap(bytes)).toString()
                else String(bytes, Charsets.ISO_8859_1)
            } catch (_: Throwable) {
                String(bytes, Charsets.ISO_8859_1)
            }
        }
    }

    /** 真正的“这是不是文本”判断：看字节，不看后缀 */
    fun isTextFile(f: File): Boolean {
        if (f.length() == 0L) return true
        val n = minOf(f.length(), 8192L).toInt()
        val b = ByteArray(n)
        try {
            java.io.FileInputStream(f).use { ins ->
                var got = 0
                while (got < n) {
                    val r = ins.read(b, got, n - got)
                    if (r <= 0) break
                    got += r
                }
            }
        } catch (_: Throwable) { return false }
        if (n >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte()) return true
        if (n >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()) return true
        var bad = 0
        for (i in 0 until n) {
            val v = b[i].toInt() and 0xFF
            if (v == 0) return false
            if (v < 0x09 || (v in 0x0E..0x1F) || v == 0x7F) bad++
        }
        return bad.toDouble() / n < 0.02
    }
}
