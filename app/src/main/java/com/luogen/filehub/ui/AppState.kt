package com.luogen.filehub.ui

import android.content.Context
import com.luogen.filehub.data.FileRepo
import com.luogen.filehub.data.Prefs
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.luogen.filehub.model.Cat
import com.luogen.filehub.model.FileItem
import com.luogen.filehub.model.StorageInfo
import com.luogen.filehub.model.VolumeInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.crypto.SecretKey

/**
 * 跨页面、跨 Activity 重建都保留的全局状态：
 * - 导航栈（从某处点进去，返回仍在原处）
 * - 每个列表的滚动位置
 * - 列表数据缓存（第二次进入不再转圈）
 * - 首页统计/存储缓存
 * - 保险箱解锁状态（离开页面再回来不用重新输密码）
 */
object AppState {
    /** 我们自己刚写/删了文件时，媒体库回调会误报“变化”，短时间忽略，避免列表闪一下重排 */
    @JvmStatic
    var suppressMediaReloadUntil: Long = 0L
    /** 从外部应用点链接进来、已经加进下载列表：回到首页时自动把下载面板弹出来 */
    var downloadsOpenRequested by mutableStateOf(false)
    val nav = NavStack()

    /** 每个网页入口最后打开过的地址：返回再进来还原到那个页面，不会又去撞最初的直链 */
    val webLastUrl = HashMap<String, String>()

    /** 点通知栏/首页迷你播放器时要打开的播放页 */
    var audioOpenRequested by mutableStateOf(false)
    var dataVersion by mutableStateOf(0)
    /** 单个文件内容变了（改大小/改时间）：只更新缓存里这一条，不整表重扫 */
    var fileVersion by mutableStateOf(0)
    var ftpOpenRequested by mutableStateOf(false)
    /** 从小组件点分类入口时，要打开的页面 */
    var catOpenRequested by mutableStateOf<String?>(null)

    /** 正在从别的 App 接收文件（复制到缓存）时显示的名字，只用来做提示 */
    var externalBusy by mutableStateOf<String?>(null)

    // ---------- 列表滚动状态（对象本身留着，返回时位置分毫不差）----------
    private val listStates = HashMap<String, androidx.compose.foundation.lazy.LazyListState>()
    private val gridStates = HashMap<String, androidx.compose.foundation.lazy.grid.LazyGridState>()

    fun listStateOf(key: String): androidx.compose.foundation.lazy.LazyListState =
        listStates.getOrPut(key) { androidx.compose.foundation.lazy.LazyListState() }

    fun gridStateOf(key: String): androidx.compose.foundation.lazy.grid.LazyGridState =
        gridStates.getOrPut(key) { androidx.compose.foundation.lazy.grid.LazyGridState() }

    // ---------- 进出位置的锚点（记“第一眼看到的那一项”，比索引可靠）----------
    /** atTop：离开时人就停在最顶上。下次进来必须还是最顶，不能因为新拍了照片、列表前面多了一条就往下挪一格 */
    data class ListAnchor(
        val key: String,
        val offset: Int,
        val grid: Boolean,
        val index: Int = -1,
        val path: String = "",
        val atTop: Boolean = false
    )
    private val anchors = HashMap<String, ListAnchor>()
    fun keepAnchor(k: String, a: ListAnchor) { anchors[k] = a }
    fun anchorOf(k: String): ListAnchor? = anchors[k]
    fun dropAnchor(k: String) { anchors.remove(k) }

    // ---------- 滚动位置 ----------
    private val scroll = HashMap<String, Int>()
    private val scrollOffsets = HashMap<String, Int>()
    fun scrollOf(key: String): Int = scroll[key] ?: 0
    fun scrollOffsetOf(key: String): Int = scrollOffsets[key] ?: 0
    fun keepScroll(key: String, value: Int, offset: Int = 0) {
        scroll[key] = value
        scrollOffsets[key] = offset
    }

    // ---------- 全局搜索状态（点进文件再返回不丢）----------
    var searchQuery by mutableStateOf("")
    var searchResults by mutableStateOf<List<FileItem>>(emptyList())
    var searchResultsFor by mutableStateOf("")
    var searchFilt by mutableStateOf<Cat?>(null)
    var searchExcluded by mutableStateOf<Set<Cat>>(emptySet())

    /** 搜索筛选也是设置：清后台/重新进也要保留 */
    fun restoreSearchFilters() {
        searchQuery = Prefs.uiString("search_query")
        val f = Prefs.uiString("search_filter")
        searchFilt = Cat.values().firstOrNull { it.name == f }
        val ex = Prefs.uiString("search_excluded")
        searchExcluded = if (ex.isBlank()) emptySet() else ex.split(",")
            .mapNotNull { n -> Cat.values().firstOrNull { it.name == n } }.toSet()
    }

