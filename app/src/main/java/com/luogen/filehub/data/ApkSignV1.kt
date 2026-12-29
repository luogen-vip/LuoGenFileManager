package com.luogen.filehub.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.X509Certificate
import java.util.zip.ZipFile

/**
 * 老式 JAR 签名（v1）：MANIFEST.MF + CERT.SF + CERT.RSA。
 *
 * 为什么还要做 v1：v2 单独签名在老安卓/部分国产 ROM（荣耀、华为这类）上会被安装器
 * 直接挡掉，提示「解析包时出现问题」。apksigner 校验只代表"签名格式合法"，
 * 不代表这些 ROM 愿意装。同时带上 v1 + v2 才是真正的通用做法，官方 apksigner 默认也是两个都签。
 */
object ApkSignV1 {

    private const val MANIFEST = "META-INF/MANIFEST.MF"
    private const val SF = "META-INF/CERT.SF"
    private const val RSA = "META-INF/CERT.RSA"

    /**
     * 生成三个签名文件的内容。
     *
     * 结构照标准 JAR 签名：
     *  · MANIFEST.MF：主属性 + 每个条目一节（Name + 该条目内容的 SHA-256）
     *  · CERT.SF    ：主属性（整份清单的摘要）+ 每个条目一节（该条目「清单小节」的摘要）
     *  · CERT.RSA   ：对 CERT.SF 的 PKCS#7 签名
     * 必须给每个条目都在 SF 里留一节，否则 jarsigner / 系统会把条目判成「未签名」。
     */
    fun sign(
        src: File,
        replaced: Map<String, ByteArray>,
        key: PrivateKey,
        cert: X509Certificate
    ): Map<String, ByteArray> {
        val sections = ArrayList<Pair<String, String>>(1024)   // 条目名 → 清单小节文本
        val buf = ByteArray(64 * 1024)
        ZipFile(src).use { z ->
            val names = z.entries().toList()
                .filter { !it.isDirectory && !ApkZip.isSignatureFile(it.name) }
                .map { it.name }
                .sorted()
            for (n in names) {
                val md = MessageDigest.getInstance("SHA-256")
                val repl = replaced[n]
                if (repl != null) {
                    md.update(repl)          // 这一条我们换过内容（AndroidManifest.xml）
                } else {
                    val e = z.getEntry(n) ?: continue
                    z.getInputStream(e).use { input ->
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            md.update(buf, 0, r)
                        }
                    }
                }
                sections.add(n to b64(md.digest()))
            }
        }

        val manifest = StringBuilder()
        appendFolded(manifest, "Manifest-Version: 1.0")
        appendFolded(manifest, "Created-By: LuoGen FileHub")
        manifest.append("\r\n")
        // 每个条目小节先整成最终文本（含折行），SF 里的摘要要按这段原字节算
        val sectionTexts = ArrayList<Pair<String, String>>(sections.size)
        sections.forEach { (n, dig) ->
            val sec = StringBuilder()
            appendFolded(sec, "Name: $n")
            appendFolded(sec, "SHA-256-Digest: $dig")
            sec.append("\r\n")
            sectionTexts.add(n to sec.toString())
            manifest.append(sec)
        }
        val manifestBytes = manifest.toString().toByteArray(Charsets.UTF_8)

        val manifestDigest = MessageDigest.getInstance("SHA-256").digest(manifestBytes)
        val sf = StringBuilder()
        appendFolded(sf, "Signature-Version: 1.0")
        appendFolded(sf, "Created-By: LuoGen FileHub")
        appendFolded(sf, "SHA-256-Digest-Manifest: " + b64(manifestDigest))
        sf.append("\r\n")
        sectionTexts.forEach { (n, sec) ->
            val secDigest = MessageDigest.getInstance("SHA-256").digest(sec.toByteArray(Charsets.UTF_8))
            appendFolded(sf, "Name: $n")
            appendFolded(sf, "SHA-256-Digest: " + b64(secDigest))
            sf.append("\r\n")
        }
        val sfBytes = sf.toString().toByteArray(Charsets.UTF_8)

