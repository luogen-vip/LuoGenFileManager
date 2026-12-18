package com.luogen.filehub.data

import android.content.Context
import android.os.Environment
import com.luogen.filehub.model.FileItem
import org.json.JSONArray
import java.io.File

/**
 * 文件夹索引：MediaStore 只索引文件和媒体，**根本不收录文件夹**，
 * 所以全局搜索必须自己维护一份目录名单。
 *
 * 为了搜索够快，这里做了三件事：
 * 1. 索引落盘，下次启动直接读，不用重扫；
 * 2. 搜索只在内存里按名字过滤，不做任何磁盘遍历；
 * 3. 索引过期时后台线程悄悄重建（旧索引继续用），搜索不会卡住。
 */
object DirIndex {
    private const val TTL = 1000L * 60 * 3          // 全量重建最多 3 分钟一次（以前 8 秒就重建一次，白烧 CPU）
    private const val DISK_TTL = 1000L * 60 * 30      // 落盘索引最长用 30 分钟
    private const val MAX_DIRS = 30_000
    private const val MAX_DEPTH = 7
    private const val FILE_NAME = "dir_index.json"

    private var appCtx: Context? = null
    private var at = 0L
    private var cache: List<FileItem> = emptyList()
    private var loading = false
    private var diskTried = false
    private var lastProbe = 0L
    private val probeLock = Any()

    private fun fresh(): Boolean = cache.isNotEmpty() && System.currentTimeMillis() - at < TTL

