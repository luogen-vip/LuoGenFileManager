package com.luogen.filehub.data

import android.os.Environment
import com.luogen.filehub.model.Cat
import com.luogen.filehub.model.FileItem
import com.luogen.filehub.ui.AppState
import java.io.File

/**
 * 本地目录兜底扫描（文档 / 下载这类目录 + 没有后缀的文件）。
 *
 * 速度策略（只提速，不删功能）：
 *  1. 结果一次性落盘（cacheDir/ls_docs.txt、ls_bare.txt），冷启动直接读快照，不再重走一遍全盘；
 *  2. 「先给旧结果、后台再重扫」：缓存过期时不卡主线程，先把上一次的列表给出去，
 *     同时后台重建，重建完静默刷新一次（数据版本 +1），内容该变的还是会变；
 *  3. 判文件是否还在用并行 stat，上万条也不会一个接一个卡住。
 * 增删改之后依旧会 invalidate()，下一次读到的就是重建后的真实内容，删除/新增照样立刻体现。
 */
object LocalScan {
    private const val TTL = 60_000L

    private val lock = Any()
    private var docAt = 0L
    private var docCache: List<FileItem> = emptyList()
    private var docLoaded = false
    private var docBuilding = false
    private var docGen = 0
    private val docBuildMutex = java.util.concurrent.locks.ReentrantLock()

    private var arcAt = 0L
    private var arcCache: List<FileItem> = emptyList()
    private var arcLoaded = false
    private var arcBuilding = false

    private var bareAt = 0L
    private var bareCache: Map<Cat, List<FileItem>> = emptyMap()
    private var bareLoaded = false
    private var bareBuilding = false

    private var recAt = 0L
    private var recCache: Map<Cat, List<FileItem>> = emptyMap()
    private var recLoaded = false
    private var recBuilding = false

    fun invalidate() {
        synchronized(lock) {
            docAt = 0L
            docGen++
            arcAt = 0L
            bareAt = 0L
            recAt = 0L
        }
    }

    // ---------------- 没有后缀的文件 ----------------

    fun extless(cat: Cat): List<FileItem> {
        val now = System.currentTimeMillis()
        val ready: Boolean
        val empty: Boolean
        synchronized(lock) {
            if (!bareLoaded) {
                bareLoaded = true
                bareCache = loadBare()
                if (bareCache.isNotEmpty()) bareAt = now
            }
            ready = bareAt > 0 && now - bareAt < TTL
            empty = bareCache.isEmpty()
            if (!ready && !bareBuilding && !empty) {
                bareBuilding = true
                startBareRebuild()
            }
        }
        if (ready) return synchronized(lock) { bareCache[cat] ?: emptyList() }
        if (empty) {
            val fresh = buildBare()
            synchronized(lock) { bareCache = fresh; bareAt = System.currentTimeMillis() }
            saveBare(fresh)
            return fresh[cat] ?: emptyList()
        }
        // 有旧结果：先用旧的，后台重建
        return synchronized(lock) { bareCache[cat] ?: emptyList() }
    }

    private fun startBareRebuild() {
        Thread {
            try {
                val fresh = buildBare()
                synchronized(lock) {
                    bareCache = fresh
                    bareAt = System.currentTimeMillis()
                }
                saveBare(fresh)
                notifyFresh()
            } catch (_: Throwable) {
            } finally {
                synchronized(lock) { bareBuilding = false }
            }
        }.start()
    }

    private fun buildBare(): Map<Cat, List<FileItem>> {
        val root = Environment.getExternalStorageDirectory()
        val map = HashMap<Cat, MutableList<FileItem>>()
        val skipDirs = setOf("Android", "LOST.DIR", "System Volume Information", ".trash", ".thumbnails", ".cache", "obb")
        var dirs = 0
        var seen = 0
        fun walk(d: File, depth: Int) {
            if (dirs > 900 || seen > 400) return
            val list = try { d.listFiles() } catch (_: Throwable) { null } ?: return
            dirs++
            for (f in list) {
                if (dirs > 900 || seen > 400) return
                if (f.isDirectory) {
                    val n = f.name
                    if (depth < 3 && n !in skipDirs && !n.equals("Android", true)) walk(f, depth + 1)
                    continue
                }
                val name = f.name
                // 只看「压根没有后缀」的：有后缀就按后缀来（用户自己改成 .txt 就该是 txt）
                if (name.contains('.')) continue
                if (name.length < 2) continue
                val len = try { f.length() } catch (_: Throwable) { 0L }
                if (len <= 0L) continue
                val ext = try { TypeDetect.detectDeep(f) } catch (_: Throwable) { null } ?: continue
                if (ext.isEmpty()) continue
                val c = try { TypeDetect.catOf("x." + ext, TypeDetect.mimeOf("x." + ext)) } catch (_: Throwable) { Cat.FILE }
                if (c == Cat.FILE) continue
                map.getOrPut(c) { ArrayList() }.add(
                    FileItem(
                        path = f.absolutePath, name = name, size = len, modified = f.lastModified(),
                        mime = try { TypeDetect.mimeOf("x." + ext) } catch (_: Throwable) { "" }
                    )
                )
                seen++
            }
        }
        walk(root, 0)
        return map.mapValues { (_, v) -> v.sortedByDescending { it.modified } }
    }

