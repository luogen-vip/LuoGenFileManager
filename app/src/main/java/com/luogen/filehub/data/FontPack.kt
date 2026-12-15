package com.luogen.filehub.data

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.zip.ZipFile

/**
 * 字体包与字体识别：
 * - 普通 TTF/OTF/TTC/OTC/WOFF/WOFF2/EOT；
 * - 华为 .hwt、小米 .mtz、vivo .itz 这类主题/字体压缩包；
 * - 后缀被改过、但文件头确实是 sfnt 的字体；
 * - 一个包里有多张字体时逐张抽出来，交给预览页切换。
 *
 * 所有包内文件都有数量、单文件大小、总大小上限；损坏或加密的包只给原因，不崩溃。
 */
object FontPack {

    val SINGLE_EXT = setOf("ttf", "otf", "ttc", "otc", "woff", "woff2", "eot", "dfont", "pfb", "pfm", "bdf", "pcf")
    val PACK_EXT = setOf("hwt", "mtz", "itz", "theme", "hwt2", "ztheme")
    val INNER_EXT = SINGLE_EXT

    data class Face(
        val file: File,
        val displayName: String,
        val meta: FontMeta.Data?,
        val note: String = ""
    )

    data class Pack(
        val source: File,
        val faces: List<Face>,
        val note: String = "",
        val isPackage: Boolean = false,
        val failed: Boolean = false
    )

    fun isFontName(name: String): Boolean {
        val e = name.substringAfterLast('.', "").lowercase()
        return e in SINGLE_EXT || e in PACK_EXT
    }