        val rsa = pkcs7(sfBytes, key, cert)
        return linkedMapOf(MANIFEST to manifestBytes, SF to sfBytes, RSA to rsa)
    }

    /**
     * JAR 规范要求每行不超过 72 字节，超长要折行、续行以一个空格开头。
     * 文件名长的条目会被这条规则影响，写不对 jarsigner 会判清单损坏。
     */
    private fun appendFolded(sb: StringBuilder, line: String) {
        val bytes = line.toByteArray(Charsets.UTF_8)
        val ascii = bytes.all { it >= 0 }
        if (!ascii || bytes.size <= 70) {
            sb.append(line).append("\r\n")
            return
        }
        var i = 0
        var first = true
        while (i < bytes.size) {
            val n = minOf(70, bytes.size - i)
            if (!first) sb.append(' ')
            sb.append(String(bytes, i, n, Charsets.US_ASCII)).append("\r\n")
            i += n
            first = false
        }
    }

    private const val B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    /** 自己写 base64：android.util.Base64 在单元测试里是空壳，java.util.Base64 又要 API 26 */
    private fun b64(b: ByteArray): String {
        val sb = StringBuilder((b.size + 2) / 3 * 4)
        var i = 0
        while (i + 2 < b.size) {
            val n = ((b[i].toInt() and 0xff) shl 16) or ((b[i + 1].toInt() and 0xff) shl 8) or (b[i + 2].toInt() and 0xff)
            sb.append(B64[(n shr 18) and 63]).append(B64[(n shr 12) and 63])
                .append(B64[(n shr 6) and 63]).append(B64[n and 63])
            i += 3
        }
        val left = b.size - i
        if (left == 1) {
            val n = (b[i].toInt() and 0xff) shl 16
            sb.append(B64[(n shr 18) and 63]).append(B64[(n shr 12) and 63]).append("==")
        } else if (left == 2) {
            val n = ((b[i].toInt() and 0xff) shl 16) or ((b[i + 1].toInt() and 0xff) shl 8)
            sb.append(B64[(n shr 18) and 63]).append(B64[(n shr 12) and 63])
                .append(B64[(n shr 6) and 63]).append('=')
        }
        return sb.toString()
    }

    // ---------------- PKCS#7 SignedData（手写 DER） ----------------

    private fun pkcs7(content: ByteArray, key: PrivateKey, cert: X509Certificate): ByteArray {
        val sig = Signature.getInstance("SHA256withRSA")
        sig.initSign(key)
        sig.update(content)
        val signature = sig.sign()

        val certDer = cert.encoded
        val (issuer, serial) = issuerAndSerial(certDer)

        val sha256Alg = seq(oid("2.16.840.1.101.3.4.2.1"), tlv(0x05, ByteArray(0)))
        val rsaAlg = seq(oid("1.2.840.113549.1.1.1"), tlv(0x05, ByteArray(0)))
        val dataOid = oid("1.2.840.113549.1.7.1")

        val signerInfo = seq(
            integer(byteArrayOf(1)),
            seq(issuer, serial),                 // issuerAndSerialNumber
            sha256Alg,
            rsaAlg,
            tlv(0x04, signature)                 // encryptedDigest
        )

        val signedData = seq(
            integer(byteArrayOf(1)),
            setOf(sha256Alg),                    // digestAlgorithms
            seq(dataOid, tlv(0xA0, tlv(0x04, content))),
            tlv(0xA0, certDer),                  // certificates [0] IMPLICIT
            setOf(signerInfo)
        )

        return seq(oid("1.2.840.113549.1.7.2"), tlv(0xA0, signedData))
    }

    /** 从证书 DER 里抠出 issuer（整段 TLV）和 serial（整段 TLV），签名者信息要用 */
    private fun issuerAndSerial(certDer: ByteArray): Pair<ByteArray, ByteArray> {
        val a = Tlv(certDer, 0)
        a.expect(0x30)                                   // Certificate
        var p = a.contentStart
        val tbsHead = Tlv(certDer, p)
        tbsHead.expect(0x30)
        p = tbsHead.contentStart
        var cur = Tlv(certDer, p)
        if (cur.tag == 0xA0) {                            // version [0] EXPLICIT
            p = cur.end
            cur = Tlv(certDer, p)
        }
        val serial = cur                                // serialNumber INTEGER
        val serialRaw = certDer.copyOfRange(serial.start, serial.end)
        p = serial.end
        val sigAlg = Tlv(certDer, p)                    // signature AlgorithmIdentifier
        p = sigAlg.end
        val issuer = Tlv(certDer, p)                    // issuer Name
        val issuerRaw = certDer.copyOfRange(issuer.start, issuer.end)
        return issuerRaw to serialRaw
    }

    private class Tlv(b: ByteArray, at: Int) {
        val start = at
        val tag: Int = b[at].toInt() and 0xff
        val contentStart: Int
        val end: Int

        init {
            var p = at + 1
            var len = b[p].toInt() and 0xff
            p++
            if (len and 0x80 != 0) {
                val n = len and 0x7f
                len = 0
                for (i in 0 until n) {
                    len = (len shl 8) or (b[p].toInt() and 0xff)
                    p++
                }
            }
            contentStart = p
            end = p + len
        }

        fun expect(t: Int) {
            if (tag != t) throw IllegalStateException("证书结构异常：期望 tag=$t 实际=$tag")
        }
    }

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
        while (b.size > 1 && b[0] == 0.toByte() && (b[1].toInt() and 0x80) == 0) b = b.copyOfRange(1, b.size)
        if (b.isNotEmpty() && (b[0].toInt() and 0x80) != 0) b = byteArrayOf(0) + b
        return tlv(0x02, b)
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
                stack.add(((v and 0x7fL) or 0x80L).toInt())
                v = v shr 7
            }
            for (j in stack.indices.reversed()) o.write(stack[j])
        }
        return tlv(0x06, o.toByteArray())
    }
}