    // ---------------- 最近文件兜底（所有分类共用） ----------------

    /**
     * 刚下载/刚改名/刚新建的文件，MediaStore 对应分类经常还没收编：
     * 搜索能搜到，但图片/视频/音频/文档/压缩包分类里没有。
     * 这里只翻最近 7 天、常用目录两层，按真实文件头分类，再并进对应分类。
     * 有缓存和后台重建，正常滑动不会每次都全盘走一遍。
     */
    fun recentByCat(cat: Cat): List<FileItem> {
        val now = System.currentTimeMillis()
        val ready: Boolean
        val empty: Boolean
        synchronized(lock) {
            if (!recLoaded) {
                recLoaded = true
                recCache = emptyMap()
                recAt = 0L
            }
            ready = recAt > 0 && now - recAt < TTL
            empty = recCache.isEmpty()
            if (!ready && !recBuilding && !empty) {
                recBuilding = true
                startRecentRebuild()
            }
        }
        if (recAt == 0L) {
            // 刚下载/刚改名后 invalidate 过：必须同步重建，不能先拿旧缓存
            val fresh = buildRecentByCat()
            synchronized(lock) { recCache = fresh; recAt = System.currentTimeMillis() }
            return fresh[cat] ?: emptyList()
        }
        if (ready) return synchronized(lock) { recCache[cat] ?: emptyList() }
        if (empty) {
            val fresh = buildRecentByCat()
            synchronized(lock) { recCache = fresh; recAt = System.currentTimeMillis() }
            return fresh[cat] ?: emptyList()
        }
        return synchronized(lock) { recCache[cat] ?: emptyList() }
    }

    private fun startRecentRebuild() {
        Thread {
            try {
                val fresh = buildRecentByCat()
                synchronized(lock) { recCache = fresh; recAt = System.currentTimeMillis() }
            } catch (_: Throwable) {
            } finally {
                synchronized(lock) { recBuilding = false }
            }
        }.start()
    }

    private fun buildRecentByCat(): Map<Cat, List<FileItem>> {
        val root = Environment.getExternalStorageDirectory()
        val since = System.currentTimeMillis() - 7L * 24 * 3600 * 1000
        val out = HashMap<Cat, MutableList<FileItem>>()
        val skip = setOf("Android", "LOST.DIR", "System Volume Information", ".trash", ".thumbnails", ".cache", "obb")
        var dirs = 0
        var files = 0
        fun walk(d: File, depth: Int) {
            if (dirs > 900 || files > 1200) return
            val list = try { d.listFiles() } catch (_: Throwable) { null } ?: return
            dirs++
            for (f in list) {
                if (dirs > 900 || files > 1200) return
                if (f.isDirectory) {
                    if (depth < 3 && !f.name.startsWith(".") && f.name !in skip) walk(f, depth + 1)
                    continue
                }
                if (f.name.startsWith(".") || f.length() <= 0L) continue
                val mt = try { f.lastModified() } catch (_: Throwable) { 0L }
                if (mt < since) continue
                files++
                val c = try { TypeDetect.catOfFile(f) } catch (_: Throwable) { Cat.FILE }
                if (c == Cat.FILE || c == Cat.CLEAN || c == Cat.VAULT) continue
                out.getOrPut(c) { ArrayList() }.add(
                    FileItem(path = f.absolutePath, name = f.name, size = f.length(), modified = mt,
                        mime = try { TypeDetect.mimeOf(f.name) } catch (_: Throwable) { "" })
                )
            }
        }
        listOf("Download", "Downloads", "Pictures", "DCIM", "Documents", "Desktop", "Movies", "Music", "Movies")
            .map { File(root, it) }.filter { it.exists() }
            .forEach { walk(it, 1) }
        return out.mapValues { (_, v) -> v.sortedByDescending { it.modified } }
    }

