package com.luogen.filehub.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipFile
import com.luogen.filehub.model.toSizeText

/**
 * XAPK / APKS / APKM 这类「容器里装着一个或多个 APK」的安装包。
 *
 * 和普通 .apk 分开处理：普通 .apk 仍然交给系统安装器；只有容器才走这里。
 * 这里只做真实解包、真实读包信息、真实筛选、真实多 APK 会话安装，不做任何模拟。
 */
object SplitApk {
    val CONTAINER_EXT = setOf("xapk", "apks", "apkm")
    private val ABI_NAMES = listOf(
        "arm64-v8a", "armeabi-v7a", "armeabi", "x86_64", "x86", "mips", "mips64", "riscv64"
    )
    private val DENSITY_NAMES = mapOf(
        "ldpi" to 120, "mdpi" to 160, "tvdpi" to 213, "hdpi" to 240,
        "xhdpi" to 320, "xxhdpi" to 480, "xxxhdpi" to 640,
        "nodpi" to 0, "anydpi" to 0
    )

    fun isContainer(path: String): Boolean =
        File(path).name.substringAfterLast('.', "").lowercase() in CONTAINER_EXT

    private fun sha256(bytes: ByteArray): String = try {
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    } catch (_: Throwable) { "" }

    private fun safeName(s: String): String = s.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)

    private fun cacheRoot(ctx: Context, kind: String): File =
        File(ctx.cacheDir, "split-$kind").apply { try { mkdirs() } catch (_: Throwable) {} }

    private fun cleanOld(root: File) {
        try {
            val now = System.currentTimeMillis()
            root.listFiles()?.forEach { if (now - it.lastModified() > 2L * 24 * 3600 * 1000) it.deleteRecursively() }
        } catch (_: Throwable) {}
    }

    data class QuickMeta(
        val label: String = "",
        val packageName: String = "",
        val versionName: String = "",
        val versionCode: Long = 0L,
        val minSdk: Int = 0,
        val baseApk: File? = null
    )

    /** 列表页只抽一个 base APK 读包名/图标，绝不为了一行列表把整个 XAPK 解压一遍 */
    fun quickMeta(ctx: Context, path: String): QuickMeta {
        return try {
            val f = File(path)
            if (!f.isFile || f.length() <= 0L) QuickMeta()
            else if (!isContainer(path)) metaOfApk(ctx, path)
            else {
                val base = baseApkForMeta(ctx, f)
                if (base == null) QuickMeta() else metaOfApk(ctx, base.absolutePath)
            }
        } catch (_: Throwable) { QuickMeta() }
    }

    private fun metaOfApk(ctx: Context, path: String): QuickMeta {
        val pm = ctx.packageManager
        val pi = archiveInfo(pm, path) ?: return QuickMeta()
        val ai = pi.applicationInfo
        var label = ""
        if (ai != null) {
            try { label = pm.getApplicationLabel(ai).toString() } catch (_: Throwable) {}
        }
        val vc = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else {
            @Suppress("DEPRECATION") pi.versionCode.toLong()
        }
        return QuickMeta(label, pi.packageName, pi.versionName ?: "", vc, minSdkOf(ai), File(path))
    }

    private fun archiveInfo(pm: PackageManager, path: String): PackageInfo? = try {
        val pi = pm.getPackageArchiveInfo(path, 0)
        pi?.applicationInfo?.let {
            it.sourceDir = path
            it.publicSourceDir = path
        }
        pi
    } catch (_: Throwable) { null }

    private fun minSdkOf(ai: ApplicationInfo?): Int = try {
        if (ai != null && Build.VERSION.SDK_INT >= 24) ai.minSdkVersion else 0
    } catch (_: Throwable) { 0 }

    /** 选一个最像 base 的 APK 抽出来；只解一个条目，所以列表刷新不会卡 */
    fun baseApkForMeta(ctx: Context, container: File): File? {
        val stamp = container.lastModified().toString() + "-" + container.length()
        val root = cacheRoot(ctx, "meta")
        cleanOld(root)
        val dir = File(root, sha256("${container.absolutePath}|$stamp".toByteArray()).take(24)).apply { mkdirs() }
        val cached = File(dir, "base.apk")
        if (cached.isFile && cached.length() > 0) return cached
        return try {
            ZipFile(container).use { z ->
                val apks = z.entries().toList().filter {
                    !it.isDirectory && it.name.lowercase().endsWith(".apk") && it.size > 0
                }
                if (apks.isEmpty()) return null
                val best = apks.maxByOrNull { scoreBase(it.name) } ?: return null
                val tmp = File(dir, "base.tmp")
                z.getInputStream(best).use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                if (tmp.length() <= 0L) { tmp.delete(); return null }
                if (cached.exists()) cached.delete()
                if (!tmp.renameTo(cached)) { tmp.copyTo(cached, overwrite = true); tmp.delete() }
                cached
            }
        } catch (_: Throwable) { null }
    }

    private fun scoreBase(name: String): Int {
        val n = name.lowercase().substringAfterLast('/')
        return when {
            n == "base.apk" -> 100
            n.startsWith("base-master") -> 95
            n.startsWith("base") && !n.contains("config") -> 90
            !n.contains("config") && !n.contains("split") -> 60
            else -> 10
        }
    }

    data class Obb(val entry: String, val name: String, val size: Long)

    data class Item(
        val file: File,
        val entryName: String,
        val split: String,
        val packageName: String,
        val versionName: String,
        val versionCode: Long,
        val minSdk: Int,
        val signature: String,
        val abis: Set<String>,
        val density: Int?,
        val language: String?,
        val isBase: Boolean,
        val selected: Boolean,
        val reason: String,
        val group: String? = null,
        val variant: String? = null,
        val size: Long = 0L,
        val label: String = ""
    ) {
        val displayName: String get() = if (isBase) "base.apk（基础包）" else split.ifEmpty { entryName.substringAfterLast('/') }
    }

    data class Plan(
        val container: File,
        val kind: String,
        val packageName: String,
        val versionName: String,
        val versionCode: Long,
        val minSdk: Int,
        val label: String,
        val iconApk: File?,
        val items: List<Item>,
        val selected: List<Item>,
        val obbs: List<Obb>,
        val warnings: List<String>,
        val blockedReason: String?,
        val workDir: File
    ) {
        val size: Long get() = items.sumOf { it.size }
    }

    fun inspect(ctx: Context, path: String): Result<Plan> = runCatching {
        val container = File(path)
        if (!container.isFile || container.length() <= 0L) throw IllegalMessage("文件不存在或大小为 0")
        if (!isContainer(path)) throw IllegalMessage("这不是 XAPK / APKS / APKM 容器")
        val ext = container.name.substringAfterLast('.', "").lowercase()
        val workDir = File(cacheRoot(ctx, "work"), sha256("${path}|${container.lastModified()}|${container.length()}".toByteArray()).take(24)).apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }
        val zip = try { ZipFile(container) } catch (_: Throwable) {
            throw IllegalMessage("不是有效的 ZIP 容器，文件可能损坏、没下载完整，或者只是把别的文件改了后缀")
        }
        val apkEntries: List<Pair<String, File>>
        var obbs: List<Obb> = emptyList()
        try {
            val entries = zip.entries().toList()
            if (entries.size > 600) throw IllegalMessage("容器里条目太多（${entries.size} 个），不像是正常的 XAPK/APKS/APKM")
            obbs = entries.filter { !it.isDirectory && (it.name.lowercase().endsWith(".obb") || it.name.lowercase().contains("/android/obb/")) }
                .map { Obb(it.name, it.name.substringAfterLast('/'), if (it.size > 0) it.size else 0L) }
            val apks = entries.filter { !it.isDirectory && it.name.lowercase().endsWith(".apk") && it.size > 0 }
            if (apks.isEmpty()) throw IllegalMessage("容器里没有找到任何 .apk，可能不是安装包，或者文件不完整")
            if (apks.size > 200) throw IllegalMessage("容器里有 ${apks.size} 个 APK，数量异常，已停止以免误装")
            var total = 0L
            apkEntries = apks.mapIndexed { i, e ->
                if (total > 6L * 1024 * 1024 * 1024) throw IllegalMessage("解包后超过 6GB，空间或包体异常，已停止")
                total += e.size.coerceAtLeast(0L)
                val out = File(workDir, "%03d_%s".format(i, safeName(e.name.substringAfterLast('/'))))
                out.parentFile?.mkdirs()
                zip.getInputStream(e).use { input -> FileOutputStream(out).use { input.copyTo(it) } }
                if (out.length() <= 0L) throw IllegalMessage("解包 ${e.name} 失败，文件可能不完整")
                e.name to out
            }
        } finally {
            try { zip.close() } catch (_: Throwable) {}
        }

        val pm = ctx.packageManager
        val parsed = ArrayList<Item>()
        var bad = 0
        for ((entryName, file) in apkEntries) {
            val pi = archiveInfo(pm, file.absolutePath)
            if (pi == null || pi.applicationInfo == null) { bad++; continue }
            val ai = pi.applicationInfo!!
            val splitNames = if (Build.VERSION.SDK_INT >= 26) pi.splitNames else null
            val reflectedSplit = try {
                if (Build.VERSION.SDK_INT < 26) {
                    android.content.pm.ApplicationInfo::class.java.getField("splitName").get(ai) as? String
                } else null
            } catch (_: Throwable) { null }
            val hasSplit = !splitNames.isNullOrEmpty() || !reflectedSplit.isNullOrBlank()
            val split = splitNames?.firstOrNull().orEmpty()
                .ifEmpty { reflectedSplit.orEmpty() }
                .ifEmpty { entryName.substringAfterLast('/').substringBeforeLast('.') }
            val vc = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else {
                @Suppress("DEPRECATION") pi.versionCode.toLong()
            }
            var label = ""
            try { label = pm.getApplicationLabel(ai).toString() } catch (_: Throwable) {}
            val sig = signatureOf(pi)
            val abis = abisIn(file)
            val n = normalizeSplit(split)
            val abi = abiOf(n, abis)
            val density = densityOf(n)
            val language = languageOf(n)
            parsed.add(
                Item(
                    file = file, entryName = entryName, split = split,
                    packageName = pi.packageName, versionName = pi.versionName ?: "",
                    versionCode = vc, minSdk = minSdkOf(ai), signature = sig,
                    abis = abis, density = density, language = language,
                    isBase = isBaseName(n, hasSplit = hasSplit, entryName = entryName), selected = false, reason = "",
                    group = when {
                        isBaseName(n, hasSplit = hasSplit, entryName = entryName) ||
                            (!n.contains("config") && !n.contains("split") &&
                                !entryName.lowercase().contains("config") &&
                                !entryName.lowercase().contains("split")) -> null
                        abi != null -> "abi"
                        density != null -> "density"
                        language != null -> "language"
                        else -> null
                    },
                    variant = abi ?: density?.toString() ?: language,
                    size = file.length(), label = label
                )
            )
        }
        if (parsed.isEmpty()) throw IllegalMessage("容器里的 APK 都解析不了，可能已损坏、被加密，或不是给 Android 用的安装包")
        var base = parsed.filter { it.isBase }.maxByOrNull { it.size }
            ?: parsed.filter {
                it.group == null &&
                    !it.entryName.lowercase().contains("config") &&
                    !it.entryName.lowercase().contains("split")
            }.maxByOrNull { it.size }
            ?: throw IllegalMessage("容器里找不到基础包 base.apk，缺少它无法安装")
        if (!base.isBase) {
            // 少数 XAPK 只有一个 app-release.apk 这类名字，没有 split 信息；
            // 它能解析、包名/版本完整，就把它当基础包，不能因此拒绝整个安装包。
            val idx = parsed.indexOfFirst { it.file.absolutePath == base.file.absolutePath }
            if (idx >= 0) {
                base = base.copy(isBase = true, group = null)
                parsed[idx] = base
            }
        }
        val pkg = base.packageName
        val vc = base.versionCode
        val diffPkg = parsed.firstOrNull { it.packageName != pkg }
        if (diffPkg != null) throw IllegalMessage("容器里有多个不同包名的应用（$pkg / ${diffPkg.packageName}），不能当成一个安装包装")
        val diffVer = parsed.firstOrNull { it.versionCode != vc }
        if (diffVer != null) throw IllegalMessage("容器里的 APK 版本号不一致（$vc / ${diffVer.versionCode}），不是同一套分包")
        val sig = base.signature
        if (sig.isNotEmpty()) {
            val diffSig = parsed.firstOrNull { it.signature.isNotEmpty() && it.signature != sig }
            if (diffSig != null) throw IllegalMessage("容器里的 APK 签名不一致，系统会拒绝安装（可能混入了改包或不同来源的分包）")
        }
        val minSdk = parsed.maxOf { it.minSdk }
        val warnings = ArrayList<String>()
        if (bad > 0) warnings.add("有 $bad 个 APK 解析失败，已跳过（可能不完整或不是有效 APK）")
        if (minSdk > Build.VERSION.SDK_INT) warnings.add("这个包要求最低 Android $minSdk（API），本机是 Android ${Build.VERSION.SDK_INT}，系统会拒绝安装")
        if (obbs.isNotEmpty()) warnings.add("检测到 ${obbs.size} 个 OBB 数据包，安装时会复制到 Android/obb/$pkg/")
        val selected0 = recommend(ctx, parsed, base)
        val blocked = if (minSdk > Build.VERSION.SDK_INT)
            "最低要求 Android $minSdk，本机 Android ${Build.VERSION.SDK_INT}，无法安装" else null
        Plan(
            container = container, kind = ext.uppercase(), packageName = pkg,
            versionName = base.versionName, versionCode = vc, minSdk = minSdk,
            label = base.label.ifEmpty { container.name },
            iconApk = base.file, items = parsed, selected = selected0.first,
            obbs = obbs, warnings = warnings + selected0.second, blockedReason = blocked,
            workDir = workDir
        )
    }

    private class IllegalMessage(message: String) : Exception(message)


    private fun normalizeSplit(s: String): String =
        s.lowercase().removePrefix("split_").removePrefix("config.").trim()

    private fun isBaseName(n: String, hasSplit: Boolean, entryName: String): Boolean {
        // 注意：不少 APKS 的 config 分包在 getPackageArchiveInfo 里拿不到 splitNames，
        // 以前 hasSplit=false 就把所有 APK 都当 base，最后只装一个分包，装完必闪退。
        // 这里同时看 split 名和 ZIP 条目名，只有真正的 base 才算基础包。
        if (n == "base" || n == "base-master") return true
        if (hasSplit) return false
        if (n.contains("config") || n.contains("split")) return false
        val e = entryName.lowercase().substringAfterLast('/')
        // APKS 常见的 base-master.apk / base.apk 才是基础包。
        // 不能把 base-arm64_v8a.apk / base-xxhdpi.apk 当成 base：
        // 它们其实是 config 分包，误判成 base 后 ABI 分包不会被选中，装完会闪退。
        return e == "base.apk" || e == "base-master.apk" || e == "base_master.apk"
    }

    private fun signatureOf(pi: PackageInfo): String = try {
        val certs = if (Build.VERSION.SDK_INT >= 28) {
            pi.signingInfo?.apkContentsSigners ?: pi.signingInfo?.signingCertificateHistory
        } else {
            @Suppress("DEPRECATION") pi.signatures
        }
        certs?.map { sha256(it.toByteArray()) }?.sorted()?.joinToString("|") ?: ""
    } catch (_: Throwable) { "" }

    private fun abisIn(file: File): Set<String> = try {
        ZipFile(file).use { z ->
            z.entries().asSequence()
                .mapNotNull { e ->
                    val p = e.name.replace('\\', '/')
                    if (p.startsWith("lib/") && p.contains("/")) p.removePrefix("lib/").substringBefore('/') else null
                }
                .filter { it.isNotBlank() }
                .toSet()
        }
    } catch (_: Throwable) { emptySet() }

    private fun abiOf(n: String, abis: Set<String>): String? {
        val hit = ABI_NAMES.firstOrNull { n.contains(it.replace('-', '_')) || n.contains(it) }
        if (hit != null) return hit
        return abis.firstOrNull { it in ABI_NAMES }
    }

    private fun densityOf(n: String): Int? {
        val num = Regex("(\\d{2,4})dpi").find(n)?.groupValues?.getOrNull(1)?.toIntOrNull()
        if (num != null) return num
        // base-xxhdpi / split_config.xxhdpi / config.xxhdpi 都要认；
        // 只按 "_" 判断会漏掉 APKS 里常见的 base-xxhdpi.apk，导致把密度包当成普通分包全装进去。
        val t = n.replace('-', '_')
        DENSITY_NAMES.forEach { (k, v) ->
            if (t == k || t.endsWith(".$k") || t.contains("_$k")) return v
        }
        return null
    }

    private fun languageOf(n: String): String? {
        if (n.isBlank()) return null
        val t = n.removePrefix("config.").replace('-', '_').removePrefix("base_")
        if (t in ABI_NAMES || t in DENSITY_NAMES) return null
        if (Regex("^(b\\+)?[a-z]{2,3}(_[A-Za-z]{2,4})?(\\+.*)?$").matches(t)) return t
        return null
    }

    private fun deviceDensity(ctx: Context): Int = try { ctx.resources.displayMetrics.densityDpi } catch (_: Throwable) { 480 }

    private fun languageMatches(l: String, ctx: Context): Boolean {
        val low = l.lowercase().removePrefix("b+")
        val langs = try {
            val set = HashSet<String>()
            set.add(Locale.getDefault().toString().lowercase())
            set.add(Locale.getDefault().language.lowercase())
            try {
                val ll = ctx.resources.configuration.locales
                for (i in 0 until ll.size()) set.add(ll.get(i).toString().lowercase())
            } catch (_: Throwable) {}
            set
        } catch (_: Throwable) { setOf(Locale.getDefault().toString().lowercase()) }
        return langs.any { it == low || it.startsWith("$low" + "_") || low.startsWith(it + "_") || it == low.substringBefore('_') }
    }

    private fun recommend(ctx: Context, items: List<Item>, base: Item): Pair<List<Item>, List<String>> {
        val warnings = ArrayList<String>()
        val chosen = LinkedHashSet<String>()
        chosen.add(base.file.absolutePath)
        val abi = items.filter { it.group == "abi" && it.packageName == base.packageName }
        val density = items.filter { it.group == "density" }
        val lang = items.filter { it.group == "language" }
        if (abi.isNotEmpty()) {
            val supported = Build.SUPPORTED_ABIS.toList()
            val hit = abi.filter { it.abis.any { a -> a in supported } || it.variant in supported }
                .minByOrNull { a -> supported.indexOfFirst { s -> s == a.variant || a.abis.contains(s) }.let { if (it < 0) 99 else it } }
            if (hit != null) chosen.add(hit.file.absolutePath)
            else warnings.add("没有匹配本机 CPU 架构（${supported.joinToString("/")}）的分包，安装后可能闪退")
        }
        if (density.isNotEmpty()) {
            val dev = deviceDensity(ctx)
            val fixed = density.filter { it.density == 0 }
            if (fixed.isNotEmpty()) chosen.add(fixed.first().file.absolutePath)
            else {
                val best = density.minByOrNull { kotlin.math.abs((it.density ?: 0) - dev) }
                if (best != null) chosen.add(best.file.absolutePath)
            }
        }
        if (lang.isNotEmpty()) {
            val hit = lang.filter { languageMatches(it.variant ?: "", ctx) }
                .minByOrNull { it.variant?.length ?: 99 }
            if (hit != null) chosen.add(hit.file.absolutePath)
            else warnings.add("没有匹配本机语言的分包，会使用基础包里的默认语言资源")
        }
        items.filter { it.group == null && !it.isBase }.forEach { chosen.add(it.file.absolutePath) }
        val selected = items.filter { chosen.contains(it.file.absolutePath) }
            .sortedWith(compareByDescending<Item> { it.isBase }.thenByDescending { it.size })
        val reasons = items.filter { !chosen.contains(it.file.absolutePath) }.mapNotNull { it.skipReason(ctx) }
        return selected to (warnings + reasons)
    }

    private fun Item.skipReason(ctx: Context): String? = when (group) {
        "abi" -> "CPU 架构 ${variant ?: "未知"} 与本机不匹配"
        "density" -> "屏幕密度 ${variant ?: "未知"}dpi 与本机 ${deviceDensity(ctx)}dpi 不匹配"
        "language" -> "语言 ${variant ?: "未知"} 不是本机语言"
        else -> null
    }

    fun reselect(ctx: Context, plan: Plan, names: Set<String>): Plan {
        val base = plan.items.firstOrNull { it.isBase } ?: plan.items.maxByOrNull { it.size } ?: return plan
        val chosen = LinkedHashSet<String>()
        chosen.add(base.file.absolutePath)
        val picked = plan.items.filter { names.contains(it.file.absolutePath) || names.contains(it.entryName) }
        for (g in listOf("abi", "density", "language")) {
            val inGroup = picked.filter { it.group == g }
            if (inGroup.isNotEmpty()) chosen.add(inGroup.first().file.absolutePath)
        }
        picked.filter { it.group == null && !it.isBase }.forEach { chosen.add(it.file.absolutePath) }
        val selected = plan.items.filter { chosen.contains(it.file.absolutePath) }
            .sortedWith(compareByDescending<Item> { it.isBase }.thenByDescending { it.size })
        val warnings = plan.warnings.filterNot { it.startsWith("没有匹配") || it.contains("不匹配") }
        return plan.copy(selected = selected, warnings = warnings)
    }

    /** 把 OBB 放到 Android/obb/<包名>/。返回错误文本，成功返回 null */
    private fun copyObbs(ctx: Context, plan: Plan): String? {
        if (plan.obbs.isEmpty()) return null
        if (!AppStorage.allFilesAccess()) {
            return "需要「所有文件访问」权限才能把 OBB 数据放到 Android/obb/${plan.packageName}/，请先授权再装"
        }
        val base = Environment.getExternalStorageDirectory()
        val destDir = File(base, "Android/obb/${plan.packageName}")
        try {
            if (!destDir.exists() && !destDir.mkdirs()) return "无法创建 OBB 目录：${destDir.absolutePath}"
            val need = plan.obbs.sumOf { it.size }
            val free = try { StatFs(destDir.absolutePath).availableBytes } catch (_: Throwable) { 0L }
            if (free > 0 && free < need) return "手机剩余空间不足：OBB 需要 ${need.toSizeText()}，只剩 ${free.toSizeText()}"
            ZipFile(plan.container).use { z ->
                for (obb in plan.obbs) {
                    val entry = z.getEntry(obb.entry) ?: continue
                    val out = File(destDir, safeObbName(obb.name))
                    val tmp = File(destDir, out.name + ".part")
                    z.getInputStream(entry).use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                    if (tmp.length() <= 0L) { tmp.delete(); return "OBB ${obb.name} 解包为空，文件可能不完整" }
                    if (out.exists()) out.delete()
                    if (!tmp.renameTo(out)) { tmp.copyTo(out, overwrite = true); tmp.delete() }
                }
            }
        } catch (t: Throwable) {
            return "写入 OBB 失败：${t.message ?: "未知原因"}（可能被系统或厂商文件管理拦截）"
        }
        return null
    }

    private fun safeObbName(name: String): String {
        val n = name.substringAfterLast('/').ifBlank { "main.obb" }
        return n.replace(Regex("[\\\\/:*?\"<>|]"), "_")
    }

    /** 真正创建系统安装会话。返回 null 表示已经交给系统；否则返回错误文本 */
    fun install(ctx: Context, plan: Plan, selected: List<Item>): String? {
        if (plan.blockedReason != null) return plan.blockedReason
        if (selected.isEmpty()) return "没有选中任何分包"
        val base = selected.firstOrNull { it.isBase }
            ?: return "必须包含基础包 base.apk"
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            return "需要「安装未知应用」权限。请在系统设置里允许罗根文件管家安装应用后再试"
        }
        val obbErr = copyObbs(ctx, plan)
        if (obbErr != null) return obbErr
        return SessionInstaller.installSplits(ctx, selected.map { it.file }, plan.packageName, plan.label)
    }
}