    fun persistSearchFilters(filt: Cat?, excluded: Set<Cat>) {
        Prefs.setUiString("search_filter", filt?.name ?: "")
        Prefs.setUiString("search_excluded", excluded.joinToString(",") { it.name })
    }

    // ---------- 分类页搜索词（点进文件再返回，搜索结果不丢）----------
    private val catQueries = HashMap<String, String>()
    fun catQuery(cat: Cat): String =
        catQueries[cat.name] ?: Prefs.uiString("cat_query_" + cat.name)

    fun setCatQuery(cat: Cat, q: String) {
        catQueries[cat.name] = q
        if (q.isBlank()) Prefs.setUiString("cat_query_" + cat.name, "")
        else Prefs.setUiStringSoft("cat_query_" + cat.name, q)
    }

    private val catTabs = HashMap<String, Int>()
    private val catFavs = HashMap<String, String>()
    private val catGrids = HashMap<String, Boolean>()
    fun catTab(cat: Cat): Int = catTabs[cat.name] ?: Prefs.uiInt("cat_tab_" + cat.name, 0)
    fun setCatTab(cat: Cat, v: Int) {
        catTabs[cat.name] = v
        Prefs.setUiInt("cat_tab_" + cat.name, v)
    }
    fun catFav(cat: Cat): Cat? {
        val n = catFavs[cat.name] ?: Prefs.uiString("cat_fav_" + cat.name)
        return Cat.values().firstOrNull { it.name == n }
    }
    fun setCatFav(cat: Cat, v: Cat?) {
        if (v == null) catFavs.remove(cat.name) else catFavs[cat.name] = v.name
        Prefs.setUiString("cat_fav_" + cat.name, v?.name ?: "")
    }
    fun catGrid(cat: Cat): Boolean =
        catGrids[cat.name] ?: Prefs.uiBool("cat_grid_" + cat.name, cat == Cat.IMAGE || cat == Cat.VIDEO)

    fun setCatGrid(cat: Cat, v: Boolean) {
        catGrids[cat.name] = v
        Prefs.setUiBool("cat_grid_" + cat.name, v)
    }

    // ---------- 我的文件：每个浏览页记住当前目录 + 每个目录的搜索词 ----------
    private val browseCurrents = HashMap<String, String>()
    private val browseQueries = HashMap<String, String>()
    fun browseCurrent(owner: String, fallback: String): String =
        browseCurrents[owner] ?: Prefs.uiString("browse_current_" + owner, fallback)

    fun setBrowseCurrent(owner: String, path: String) {
        browseCurrents[owner] = path
        Prefs.setUiString("browse_current_" + owner, path)
    }

    fun browseQuery(owner: String, path: String): String =
        browseQueries[owner + "|" + path] ?: Prefs.uiString("browse_query_" + owner + "|" + path)

    fun setBrowseQuery(owner: String, path: String, q: String) {
        val k = owner + "|" + path
        if (q.isBlank()) {
            browseQueries.remove(k)
            Prefs.setUiString("browse_query_$k", "")
        } else {
            browseQueries[k] = q
            Prefs.setUiStringSoft("browse_query_$k", q)
        }
    }

    // ---------- 压缩包内条目搜索 ----------
    private val archiveFilters = HashMap<String, String>()
    fun archiveFilter(path: String): String =
        archiveFilters[path] ?: Prefs.uiString("archive_filter_" + path)

    // 压缩包列表滚到哪，按压缩包路径记住：从里面点开文件看完返回，还停在原位
    private val archiveScrollMemo = HashMap<String, Pair<Int, Int>>()

    // 压缩包当前进到哪一层（前缀）：从里面点文件看完返回，还在原来那一层，而不是弹回压缩包根目录
    // 用 Compose 的 MutableState 存：页面被重建过时旧的回调也能改到同一个状态，
    // 不会出现「第一次返回改的是已经销毁的那个页面的变量，看着像没反应」
    private val archivePrefixStates = HashMap<String, androidx.compose.runtime.MutableState<String>>()

    fun archivePrefixState(path: String): androidx.compose.runtime.MutableState<String> =
        synchronized(archivePrefixStates) {
            archivePrefixStates.getOrPut(path) {
                val v = archivePrefix(path)
                androidx.compose.runtime.mutableStateOf(if (v.isEmpty() || v.endsWith("/")) v else "$v/")
            }
        }

    fun archivePrefix(path: String): String = archivePrefixStates[path]?.value ?: ""

    fun setArchivePrefix(path: String, prefix: String) {
        val st = archivePrefixStates[path]
        if (st != null) st.value = prefix else archivePrefixStates[path] = androidx.compose.runtime.mutableStateOf(prefix)
    }