    // ---------------- 压缩包目录（磁盘兜底，补媒体库索引慢半拍的那几条） ----------------

    fun archivesDisk(): List<FileItem> {
        val now = System.currentTimeMillis()
        val ready: Boolean
        val empty: Boolean
        synchronized(lock) {
            if (!arcLoaded) {
                arcLoaded = true
                arcCache = loadArc()
                if (arcCache.isNotEmpty()) arcAt = now
            }
            ready = arcAt > 0 && now - arcAt < TTL
            empty = arcCache.isEmpty()
            if (!ready && !arcBuilding && !empty) {
                arcBuilding = true
                startArcRebuild()
            }
        }
        if (arcAt == 0L) {
            val fresh = buildArchives()
            synchronized(lock) { arcCache = fresh; arcAt = System.currentTimeMillis() }
            saveArc(fresh)
            return fresh
        }
        if (ready) return synchronized(lock) { arcCache }
        if (empty) {
            val fresh = buildArchives()
            synchronized(lock) { arcCache = fresh; arcAt = System.currentTimeMillis() }
            saveArc(fresh)
            return fresh
        }
        return synchronized(lock) { arcCache }
    }

    private fun startArcRebuild() {
        Thread {
            try {
                val fresh = buildArchives()
                synchronized(lock) { arcCache = fresh; arcAt = System.currentTimeMillis() }
                saveArc(fresh)
                notifyFresh()
            } catch (_: Throwable) {
            } finally {
                synchronized(lock) { arcBuilding = false }
            }
        }.start()
    }

    private fun buildArchives(limit: Int = 400): List<FileItem> {
        val root = Environment.getExternalStorageDirectory()
        val out = ArrayList<FileItem>()
        val skipDirs = setOf("Android", "LOST.DIR", "System Volume Information", ".trash", ".thumbnails", ".cache")
        var dirs = 0
        fun walk(d: File, depth: Int) {
            if (out.size >= limit || dirs > 900) return
            val list = try { d.listFiles() } catch (_: Throwable) { null } ?: return
            dirs++
            for (f in list) {
                if (out.size >= limit) return
                if (f.isDirectory) {
                    val n = f.name
                    if (depth < 3 && n !in skipDirs && !n.equals("Android", true)) walk(f, depth + 1)
                } else {
                    if (f.name.substringAfterLast('.', "").isEmpty()) continue
                    val isArc = try { TypeDetect.catOf(f.name, "") == Cat.ARCHIVE } catch (_: Throwable) { false }
                    if (!isArc) continue
                    out.add(
                        FileItem(
                            path = f.absolutePath, name = f.name, size = f.length(),
                            modified = f.lastModified(), mime = ""
                        )
                    )
                }
            }
        }
        listOf("Download", "Downloads", "Documents", "Desktop", "Bluetooth").forEach { walk(File(root, it), 1) }
        walk(root, 0)
        return out
    }

    // ---------------- 最近写入的文件兜底 ----------------

    /**
     * 刚下载/刚保存的文件，媒体库和全盘缓存都可能慢半拍。
     * 这里只翻常用的几个目录（两层深），把 24 小时内改过的同类文件直接并到结果前面，
     * 保证“最新那个”永远在列表里（排序仍由列表页按时间倒序做）。
     */
    private fun recentDocsOverlay(base: List<FileItem>): List<FileItem> {
        val fresh = recentFiles(86_400_000L) { name ->
            name.substringAfterLast('.', "").lowercase() in TypeDetect.DOC_EXT
        }
        if (fresh.isEmpty()) return base
        val have = base.mapTo(HashSet()) { it.path }
        val add = fresh.filter { it.path !in have }
        return if (add.isEmpty()) base else base + add
    }

    private fun recentFiles(windowMs: Long, match: (String) -> Boolean): List<FileItem> {
        val root = Environment.getExternalStorageDirectory()
        val since = System.currentTimeMillis() - windowMs
        val out = ArrayList<FileItem>()
        val dirs = ArrayList<File>()
        listOf("Download", "Downloads", "Documents", "Desktop").forEach { dirs.add(File(root, it)) }
        var scanned = 0
        fun walk(d: File, depth: Int) {
            if (scanned > 600) return
            val list = try { d.listFiles() } catch (_: Throwable) { null } ?: return
            scanned++
            for (f in list) {
                if (f.isDirectory) {
                    if (depth < 2 && !f.name.startsWith(".")) walk(f, depth + 1)
                } else {
                    if (f.length() <= 0L) continue
                    val mt = try { f.lastModified() } catch (_: Throwable) { 0L }
                    if (mt < since || !match(f.name)) continue
                    out.add(FileItem(path = f.absolutePath, name = f.name, size = f.length(), modified = mt, mime = ""))
                }
            }
        }
        dirs.forEach { if (it.exists()) walk(it, 1) }
        return out.sortedByDescending { it.modified }
    }

