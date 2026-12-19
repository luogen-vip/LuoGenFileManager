package com.luogen.filehub.data

import com.luogen.filehub.model.extOf
import java.nio.charset.Charset
import org.apache.commons.compress.archivers.ar.ArArchiveEntry
import org.apache.commons.compress.archivers.ar.ArArchiveInputStream
import org.apache.commons.compress.archivers.cpio.CpioArchiveEntry
import org.apache.commons.compress.archivers.cpio.CpioArchiveInputStream
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.brotli.BrotliCompressorInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.apache.commons.compress.compressors.lz4.FramedLZ4CompressorInputStream
import org.apache.commons.compress.compressors.lzma.LZMACompressorInputStream
import org.apache.commons.compress.compressors.z.ZCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import io.airlift.compress.zstd.ZstdInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

data class ArchiveEntry(
    val name: String,
    val size: Long,
    val isDir: Boolean,
    /** 这个条目本身是加密的：能看到名字，但打开/解压要密码 */
    val encrypted: Boolean = false
)

/** 压缩包需要密码（连目录都看不到，或某个条目要密码） */
class ArchivePasswordRequired(message: String = "这个压缩包已加密，需要输入密码") : Exception(message)

/** 密码不对 */
class ArchiveWrongPassword(message: String = "密码不正确，再试一次") : Exception(message)

/** 格式本身用了当前不支持的加密/压缩方式 */
class ArchiveUnsupported(message: String) : Exception(message)

data class ArchiveResult(
    val ok: Boolean,
    val message: String = "",
    val entries: List<ArchiveEntry> = emptyList(),
    val count: Int = 0
)

object ArchiveUtil {

    private val ZIPLIKE = setOf(
        "zip", "jar", "war", "ear", "aar", "apk", "apks", "aab", "apkm", "xapk", "ipa", "apkg",
        "whl", "crx", "vsix", "nupkg", "xpi", "oxt", "sb3", "love", "rpa", "hap", "hsp",
        "epub", "cbz", "cba", "docx", "xlsx", "pptx", "odt", "ods", "odp", "obb"
    )
    private val RARLIKE = setOf("rar", "cbr")
    private val SEVENZ = setOf("7z", "cb7")
    private val TARLIKE = setOf("tar", "cbt")
    private val GZLIKE = setOf("gz", "tgz")
    private val BZ2LIKE = setOf("bz2", "tbz", "tbz2")
    private val XZLIKE = setOf("xz", "txz")
    private val ISOLIKE = setOf("iso")
    /** 可能装着 ISO9660 结构的镜像：靠 "CD001" 卷描述符确认，不靠后缀瞎猜 */
    private val ISOCAND = setOf("iso", "img", "udf", "bin", "cue", "nrg", "toast", "cdr", "dmg")
    private val CPIO = setOf("cpio")
    private val ARLIKE = setOf("ar", "deb")
    private val LZMALIKE = setOf("lzma", "tlz")
    private val ZSTD = setOf("zst", "tzst", "zstd")
    private val LZ4 = setOf("lz4", "tlz4")
    private val BROTLI = setOf("br", "tbr")
    private val ZLIKE = setOf("z")

    /** tar.gz / tar.bz2 / tar.xz 等两段后缀归一成底层压缩算法，方便复用解压流程 */
    private fun normalizeExt(e: String): String = when (e) {
        "tar.gz" -> "gz"
        "tar.bz2" -> "bz2"
        "tar.xz" -> "xz"
        "tar.lzma" -> "lzma"
        "tar.zst" -> "zst"
        "tar.lz4" -> "lz4"
        "tar.br" -> "br"
        "tar.z" -> "z"
        else -> e
    }

    /** 后缀不可靠时用文件头兜底：没有后缀/被改名的 zip、7z、rar 也能解 */
    private fun effExt(file: File): String {
        val e = normalizeExt(extOf(file.name))
        // .img / .bin / .nrg 这些：里面真有 ISO 结构才按光盘镜像处理
        if (e in ISOCAND && e != "iso") {
            return if (Iso9660.detectBase(file) != null) "iso" else e
        }
        if (e in ZIPLIKE || e in RARLIKE || e in SEVENZ || e in TARLIKE || e in GZLIKE || e in BZ2LIKE ||
            e in XZLIKE || e in ZSTD || e in LZ4 || e in BROTLI || e in ISOLIKE ||
            e in CPIO || e in ARLIKE || e in LZMALIKE || e in ZLIKE
        ) return e
        val m = try { TypeDetect.detectByMagic(file) } catch (_: Throwable) { null }
        return when (m) {
            "zip" -> "zip"; "rar" -> "rar"; "7z" -> "7z"; "gz" -> "gz"; "bz2" -> "bz2"; "xz" -> "xz"
            "zst" -> "zst"; "lz4" -> "lz4"; "iso" -> "iso"
            else -> e
        }
    }

    fun formatName(file: File): String {
        val g = splitGroupOf(file)
        if (g != null) return "${splitLabel(g)} · ${g.parts.size} 卷"
        return extOf(file.name).uppercase().ifEmpty { "未知" }
    }

    // ---------------- 列表 ----------------

    /** .img/.bin/.dd 也可能是光盘镜像（改后缀）；真正有 ISO 卷描述符时按 ISO 处理 */
    private fun isIsoLike(file: File, e: String): Boolean =
        e in ISOLIKE || (e in setOf("img", "bin", "dd", "ima") && try { DiscProbe.probe(file).isDisc } catch (_: Throwable) { false })

    fun list(rawFile: File, password: String? = null): ArchiveResult {
        val file = CrxUnwrap.unwrap(rawFile)
        splitGroupOf(file)?.let { return listSplit(file, it, password) }
        val e = effExt(file)
        return try {
            when {
                e in ZIPLIKE -> listZip(file, password)
                e in SEVENZ -> list7z(file, password)
                e in TARLIKE -> listTar(file)
                e in GZLIKE || e in BZ2LIKE || e in XZLIKE || e in ZSTD || e in LZ4 || e in BROTLI -> listCompressed(file)
                e in RARLIKE -> listRar(file, password)
                isIsoLike(file, e) -> listIso(file)
                e in CPIO -> listCpio(file)
                e in ARLIKE -> listAr(file)
                e in LZMALIKE || e in ZLIKE -> listSingleStream(file, e)
                e == "img" || e == "bin" || e == "dd" || e == "ima" -> {
                    val fat = DiskFs.open(file)
                    if (fat == null) {
                        // .bin 不一定是磁盘镜像（isolinux.bin、固件、裸二进制都可能是 .bin）。
                        // 只有真的带 MBR/GPT/FAT/ext/ISO 结构时才说“已识别为磁盘镜像”，
                        // 否则给普通二进制提示，不能把所有 .bin 都误报成镜像。
                        val looksDisk = e == "img" || DiscProbe.probe(file).isDisc || ImageDiskKind.hasDiskStructure(file)
                        ArchiveResult(
                            false,
                            if (looksDisk) diskImageHint(file)
                            else "这个 .$e 不是可浏览的磁盘镜像，也不是压缩包；它是单个二进制文件（可以用“其他应用打开”查看内容）"
                        )
                    } else try {
                        val entries = fat.list()
                        ArchiveResult(true, entries = entries.map { ArchiveEntry(it.path, it.size, it.isDir) }, count = entries.size)
                    } finally { fat.close() }
                }
                else -> ArchiveResult(false, diskImageHint(file))
            }
        } catch (t: Throwable) {
            val p = pwdError(t, !password.isNullOrEmpty())
            if (p != null) throw p
            ArchiveResult(false, "读取失败：" + (mismatchHint(file, effExt(file)) ?: friendly(t)))
        }
    }

    private fun zip4jOf(file: File, password: String?): net.lingala.zip4j.ZipFile {
        val z = net.lingala.zip4j.ZipFile(file)
        // Windows 中文 WinRAR/7-Zip 打的 zip 常用 GBK 存非 UTF-8 文件名；zip4j 默认 CP437，
        // 直接解出来就是乱码。GB18030 是 GBK 的超集；带 UTF-8 标志的条目 zip4j 仍按 UTF-8 解。
        try { z.charset = Charset.forName("GB18030") } catch (_: Throwable) {}
        if (!password.isNullOrEmpty()) z.setPassword(password.toCharArray())
        return z
    }

    /** zip 用 zip4j 读：能识别 ZipCrypto 和 AES 加密条目，并给出每个条目是否加密 */
    private fun listZip(file: File, password: String?): ArchiveResult {
        val entries = ArrayList<ArchiveEntry>()
        val z = zip4jOf(file, password)
        z.fileHeaders.forEach { h ->
            entries.add(
                ArchiveEntry(
                    h.fileName,
                    h.uncompressedSize.coerceAtLeast(0),
                    h.isDirectory,
                    try { h.isEncrypted } catch (_: Throwable) { false }
                )
            )
        }
        return ArchiveResult(true, entries = entries, count = entries.size)
    }

