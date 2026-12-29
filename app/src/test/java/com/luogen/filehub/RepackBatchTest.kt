package com.luogen.filehub

import com.luogen.filehub.data.ApkSignV1
import com.luogen.filehub.data.ApkSignV2
import com.luogen.filehub.data.ApkZip
import com.luogen.filehub.data.AxmlRewrite
import com.luogen.filehub.data.ManifestPeek
import com.luogen.filehub.data.SelfCert
import org.junit.Test
import java.io.File
import java.security.KeyPairGenerator
import java.util.zip.ZipFile

/**
 * 批量改包回归：把 REPACK_DIR 里每个 APK 都走一遍「改清单 → v1 签名 → 重铺 zip → v2 签名」，
 * 输出到 REPACK_OUT，方便再用 aapt2 / apksigner 做独立复核。
 * 目的：不同来源的包（不同 manifest 结构）都能出包，而不是只有自己那一个能过。
 */
class RepackBatchTest {

    @Test
    fun rewriteAll() {
        val dirPath = System.getenv("REPACK_DIR") ?: ""
        if (dirPath.isBlank()) { println("BATCH SKIP: 没有 REPACK_DIR"); return }
        val dir = File(dirPath)
        if (!dir.isDirectory) { println("BATCH SKIP: $dirPath 不是目录"); return }
        val outDir = File(System.getenv("REPACK_OUT") ?: File(dir, "out").path).apply { mkdirs() }

        val g = KeyPairGenerator.getInstance("RSA")
        g.initialize(2048)
        val kp = g.generateKeyPair()
        val cert = SelfCert.make(kp, "LuoGen Batch Test")

        val apks = dir.listFiles { f -> f.isFile && f.name.endsWith(".apk", true) }?.sortedBy { it.length() }.orEmpty()
        for (f in apks) {
            val tag = f.nameWithoutExtension
            val t0 = System.currentTimeMillis()
            try {
                val manifest = ZipFile(f).use { z -> z.getInputStream(z.getEntry("AndroidManifest.xml")).readBytes() }
                val old = ManifestPeek.read(f)
                val newPkg = "com.luogen.batch." + tag.lowercase().replace(Regex("[^a-z0-9]"), "")
                val r = AxmlRewrite.rewrite(
                    manifest,
                    AxmlRewrite.Request(
                        newPackage = newPkg,
                        newVersionName = "9.9.9",
                        newVersionCode = 999L,
                        newLabel = "批量测试 $tag",
                        renamePackageRefs = true
                    )
                )
                if (r == null) { println("BATCH $tag FAIL rewrite=null old=${old?.packageName}"); continue }
                val bad = AxmlRewrite.selfCheck(r.bytes)
                if (bad != null) { println("BATCH $tag FAIL selfcheck=$bad"); continue }
                File(outDir, "$tag.xml").writeBytes(r.bytes)

                val v1 = ApkSignV1.sign(f, mapOf("AndroidManifest.xml" to r.bytes), kp.private, cert)
                val apk = File(outDir, "$tag-repack.apk")
                if (apk.exists()) apk.delete()
                ApkZip.rebuild(f, apk, mapOf("AndroidManifest.xml" to r.bytes), { ApkZip.isSignatureFile(it) }, v1)
                ApkSignV2.sign(apk, kp.private, cert)
                val info = ManifestPeek.read(apk)
                val ms = System.currentTimeMillis() - t0
                val ok = info?.packageName == newPkg && info.versionName == "9.9.9"
                println(
                    "BATCH $tag ${if (ok) "OK" else "FAIL readback"} pkg=${info?.packageName} ver=${info?.versionName} " +
                        "label=${info?.label} v2=${com.luogen.filehub.data.ApkRepack.hasV2Block(apk)} ${ms}ms warn=${r.warnings}"
                )
            } catch (t: Throwable) {
                println("BATCH $tag THROW ${t.javaClass.simpleName}: ${t.message}")
            }
        }
    }
}
