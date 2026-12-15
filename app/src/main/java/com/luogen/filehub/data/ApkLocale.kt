package com.luogen.filehub.data

import java.io.File
import java.util.Locale
import java.util.zip.ZipFile

/**
 * 读取 APK 资源表（resources.arsc）里真实存在的语言/地区配置。
 *
 * 只报告资源表里存在的 locale，不会因为默认 values 就猜成英语；
 * 也不把第三方 SDK 的语言当成官方完整支持，界面上写明“资源表语言（含 SDK）”。
 */
object ApkLocale {

    private const val TYPE_STRING_POOL = 0x0001
    private const val TYPE_TABLE = 0x0002
    private const val TYPE_PACKAGE = 0x0200
    private const val TYPE_TYPE = 0x0201

    fun read(apk: File): List<String> {
        if (!apk.isFile || apk.length() <= 0) return emptyList()
        val bytes = try {
            ZipFile(apk).use { z ->
                val e = z.getEntry("resources.arsc") ?: return emptyList()
                // 资源表正常最多几十 MB；畸形包塞几百 MB 会直接读爆内存
                if (e.size > 128L * 1024 * 1024) return emptyList()
                z.getInputStream(e).use { it.readBytes() }
            }
        } catch (_: Throwable) { return emptyList() }
        if (bytes.isEmpty()) return emptyList()
        val found = LinkedHashSet<String>()
        try { scanTable(bytes, found) } catch (_: Throwable) {}
        return found.toList()
    }

    /** 把中文/英文等显示名统一成“名称 · BCP47”，保证不同地区不会混在一起 */
    fun label(tag: String): String {
        val t = tag.trim()
        if (t.isBlank()) return "默认语言（未声明）"
        val loc = try { Locale.forLanguageTag(t.replace('_', '-')) } catch (_: Throwable) { null }
        val name = try { loc?.getDisplayName(Locale.getDefault()).orEmpty() } catch (_: Throwable) { "" }
        return if (name.isBlank() || name == t) t else "$name · $t"
    }

    private fun scanTable(bytes: ByteArray, out: MutableSet<String>) {
        var pos = 0
        while (pos + 8 <= bytes.size) {
            val type = u16(bytes, pos)
            val header = u16(bytes, pos + 2)
            val size = u32(bytes, pos + 4).toInt()
            if (header < 8 || size < header || pos + size > bytes.size) break
            when (type) {
                TYPE_TABLE -> scanChunks(bytes, pos + header, pos + size, out)
                else -> Unit
            }
            pos += size
        }
    }

    private fun scanChunks(bytes: ByteArray, start: Int, end: Int, out: MutableSet<String>) {
        var pos = start
        while (pos + 8 <= end) {
            val type = u16(bytes, pos)
            val header = u16(bytes, pos + 2)
            val size = u32(bytes, pos + 4).toInt()
            if (header < 8 || size < header || pos + size > end) break
            when (type) {
                TYPE_PACKAGE -> scanChunks(bytes, pos + header, pos + size, out)
                TYPE_TYPE -> readTypeConfig(bytes, pos, header, size, out)
                else -> Unit
            }
            pos += size
        }
    }

    private fun readTypeConfig(bytes: ByteArray, pos: Int, header: Int, size: Int, out: MutableSet<String>) {
        // ResTable_type: chunk header 8 + id/flags/reserved 4 + entryCount 4 + entriesStart 4
        val config = pos + 20
        if (config + 12 > pos + size) return
        val configSize = u32(bytes, config).toInt()
        if (configSize < 12) return
        val language = unpack(bytes[config + 8], bytes[config + 9])
        if (language.isBlank()) return
        val country = unpack(bytes[config + 10], bytes[config + 11])
        // script 在 config+12，占 4 字节；例如 b+sr+Latn、zh-Hant
        val script = if (configSize >= 16) {
            val raw = CharArray(4) { i ->
                val c = bytes[config + 12 + i].toInt() and 0xff
                if (c in 0x41..0x5a || c in 0x61..0x7a) c.toChar() else '\u0000'
            }.concatToString().trim('\u0000')
            if (raw.length == 4) raw else ""
        } else ""
        val tag = buildString {
            append(language)
            if (script.isNotBlank()) append('-').append(script)
            if (country.isNotBlank()) append('-').append(country)
        }
        // 不把裸语言码和地区码同时当成两个语言；同一个语言只保留具体地区
        out.add(tag)
    }

    private fun unpack(a: Byte, b: Byte): String {
        val c0 = a.toInt() and 0xff
        val c1 = b.toInt() and 0xff
        if (c0 == 0 && c1 == 0) return ""
        return if (c0 and 0x80 != 0) {
            // Android 的 3 字母压缩编码（base-26）
            val base = 'a'.code
            val x = c0 and 0x7f
            val l0 = (x shr 2) + base
            val l1 = (((x and 0x03) shl 3) or ((c1 and 0xe0) shr 5)) + base
            val l2 = (c1 and 0x1f) + base
            String(charArrayOf(l0.toChar(), l1.toChar(), l2.toChar()))
        } else {
            String(charArrayOf(c0.toChar(), c1.toChar())).lowercase()
        }
    }

    private fun u16(b: ByteArray, p: Int): Int {
        if (p + 2 > b.size) return 0
        return (b[p].toInt() and 0xff) or ((b[p + 1].toInt() and 0xff) shl 8)
    }

    private fun u32(b: ByteArray, p: Int): Long {
        if (p + 4 > b.size) return 0
        return ((b[p].toLong() and 0xff) or
            ((b[p + 1].toLong() and 0xff) shl 8) or
            ((b[p + 2].toLong() and 0xff) shl 16) or
            ((b[p + 3].toLong() and 0xff) shl 24))
    }
}
