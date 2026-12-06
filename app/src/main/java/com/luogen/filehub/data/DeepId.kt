package com.luogen.filehub.data

import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipFile

/**
 * 更深的识别层：不看后缀，直接看「包里装了什么」「复合文档里有哪些流」「名字是不是备份副本」。
 *
 * 1. zip 家族（后缀未知、后缀被改、后缀干脆没有）：打开包看内部文件名指纹
 *    → APK / DOCX / XLSX / PPTX / ODT / ODS / ODP / EPUB / JAR / WAR / XPI / IPA / SKETCH /
 *      KRA / ORA / 3MF / VSDX / iWork(pages/numbers/key) / 普通 ZIP
 * 2. OLE2 复合文档（.doc/.xls/.ppt/.msi/.vsd 共用一种容器）：读目录里的流名
 *    → WordDocument / Workbook / PowerPoint Document / VisioDocument / !_StringData(MSI)
 * 3. 备份副本后缀（.bak/.backup/.orig/.old/.save/.tmp/.part/.copy/尾部 ~）：
 *    先剥掉这层壳，按原文件判断类型，标签后面注明「备份副本」
 */
object DeepId {

    private val WRAPPER = setOf(
        "bak", "backup", "orig", "original", "old", "save", "sav2", "tmp", "temp",
        "copy", "part", "partial", "dtmp", "swp", "swo", "rej", "dist"
    )

    /** 剥掉备份壳：photos.db.bak → photos.db */
    fun unwrap(name: String): String? {
        val n = name.trim()
        if (n.endsWith("~")) return n.dropLast(1)
        val dot = n.lastIndexOf('.')
        if (dot <= 0 || dot >= n.length - 1) return null
        val tail = n.substring(dot + 1).lowercase()
        return if (tail in WRAPPER) n.substring(0, dot) else null
    }

    /** 备份文件的中文说明；不是备份就返回 null */
    fun backupLabel(name: String): String? {
        val base = unwrap(name) ?: return null
        val inner = com.luogen.filehub.model.extOf(base)
        if (inner.isEmpty()) return "备份副本（原文件 $base）"
        val real = TypeDetect.labelOf(base, "", null)
        return if (real.startsWith("未知")) "备份副本（原文件 $base）" else "$real · 备份副本"
    }

    // ———————————————————————— zip 家族 ————————————————————————
    fun zipKind(f: File): String? {
        var zf: ZipFile? = null
        return try {
            zf = ZipFile(f)
            val names = HashSet<String>()
            var hasDex = false
            var hasRes = false
            var hasSo = false
            var hasWebInf = false
            var hasClasses = false
            var hasManifest = false
            var hasWord = false
            var hasXl = false
            var hasPpt = false
            var hasVisio = false
            var iWork: String? = null
            var mimetype = ""
            val en = zf.entries()
            var n = 0
            while (en.hasMoreElements() && n < 8000) {
                val e = en.nextElement()
                val nm = e.name
                names.add(nm)
                n++
                if (nm == "classes.dex" || nm.startsWith("classes") && nm.endsWith(".dex")) hasDex = true
                if (nm == "resources.arsc") hasRes = true
                if (nm.startsWith("lib/") && nm.endsWith(".so")) hasSo = true
                if (nm == "WEB-INF/web.xml") hasWebInf = true
                if (nm.endsWith(".class")) hasClasses = true
                if (nm == "META-INF/MANIFEST.MF") hasManifest = true
                if (nm == "word/document.xml") hasWord = true
                if (nm == "xl/workbook.xml") hasXl = true
                if (nm == "ppt/presentation.xml") hasPpt = true
                if (nm == "visio/document.xml") hasVisio = true
                if (nm == "Index/Document.iwa") iWork = "iwork"
                if (nm == "Index/Document.iwa" && names.contains("Metadata/DocumentIdentifier")) iWork = "iwork"
                if (nm == "mimetype" && mimetype.isEmpty()) {
                    mimetype = try {
                        zf.getInputStream(e).use { String(it.readBytes(), Charsets.UTF_8) }.trim()
                    } catch (_: Throwable) { "" }
                }
            }
            fun has(p: String) = names.contains(p)
            when {
                has("AndroidManifest.xml") && (hasDex || hasRes || hasSo || has("assets/") || has("res/")) -> "apk"
                mimetype.startsWith("application/epub+zip") || (has("content.opf") && has("META-INF/container.xml")) -> "epub"
                mimetype.startsWith("application/vnd.oasis.opendocument.text") -> "odt"
                mimetype.startsWith("application/vnd.oasis.opendocument.spreadsheet") -> "ods"
                mimetype.startsWith("application/vnd.oasis.opendocument.presentation") -> "odp"
                mimetype.startsWith("application/vnd.oasis.opendocument.graphics") -> "odg"
                mimetype.startsWith("application/vnd.sun.xml") -> "sxw"
                mimetype.startsWith("application/x-xpinstall") -> "xpi"
                mimetype.startsWith("application/vnd.scribus") -> "sla"
                mimetype.startsWith("image/openraster") -> "ora"
                mimetype.startsWith("application/vnd.krita") || has("maindoc.xml") && has("preview.png") -> "kra"
                mimetype.startsWith("model/3mf") || has("3D/3dmodel.model") -> "3mf"
                hasWord -> "docx"
                hasXl -> "xlsx"
                hasPpt -> "pptx"
                hasVisio -> "vsdx"
                has("Payload/") || names.any { it.startsWith("Payload/") && it.endsWith(".app/Info.plist") } -> "ipa"
                has("extension/manifest.json") || has("manifest.json") && has("background.js") -> "crx"
                has("install.rdf") || has("META-INF/mozilla.rsa") -> "xpi"
                iWork == "iwork" -> when {
                    has("Index/Document.iwa") && names.any { it.startsWith("Index/CalculationEngine") } -> "numbers"
                    names.any { it.startsWith("Index/Slide") } -> "key"
                    else -> "pages"
                }
                has("document.json") && names.any { it.startsWith("pages/") } -> "sketch"
                hasWebInf || hasClasses && hasManifest && has("META-INF/") -> if (hasWebInf) "war" else "jar"
                hasClasses && hasManifest -> "jar"
                has("mimetype") && mimetype.isNotEmpty() -> "zip"
                else -> "zip"
            }
        } catch (_: Throwable) {
            null
        } finally {
            try { zf?.close() } catch (_: Throwable) {}
        }
    }

