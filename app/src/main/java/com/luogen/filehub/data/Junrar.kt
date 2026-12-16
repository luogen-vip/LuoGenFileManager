package com.luogen.filehub.data

import com.github.junrar.Archive
import com.github.junrar.rarfile.FileHeader
import java.io.File
import java.io.FileOutputStream

/** junrar 包一层，避免上层直接依赖其 API 细节；支持带密码的 RAR */
object Junrar {

    data class Entry(val name: String, val size: Long, val isDir: Boolean)

    private fun nameOf(fh: FileHeader): String {
        // RAR4 非 Unicode 条目名按本地代码页存；junrar 7.5 默认按 CP437 解，中文会变成 ÃÂ 之类。
        // 原始字节还在，GB18030 能覆盖 GBK/GB2312；纯 ASCII 名解出来不变。
        try {
            if (!fh.isUnicode) {
                val raw = fh.fileNameByteArray
                if (raw != null && raw.any { it.toInt() and 0xFF >= 0x80 }) {
                    val gb = String(raw, java.nio.charset.Charset.forName("GB18030"))
                    if (!gb.contains('\uFFFD')) return gb.replace('\\', '/')
                }
            }
        } catch (_: Throwable) {}
        val n = try { fh.fileNameString } catch (_: Throwable) { fh.fileName }
        return n ?: "unknown"
    }

    /** 把 junrar 的异常翻译成“要密码 / 密码不对”，不是密码问题就原样抛出 */
    private fun mapPwd(t: Throwable): Throwable {
        var cur: Throwable? = t
        var depth = 0
        while (cur != null && depth < 6) {
            val n = cur.javaClass.name.lowercase()
            val m = (cur.message ?: "").lowercase()
            if (n.contains("password") || m.contains("password") || m.contains("encrypted")) {
                return if (m.contains("bad") || m.contains("wrong") || m.contains("incorrect"))
                    ArchiveWrongPassword() else ArchivePasswordRequired()
            }
            cur = cur.cause
            depth++
        }
        return t
    }

    private fun open(file: File, password: String?): Archive {
        val a = try {
            Archive(file)
        } catch (t: Throwable) {
            throw mapPwd(t)
        }
        if (!password.isNullOrEmpty()) {
            try {
                a.setPassword(password)
            } catch (t: Throwable) {
                throw mapPwd(t)
            }
        }
        return a
    }

    fun list(file: File, password: String? = null): List<Entry> {
        val out = ArrayList<Entry>()
        val archive = open(file, password)
        try {
            var fh: FileHeader? = try {
                archive.nextFileHeader()
            } catch (t: Throwable) {
                throw mapPwd(t)
            }
            while (fh != null) {
                out.add(Entry(nameOf(fh), fh.fullUnpackSize.coerceAtLeast(0), fh.isDirectory))
                fh = try {
                    archive.nextFileHeader()
                } catch (t: Throwable) {
                    throw mapPwd(t)
                }
            }
        } finally {
            try { archive.close() } catch (_: Throwable) {}
        }
        return out
    }

    fun extract(file: File, destDir: File, password: String? = null, onBytes: (String, Long) -> Unit): Int {
        var count = 0
        val archive = open(file, password)
        try {
            var fh: FileHeader? = try {
                archive.nextFileHeader()
            } catch (t: Throwable) {
                throw mapPwd(t)
            }
            while (fh != null) {
                val name = nameOf(fh)
                val clean = name.replace('\\', '/').trimStart('/')
                var target = SafePath.resolve(destDir, clean)
                if (target != null && fh.isDirectory) {
                    target.mkdirs()
                } else if (target != null) {
                    if (target.exists()) {
                        target = if (target.isDirectory) FileOps.uniqueTarget(target.parentFile ?: destDir, target.name)
                        else FileOps.uniqueTarget(target.parentFile ?: destDir, target.name)
                    }
                    target.parentFile?.mkdirs()
                    try {
                        FileOutputStream(target).use { fos -> archive.extractFile(fh, fos) }
                    } catch (t: Throwable) {
                        try { target.delete() } catch (_: Throwable) {}
                        throw mapPwd(t)
                    }
                    count++
                    onBytes(clean, target.length())
                }
                fh = try {
                    archive.nextFileHeader()
                } catch (t: Throwable) {
                    throw mapPwd(t)
                }
            }
        } finally {
            try { archive.close() } catch (_: Throwable) {}
        }
        return count
    }
}