    fun archiveScroll(path: String): Pair<Int, Int>? = archiveScrollMemo[path]

    fun setArchiveScroll(path: String, index: Int, offset: Int) {
        archiveScrollMemo[path] = index to offset
    }

    fun setArchiveFilter(path: String, q: String) {
        if (q.isBlank()) {
            archiveFilters.remove(path)
            Prefs.setUiString("archive_filter_" + path, "")
        } else {
            archiveFilters[path] = q
            Prefs.setUiStringSoft("archive_filter_" + path, q)
        }
    }

    // ---------- 列表数据缓存 ----------
    // DownloadHub 在 IO 线程完成下载时也会调用 markDataChanged；这里必须线程安全，
    // 否则和主线程的 put/patchFile 并发会 CME 或结构损坏。
    private val lists = java.util.concurrent.ConcurrentHashMap<String, List<FileItem>>()
    private val listsAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun cached(key: String): List<FileItem>? = lists[key]
    fun cachedAge(key: String): Long = System.currentTimeMillis() - (listsAt[key] ?: 0L)
    /** 过期但还留着旧数据的 key：界面继续显示旧内容，后台拿到新数据再替换，不闪空 */
    private val staleKeys: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    fun put(key: String, data: List<FileItem>) {
        lists[key] = data
        listsAt[key] = System.currentTimeMillis()
        staleKeys.remove(key)
    }
    fun drop(vararg keys: String) {
        keys.forEach { lists.remove(it); listsAt.remove(it) }
    }

    fun dropAllLists() {
        lists.clear()
        listsAt.clear()
        staleKeys.clear()
    }

    /**
     * 某个文件被编辑/保存后调用：只把各缓存列表里这一条的大小和时间换成磁盘真实值，
     * 不清缓存、不触发重新扫描，返回列表时立刻就是新大小。
     */
    /**
     * 改名后立刻把缓存列表里那一条换成新路径/新名字：
     * 不用等 MediaStore 重建索引、也不用重新扫描，返回列表时看到的就是新名字。
     */
    fun renameInCache(oldPath: String, newPath: String) {
        val f = java.io.File(newPath)
        val newName = f.name
        val size = if (f.isFile) f.length() else 0L
        val modified = f.lastModified().takeIf { it > 0 } ?: System.currentTimeMillis()
        var changed = false
        for (k in lists.keys.toList()) {
            val l = lists[k] ?: continue
            if (l.none { it.path == oldPath }) continue
            lists[k] = l.map { item ->
                if (item.path == oldPath)
                    item.copy(path = newPath, name = newName, size = size, modified = modified)
                else item
            }
            listsAt[k] = System.currentTimeMillis()
            changed = true
        }
        if (changed) fileVersion++
    }

    /**
     * 跨目录 / 跨搜索的勾选池：存 FileItem 本身而不是 key，
     * 这样换个搜索词、进到别的文件夹（甚至别的分类）已选的东西都不会丢，
     * 收集齐了一次性复制 / 移动 / 删除。
     */
    val picked = androidx.compose.runtime.mutableStateMapOf<String, com.luogen.filehub.model.FileItem>()

    fun pickToggle(item: com.luogen.filehub.model.FileItem) {
        val k = item.key
        if (picked.containsKey(k)) picked.remove(k) else picked[k] = item
    }

    fun pickAdd(items: List<com.luogen.filehub.model.FileItem>) {
        items.forEach { picked[it.key] = it }
    }

    fun pickRemove(items: List<com.luogen.filehub.model.FileItem>) {
        items.forEach { picked.remove(it.key) }
    }

    fun pickClear() = picked.clear()

    /**
     * 勾选态（是否显示复选框、点按是勾选还是打开）是全局的：
     * 进文件夹、跨页面回来都保持，不会“点进一个文件夹就退回普通态、选中的东西也没了”。
     * 退出方式：返回、或页面顶部/底部明确退出。
     */
    var selMode by androidx.compose.runtime.mutableStateOf(false)

    fun enterSel() { selMode = true }
    fun exitSel() { selMode = false }

    fun isPicked(item: com.luogen.filehub.model.FileItem) = picked.containsKey(item.key)

    fun patchFile(path: String) {
        val f = java.io.File(path)
        val size = if (f.isFile) f.length() else 0L
        val mt = if (f.exists()) f.lastModified() else 0L
        for (key in lists.keys.toList()) {
            val l = lists[key] ?: continue
            var hit = false
            val nl = l.map { it2 ->
                if (it2.path == path) { hit = true; it2.copy(size = size, modified = mt) } else it2
            }
            if (hit) lists[key] = nl
        }
        try { com.luogen.filehub.data.LocalScan.invalidate() } catch (_: Throwable) {}
        // 刚下载/刚删除的文件不能在搜索结果里滞后 30 秒
        try { com.luogen.filehub.data.QuickFind.clear() } catch (_: Throwable) {}
        fileVersion++
    }