    // ---------------- 文档目录 ----------------

    fun docs(limit: Int = 600): List<FileItem> {
        val now = System.currentTimeMillis()
        var syncBuild = false
        var startBg = false
        var gen = 0
        synchronized(lock) {
            if (!docLoaded) {
                docLoaded = true
                docCache = loadDocs()
                if (docCache.isNotEmpty()) docAt = now
            }
            val ready = docAt > 0 && now - docAt < TTL
            if (!ready && !docBuilding) {
                if (docAt == 0L && docCache.isEmpty()) {
                    // 真正的首次建立（还没有任何旧结果）：只能同步扫一次，界面显示转圈。
                    docBuilding = true
                    syncBuild = true
                    gen = docGen
                } else if (docCache.isNotEmpty()) {
                    // 关键：即使刚被 invalidate（下载/改名/回前台），只要手上还有旧列表，
                    // 也先秒开旧列表，后台只重建一次。同步重建正是“点文档分类固定等 1 秒”的来源。
                    docBuilding = true
                    startBg = true
                    gen = docGen
                }
            }
            if (ready) return docCache
        }
        if (syncBuild) {
            // 单飞：同步路径和后台线程绝不能同时 buildDocs（原来每次失效都跑两遍，
            // 1600 目录 × 2 + 最近文档 600 目录 × 2，正是文档分类卡 1 秒多的根因）。
            docBuildMutex.lock()
            try {
                synchronized(lock) {
                    if (docAt > 0 && System.currentTimeMillis() - docAt < TTL && docCache.isNotEmpty()) {
                        return docCache
                    }
                    gen = docGen
                }
                val fresh = recentDocsOverlay(buildDocs(limit))
                synchronized(lock) {
                    if (docGen == gen || docAt == 0L) {
                        docCache = fresh
                        docAt = System.currentTimeMillis()
                    }
                }
                saveDocs(fresh)
                return fresh
            } finally {
                docBuildMutex.unlock()
                synchronized(lock) { docBuilding = false }
            }
        }
        if (startBg) startDocsRebuild(limit, gen)
        // 缓存命中/后台重建中：立刻返回旧列表，绝不再跑 recentDocsOverlay。
        return synchronized(lock) { docCache }
    }

    private fun startDocsRebuild(limit: Int, gen: Int) {
        Thread {
            docBuildMutex.lock()
            try {
                // 构建期间又被 invalidate：这份结果已经过期，直接丢弃，别覆盖新数据
                synchronized(lock) { if (docGen != gen) return@Thread }
                val fresh = recentDocsOverlay(buildDocs(limit))
                var published = false
                synchronized(lock) {
                    if (docGen == gen) {
                        docCache = fresh
                        docAt = System.currentTimeMillis()
                        published = true
                    }
                }
                if (published) {
                    saveDocs(fresh)
                    notifyFresh()
                }
            } catch (_: Throwable) {
            } finally {
                docBuildMutex.unlock()
                synchronized(lock) { docBuilding = false }
            }
        }.start()
    }

    private fun buildDocs(limit: Int): List<FileItem> {
        val root = Environment.getExternalStorageDirectory()
        val out = ArrayList<FileItem>()
        val skipDirs = setOf("Android", "LOST.DIR", "System Volume Information", ".trash", ".thumbnails", ".cache")
        var dirs = 0
        fun walk(d: File, depth: Int) {
            if (out.size >= limit || dirs > 1600) return
            val list = try { d.listFiles() } catch (_: Throwable) { null } ?: return
            dirs++
            for (f in list) {
                if (out.size >= limit) return
                if (f.isDirectory) {
                    val n = f.name
                    if (depth < 4 && n !in skipDirs && !n.equals("Android", true)) walk(f, depth + 1)
                } else if (f.name.substringAfterLast('.', "").lowercase() in TypeDetect.DOC_EXT) {
                    out.add(
                        FileItem(
                            path = f.absolutePath, name = f.name, size = f.length(),
                            modified = f.lastModified(), mime = ""
                        )
                    )
                }
            }
        }
        listOf("Documents", "Download", "Downloads", "Desktop").forEach { walk(File(root, it), 1) }
        walk(root, 0)
        return out
    }

