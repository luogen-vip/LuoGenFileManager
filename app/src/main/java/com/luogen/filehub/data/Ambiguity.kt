package com.luogen.filehub.data

import com.luogen.filehub.model.extOf
import java.io.File
import java.io.RandomAccessFile
import java.util.Collections
import java.util.zip.ZipFile

/**
 * 同名/同后缀但可能是不同系统、不同类型的情况。
 * 光看后缀分不清（比如 .app 既是 macOS 应用又是鸿蒙应用包，.har 既是抓包文件又是鸿蒙共享包），
 * 这里再读文件头 / 压缩包里的目录名"补一刀"，尽量给出真实类型。
 */
object Ambiguous {

    private val cache: MutableMap<String, String> = Collections.synchronizedMap(
        object : LinkedHashMap<String, String>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 300
        }
    )

    private fun key(f: File) = f.absolutePath + "|" + f.length() + "|" + f.lastModified()

    /** 只处理"后缀本身有歧义"的情况，其它返回 null 走原来的表 */
    fun label(ext: String, file: File?): String? {
        if (file == null) return bareLabel(ext)
        val k = key(file)
        cache[k]?.let { return it }
        val v = try { compute(ext, file) } catch (_: Throwable) { null }
        if (v != null) cache[k] = v
        return v
    }

    /** 没有文件对象（列表里只有名字）时的保守写法 */
    private fun bareLabel(e: String): String? = when (e) {
        "app" -> "APP 包（苹果/鸿蒙共用后缀）"
        "har" -> "HAR（抓包文件 / 鸿蒙共享包）"
        "hap" -> "鸿蒙安装包 · HAP"
        "hsp" -> "鸿蒙共享包 · HSP"
        else -> null
    }

    private fun head(f: File, len: Int = 24): ByteArray {
        if (!f.isFile) return ByteArray(0)
        return try {
            val b = ByteArray(len)
            RandomAccessFile(f, "r").use { raf ->
                val n = raf.read(b)
                if (n <= 0) ByteArray(0) else b.copyOf(n)
            }
        } catch (_: Throwable) { ByteArray(0) }
    }

    private fun hex(b: ByteArray, i: Int) = if (i < b.size) b[i].toInt() and 0xFF else -1
    private fun ascii(b: ByteArray, from: Int, to: Int): String {
        val sb = StringBuilder()
        for (i in from until minOf(to, b.size)) {
            val c = b[i].toInt() and 0xFF
            if (c in 32..126) sb.append(c.toChar())
        }
        return sb.toString()
    }

    private fun isZip(b: ByteArray) = hex(b, 0) == 0x50 && hex(b, 1) == 0x4B
    private fun isGzip(b: ByteArray) = hex(b, 0) == 0x1F && hex(b, 1) == 0x8B
    private fun isMz(b: ByteArray) = hex(b, 0) == 0x4D && hex(b, 1) == 0x5A
    private fun isElf(b: ByteArray) = hex(b, 0) == 0x7F && ascii(b, 1, 4) == "ELF"

    /** 读 zip 里的条目名，最多 400 个，够判断是不是鸿蒙/安卓/iOS 包 */
    private fun zipNames(f: File): List<String> = try {
        ZipFile(f).use { z ->
            val out = ArrayList<String>(64)
            val en = z.entries()
            while (en.hasMoreElements() && out.size < 400) out.add(en.nextElement().name)
            out
        }
    } catch (_: Throwable) { emptyList() }

    private fun compute(e: String, f: File): String? = when (e) {
        "app" -> when {
            f.isDirectory -> "macOS 应用程序（.app 文件夹）"
            else -> {
                val b = head(f)
                when {
                    isZip(b) -> {
                        val names = zipNames(f)
                        when {
                            names.any { it.endsWith("pack.info") || it.endsWith("module.json") || it.startsWith("ets/") || it.endsWith(".hap") } ->
                                "鸿蒙应用包 · APP（含 HAP 模块）"
                            names.any { it == "AndroidManifest.xml" } -> "APK 后缀改成 .app 的安卓包"
                            else -> "APP 包 · ZIP 结构（鸿蒙 App Pack 或改名压缩包）"
                        }
                    }
                    isGzip(b) -> "APP 包 · tar.gz 结构"
                    isMz(b) -> "Windows 程序（后缀被改成 .app）"
                    isElf(b) -> "Linux 程序（后缀被改成 .app）"
                    else -> "APP 文件（苹果/鸿蒙共用后缀，内容不像安装包）"
                }
            }
        }

        "har" -> {
            val b = head(f, 8)
            when {
                isZip(b) -> "鸿蒙静态共享包 · HAR（ZIP 结构）"
                isGzip(b) -> "鸿蒙静态共享包 · HAR（tar.gz 结构）"
                ascii(head(f, 8), 0, 8).trimStart().startsWith("{") -> "HTTP 抓包文件 · HAR（JSON）"
                else -> "HAR（抓包文件 / 鸿蒙共享包，无法确定）"
            }
        }

        "hap" -> {
            val names = if (isZip(head(f))) zipNames(f) else emptyList()
            if (names.any { it.endsWith("module.json") || it.endsWith("pack.info") })
                "鸿蒙安装包 · HAP" else if (names.isNotEmpty()) "鸿蒙安装包 · HAP（ZIP 结构）" else "HAP 文件"
        }

        "hsp" -> {
            val names = if (isZip(head(f))) zipNames(f) else emptyList()
            if (names.any { it.endsWith("module.json") || it.endsWith("pack.info") })
                "鸿蒙共享包 · HSP" else if (names.isNotEmpty()) "鸿蒙共享包 · HSP（ZIP 结构）" else "HSP 文件"
        }

        "ha" -> "鸿蒙归档包 · HA"

        "ipa" -> {
            val names = if (isZip(head(f))) zipNames(f) else emptyList()
            when {
                names.any { it.startsWith("Payload/") } -> "iOS 安装包 · IPA"
                names.isNotEmpty() -> "IPA（后缀是 iOS 安装包，但里面没有 Payload）"
                else -> "IPA 文件（不是 ZIP 结构，可能被改名）"
            }
        }

        "xapk", "apks", "apkm" -> {
            val names = if (isZip(head(f))) zipNames(f) else emptyList()
            val t = when (e) { "xapk" -> "XAPK"; "apks" -> "APKS"; else -> "APKM" }
            if (names.isNotEmpty()) "$t 拆分安装包" else "$t 后缀 · 内容不是安装包（疑似改名）"
        }

        "apk" -> {
            val names = if (isZip(head(f))) zipNames(f) else emptyList()
            when {
                names.contains("AndroidManifest.xml") -> "APK 安装包"
                names.isNotEmpty() -> "APK 安装包（拆分/多包结构）"
                else -> "APK 后缀 · 内容不是安装包（疑似改名文件）"
            }
        }

        "aab" -> {
            val names = if (isZip(head(f))) zipNames(f) else emptyList()
            if (names.any { it.contains("BundleConfig") || it.startsWith("base/") }) "Android App Bundle"
            else "AAB 后缀 · 内容不像 App Bundle"
        }

        "exe" -> if (isMz(head(f))) "Windows 程序" else "EXE 后缀 · 不是 Windows 程序（疑似改名）"

        "dmg" -> {
            val tail = try {
                RandomAccessFile(f, "r").use { r ->
                    val len = minOf(4L, f.length()).toInt()
                    r.seek(f.length() - len)
                    val b = ByteArray(len)
                    r.read(b)
                    String(b, Charsets.ISO_8859_1)
                }
            } catch (_: Throwable) { "" }
            if (tail == "koly") "macOS 磁盘映像 · DMG" else "DMG 后缀 · 内容不是磁盘映像"
        }

        "pkg" -> {
            val b = head(f, 8)
            when {
                ascii(b, 0, 4) == "xar!" -> "macOS 安装包 · PKG"
                isZip(b) -> "PKG 后缀 · ZIP 结构（不是 macOS 安装包）"
                else -> "PKG 文件"
            }
        }

        "ab" -> if (ascii(head(f, 24), 0, 14) == "ANDROID BACKUP") "Android 备份文件" else null

        "img" -> {
            val b = head(f, 8)
            when {
                ascii(b, 1, 4) == "FAT" || ascii(b, 3, 11).contains("FAT") -> "磁盘镜像 · FAT"
                hex(b, 0) == 0xEB || hex(b, 0) == 0xE9 -> "磁盘镜像（启动扇区）"
                ascii(head(f, 16), 0, 16).contains("CD001") -> "光盘镜像 · ISO"
                else -> null
            }
        }

        else -> null
    }

    /** 供"内容识别"用：把 magic 结果转成更友好的说明 */
    fun describeMagic(magic: String): String = when (magic) {
        "zip" -> "ZIP 容器"
        "apk" -> "APK 安装包"
        "pdf" -> "PDF 文档"
        else -> magic.uppercase()
    }

    fun labelOfNameExt(name: String, file: File?): String? = label(extOf(name), file)
}
