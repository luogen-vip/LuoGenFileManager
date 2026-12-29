package com.luogen.filehub.data

import android.content.Context
import java.io.File
import java.io.RandomAccessFile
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
        val signSchemes: List<String>,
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

    /**
     * 对外入口：先按用户选择的完整方案出包；如果系统解析器不认这个版本（而原包它能认），
     * 就自动降级重试——去掉改应用名 / 去掉引用改名 / 去掉版本号改动——尽量保证「能装」。
     * 全部失败时把诊断信息写成一个 txt 放在产物目录，用户直接发过来就能定位。
     */
    fun run(
        ctx: Context,
        src: File,
        outDir: File,
        opts: Options,
        onStep: (String) -> Unit
    ): Outcome {
        val ladder = ArrayList<Pair<Options, String>>()
        ladder.add(opts to "")
        val simpleRefs = opts.copy(newLabel = null, renameRefs = false)
        if (simpleRefs != opts) ladder.add(simpleRefs to "系统不认带新应用名/权限改名的版本，已退回「只改包名和版本」")
        val pkgOnly = opts.copy(newLabel = null, renameRefs = false, newVersionName = null, newVersionCode = null)
        if (pkgOnly != simpleRefs) ladder.add(pkgOnly to "系统不认改版本号的版本，已退回「只改包名」")

        var lastError: Throwable? = null
        for ((i, step) in ladder.withIndex()) {
            val (o, note) = step
            try {
                if (i > 0) onStep("系统解析不了，换一种改法重试（${i + 1}/${ladder.size}）…")
                val out = runOnce(ctx, src, outDir, o, onStep)
                return if (note.isEmpty()) out else out.copy(warnings = out.warnings + note)
            } catch (t: Throwable) {
                lastError = t
                val msg = t.message ?: ""
                // 只有「我们改坏了清单」这一类才值得降级重试；源包本身有问题就直接抛
                if (!msg.contains("系统解析不了") && !msg.contains("清单结构")) break
            }
        }
        val t = lastError ?: IllegalStateException("改包失败")
        val diag = try { writeDiag(ctx, src, outDir, opts, t) } catch (_: Throwable) { null }
        throw IllegalStateException(
            (t.message ?: t.javaClass.simpleName) +
                if (diag != null) "\n诊断信息已保存：${diag.name}（在产物所在文件夹里），把这个文件和这个 APK 一起发我，就能定位" else ""
        )
    }

    /** 失败诊断：源码包信息 + 我们改写后的清单，方便对方离线复现 */
    private fun writeDiag(
        ctx: Context,
        src: File,
        outDir: File,
        opts: Options,
        err: Throwable
    ): File? {
        outDir.mkdirs()
        val base = src.name.substringBeforeLast('.').ifEmpty { "apk" }
        val f = File(outDir, "改包诊断-$base.txt")
        val sb = StringBuilder()
        sb.appendLine("罗根文件管家 改包诊断")
        sb.appendLine("时间: " + java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date()))
        sb.appendLine("源包: " + src.absolutePath + " (" + src.length() + " 字节)")
        sb.appendLine("选项: " + opts)
        sb.appendLine("错误: " + (err.message ?: err.javaClass.name))
        try {
            val old = readEntry(src, "AndroidManifest.xml")
            if (old != null) {
                sb.appendLine("原清单: " + old.size + " 字节")
                val res = AxmlRewrite.rewrite(
                    old,
                    AxmlRewrite.Request(opts.newPackage, opts.newVersionName, opts.newVersionCode, opts.newLabel, opts.renameRefs),
                    debug = true
                )
                if (res != null) {
                    val xml = File(outDir, "改包诊断-$base-新清单.xml")
                    xml.writeBytes(res.bytes)
                    sb.appendLine("新清单: " + res.bytes.size + " 字节，已存为 " + xml.name)
                    sb.appendLine("自检: " + (AxmlRewrite.selfCheck(res.bytes) ?: "OK"))
                    sb.appendLine("警告: " + res.warnings)
                } else {
                    sb.appendLine("改清单直接失败（清单格式不常见或已被加固）")
                }
            }
        } catch (t: Throwable) {
            sb.appendLine("诊断时又出错: " + t)
        }
        sb.appendLine("设备: Android " + android.os.Build.VERSION.SDK_INT + " / " + android.os.Build.MODEL)
        f.writeText(sb.toString())
        return f
    }

    private fun runOnce(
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
        // AXML 的字符串池是 UTF-16LE，直接在里面找这些关键字，比解全表便宜也够用
        val manifestUtf16 = String(res.bytes, Charsets.UTF_16LE)
        if (manifestUtf16.contains("sharedUserId")) {
            warnings.add("原包声明了 sharedUserId，改包后可能和原版冲突装不上")
        }
        if (manifestUtf16.contains("isSplitRequired") || manifestUtf16.contains("splits.required")) {
            warnings.add("原包是分包应用且强制要分包，只改主包可能装不上")
        }

        val work = File(outDir, ".repack-${System.currentTimeMillis()}.apk")

        onStep(if (opts.randomKey) "生成随机签名密钥…" else "读取签名密钥…")
        val (key, cert) = if (opts.randomKey) {
            try {
                ApkSignKey.fresh(opts.newLabel ?: res.oldPackage)
            } catch (t: Throwable) {
                throw IllegalStateException("随机签名密钥生成失败：${t.message ?: t.javaClass.simpleName}")
            }
        } else {
            try {
                ApkSignKey.builtIn(ctx)
            } catch (t: Throwable) {
                throw IllegalStateException("内置签名密钥读取失败：${t.message ?: t.javaClass.simpleName}")
            }
        }

        // v1 必须在重铺之前算：它要对每个条目的内容做摘要（清单换成新的）
        val v1Files = if (opts.v1) {
            onStep("算 v1 签名（逐条目摘要）…")
            ApkSignV1.sign(src, mapOf("AndroidManifest.xml" to res.bytes), key, cert)
        } else emptyMap()

        // 清单结构自检：把改完的清单当外来文件重读一遍，有问题立刻说出原因
        AxmlRewrite.selfCheck(res.bytes)?.let {
            throw IllegalStateException("改完的清单结构不对（$it），已放弃这次输出")
        }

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

        // 签名自检：v1 三件套是否真的写进包里、v2 签名块是否真的插在中央目录前。
        // 之前只有 v2 时这里查不出来，装到国产 ROM 上直接「解析包时出现问题」。
        val schemes = ArrayList<String>()
        if (opts.v1 && hasV1Files(work)) schemes.add("v1")
        if (hasV2Block(work)) schemes.add("v2")
        if (opts.v1 && !schemes.contains("v1")) throw IllegalStateException("v1 签名没写进包里，放弃这次输出")
        if (!schemes.contains("v2")) throw IllegalStateException("v2 签名块没写进包里，放弃这次输出")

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

        // 最后一道闸：让系统解析器去读这个新包，它读不了就是改坏了，宁可报错也不交出去
        val pmInfo = try {
            ctx.packageManager.getPackageArchiveInfo(out.absolutePath, 0)
        } catch (t: Throwable) {
            null
        }
        if (pmInfo == null) {
            // 对照实验：系统解析不了「我们改的包」时，先看它能不能解析「原包」。
            // 原包也解析不了，说明是这个包本身的特殊形态，不该算我们的错，照常出包并提示。
            val pmOld = try { ctx.packageManager.getPackageArchiveInfo(src.absolutePath, 0) } catch (t: Throwable) { null }
            if (pmOld == null) {
                warnings.add("系统解析器读不出这个包（原包同样读不出），已按原样生成，装不上的话把这个 APK 发我")
            } else {
                throw IllegalStateException(
                    "改完的包系统解析不了，但原包能解析——是我们改清单改坏了。" +
                        "清单结构自检已通过，说明这个包的清单形态特殊，请把这一个 APK 发我，我针对它修"
                )
            }
        } else if (opts.newPackage != null && pmInfo.packageName != opts.newPackage) {
            throw IllegalStateException("改完的包名是 ${pmInfo.packageName}，不是 ${opts.newPackage}")
        }

        return Outcome(
            file = out,
            packageName = info.packageName,
            versionName = info.versionName,
            versionCode = info.versionCode,
            label = opts.newLabel ?: info.label,
            certFingerprint = SelfCert.fingerprint(cert),
            signSchemes = schemes,
            warnings = warnings
        )
    }

    /** zip 里有没有 META-INF 的 v1 三件套 */
    private fun hasV1Files(apk: File): Boolean = try {
        ZipFile(apk).use { z ->
            z.getEntry("META-INF/MANIFEST.MF") != null &&
                z.getEntry("META-INF/CERT.SF") != null &&
                z.getEntry("META-INF/CERT.RSA") != null
        }
    } catch (_: Throwable) {
        false
    }

    /**
     * 中央目录前面那段是不是 v2 签名块：块尾固定是 [u64 size][magic "APK Sig Block 42"]，
     * 也就是 cdOff-24..cdOff-16 是 size、cdOff-16..cdOff 是 magic。
     * 上一版这里取错了偏移（读了 cdOff-24 处的 size 而不是 cdOff-16 处的 magic），
     * 于是「v2 没写进包里」这个提示在签名完全正常时也会弹出来。
     */
    internal fun hasV2Block(apk: File): Boolean = try {
        RandomAccessFile(apk, "r").use { raf ->
            val cdOff = eocdOf(raf) ?: return false
            if (cdOff < 24) return false
            raf.seek(cdOff - 24)
            val b = ByteArray(24)
            raf.readFully(b)
            String(b, 8, 16, Charsets.US_ASCII) == "APK Sig Block 42"
        }
    } catch (_: Throwable) {
        false
    }

    /** 找 EOCD，返回中央目录偏移；找不到返回 null */
    private fun eocdOf(raf: RandomAccessFile): Long? {
        val len = raf.length()
        val tailLen = minOf(len, 65557L).toInt()
        if (tailLen < 22) return null
        raf.seek(len - tailLen)
        val buf = ByteArray(tailLen)
        raf.readFully(buf)
        var i = tailLen - 22
        while (i >= 0) {
            if (buf[i] == 0x50.toByte() && buf[i + 1] == 0x4b.toByte() &&
                buf[i + 2] == 0x05.toByte() && buf[i + 3] == 0x06.toByte()
            ) {
                return (buf[i + 16].toLong() and 0xff) or
                    ((buf[i + 17].toLong() and 0xff) shl 8) or
                    ((buf[i + 18].toLong() and 0xff) shl 16) or
                    ((buf[i + 19].toLong() and 0xff) shl 24)
            }
            i--
        }
        return null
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
