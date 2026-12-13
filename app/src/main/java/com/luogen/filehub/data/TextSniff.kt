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

    data class Sniffed(val charset: Charset, val bom: ByteArray)

    /** 嗅出编码和 BOM：保存时按原编码写回，GBK/UTF-16 文件不会被悄悄转成 UTF-8 */
    fun sniff(bytes: ByteArray): Sniffed {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte())
            return Sniffed(Charsets.UTF_8, byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte())
            return Sniffed(Charsets.UTF_16LE, byteArrayOf(0xFF.toByte(), 0xFE.toByte()))
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte())
            return Sniffed(Charsets.UTF_16BE, byteArrayOf(0xFE.toByte(), 0xFF.toByte()))
        // 注意：文件嗅探只读前缀时，末尾很可能正好切在一个 UTF-8 多字节字符中间。
        // 这时不能把整个文件判定成 GB18030，否则会把 UTF-8 中文整篇读成乱码。
        // 先去掉末尾不完整的 UTF-8 序列，再做严格校验。
        val end = completeUtf8End(bytes)
        if (end > 0 && isUtf8(bytes, end)) {
            return Sniffed(Charsets.UTF_8, ByteArray(0))
        }
        // 老版本曾把 UTF-8 文件按 GB18030 读成“汉字乱码”后再保存；
        // 这种文件的字节常常仍是一段合法 UTF-8。能还原就优先按 UTF-8 读。
        val gb = GB
        if (gb != null) {
            try {
                val gbText = String(bytes, gb)
                val back = gbText.toByteArray(gb)
                if (isUtf8(back, back.size) && cjkCount(String(back, Charsets.UTF_8)) >= 2) {
                    return Sniffed(Charsets.UTF_8, ByteArray(0))
                }
            } catch (_: Throwable) {}
        }
        return Sniffed(gb ?: Charsets.ISO_8859_1, ByteArray(0))
    }

    fun sniffFile(f: File): Sniffed {
        // 8 KB 前缀太容易在 UTF-8 多字节字符中间截断；最多读 1 MB，足够覆盖 60 KB 这类正文。
        val n = minOf(f.length(), 1024L * 1024L).toInt()
        if (n <= 0) return Sniffed(Charsets.UTF_8, ByteArray(0))
        val b = ByteArray(n)
        var got = 0
        return try {
            java.io.FileInputStream(f).use { ins ->
                while (got < n) {
                    val r = ins.read(b, got, n - got)
                    if (r <= 0) break
                    got += r
                }
            }
            sniff(b.copyOf(got))
        } catch (_: Throwable) {
            Sniffed(Charsets.UTF_8, ByteArray(0))
        }
    }

    /** 去掉末尾不完整的 UTF-8 序列，返回可以严格校验的结束位置。 */
    private fun completeUtf8End(bytes: ByteArray): Int {
        var end = bytes.size
        var cont = 0
        while (end > 0 && (bytes[end - 1].toInt() and 0xFF) in 0x80..0xBF) { cont++; end-- }
        if (end > 0) {
            val b = bytes[end - 1].toInt() and 0xFF
            val need = when {
                b >= 0xF0 && b <= 0xF7 -> 4
                b >= 0xE0 && b <= 0xEF -> 3
                b >= 0xC0 && b <= 0xDF -> 2
                else -> 1
            }
            if (cont + 1 < need) {
                // 末尾这一组多字节字符不完整：连起始字节一起排除
                end--
            } else {
                // 完整：把已经数过的 continuation 字节重新包含进来
                end += cont
            }
        } else if (cont > 0) return 0
        return end
    }

    private fun isUtf8(bytes: ByteArray, end: Int): Boolean {
        if (end <= 0) return false
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, 0, end))
            true
        } catch (_: CharacterCodingException) { false }
    }

    private fun cjkCount(s: String): Int = s.count { it.code in 0x4E00..0x9FFF }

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
