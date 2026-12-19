package com.luogen.filehub.data

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import androidx.core.content.FileProvider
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
        // flags=0 时 signingInfo/signatures 都不会填充，分包签名比对会变成死代码。
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
        else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val pi = pm.getPackageArchiveInfo(path, flags)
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
            n == "base-master.apk" || n == "base_master.apk" -> 98
            n.startsWith("base") && !n.contains("config") &&
                ABI_NAMES.none { n.contains(it.replace('-', '_')) || n.contains(it) } &&
                DENSITY_NAMES.keys.none { n.contains(it) } &&
                !Regex("^base[-_](b\\+)?[a-z]{2,3}([-_][A-Za-z]{2,4})?\\.apk$").matches(n) -> 90
            n.contains("assets") || n.startsWith("java") -> 20
            !n.contains("config") && !n.contains("split") && !n.contains("instant") -> 60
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
        val label: String = "",
        val instant: Boolean = false,
        /** 清单里真实声明的 split 名；空表示它是可独立安装的基础包 */
        val declaredSplit: String = "",
        /** 基础包声明了必须一起装的 split 类型（如 base__density） */
        val requiredSplitTypes: String = ""
    ) {
        val displayName: String get() = if (isBase) "${entryName.substringAfterLast('/')}（基础包）" else split.ifEmpty { entryName.substringAfterLast('/') }
    }

    data class Plan(
        val container: File,
        val kind: String,
        val packageName: String,
        val versionName: String,
        val versionCode: Long,
        val minSdk: Int,
        val targetSdk: Int,
        val compileSdk: Int,
        val label: String,
        val iconApk: File?,
        val items: List<Item>,
        val selected: List<Item>,
        val obbs: List<Obb>,
        val abis: List<String>,
        val languages: List<String>,
        val warnings: List<String>,
        val blockedReason: String?,
        val workDir: File
    ) {
        val size: Long get() = items.sumOf { it.size }
    }

    /** 同一容器短时间反复进入安装页时直接复用解析结果，避免再解包一遍又转圈 */
    private val planCache = LinkedHashMap<String, Plan>(8, 0.75f, true)
    private val inspectLocks = HashMap<String, Any>()
    private fun lockFor(path: String): Any = synchronized(inspectLocks) {
        inspectLocks.getOrPut(path) { Any() }
    }

    fun inspect(ctx: Context, path: String): Result<Plan> = runCatching {
        val container = File(path)
        // 同一容器的详情页和安装页可能同时解包：workDir 重建会互相删文件；
        // 按路径串行化，另一个入口复用 planCache。
        synchronized(lockFor(path)) {
        val cachedKey = "$path|${container.length()}|${container.lastModified()}"
        synchronized(planCache) {
            val cached = planCache[cachedKey]
            if (cached != null) {
                // workDir 在 cacheDir，系统/清理工具随时可能清掉。文件没了还复用 Plan，
                // 安装时只会一遍遍报「基础包读不到」，退出重进也还是同一个缓存。
                val alive = cached.workDir.isDirectory &&
                    cached.items.any { it.isBase && it.file.isFile }
                if (alive) return@runCatching cached
                planCache.remove(cachedKey)
                try { cached.workDir.deleteRecursively() } catch (_: Throwable) {}
            }
        }
        if (!container.isFile || container.length() <= 0L) throw IllegalMessage("文件不存在或大小为 0")
        if (!isContainer(path)) throw IllegalMessage("这不是 XAPK / APKS / APKM 容器")
        val ext = container.name.substringAfterLast('.', "").lowercase()
        val workRoot = cacheRoot(ctx, "work")
        // split-work 是完整解包副本，单个可达 GB 级；不清理会越积越多。
        cleanOld(workRoot)
        val workDir = File(workRoot, sha256("${path}|${container.lastModified()}|${container.length()}".toByteArray()).take(24)).apply {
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
            if (entries.size > 3000) throw IllegalMessage("容器里条目太多（${entries.size} 个），不像是正常的 XAPK/APKS/APKM")
            obbs = entries.filter { !it.isDirectory && (it.name.lowercase().endsWith(".obb") || it.name.lowercase().contains("/android/obb/")) }
                .map { Obb(it.name, it.name.substringAfterLast('/'), if (it.size > 0) it.size else 0L) }
            val apks = entries.filter { !it.isDirectory && it.name.lowercase().endsWith(".apk") && it.size > 0 }
            if (apks.isEmpty()) throw IllegalMessage("容器里没有找到任何 .apk，可能不是安装包，或者文件不完整")
            if (apks.size > 600) throw IllegalMessage("容器里有 ${apks.size} 个 APK，数量异常，已停止以免误装")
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
            val ai = pi?.applicationInfo
            val peek = ManifestPeek.read(file)
            if ((pi == null || ai == null) && peek == null) {
                // instant 分包本来就不参与普通安装，解析不了也不要吓用户；只统计正常分包
                if (!entryName.lowercase().contains("instant")) bad++
                continue
            }
            val splitNames = if (pi != null && Build.VERSION.SDK_INT >= 26) pi.splitNames else null
            val reflectedSplit = try {
                if (pi != null && Build.VERSION.SDK_INT < 26) {
                    android.content.pm.ApplicationInfo::class.java.getField("splitName").get(ai) as? String
                } else null
            } catch (_: Throwable) { null }
            val manifestSplit = peek?.split.orEmpty()
            val split = splitNames?.firstOrNull().orEmpty()
                .ifEmpty { reflectedSplit.orEmpty() }
                .ifEmpty { manifestSplit }
                .ifEmpty { entryName.substringAfterLast('/').substringBeforeLast('.') }
            val hasSplit = !splitNames.isNullOrEmpty() || !reflectedSplit.isNullOrBlank() || manifestSplit.isNotBlank()
            val vc = if (pi != null) {
                if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else {
                    @Suppress("DEPRECATION") pi.versionCode.toLong()
                }
            } else peek?.versionCode ?: 0L
            var label = ""
            try { if (ai != null) label = pm.getApplicationLabel(ai).toString() } catch (_: Throwable) {}
            if (label.isBlank()) label = peek?.label.orEmpty()
            val sig = if (pi != null) signatureOf(pi) else ""
            val abis = abisIn(file)
            val n = normalizeSplit(split)
            val abi = abiOf(n, abis)
            val density = densityOf(n)
            val language = languageOf(n)
            val isBase = if (manifestSplit.isNotBlank()) false else
                isBaseName(n, hasSplit = hasSplit, entryName = entryName)
            val pkgName = pi?.packageName ?: peek?.packageName.orEmpty()
            if (pkgName.isBlank()) { bad++; continue }
            val instant = entryName.lowercase().contains("instant") ||
                split.lowercase().contains("instant") ||
                entryName.substringAfterLast('/').lowercase().startsWith("instant")
            parsed.add(
                Item(
                    file = file, entryName = entryName, split = split,
                    packageName = pkgName, versionName = (pi?.versionName ?: peek?.versionName).orEmpty(),
                    versionCode = vc, minSdk = if (ai != null) minSdkOf(ai) else (peek?.minSdk ?: 0),
                    signature = sig, abis = abis, density = density, language = language,
                    isBase = isBase, selected = false, reason = "",
                    group = when {
                        isBase -> null
                        abi != null -> "abi"
                        density != null -> "density"
                        language != null -> "language"
                        else -> null
                    },
                    variant = abi ?: density?.toString() ?: language,
                    size = file.length(), label = label, instant = instant,
                    declaredSplit = manifestSplit.trim(),
                    requiredSplitTypes = peek?.requiredSplitTypes.orEmpty().trim()
                )
            )
        }
        if (parsed.isEmpty()) throw IllegalMessage("容器里的 APK 都解析不了，可能已损坏、被加密，或不是给 Android 用的安装包")
        // 普通安装不装 instant 分包：instant-base-master 是即时应用的基础包，
        // 和 base.apk 一起塞进同一个 session 会冲突，SAI 也会把它排除。
        val instantCount = parsed.count { it.instant }
        val normal = parsed.filterNot { it.instant }.toMutableList()
        if (normal.isEmpty()) throw IllegalMessage("这个容器只有 instant 分包，没有可正常安装的基础包")
        var base = chooseBase(normal)
            ?: throw IllegalMessage("容器里找不到可独立安装的基础包：所有 APK 都声明了 split，或缺少有效清单；请重新下载完整的 XAPK / APKS / APKM")
        // 容器里只有 1 个普通 APK、其余都是 instant 时，不能一刀切拒绝：
        // instant 分包本来就不参与普通安装，只要基础包没有声明必需分包，单独装它就是完整的。
        val onlyBaseRequired = if (normal.size == 1 && apkEntries.size > 1) {
            ManifestPeek.read(base.file)?.requiredSplitTypes.orEmpty()
        } else ""
        if (onlyBaseRequired.isNotBlank()) {
            throw IllegalMessage("容器里只有 1 个可正常安装的基础包，但它声明了必需分包（$onlyBaseRequired），单独装会缺分包")
        }
        val baseIndex = normal.indexOfFirst { it.file.absolutePath == base.file.absolutePath }
        if (baseIndex >= 0 && (!base.isBase || base.split.isNotBlank())) {
            // 基础包在安装会话里的 split 名必须为空；文件名 base.apk 反推出来的 "base" 不是合法 split。
            base = base.copy(isBase = true, group = null, split = "", variant = null)
            normal[baseIndex] = base
        }
        val pkg = base.packageName
        val vc = base.versionCode
        val diffPkg = normal.firstOrNull { it.packageName != pkg }
        if (diffPkg != null) throw IllegalMessage("容器里有多个不同包名的应用（$pkg / ${diffPkg.packageName}），不能当成一个安装包装")
        val diffVer = normal.firstOrNull { it.versionCode > 0 && vc > 0 && it.versionCode != vc }
        if (diffVer != null) throw IllegalMessage("容器里的 APK 版本号不一致（$vc / ${diffVer.versionCode}），不是同一套分包")
        val sig = base.signature
        if (sig.isNotEmpty()) {
            val diffSig = normal.firstOrNull { it.signature.isNotEmpty() && it.signature != sig }
            if (diffSig != null) throw IllegalMessage("容器里的 APK 签名不一致，系统会拒绝安装（可能混入了改包或不同来源的分包）")
        }
        val minSdk = normal.maxOf { it.minSdk }
        val warnings = ArrayList<String>()
        if (bad > 0) warnings.add("有 $bad 个 APK 解析失败，已跳过（可能不完整或不是有效 APK）")
        if (instantCount > 0) warnings.add("已跳过 $instantCount 个 instant 即时应用分包，普通安装不使用它们")
        if (minSdk > Build.VERSION.SDK_INT) warnings.add("这个包要求最低 Android $minSdk（API），本机是 Android ${Build.VERSION.SDK_INT}，系统会拒绝安装")
        if (obbs.isNotEmpty()) warnings.add("检测到 ${obbs.size} 个 OBB 数据包，安装时会复制到 Android/obb/$pkg/")
        val basePeek = ManifestPeek.read(base.file)
        val baseArchive = archiveInfo(pm, base.file.absolutePath)
        val compileSdk = if (Build.VERSION.SDK_INT >= 31 && baseArchive?.applicationInfo != null) {
            try { baseArchive.applicationInfo!!.compileSdkVersion } catch (_: Throwable) { 0 }
        } else 0
        val allAbis = normal.flatMap { it.abis }.toSortedSet().toList()
        val splitLangs = normal.mapNotNull { it.language }
            .map { it.replace('_', '-') }
            .filter { it.isNotBlank() }
        val allLangs = (AppLocale.read(base.file) + splitLangs).toSortedSet().toList()
        val selected0 = recommend(ctx, normal, base)
        val blocked = if (minSdk > Build.VERSION.SDK_INT)
            "最低要求 Android $minSdk，本机 Android ${Build.VERSION.SDK_INT}，无法安装" else null
        val built = Plan(
            container = container, kind = ext.uppercase(), packageName = pkg,
            versionName = base.versionName, versionCode = vc, minSdk = minSdk,
            targetSdk = basePeek?.targetSdk ?: 0, compileSdk = compileSdk,
            label = base.label.ifEmpty { container.name },
            iconApk = base.file, items = normal, selected = selected0.first,
            obbs = obbs, abis = allAbis, languages = allLangs,
            warnings = warnings + selected0.second, blockedReason = blocked,
            workDir = workDir
        )
        synchronized(planCache) {
            planCache[cachedKey] = built
            while (planCache.size > 8) {
                val eldest = planCache.entries.iterator().next()
                planCache.remove(eldest.key)
                try { eldest.value.workDir.deleteRecursively() } catch (_: Throwable) {}
            }
        }
        built
        }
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

    private fun looksLikeConfigEntry(entryName: String): Boolean {
        val n = entryName.lowercase().substringAfterLast('/')
        return n.contains("config") || n.contains("split") || n.contains("instant")
    }

    /** 不能只按文件名找基础包：XAPK 的基础包可能叫 app-release.apk、应用名.apk。 */
    private fun chooseBase(items: List<Item>): Item? {
        if (items.size == 1) return items.first()
        items.filter { it.isBase }.maxByOrNull { it.size }?.let { return it }
        fun rank(it: Item): Int {
            var score = 0
            if (moduleOf(it) == "base") score += 100
            if (it.requiredSplitTypes.isNotBlank()) score += 40
            if (it.declaredSplit.isBlank()) score += 20
            val n = it.entryName.lowercase().substringAfterLast('/')
            if (n.startsWith("base")) score += 20
            if (n.contains("assets") || n.startsWith("java")) score -= 60
            return score
        }
        val strict = items.filter {
            val n = it.entryName.lowercase().substringAfterLast('/')
            !it.instant && it.group == null && it.declaredSplit.isBlank() &&
                !looksLikeConfigEntry(it.entryName) &&
                !n.contains("assets") && !n.startsWith("java")
        }
        strict.maxWithOrNull(compareBy<Item> { rank(it) }.thenBy { it.size })?.let { return it }
        // 清单读不出 split 名时，仍然优先选不像分包、体积最大的那个，不能直接报“找不到 base.apk”。
        val loose = items.filter {
            val n = it.entryName.lowercase().substringAfterLast('/')
            !it.instant && it.declaredSplit.isBlank() && !looksLikeConfigEntry(it.entryName) &&
                !n.contains("assets") && !n.startsWith("java")
        }
        return loose.maxWithOrNull(compareBy<Item> { rank(it) }.thenBy { it.size })
    }

    private fun moduleOf(it: Item): String {
        val n = it.entryName.substringAfterLast('/').substringBeforeLast('.').lowercase()
        val prefix = n.substringBefore('-').substringBefore('_')
        return if (prefix.isBlank() || prefix == "config" || prefix == "split") "base" else prefix
    }

    private fun recommend(ctx: Context, items: List<Item>, base: Item): Pair<List<Item>, List<String>> {
        val warnings = ArrayList<String>()
        val chosen = LinkedHashSet<String>()
        chosen.add(base.file.absolutePath)
        // 按模块分别选 ABI / 密度：一个 APKS 里可能有 base、assets、java 多个模块，
        // 每个模块的 requiredSplitTypes 都要求各自的密度分包；只选一个全局密度会报
        // INSTALL_FAILED_MISSING_SPLIT: Missing split for base__density。
        items.filter { it.group == "abi" && it.packageName == base.packageName }
            .groupBy { moduleOf(it) }
            .forEach { (module, list) ->
                val supported = Build.SUPPORTED_ABIS.toList()
                val baseAbis = if (module == "base") base.abis else emptySet()
                val baseHit = if (baseAbis.isNotEmpty()) {
                    list.filter { it.variant in baseAbis || it.abis.any { a -> a in baseAbis } }
                        .minByOrNull { a -> baseAbis.indexOfFirst { s -> s == a.variant || a.abis.contains(s) }.let { if (it < 0) 99 else it } }
                } else null
                val hit = baseHit ?: list.filter { it.abis.any { a -> a in supported } || it.variant in supported }
                    .minByOrNull { a -> supported.indexOfFirst { s -> s == a.variant || a.abis.contains(s) }.let { if (it < 0) 99 else it } }
                if (hit != null) chosen.add(hit.file.absolutePath)
            }
        val density = items.filter { it.group == "density" }
        if (density.isNotEmpty()) {
            val dev = deviceDensity(ctx)
            density.groupBy { moduleOf(it) }.forEach { (_, list) ->
                val fixed = list.filter { it.density == 0 }
                val best = if (fixed.isNotEmpty()) fixed.first()
                else list.minByOrNull { kotlin.math.abs((it.density ?: 0) - dev) }
                if (best != null) chosen.add(best.file.absolutePath)
            }
        }
        val lang = items.filter { it.group == "language" }
        if (lang.isNotEmpty()) {
            lang.groupBy { moduleOf(it) }.forEach { (_, list) ->
                val hit = list.filter { languageMatches(it.variant ?: "", ctx) }
                    .minByOrNull { it.variant?.length ?: 99 }
                if (hit != null) chosen.add(hit.file.absolutePath)
            }
        }
        items.filter { it.group == null && !it.isBase }.forEach { chosen.add(it.file.absolutePath) }
        val selected = items.filter { chosen.contains(it.file.absolutePath) }
            .sortedWith(compareByDescending<Item> { it.isBase }.thenByDescending { it.size })
        val reasons = items.filter { !chosen.contains(it.file.absolutePath) }.mapNotNull { it.skipReason(ctx) }
        // 179 个失败如果一条一条弹，界面会被提示淹没；同类原因合并成一行，并标数量。
        val mergedReasons = reasons.groupingBy { it }.eachCount().map { (r, n) ->
            if (n > 1) "$r（$n 个）" else r
        }
        return selected to (warnings + mergedReasons)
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
            picked.filter { it.group == g }
                .groupBy { moduleOf(it) }
                .forEach { (_, inGroup) ->
                    if (inGroup.isNotEmpty()) {
                        // names 里同时包含旧选中项和新点的项。优先选“本次新点、原本没选中”的那个，
                        // 否则 first() 永远拿到旧项，用户点 ABI/密度复选框像没反应。
                        val newly = inGroup.firstOrNull { item ->
                            !plan.selected.any { old -> old.file.absolutePath == item.file.absolutePath }
                        }
                        chosen.add((newly ?: inGroup.first()).file.absolutePath)
                    }
                }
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
            ?: return "必须包含可独立安装的基础包"
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            return "需要「安装未知应用」权限。请在系统设置里允许罗根文件管家安装应用后再试"
        }
        val obbErr = copyObbs(ctx, plan)
        if (obbErr != null) return obbErr
        val usable = selected.filter { it.file.isFile && it.file.canRead() && it.file.length() > 0L }
        if (usable.none { it.isBase }) return "基础包读不到或为空，无法安装"
        // 不能只看“选了几个包”：base + 一个无关分包也会绕过检查。
        // 按基础包清单里 requiredSplitTypes 真正必需的类型逐项校验，缺哪类就明确说出来。
        val required = base.requiredSplitTypes.lowercase()
        val missing = buildList {
            if (required.contains("abi") && usable.none { it.group == "abi" }) add("CPU 架构（ABI）")
            if (required.contains("density") && usable.none { it.group == "density" }) add("屏幕密度（density）")
            if (required.contains("language") && usable.none { it.group == "language" }) add("语言（language）")
        }
        if (missing.isNotEmpty()) {
            return "缺少系统必需的分包：${missing.joinToString("、")}。请把这些分包一起勾选，否则系统会报 INSTALL_FAILED_MISSING_SPLIT"
        }
        if (usable.size == 1 && plan.items.size > 1) {
            return "只选了基础包，但容器里还有分包；至少要把本机需要的 ABI/密度分包一起选中，否则系统会报缺分包"
        }
        // 只有 base 一个 APK 时，直接交给系统安装器最稳：不用建 session，
        // 系统确认页一定会弹出来。SAI 也是单包走标准安装、多包才走 session。
        if (usable.size == 1) {
            val onePeek = ManifestPeek.read(usable.first().file)
            if (onePeek?.requiredSplitTypes?.isNotBlank() == true) {
                return "这个基础包需要配套分包（${onePeek.requiredSplitTypes}），单独安装会被系统判为缺分包"
            }
            val one = usable.first()
            try {
                val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", one.file)
                val i = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
                    data = uri
                    putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
                    putExtra(Intent.EXTRA_INSTALLER_PACKAGE_NAME, ctx.packageName)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ctx.startActivity(i)
                return null
            } catch (_: Throwable) {
                // FileProvider 被个别 ROM 拦截时，退回 PackageInstaller session，不直接判失败
            }
        }
        return SessionInstaller.installSplits(
            ctx,
            usable.map { it.file },
            plan.packageName,
            plan.label,
            usable.map { it.split }
        )
    }
}