    /** 任何增删改/收藏/回收站操作后调用：清列表缓存 + 首页计数待刷新 */
    fun markDataChanged() {
        try { com.luogen.filehub.data.DirIndex.invalidate() } catch (_: Throwable) {}
        // 选择文件夹弹窗的目录缓存也一起清：刚建好的文件夹必须能立刻选到
        try { DirCache.clear() } catch (_: Throwable) {}
        // 新建/复制/移动/改名/删除后，本地目录兜底扫描也必须失效，
        // 否则 10 秒缓存里还是旧内容，新文件要等缓存过期才出现
        try { com.luogen.filehub.data.LocalScan.invalidate() } catch (_: Throwable) {}
        // 刚下载/刚删除的文件不能在搜索结果里滞后 30 秒
        try { com.luogen.filehub.data.QuickFind.clear() } catch (_: Throwable) {}
        // 注意：不 dropAllLists()——留旧数据继续显示，避免返回列表时先闪一帧空白再填回来
        staleKeys.addAll(lists.keys)
        countsDirty = true
        cleanDirty = true
        dataVersion++
        // 文件空间卡（剩余空间/已用比例）跟着刷新
        try {
            Prefs.appCtx?.let { c -> com.luogen.filehub.data.FileWidgets.update(c) }
        } catch (_: Throwable) {}
    }

    /**
     * 后台扫描出了新结果：只让列表重新读一次数据，不触发 LocalScan 重扫。
     * 特意不做 invalidate()，否则「重建完成 → 刷新 → 又标记失效 → 再重建」会转成死循环。
     */
    fun invalidateListsOnly() {
        staleKeys.addAll(lists.keys)
        countsDirty = true
        dataVersion++
    }

    /** 目录索引有更新：让搜索重新取一次结果（不动列表缓存，开销很小） */
    fun invalidateSearchOnly() {
        searchResultsFor = ""
        dataVersion++
    }

    /** 有缓存先返回缓存（秒开），过期则在后台刷新 */
    suspend fun load(
        key: String,
        force: Boolean,
        ttlMs: Long = 5 * 60 * 1000L,
        block: suspend () -> List<FileItem>
    ): Pair<List<FileItem>, Boolean> {
        val old = cached(key)
        val fresh = old != null && cachedAge(key) < ttlMs && !staleKeys.contains(key)
        if (!force && fresh) return old to false
        val data = withContext(Dispatchers.IO) {
            try { block() } catch (_: Throwable) { old ?: emptyList() }
        }
        // 查询异常会被 FileRepo 吞成空列表：旧缓存非空时不能把“空”当成新数据缓存 15 分钟。
        // 保留旧时间戳（下次仍判过期重试），继续显示旧内容。
        if (data.isEmpty() && old?.isNotEmpty() == true && !force) return old to false
        put(key, data)
        return data to true
    }

    // ---------- 首页统计 / 存储 ----------
    var counts: Map<Cat, Int>? = null
        private set
    var countsAt: Long = 0L
        private set
    var storage: StorageInfo? = null
        private set
    var storageAt: Long = 0L
        private set

    fun invalidateCounts() {
        counts = null
        countsAt = 0L
        countsDirty = true
    }

    fun countsFresh(): Boolean = counts != null && System.currentTimeMillis() - countsAt < 10 * 60 * 1000L
    fun storeCounts(c: Map<Cat, Int>) {
        counts = c
        countsAt = System.currentTimeMillis()
    }
    fun storeStorage(s: StorageInfo) {
        storage = s
        storageAt = System.currentTimeMillis()
    }

    // ---------- 存储卷（U盘/SD卡，避免每次回首页闪一下） ----------
    var volumes: List<VolumeInfo>? = null
    var volumesAt: Long = 0L
    fun storeVolumes(v: List<VolumeInfo>) {
        volumes = v
        volumesAt = System.currentTimeMillis()
    }

    var countsDirty by mutableStateOf(false)

    // ---------- 清理页 ----------
    var cleanDirty by mutableStateOf(false)
    var cleanSizes: Map<Cat, Long>? = null

    // ---------- 保险箱 ----------
    var vaultKey: SecretKey? = null

    fun reset() {
        lists.clear(); listsAt.clear(); scroll.clear()
        listStates.clear(); gridStates.clear()
        counts = null; storage = null; vaultKey = null
        cleanSizes = null; cleanDirty = false
    }
}
