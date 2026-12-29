package com.luogen.filehub.data

import android.content.Context
import java.io.File
import java.util.zip.ZipFile

/**
 * APK 改包 / 共存：换包名、改版本名与版本号、改应用名、重新签名。
 *
 * 流程：读清单 → 定点改清单（AxmlRewrite）→ 按原样重铺 zip 并丢掉旧签名（ApkZip）
 *      → v2 重新签名（ApkSignV2）→ 回读校验。原包一个字都不动，新包另存。
 */
object ApkRepack {

    data class Options(
        val newPackage: String? = null,
        val newVersionName: String? = null,
        val newVersionCode: Long? = null,
        val newLabel: String? = null,
        /** 把挂在旧包名下的 provider authorities / 自定义权限一起改名（共存必须，默认开） */
        val renameRefs: Boolean = true,
        /** true=每次随机新签名；false=用内置的固定密钥 */
        val randomKey: Boolean = false,
        /** 同时写 v1（JAR）签名。老安卓和部分国产 ROM 只认 v1，缺了会「解析包时出现问题」 */
        val v1: Boolean = true
    )

    data class Outcome(
        val file: File,
        val packageName: String,
        val versionName: String,
        val versionCode: Long,
        val label: String,
        val certFingerprint: String,
        val warnings: List<String>
    )

    fun isValidPackage(name: String): Boolean {
        if (name.length < 3 || name.length > 120) return false
        val parts = name.split('.')
        if (parts.size < 2) return false
        return parts.all { p ->
            p.isNotEmpty() && p[0].isLetter() && p.all { it.isLetterOrDigit() || it == '_' }
        }
    }

    /**
     * 给一个建议的新包名：旧包名后面挂一段随机后缀。
     *
     * 后缀用 8 位 a-z0-9（36^8 空间），并且避开已经装在机器上的包名、避开 current 本身，
     * 免得"随机"两个字点下去看着没反应（同毫秒算出来是同一个串）。
     */
    fun suggestPackage(
        oldPkg: String,
        current: String? = null,
        installed: (String) -> Boolean = { false }
    ): String {
        val base = oldPkg.ifBlank { "com.luogen.clone" }
        val alphabet = "abcdefghijklmnopqrstuvwxyz0123456789"
        val r = java.security.SecureRandom()
        while (true) {
            val sb = StringBuilder(10)
            repeat(8) { sb.append(alphabet[r.nextInt(alphabet.length)]) }
            val mine = "$base.x$sb"
            if (mine != current && !installed(mine)) return mine
        }
    }

    /** XAPK / APKS / APKM 这类容器：挑出里面的 base 主包 */
    fun baseApkEntry(container: File): String? {
        ZipFile(container).use { z ->
            val apks = z.entries().toList().filter { it.name.endsWith(".apk", true) && !it.isDirectory }
            if (apks.isEmpty()) return null
            return (apks.firstOrNull { it.name.contains("base", true) } ?: apks.maxByOrNull { it.size })?.name
        }
    }

    fun extractInner(container: File, entry: String, dst: File) {
        ZipFile(container).use { z ->
            val e = z.getEntry(entry) ?: throw IllegalStateException("容器里没有 $entry")
            z.getInputStream(e).use { input -> dst.outputStream().use { input.copyTo(it) } }
        }
    }

    fun run(
        ctx: Context,
        src: File,
        outDir: File,
        opts: Options,
        onStep: (String) -> Unit
    ): Outcome {
        if (!src.isFile || src.length() <= 0) throw IllegalStateException("源包不存在")
        outDir.mkdirs()

        val oldManifest = readEntry(src, "AndroidManifest.xml")
            ?: throw IllegalStateException("这个文件里没有 AndroidManifest.xml，不是有效的 APK")

        onStep("解析清单…")
        val res = AxmlRewrite.rewrite(
            oldManifest,
            AxmlRewrite.Request(
                newPackage = opts.newPackage,
                newVersionName = opts.newVersionName,
                newVersionCode = opts.newVersionCode,
                newLabel = opts.newLabel,
                renamePackageRefs = opts.renameRefs
            )
        ) ?: throw IllegalStateException(
            "清单解析失败：这个包用了不常见的清单格式（或者已被加固/加密），改不了"
        )
        val warnings = ArrayList<String>(res.warnings)

        val work = File(outDir, ".repack-${System.currentTimeMillis()}.apk")

        onStep(if (opts.randomKey) "生成随机签名密钥…" else "读取签名密钥…")
        val (key, cert) = if (opts.randomKey) {
            ApkSignKey.fresh(opts.newLabel ?: res.oldPackage)
        } else {
            ApkSignKey.builtIn(ctx)
        }

        // v1 必须在重铺之前算：它要对每个条目的内容做摘要（清单换成新的）
        val v1Files = if (opts.v1) {
            onStep("算 v1 签名（逐条目摘要）…")
            ApkSignV1.sign(src, mapOf("AndroidManifest.xml" to res.bytes), key, cert)
        } else emptyMap()

        onStep("重铺 zip（保留原压缩数据与对齐）…")
        ApkZip.rebuild(
            src = src,
            dst = work,
            replace = mapOf("AndroidManifest.xml" to res.bytes),
            drop = { ApkZip.isSignatureFile(it) },
            add = v1Files
        )

        onStep("写 v2 签名…")
        ApkSignV2.sign(work, key, cert)

        onStep("回读校验…")
        val info = ManifestPeek.read(work) ?: throw IllegalStateException("改完之后清单读不出来，放弃这次输出")
        if (opts.newPackage != null && info.packageName != opts.newPackage) {
            throw IllegalStateException("改完的包名是 ${info.packageName}，不是要的 ${opts.newPackage}")
        }
        // zip 结构自检：能完整列出条目才算成功
        val entryCount = try {
            ZipFile(work).use { it.entries().toList().size }
        } catch (t: Throwable) {
            throw IllegalStateException("生成出来的 zip 结构损坏：${t.message}")
        }
        if (entryCount < 3) throw IllegalStateException("生成出来的包条目太少，判定失败")

        val base = src.name.substringBeforeLast('.').ifEmpty { "clone" }
        val tail = opts.newPackage?.substringAfterLast('.') ?: ""
        var name = if (tail.isNotEmpty()) "$base-共存-$tail.apk" else "$base-共存.apk"
        var out = File(outDir, name)
        var n = 2
        while (out.exists()) {
            name = if (tail.isNotEmpty()) "$base-共存-$tail ($n).apk" else "$base-共存 ($n).apk"
            out = File(outDir, name)
            n++
        }
        if (!work.renameTo(out)) {
            work.copyTo(out, overwrite = true)
            work.delete()
        }

        return Outcome(
            file = out,
            packageName = info.packageName,
            versionName = info.versionName,
            versionCode = info.versionCode,
            label = opts.newLabel ?: info.label,
            certFingerprint = SelfCert.fingerprint(cert),
            warnings = warnings
        )
    }

    private fun readEntry(apk: File, name: String): ByteArray? = try {
        ZipFile(apk).use { z ->
            val e = z.getEntry(name) ?: return null
            if (e.size > 16L * 1024 * 1024) return null
            z.getInputStream(e).use { it.readBytes() }
        }
    } catch (_: Throwable) {
        null
    }
}
