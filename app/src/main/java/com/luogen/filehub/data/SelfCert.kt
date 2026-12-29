package com.luogen.filehub.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.KeyPair
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 自己造一张自签名证书（X.509 DER）。
 *
 * 安卓上看不到 sun.security.x509，也没有 BouncyCastle，所以就手写最简 DER：
 * 版本 v3 / 序列号 / sha256WithRSA / 颁发者=使用者 / 有效期 / 公钥 / 签名。
 * 这样的证书足够让系统把包装上去（自签名安装包本来就不需要 CA 认可）。
 */
object SelfCert {

    fun make(kp: KeyPair, cn: String, days: Int = 3650): X509Certificate {
        val notBefore = Date(System.currentTimeMillis() - 24 * 3600 * 1000L)
        val notAfter = Date(System.currentTimeMillis() + days * 24L * 3600 * 1000L)
        val algId = seq(oid("1.2.840.113549.1.1.11"), tlv(0x05, ByteArray(0)))
        val name = seq(setOf(seq(oid("2.5.4.3"), utf8(cn))))

        // 序列号必须是「正数 + 最短编码」的 DER INTEGER：
        // 以前是 9 字节随机数、首位强制 0x00，只要第二个字节最高位是 0 就变成非最小编码，
        // Android（conscrypt）解析时报 OPENSSL_internal:INVALID_INTEGER，随机签名这条路就废了。
        // 交给 BigInteger 生成，它给出的两补码天然是最小且非负的。
        val serial = java.math.BigInteger(1, ByteArray(16).also { SecureRandom().nextBytes(it) }).toByteArray()
        require(!(serial.size > 1 && serial[0].toInt() == 0 && (serial[1].toInt() and 0x80) == 0)) {
            "序列号编码非最小，拒绝出包"
        }

        val tbs = seq(
            tlv(0xA0, integer(byteArrayOf(2))),          // version v3
            integer(serial),
            algId,
            name,
            seq(utc(notBefore), utc(notAfter)),
            name,
            kp.public.encoded
        )

        val sig = Signature.getInstance("SHA256withRSA")
        sig.initSign(kp.private)
        sig.update(tbs)
        val signed = sig.sign()

        val der = seq(tbs, algId, tlv(0x03, byteArrayOf(0) + signed))
        return try {
            CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(der)) as X509Certificate
        } catch (e: Throwable) {
            throw IllegalStateException("自签证书生成失败（${e.javaClass.simpleName}）：${e.message}", e)
        }
    }

    /** 证书指纹（SHA-256，给人看的短串） */
    fun fingerprint(cert: X509Certificate): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        val d = md.digest(cert.encoded)
        return d.joinToString("") { "%02X".format(it) }.chunked(2).take(8).joinToString(":")
    }

    // ---------------- DER 编码 ----------------

    private fun len(n: Int): ByteArray = when {
        n < 0x80 -> byteArrayOf(n.toByte())
        n < 0x100 -> byteArrayOf(0x81.toByte(), n.toByte())
        n < 0x10000 -> byteArrayOf(0x82.toByte(), (n shr 8).toByte(), n.toByte())
        else -> byteArrayOf(0x83.toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
    }

    private fun tlv(tag: Int, body: ByteArray): ByteArray {
        val o = ByteArrayOutputStream(body.size + 6)
        o.write(tag)
        o.write(len(body.size))
        o.write(body)
        return o.toByteArray()
    }

    private fun seq(vararg parts: ByteArray): ByteArray {
        val o = ByteArrayOutputStream()
        parts.forEach { o.write(it) }
        return tlv(0x30, o.toByteArray())
    }

    private fun setOf(vararg parts: ByteArray): ByteArray {
        val o = ByteArrayOutputStream()
        parts.forEach { o.write(it) }
        return tlv(0x31, o.toByteArray())
    }

    private fun integer(body: ByteArray): ByteArray {
        var b = body
        // 去掉多余的 0x00 前缀（非最小编码，OpenSSL 会直接判 INVALID_INTEGER）
        while (b.size > 1 && b[0].toInt() == 0 && (b[1].toInt() and 0x80) == 0) b = b.copyOfRange(1, b.size)
        // 最高位是 1 时要补 0x00，否则会被当成负数
        if (b.isNotEmpty() && (b[0].toInt() and 0x80) != 0) b = byteArrayOf(0) + b
        return tlv(0x02, b)
    }

    private fun utf8(s: String): ByteArray = tlv(0x0C, s.toByteArray(Charsets.UTF_8))

    private fun utc(d: Date): ByteArray {
        val f = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US)
        f.timeZone = TimeZone.getTimeZone("UTC")
        return tlv(0x17, f.format(d).toByteArray(Charsets.US_ASCII))
    }

    private fun oid(dotted: String): ByteArray {
        val parts = dotted.split('.').map { it.toLong() }
        val o = ByteArrayOutputStream()
        o.write((parts[0] * 40 + parts[1]).toInt())
        for (i in 2 until parts.size) {
            var v = parts[i]
            val stack = ArrayList<Int>()
            stack.add((v and 0x7fL).toInt())
            v = v shr 7
            while (v > 0) {
                stack.add((((v and 0x7fL) or 0x80L)).toInt())
                v = v shr 7
            }
            for (j in stack.indices.reversed()) o.write(stack[j])
        }
        return tlv(0x06, o.toByteArray())
    }
}
