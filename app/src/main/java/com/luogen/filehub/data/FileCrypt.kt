package com.luogen.filehub.data

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** 单文件加密：.lgc 容器，AES-256-GCM + PBKDF2-SHA256（12 万次） */
object FileCrypt {

    const val EXT = "lgc"
    private const val MAGIC = "LGC1"
    // 版本号同时记录 KDF：1 = SHA256（API 26+），2 = SHA1（API 24/25）
    private const val VERSION_SHA256 = 1
    private const val VERSION_SHA1 = 2
    private const val ITER = 120_000
    private const val SALT = 16
    private const val IV = 12
    private const val CHECK = 16
    private const val HEADER = 4 + 1 + SALT + IV + 4 + CHECK

    class BadPassword : Exception("密码不正确，再试一次")
    class Broken(message: String) : Exception(message)

    fun isEncrypted(name: String): Boolean = name.endsWith(".lgc", true)
    fun innerName(name: String): String = if (isEncrypted(name)) name.dropLast(4) else name

    private fun kdfOf(version: Int): String =
        if (version == VERSION_SHA1) "PBKDF2WithHmacSHA1" else "PBKDF2WithHmacSHA256"

    private fun keyOf(pwd: String, salt: ByteArray, iter: Int, algo: String): ByteArray {
        val spec = PBEKeySpec(pwd.toCharArray(), salt, iter, 256)
        val f = SecretKeyFactory.getInstance(algo)
        val k = f.generateSecret(spec).encoded
        spec.clearPassword()
        return k
    }

    private fun checkOf(key: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(key)
        md.update("luogen-filehub".toByteArray())
        return md.digest().copyOf(CHECK)
    }

    fun encrypt(src: File, out: File, pwd: String, onProgress: (Long, Long) -> Unit = { _, _ -> }) {
        val salt = ByteArray(SALT).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(IV).also { SecureRandom().nextBytes(it) }
        val algo = Crypto.defaultKdf()
        val version = if (algo == "PBKDF2WithHmacSHA1") VERSION_SHA1 else VERSION_SHA256
        val key = keyOf(pwd, salt, ITER, algo)
        out.parentFile?.mkdirs()
        // 先写同目录临时文件：中途失败/空间不足时，目标位置绝不能留下一个打不开的半截 .lgc
        val tmp = File(out.parentFile, ".${out.name}.${System.nanoTime()}.part")
        try {
            FileOutputStream(tmp).use { fos ->
                fos.write(MAGIC.toByteArray())
                fos.write(version)
                fos.write(salt)
                fos.write(iv)
                fos.write(intBytes(ITER))
                fos.write(checkOf(key))
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
                CipherOutputStream(fos, cipher).use { cos ->
                    FileInputStream(src).use { ins ->
                        val buf = ByteArray(128 * 1024)
                        var done = 0L
                        val total = src.length()
                        while (true) {
                            val r = ins.read(buf)
                            if (r <= 0) break
                            cos.write(buf, 0, r)
                            done += r
                            onProgress(done, total)
                        }
                    }
                }
            }
            if (!tmp.renameTo(out)) {
                // 目标已存在时 rename 可能失败：走原子覆盖，仍然保留旧文件直到新内容写完
                val moved = AtomicWrite.write(out) { target -> tmp.inputStream().use { it.copyTo(target, 128 * 1024) } }
                tmp.delete()
                if (!moved) throw java.io.IOException("加密文件落盘失败")
            }
        } catch (t: Throwable) {
            try { tmp.delete() } catch (_: Throwable) {}
            throw t
        } finally {
            key.fill(0)
        }
    }

    fun verify(src: File, pwd: String): Boolean = try {
        val h = readHeader(src)
        val first = kdfOf(h.version)
        val second = Crypto.otherKdf(first)
        var ok = false
        for (a in listOf(first, second)) {
            val key = try { keyOf(pwd, h.salt, h.iter, a) } catch (_: Throwable) { continue }
            ok = MessageDigest.isEqual(checkOf(key), h.check)
            key.fill(0)
            if (ok) break
        }
        ok
    } catch (_: Throwable) {
        false
    }

