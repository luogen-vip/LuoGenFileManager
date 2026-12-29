package com.luogen.filehub

import com.luogen.filehub.data.ApkSignV2
import com.luogen.filehub.data.ApkZip
import com.luogen.filehub.data.AxmlRewrite
import com.luogen.filehub.data.ManifestPeek
import com.luogen.filehub.data.SelfCert
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.KeyPairGenerator
import java.util.zip.ZipFile

/** 纯 JVM 验证改包引擎：真拿一个 APK 改包名 → 重新签名 → 回读。 */
class RepackJvmTest {

    @Test
    fun repackRealApk() {
        val srcPath = System.getenv("REPACK_SRC") ?: ""
        val src = File(srcPath)
        if (srcPath.isBlank() || !src.isFile) {
            println("SKIP: 用 -DREPACK_SRC=<apk 路径> 指定一个真实安装包再跑")
            return
        }
        val outDir = File(System.getenv("REPACK_OUT") ?: System.getProperty("java.io.tmpdir")).apply { mkdirs() }

        val old = ManifestPeek.read(src)
        println("OLD=$old")
        val manifest = ZipFile(src).use { z -> z.getInputStream(z.getEntry("AndroidManifest.xml")).readBytes() }

        val newPkg = "com.luogen.filehub.clone" + (System.currentTimeMillis() % 100000)
        val r = AxmlRewrite.rewrite(
            manifest,
            AxmlRewrite.Request(
                newPackage = newPkg,
                newVersionName = "9.9.9",
                newVersionCode = 999L,
                newLabel = "罗根克隆版",
                renamePackageRefs = true
            )
        )
        assertTrue("清单改写失败", r != null)
        println("WARN=${r!!.warnings} OLDPKG=${r.oldPackage} NEWLEN=${r.bytes.size}")

        val work = File(outDir, "jvm-out.apk")
        if (work.exists()) work.delete()
        ApkZip.rebuild(src, work, mapOf("AndroidManifest.xml" to r.bytes), { ApkZip.isSignatureFile(it) })

        val g = KeyPairGenerator.getInstance("RSA")
        g.initialize(2048)
        val kp = g.generateKeyPair()
        val cert = SelfCert.make(kp, "LuoGen Clone Test")
        println("CERT=${cert.subjectX500Principal} FP=${SelfCert.fingerprint(cert)}")
        ApkSignV2.sign(work, kp.private, cert)

        val info = ManifestPeek.read(work)
        println("NEW=$info")
        println("SIZE=${work.length()} ENTRIES=${ZipFile(work).use { it.entries().toList().size }}")
        assertTrue("包名没改成功", info?.packageName == newPkg)
        assertTrue("版本名没改成功", info?.versionName == "9.9.9")
        println("OUT=${work.absolutePath}")
    }
}