    // ———————————————————————— OLE2 复合文档 ————————————————————————
    fun isOle(f: File): Boolean = try {
        RandomAccessFile(f, "r").use { raf ->
            val b = ByteArray(8)
            raf.read(b)
            b[0] == 0xD0.toByte() && b[1] == 0xCF.toByte() && b[2] == 0x11.toByte() && b[3] == 0xE0.toByte()
        }
    } catch (_: Throwable) {
        false
    }

    private fun containsUtf16(b: ByteArray, s: String): Boolean {
        val p = ByteArray(s.length * 2)
        for (i in s.indices) {
            p[i * 2] = s[i].code.toByte()
            p[i * 2 + 1] = 0
        }
        var i = 0
        while (i + p.size <= b.size) {
            var k = 0
            while (k < p.size && b[i + k] == p[k]) k++
            if (k == p.size) return true
            i++
        }
        return false
    }

    fun oleKind(f: File): String? {
        val b = try {
            RandomAccessFile(f, "r").use { raf ->
                val buf = ByteArray(16384)
                val n = raf.read(buf)
                if (n <= 0) return null
                buf.copyOf(n)
            }
        } catch (_: Throwable) {
            return null
        }
        return when {
            containsUtf16(b, "WordDocument") -> "doc"
            containsUtf16(b, "Workbook") || containsUtf16(b, "Book") -> "xls"
            containsUtf16(b, "PowerPoint Document") -> "ppt"
            containsUtf16(b, "VisioDocument") -> "vsd"
            containsUtf16(b, "!_StringData") || containsUtf16(b, "MsiAssembly") -> "msi"
            containsUtf16(b, "EncryptedPackage") -> "docx"
            containsUtf16(b, "Thumbs.db") -> "db"
            containsUtf16(b, "Contents") -> "ole2"
            else -> "ole2"
        }
    }

    // 列表里每行都会问一次类型：同一个文件不重复开包，最多缓存 400 条
    private val cache = object : LinkedHashMap<String, String?>(16, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, String?>?): Boolean = size > 400
    }

    /** 给“认不出”的文件一个真实身份说明；认不出返回 null */
    fun label(ext: String, file: File?): String? {
        if (file == null || !file.isFile) return null
        if (file.length() > 60L * 1024 * 1024) return null
        if (ext.isNotEmpty() && ext != "ole2" && ext != "zip") return null
        val key = file.absolutePath + "|" + file.length() + "|" + file.lastModified()
        synchronized(cache) {
            if (cache.containsKey(key)) return cache[key]
            val v = labelUncached(ext, file)
            cache[key] = v
            return v
        }
    }

    private fun labelUncached(ext: String, file: File): String? {
        if (file.length() > 200L * 1024 * 1024) return null
        return try {
            when {
                ext == "ole2" || isOle(file) -> oleKind(file)?.let { k ->
                    val n = TypeDetect.labelOf("x.$k", "", null)
                    if (n.startsWith("未知")) null else "OLE2 复合文档 · $n"
                }
                ext == "zip" || ext.isEmpty() -> zipKind(file)?.takeIf { it != "zip" }?.let { k ->
                    val n = TypeDetect.labelOf("x.$k", "", null)
                    if (n.startsWith("未知")) null else "包内结构识别为 $n"
                }
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
    }
}
