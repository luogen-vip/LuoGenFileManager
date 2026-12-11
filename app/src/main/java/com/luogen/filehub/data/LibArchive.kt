package com.luogen.filehub.data

import me.zhanghai.android.libarchive.Archive
import me.zhanghai.android.libarchive.ArchiveEntry as LaEntry
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer

/**
 * libarchive（libarchive 3.6 + mbedtls）的薄封装，专门用来补 RAR / RAR5 的能力：
 * junrar 不支持 RAR5 的加密头和数据（UnsupportedRarV5），libarchive 可以读 RAR4/RAR5，
 * 包括 AES 加密条目和加密文件名。
 *
 * 原生库如果加载不了（少数机型），available() 返回 false，上层自动退回 junrar。
 */
object LibArchive {

    @Volatile private var tried = false
    @Volatile private var usable = false

    fun available(): Boolean {
        if (tried) return usable
        tried = true
        usable = try {
            Archive.versionNumber() > 0
        } catch (t: Throwable) {
            false
        }
        return usable
    }

    /** 把 libarchive 的报错翻成“要密码 / 密码不对”，其余原样抛出 */
    private fun mapErr(t: Throwable, triedPwd: Boolean): Throwable {
        var cur: Throwable? = t
        var depth = 0
        while (cur != null && depth < 5) {
            val m = (cur.message ?: "").lowercase()
            if (m.contains("passphrase") || m.contains("password")) {
                return if (triedPwd) ArchiveWrongPassword() else ArchivePasswordRequired()
            }
            if (triedPwd && (m.contains("checksum") || m.contains("crc") ||
                    m.contains("damaged") || m.contains("corrupt") || m.contains("truncated"))
            ) return ArchiveWrongPassword()
            cur = cur.cause
            depth++
        }
        return t
    }

    private inline fun <T> withRar(file: File, password: String?, block: (Long) -> T): T {
        val a = Archive.readNew()
        var started = false
        try {
            Archive.readSupportFormatRar(a)
            Archive.readSupportFormatRar5(a)
            if (!password.isNullOrEmpty()) {
                Archive.readAddPassphrase(a, password.toByteArray(Charsets.UTF_8))
            }
            Archive.readOpenFileName(a, file.absolutePath.toByteArray(Charsets.UTF_8), 10240L)
            started = true
            return block(a)
        } catch (t: Throwable) {
            throw mapErr(t, !password.isNullOrEmpty())
        } finally {
            try {
                if (started) Archive.readClose(a)
            } catch (_: Throwable) {
            }
            try {
                Archive.readFree(a)
            } catch (_: Throwable) {
            }
        }
    }

    fun list(file: File, password: String?): List<ArchiveEntry> = withRar(file, password) { a ->
        val out = ArrayList<ArchiveEntry>()
        while (true) {
            val ep = Archive.readNextHeader(a)
            if (ep == 0L) break
            val name = LaEntry.pathnameUtf8(ep) ?: ""
            val dir = LaEntry.filetype(ep) == LaEntry.AE_IFDIR
            val size = LaEntry.size(ep)
            val enc = try {
                LaEntry.isDataEncrypted(ep)
            } catch (_: Throwable) {
                false
            }
            if (name.isNotEmpty()) {
                out.add(ArchiveEntry(name, size.coerceAtLeast(0), dir, enc))
            }
            Archive.readDataSkip(a)
        }
        out
    }

    fun extract(
        file: File,
        dest: File,
        password: String?,
        onProgress: (Long, String) -> Unit
    ): Int = withRar(file, password) { a ->
        var count = 0
        var expected = 0L
        val buf = ByteBuffer.allocateDirect(64 * 1024)
        var written = 0L
        while (true) {
            val ep = Archive.readNextHeader(a)
            if (ep == 0L) break
            val name = (LaEntry.pathnameUtf8(ep) ?: "").replace('\\', '/').trimStart('/')
            val dir = LaEntry.filetype(ep) == LaEntry.AE_IFDIR
            if (name.isEmpty()) {
                Archive.readDataSkip(a)
                continue
            }
            val target = targetFor(dest, name)
            if (dir) {
                target.mkdirs()
                Archive.readDataSkip(a)
                continue
            }
            val want = LaEntry.size(ep)
            if (want > 0) expected += want
            target.parentFile?.mkdirs()
            FileOutputStream(target).use { fos ->
                while (true) {
                    buf.clear()
                    var eof = false
                    try {
                        Archive.readData(a, buf)
                    } catch (t: Throwable) {
                        if (Archive.errno(a) == Archive.ERRNO_EOF) eof = true else throw t
                    }
                    if (eof) break
                    val n = buf.position()
                    if (n <= 0) break
                    buf.flip()
                    val bytes = ByteArray(n)
                    buf.get(bytes)
                    fos.write(bytes)
                    written += n
                    onProgress(written, name)
                }
            }
            count++
        }
        if (expected > 0 && written < expected) throw java.io.IOException("解压数据不完整（$written/$expected），压缩包可能被截断")
        count
    }

    /** 用密码试着读出第一个文件的一个字节，用来在不落地文件的情况下判断密码对不对 */
    fun verify(file: File, password: String): Boolean = withRar(file, password) { a ->
        var done = false
        val buf = ByteBuffer.allocateDirect(1)
        while (!done) {
            val ep = Archive.readNextHeader(a)
            if (ep == 0L) break
            val dir = LaEntry.filetype(ep) == LaEntry.AE_IFDIR
            if (dir) {
                Archive.readDataSkip(a)
                continue
            }
            buf.clear()
            try {
                Archive.readData(a, buf)
            } catch (t: Throwable) {
                if (Archive.errno(a) != Archive.ERRNO_EOF) throw t
            }
            done = true
        }
        // 一个文件都没有（空包/只有空目录）也算密码能打开
        true
    }

    private fun targetFor(dest: File, name: String): File {
        val safe = SafePath.resolve(dest, name) ?: SafePath.safeOrFlat(dest, name)
        if (!safe.exists()) return safe
        if (safe.isDirectory) return safe
        return FileOps.uniqueTarget(safe.parentFile ?: dest, safe.name)
    }
}
