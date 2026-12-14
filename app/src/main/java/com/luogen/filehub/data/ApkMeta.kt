package com.luogen.filehub.data

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.util.zip.ZipFile

/** APK / XAPK / APKS / APKM 详情用的元信息；所有字段都来自文件本身，不猜。 */
data class ApkMeta(
    val packageName: String = "",
    val label: String = "",
    val versionName: String = "",
    val versionCode: Long = 0L,
    val minSdk: Int = 0,
    val targetSdk: Int = 0,
    val compileSdk: Int = 0,
    val abis: List<String> = emptyList(),
    val languages: List<String> = emptyList(),
    val container: Boolean = false,
    val error: String = ""
) {
    fun rows(): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        if (error.isNotBlank()) { out.add("识别结果" to error); return out }
        if (label.isNotBlank()) out.add("应用名" to label)
        if (packageName.isNotBlank()) out.add("包名" to packageName)
        if (versionName.isNotBlank()) out.add("版本" to versionName)
        else if (versionCode > 0) out.add("版本号" to versionCode.toString())
        out.add("最低安装版本（minSdk）" to if (minSdk > 0) "API $minSdk" else "未声明")
        out.add("目标 Android 版本（targetSdk）" to if (targetSdk > 0) "API $targetSdk" else "未声明")
        out.add("编译 Android 版本（compileSdk）" to if (compileSdk > 0) "API $compileSdk" else "文件内不留存/无法读取")
        out.add("CPU 架构（ABI）" to if (abis.isEmpty()) "未发现原生库（纯 Java/Kotlin）" else abis.joinToString("、"))
        val langText = buildList {
            add("默认语言（未声明具体语言）")
            languages.forEach { add(ApkLocale.label(it)) }
        }.joinToString("、")
        out.add("语言资源" to langText)
        out.add("语言说明" to "仅统计 App 自身 string / plurals / string-array 资源；依赖库、网页/H5/Flutter 和游戏内动态文字不计入。未声明具体语言的 values 按默认语言显示，不推断成其他语言")
        return out
    }

    companion object {
        fun read(ctx: Context, path: String): ApkMeta {
            val f = File(path)
            if (!f.isFile) return ApkMeta(error = "文件不存在或无法读取")
            val ext = f.name.substringAfterLast('.', "").lowercase()
            if (ext in setOf("xapk", "apks", "apkm")) {
                val r = SplitApk.inspect(ctx, path)
                val p = r.getOrNull() ?: return ApkMeta(container = true, error = r.exceptionOrNull()?.message ?: "容器无法解析")
                return ApkMeta(
                    packageName = p.packageName, label = p.label, versionName = p.versionName,
                    versionCode = p.versionCode, minSdk = p.minSdk, targetSdk = p.targetSdk,
                    compileSdk = p.compileSdk, abis = p.abis, languages = p.languages,
                    container = true
                )
            }
            if (ext != "apk") return ApkMeta(error = "不是 APK/XAPK/APKS/APKM 文件")
            return readApk(ctx, f)
        }

        private fun readApk(ctx: Context, f: File): ApkMeta {
            val peek = ManifestPeek.read(f)
            val abis = abisIn(f)
            val languages = AppLocale.read(f)
            val pm = ctx.packageManager
            val pi = try { pm.getPackageArchiveInfo(f.absolutePath, PackageManager.GET_META_DATA) } catch (_: Throwable) { null }
            val ai = pi?.applicationInfo
            var compile = 0
            if (Build.VERSION.SDK_INT >= 31 && ai != null) {
                compile = try { ai.compileSdkVersion } catch (_: Throwable) { 0 }
            }
            val label = try { if (ai != null) pm.getApplicationLabel(ai).toString() else "" } catch (_: Throwable) { "" }
            return ApkMeta(
                packageName = pi?.packageName ?: peek?.packageName.orEmpty(),
                label = label.ifBlank { peek?.label.orEmpty() },
                versionName = pi?.versionName ?: peek?.versionName.orEmpty(),
                versionCode = if (Build.VERSION.SDK_INT >= 28 && pi != null) pi.longVersionCode else (peek?.versionCode ?: 0L),
                minSdk = if (ai != null) try { ai.minSdkVersion } catch (_: Throwable) { peek?.minSdk ?: 0 } else (peek?.minSdk ?: 0),
                targetSdk = if (ai != null) try { ai.targetSdkVersion } catch (_: Throwable) { peek?.targetSdk ?: 0 } else (peek?.targetSdk ?: 0),
                compileSdk = compile, abis = abis.sorted(), languages = languages.sorted()
            )
        }

        private fun abisIn(file: File): Set<String> = try {
            ZipFile(file).use { z ->
                z.entries().asSequence().mapNotNull { e ->
                    val p = e.name.replace('\\', '/')
                    if (p.startsWith("lib/") && p.contains("/")) p.removePrefix("lib/").substringBefore('/') else null
                }.filter { it.isNotBlank() }.toSet()
            }
        } catch (_: Throwable) { emptySet() }
    }
}