    /** 把底层库的密码异常翻译成我们自己能识别的类型；不是密码问题返回 null */
    private fun pwdError(t: Throwable, triedPassword: Boolean = false): Throwable? {
        if (t is ArchivePasswordRequired || t is ArchiveWrongPassword) return t
        var cur: Throwable? = t
        var depth = 0
        while (cur != null && depth < 6) {
            val n = cur.javaClass.name.lowercase()
            val m = (cur.message ?: "").lowercase()
            // 输过密码后仍报“数据损坏”，绝大多数是密码不对导致解密后校验失败
            if (triedPassword && (m.contains("corrupt") || m.contains("crc") || m.contains("invalid"))) {
                return ArchiveWrongPassword()
            }
            if (n.contains("unsupportedrarv5") || m.contains("unsupported rar") || m.contains("rar 5")) {
                return ArchiveUnsupported(
                    "这个 RAR5 压缩包用了本应用暂不支持的加密/压缩方式（UnsupportedRarV5）。" +
                        "可以用 WinRAR、ZArchiver 或 MT 管理器打开试试。"
                )
            }
            if (n.contains("passwordrequire") || m.contains("password required") ||
                m.contains("password is required") || m.contains("encrypted archive")
            ) return ArchivePasswordRequired()
            if (m.contains("bad password") || m.contains("wrong password") ||
                m.contains("invalid password") || m.contains("password incorrect") ||
                m.contains("checksum") && m.contains("password")
            ) return ArchiveWrongPassword()
            if (cur is org.apache.commons.compress.PasswordRequiredException) return ArchivePasswordRequired()
            cur = cur.cause
            depth++
        }
        return null
    }

    private fun friendly(t: Throwable): String {
        val m = (t.message ?: t.javaClass.simpleName)
        val low = m.lowercase()
        return when {
            low.contains("unsupportedrarv5") || low.contains("unsupported rar") ->
                "这个 RAR5 压缩包用了暂不支持的加密/压缩方式，可以试试用 WinRAR / ZArchiver 打开"
            low.contains("central directory") || low.contains("zip end header not found") ->
                "这不是一个完整的压缩包：可能后缀被改过，或文件没下载完、已经损坏"
            low.contains("no entries") || low.contains("zip file is empty") ->
                "压缩包是空的，或者里面没有可读的条目"
            low.contains("crc") -> "数据校验失败（CRC 不符），文件可能损坏"
            low.contains("permission denied") || low.contains("eacces") -> "没有读取这个文件的权限"
            low.contains("out of memory") || low.contains("oom") -> "文件太大，内存不够，试试先解压部分条目"
            low.contains("encrypted") || low.contains("password") -> "这个压缩包有密码"
            else -> m
        }
    }

    /** 后缀和真实内容对不上时，直接说清楚，别只丢一句英文 */
    /** 打开失败时给用户的话：APK 别再报「其实是 zip」，直接说可能坏了 */
    fun friendlyError(file: File, msg: String): String {
        val e = effExt(file)
        if (e in setOf("apk", "apks", "xapk", "apkm") && !msg.contains("密码")) {
            return "这个 APK 的内部结构读不出来：可能文件损坏了，也可能它只是被改成了 .apk 后缀（内容其实是别的）。可以点下面的「用其他应用打开」，或重新下载一份。"
        }
        return msg
    }

    private fun mismatchHint(file: File, e: String): String? {
        val magic = try { TypeDetect.detectByMagic(file) } catch (_: Throwable) { null } ?: return null
        // 嗅探出来就是同一类（.dex 嗅探成 dex、.apk 嗅探成 zip 等）时不该提示"改过后缀"
        if (TypeDetect.sameFormat(magic, e)) return null
        if (magic == "txt") return null
        if (magic == "zip" && (e in ZIPLIKE)) return null
        return "后缀是 .$e，实际内容看起来是 ${TypeDetect.labelOf("x.$magic")}（可能被改过后缀）"
    }

    /** 打开这个压缩包是否需要密码（目录看不了，或有加密条目）。用于进页面就弹密码框 */
    private fun list7z(file: File, password: String?): ArchiveResult {
        val entries = ArrayList<ArchiveEntry>()
        val b = SevenZFile.builder().setFile(file)
        if (!password.isNullOrEmpty()) b.setPassword(password.toCharArray())
        val zf = b.get()
        try {
            var e: SevenZArchiveEntry? = zf.nextEntry
            while (e != null) {
                entries.add(ArchiveEntry(e.name, e.size.coerceAtLeast(0), e.isDirectory))
                e = zf.nextEntry
            }
        } finally {
            try { zf.close() } catch (_: Throwable) {}
        }
        return ArchiveResult(true, entries = entries, count = entries.size)
    }

    private fun listTar(file: File): ArchiveResult {
        val entries = ArrayList<ArchiveEntry>()
        FileInputStream(file).use { fis ->
            TarArchiveInputStream(BufferedInputStream(fis)).use { tis ->
                var e: TarArchiveEntry? = tis.nextEntry
                while (e != null) {
                    entries.add(ArchiveEntry(e.name, e.size.coerceAtLeast(0), e.isDirectory))
                    e = tis.nextEntry
                }
            }
        }
        return ArchiveResult(true, entries = entries, count = entries.size)
    }

    private fun listCompressed(file: File): ArchiveResult {
        val e = effExt(file)
        val stream = openCompressed(file, e) ?: return ArchiveResult(false, "无法打开压缩流")
        stream.use { ins ->
            // gz 里可能是 tar
            if (e in GZLIKE || e in BZ2LIKE || e in XZLIKE || e in ZSTD || e in LZ4 || e in BROTLI) {
                val name = file.name.substringBeforeLast('.')
                if (name.endsWith(".tar", true) || e == "tgz" || e == "tbz" || e == "txz" ||
                    e == "tzst" || e == "tlz4" || e == "tbr") {
                    val entries = ArrayList<ArchiveEntry>()
                    TarArchiveInputStream(ins).use { tis ->
                        var t: TarArchiveEntry? = tis.nextEntry
                        while (t != null) {
                            entries.add(ArchiveEntry(t.name, t.size.coerceAtLeast(0), t.isDirectory))
                            t = tis.nextEntry
                        }
                    }
                    return ArchiveResult(true, entries = entries, count = entries.size)
                }
            }
            return ArchiveResult(
                true,
                entries = listOf(ArchiveEntry(file.name.substringBeforeLast('.'), file.length(), false)),
                count = 1
            )
        }
    }

    private fun listRar(file: File, password: String?): ArchiveResult {
        // 官方 unrar 优先：RAR4/RAR5/加密文件名(-hp) 都靠它
        if (Unrar.available()) {
            val es = Unrar.list(file, password)
            if (es.isNotEmpty() || password != null) {
                return ArchiveResult(true, entries = es, count = es.size)
            }
        }
        // 兜底：junrar 先来（它处理的老 RAR4 一直没问题，不动它）；
        // RAR5、加密文件名这些 junrar 直说 UnsupportedRarV5，再交给 libarchive 兜底
        var firstErr: Throwable? = null
        try {
            val entries = ArrayList<ArchiveEntry>()
            Junrar.list(file, password).forEach { (name, size, isDir) ->
                entries.add(ArchiveEntry(name, size, isDir))
            }
            if (entries.isNotEmpty()) return ArchiveResult(true, entries = entries, count = entries.size)
        } catch (t: Throwable) {
            firstErr = t
        }
        if (LibArchive.available()) {
            try {
                val es = LibArchive.list(file, password)
                if (es.isNotEmpty()) return ArchiveResult(true, entries = es, count = es.size)
            } catch (t: Throwable) {
                val p = pwdError(t, !password.isNullOrEmpty())
                if (p != null) throw p
                throw t
            }
        }
        firstErr?.let { throw it }
        return ArchiveResult(true, entries = emptyList(), count = 0)
    }

    /** 只验证密码对不对，不落地文件：true 正确 / false 不对 / null 没法判断 */
    fun verify(file: File, pwd: String): Boolean? {
        if (pwd.isEmpty()) return false
        if (splitGroupOf(file) != null) return null
        val e = effExt(file)
        return try {
            when {
                e in ZIPLIKE -> verifyZip(file, pwd)
                e in SEVENZ -> verify7z(file, pwd)
                e in RARLIKE -> verifyRar(file, pwd)
                else -> null
            }
        } catch (t: Throwable) {
            if (pwdError(t, true) != null) false else null
        }
    }

    private fun verifyZip(file: File, pwd: String): Boolean? {
        val z = zip4jOf(file, pwd)
        val h = z.fileHeaders.firstOrNull {
            !it.isDirectory && (try { it.isEncrypted } catch (_: Throwable) { false })
        } ?: return true
        val buf = ByteArray(1)
        z.getInputStream(h).use { it.read(buf) }
        return true
    }

    private fun verify7z(file: File, pwd: String): Boolean? {
        val b = SevenZFile.builder().setFile(file).setPassword(pwd.toCharArray())
        val zf = b.get()
        try {
            var e: SevenZArchiveEntry? = zf.nextEntry
            while (e != null && (e.isDirectory || e.size <= 0)) e = zf.nextEntry
            if (e != null) {
                val buf = ByteArray(1)
                zf.getInputStream(e).use { it.read(buf) }
            }
            return true
        } finally {
            try { zf.close() } catch (_: Throwable) {}
        }
    }

    private fun verifyRar(file: File, pwd: String): Boolean? {
        if (Unrar.available()) {
            return try {
                Unrar.list(file, pwd)
                true
            } catch (t: Throwable) {
                when (t) {
                    is ArchiveWrongPassword, is ArchivePasswordRequired -> false
                    else -> null
                }
            }
        }
        if (!LibArchive.available()) return null
        return LibArchive.verify(file, pwd)
    }

