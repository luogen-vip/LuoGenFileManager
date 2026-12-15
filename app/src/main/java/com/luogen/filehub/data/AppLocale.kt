package com.luogen.filehub.data

import java.io.File
import java.util.Locale
import java.util.zip.ZipFile

/**
 * 严格口径：只报告“App 自己资源里的翻译语言”，尽量排除 AndroidX / Material /
 * Play Services / 各类第三方 SDK 自动带进来的 values-xx。
 *
 * 成品 APK 的资源已经合并，系统不会在 resources.arsc 里标注某个 key 来自哪个库；
 * 所以这里用资源 key 的库前缀白名单做剔除，并保留 App 自有 key（例如 app_name、
 * home、settings 这类）。如果过滤后一个语言都没有，就显示“默认语言（未声明）”，
 * 不再把依赖库语言冒充成 App 支持语言。
 */
object AppLocale {

    private const val TYPE_TABLE = 0x0002
    private const val TYPE_PACKAGE = 0x0200
    private const val TYPE_TYPE = 0x0201

    private val LIB_PREFIX = listOf(
        "abc_", "action_bar", "actionbar", "androidx_", "appcompat_", "browser_",
        "com_google_", "common_", "design_", "exo_", "exoplayer_", "google_",
        "library_", "m3_", "material_", "media3_", "mtrl_", "notification_",
        "preference_", "support_", "toolbar_", "viewpager_", "window_",
        "capture_", "camera_", "firebase_", "gms_", "play_", "zxing_", "call_notification", "close_drawer", "open_drawer", "close_sheet", "open_sheet", "bottom_sheet", "side_sheet",
        "copy_toast", "default_error_message", "default_popup_window_title", "dropdown_menu", "fallback_menu_item", "in_progress", "indeterminate", "m3c_", "navigation_menu", "not_selected", "range_end", "range_start", "search_menu_title", "selected", "state_", "status_bar_notification_info_overflow", "switch_role", "tab", "template_percent", "tooltip_", "androidx_startup"
    )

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

    fun label(tag: String): String = ApkLocale.label(tag)

    private fun scanTable(bytes: ByteArray, out: MutableSet<String>) {
        var pos = 0
        while (pos + 8 <= bytes.size) {
            val type = u16(bytes, pos)
            val header = u16(bytes, pos + 2)
            val size = u32(bytes, pos + 4).toInt()
            if (header < 8 || size < header || pos + size > bytes.size) break
            if (type == TYPE_TABLE) scanChunks(bytes, pos + header, pos + size, -1, -1, out)
            pos += size
        }
    }

    private fun scanChunks(bytes: ByteArray, start: Int, end: Int, keyPool: Int, typePool: Int, out: MutableSet<String>) {
        var pos = start
        while (pos + 8 <= end) {
            val type = u16(bytes, pos)
            val header = u16(bytes, pos + 2)
            val size = u32(bytes, pos + 4).toInt()
            if (header < 8 || size < header || pos + size > end) break
            when (type) {
                TYPE_PACKAGE -> {
                    // ResTable_package: name 128 UTF-16 = 256 字节；keyStrings 在 +276
                    val rawKeyPool = if (pos + 280 <= end) u32(bytes, pos + 276).toInt() else 0
                    val rawTypePool = if (pos + 272 <= end) u32(bytes, pos + 268).toInt() else 0
                    val kp = if (rawKeyPool > 0) pos + rawKeyPool else 0
                    val tp = if (rawTypePool > 0) pos + rawTypePool else 0
                    scanChunks(bytes, pos + header, pos + size, kp, tp, out)
                }
                TYPE_TYPE -> readType(bytes, pos, header, size, keyPool, typePool, out)
                else -> Unit
            }
            pos += size
        }
    }

