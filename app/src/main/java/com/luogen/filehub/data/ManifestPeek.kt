package com.luogen.filehub.data

import java.io.File
import java.util.zip.ZipFile

/**
 * 直接读 APK 里的二进制 AndroidManifest.xml。
 *
 * 为什么不只用 PackageManager.getPackageArchiveInfo：
 * 很多 APKS/XAPK 里的 config split 在部分 ROM 上会让它返回 null（尤其是分包数量多、
 * 只有 split 清单、没有完整 resources 的包）。SAI 能装，是因为它自己解析清单。
 * 这里补一份纯 Java 的清单读取，解析失败时才回退，不影响原来能解析的包。
 */
object ManifestPeek {

    data class Info(
        val packageName: String,
        val versionName: String,
        val versionCode: Long,
        val minSdk: Int,
        val targetSdk: Int,
        val split: String,
        val label: String,
        val requiredSplitTypes: String = ""
    )

    private const val TYPE_STRING_POOL = 0x0001
    private const val TYPE_XML = 0x0003
    private const val TYPE_START_ELEMENT = 0x0102
    private const val TYPE_RESOURCE_MAP = 0x0180

    private const val ATTR_TYPE_STRING = 0x03
    private const val ATTR_TYPE_INT_DEC = 0x10
    private const val ATTR_TYPE_INT_HEX = 0x11
    private const val ATTR_TYPE_INT_BOOLEAN = 0x12

    fun read(apk: File): Info? {
        if (!apk.isFile || apk.length() <= 0) return null
        val bytes = try {
            ZipFile(apk).use { z ->
                val e = z.getEntry("AndroidManifest.xml") ?: return null
                // 清单正常不到几 MB，超过 8MB 一定是畸形包，不能整段读进内存
                if (e.size > 8L * 1024 * 1024) return null
                z.getInputStream(e).use { it.readBytes() }
            }
        } catch (_: Throwable) {
            return null
        }
        if (bytes.isEmpty()) return null
        if (bytes[0].toInt() == '<'.code) return readText(bytes)
        return try { readBinary(bytes) } catch (_: Throwable) { null }
    }

