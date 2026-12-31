package com.luogen.filehub.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Environment
import java.io.File

/**
 * 其它应用在外部存储里的目录（Android/data、Android/obb、Android/media）。
 *
 * 这些不是 /data/data 私有目录，拿到「所有文件访问」后普通文件管理器可以读。
 * 这里只把缓存标成可清：账号、聊天、数据库、OBB 游戏数据一律只展示、不默认删除。
 */
data class AppStorageEntry(
    val path: String,
    val name: String,
    val size: Long,
    val isDir: Boolean,
    val kind: String,
    val safeCache: Boolean
)

object AppStorage {
    private val cacheDirNames = setOf("cache", "code_cache")

    fun allFilesAccess(): Boolean = try {
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else true
    } catch (_: Throwable) { false }

    private fun roots(pkg: String): List<Pair<File, String>> {
        val base = Environment.getExternalStorageDirectory()
        return listOf(
            File(base, "Android/data/$pkg") to "data",
            File(base, "Android/obb/$pkg") to "obb",
            File(base, "Android/media/$pkg") to "media"
        )
    }

    private fun cacheDirs(pkg: String): List<File> =
        roots(pkg).filter { it.second == "data" }.flatMap { (root, _) ->
            cacheDirNames.map { File(root, it) }.filter { it.isDirectory }
        }

    fun cacheSize(pkg: String): Long = cacheDirs(pkg).sumOf { f ->
        try { FileOps.sizeOf(f) } catch (_: Throwable) { 0L }
    }

    private fun appLabel(ctx: Context, pkg: String): String = try {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Throwable) { pkg }

    /** 应用外部目录里的条目。缓存目录展开到文件级，账号/聊天/游戏数据只列目录级。 */
    fun entries(ctx: Context, pkg: String): List<AppStorageEntry> {
        if (!allFilesAccess()) return emptyList()
        val label = appLabel(ctx, pkg)
        val out = ArrayList<AppStorageEntry>()
        for ((root, rootKind) in roots(pkg)) {
            if (!root.isDirectory) continue
            val children = try { root.listFiles() } catch (_: Throwable) { null } ?: continue
            for (f in children) {
                if (f.name.startsWith(".")) continue
                val len = try { FileOps.sizeOf(f) } catch (_: Throwable) { 0L }
                if (rootKind == "data" && f.name in cacheDirNames) {
                    val leaves = try { f.listFiles() } catch (_: Throwable) { null }.orEmpty()
                    if (leaves.isEmpty()) {
                        if (len > 0) out.add(AppStorageEntry(f.absolutePath, "缓存目录", len, true, "缓存", true))
                    } else {
                        leaves.take(120).forEach { leaf ->
                            val childLen = try { FileOps.sizeOf(leaf) } catch (_: Throwable) { 0L }
                            if (childLen > 0) out.add(AppStorageEntry(
                                leaf.absolutePath,
                                if (f.name == "code_cache") "代码缓存 · ${leaf.name}" else leaf.name,
                                childLen, leaf.isDirectory, "缓存", true
                            ))
                        }
                    }
                } else if (rootKind == "data") {
                    out.add(AppStorageEntry(
                        f.absolutePath, f.name, len, f.isDirectory,
                        when (f.name) {
                            "files" -> "应用文件"
                            "databases" -> "数据库（账号/聊天）"
                            "shared_prefs" -> "设置/登录信息"
                            "no_backup" -> "备份数据"
                            "app_webview" -> "网页数据（含网站登录）"
                            "lib" -> "运行库"
                            else -> "应用数据"
                        }, false
                    ))
                    // files 下面再展开一层，方便看出到底是聊天图片、语音还是普通文件
                    if (f.name == "files" && f.isDirectory) {
                        f.listFiles()?.take(60)?.forEach { sub ->
                            val subLen = try { FileOps.sizeOf(sub) } catch (_: Throwable) { 0L }
                            if (subLen > 0) out.add(AppStorageEntry(
                                sub.absolutePath, sub.name, subLen, sub.isDirectory,
                                "文件 · ${if (sub.isDirectory) "目录" else "文件"}", false
                            ))
                        }
                    }
                } else if (rootKind == "obb") {
                    out.add(AppStorageEntry(f.absolutePath, "$label · ${f.name}", len, f.isDirectory, "OBB/游戏数据（不建议删）", false))
                } else {
                    out.add(AppStorageEntry(f.absolutePath, f.name, len, f.isDirectory, "媒体数据", false))
                }
            }
        }
        return out.sortedWith(compareByDescending<AppStorageEntry> { it.safeCache }.thenByDescending { it.size })
    }

    /** 只清 cache / code_cache 的内容，保留目录本身；绝不动 files/databases/shared_prefs。 */
    fun cleanCache(pkg: String): Pair<Long, Int> {
        if (!allFilesAccess()) return 0L to 0
        var freed = 0L
        var count = 0
        for (dir in cacheDirs(pkg)) {
            val before = try { FileOps.sizeOf(dir) } catch (_: Throwable) { 0L }
            val kids = try { dir.listFiles() } catch (_: Throwable) { null } ?: continue
            var all = true
            for (k in kids) {
                if (FileOps.deleteRecursive(k)) count++ else all = false
            }
            if (all) freed += before
        }
        return freed to count
    }
}