    fun isPackName(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in PACK_EXT

    fun looksLikeSfnt(f: File): Boolean = FontMeta.isSfnt(f)

    /** 列表/详情判断：包内是否至少有一个字体条目（不抽出、不读整包） */
    fun zipHasFontEntries(f: File): Boolean {
        if (!f.isFile || f.length() <= 0L) return false
        if (magic(f) !in setOf("PK\u0003\u0004", "PK\u0005\u0006")) return false
        return try {
            ZipFile(f).use { z ->
                var checked = 0
                for (e in z.entries()) {
                    if (e.isDirectory) continue
                    checked++
                    if (checked > 512) break
                    val ext = e.name.substringAfterLast('.', "").lowercase()
                    if (ext in INNER_EXT) return true
                    if (e.size in 1L..(64L * 1024 * 1024) && entryLooksFont(z, e)) return true
                }
                false
            }
        } catch (_: Throwable) { false }
    }

    /** 打开文件前用：真字体或主题/字体包才进字体页，别把普通 zip 都拉进来 */
    fun shouldPreview(file: File): Boolean {
        if (!file.isFile || file.length() <= 0) return false
        if (FontMeta.isSfnt(file)) return true
        val ext = file.name.substringAfterLast('.', "").lowercase()
        // .itz 是双身份：vivo 主题/字体包是 ZIP，Impulse Tracker 音轨不是。
        // 只有真的能在包里找到字体，才进字体页；否则留给音频播放器。
        if (ext == "itz") return isZip(file)
        return isFontName(file.name)
    }

    fun prepare(ctx: Context, source: File): Pack {
        if (!source.isFile || source.length() <= 0L) {
            return Pack(source, emptyList(), "文件是空的，读不到字体", failed = true)
        }
        val ext = source.name.substringAfterLast('.', "").lowercase()
        val notes = ArrayList<String>()
        var target = source
        var prepared = false

        // 先看文件头：后缀叫 .woff/.eot 也可能只是 TTF 改了名，不能一律当网页字体去解。
        // WOFF/WOFF2/EOT：先还原成标准 sfnt；字体包里的同类文件在 addFace 里再还原。
        if (!FontMeta.isSfnt(source) && (ext in FontConvert.EXT || magic(source) in setOf("wOFF", "wOF2"))) {
            val p = FontConvert.prepare(ctx, source)
            if (p.path == null) {
                return Pack(source, emptyList(), p.note.ifBlank { "网页字体还原失败，无法预览" }, failed = true)
            }
            target = File(p.path)
            prepared = true
            notes.add(p.note)
        }

        if (!FontMeta.isSfnt(target) && isZip(source)) {
            val zip = fromZip(ctx, source, notes)
            if (zip.isNotEmpty()) {
                return Pack(source, zip, notes.joinToString("\n"), isPackage = true)
            }
            return Pack(
                source, emptyList(),
                notes.joinToString("\n").ifBlank {
                    "这个主题包里没有找到可读的 TTF / OTF / TTC 字体。可能只有壁纸、图标，或字体被加密/改名了。"
                },
                isPackage = true, failed = true
            )
        }

        if (!FontMeta.isSfnt(target)) {
            val msg = when {
                ext in PACK_EXT -> "这个 .$ext 不是可读的字体包：可能已加密、损坏，或根本不是主题/字体包。"
                else -> "不是可识别的字体文件：文件头既不是 TTF/OTF/TTC，也不是可读的字体包。"
            }
            return Pack(source, emptyList(), msg, isPackage = ext in PACK_EXT, failed = true)
        }

        val faces = collectFaces(ctx, target, source.name, notes)
        if (faces.isEmpty()) {
            return Pack(source, emptyList(), notes.joinToString("\n").ifBlank { "字体结构有效，但系统没有读出可用字形" }, failed = true)
        }
        if (prepared) notes.add("已还原为标准字体后预览，原文件没有改动")
        return Pack(source, faces, notes.joinToString("\n"), isPackage = ext in PACK_EXT)
    }

    private fun fromZip(ctx: Context, source: File, notes: MutableList<String>, depth: Int = 0): List<Face> {
        val out = ArrayList<Face>()
        try {
            ZipFile(source).use { z ->
                val entries = z.entries().asSequence()
                    .filter { !it.isDirectory && it.size > 0L }
                    .take(4096)
                    .sortedBy { it.name.lowercase() }
                var total = 0L
                var skipped = 0
                for (e in entries) {
                    if (out.size >= 64) { skipped++; continue }
                    val lower = e.name.lowercase()
                    val eExt = lower.substringAfterLast('.', "")
                    // 少量主题包会把字体再套一层 zip；只展开一层，且有大小/数量上限
                    if (depth < 2 && e.size in 1L..(32L * 1024 * 1024) &&
                        (eExt == "zip" || entryLooksZip(z, e))
                    ) {
                        if (out.size >= 64) { skipped++; continue }
                        val name = e.name.substringAfterLast('/').ifBlank { "inner_${out.size + 1}.zip" }
                        val nested = cacheFile(ctx, source, 1000 + out.size, name, "zip")
                        try {
                            if (!copyEntry(z, e, nested, 32L * 1024 * 1024)) {
                                nested.delete(); skipped++; continue
                            }
                            val sub = fromZip(ctx, nested, notes, depth + 1)
                            out.addAll(sub.take((64 - out.size).coerceAtLeast(0)))
                        } catch (_: Throwable) {
                            skipped++
                        } finally {
                            nested.delete()
                        }
                        continue
                    }
                    val isCandidate = eExt in INNER_EXT || entryLooksFont(z, e)
                    if (!isCandidate) continue
                    if (e.size < 0L || e.size > 64L * 1024 * 1024) { skipped++; continue }
                    total += e.size
                    if (total > 256L * 1024 * 1024) { skipped++; break }
                    val name = e.name.substringAfterLast('/').ifBlank { "font_${out.size + 1}.ttf" }
                    val suffix = if (eExt in INNER_EXT) eExt else "ttf"
                    val dst = cacheFile(ctx, source, out.size, name, suffix)
                    try {
                        if (!copyEntry(z, e, dst, 64L * 1024 * 1024)) {
                            dst.delete(); skipped++; continue
                        }
                        val added = addFace(ctx, dst, name, notes)
                        out.addAll(added)
                    } catch (_: Throwable) {
                        dst.delete()
                        skipped++
                    }
                }
                if (skipped > 0) notes.add("有 $skipped 个条目被跳过（超过大小限制、加密或不是字体）")
                if (out.isNotEmpty()) notes.add("从 ${source.name} 里提取了 ${out.size} 张字体，原包没有改动")
            }
        } catch (t: Throwable) {
            notes.add("打不开这个包：${t.message ?: "可能已加密或损坏"}")
        }
        return out
    }

    private fun collectFaces(ctx: Context, file: File, displayName: String, notes: MutableList<String>): List<Face> {
        val count = FontMeta.faceCount(file)
        if (count > 1) {
            val faces = ArrayList<Face>()
            for (i in 0 until count) {
                val out = cacheFile(ctx, file, i, displayName, if (file.name.endsWith(".otc", true)) "otf" else "ttf")
                if (FontMeta.extractFace(file, i, out)) {
                    faces.addAll(addFace(ctx, out, "$displayName · 第 ${i + 1} 张", notes, faceIndex = i, faceCount = count))
                }
            }
            if (faces.isNotEmpty()) return faces
            notes.add("字体集合里的单张字体抽取失败，先按系统默认识别")
        }
        return addFace(ctx, file, displayName, notes)
    }

    private fun addFace(
        ctx: Context,
        file: File,
        displayName: String,
        notes: MutableList<String>,
        faceIndex: Int = 0,
        faceCount: Int = 0
    ): List<Face> {
        var target = file
        val ext = file.name.substringAfterLast('.', "").lowercase()
        if (!FontMeta.isSfnt(file) && ext in FontConvert.EXT) {
            val p = FontConvert.prepare(ctx, file)
            if (p.path != null) target = File(p.path)
            else return listOf(Face(file, displayName, null, p.note))
        }
        if (!FontMeta.isSfnt(target)) {
            return listOf(Face(target, displayName, null, "字体内容无法识别，可能加密或损坏"))
        }
        val meta = try {
            val m = FontMeta.read(target, faceIndex)
            if (m != null && faceCount > 0 && (m.faceCount <= 1 || m.faceCount != faceCount)) {
                // 从集合里抽出来的单张 sfnt 已经不再带 ttcf 头，用外部传入的张数展示更准确
                m.copy(faceCount = faceCount, faceIndex = faceIndex)
            } else m
        } catch (_: Throwable) { null }
        val shown = meta?.let {
            val f = it.typographicFamily.ifBlank { it.family }
            val s = it.typographicSubfamily.ifBlank { it.subfamily }
            if (f.isBlank()) displayName else if (s.isBlank()) f else "$f $s"
        } ?: displayName
        return listOf(Face(target, shown, meta, if (meta == null) "字体能打开，但名称表读取失败" else ""))
    }

    private fun copyEntry(z: ZipFile, e: java.util.zip.ZipEntry, dst: File, max: Long): Boolean {
        z.getInputStream(e).use { input ->
            FileOutputStream(dst).use { fos ->
                val buf = ByteArray(16 * 1024)
                var n = 0L
                while (true) {
                    val r = input.read(buf)
                    if (r <= 0) break
                    n += r
                    if (n > max) return false
                    fos.write(buf, 0, r)
                }
            }
        }
        return dst.length() > 0L
    }

    private fun entryLooksZip(z: ZipFile, e: java.util.zip.ZipEntry): Boolean {
        if (e.size <= 0L || e.size > 32L * 1024 * 1024) return false
        return try {
            z.getInputStream(e).use { ins ->
                val b = ByteArray(4)
                var got = 0
                while (got < b.size) {
                    val n = ins.read(b, got, b.size - got)
                    if (n <= 0) break
                    got += n
                }
                got == b.size && b[0].toInt() == 'P'.code && b[1].toInt() == 'K'.code &&
                    (b[2].toInt() == 3 || b[2].toInt() == 5)
            }
        } catch (_: Throwable) { false }
    }

    private fun entryLooksFont(z: ZipFile, e: java.util.zip.ZipEntry): Boolean {
        if (e.size <= 0L || e.size > 64L * 1024 * 1024) return false
        return try {
            z.getInputStream(e).use { ins ->
                val b = ByteArray(4)
                var got = 0
                while (got < b.size) {
                    val n = ins.read(b, got, b.size - got)
                    if (n <= 0) break
                    got += n
                }
                got == b.size && isSfntMagic(b)
            }
        } catch (_: Throwable) { false }
    }

    private fun magic(f: File): String = try {
        RandomAccessFile(f, "r").use { raf ->
            val b = ByteArray(4); raf.readFully(b); String(b, Charsets.ISO_8859_1)
        }
    } catch (_: Throwable) { "" }

    private fun isSfntMagic(b: ByteArray): Boolean {
        if (b.size < 4) return false
        val s = String(b, Charsets.ISO_8859_1)
        return s == "OTTO" || s == "ttcf" || s == "true" || s == "typ1" ||
            (b[0].toInt() == 0 && b[1].toInt() == 1 && b[2].toInt() == 0 && b[3].toInt() == 0)
    }

    fun looksLikeZip(f: File): Boolean = isZip(f)

    private fun isZip(f: File): Boolean {
        val m = magic(f)
        return m.length >= 4 && m[0] == 'P' && m[1] == 'K' && (m[2].toInt() == 3 || m[2].toInt() == 5)
    }

    private fun cacheFile(ctx: Context, source: File, index: Int, name: String, suffix: String): File {
        val dir = File(ctx.cacheDir, "fonts/open")
        dir.mkdirs()
        val clean = name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
        val base = "${source.absolutePath.hashCode()}_${source.length()}_${source.lastModified()}_${index}_$clean"
        return File(dir, base.substringBeforeLast('.', base) + "." + suffix)
    }
}