    /** .img / .bin 这类不是光盘镜像时，说清楚它是什么，别只丢一句“不支持” */
    private fun diskImageHint(file: File): String {
        val e = extOf(file.name).lowercase()
        return when (e) {
            "img", "bin", "dmg", "vhd", "vhdx", "vmdk", "qcow2", "qed" ->
                "已识别为磁盘/分区镜像，但里面的卷不是可直接浏览的 FAT12/16/32。\n" +
                    "如果是高清播放器/系统光盘做的镜像，或者是 .iso 改名成的 .$e，会按光盘镜像直接打开；" +
                    "FAT 卷的 .img 可以直接列目录并单独解出文件。"
            "wim", "esd", "swm" -> {
                val i = WimProbe.probe(file)
                if (i != null) "已识别 Windows 系统镜像（WIM/ESD），包含 ${i.images} 个映像" +
                    (if (i.parts > 1) "、${i.parts} 个分卷" else "") +
                    "；WIM 内部文件是微软压缩封装，当前不直接列文件，可在电脑用 7-Zip / DISM 打开。"
                else "Windows 系统镜像（WIM/ESD）是微软自己的封装格式，暂不支持直接浏览，可以在电脑上用 7-Zip / DISM 打开"
            }
            else -> "暂不支持直接浏览该格式（${formatName(file)}）"
        }
    }

