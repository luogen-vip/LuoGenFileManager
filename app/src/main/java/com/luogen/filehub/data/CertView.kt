package com.luogen.filehub.data

import android.content.Context
import java.io.File
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/** 证书：.cer/.crt/.pem/.der 直接解析；.pfx/.p12 当 PKCS12 钥匙库读。 */
object CertView {

    val EXT = setOf("cer", "crt", "pem", "der", "pfx", "p12", "p7b", "p7c", "spc")

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXT

    fun page(ctx: Context, f: File): String? {
        val certs = ArrayList<X509Certificate>()
        val ext = f.name.substringAfterLast('.', "").lowercase()
        try {
            if (ext == "pfx" || ext == "p12") {
                val ks = KeyStore.getInstance("PKCS12")
                f.inputStream().use { ks.load(it, CharArray(0)) }
                for (alias in ks.aliases()) {
                    val c = try { ks.getCertificate(alias) } catch (_: Throwable) { null }
                    if (c is X509Certificate) certs.add(c)
                }
            } else {
                val cf = CertificateFactory.getInstance("X.509")
                f.inputStream().use { ins ->
                    cf.generateCertificates(ins).forEach { if (it is X509Certificate) certs.add(it) }
                }
            }
        } catch (_: Throwable) {
            return null
        }
        if (certs.isEmpty()) return null
        val sb = StringBuilder()
        sb.append(MailView.htmlHead(f.name))
        sb.append("<h1>").append(MailView.esc(f.name)).append("</h1>")
        sb.append("<div class=\"k\">证书 · 共 ").append(certs.size).append(" 张</div>")
        certs.take(8).forEachIndexed { i, c ->
            sb.append("<div class=\"k\">证书 ").append(i + 1).append("</div><table>")
            fun row(k: String, v: String) {
                sb.append("<tr><td>").append(MailView.esc(k)).append("</td><td>").append(MailView.esc(v)).append("</td></tr>")
            }
            row("主题", c.subjectX500Principal.name)
            row("颁发者", c.issuerX500Principal.name)
            row("序列号", c.serialNumber.toString(16))
            row("生效时间", c.notBefore.toString())
            row("到期时间", c.notAfter.toString())
            row("签名算法", c.sigAlgName)
            row("公钥算法", c.publicKey.algorithm + " " + keyBits(c))
            row("版本", "v" + c.version)
            row("SHA-1", fingerprint(c, "SHA-1"))
            row("SHA-256", fingerprint(c, "SHA-256"))
            try {
                val san = c.subjectAlternativeNames
                if (!san.isNullOrEmpty()) {
                    row("备用名称", san.joinToString("; ") { it.joinToString("=") })
                }
            } catch (_: Throwable) {
            }
            val now = java.util.Date()
            val expired = try { c.notAfter.before(now) } catch (_: Throwable) { false }
            val notYet = try { c.notBefore.after(now) } catch (_: Throwable) { false }
            row("状态", when {
                expired -> "已过期"
                notYet -> "尚未生效"
                else -> "有效期内"
            })
            sb.append("</table>")
        }
        sb.append("<div class=\"note\" style=\"color:#6d7a8c;font-size:12px;margin-top:14px;line-height:1.6\">")
        sb.append("公钥指纹与链校验需要完整证书链，这里展示的是证书自身的字段。")
        sb.append("</div></body></html>")
        val out = File(File(ctx.cacheDir, "certview").apply { mkdirs() }, f.name.hashCode().toString() + ".html")
        out.writeText(sb.toString())
        return out.absolutePath
    }

    private fun fingerprint(c: X509Certificate, alg: String): String = try {
        java.security.MessageDigest.getInstance(alg).digest(c.encoded).joinToString(":") { "%02X".format(it) }
    } catch (_: Throwable) { "" }

    private fun keyBits(c: X509Certificate): String = try {
        val k = c.publicKey
        if (k is java.security.interfaces.RSAPublicKey) k.modulus.bitLength().toString() + " 位"
        else if (k is java.security.interfaces.ECPublicKey) k.params.order.bitLength().toString() + " 位"
        else ""
    } catch (_: Throwable) {
        ""
    }
}