    fun decrypt(src: File, out: File, pwd: String, onProgress: (Long, Long) -> Unit = { _, _ -> }) {
        val h = readHeader(src)
        val algos = listOf(kdfOf(h.version), Crypto.otherKdf(kdfOf(h.version)))
        var key: ByteArray? = null
        for (a in algos) {
            val k = try { keyOf(pwd, h.salt, h.iter, a) } catch (_: Throwable) { continue }
            if (MessageDigest.isEqual(checkOf(k), h.check)) { key = k; break }
            k.fill(0)
        }
        if (key == null) throw BadPassword()
        val useKey = key!!
        out.parentFile?.mkdirs()
        try {
            FileInputStream(src).use { fis ->
                skipFully(fis, HEADER.toLong())
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(useKey, "AES"), GCMParameterSpec(128, h.iv))
                FileOutputStream(out).use { fos ->
                    CipherInputStream(fis, cipher).use { cis ->
                        val buf = ByteArray(128 * 1024)
                        var done = 0L
                        val total = (src.length() - HEADER).coerceAtLeast(0)
                        while (true) {
                            val r = cis.read(buf)
                            if (r <= 0) break
                            fos.write(buf, 0, r)
                            done += r
                            onProgress(done, total)
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            runCatching { out.delete() }
            if (t is BadPassword || t is javax.crypto.AEADBadTagException) throw BadPassword()
            if (t is Broken) throw t
            throw Broken("文件不完整或已损坏（${t.javaClass.simpleName}），不是密码问题")
        } finally {
            useKey.fill(0)
        }
    }

    /** 解到临时目录，用来预览 */
    fun decryptToTemp(src: File, cacheDir: File, pwd: String): File {
        val name = NameSanitizer.file(innerName(src.name).ifBlank { "decrypted" }, "decrypted")
        val dir = File(cacheDir, "decrypted")
        dir.mkdirs()
        // 上一次预览的明文不能一直留着；同名也不会再互相覆盖
        dir.listFiles()?.forEach { runCatching { it.deleteRecursively() } }
        val out = File(dir, name)
        decrypt(src, out, pwd)
        return out
    }

    private class Header(val salt: ByteArray, val iv: ByteArray, val iter: Int, val check: ByteArray, val version: Int)

    private fun readHeader(src: File): Header {
        FileInputStream(src).use { fis ->
            val head = ByteArray(HEADER)
            var read = 0
            while (read < HEADER) {
                val r = fis.read(head, read, HEADER - read)
                if (r <= 0) throw Broken("文件不完整")
                read += r
            }
            if (String(head, 0, 4) != MAGIC) throw Broken("不是本应用加密的文件")
            val version = head[4].toInt() and 0xFF
            var p = 5
            val salt = head.copyOfRange(p, p + SALT); p += SALT
            val iv = head.copyOfRange(p, p + IV); p += IV
            val iter = ((head[p].toInt() and 0xFF) shl 24) or ((head[p + 1].toInt() and 0xFF) shl 16) or
                ((head[p + 2].toInt() and 0xFF) shl 8) or (head[p + 3].toInt() and 0xFF)
            // 迭代次数来自文件头，畸形容器写个几十亿会让校验卡死；正常文件不超过 20 万
            if (iter <= 0 || iter > 2_000_000) throw Broken("文件头的密钥迭代次数异常")
            val check = head.copyOfRange(p + 4, p + 4 + CHECK)
            return Header(salt, iv, iter, check, version)
        }
    }

    private fun intBytes(v: Int) = byteArrayOf(
        (v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte()
    )

    private fun skipFully(ins: InputStream, n: Long) {
        var left = n
        while (left > 0) {
            val s = ins.skip(left)
            if (s <= 0) {
                if (ins.read() < 0) break
                left--
            } else left -= s
        }
    }
}