    /** 进 App 时调一次：读磁盘索引，同时在后台刷新一遍 */
    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        if (!diskTried) {
            diskTried = true
            load()
        }
        refreshAsync()
    }

    fun invalidate() {
        at = 0L
        refreshAsync()
    }

    fun refreshAsync() {
        val ctx = appCtx
        if (loading) return
        if (ctx == null) return
        if (fresh()) return
        loading = true
        Thread {
            try {
                val l = build()
                if (l.isNotEmpty()) {
                    cache = l
                    at = System.currentTimeMillis()
                    save()
                }
            } catch (_: Throwable) {
            } finally {
                loading = false
            }
        }.apply { isDaemon = true }.start()
    }

    /** 按修改日期找文件夹：全局搜索日期时补上 MediaStore 不会收录的目录。 */
    fun findByDate(date: DateSearch.Query, limit: Int = 200): List<FileItem> {
        if (appCtx == null) return emptyList()
        if (cache.isEmpty()) {
            try {
                val l = build()
                if (l.isNotEmpty()) {
                    cache = l
                    at = System.currentTimeMillis()
                    save()
                }
            } catch (_: Throwable) {}
        } else if (!fresh()) {
            refreshAsync()
        }
        val out = ArrayList<FileItem>()
        for (d in cache) {
            if (date.matches(d.modified)) {
                out.add(d)
                if (out.size >= limit) break
            }
        }
        return out
    }

    fun find(ctx: Context?, key: String, limit: Int = 200): List<FileItem> {
        val k = key.trim()
        if (k.isEmpty()) return emptyList()
        if (appCtx == null && ctx != null) init(ctx)
        // 先探一下浅层目录：别的 App 刚建的文件夹几秒内就能搜到，开销只有几百次 stat
        probeAsync(null)
        // 第一次真的没有索引：同步建一次（之后就都是内存过滤）
        if (cache.isEmpty()) {
            try {
                val l = build()
                if (l.isNotEmpty()) {
                    cache = l
                    at = System.currentTimeMillis()
                    save()
                }
            } catch (_: Throwable) {}
        } else if (!fresh()) {
            refreshAsync()
        }
        val out = ArrayList<FileItem>()
        for (d in cache) {
            if (d.name.contains(k, true)) {
                out.add(d)
                if (out.size >= limit) break
            }
        }
        return out
    }

    /**
     * 浅层探活：只走根目录往下 3 层，把“别的 App 刚建的文件夹”并进来，
     * 顺便把已经被外面删掉的浅层目录剔掉。
     * 不阻塞搜索（后台线程），4 秒内不重复做。
     */
    fun probeAsync(ctx: Context?) {
        val c = appCtx ?: ctx?.applicationContext ?: return
        if (appCtx == null) appCtx = c
        if (cache.isEmpty()) return
        val now = System.currentTimeMillis()
        synchronized(probeLock) {
            if (now - lastProbe < 4_000L) return
            lastProbe = now
        }
        Thread {
            try {
                val root = try { Environment.getExternalStorageDirectory() } catch (_: Throwable) { null }
                    ?: return@Thread
                val rootPath = root.absolutePath
                val known = HashSet<String>(cache.size * 2)
                for (d in cache) known.add(d.path)
                val visited = HashSet<String>(256)
                val added = ArrayList<FileItem>(32)
                val deadline = System.currentTimeMillis() + 900L
                var seen = 0
                fun walk(dir: File, depth: Int) {
                    if (depth > 3 || seen > 2000 || System.currentTimeMillis() > deadline) return
                    val kids = try { dir.listFiles() } catch (_: Throwable) { null } ?: return
                    for (f in kids) {
                        if (++seen > 2000 || System.currentTimeMillis() > deadline) return
                        if (!f.isDirectory) continue
                        val nm = f.name
                        if (nm.startsWith(".")) continue
                        if (nm == "data" || nm == "obb") {
                            if (f.parentFile?.name == "Android") continue
                        }
                        val p = f.absolutePath
                        visited.add(p)
                        if (p !in known) {
                            known.add(p)
                            added.add(FileItem(path = p, name = nm, size = 0L, modified = f.lastModified(), isDir = true))
                        }
                        walk(f, depth + 1)
                    }
                }
                try { if (root.isDirectory) walk(root, 1) } catch (_: Throwable) {}
                if (visited.isEmpty()) return@Thread
                val kept = ArrayList<FileItem>(cache.size + added.size)
                for (d in cache) {
                    val rel = d.path.removePrefix(rootPath)
                    val depth = rel.count { it == '/' }
                    if (depth > 3 || d.path in visited) kept.add(d)
                }
                if (added.isEmpty() && kept.size == cache.size) return@Thread
                cache = kept + added
                save()
                try { com.luogen.filehub.ui.AppState.invalidateSearchOnly() } catch (_: Throwable) {}
            } catch (_: Throwable) {
            }
        }.apply { isDaemon = true }.start()
    }

    fun all(): List<FileItem> {
        if (cache.isEmpty()) {
            try { cache = build(); at = System.currentTimeMillis(); save() } catch (_: Throwable) {}
        }
        return cache
    }

    // ---------- 建索引 ----------

    private fun build(): List<FileItem> {
        val out = ArrayList<FileItem>(4096)
        val root = try { Environment.getExternalStorageDirectory() } catch (_: Throwable) { null }
            ?: return emptyList()

        fun walk(dir: File, depth: Int) {
            if (out.size >= MAX_DIRS || depth > MAX_DEPTH) return
            val kids = try { dir.listFiles() } catch (_: Throwable) { null } ?: return
            for (f in kids) {
                if (out.size >= MAX_DIRS) return
                if (!f.isDirectory) continue
                val nm = f.name
                if (nm.startsWith(".")) continue
                if (nm == "data" || nm == "obb") {
                    // /sdcard/Android/data、obb 从 Android 11 起第三方 App 无权读，扫也是空目录
                    if (f.parentFile?.name == "Android") continue
                }
                out.add(
                    FileItem(
                        path = f.absolutePath, name = nm, size = 0L,
                        modified = f.lastModified(), isDir = true
                    )
                )
                walk(f, depth + 1)
            }
        }
        try { if (root.isDirectory) walk(root, 0) } catch (_: Throwable) {}
        return out
    }

    // ---------- 落盘 ----------

    private fun file(): File? = try {
        appCtx?.let { File(it.filesDir, FILE_NAME) }
    } catch (_: Throwable) { null }

    private fun save() {
        val f = file() ?: return
        try {
            val arr = JSONArray()
            for (d in cache) {
                val o = JSONArray()
                o.put(d.name)
                o.put(d.path)
                o.put(d.modified)
                arr.put(o)
            }
            // 不再“rename 失败就直接截断写原文件”：写到一半崩溃会把整个目录索引写坏
            AtomicWrite.text(f, arr.toString())
        } catch (_: Throwable) {}
    }

    private fun load() {
        val f = file() ?: return
        if (!f.exists()) return
        try {
            if (System.currentTimeMillis() - f.lastModified() > DISK_TTL) return
            val arr = JSONArray(f.readText())
            val out = ArrayList<FileItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONArray(i) ?: continue
                val nm = o.optString(0)
                val p = o.optString(1)
                if (nm.isEmpty() || p.isEmpty()) continue
                out.add(FileItem(path = p, name = nm, size = 0L, modified = o.optLong(2), isDir = true))
            }
            if (out.isNotEmpty()) {
                cache = out
                at = f.lastModified()
            }
        } catch (_: Throwable) {}
    }
}