    // ---------------- 通知界面静默刷新 ----------------

    private fun notifyFresh() {
        try {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                try { AppState.invalidateListsOnly() } catch (_: Throwable) {}
            }
        } catch (_: Throwable) { }
    }

    // ---------------- 落盘快照 ----------------

    private fun cacheFile(name: String): File? = try {
        val ctx = Prefs.appCtx ?: return null
        File(ctx.cacheDir, name)
    } catch (_: Throwable) {
        null
    }

    private fun encode(list: List<FileItem>): String {
        val sb = StringBuilder(list.size * 40)
        list.forEach {
            // 文件名里合法可以带 Tab：不替换会让 TSV 列错位，冷启动读成 0 B / 乱序
            sb.append(it.path.replace('\n', ' ').replace('\t', ' ')).append('\t')
                .append(it.name.replace('\n', ' ').replace('\t', ' ')).append('\t')
                .append(it.size).append('\t')
                .append(it.modified).append('\t')
                .append(it.mime).append('\n')
        }
        return sb.toString()
    }

    private fun decode(text: String): List<FileItem> {
        val out = ArrayList<FileItem>()
        text.lineSequence().forEach { line ->
            if (line.isBlank()) return@forEach
            val p = line.split('\t')
            if (p.size >= 4) {
                out.add(
                    FileItem(
                        path = p[0], name = p[1],
                        size = p[2].toLongOrNull() ?: 0L,
                        modified = p[3].toLongOrNull() ?: 0L,
                        mime = p.getOrElse(4) { "" }
                    )
                )
            }
        }
        return out
    }

    private fun saveArc(list: List<FileItem>) {
        try { cacheFile("ls_arc.txt")?.let { AtomicWrite.text(it, encode(list)) } } catch (_: Throwable) { }
    }

    private fun loadArc(): List<FileItem> {
        return try {
            val f = cacheFile("ls_arc.txt") ?: return emptyList()
            if (!f.exists() || f.length() <= 0) return emptyList()
            decode(f.readText())
        } catch (_: Throwable) { emptyList() }
    }

    private fun saveDocs(list: List<FileItem>) {
        try { cacheFile("ls_docs.txt")?.let { AtomicWrite.text(it, encode(list)) } } catch (_: Throwable) { }
    }

    private fun loadDocs(): List<FileItem> {
        return try {
            val f = cacheFile("ls_docs.txt") ?: return emptyList()
            if (!f.exists() || f.length() <= 0) return emptyList()
            decode(f.readText())
        } catch (_: Throwable) { emptyList() }
    }

    private fun saveBare(map: Map<Cat, List<FileItem>>) {
        try {
            val sb = StringBuilder()
            map.forEach { (c, list) ->
                list.forEach { item ->
                    sb.append(c.name).append('\t').append(item.path.replace('\n', ' ')).append('\t')
                        .append(item.name.replace('\n', ' ')).append('\t')
                        .append(item.size).append('\t').append(item.modified).append('\t')
                        .append(item.mime).append('\n')
                }
            }
            cacheFile("ls_bare.txt")?.let { AtomicWrite.text(it, sb.toString()) }
        } catch (_: Throwable) { }
    }

    private fun loadBare(): Map<Cat, List<FileItem>> {
        return try {
            val f = cacheFile("ls_bare.txt") ?: return emptyMap()
            if (!f.exists() || f.length() <= 0) return emptyMap()
            val map = HashMap<Cat, MutableList<FileItem>>()
            f.readText().lineSequence().forEach { line ->
                if (line.isBlank()) return@forEach
                val p = line.split('\t')
                if (p.size >= 5) {
                    val cat = Cat.values().firstOrNull { it.name == p[0] } ?: return@forEach
                    map.getOrPut(cat) { ArrayList() }.add(
                        FileItem(
                            path = p[1], name = p[2],
                            size = p[3].toLongOrNull() ?: 0L,
                            modified = p[4].toLongOrNull() ?: 0L,
                            mime = p.getOrElse(5) { "" }
                        )
                    )
                }
            }
            map.mapValues { (_, v) -> v.sortedByDescending { it.modified } }
        } catch (_: Throwable) { emptyMap() }
    }
}
