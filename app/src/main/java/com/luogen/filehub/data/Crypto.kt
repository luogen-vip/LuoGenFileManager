package com.luogen.filehub.data

import android.util.Base64
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object Crypto {

    private const val ITER = 120000
    private const val TAG_BITS = 128

    fun random(n: Int): ByteArray {
        val b = ByteArray(n)
        SecureRandom().nextBytes(b)
        return b
    }

    /** API 26 起系统才有 PBKDF2-SHA256；24/25 只能用 SHA1（旧版会直接抛异常） */
    fun defaultKdf(): String =
        if (android.os.Build.VERSION.SDK_INT >= 26) "PBKDF2WithHmacSHA256" else "PBKDF2WithHmacSHA1"

    fun otherKdf(algo: String): String =
        if (algo == "PBKDF2WithHmacSHA256") "PBKDF2WithHmacSHA1" else "PBKDF2WithHmacSHA256"

    fun deriveKey(payload: String, salt: ByteArray, iterations: Int = ITER, algo: String? = null): SecretKey {
        val a = algo ?: defaultKdf()
        val factory = SecretKeyFactory.getInstance(a)
        val spec = PBEKeySpec(payload.toCharArray(), salt, iterations, 256)
        val bytes = factory.generateSecret(spec).encoded
        return SecretKeySpec(bytes, "AES")
    }

    /** 加密任意字节，输出 iv + 密文 */
    fun encrypt(key: SecretKey, data: ByteArray): ByteArray {
        val iv = random(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val ct = cipher.doFinal(data)
        return iv + ct
    }

    fun decrypt(key: SecretKey, data: ByteArray): ByteArray? {
        if (data.size < 13) return null
        val iv = data.copyOfRange(0, 12)
        val ct = data.copyOfRange(12, data.size)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            cipher.doFinal(ct)
        } catch (_: Throwable) {
            null
        }
    }

    fun encryptStream(input: InputStream, out: OutputStream, key: SecretKey) {
        val iv = random(12)
        out.write(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val buf = ByteArray(128 * 1024)
        var r = input.read(buf)
        while (r > 0) {
            val enc = cipher.update(buf, 0, r)
            if (enc != null && enc.isNotEmpty()) out.write(enc)
            r = input.read(buf)
        }
        val fin = cipher.doFinal()
        if (fin != null && fin.isNotEmpty()) out.write(fin)
    }

    fun decryptStream(input: InputStream, out: OutputStream, key: SecretKey): Boolean {
        return try {
            val iv = ByteArray(12)
            var read = 0
            while (read < 12) {
                val n = input.read(iv, read, 12 - read)
                if (n <= 0) return false
                read += n
            }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            val buf = ByteArray(128 * 1024)
            var r = input.read(buf)
            while (r > 0) {
                val dec = cipher.update(buf, 0, r)
                if (dec != null && dec.isNotEmpty()) out.write(dec)
                r = input.read(buf)
            }
            val fin = cipher.doFinal()
            if (fin != null && fin.isNotEmpty()) out.write(fin)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun b64(b: ByteArray): String = Base64.encodeToString(b, Base64.NO_WRAP)
    fun unb64(s: String): ByteArray = Base64.decode(s, Base64.NO_WRAP)

    fun iter(): Int = ITER

    /** 加密文件到目标 */
    fun encryptFile(src: File, dst: File, key: SecretKey): Boolean = try {
        dst.parentFile?.mkdirs()
        FileInputStream(src).use { ins ->
            FileOutputStream(dst).use { fos -> encryptStream(ins, fos, key) }
        }
        true
    } catch (_: Throwable) {
        false
    }

    fun decryptFile(src: File, dst: File, key: SecretKey): Boolean {
        // 先写同目录临时文件，GCM 最后校验失败时才不会把半截明文留在用户选的位置
        val tmp = File(dst.parentFile ?: File("."), ".${dst.name}.${System.nanoTime()}.part")
        val hadDst = dst.exists()
        return try {
            tmp.parentFile?.mkdirs()
            val decOk = FileInputStream(src).use { ins ->
                FileOutputStream(tmp).use { fos -> decryptStream(ins, fos, key) }
            }
            // decryptStream 在校验失败时返回 false，但临时文件里已经有半截明文：不能 rename 当成功
            if (!decOk) throw java.io.IOException("密钥不匹配或文件损坏")
            if (tmp.renameTo(dst)) {
                true
            } else {
                val ok = AtomicWrite.write(dst) { out -> tmp.inputStream().use { it.copyTo(out) } }
                tmp.delete()
                // 用户原来就有的目标文件，失败时绝不能再删一次
                if (!ok && !hadDst) try { dst.delete() } catch (_: Throwable) {}
                ok
            }
        } catch (_: Throwable) {
            try { tmp.delete() } catch (_: Throwable) {}
            if (!hadDst) try { dst.delete() } catch (_: Throwable) {}
            false
        }
    }
}
