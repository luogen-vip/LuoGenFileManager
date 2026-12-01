package com.luogen.filehub.data

import java.io.File
import java.io.FileInputStream

/**
 * Chrome / Edge 扩展包（.crx / .crx3）并不是纯 zip：
 * 开头有一段签名头（"Cr24" + 版本 + 头长度 + 公钥/签名 或 protobuf 头），
 * 后面才是真正的 zip。直接当 zip 读就会报 “Expected central directory entry not found”。
 * 这里把签名头剥掉，取出里面那份 zip 再交给解压库。
 */
object CrxUnwrap {

    private fun u32(b: ByteArray, o: Int): Long =
        ((b[o].toLong() and 0xFF) or ((b[o + 1].toLong() and 0xFF) shl 8) or
            ((b[o + 2].toLong() and 0xFF) shl 16) or ((b[o + 3].toLong() and 0xFF) shl 24))

    fun isCrx(f: File): Boolean = try {
        if (!f.isFile || f.length() < 16) false else {
            val h = ByteArray(4)
            FileInputStream(f).use { it.read(h) }
            String(h, Charsets.US_ASCII) == "Cr24"
        }
    } catch (_: Throwable) {
        false
    }

    /** zip 部分在文件里的起始位置；不是 crx 或格式不认识返回 -1 */
    fun zipOffset(f: File): Long = try {
        FileInputStream(f).use { ins ->
            val h = ByteArray(16)
            if (ins.read(h) < 16) -1L
            else if (String(h, 0, 4, Charsets.US_ASCII) != "Cr24") -1L
            else when (u32(h, 4)) {
                3L -> 12L + u32(h, 8)                 // CRX3：12 + protobuf 头长度
                2L -> 16L + u32(h, 8) + u32(h, 12)    // CRX2：16 + 公钥长度 + 签名长度
                else -> -1L
            }
        }
    } catch (_: Throwable) {
        -1L
    }

    /** 拿到可以直接当 zip 读的文件；不是 crx 就原样返回 */
    fun unwrap(f: File): File {
        if (!isCrx(f)) return f
        val off = zipOffset(f)
        if (off <= 0 || off >= f.length()) return f
        val dir = File(Prefs.appCtx?.cacheDir ?: f.parentFile, "crxzip")
        try { dir.mkdirs() } catch (_: Throwable) {}
        val out = try {
            File(dir, "crx_" + f.length() + "_" + f.lastModified() + "_" + f.name.takeLast(24) + ".zip")
        } catch (_: Throwable) {
            return f
        }
        if (out.exists() && out.length() == f.length() - off) return out
        return try {
            FileInputStream(f).use { ins ->
                var left = off
                while (left > 0) {
                    val s = ins.skip(left)
                    if (s <= 0) break
                    left -= s
                }
                out.outputStream().use { o -> ins.copyTo(o) }
            }
            if (out.length() > 0) out else f
        } catch (_: Throwable) {
            f
        }
    }
}