    private fun readType(bytes: ByteArray, pos: Int, header: Int, size: Int, keyPool: Int, typePool: Int, out: MutableSet<String>) {
        // 只统计字符串资源；style/theme/attr/drawable 不是 App 的界面翻译语言
        val typeId = bytes[pos + 8].toInt() and 0xff
        val typeName = if (typePool > 0) readPoolString(bytes, typePool, typeId - 1) else ""
        if (typeName != "string" && typeName != "plurals" && typeName != "string-array") return
        val entryCount = u32(bytes, pos + 12).toInt()
        val entriesStart = u32(bytes, pos + 16).toInt()
        val offsetsStart = pos + header
        val config = pos + 20
        if (config + 12 > pos + size) return
        val configSize = u32(bytes, config).toInt()
        if (configSize < 12) return
        val language = unpack(bytes[config + 8], bytes[config + 9])
        if (language.isBlank()) return
        val country = unpack(bytes[config + 10], bytes[config + 11])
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
        if (entryCount <= 0 || entryCount > 200000 || entriesStart <= 0) return
        var i = 0
        while (i < entryCount && i < 200000) {
            val offPos = offsetsStart + i * 4
            if (offPos + 4 > pos + size) break
            val off = u32(bytes, offPos).toInt()
            if (off == 0) { i++; continue }
            val entry = pos + entriesStart + off
            if (entry + 8 > pos + size) break
            val keyIdx = u32(bytes, entry + 4).toInt()
            val key = readPoolString(bytes, keyPool, keyIdx)
            if (key.isNotBlank() && !isLibraryKey(key)) {
                out.add(tag)
                return
            }
            i++
        }
    }

    private fun isLibraryKey(raw: String): Boolean {
        // 某些 arsc 的 key 会残留长度前缀控制字节，先剥掉再判断库前缀
        val k = raw.dropWhile { it.code < 0x20 }.lowercase()
        return LIB_PREFIX.any { k.startsWith(it) }
    }

    /** 读 ResStringPool 中第 index 个字符串；key pool 和全局 pool 格式相同 */
    private fun readPoolString(bytes: ByteArray, pool: Int, index: Int): String {
        if (pool <= 0 || pool + 28 > bytes.size || index < 0) return ""
        val count = u32(bytes, pool + 8).toInt()
        if (index >= count || count > 200_000) return ""
        val stringsStart = u32(bytes, pool + 20).toInt()
        if (stringsStart <= 0) return ""
        val off = u32(bytes, pool + 28 + index * 4).toInt()
        val at = pool + stringsStart + off
        if (at < 0 || at >= bytes.size) return ""
        return try {
            val flags = u32(bytes, pool + 16)
            val utf8 = flags and 0x100L != 0L
            if (utf8) utf8String(bytes, at) else utf16String(bytes, at)
        } catch (_: Throwable) { "" }
    }

    private fun utf8String(b: ByteArray, at: Int): String {
        var p = at
        fun skipLen() {
            val first = b[p].toInt() and 0xff
            p++
            if (first and 0x80 != 0) p++
        }
        // Android ResStringPool 的 UTF-8 字符串有两个长度前缀：
        // 先 UTF-16 字符数，再 UTF-8 字节数；两个都跳过，避免 key 前多出控制字节。
        skipLen()
        skipLen()
        var end = p
        while (end < b.size && b[end].toInt() != 0) end++
        return String(b, p, end - p, Charsets.UTF_8)
    }

    private fun utf16String(b: ByteArray, at: Int): String {
        var p = at
        var len = u16(b, p)
        p += 2
        if (len and 0x8000 != 0) {
            len = (len and 0x7fff) shl 16
            len = len or u16(b, p)
            p += 2
        }
        if (len > (b.size - p) / 2) len = (b.size - p) / 2
        if (len <= 0) return ""
        val chars = CharArray(len)
        for (i in 0 until len) {
            if (p + 2 > b.size) return String(chars, 0, i)
            chars[i] = u16(b, p).toChar()
            p += 2
        }
        return String(chars)
    }

    private fun unpack(a: Byte, b: Byte): String {
        val c0 = a.toInt() and 0xff
        val c1 = b.toInt() and 0xff
        if (c0 == 0 && c1 == 0) return ""
        return if (c0 and 0x80 != 0) {
            val base = 'a'.code
            val x = c0 and 0x7f
            String(charArrayOf(
                ((x shr 2) + base).toChar(),
                ((((x and 0x03) shl 3) or ((c1 and 0xe0) shr 5)) + base).toChar(),
                ((c1 and 0x1f) + base).toChar()
            ))
        } else String(charArrayOf(c0.toChar(), c1.toChar())).lowercase()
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
