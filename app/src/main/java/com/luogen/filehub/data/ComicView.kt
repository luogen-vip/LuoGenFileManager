package com.luogen.filehub.data

import android.content.Context
import com.github.junrar.Archive
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.ZipFile

/**
 * 漫画包：.cbz(zip) / .cbr(rar) / .cbt(tar) / .cb7(7z) / .cba
 *
 * 不靠后缀猜：先看文件头到底是什么容器，再挑对应的解包器。
 * 这样「后缀被改过」也能打开；真打不开时给一页诊断，把包里有什么列清楚。
 */
object ComicView {

    val EXT = setOf("cbz", "cbr", "cbt", "cb7", "cba", "cbz2", "cbr2", "cbt2", "cb7z")

    private val IMG = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "avif", "heic", "jxl", "jxl2")

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXT

    private enum class Kind { ZIP, RAR, TAR, SEVEN_Z, UNKNOWN }

    private fun sniff(f: File): Kind {
        val h = ByteArray(512)
        val n = try { java.io.FileInputStream(f).use { it.read(h) } } catch (_: Throwable) { 0 }
        if (n < 4) return Kind.UNKNOWN
        fun m(i: Int) = h[i].toInt() and 0xFF
        if (m(0) == 0x50 && m(1) == 0x4B) return Kind.ZIP
        if (m(0) == 0x52 && m(1) == 0x61 && m(2) == 0x72 && m(3) == 0x21) return Kind.RAR
        if (m(0) == 0x37 && m(1) == 0x7A && m(2) == 0xBC && m(3) == 0xAF) return Kind.SEVEN_Z
        if (n > 262 && String(h, 257, 5, Charsets.ISO_8859_1) == "ustar") return Kind.TAR
        // 有些 tar 没有 ustar 标记：开头是文件名 + 八进制权限
        if (n > 110 && String(h, 0, minOf(100, n), Charsets.ISO_8859_1).any { it.isLetter() } &&
            h.drop(100).take(8).all { it.toInt().toChar() == '0' || it.toInt().toChar() == '\u0000' }
        ) return Kind.TAR
        return Kind.UNKNOWN
    }

    /** 返回解出来的图片路径列表（按页序），失败返回空 */
    fun pages(ctx: Context, f: File, limit: Int = 800): List<String> {
        val dir = File(ctx.cacheDir, "comic/" + f.name.hashCode()).apply { mkdirs() }
        val out = ArrayList<String>()
        var kind = sniff(f)
        if (kind == Kind.UNKNOWN) kind = sniffBySuffix(f.name)
        // 依次尝试：先按嗅探结果，再按其它容器兜底（有些包的自定义头会骗过嗅探）
        val order = when (kind) {
            Kind.ZIP -> listOf(Kind.ZIP, Kind.TAR, Kind.SEVEN_Z, Kind.RAR)
            Kind.RAR -> listOf(Kind.RAR, Kind.ZIP, Kind.SEVEN_Z, Kind.TAR)
            Kind.TAR -> listOf(Kind.TAR, Kind.ZIP, Kind.SEVEN_Z, Kind.RAR)
            Kind.SEVEN_Z -> listOf(Kind.SEVEN_Z, Kind.ZIP, Kind.TAR, Kind.RAR)
            Kind.UNKNOWN -> listOf(Kind.ZIP, Kind.TAR, Kind.SEVEN_Z, Kind.RAR)
        }
        for (k in order) {
            out.clear()
            try {
                when (k) {
                    Kind.ZIP -> readZip(f, dir, out, limit)
                    Kind.TAR -> readTar(f, dir, out, limit)
                    Kind.SEVEN_Z -> read7z(f, dir, out, limit)
                    Kind.RAR -> readRar(f, dir, out, limit)
                    else -> {}
                }
            } catch (_: Throwable) {
            }
            if (out.isNotEmpty()) return out
        }
        return emptyList()
    }

    private fun sniffBySuffix(name: String): Kind {
        return when (name.substringAfterLast('.', "").lowercase()) {
            "cbz", "cbz2", "cba" -> Kind.ZIP
            "cbr", "cbr2" -> Kind.RAR
            "cbt", "cbt2" -> Kind.TAR
            "cb7", "cb7z" -> Kind.SEVEN_Z
            else -> Kind.UNKNOWN
        }
    }

    private fun nameOk(n: String): Boolean =
        !n.endsWith("/") && n.substringAfterLast('.', "").lowercase() in IMG

    private fun readZip(f: File, dir: File, out: ArrayList<String>, limit: Int) {
        ZipFile(f).use { zf ->
            val entries = zf.entries().toList().filter { !it.isDirectory && nameOk(it.name) }
                .sortedBy { naturalKey(it.name) }
                .take(limit)
            for ((i, e) in entries.withIndex()) {
                val target = File(dir, String.format("%04d_", i) + File(e.name).name)
                if (!target.exists()) zf.getInputStream(e).use { ins -> FileOutputStream(target).use { ins.copyTo(it) } }
                out.add(target.absolutePath)
            }
        }
    }

    private fun readTar(f: File, dir: File, out: ArrayList<String>, limit: Int) {
        val list = ArrayList<Pair<String, ByteArray>>()
        var total = 0L
        TarArchiveInputStream(f.inputStream().buffered()).use { tin ->
            var e = tin.nextEntry
            while (e != null) {
                // 单个条目/总解压量都设上限，避免一个畸形 tar 把手机内存吃光
                if (!e.isDirectory && nameOk(e.name) && e.size in 1..(64L * 1024 * 1024) &&
                    total + e.size <= 128L * 1024 * 1024
                ) {
                    val one = tin.readBytes()
                    list.add(e.name to one)
                    total += one.size
                }
                e = tin.nextEntry
            }
        }
        for ((i, p) in list.sortedBy { naturalKey(it.first) }.take(limit).withIndex()) {
            val target = File(dir, String.format("%04d_", i) + File(p.first).name)
            if (!target.exists()) FileOutputStream(target).use { it.write(p.second) }
            out.add(target.absolutePath)
        }
    }

    private fun read7z(f: File, dir: File, out: ArrayList<String>, limit: Int) {
        SevenZFile.builder().setFile(f).get().use { sz ->
            var e = sz.nextEntry
            val list = ArrayList<Pair<String, ByteArray>>()
            var total = 0L
            while (e != null) {
                if (!e.isDirectory && nameOk(e.name)) {
                    val bytes = readAll(sz)
                    if (bytes == null) { e = sz.nextEntry; continue }
                    total += bytes.size
                    if (total > 256L * 1024 * 1024) break
                    list.add(e.name to bytes)
                }
                e = sz.nextEntry
            }
            for ((idx, p) in list.sortedBy { naturalKey(it.first) }.take(limit).withIndex()) {
                val target = File(dir, String.format("%04d_", idx) + File(p.first).name)
                if (!target.exists()) FileOutputStream(target).use { it.write(p.second) }
                out.add(target.absolutePath)
            }
        }
    }

    private fun readAll(sz: SevenZFile): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(1 shl 16)
        while (true) {
            val r = sz.read(buf, 0, buf.size)
            if (r <= 0) break
            // 单个条目 64MB、整本漫画 256MB：超过就不把压缩炸弹读进内存
            if (out.size().toLong() + r > 64L * 1024 * 1024) return null
            out.write(buf, 0, r)
        }
        return out.toByteArray()
    }

    private fun readRar(f: File, dir: File, out: ArrayList<String>, limit: Int) {
        Archive(f).use { ar ->
            val heads = ar.fileHeaders.filter { !it.isDirectory && nameOk(it.fileName) }
                .sortedBy { naturalKey(it.fileName) }.take(limit)
            for ((i, h) in heads.withIndex()) {
                val target = File(dir, String.format("%04d_", i) + File(h.fileName).name)
                if (!target.exists()) ar.getInputStream(h).use { ins -> FileOutputStream(target).use { ins.copyTo(it) } }
                out.add(target.absolutePath)
            }
        }
    }

    /** 打不开时给一页诊断：容器类型、里面到底有什么、图片多少个 */
    fun diagnose(ctx: Context, f: File): String {
        val kind = sniff(f).let { if (it == Kind.UNKNOWN) sniffBySuffix(f.name) else it }
        val sb = StringBuilder()
        sb.append("<!doctype html><html><head><meta charset=\"utf-8\">")
        sb.append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
        sb.append("<style>body{margin:0;padding:16px;background:#11141b;color:#d7dce6;font-family:sans-serif;font-size:14px;line-height:1.75}")
        sb.append("h2{font-size:16px}.k{color:#8c93a8;font-size:12px}.l{font-family:monospace;font-size:11.5px;color:#b9c2d4;word-break:break-all}")
        sb.append(".w{color:#ffcf8a;font-size:13px;margin:12px 0}</style></head><body>")
        sb.append("<h2>").append(MailView.esc(f.name)).append("</h2>")
        sb.append("<div class=\"k\">").append(f.length() / 1024).append(" KB · 容器判定：")
            .append(
                when (kind) {
                    Kind.ZIP -> "ZIP"
                    Kind.RAR -> "RAR"
                    Kind.TAR -> "TAR"
                    Kind.SEVEN_Z -> "7Z"
                    else -> "认不出来"
                }
            ).append("</div>")
        val names = ArrayList<String>()
        if (kind != Kind.UNKNOWN) {
            try {
                when (kind) {
                    Kind.ZIP -> ZipFile(f).use { zf -> zf.entries().toList().forEach { names.add(it.name) } }
                    Kind.TAR -> TarArchiveInputStream(f.inputStream().buffered()).use { tin ->
                        var e = tin.nextEntry
                        while (e != null) { names.add(e.name); e = tin.nextEntry }
                    }
                    Kind.SEVEN_Z -> SevenZFile.builder().setFile(f).get().use { sz ->
                        var e = sz.nextEntry
                        while (e != null) { names.add(e.name); e = sz.nextEntry }
                    }
                    Kind.RAR -> Archive(f).use { ar -> ar.fileHeaders.forEach { names.add(it.fileName) } }
                    else -> {}
                }
            } catch (t: Throwable) {
                sb.append("<div class=\"w\">列目录时出错：").append(MailView.esc(t.message ?: t.javaClass.simpleName)).append("</div>")
            }
        }
        val imgs = names.count { nameOk(it) }
        if (names.isNotEmpty()) {
            sb.append("<div class=\"w\">包里共 ").append(names.size).append(" 项，其中图片 ").append(imgs).append(" 张。")
            if (imgs == 0) sb.append("<br>一张图片都没找到 —— 这不是漫画包，或者图片是 AVIF/JXL 这类暂不支持的编码。")
            sb.append("</div>")
            sb.append("<div class=\"k\">文件清单（前 120 项）</div>")
            for (n in names.take(120)) sb.append("<div class=\"l\">").append(MailView.esc(n)).append("</div>")
        } else {
            sb.append("<div class=\"w\">目录读不出来：可能是加密包、分卷包，或者文件被截断。</div>")
        }
        sb.append("</body></html>")
        val dir = File(ctx.cacheDir, "comicdiag").apply { mkdirs() }
        val out = File(dir, "diag_${f.name.hashCode()}.html")
        out.writeText(sb.toString())
        return out.absolutePath
    }

    /** 名字里的数字按数值比较，第 2 页不会排到第 10 页后面 */
    private fun naturalKey(name: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < name.length) {
            val c = name[i]
            if (c.isDigit()) {
                var j = i
                while (j < name.length && name[j].isDigit()) j++
                sb.append(name.substring(i, j).toLongOrNull()?.let { String.format("%012d", it) } ?: name.substring(i, j))
                i = j
            } else {
                sb.append(c.lowercaseChar()); i++
            }
        }
        return sb.toString()
    }
}