    /** 少数非标准 APK 里清单是明文 XML，简单兜底 */
    private fun readText(bytes: ByteArray): Info? {
        val s = String(bytes, Charsets.UTF_8)
        fun attr(name: String): String? =
            Regex("""$name\s*=\s*"([^"]*)"""").find(s)?.groupValues?.getOrNull(1)
        val pkg = attr("package") ?: return null
        val split = attr("split").orEmpty()
        return Info(
            packageName = pkg,
            versionName = attr("versionName").orEmpty(),
            versionCode = attr("versionCode")?.toLongOrNull() ?: 0L,
            minSdk = attr("minSdkVersion")?.toIntOrNull() ?: 0,
            targetSdk = attr("targetSdkVersion")?.toIntOrNull() ?: 0,
            split = split,
            label = attr("label").orEmpty(),
            requiredSplitTypes = attr("requiredSplitTypes").orEmpty()
        )
    }

    private fun readBinary(bytes: ByteArray): Info? {
        val strings = ArrayList<String>()
        var pos = 8 // 跳过 XML chunk header
        var pkg = ""
        var versionName = ""
        var versionCode = 0L
        var versionCodeMajor = 0L
        var minSdk = 0
        var targetSdk = 0
        var split = ""
        var label = ""
        var requiredSplitTypes = ""

        while (pos + 8 <= bytes.size) {
            val type = u16(bytes, pos)
            val headerSize = u16(bytes, pos + 2)
            val chunkSize = u32(bytes, pos + 4).toInt()
            if (headerSize < 8 || chunkSize < headerSize || pos + chunkSize > bytes.size) break

            when (type) {
                TYPE_STRING_POOL -> readStringPool(bytes, pos, headerSize, chunkSize)?.let {
                    strings.clear()
                    strings.addAll(it)
                }
                TYPE_START_ELEMENT -> {
                    val nameIdx = u32(bytes, pos + 20)
                    val attrStart = u16(bytes, pos + 24)
                    val attrSize = u16(bytes, pos + 26)
                    val attrCount = u16(bytes, pos + 28)
                    val tag = strings.getOrNull(nameIdx.toInt()).orEmpty()
                    val attrsPos = pos + 16 + attrStart
                    if (tag == "manifest" || tag == "uses-sdk" || tag == "application") {
                        for (i in 0 until attrCount) {
                            val a = attrsPos + i * attrSize
                            if (a + 20 > bytes.size) break
                            val name = strings.getOrNull(u32(bytes, a + 4).toInt()).orEmpty()
                            val raw = u32(bytes, a + 8)
                            val valueType = bytes[a + 15].toInt() and 0xff
                            val data = u32(bytes, a + 16)
                            val value = when (valueType) {
                                ATTR_TYPE_STRING -> strings.getOrNull(data.toInt()).orEmpty()
                                ATTR_TYPE_INT_DEC, ATTR_TYPE_INT_HEX -> data.toString()
                                ATTR_TYPE_INT_BOOLEAN -> if (data != 0L) "true" else "false"
                                else -> if (raw != 0xFFFFFFFFL && raw < strings.size) strings[raw.toInt()] else ""
                            }
                            when {
                                tag == "manifest" && name == "package" -> pkg = value
                                tag == "manifest" && name == "versionName" -> versionName = value
                                tag == "manifest" && name == "versionCode" -> versionCode = value.toLongOrNull() ?: 0L
                                tag == "manifest" && name == "versionCodeMajor" -> versionCodeMajor = value.toLongOrNull() ?: 0L
                                tag == "manifest" && name == "split" -> split = value
                                tag == "manifest" && name == "requiredSplitTypes" -> requiredSplitTypes = value
                                tag == "uses-sdk" && name == "minSdkVersion" -> minSdk = value.toIntOrNull() ?: 0
                                tag == "uses-sdk" && name == "targetSdkVersion" -> targetSdk = value.toIntOrNull() ?: 0
                                tag == "application" && name == "label" -> label = value
                            }
                        }
                    }
                }
                TYPE_XML, TYPE_RESOURCE_MAP -> Unit
            }
            pos += chunkSize
        }
        if (pkg.isBlank()) return null
        val fullVersion = if (versionCodeMajor > 0) (versionCodeMajor shl 32) or (versionCode and 0xFFFFFFFFL) else versionCode
        return Info(pkg, versionName, fullVersion, minSdk, targetSdk, split, label, requiredSplitTypes)
    }

    private fun readStringPool(bytes: ByteArray, pos: Int, headerSize: Int, chunkSize: Int): List<String>? {
        val count = u32(bytes, pos + 8).toInt()
        val flags = u32(bytes, pos + 16)
        val stringsStart = u32(bytes, pos + 20).toInt()
        if (count <= 0 || count > 200_000 || stringsStart <= 0) return null
        val utf8 = flags and 0x100L != 0L
        val out = ArrayList<String>(count)
        for (i in 0 until count) {
            val off = u32(bytes, pos + 28 + i * 4).toInt()
            val at = pos + stringsStart + off
            if (at < 0 || at >= bytes.size) {
                out.add("")
                continue
            }
            try {
                out.add(if (utf8) utf8String(bytes, at) else utf16String(bytes, at))
            } catch (_: Throwable) {
                out.add("")
            }
        }
        return out
    }

    private fun utf8String(b: ByteArray, at: Int): String {
        var p = at
        fun skipLen() {
            val first = b[p].toInt() and 0xff
            p++
            if (first and 0x80 != 0) p++
        }
        // ResStringPool 的 UTF-8 字符串有两个长度前缀：先 UTF-16 字符数，再 UTF-8 字节数。
        // 少跳一个会把控制字节带进 package/split 名里，导致 179 个分包全部解析失败。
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
        // 长度字段不可信：最多只能占剩余字节的一半，避免一次申请 1GB
        if (len > (b.size - p) / 2) len = (b.size - p) / 2
        if (len <= 0) return ""
        val chars = CharArray(len)
        for (i in 0 until len) {
            if (p + 2 > b.size) return String(chars, 0, i)
            chars[i] = (u16(b, p).toChar())
            p += 2
        }
        return String(chars)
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
