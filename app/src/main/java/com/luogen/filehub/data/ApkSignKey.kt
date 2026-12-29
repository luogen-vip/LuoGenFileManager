package com.luogen.filehub.data

import android.content.Context
import java.io.File
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec

/** APK 重打包时用到的签名密钥：内置的固定一把，或者每次现造一把 */
object ApkSignKey {

    private fun dir(ctx: Context) = File(ctx.filesDir, "apk-sign").apply { mkdirs() }

    /** 内置密钥：第一次用时生成，之后一直复用（这样同一个改过的包还能覆盖升级） */
    @Synchronized
    fun builtIn(ctx: Context): Pair<PrivateKey, X509Certificate> {
        val d = dir(ctx)
        val keyF = File(d, "builtin.key")
        val cerF = File(d, "builtin.cer")
        if (keyF.exists() && cerF.exists()) {
            try {
                val k = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyF.readBytes()))
                val c = CertificateFactory.getInstance("X.509")
                    .generateCertificate(cerF.inputStream()) as X509Certificate
                return k to c
            } catch (_: Throwable) {
                // 文件坏了就重造一把
            }
        }
        val g = KeyPairGenerator.getInstance("RSA")
        g.initialize(2048)
        val kp = g.generateKeyPair()
        val cert = SelfCert.make(kp, "LuoGen File Manager built-in")
        try {
            keyF.writeBytes(kp.private.encoded)
            cerF.writeBytes(cert.encoded)
        } catch (_: Throwable) {
        }
        return kp.private to cert
    }

    /** 随机密钥：每次现造一把，签出来的包和任何已有安装都不共用签名 */
    fun fresh(cn: String): Pair<PrivateKey, X509Certificate> {
        val g = KeyPairGenerator.getInstance("RSA")
        g.initialize(2048)
        val kp = g.generateKeyPair()
        return kp.private to SelfCert.make(kp, cn)
    }
}