    /** .cue 只是目录文件，真正的数据在同目录的 .bin 里 */
    private fun resolveIso(file: File): File {
        if (!file.name.lowercase().endsWith(".cue")) return file
        try {
            val txt = file.readText(Charsets.ISO_8859_1)
            val m = Regex("FILE\\s+\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(txt)
            val name = m?.groupValues?.get(1)
            if (!name.isNullOrBlank()) {
                val sibling = File(file.parentFile, name)
                if (sibling.isFile) return sibling
            }
        } catch (_: Throwable) {
        }
        return file
    }

    private fun listIso(file: File): ArchiveResult {
        val iso = Iso9660(resolveIso(file))
        val entries = try { iso.listAll() } finally { try { iso.close() } catch (_: Throwable) {} }
        return ArchiveResult(
            true,
            entries = entries.map { ArchiveEntry(it.path, it.size, it.isDir) },
            count = entries.size
        )
    }

    private fun openCompressed(file: File, e: String): InputStream? {
        val raw = BufferedInputStream(FileInputStream(file))
        return try {
            when (e) {
                "gz", "tgz" -> GzipCompressorInputStream(raw, true)
                "bz2", "tbz", "tbz2" -> BZip2CompressorInputStream(raw, true)
                "xz", "txz" -> XZCompressorInputStream(raw)
                "zst", "tzst", "zstd" -> ZstdInputStream(raw)
                "lz4", "tlz4" -> FramedLZ4CompressorInputStream(raw)
                "br", "tbr" -> BrotliCompressorInputStream(raw)
                else -> null
            }
        } catch (t: Throwable) {
            try { raw.close() } catch (_: Throwable) {}
            throw t
        }
    }

    // ---------------- 分卷（.001/.002/...） ----------------

    private data class SplitGroup(val parts: List<File>, val baseName: String) {
        val first: File get() = parts.first()
        val total: Long get() = parts.sumOf { p -> try { p.length() } catch (_: Throwable) { 0L } }
    }

    private val SPLIT_NAME = Regex("^(.+)\\.(\\d{3})$")

    /** 找到同一目录里连续的 .001/.002/... 分卷；点 .002 也会回到整组分卷 */
    private fun splitGroupOf(file: File): SplitGroup? {
        if (!file.isFile) return null
        val m = SPLIT_NAME.matchEntire(file.name) ?: return null
        val base = m.groupValues[1]
        val dir = file.parentFile ?: return null
        val start = if (File(dir, "$base.000").isFile) 0 else 1
        val parts = ArrayList<File>()
        var i = start
        while (i <= 999) {
            val f = File(dir, "$base.${"%03d".format(i)}")
            if (!f.isFile) break
            parts.add(f)
            i++
        }
        if (parts.size < 2) return null
        return SplitGroup(parts, base)
    }

    private fun splitKind(g: SplitGroup): String {
        val inner = extOf(g.baseName).lowercase()
        if (inner.isNotEmpty()) {
            val n = normalizeExt(inner)
            if (n in ZIPLIKE || n in RARLIKE || n in SEVENZ || n in TARLIKE || n in GZLIKE ||
                n in BZ2LIKE || n in XZLIKE || n in ZSTD || n in LZ4 || n in BROTLI ||
                n in ISOLIKE || n in CPIO || n in ARLIKE || n in LZMALIKE || n in ZLIKE
            ) return n
            if (inner in setOf("esd", "wim", "img", "bin", "dmg", "qcow2", "vmdk", "vhd", "vhdx", "exe", "elf")) {
                return inner
            }
            if (inner == "tgz" || inner == "tbz" || inner == "txz" || inner == "tzst" ||
                inner == "tlz4" || inner == "tbr") {
                return when (inner) {
                    "tgz" -> "gz"; "tbz" -> "bz2"; "txz" -> "xz"
                    "tzst" -> "zst"; "tlz4" -> "lz4"; else -> "br"
                }
            }
        }
        return magicKind(g.first) ?: "raw"
    }

    private fun magicKind(f: File): String? {
        val b = bytesAt(f, 0, 512) ?: return null
        fun ascii(from: Int, to: Int): String {
            val sb = StringBuilder()
            for (i in from until minOf(to, b.size)) {
                if (b[i].toInt() in 32..126) sb.append(b[i].toChar())
            }
            return sb.toString()
        }
        val m0 = b.getOrNull(0)?.toInt()?.and(0xFF) ?: -1
        val m1 = b.getOrNull(1)?.toInt()?.and(0xFF) ?: -1
        val m2 = b.getOrNull(2)?.toInt()?.and(0xFF) ?: -1
        val m3 = b.getOrNull(3)?.toInt()?.and(0xFF) ?: -1
        if (m0 == 0x50 && m1 == 0x4B) return "zip"
        if (ascii(0, 4) == "Rar!") return "rar"
        if (m0 == 0x37 && m1 == 0x7A && m2 == 0xBC && m3 == 0xAF) return "7z"
        if (m0 == 0x1F && m1 == 0x8B) return "gz"
        if (ascii(0, 3) == "BZh") return "bz2"
        if (m0 == 0xFD && m1 == 0x37 && m2 == 0x7A && m3 == 0x58 && b.getOrNull(4)?.toInt()?.and(0xFF) == 0x5A) return "xz"
        if (m0 == 0x28 && m1 == 0xB5 && m2 == 0x2F && m3 == 0xFD) return "zst"
        if (m0 == 0x04 && m1 == 0x22 && m2 == 0x4D && m3 == 0x18) return "lz4"
        if (b.size > 262 && ascii(257, 262) == "ustar") return "tar"
        if (ascii(0, 5) == "MSWIM" || ascii(0, 4) == "MSCW" || ascii(0, 4) == "WLPW") return "wim"
        if (ascii(0, 3) == "QFI") return "qcow2"
        if (ascii(0, 4) == "KDMV" || ascii(0, 4) == "COWD") return "vmdk"
        if (m0 == 0x7F && ascii(1, 4) == "ELF") return "elf"
        if (m0 == 0x4D && m1 == 0x5A) return "exe"
        val iso = bytesAt(f, 32769, 5)
        if (iso != null && iso.size >= 5) {
            val s = iso.map { it.toInt().toChar() }.joinToString("")
            if (s == "CD001") return "iso"
        }
        return null
    }

    private fun bytesAt(f: File, off: Long, len: Int): ByteArray? {
        return try {
            RandomAccessFile(f, "r").use { raf ->
                raf.seek(off)
                val out = ByteArray(len)
                val n = raf.read(out)
                if (n <= 0) null else out.copyOf(n)
            }
        } catch (_: Throwable) { null }
    }

    private fun splitStreaming(kind: String) = kind in TARLIKE || kind in GZLIKE || kind in BZ2LIKE ||
        kind in XZLIKE || kind in ZSTD || kind in LZ4 || kind in BROTLI

    private fun splitRandom(kind: String) = kind in ZIPLIKE || kind in RARLIKE || kind in SEVENZ
    private fun splitBrowse(kind: String) = splitRandom(kind) || kind in ISOLIKE

    private fun splitInnerName(g: SplitGroup, kind: String): String {
        val n = g.baseName
        if (kind in TARLIKE) return n
        for (s in listOf(".tar.gz", ".tar.bz2", ".tar.xz", ".tar.zst", ".tar.lz4", ".tar.br")) {
            if (n.endsWith(s, true)) return n.dropLast(s.length) + ".tar"
        }
        return when {
            n.endsWith(".tgz", true) || n.endsWith(".tbz", true) || n.endsWith(".tbz2", true) ||
                n.endsWith(".txz", true) || n.endsWith(".tzst", true) || n.endsWith(".tlz4", true) ||
                n.endsWith(".tbr", true) -> n.substringBeforeLast('.') + ".tar"
            else -> n.substringBeforeLast('.', n)
        }.ifEmpty { n }
    }

    private fun splitLabel(g: SplitGroup): String {
        val kind = splitKind(g)
        val ext = extOf(g.baseName).uppercase()
        return when {
            kind == "iso" -> "ISO 光盘镜像分卷"
            kind == "esd" -> "Windows ESD 系统镜像分卷"
            kind == "wim" -> "Windows WIM/ESD 系统镜像分卷"
            kind == "zip" -> "ZIP 压缩包分卷"
            kind == "rar" -> "RAR 压缩包分卷"
            kind == "7z" -> "7Z 压缩包分卷"
            kind == "tar" -> "TAR 归档分卷"
            kind == "gz" -> if (ext == "TGZ" || ext == "TAR.GZ") "TAR.GZ 压缩包分卷" else "GZIP 压缩包分卷"
            kind == "bz2" -> if (ext == "TBZ" || ext == "TBZ2" || ext == "TAR.BZ2") "TAR.BZ2 压缩包分卷" else "BZIP2 压缩包分卷"
            kind == "xz" -> if (ext == "TXZ" || ext == "TAR.XZ") "TAR.XZ 压缩包分卷" else "XZ 压缩包分卷"
            kind == "zst" -> if (ext == "TAR.ZST") "TAR.ZST 压缩包分卷" else "Zstandard 压缩包分卷"
            kind == "lz4" -> if (ext == "TAR.LZ4") "TAR.LZ4 压缩包分卷" else "LZ4 压缩包分卷"
            kind == "br" -> if (ext == "TAR.BR") "TAR.BR 压缩包分卷" else "Brotli 压缩包分卷"
            kind == "img" -> "磁盘镜像分卷"
            kind == "qcow2" -> "QEMU 虚拟磁盘分卷"
            kind == "vmdk" -> "VMware 虚拟磁盘分卷"
            kind == "vhd" || kind == "vhdx" -> "虚拟硬盘分卷"
            kind == "dmg" -> "macOS 磁盘映像分卷"
            kind == "exe" -> "Windows 程序分卷"
            kind == "elf" -> "Linux 可执行文件分卷"
            kind == "bin" -> "二进制数据分卷"
            else -> "分卷 / 拆分文件"
        }
    }

    private fun splitOutputName(g: SplitGroup, kind: String): String {
        val base = g.baseName
        if (extOf(base).isNotEmpty()) return base
        val suffix = when (kind) {
            "iso" -> ".iso"; "esd" -> ".esd"; "wim" -> ".wim"; "img" -> ".img"
            "qcow2" -> ".qcow2"; "vmdk" -> ".vmdk"; "vhd" -> ".vhd"; "vhdx" -> ".vhdx"
            "dmg" -> ".dmg"; "exe" -> ".exe"; "elf" -> ""; else -> ".bin"
        }
        return base + suffix
    }

    private fun uniqueOutput(dir: File, name: String): File {
        var out = File(dir, name)
        if (!out.exists()) return out
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (out.exists()) {
            out = File(dir, "$stem ($i)$ext")
            i++
        }
        return out
    }

    private fun hasEnoughSpace(dir: File, need: Long): Boolean {
        return try { dir.usableSpace > need + 8L * 1024 * 1024 } catch (_: Throwable) { true }
    }

    private fun tempExt(g: SplitGroup, kind: String): String {
        val baseExt = extOf(g.baseName)
        return when (kind) {
            "zip" -> "zip"; "rar" -> "rar"; "7z" -> "7z"; "iso" -> "iso"
            else -> if (baseExt.isNotEmpty()) baseExt else kind
        }
    }

    private fun mergeGroupTo(
        g: SplitGroup, out: File, onProgress: (Long, Long, String) -> Unit
    ) {
        val total = g.total
        var done = 0L
        try {
            FileOutputStream(out).use { fos ->
                val buf = ByteArray(128 * 1024)
                for (p in g.parts) {
                    FileInputStream(p).use { ins ->
                        while (true) {
                            val r = ins.read(buf)
                            if (r <= 0) break
                            fos.write(buf, 0, r)
                            done += r
                            onProgress(done, total, p.name)
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            try { out.delete() } catch (_: Throwable) {}
            throw t
        }
    }

    private fun mergeGroupTemp(
        g: SplitGroup, kind: String,
        onProgress: (Long, Long, String) -> Unit = { _, _, _ -> }
    ): File {
        val dir = g.first.parentFile ?: throw IOException("找不到分卷所在目录")
        if (!hasEnoughSpace(dir, g.total)) throw IOException("空间不足：合并这组分卷需要约 ${g.total / 1024 / 1024} MB 临时空间")
        val tmp = File(dir, ".lgfm_split_${System.nanoTime()}.${tempExt(g, kind)}")
        mergeGroupTo(g, tmp, onProgress)
        return tmp
    }

    private fun listSplit(file: File, g: SplitGroup, password: String?): ArchiveResult {
        val kind = splitKind(g)
        return try {
            when {
                splitStreaming(kind) -> listSplitStream(g, kind)
                splitBrowse(kind) -> {
                    val tmp = mergeGroupTemp(g, kind)
                    try { list(tmp, password) } finally { try { tmp.delete() } catch (_: Throwable) {} }
                }
                else -> ArchiveResult(
                    true,
                    entries = listOf(ArchiveEntry(splitOutputName(g, kind), g.total, false)),
                    count = 1,
                    message = "这是 ${splitLabel(g)}，共 ${g.parts.size} 卷；解压时会自动合并"
                )
            }
        } catch (t: Throwable) {
            val p = pwdError(t, !password.isNullOrEmpty())
            if (p != null) throw p
            ArchiveResult(false, "读取分卷失败：${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun openSplitStream(g: SplitGroup): InputStream = BufferedInputStream(VolumeInputStream(g.parts))

    private fun wrapSplitStream(raw: InputStream, kind: String): InputStream {
        val ins = when (kind) {
            "gz" -> GzipCompressorInputStream(raw, true)
            "bz2" -> BZip2CompressorInputStream(raw, true)
            "xz" -> XZCompressorInputStream(raw)
            "zst" -> ZstdInputStream(raw)
            "lz4" -> FramedLZ4CompressorInputStream(raw)
            "br" -> BrotliCompressorInputStream(raw)
            else -> raw
        }
        return ins
    }

    private fun listSplitStream(g: SplitGroup, kind: String): ArchiveResult {
        val inner = splitInnerName(g, kind)
        val ins = wrapSplitStream(openSplitStream(g), kind)
        val isTar = kind in TARLIKE || inner.endsWith(".tar", true)
        if (isTar) {
            val entries = ArrayList<ArchiveEntry>()
            ins.use { stream ->
                TarArchiveInputStream(stream).use { tis ->
                    var t: TarArchiveEntry? = tis.nextEntry
                    while (t != null) {
                        entries.add(ArchiveEntry(t.name, t.size.coerceAtLeast(0), t.isDirectory))
                        t = tis.nextEntry
                    }
                }
            }
            return ArchiveResult(true, entries = entries, count = entries.size)
        }
        ins.close()
        return ArchiveResult(
            true,
            entries = listOf(ArchiveEntry(inner, g.total, false)),
            count = 1,
            message = "这是 ${splitLabel(g)}，共 ${g.parts.size} 卷；解压时会自动合并"
        )
    }

    private fun extractSplit(
        file: File, g: SplitGroup, destDir: File,
        onProgress: (Long, Long, String) -> Unit,
        password: String? = null
    ): ArchiveResult {
        val kind = splitKind(g)
        return try {
            if (!destDir.exists()) destDir.mkdirs()
            when {
                splitRandom(kind) -> {
                    val tmp = mergeGroupTemp(g, kind, onProgress)
                    try { extract(tmp, destDir, onProgress = onProgress, password = password) }
                    finally { try { tmp.delete() } catch (_: Throwable) {} }
                }
                splitStreaming(kind) -> {
                    val n = extractSplitStream(g, kind, destDir, onProgress)
                    ArchiveResult(true, "分卷解压完成，共 $n 个文件", count = n)
                }
                else -> {
                    val out = uniqueOutput(destDir, splitOutputName(g, kind))
                    if (!hasEnoughSpace(destDir, g.total)) {
                        return ArchiveResult(false, "空间不足：合并这组分卷还需要约 ${g.total / 1024 / 1024} MB")
                    }
                    mergeGroupTo(g, out, onProgress)
                    ArchiveResult(
                        true,
                        "分卷合并完成：${out.name}（${splitLabel(g)}）",
                        count = 1
                    )
                }
            }
        } catch (t: Throwable) {
            val p = pwdError(t, !password.isNullOrEmpty())
            if (p != null) throw p
            ArchiveResult(false, "分卷处理失败：${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun extractSplitStream(
        g: SplitGroup, kind: String, dest: File,
        onProgress: (Long, Long, String) -> Unit
    ): Int {
        val inner = splitInnerName(g, kind)
        val ins = wrapSplitStream(openSplitStream(g), kind)
        val total = g.total
        val done = LongArray(1)
        if (kind in TARLIKE || inner.endsWith(".tar", true)) {
            return extractTar(ins, dest, total, done, onProgress)
        }
        ins.use { stream ->
            val target = safeTarget(dest, inner)
            target.parentFile?.mkdirs()
            FileOutputStream(target).use { fos ->
                val buf = ByteArray(64 * 1024)
                var r = stream.read(buf)
                while (r > 0) {
                    fos.write(buf, 0, r)
                    done[0] += r
                    onProgress(done[0], total, inner)
                    r = stream.read(buf)
                }
            }
        }
        return 1
    }

    private class VolumeInputStream(private val parts: List<File>) : InputStream() {
        private var idx = 0
        private var cur: InputStream? = null
        private fun ensure(): InputStream? {
            while (true) {
                val c = cur
                if (c != null) return c
                if (idx >= parts.size) return null
                cur = FileInputStream(parts[idx++])
            }
        }
        override fun read(): Int {
            val ins = ensure() ?: return -1
            val v = try { ins.read() } catch (_: Throwable) { -1 }
            if (v < 0) {
                try { ins.close() } catch (_: Throwable) {}
                cur = null
                return read()
            }
            return v
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            var ins = ensure() ?: return -1
            var r = try { ins.read(b, off, len) } catch (_: Throwable) { -1 }
            while (r < 0 && idx < parts.size) {
                try { ins.close() } catch (_: Throwable) {}
                cur = null
                ins = ensure() ?: return -1
                r = ins.read(b, off, len)
            }
            if (r < 0) {
                try { ins.close() } catch (_: Throwable) {}
                cur = null
            }
            return r
        }
        override fun close() {
            try { cur?.close() } catch (_: Throwable) {}
            cur = null
            idx = parts.size
        }
    }

    // ---------------- 解压 ----------------

    fun extract(
        rawFile: File,
        destDir: File,
        skipBroken: Boolean = true,
        password: String? = null,
        onProgress: (doneBytes: Long, totalBytes: Long, current: String) -> Unit = { _, _, _ -> }
    ): ArchiveResult {
        val file = CrxUnwrap.unwrap(rawFile)
        splitGroupOf(file)?.let { return extractSplit(file, it, destDir, onProgress, password) }
        val e = effExt(file)
        if (!destDir.exists()) destDir.mkdirs()
        val total = when {
            e in ZIPLIKE || e in SEVENZ || e in TARLIKE || e in RARLIKE || e in ISOLIKE || e in GZLIKE ||
                e in BZ2LIKE || e in XZLIKE || e in ZSTD || e in LZ4 || e in BROTLI ||
                e in CPIO || e in ARLIKE || e in LZMALIKE || e in ZLIKE -> estimateTotal(file)
            else -> file.length()
        }
        val done = LongArray(1)
        var brokenIso = 0
        return try {
            val n = when {
                e in ZIPLIKE -> extractZip(file, destDir, skipBroken, total, done, onProgress, password)
                e in SEVENZ -> extract7z(file, destDir, total, done, onProgress, password)
                e in TARLIKE -> extractTar(FileInputStream(file), destDir, total, done, onProgress)
                e in GZLIKE -> extractGz(file, destDir, total, done, onProgress)
                e in BZ2LIKE || e in XZLIKE || e in ZSTD || e in LZ4 || e in BROTLI ->
                    extractSimpleCompressed(file, destDir, e, total, done, onProgress)
                e in RARLIKE -> extractRar(file, destDir, total, done, onProgress, password)
                isIsoLike(file, e) -> extractIso(file, destDir, total, done, onProgress, skipBroken) { brokenIso++ }
                e == "img" || e == "bin" || e == "dd" || e == "ima" ->
                    extractFat(file, destDir, total, done, onProgress, skipBroken) { brokenIso++ }
                e in CPIO -> extractCpio(file, destDir, total, done, onProgress)
                e in ARLIKE -> extractAr(file, destDir, total, done, onProgress)
                e in LZMALIKE || e in ZLIKE -> extractSingleStream(file, destDir, e, total, done, onProgress)
                else -> throw IllegalArgumentException("暂不支持解压该格式（${formatName(file)}）")
            }
            ArchiveResult(
                true,
                if (brokenIso > 0) "解压完成，共 $n 个文件；跳过 $brokenIso 个损坏/无法读取的条目" else "解压完成，共 $n 个文件",
                count = n
            )
        } catch (t: Throwable) {
            val p = pwdError(t, !password.isNullOrEmpty())
            if (p != null) throw p
            ArchiveResult(false, "解压失败：${friendly(t)}")
        }
    }

    /** 只解压其中一个条目（zip/7z 支持精确解压，其余格式回退为整体解压） */
    fun extractOne(rawFile: File, entryName: String, destDir: File, password: String? = null): ArchiveResult {
        return try {
            val file = CrxUnwrap.unwrap(rawFile)
            if (!destDir.exists()) destDir.mkdirs()
            val resolved = SafePath.resolve(destDir, entryName)
                ?: return ArchiveResult(false, "压缩包里的路径不安全，已拒绝解压")
            val target = safeTarget(destDir, entryName)
            val e = effExt(file)
            if (e in ZIPLIKE) {
                val z = zip4jOf(file, password)
                val h = z.getFileHeader(entryName)
                    ?: return ArchiveResult(false, "压缩包里没有这个文件")
                if (h.isDirectory) {
                    target.mkdirs()
                    return ArchiveResult(true, "已创建目录", count = 0)
                }
                if (try { h.isEncrypted } catch (_: Throwable) { false } && password.isNullOrEmpty()) {
                    throw ArchivePasswordRequired()
                }
                target.parentFile?.mkdirs()
                z.getInputStream(h).use { ins ->
                    target.outputStream().use { outs -> ins.copyTo(outs) }
                }
                ArchiveResult(true, "已解压 $entryName", count = 1)
            } else if (e in SEVENZ) {
                val b = SevenZFile.builder().setFile(file)
                if (!password.isNullOrEmpty()) b.setPassword(password.toCharArray())
                val zf = b.get()
                try {
                    var hit = false
                    var en: SevenZArchiveEntry? = zf.nextEntry
                    val buf = ByteArray(64 * 1024)
                    while (en != null) {
                        if (en.name == entryName) {
                            if (!en.isDirectory) {
                                target.parentFile?.mkdirs()
                                FileOutputStream(target).use { fos ->
                                    while (true) {
                                        val r = zf.read(buf)
                                        if (r <= 0) break
                                        fos.write(buf, 0, r)
                                    }
                                }
                            } else target.mkdirs()
                            hit = true
                            break
                        }
                        en = zf.nextEntry
                    }
                    if (!hit) return ArchiveResult(false, "压缩包里没有这个文件")
                } finally {
                    try { zf.close() } catch (_: Throwable) {}
                }
                ArchiveResult(true, "已解压 $entryName", count = 1)
            } else if (e in TARLIKE || isTarWrapped(file)) {
                return extractTarOne(file, entryName, destDir)
            } else if (isIsoLike(file, e) && e !in ISOLIKE) {
                // .img/.bin 改名成光盘镜像：先按 ISO 精确单条解出
                val iso = Iso9660(resolveIso(file))
                try {
                    val ent = iso.listAll().firstOrNull { it.path == entryName }
                        ?: return ArchiveResult(false, "光盘镜像里没有这个文件")
                    if (ent.isDir) { target.mkdirs(); return ArchiveResult(true, "已创建目录", count = 0) }
                    target.parentFile?.mkdirs()
                    if (!iso.extractTo(ent, target)) return ArchiveResult(false, "光盘镜像里的文件不完整（镜像可能被截断）")
                    return ArchiveResult(true, "已解出 $entryName", count = 1)
                } finally { try { iso.close() } catch (_: Throwable) {} }
            } else if (e == "img" || e == "bin" || e == "dd" || e == "ima") {
                val fat = DiskFs.open(file) ?: return ArchiveResult(false, diskImageHint(file))
                try {
                    if (!fat.extract(entryName, target)) return ArchiveResult(false, "磁盘镜像里没有这个文件")
                    return ArchiveResult(true, "已解出 $entryName", count = 1)
                } finally { fat.close() }
            } else if (e in ISOLIKE) {
                // ISO 单个条目：按目录记录里的 LBA 精确读出，不再让用户先解整张盘
                val iso = Iso9660(resolveIso(file))
                try {
                    val ent = iso.listAll().firstOrNull { it.path == entryName }
                        ?: return ArchiveResult(false, "光盘镜像里没有这个文件")
                    if (ent.isDir) {
                        target.mkdirs()
                        return ArchiveResult(true, "已创建目录", count = 0)
                    }
                    target.parentFile?.mkdirs()
                    if (!iso.extractTo(ent, target)) return ArchiveResult(false, "光盘镜像里的文件不完整（镜像可能被截断）")
                    return ArchiveResult(true, "已解出 $entryName", count = 1)
                } finally {
                    try { iso.close() } catch (_: Throwable) {}
                }
            } else if (e in RARLIKE && Unrar.available()) {
                val n = extractRarOne(file, entryName, destDir, password)
                if (n < 0) return ArchiveResult(false, "压缩包里没有这个文件")
                ArchiveResult(true, "已解压 $entryName", count = n)
            } else {
                // 不能偷偷退化成“解压整个包”：用户点的是“解压这个”，会把无关文件一起铺出来
                return ArchiveResult(false, "这个格式（${formatName(file)}）只支持整体解压，请用“解压全部”")
            }
        } catch (t: Throwable) {
            val p = pwdError(t, !password.isNullOrEmpty())
            if (p != null) throw p
            ArchiveResult(false, "解压失败：${friendly(t)}")
        }
    }

    private fun listCpio(file: File): ArchiveResult {
        val entries = ArrayList<ArchiveEntry>()
        CpioArchiveInputStream(BufferedInputStream(FileInputStream(file))).use { cis ->
            var e: CpioArchiveEntry? = cis.nextEntry
            while (e != null) {
                entries.add(ArchiveEntry(e.name, e.size.coerceAtLeast(0), e.isDirectory))
                e = cis.nextEntry
            }
        }
        return ArchiveResult(true, entries = entries, count = entries.size)
    }

    private fun listAr(file: File): ArchiveResult {
        val entries = ArrayList<ArchiveEntry>()
        ArArchiveInputStream(BufferedInputStream(FileInputStream(file))).use { ais ->
            var e: ArArchiveEntry? = ais.nextEntry
            while (e != null) {
                entries.add(ArchiveEntry(e.name, e.length.coerceAtLeast(0), e.isDirectory))
                e = ais.nextEntry
            }
        }
        return ArchiveResult(true, entries = entries, count = entries.size)
    }

    private fun listSingleStream(file: File, e: String): ArchiveResult {
        val inner = innerNameOf(file, e)
        if (inner.endsWith(".tar", true) || e == "tlz") {
            val raw = BufferedInputStream(FileInputStream(file))
            val stream: InputStream = when (e) {
                "lzma", "tlz" -> LZMACompressorInputStream(raw)
                "z" -> ZCompressorInputStream(raw)
                else -> raw
            }
            val entries = ArrayList<ArchiveEntry>()
            stream.use { ins ->
                TarArchiveInputStream(ins).use { tis ->
                    var t: TarArchiveEntry? = tis.nextEntry
                    while (t != null) {
                        entries.add(ArchiveEntry(t.name, t.size.coerceAtLeast(0), t.isDirectory))
                        t = tis.nextEntry
                    }
                }
            }
            return ArchiveResult(true, entries = entries, count = entries.size)
        }
        return ArchiveResult(true, entries = listOf(ArchiveEntry(inner, file.length(), false)), count = 1)
    }

    private fun innerNameOf(file: File, e: String): String {
        val n = file.name
        return when (e) {
            "tlz" -> n.removeSuffix(".tlz").removeSuffix(".tar") + ".tar"
            else -> n.substringBeforeLast('.', n)
        }.ifEmpty { n }
    }

    private fun extractCpio(
        file: File, dest: File, total: Long, done: LongArray,
        onProgress: (Long, Long, String) -> Unit
    ): Int {
        var count = 0
        val budget = extractBudget(dest)
        CpioArchiveInputStream(BufferedInputStream(FileInputStream(file))).use { cis ->
            var e: CpioArchiveEntry? = cis.nextEntry
            val buf = ByteArray(64 * 1024)
            while (e != null) {
                val target = safeTarget(dest, e.name)
                if (e.isDirectory) target.mkdirs()
                else {
                    val declared = try { e.size } catch (_: Throwable) { -1L }
                    if (declared > budget || done[0] + declared > budget) {
                        throw ArchiveTooLarge("压缩包解压后超过可用空间/安全上限，已停止（防压缩炸弹）")
                    }
                    target.parentFile?.mkdirs()
                    writingTarget(target) {
                        FileOutputStream(target).use { fos ->
                            var r = cis.read(buf)
                            while (r > 0) {
                                done[0] += r
                                if (done[0] > budget) throw ArchiveTooLarge("压缩包解压后超过可用空间/安全上限，已停止（防压缩炸弹）")
                                fos.write(buf, 0, r)
                                onProgress(done[0], total, e.name)
                                r = cis.read(buf)
                            }
                        }
                    }
                    count++
                }
                e = cis.nextEntry
            }
        }
        return count
    }

    private fun extractAr(
        file: File, dest: File, total: Long, done: LongArray,
        onProgress: (Long, Long, String) -> Unit
    ): Int {
        var count = 0
        val budget = extractBudget(dest)
        ArArchiveInputStream(BufferedInputStream(FileInputStream(file))).use { ais ->
            var e: ArArchiveEntry? = ais.nextEntry
            val buf = ByteArray(64 * 1024)
            while (e != null) {
                val target = safeTarget(dest, e.name)
                val declared = try { e.size } catch (_: Throwable) { -1L }
                if (declared > budget || done[0] + declared > budget) {
                    throw ArchiveTooLarge("压缩包解压后超过可用空间/安全上限，已停止（防压缩炸弹）")
                }
                target.parentFile?.mkdirs()
                writingTarget(target) {
                    FileOutputStream(target).use { fos ->
                        var r = ais.read(buf)
                        while (r > 0) {
                            done[0] += r
                            if (done[0] > budget) throw ArchiveTooLarge("压缩包解压后超过可用空间/安全上限，已停止（防压缩炸弹）")
                            fos.write(buf, 0, r)
                            onProgress(done[0], total, e.name)
                            r = ais.read(buf)
                        }
                    }
                }
                count++
                e = ais.nextEntry
            }
        }
        return count
    }

    private fun extractSingleStream(
        file: File, dest: File, e: String, total: Long, done: LongArray,
        onProgress: (Long, Long, String) -> Unit
    ): Int {
        val raw = BufferedInputStream(FileInputStream(file))
        val stream: InputStream = when (e) {
            "lzma", "tlz" -> LZMACompressorInputStream(raw)
            "z" -> ZCompressorInputStream(raw)
            else -> raw
        }
        val inner = innerNameOf(file, e)
        if (inner.endsWith(".tar", true) || e == "tlz") {
            return extractTar(stream, dest, total, done, onProgress)
        }
        stream.use { ins ->
            val target = safeTarget(dest, inner)
            val budget = extractBudget(dest)
            target.parentFile?.mkdirs()
            writingTarget(target) {
                FileOutputStream(target).use { fos ->
                    val buf = ByteArray(64 * 1024)
                    var r = ins.read(buf)
                    while (r > 0) {
                        done[0] += r
                        if (done[0] > budget) throw ArchiveTooLarge("解压后超过可用空间/安全上限，已停止（防压缩炸弹）")
                        fos.write(buf, 0, r)
                        onProgress(done[0], total, inner)
                        r = ins.read(buf)
                    }
                }
            }
        }
        return 1
    }


    private fun estimateTotal(file: File): Long {
        return try {
            val e = effExt(file)
            when {
                e in ZIPLIKE -> {
                    var t = 0L
                    ZipFile(file).use { zf ->
                        val en = zf.entries()
                        while (en.hasMoreElements()) t += en.nextElement().size.coerceAtLeast(0)
                    }
                    t
                }
                e in SEVENZ -> {
                    var t = 0L
                    val zf = SevenZFile.builder().setFile(file).get()
                    try {
                        var x: SevenZArchiveEntry? = zf.nextEntry
                        while (x != null) { t += x.size.coerceAtLeast(0); x = zf.nextEntry }
                    } finally { try { zf.close() } catch (_: Throwable) {} }
                    t
                }
                else -> file.length() * 3
            }
        } catch (_: Throwable) {
            file.length() * 3
        }
    }

    /** 压缩包条目落地目标：防穿越之外，已存在的同名文件绝不直接截断覆盖，自动改成 name(1) */
    private fun safeTarget(destDir: File, name: String): File {
        val t = SafePath.safeOrFlat(destDir, name)
        if (!t.exists()) return t
        if (t.isDirectory) return t
        return FileOps.uniqueTarget(t.parentFile ?: destDir, t.name)
    }

    private class ArchiveTooLarge(message: String) : java.io.IOException(message)

    /** 解压预算：按剩余空间留足余量，同时硬顶 16 GB，防止 zip 炸弹把手机存储写满 */
    /** 写目标文件失败（损坏/ENOSPC）时删掉半截文件，别让它混进真实文件列表 */
    private inline fun <T> writingTarget(target: File, block: () -> T): T {
        try {
            return block()
        } catch (t: Throwable) {
            try { target.delete() } catch (_: Throwable) {}
            throw t
        }
    }

    private fun extractBudget(dest: File): Long {
        val free = try { dest.usableSpace } catch (_: Throwable) { 0L }
        val byDisk = if (free > 0) free / 3 * 2 else 8L * 1024 * 1024 * 1024
        // 空间很小时不能强行按 256 MB 放行，否则会把最后一点空间写满
        return minOf(16L * 1024 * 1024 * 1024, byDisk).coerceAtLeast(1L * 1024 * 1024)
    }

    private fun extractZip(
        file: File, dest: File, skipBroken: Boolean, total: Long, done: LongArray,
        onProgress: (Long, Long, String) -> Unit, password: String? = null
    ): Int {
        var count = 0
        val budget = extractBudget(dest)
        val z = zip4jOf(file, password)
        val bufz = ByteArray(64 * 1024)
        z.fileHeaders.forEach { h ->
            val target = safeTarget(dest, h.fileName)
            if (h.isDirectory) {
                target.mkdirs()
                return@forEach
            }
            val declared = try { h.uncompressedSize } catch (_: Throwable) { -1L }
            if (declared > budget || done[0] + declared > budget) {
                throw ArchiveTooLarge("压缩包解压后超过可用空间/安全上限，已停止（防 zip 炸弹）")
            }
            target.parentFile?.mkdirs()
            try {
                if (try { h.isEncrypted } catch (_: Throwable) { false } && password.isNullOrEmpty()) {
                    throw ArchivePasswordRequired()
                }
                val entryStart = done[0]
                z.getInputStream(h).use { ins ->
                    FileOutputStream(target).use { fos ->
                        while (true) {
                            val r = ins.read(bufz)
                            if (r <= 0) break
                            done[0] += r
                            if (done[0] > budget || done[0] - entryStart > budget) {
                                throw ArchiveTooLarge("压缩包解压后超过可用空间/安全上限，已停止（防 zip 炸弹）")
                            }
                            fos.write(bufz, 0, r)
                            onProgress(done[0], total, h.fileName)
                        }
                    }
                }
                count++
            } catch (t: Throwable) {
                // 超限时已经写出一截，哪怕只留半截也会被当成“解压成功”的半成品；先删掉再抛。
                try { target.delete() } catch (_: Throwable) {}
                if (t is ArchiveTooLarge) throw t
                val p = pwdError(t, !password.isNullOrEmpty())
                if (p != null) throw p
                // 磁盘满/写不进去属于环境错误，不能当成“这个文件坏了”悄悄跳过
                val msg = (t.message ?: "").lowercase()
                if (t is java.io.IOException && (msg.contains("no space") || msg.contains("enospc") || msg.contains("space left"))) throw t
                if (!skipBroken) throw t
            }
        }
        return count
    }

    private fun extract7z(
        file: File, dest: File, total: Long, done: LongArray,
        onProgress: (Long, Long, String) -> Unit, password: String? = null
    ): Int {
        var count = 0
        val budget = extractBudget(dest)
        val b7 = SevenZFile.builder().setFile(file)
        if (!password.isNullOrEmpty()) b7.setPassword(password.toCharArray())
        val zf = b7.get()
        try {
            var e: SevenZArchiveEntry? = zf.nextEntry
            val buf = ByteArray(64 * 1024)
            while (e != null) {
                val target = safeTarget(dest, e.name)
                if (e.isDirectory) {
                    target.mkdirs()
                } else {
                    val declared = try { e.size } catch (_: Throwable) { -1L }
                    if (declared > budget || done[0] + declared > budget) {
                        throw ArchiveTooLarge("压缩包解压后超过可用空间/安全上限，已停止（防 zip 炸弹）")
                    }
                    target.parentFile?.mkdirs()
                    val entryStart = done[0]
                    try {
                        FileOutputStream(target).use { fos ->
                            while (true) {
                                val r = zf.read(buf)
                                if (r <= 0) break
                                done[0] += r
                                if (done[0] > budget || done[0] - entryStart > budget) {
                                    throw ArchiveTooLarge("压缩包解压后超过可用空间/安全上限，已停止（防 zip 炸弹）")
                                }
                                fos.write(buf, 0, r)
                                onProgress(done[0], total, e.name)
                            }
                        }
                        count++
                    } catch (t: Throwable) {
                        try { target.delete() } catch (_: Throwable) {}
                        throw t
                    }
                }
                e = zf.nextEntry
            }
        } finally {
            try { zf.close() } catch (_: Throwable) {}
        }
        return count
    }

    /** 单条目流式解出 TAR / TAR.GZ / TAR.BZ2 / TAR.XZ 等，不整包读进内存，也不写整包 */
    private fun isTarWrapped(file: File): Boolean {
        val n = file.name.lowercase()
        return n.endsWith(".tar") || n.endsWith(".tgz") ||
            n.endsWith(".tar.gz") || n.endsWith(".tar.bz2") || n.endsWith(".tar.xz") ||
            n.endsWith(".tar.lzma") || n.endsWith(".tar.zst") || n.endsWith(".tar.lz4") ||
            n.endsWith(".tar.br") || n.endsWith(".tbz") || n.endsWith(".tbz2") ||
            n.endsWith(".txz") || n.endsWith(".tzst") || n.endsWith(".tlz4") || n.endsWith(".tbr")
    }

    private fun sameTarName(a: String, b: String): Boolean {
        val x = a.replace('\\', '/').trimStart('/')
        val y = b.replace('\\', '/').trimStart('/')
        return x == y
    }

    private fun extractTarOne(file: File, entryName: String, destDir: File): ArchiveResult {
        val name = file.name.lowercase()
        val stream = if (name.endsWith(".tar")) {
            BufferedInputStream(FileInputStream(file))
        } else {
            openCompressed(file, effExt(file)) ?: return ArchiveResult(false, "这个压缩方式暂时不支持单独解出文件")
        }
        TarArchiveInputStream(stream).use { tis ->
            var t: TarArchiveEntry? = tis.nextEntry
            while (t != null) {
                if (sameTarName(t.name, entryName)) {
                    if (t.isDirectory) {
                        val dir = safeTarget(destDir, entryName)
                        dir.mkdirs()
                        return ArchiveResult(true, "已创建目录", count = 0)
                    }
                    if (t.isSymbolicLink || t.isLink || t.isSparse) {
                        return ArchiveResult(false, "这个条目是链接/稀疏文件，不能直接预览")
                    }
                    val budget = extractBudget(destDir)
                    val declared = t.size.coerceAtLeast(0L)
                    if (declared > budget) throw ArchiveTooLarge("这个条目解压后超过可用空间/安全上限")
                    val target = safeTarget(destDir, entryName)
                    target.parentFile?.mkdirs()
                    try {
                        FileOutputStream(target).use { fos ->
                            val buf = ByteArray(64 * 1024)
                            var total = 0L
                            while (true) {
                                val r = tis.read(buf)
                                if (r <= 0) break
                                total += r
                                if (total > budget) throw ArchiveTooLarge("这个条目解压后超过可用空间/安全上限")
                                fos.write(buf, 0, r)
                            }
                        }
                    } catch (x: Throwable) {
                        try { target.delete() } catch (_: Throwable) {}
                        throw x
                    }
                    return ArchiveResult(true, "已解出 $entryName", count = 1)
                }
                t = tis.nextEntry
            }
        }
        return ArchiveResult(false, "压缩包里没有这个文件")
    }

    private fun extractTar(
        stream: InputStream, dest: File, total: Long, done: LongArray,
        onProgress: (Long, Long, String) -> Unit
    ): Int {
        var count = 0
        val budget = extractBudget(dest)
        TarArchiveInputStream(stream).use { tis ->
            var t: TarArchiveEntry? = tis.nextEntry
            val buf = ByteArray(64 * 1024)
            while (t != null) {
                val target = safeTarget(dest, t.name)
                if (t.isDirectory) {
                    target.mkdirs()
                } else {
                    val declared = try { t.size } catch (_: Throwable) { -1L }
                    if (declared > budget || done[0] + declared > budget) {
                        throw ArchiveTooLarge("压缩包解压后超过可用空间/安全上限，已停止（防 zip 炸弹）")
                    }
                    target.parentFile?.mkdirs()
                    val entryStart = done[0]
                    writingTarget(target) {
                        FileOutputStream(target).use { fos ->
                            var r = tis.read(buf)
                            while (r > 0) {
                                done[0] += r
                                if (done[0] > budget || done[0] - entryStart > budget) {
                                    throw ArchiveTooLarge("压缩包解压后超过可用空间/安全上限，已停止（防 zip 炸弹）")
                                }
                                fos.write(buf, 0, r)
                                onProgress(done[0], total, t.name)
                                r = tis.read(buf)
                            }
                        }
                    }
                    count++
                }
                t = tis.nextEntry
            }
        }
        return count
    }

    private fun extractGz(
        file: File, dest: File, total: Long, done: LongArray,
        onProgress: (Long, Long, String) -> Unit
    ): Int {
        val innerName = file.name.removeSuffix(".gz").removeSuffix(".tgz")
        val isTar = file.name.endsWith(".tgz", true) || innerName.endsWith(".tar", true)
        GzipCompressorInputStream(BufferedInputStream(FileInputStream(file))).use { gz ->
            if (isTar) return extractTar(gz, dest, total, done, onProgress)
            val target = safeTarget(dest, innerName)
            val budget = extractBudget(dest)
            target.parentFile?.mkdirs()
            val entryStart = done[0]
            writingTarget(target) {
                FileOutputStream(target).use { fos ->
                    val buf = ByteArray(64 * 1024)
                    var r = gz.read(buf)
                    while (r > 0) {
                        done[0] += r
                        if (done[0] > budget || done[0] - entryStart > budget) {
                            throw ArchiveTooLarge("解压后超过可用空间/安全上限，已停止（防压缩炸弹）")
                        }
                        fos.write(buf, 0, r)
                        onProgress(done[0], total, innerName)
                        r = gz.read(buf)
                    }
                }
            }
            return 1
        }
    }

    private fun extractSimpleCompressed(
        file: File, dest: File, e: String, total: Long, done: LongArray,
        onProgress: (Long, Long, String) -> Unit
    ): Int {
        val innerName = file.name.substringBeforeLast('.')
        val isTar = e == "tbz" || e == "txz" || e == "tzst" || e == "tlz4" || e == "tbr" ||
            innerName.endsWith(".tar", true)
        val ins = openCompressed(file, e) ?: return 0
        if (isTar) return extractTar(ins, dest, total, done, onProgress)
        ins.use { stream ->
            val target = safeTarget(dest, innerName)
            val budget = extractBudget(dest)
            target.parentFile?.mkdirs()
            writingTarget(target) {
                FileOutputStream(target).use { fos ->
                    val buf = ByteArray(64 * 1024)
                    var r = stream.read(buf)
                    while (r > 0) {
                        done[0] += r
                        if (done[0] > budget) throw ArchiveTooLarge("解压后超过可用空间/安全上限，已停止（防压缩炸弹）")
                        fos.write(buf, 0, r)
                        onProgress(done[0], total, innerName)
                        r = stream.read(buf)
                    }
                }
            }
            return 1
        }
    }

    private fun extractRarOne(file: File, entryName: String, dest: File, password: String?): Int {
        if (!Unrar.available()) return -1
        return Unrar.extract(file, dest, password, entryName, null)
    }

    private fun extractRar(
        file: File, dest: File, total: Long, done: LongArray,
        onProgress: (Long, Long, String) -> Unit, password: String? = null
    ): Int {
        if (Unrar.available()) {
            // 原生 unrar 由库自己按条目名落盘，先列出条目逐个校验，发现 ../ 越界就拒绝，绝不写到目标目录外
            val unsafe = try {
                Unrar.list(file, password).firstOrNull { SafePath.resolve(dest, it.name) == null }
            } catch (_: Throwable) { null }
            if (unsafe != null) throw ArchiveUnsupported("压缩包包含不安全路径（${unsafe.name}），已拒绝解压")
            return Unrar.extract(file, dest, password, null) { bytes, name ->
                done[0] = bytes
                onProgress(done[0], total, name)
            }
        }
        var firstErr: Throwable? = null
        try {
            return Junrar.extract(file, dest, password) { name, bytes ->
                done[0] += bytes
                onProgress(done[0], total, name)
            }
        } catch (t: Throwable) {
            firstErr = t
        }
        if (LibArchive.available()) {
            try {
                return LibArchive.extract(file, dest, password) { written, name ->
                    done[0] = written
                    onProgress(done[0], total, name)
                }
            } catch (t: Throwable) {
                val p = pwdError(t, !password.isNullOrEmpty())
                if (p != null) throw p
                throw t
            }
        }
        throw firstErr ?: ArchiveUnsupported("这个 RAR 包打不开")
    }

    private fun extractFat(
        file: File, dest: File, total: Long, done: LongArray,
        onProgress: (Long, Long, String) -> Unit,
        skipBroken: Boolean = true,
        onBroken: () -> Unit = {}
    ): Int {
        val fat = DiskFs.open(file) ?: throw IllegalArgumentException(diskImageHint(file))
        var count = 0
        try {
            for (ent in fat.list()) {
                if (ent.isDir) {
                    try { safeTarget(dest, ent.path).mkdirs() } catch (t: Throwable) { if (!skipBroken) throw t; onBroken() }
                    continue
                }
                var target: File? = null
                try {
                    target = safeTarget(dest, ent.path)
                    target.parentFile?.mkdirs()
                    if (!fat.extract(ent, target)) throw java.io.IOException("读不出 ${ent.path}")
                    done[0] += ent.size
                    onProgress(done[0], total, ent.path)
                    count++
                } catch (t: Throwable) {
                    try { target?.delete() } catch (_: Throwable) {}
                    if (!skipBroken) throw t
                    onBroken()
                }
            }
        } finally { try { fat.close() } catch (_: Throwable) {} }
        return count
    }

    private fun extractIso(
        file: File, dest: File, total: Long, done: LongArray,
        onProgress: (Long, Long, String) -> Unit,
        skipBroken: Boolean = true,
        onBroken: () -> Unit = {}
    ): Int {
        val iso = Iso9660(resolveIso(file))
        var count = 0
        try {
            val entries = iso.listAll()
            entries.forEach { ent ->
                if (!ent.isDir) {
                    var target: File? = null
                    try {
                        target = safeTarget(dest, ent.path)
                        target.parentFile?.mkdirs()
                        if (!iso.extractTo(ent, target)) throw java.io.IOException("读不出 ${ent.path}")
                        done[0] += ent.size
                        onProgress(done[0], total, ent.path)
                        count++
                    } catch (t: Throwable) {
                        try { target?.delete() } catch (_: Throwable) {}
                        if (!skipBroken) throw t
                        onBroken()
                    }
                } else {
                    safeTarget(dest, ent.path).mkdirs()
                }
            }
        } finally {
            try { iso.close() } catch (_: Throwable) {}
        }
        return count
    }

    // ---------------- 压缩 ----------------

    /** 支持 zip / 7z / tar / tar.gz，其中 zip 可加密码（AES-256 或 ZipCrypto） */
    fun compress(
        files: List<File>,
        out: File,
        format: String = "zip",
        password: String? = null,
        aes: Boolean = true,
        onProgress: (doneBytes: Long, totalBytes: Long, current: String) -> Unit = { _, _, _ -> }
    ): ArchiveResult {
        // 先挑掉真读不了的文件，让用户知道哪些没压进去
        val bad = files.filter { it.isFile && !it.canRead() }
        val good = files.filter { !(it.isFile && !it.canRead()) }
        if (good.isEmpty()) {
            return ArchiveResult(
                false,
                "这些文件都没有读取权限，没法压缩：" + bad.joinToString("、") { it.name }
            )
        }
        val total = good.sumOf { if (it.isFile) it.length() else 0L }
        val done = LongArray(1)
        val fmt = format.lowercase()
        return try {
            when (fmt) {
                "7z" -> SevenZOutputFile(out).use { zof ->
                    good.forEach { f -> addTo7z(zof, f, f.name, total, done, onProgress) }
                }
                "tar" -> FileOutputStream(out).use { fos ->
                    TarArchiveOutputStream(fos).use { tos ->
                        tos.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                        good.forEach { f -> addToTar(tos, f, f.name, total, done, onProgress) }
                    }
                }
                "tar.gz", "tgz" -> FileOutputStream(out).use { fos ->
                    GzipCompressorOutputStream(fos).use { gz ->
                        TarArchiveOutputStream(gz).use { tos ->
                            tos.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                            good.forEach { f -> addToTar(tos, f, f.name, total, done, onProgress) }
                        }
                    }
                }
                "gz" -> {
                    // GZ 是单文件压缩，不是打包格式：只允许一个普通文件，目录不塞进来
                    val one = good.singleOrNull()
                        ?: return ArchiveResult(false, "GZ 只能压缩单个文件；多个文件请用 TAR.GZ、ZIP 或 7Z")
                    if (!one.isFile) return ArchiveResult(false, "GZ 只能压缩单个文件，不能直接压文件夹；请用 TAR.GZ")
                    FileOutputStream(out).use { fos ->
                        GzipCompressorOutputStream(fos).use { gz ->
                            one.inputStream().use { ins ->
                                val buf = ByteArray(64 * 1024)
                                while (true) {
                                    val n = ins.read(buf)
                                    if (n <= 0) break
                                    gz.write(buf, 0, n)
                                    done[0] += n
                                    onProgress(done[0], total, one.name)
                                }
                            }
                        }
                    }
                }
                else -> {
                    if (!password.isNullOrEmpty()) {
                        compressZipEncrypted(good, out, password, aes, total, done, onProgress)
                    } else {
                        ZipOutputStream(FileOutputStream(out)).use { zos ->
                            good.forEach { f -> addToZip(zos, f, f.name, total, done, onProgress) }
                        }
                    }
                }
            }
            val skipMsg = if (bad.isEmpty()) "" else "；跳过 ${bad.size} 项（没有读取权限：" + bad.joinToString("、") { it.name } + "）"
            ArchiveResult(true, "压缩完成：${out.name}$skipMsg", count = good.size)
        } catch (t: Throwable) {
            try { out.delete() } catch (_: Throwable) {}
            ArchiveResult(false, "压缩失败：${friendly(t)}")
        }
    }

    /** 加密 zip：AES-256 用 WinZip AES（WinRAR/7-Zip/Bandizip 都认），否则传统 ZipCrypto */
    private fun compressZipEncrypted(
        files: List<File>, out: File, password: String, aes: Boolean,
        total: Long, done: LongArray,
        onProgress: (Long, Long, String) -> Unit
    ) {
        val z = net.lingala.zip4j.ZipFile(out)
        z.setPassword(password.toCharArray())
        val params = net.lingala.zip4j.model.ZipParameters()
        params.compressionMethod = net.lingala.zip4j.model.enums.CompressionMethod.DEFLATE
        params.isEncryptFiles = true
        if (aes) {
            params.encryptionMethod = net.lingala.zip4j.model.enums.EncryptionMethod.AES
            params.aesKeyStrength = net.lingala.zip4j.model.enums.AesKeyStrength.KEY_STRENGTH_256
            params.aesVersion = net.lingala.zip4j.model.enums.AesVersion.TWO
        } else {
            params.encryptionMethod = net.lingala.zip4j.model.enums.EncryptionMethod.ZIP_STANDARD
        }
        files.forEach { f ->
            if (f.isDirectory) z.addFolder(f, params) else z.addFile(f, params)
            done[0] += if (f.isFile) f.length() else 0L
            onProgress(done[0], total, f.name)
        }
    }

    private fun addToTar(
        tos: TarArchiveOutputStream, f: File, entryName: String, total: Long, done: LongArray,
        onProgress: (Long, Long, String) -> Unit
    ) {
        if (f.isDirectory) {
            val children = f.listFiles() ?: return
            if (children.isEmpty()) {
                tos.putArchiveEntry(TarArchiveEntry("$entryName/"))
                tos.closeArchiveEntry()
            } else {
                children.forEach { c -> addToTar(tos, c, "$entryName/${c.name}", total, done, onProgress) }
            }
            return
        }
        tos.putArchiveEntry(TarArchiveEntry(f, entryName))
        FileInputStream(f).use { ins ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val r = ins.read(buf)
                if (r <= 0) break
                tos.write(buf, 0, r)
                done[0] += r
                onProgress(done[0], total, entryName)
            }
        }
        tos.closeArchiveEntry()
    }

    private fun addToZip(
        zos: ZipOutputStream, f: File, entryName: String, total: Long, done: LongArray,
        onProgress: (Long, Long, String) -> Unit
    ) {
        if (f.isDirectory) {
            val children = f.listFiles() ?: return
            if (children.isEmpty()) {
                zos.putNextEntry(ZipEntry("$entryName/"))
                zos.closeEntry()
            } else {
                children.forEach { c -> addToZip(zos, c, "$entryName/${c.name}", total, done, onProgress) }
            }
            return
        }
        zos.putNextEntry(ZipEntry(entryName))
        FileInputStream(f).use { ins ->
            val buf = ByteArray(64 * 1024)
            var r = ins.read(buf)
            while (r > 0) {
                zos.write(buf, 0, r)
                done[0] += r
                onProgress(done[0], total, entryName)
                r = ins.read(buf)
            }
        }
        zos.closeEntry()
    }

    private fun addTo7z(
        zof: SevenZOutputFile, f: File, entryName: String, total: Long, done: LongArray,
        onProgress: (Long, Long, String) -> Unit
    ) {
        if (f.isDirectory) {
            (f.listFiles() ?: return).forEach { c -> addTo7z(zof, c, "$entryName/${c.name}", total, done, onProgress) }
            return
        }
        val entry = zof.createArchiveEntry(f, entryName)
        zof.putArchiveEntry(entry)
        FileInputStream(f).use { ins ->
            val buf = ByteArray(64 * 1024)
            var r = ins.read(buf)
            while (r > 0) {
                zof.write(buf, 0, r)
                done[0] += r
                onProgress(done[0], total, entryName)
                r = ins.read(buf)
            }
        }
        zof.closeArchiveEntry()
    }
}
