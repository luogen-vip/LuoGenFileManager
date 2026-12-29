package com.luogen.filehub

import com.luogen.filehub.data.SelfCert
import org.junit.Test
import java.io.File
import java.security.KeyPairGenerator

/**
 * 随机签名这一路生成的证书必须是「严格的 DER」。
 *
 * JVM 自带的 SUN 解析器太宽容，非最小编码的 INTEGER 也照收，所以安卓上才炸：
 * com.android.org.conscrypt.OpenSSLX509CertificateFactory$ParsingException:
 * OPENSSL_internal:INVALID_INTEGER。
 *
 * 这里把每张随机证书的 DER 落盘，交给 openssl（跟安卓同源的 OpenSSL/BoringSSL）判。
 */
class SelfCertDerTest {

    @Test
    fun dumpRandomCerts() {
        val outDir = File(System.getenv("REPACK_OUT") ?: System.getProperty("java.io.tmpdir"), "certs")
        outDir.mkdirs()
        outDir.listFiles()?.forEach { it.delete() }
        val g = KeyPairGenerator.getInstance("RSA")
        g.initialize(2048)
        repeat(24) { i ->
            val kp = g.generateKeyPair()
            val c = SelfCert.make(kp, "LuoGen Random $i")
            File(outDir, "c$i.der").writeBytes(c.encoded)
        }
        println("CERTS=${outDir.absolutePath}")
    }
}
