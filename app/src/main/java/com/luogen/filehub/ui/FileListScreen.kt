package com.luogen.filehub.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.ArchivePasswordRequired
import com.luogen.filehub.data.ArchiveUtil
import com.luogen.filehub.data.FileOps
import com.luogen.filehub.data.FileRepo
import com.luogen.filehub.data.Prefs
import com.luogen.filehub.data.Sorter
import com.luogen.filehub.data.TrashStore
import com.luogen.filehub.data.AudioHub
import com.luogen.filehub.data.DateSearch
import com.luogen.filehub.data.TypeDetect
import com.luogen.filehub.model.Cat
import com.luogen.filehub.model.FileItem
import com.luogen.filehub.model.SortMode
import com.luogen.filehub.model.nameNoExt
import com.luogen.filehub.model.toDayTitle
import com.luogen.filehub.model.toFullTime
import com.luogen.filehub.model.toSizeText
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class Prog(val title: String, val progress: Float?, val msg: String)

/**
 * 压缩包/字体包/其它容器：看后缀不够，还要看真实文件头。
 * 只对“确实能列内容”的格式返回 true：普通 TTF/OTF 不改、DOCX/EPUB 这类“只是内部用了 ZIP”的文档不改。
 * 单选用它决定底部是否显示「查看 / 解压 / 压缩」；多选仍然只走「压缩」。
 */
private val ARCHIVE_APK_EXT = setOf("apk", "xapk", "apks", "apkm")
private val ARCHIVE_SEMANTIC_ZIP = setOf(
    "docx", "docm", "dotx", "dotm", "xlsx", "xlsm", "xltx", "xltm",
    "pptx", "pptm", "potx", "potm", "ppsx", "ppsm",
    "odt", "ods", "odp", "odg", "odf", "odc", "odi", "odm", "odb", "ott", "ots", "otp", "otg",
    "epub", "epub3", "kepub", "cbz", "cbr", "cb7", "cbt", "cba", "ibooks"
)
private val ARCHIVE_BY_NAME = setOf(
    "zip", "7z", "rar", "tar", "gz", "tgz", "bz2", "tbz", "tbz2", "xz", "txz",
    "zst", "tzst", "zstd", "lz4", "tlz4", "br", "tbr", "lzma", "tlz", "z",
    "iso", "img", "cpio", "ar", "deb",
    "jar", "war", "ear", "aar", "whl", "crx", "vsix", "nupkg", "xpi", "oxt",
    "sb3", "love", "rpa", "hap", "hsp", "obb", "aab", "ipa", "apkg",
    "001", "r00", "z00"
)
private val ARCHIVE_MAGIC = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz")

internal fun isArchiveFile(item: FileItem): Boolean {
    val e = item.path.substringAfterLast('.', "").lowercase()
    // APK 已经有「查看包内」，不再和通用压缩入口重复
    if (e in ARCHIVE_APK_EXT) return false
    if (e in ARCHIVE_SEMANTIC_ZIP) return false
    if (e in com.luogen.filehub.data.FontPack.PACK_EXT) {
        val f = File(item.path)
        // 列表里的真实文件必须真是 ZIP；压缩包内部条目只有名字时按后缀放行
        return !f.isFile || com.luogen.filehub.data.TypeDetect.detectByMagic(f) == "zip"
    }
    if (e in ARCHIVE_BY_NAME) return true
    val f = File(item.path)
    if (!f.isFile) return false
    // 后缀不认识、或像 .ttf/.otf 这种本来是字体但实际是 ZIP 的，
    // 只有文件头确实是可浏览的归档格式才显示查看/解压入口。
    if (com.luogen.filehub.data.FontMeta.isSfnt(f)) return false
    return com.luogen.filehub.data.TypeDetect.detectByMagic(f) in ARCHIVE_MAGIC
}

internal val APK_EXT = setOf("apk", "apks", "xapk", "apkm")
internal fun isApkFile(path: String): Boolean =
    path.endsWith(".apk", ignoreCase = true)

internal fun isApkContainer(path: String): Boolean =
    path.substringAfterLast('.', "").lowercase() in setOf("xapk", "apks", "apkm")

internal fun apkItemsOf(list: List<FileItem>): List<FileItem> =
    list.filter { it.path.substringAfterLast('.', "").lowercase() in APK_EXT }

/** 选中的文件里恰好有一个 APK 时，才给「查看包内」：多个 APK 不猜要看哪个 */
internal fun singleApk(list: List<FileItem>): FileItem? =
    apkItemsOf(list).takeIf { it.size == 1 }?.first()

internal data class ActionSpec(val label: String, val icon: ImageVector, val run: () -> Unit)

private data class DayGroup(val day: String, val list: List<FileItem>)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FileListScreen(ctx: Context, nav: NavStack, repo: FileRepo, cat: Cat) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    var appTab by remember(cat) { mutableStateOf(AppState.catTab(cat)) }
    val cacheKey = "list:${cat.name}:$appTab"

    var items by remember(cacheKey) { mutableStateOf(AppState.cached(cacheKey) ?: emptyList()) }
    var loading by remember(cacheKey) { mutableStateOf(AppState.cached(cacheKey) == null) }
    var query by remember(cat) { mutableStateOf(AppState.catQuery(cat)) }
    // 排序只属于当前分类：图片里改成按名称，视频/文档/压缩包/音频都不跟着变
    val sortScope = remember(cat) { "cat_" + cat.name }
    var sortMode by remember(sortScope) { mutableStateOf(Prefs.sortMode(sortScope)) }
    var asc by remember(sortScope) { mutableStateOf(Prefs.sortAsc(sortScope)) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    // 搜索时的勾选和分类列表的勾选互不干扰：
    // 进搜索（包括贴路径）先把原来的勾选存起来、界面上不显示；
    // 清掉搜索词或返回退出搜索，再把之前的勾选原样恢复。
    var lastQuery by remember { mutableStateOf(query) }
    var stashSel by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(query) {
        if (query != lastQuery) {
            val leaving = lastQuery.isNotBlank() && query.isBlank()
            val entering = lastQuery.isBlank() && query.isNotBlank()
            if (entering) {
                stashSel = selected
                selected = emptySet()
            } else if (leaving) {
                selected = stashSel
            } else {
                selected = emptySet()
            }
            lastQuery = query
        }
    }
    var force by remember { mutableStateOf(0) }
    var gridMode by remember(cat) { mutableStateOf(AppState.catGrid(cat)) }
    var sortExpanded by remember { mutableStateOf(false) }
    var prog by remember { mutableStateOf<Prog?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    var favFilter by remember(cat) { mutableStateOf(AppState.catFav(cat)) }

    var showRename by remember { mutableStateOf<FileItem?>(null) }
    var repackTarget by remember { mutableStateOf<FileItem?>(null) }
    var showBatch by remember { mutableStateOf<List<FileItem>?>(null) }
    var showCopy by remember { mutableStateOf(false) }
    var showMove by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var batchUninstall by remember { mutableStateOf<List<FileItem>?>(null) }
    var batchInstall by remember { mutableStateOf<List<FileItem>?>(null) }
    var showInfo by remember { mutableStateOf<FileItem?>(null) }
    var compressItems by remember { mutableStateOf<List<FileItem>?>(null) }
    // 转换 / 打包：一次只处理一个文件，避免多文件同名冲突
    var convertItem by remember { mutableStateOf<FileItem?>(null) }
    var encryptItems by remember { mutableStateOf<List<FileItem>?>(null) }
    var encryptDone by remember { mutableStateOf<Pair<String, String>?>(null) }
    var archiveDone by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showNewDoc by remember { mutableStateOf(false) }
    var newDocTip by remember { mutableStateOf<Triple<String, String, Boolean>?>(null) }
    var archiveChoice by remember { mutableStateOf<FileItem?>(null) }
    var showRestoreConfirm by remember { mutableStateOf(false) }
    var showRestoreDefaultConfirm by remember { mutableStateOf(false) }

    val root = android.os.Environment.getExternalStorageDirectory().absolutePath

    /** 新建/删除这类明确的变化：先就地改当前列表，界面立刻是新状态，再顺手更新缓存 */
    fun patchLocal(add: List<FileItem> = emptyList(), remove: Set<String> = emptySet()) {
        var nl = items.filterNot { it.path in remove }
        if (add.isNotEmpty()) nl = (add + nl).distinctBy { it.path }
        items = nl
        AppState.put(cacheKey, nl)
    }

    // 返回键：勾选 → 清搜索词回到分类内容 → 再按才退出
    BackHandler(enabled = !LocalPageCovered.current && (selected.isNotEmpty() || query.isNotBlank())) {
        if (selected.isNotEmpty()) selected = emptySet()
        else {
            query = ""
            AppState.setCatQuery(cat, "")
        }
    }

    /** 索引慢一步时，刚建/刚改的文件不能被一次刷新冲掉：新数据里没它、但磁盘上确实在的，补回来 */
    fun carryOver(fresh: List<FileItem>): List<FileItem> {
        if (cat == Cat.APP || cat == Cat.TRASH || cat == Cat.FAV || cat == Cat.VAULT || cat == Cat.CLEAN) return fresh
        val have = fresh.mapTo(HashSet()) { it.path }
        val keep = items.filter { it.path.isNotBlank() && it.path !in have && !it.isDir }
            .filter { p -> try { File(p.path).isFile } catch (_: Throwable) { false } }
            .filter { p -> cat == Cat.DOWNLOAD || itemCat(p) == cat }
        return if (keep.isEmpty()) fresh else (fresh + keep).distinctBy { it.path }
    }

    LaunchedEffect(cacheKey, force, AppState.dataVersion) {
        // 收藏 / 回收站永远读真实数据，不吃缓存：收藏完、彻底删除完进来必须立刻是真实内容
        val alwaysFresh = cat == Cat.FAV || cat == Cat.TRASH
        if (alwaysFresh) AppState.drop(cacheKey)
        // APP 分类不要每次返回都清缓存重扫：上次列表还在就先显示，后台拿到新数据再替换。
        // 安装/卸载会触发 markDataChanged 的 staleKeys，数据仍然会刷新，但不会再闪一次转圈。
        if (AppState.cached(cacheKey) == null) loading = true
        // 文档/压缩包这类目录索引最容易落后，但也不能每次进入都同步重扫。
        // 统一 15 分钟；新增/下载/改名会 markDataChanged，LocalScan 也会后台补最近文档。
        val ttl = 15 * 60 * 1000L
        val pair = AppState.load(cacheKey, force = force > 0 || alwaysFresh, ttlMs = ttl) {
            when (cat) {
                Cat.TRASH -> TrashStore.list(ctx).map { it.toItem(ctx) }
                Cat.APP -> if (appTab == 0) repo.installedApps()
                else repo.apkFiles().map { repo.apkInfo(it.path) }
                else -> repo.load(cat)
            }
        }
        // 媒体库偶尔把新文件记成 0 字节：列表里遇到就按磁盘真实大小补上
        val fresh = withContext(Dispatchers.IO) {
            pair.first.map { it2 ->
                if (!it2.isDir && (it2.size <= 0L || it2.modified <= 0L)) {
                    val f = File(it2.path)
                    if (f.isFile) it2.copy(
                        size = if (it2.size <= 0L) f.length() else it2.size,
                        modified = if (it2.modified <= 0L) f.lastModified() else it2.modified
                    ) else it2
                } else it2
            }
        }
        // carryOver 里要对旧条目逐个 File.isFile，必须在 IO 线程做，不能回到主线程再执行
        items = withContext(Dispatchers.IO) { carryOver(fresh) }
        loading = false
    }

    // 文件被编辑保存后：只把这条的大小/时间换成真实值，不重新扫描
    LaunchedEffect(AppState.fileVersion) {
        if (AppState.fileVersion > 0) {
            AppState.cached(cacheKey)?.let { items = it }
        }
    }

    // 搜索框里贴真实路径：文件=显示这个文件，文件夹=把它里面的内容全列出来
    var pathRes by remember { mutableStateOf<PathProbe.Result?>(null) }
    LaunchedEffect(query, force, AppState.dataVersion) {
        pathRes = if (query.isBlank()) null else withContext(Dispatchers.IO) { PathProbe.probe(query) }
    }
    val pathHit = pathRes?.takeIf { it.kind == PathProbe.FILE || it.kind == PathProbe.DIR }

    // 媒体库索引有延迟：刚下载的文件可能还没进索引。搜索时再落磁盘按名字扫一遍，避免「明明在却搜不到」
    var extra by remember(cat) { mutableStateOf<List<com.luogen.filehub.model.FileItem>>(emptyList()) }
    LaunchedEffect(cat, query) {
        if (query.isBlank()) {
            extra = emptyList()
            return@LaunchedEffect
        }
        val q = query
        kotlinx.coroutines.delay(400)
        if (q != query) return@LaunchedEffect
        // 第一段：常用目录，几百毫秒内先出结果（刚建的文件/文件夹基本都在这里）
        val dateQ = DateSearch.parse(q)
        val quick = withContext(Dispatchers.IO) {
            runCatching {
                com.luogen.filehub.data.QuickFind.searchQuick(cat, q, if (dateQ != null) 500 else 200)
            }.getOrDefault(emptyList())
        }
        if (q != query) return@LaunchedEffect
        extra = quick
        // 第二段：整盘补全，跑完再合并（界面已经先有结果，不用干等）
        val deep = withContext(Dispatchers.IO) {
            runCatching {
                com.luogen.filehub.data.QuickFind.searchDeep(cat, q, if (dateQ != null) 1000 else 400)
            }.getOrDefault(emptyList())
        }
        if (q != query) return@LaunchedEffect
        extra = (quick + deep).distinctBy { it.path }
    }

    val searchDate = remember(query) { DateSearch.parse(query.trim()) }
    // 日期搜索必须以磁盘真实修改时间为准：MediaStore 的 DATE_MODIFIED 可能和详情页不一致。
    // 这一步放到 IO 线程，避免上千个文件在主线程逐个 stat。
    var dateItems by remember(cat, query, items) { mutableStateOf<List<com.luogen.filehub.model.FileItem>?>(null) }
    LaunchedEffect(cat, items, query, searchDate) {
        if (searchDate == null) {
            dateItems = null
            return@LaunchedEffect
        }
        val q = query
        dateItems = withContext(Dispatchers.IO) {
            val nameKey = q.trim()
            items.asSequence()
                .filter { cat == Cat.FILE || !it.isDir }
                .mapNotNull { item ->
                    // 媒体库时间差一天很常见，先按 ±1 天筛候选；全量逐条 stat 会在万级设备上卡十几秒。
                    val candidate = item.isDir || item.name.contains(nameKey, true) ||
                        item.label.contains(nameKey, true) || item.packageName.contains(nameKey, true) ||
                        DateSearch.nearMatch(item.modified, searchDate)
                    if (!candidate) return@mapNotNull null
                    // 缓存磁盘时间：换日期/改关键字时不再对同一批文件重复 stat。
                    val t = DateSearch.diskModified(item.path)
                    // 已经删掉但媒体库还没清掉的幽灵条目，不能因为旧日期又出现在搜索结果里
                    if (t > 0L) {
                        if (t != item.modified) item.copy(modified = t) else item
                    } else null
                }
                .filter { DateSearch.matches(it, q, searchDate) }
                .toList()
        }
        if (q != query) dateItems = null
    }

    val filtered = remember(items, query, favFilter, extra, searchDate, dateItems, cat) {
        var list = if (searchDate != null) (dateItems ?: emptyList()) else items
        if (query.isNotBlank()) {
            if (searchDate == null) {
                // 普通名称搜索：分类里只保留对应文件，不再把无关文件夹混进来。
                list = list.filter { DateSearch.matches(it, query, null) }
            }
            // 磁盘上真实扫到的结果补齐进来；分类页只要对应文件，只有「我的文件」保留文件夹。
            val extraOk = extra.filter {
                (cat == Cat.FILE || !it.isDir) && DateSearch.matches(it, query, searchDate)
            }
            list = (list + extraOk).distinctBy { it.path }
        }
        // 音频/图片/视频/压缩包再做一次内容分类复核：媒体库偶尔会把别的类型塞进分类。
        // 文档分类不再复核：FileRepo.docs()/LocalScan.docs() 已经按 DOC_EXT 筛过，
        // 这里再对每一条 itemCat() 会在主线程上重新判类型/读文件头，文档一多正好卡 1 秒。
        if (cat == Cat.AUDIO || cat == Cat.IMAGE || cat == Cat.VIDEO || cat == Cat.ARCHIVE) {
            list = list.filter { itemCat(it) == cat }
        }
        if (favFilter != null) list = list.filter { itemCat(it) == favFilter }
        list
    }

    // 路径是文件夹时，列表照样跟着上面的分类标签走：选“全部”是全显示，选图片/视频/文档… 只显示那一类
    val pathAll = pathHit?.items ?: emptyList()
    val display = remember(filtered, sortMode, asc, pathHit, favFilter) {
        if (pathHit != null) {
            val l = if (favFilter == null) pathAll else pathAll.filter { itemCat(it) == favFilter }
            Sorter.sort(l, sortMode, asc)
        } else Sorter.sort(filtered, sortMode, asc)
    }

    // 只有在“按时间 + 倒序”时，列表第一条才是最新的，这时才给最新那条打标记，避免换排序后标记位置让人误会。
    // 图片 / 视频分类不打标记：它们是缩略图墙，标签会挡在画面上，而且网格第一屏本身就是最新的
    val newestKey = remember(display, sortMode, asc, cat) {
        if (sortMode == SortMode.TIME && !asc && cat != Cat.IMAGE && cat != Cat.VIDEO) newestKeyOf(display) else null
    }
    val newestBadge = remember(cat) { newestBadgeOf(cat) }

    val grouped = remember(display, sortMode, asc, cat) {
        if (sortMode == SortMode.TIME && !asc && (cat == Cat.IMAGE || cat == Cat.VIDEO || cat == Cat.DOWNLOAD)) {
            display.groupBy { it.modified.toDayTitle() }.entries
                .sortedByDescending { e -> e.value.maxOfOrNull { it.modified } ?: 0L }
                .map { DayGroup(it.key, it.value) }
        } else emptyList()
    }

    val selItems = remember(selected, display) { display.filter { selected.contains(it.key) } }

    val isAppInstalled = cat == Cat.APP && appTab == 0

    fun runOp(title: String, block: suspend (prog: (Float, String) -> Unit) -> String) {
        scope.launch {
            prog = Prog(title, null, "准备中…")
            val msg = try {
                block { p, m -> prog = Prog(title, p, m) }
            } catch (t: Throwable) {
                "操作失败：${t.message ?: t.javaClass.simpleName}"
            }
            prog = null
            toast = msg
            AppState.markDataChanged()
            AppState.countsDirty = true
            force++
            selected = emptySet()
        }
    }

    fun extractApks(list: List<FileItem>) {
        scope.launch {
            prog = Prog("正在提取安装包", null, "准备中…")
            val msg = try {
                withContext(Dispatchers.IO) {
                    val dir = File(
                        android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
                        "提取的安装包"
                    )
                    dir.mkdirs()
                    var ok = 0
                    list.forEach { it ->
                        val src = File(it.path)
                        if (src.exists()) {
                            val out = FileOps.uniqueTarget(dir, "${it.label.ifEmpty { it.name }}.apk")
                            src.copyTo(out, overwrite = true)
                            ok++
                        }
                    }
                    "已提取 $ok 个安装包到 Download/提取的安装包"
                }
            } catch (t: Throwable) {
                "提取失败：${t.message ?: t.javaClass.simpleName}"
            }
            prog = null
            toast = msg
            AppState.markDataChanged()
            selected = emptySet()
        }
    }

    // 只要在搜索（关键词或路径），列表就用一套独立的滚动位置；
    // 搜索框清空后回到分类列表那套位置，原来滑到哪就还在哪
    val listKey = if (query.isNotBlank()) "search:$cacheKey:list" else "$cacheKey:list"
    // 位置在“建列表”的时候就摆好：拿上次离开时那一项算出序号，直接以它为起点创建，
    // 这样返回的第一帧就在原位 —— 不需要“先出来再滚一下”，也就看不到别的图动。
    fun flatIndexFor(key: String): Int {
        val g = grouped
        return if (g.isNotEmpty()) {
            var i = 0
            for (gg in g) {
                i++
                for (x in gg.list) {
                    if (x.key == key) return i
                    i++
                }
            }
            -1
        } else display.indexOfFirst { it.key == key }
    }
    // 按“路径”认位置：路径是唯一且稳定的，媒体库 id 重扫后会变、名字会改，只有路径最实在。
    // 注意：网格里“日期分组头”也占一个格子序号，所以必须走 flatIndex（含分组头偏移），
    // 不能拿 display 的下标直接当 grid 下标 —— 以前视频分类就是这么“返回必回顶部”的。
    fun flatIndexByPath(path: String): Int {
        val g = grouped
        if (g.isNotEmpty()) {
            var i = 0
            for (gg in g) {
                i++
                for (x in gg.list) {
                    if (x.path == path) return i
                    i++
                }
            }
            return -1
        }
        return display.indexOfFirst { it.path == path }
    }
    fun indexOfAnchor(a: AppState.ListAnchor?, grid: Boolean): Int {
        if (a == null || a.grid != grid) return -1
        if (a.atTop) return 0
        if (a.path.isNotEmpty()) {
            val byPath = flatIndexByPath(a.path)
            if (byPath >= 0) return byPath
        }
        return flatIndexFor(a.key)
    }
    // 位置以「列表状态对象」为准：这个对象全程只有一份，进出多少次都记得自己停在哪，
    // 绝不在进来时按锚点另建一个（以前就是另建时拿错序号，才总跳到同一个文件）
    val listState: LazyListState = remember(listKey) {
        val a = AppState.anchorOf(listKey)
        val idx = indexOfAnchor(a, false)
        // 只在“这条文件确实在列表里”时才以它为起点建列表，第一帧就在原位，不会有跳一下的感觉
        if (a != null && idx >= 0) androidx.compose.foundation.lazy.LazyListState(idx, a.offset)
        else AppState.listStateOf(listKey)
    }
    val gridState: LazyGridState = remember(listKey) {
        val a = AppState.anchorOf(listKey)
        val idx = indexOfAnchor(a, true)
        if (a != null && idx >= 0) androidx.compose.foundation.lazy.grid.LazyGridState(idx, a.offset)
        else AppState.gridStateOf(listKey)
    }
    // 建列表时缓存还没到位（极少数分类）时，才补一次安静跳转；正常情况下这里永远不会触发
    // 实时性：媒体库变化（改名/下载/删除）与安装/卸载应用都触发静默刷新
    DisposableEffect(cacheKey) {
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        // 媒体库回调经常一次来一串（我们刚写完文件也会触发）：合并成一次、并避开自己刚写文件的窗口，
        // 否则列表会整页重排、从播放页返回时能看到“闪一下”
        var pending: Runnable? = null
        val co = object : android.database.ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                if (cat == Cat.APP) return
                if (System.currentTimeMillis() < AppState.suppressMediaReloadUntil) return
                pending?.let { handler.removeCallbacks(it) }
                val r = Runnable {
                    AppState.markDataChanged()
                    AppState.countsDirty = true
                    force++
                }
                pending = r
                handler.postDelayed(r, 900)
            }
        }
        try {
            ctx.contentResolver.registerContentObserver(
                android.provider.MediaStore.Files.getContentUri("external"), true, co
            )
        } catch (_: Throwable) {}
        val pkgReceiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context?, i: android.content.Intent?) {
                if (cat == Cat.APP) {
                    AppState.markDataChanged()
                    AppState.countsDirty = true
                    force++
                }
            }
        }
        try {
            val f = android.content.IntentFilter().apply {
                addAction(android.content.Intent.ACTION_PACKAGE_REMOVED)
                addAction(android.content.Intent.ACTION_PACKAGE_ADDED)
                addAction(android.content.Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
            }
            ctx.registerReceiver(pkgReceiver, f)
        } catch (_: Throwable) {}
        onDispose {
            try { ctx.contentResolver.unregisterContentObserver(co) } catch (_: Throwable) {}
            try { ctx.unregisterReceiver(pkgReceiver) } catch (_: Throwable) {}
        }
    }

    // 换排序 / 开始一次新搜索 / 切换已安装·安装包才回顶；
    // 把搜索框擦干净不算——那时要回到分类列表原来停留的位置
    var firstSortEffect by remember { mutableStateOf(true) }
    var prevQuery by remember { mutableStateOf(query) }
    LaunchedEffect(sortMode, asc, query, appTab, gridMode) {
        if (firstSortEffect) {
            firstSortEffect = false
            prevQuery = query
            return@LaunchedEffect
        }
        val cleared = query.isBlank() && prevQuery.isNotBlank()
        prevQuery = query
        if (cleared) return@LaunchedEffect
        try { listState.scrollToItem(0) } catch (_: Throwable) {}
        try { gridState.scrollToItem(0) } catch (_: Throwable) {}
        AppState.dropAnchor(listKey)
    }

    // ---- 记录位置：滚动过程中一直记“第一眼看到的那一项”，下次进来以它为起点 ----
    val curDisplay by rememberUpdatedState(display)
    val curGrouped by rememberUpdatedState(grouped)
    fun flatNow(): List<FileItem?> {
        val g = curGrouped
        return if (g.isNotEmpty()) {
            val b = ArrayList<FileItem?>(g.sumOf { it.list.size } + g.size)
            g.forEach { gg -> b.add(null); b.addAll(gg.list) }
            b
        } else curDisplay
    }
    var restored by remember(listKey) { mutableStateOf(false) }
    /** 第一眼落在“日期分组头”上时，头本身不是文件，不能直接放弃记录；取它下面（再不行上面）那一项 */
    fun itemNear(i: Int): FileItem? {
        val f = flatNow()
        f.getOrNull(i)?.let { return it }
        for (j in (i + 1) until f.size) f[j]?.let { return it }
        for (j in i - 1 downTo 0) f[j]?.let { return it }
        return null
    }
    fun saveAnchor() {
        if (curDisplay.isEmpty()) return
        try {
            val idx = if (gridMode) gridState.firstVisibleItemIndex else listState.firstVisibleItemIndex
            val off = if (gridMode) gridState.firstVisibleItemScrollOffset else listState.firstVisibleItemScrollOffset
            if (!restored) {
                // 还没完成第一次对齐：只有确实停在最顶上才敢记，其它位置宁可不记，免得把错误的 0 盖上去
                if (!(idx == 0 && off < 24)) return
            }
            val cur = itemNear(idx) ?: return
            // 真的停在顶上（第一条、几乎没偏移）就记“顶部”，别记成“第一张旧照片”。
            // 否则新拍一张照片插到前面，这一条就变成第二张，回来时又往下挪一格。
            val atTop = idx == 0 && off < 24
            // 第一眼看的是分组头，就用它下面那条文件的真实序号 + 当前偏移，回来时不会差一截
            val realIdx = flatIndexByPath(cur.path).let { if (it >= 0) it else idx }
            AppState.keepAnchor(listKey, AppState.ListAnchor(cur.key, off, gridMode, realIdx, cur.path, atTop))
        } catch (_: Throwable) {}
    }
    LaunchedEffect(listKey, display, gridMode) {
        if (display.isEmpty()) return@LaunchedEffect
        val a = AppState.anchorOf(listKey)
        if (a == null || a.grid != gridMode) { restored = true; return@LaunchedEffect }
        val curIdx = if (gridMode) gridState.firstVisibleItemIndex else listState.firstVisibleItemIndex
        val curOff = if (gridMode) gridState.firstVisibleItemScrollOffset else listState.firstVisibleItemScrollOffset
        // 当前第一眼那条可能正好是日期分组头：往下取一条再比，不能拿 null 去和锚点比
        val curPath = itemNear(curIdx)?.path
        if (!restored) {
            // 第一次对齐：这时候停在 0 不代表“用户在顶部”，可能只是缓存还没回来。
            // 必须按锚点摆回原位，绝不能把这个 0 当成顶部记下来。
            if (a.atTop) {
                try {
                    if (gridMode) gridState.scrollToItem(0, 0) else listState.scrollToItem(0, 0)
                } catch (_: Throwable) {}
            } else {
                val idx0 = indexOfAnchor(a, gridMode)
                if (idx0 >= 0 && curPath != a.path) {
                    try {
                        if (gridMode) gridState.scrollToItem(idx0, a.offset) else listState.scrollToItem(idx0, a.offset)
                    } catch (_: Throwable) {}
                }
            }
            restored = true
            return@LaunchedEffect
        }
        if (curIdx == 0 && curOff < 24) {
            // 人就停在最顶上：新照片/新视频插到最前面时，应该继续停在最顶、只多显示一条，
            // 绝不能再滚回“原来那条”去（那样看起来就是自己往下滑了一格）
            val topPath = curPath ?: a.path
            AppState.keepAnchor(listKey, AppState.ListAnchor(topPath, 0, gridMode, 0, topPath, true))
            restored = true
            return@LaunchedEffect
        }
        if (a.atTop) {
            // 锚点说“离开时在顶部”，但人已经不在了（后面滚动过、只是还没来得及记）：
            // 以眼前的位置为准，别把正在看的位置强行拽回顶部
            restored = true
            return@LaunchedEffect
        }
        val idx = indexOfAnchor(a, gridMode)
        if (idx >= 0 && curPath != a.path) {
            try {
                if (gridMode) gridState.scrollToItem(idx, a.offset) else listState.scrollToItem(idx, a.offset)
            } catch (_: Throwable) {}
        }
        restored = true
    }

    // 只要手指滚动停下来、或者离开这个页面，就把“第一眼看到的那一项”记下来。
    // 以前只在点开某个文件时才记，滑到一半直接退回首页，记的还是上次点开的旧位置。
    var wasScrolling by remember(listKey) { mutableStateOf(false) }
    LaunchedEffect(listKey, gridMode) {
        val st = if (gridMode) gridState else listState
        androidx.compose.runtime.snapshotFlow { st.isScrollInProgress }.collect { scrolling ->
            if (scrolling) wasScrolling = true
            else if (wasScrolling) {
                wasScrolling = false
                saveAnchor()
            }
        }
    }
    DisposableEffect(listKey, gridMode) {
        onDispose { saveAnchor() }
    }

    // 没有勾选、也没有搜索词时，系统返回就是要离开分类页：走之前先把位置记死，
    // 这样从首页再进来一定是刚离开的那一处，不依赖 onDispose 谁先谁后
    BackHandler(enabled = !LocalPageCovered.current && selected.isEmpty() && query.isBlank()) {
        saveAnchor()
        nav.pop()
    }

    Scaffold(
        containerColor = BgDeep,
        floatingActionButton = {
            // 只看当前正在用的那个列表：网格/列表切换、进文件再返回都不会残留“已经到顶”的旧状态
            val curIndex = if (gridMode) gridState.firstVisibleItemIndex else listState.firstVisibleItemIndex
            val curOffset = if (gridMode) gridState.firstVisibleItemScrollOffset else listState.firstVisibleItemScrollOffset
            val atTop = curIndex == 0 && curOffset < 600
            Column {
                if (!atTop) {
                    SmallFloatingActionButton(
                        onClick = {
                            scope.launch {
                                try { if (gridMode) gridState.animateScrollToItem(0) else listState.animateScrollToItem(0) } catch (_: Throwable) {}
                            }
                        },
                        containerColor = SurfaceDark, contentColor = BrandBlue
                    ) { Icon(Icons.Filled.VerticalAlignTop, null) }
                    Spacer(Modifier.height(8.dp))
                }
                // 只在文档分类里给「新建文件」：这里建出来就能直接编辑
                if (cat == Cat.DOC && selected.isEmpty()) {
                    SmallFloatingActionButton(onClick = { showNewDoc = true }) {
                        Icon(Icons.Filled.NoteAdd, null)
                    }
                }
            }
        },
        topBar = {
            Column(Modifier.background(SurfaceDark)) {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                if (selected.isEmpty()) catTitle(cat, appTab) else "已选 ${selected.size} 项",
                                fontSize = 17.sp, fontWeight = FontWeight.Bold, color = TextMain
                            )
                            Text(
                                if (loading) "正在加载…" else if (sortMode == SortMode.TIME && !asc)
                                    "共 ${display.size} 项 · 最新在前" else "共 ${display.size} 项",
                                fontSize = 11.sp, color = TextDim
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = {
                            if (selected.isNotEmpty()) selected = emptySet()
                            else if (query.isNotBlank()) {
                                query = ""
                                AppState.setCatQuery(cat, "")
                            } else {
                                // 退出这个分类页之前先把当前位置钉死：不靠 onDispose 的时序，
                                // 返回首页再点进来才是刚才那个位置
                                saveAnchor()
                                nav.pop()
                            }
                        }) { Icon(Icons.Filled.ArrowBack, null, tint = TextMain) }
                    },
                    actions = {
                        IconButton(onClick = {
                            selected = if (selected.size == display.size) emptySet() else display.map { it.key }.toSet()
                        }) { Icon(Icons.Filled.Checklist, null, tint = TextMain) }
                        IconButton(onClick = {
                            gridMode = !gridMode
                            AppState.setCatGrid(cat, gridMode)
                        }) {
                            Icon(if (gridMode) Icons.Filled.ViewList else Icons.Filled.GridView, null, tint = TextMain)
                        }
                        Box {
                            IconButton(onClick = { sortExpanded = true }) { Icon(Icons.Filled.Sort, null, tint = TextMain) }
                            DropdownMenu(expanded = sortExpanded, onDismissRequest = { sortExpanded = false }) {
                                SortMode.values().forEach { m ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                m.title + if (sortMode == m) (if (asc) " ↑" else " ↓") else "",
                                                fontWeight = if (sortMode == m) FontWeight.Bold else FontWeight.Normal
                                            )
                                        },
                                        onClick = {
                                            if (sortMode == m) asc = !asc else { sortMode = m; asc = false }
                                            Prefs.setSort(sortScope, sortMode, asc)
                                            sortExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = SurfaceDark)
                )

                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 2.dp)
                        .height(44.dp)
                        .clip(RoundedCornerShape(22))
                        .background(SurfaceDark2)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.Search, null, tint = TextDim, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f)) {
                        BasicTextField(
                            value = query,
                            onValueChange = {
                                query = it
                                AppState.setCatQuery(cat, it)
                            },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = TextMain, fontSize = 13.sp)
                        )
                        if (query.isEmpty()) Text("文件名、今天、8月28日…", color = TextDim, fontSize = 13.sp)
                    }
                    if (query.isNotEmpty()) {
                        Icon(
                            Icons.Filled.Close, null, tint = TextDim,
                            modifier = Modifier.size(17.dp).clickable {
                                query = ""
                                AppState.setCatQuery(cat, "")
                            }
                        )
                    }
                }
                if (query.isNotBlank()) PathJumpBar(nav, query, cat)
                // 搜索框里是网址 / “引擎:关键词”时，给一条「去网页」入口（本地有同名也照常列在下面）
                if (query.isNotBlank()) {
                    SearchIntentBar(raw = query, localCount = display.size) { hit ->
                        val url = when (hit) {
                            is com.luogen.filehub.data.SearchIntent.Result.Url -> hit.url
                            is com.luogen.filehub.data.SearchIntent.Result.Search -> hit.url
                        }
                        if (com.luogen.filehub.data.RemoteStore.parseUrl(url) != null)
                            nav.push(Screen.Remote(url))
                        else nav.push(Screen.WebUrl(url))
                    }
                }
                val hint = pathRes?.note ?: ""
                if (query.isNotBlank() && hint.isNotEmpty()) PathHintBar(hint)
                Spacer(Modifier.height(4.dp))

                if (cat == Cat.APP) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                        FilterChip(
                            selected = appTab == 0,
                            onClick = { appTab = 0; AppState.setCatTab(cat, 0); selected = emptySet() },
                            label = { Text("已安装") },
                            shape = RoundedCornerShape(20)
                        )
                        Spacer(Modifier.width(8.dp))
                        FilterChip(
                            selected = appTab == 1,
                            onClick = { appTab = 1; AppState.setCatTab(cat, 1); selected = emptySet() },
                            label = { Text("安装包") },
                            shape = RoundedCornerShape(20)
                        )
                    }
                }
                if (cat == Cat.FAV) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(null, Cat.IMAGE, Cat.VIDEO, Cat.AUDIO, Cat.DOC, Cat.APP, Cat.ARCHIVE).forEach { f ->
                            FilterChip(
                                selected = favFilter == f,
                                onClick = {
                                    favFilter = if (favFilter == f) null else f
                                    AppState.setCatFav(cat, favFilter)
                                },
                                label = { Text(if (f == null) "全部" else f.title) },
                                shape = RoundedCornerShape(20)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
        },
        bottomBar = {
            if (selected.isNotEmpty()) {
                fun apkViewAction(): ActionSpec? {
                    val one = singleApk(selItems) ?: return null
                    return ActionSpec("查看包内", Icons.Filled.Inventory2) {
                        nav.push(Screen.ArchiveView(one.path))
                    }
                }
                val actions: List<ActionSpec> = when {
                    cat == Cat.TRASH -> listOf(
                        ActionSpec("还原", Icons.Filled.RestoreFromTrash) { showRestoreConfirm = true },
                        ActionSpec("彻底删除", Icons.Filled.DeleteForever) { showDelete = true },
                        ActionSpec("详情", Icons.Filled.Info) {
                            if (selItems.size == 1) showInfo = selItems[0] else toast = "只能看单个文件详情"
                        }
                    )
                    isAppInstalled -> listOf(
                        ActionSpec("卸载", Icons.Filled.Delete) {
                            // 不再一个个直接弹：先列出勾选的应用确认，再选自手动/自动
                            val apps = selItems.filter { it.packageName.isNotEmpty() }
                            if (apps.isEmpty()) toast = "没拿到这些应用的包名"
                            else batchUninstall = apps
                        },
                        ActionSpec("提取安装包", Icons.Filled.SaveAlt) { extractApks(selItems) },
                        ActionSpec("应用信息", Icons.Filled.Info) {
                            selItems.firstOrNull()?.let { FileOps.openAppInfo(ctx, it.packageName) }
                        },
                        ActionSpec("详情", Icons.Filled.Description) {
                            if (selItems.size == 1) showInfo = selItems[0] else toast = "只能看单个文件详情"
                        }
                    )
                    selItems.isNotEmpty() && selItems.all { it.ext in APK_EXT } -> listOf(
                        ActionSpec("安装", Icons.Filled.Android) {
                            val container = selItems.singleOrNull()?.takeIf { isApkContainer(it.path) }
                            if (container != null) {
                                nav.push(Screen.SplitInstall(container.path))
                            } else if (selItems.any { isApkContainer(it.path) }) {
                                toast = "分包安装请一次选一个容器（XAPK/APKS/APKM），普通 APK 可以批量装"
                            } else {
                                batchInstall = selItems
                            }
                        },
                    ) + listOfNotNull(apkViewAction()) + listOfNotNull(
                        // 只对单个安装包给「改包共存」：一次改多个没意义，也容易改乱
                        if (selItems.size == 1) ActionSpec("改包共存", Icons.Filled.Tune) { repackTarget = selItems[0] } else null
                    ) + listOf(
                        ActionSpec("分享", Icons.Filled.Share) { FileOps.share(ctx, selItems) },
                        ActionSpec("复制", Icons.Filled.ContentCopy) { showCopy = true },
                        ActionSpec("移动", Icons.Filled.DriveFileMove) { showMove = true },
                        ActionSpec("删除", Icons.Filled.Delete) { showDelete = true },
                        ActionSpec("重命名", Icons.Filled.DriveFileRenameOutline) {
                            if (selItems.size == 1) showRename = selItems[0] else showBatch = selItems
                        },
                        ActionSpec("详情", Icons.Filled.Info) {
                            if (selItems.size == 1) showInfo = selItems[0] else toast = "只能看单个文件详情"
                        }
                    )
                    else -> listOfNotNull(apkViewAction()) + listOf(
                        ActionSpec("加入列表", Icons.Filled.PlaylistAdd) {
                            val audio = selItems.filter { TypeDetect.catOf(it.name, it.mime) == Cat.AUDIO }
                            if (audio.isEmpty()) toast = "选中的文件里没有音频"
                            else {
                                val n = AudioHub.enqueue(audio.map { it.path }, ctx)
                                toast = if (n > 0) "已加入 $n 首到播放列表" else "这些歌已经在列表里了"
                                selected = emptySet()
                            }
                        },
                        ActionSpec("分享", Icons.Filled.Share) { FileOps.share(ctx, selItems) },
                        ActionSpec("复制", Icons.Filled.ContentCopy) { showCopy = true },
                        ActionSpec("移动", Icons.Filled.DriveFileMove) { showMove = true },
                        ActionSpec("删除", Icons.Filled.Delete) { showDelete = true },
                        ActionSpec("重命名", Icons.Filled.DriveFileRenameOutline) {
                            if (selItems.size == 1) showRename = selItems[0] else showBatch = selItems
                        },
                        ActionSpec(if (cat == Cat.FAV) "取消收藏" else "收藏", if (cat == Cat.FAV) Icons.Filled.BookmarkRemove else Icons.Filled.Bookmark) {
                            selItems.forEach { Prefs.toggleFav(it.path) }
                            AppState.markDataChanged()
                            AppState.countsDirty = true
                            toast = if (cat == Cat.FAV) "已取消收藏" else "收藏状态已更新"
                            force++
                            selected = emptySet()
                        },
                        ActionSpec(
                            if (selItems.size == 1 && isArchiveFile(selItems[0])) "查看 / 解压 / 压缩" else "压缩",
                            Icons.Filled.FolderZip
                        ) {
                            // 只选了一个压缩包（不管在哪个分类、哪个文件夹）：先问是查看内容还是再压一层
                            if (selItems.size == 1 && isArchiveFile(selItems[0])) archiveChoice = selItems[0]
                            else compressItems = selItems
                        },
                        ActionSpec("转换 / 打包", Icons.Filled.SwapHoriz) {
                            if (selItems.size == 1) convertItem = selItems[0]
                            else toast = "一次转换一个文件；多选请先只选一个"
                        },
                        ActionSpec("加密文件", Icons.Filled.Lock) { encryptItems = selItems },
                        ActionSpec("恢复默认名", Icons.Filled.SettingsBackupRestore) { showRestoreDefaultConfirm = true },
                        ActionSpec("详情", Icons.Filled.Info) {
                            if (selItems.size == 1) showInfo = selItems[0] else toast = "只能看单个文件详情"
                        }
                    )
                }
                ActionPanel(actions)
            } else if (cat == Cat.AUDIO && AudioHub.playlist.isNotEmpty()) {
                Box(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                    MiniPlayerBar(nav)
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                loading && items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = BrandBlue, strokeWidth = 2.5.dp)
                }
                display.isEmpty() -> EmptyView(
                    when {
                        pathHit != null -> when {
                            pathAll.isNotEmpty() -> "这个分类下没有文件，换成「全部」看看"
                            pathHit.note.isNotEmpty() -> pathHit.note
                            else -> "这个文件夹是空的"
                        }
                        pathRes != null && pathRes!!.note.isNotEmpty() -> pathRes!!.note
                        query.isNotEmpty() -> "没有找到匹配的文件"
                        else -> emptyText(cat)
                    }
                )
                gridMode -> {
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (grouped.isNotEmpty()) {
                            grouped.forEach { g ->
                                item(key = "h:" + g.day, span = { GridItemSpan(3) }, contentType = "header") { DayHeader(g.day, g.list.size) }
                                items(count = g.list.size, key = { idx -> g.list[idx].key }, contentType = { "cell" }) { idx ->
                                    val it0 = g.list[idx]
                                    GridCell(
                                        item = it0,
                                        badge = if (it0.key == newestKey) newestBadge else null,
                                        audioState = if (cat == Cat.AUDIO) audioStateFor(it0.path) else 0,
                                        selected = selected.contains(it0.key),
                                        selectionMode = selected.isNotEmpty(),
                                        onOpen = { saveAnchor(); openByCat(ctx, nav, it0, display, cat, appTab, toast = { toast = it }) },
                                        onToggle = { toggleSel(selected, it0.key) { selected = it } },
                                        onLongPress = { toggleSel(selected, it0.key) { selected = it } }
                                    )
                                }
                            }
                        } else {
                            items(count = display.size, key = { idx -> display[idx].key }, contentType = { "cell" }) { idx ->
                                val it0 = display[idx]
                                GridCell(
                                    item = it0,
                                    badge = if (it0.key == newestKey) newestBadge else null,
                                    audioState = if (cat == Cat.AUDIO) audioStateFor(it0.path) else 0,
                                    selected = selected.contains(it0.key),
                                    selectionMode = selected.isNotEmpty(),
                                    onOpen = { saveAnchor(); openByCat(ctx, nav, it0, display, cat, appTab, toast = { toast = it }) },
                                    onToggle = { toggleSel(selected, it0.key) { selected = it } },
                                    onLongPress = { toggleSel(selected, it0.key) { selected = it } }
                                )
                            }
                        }
                    }
                }
                else -> {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                        if (grouped.isNotEmpty()) {
                            grouped.forEach { g ->
                                item(key = "h:" + g.day, contentType = "header") { DayHeader(g.day, g.list.size) }
                                items(count = g.list.size, key = { idx -> g.list[idx].key }, contentType = { "cell" }) { idx ->
                                    val it0 = g.list[idx]
                                    ListCell(
                                        ctx = ctx, nav = nav, item = it0, siblings = display, cat = cat, appTab = appTab,
                                        badge = if (it0.key == newestKey) newestBadge else null,
                                        audioState = if (cat == Cat.AUDIO) audioStateFor(it0.path) else 0,
                                        selected = selected.contains(it0.key),
                                        selectionMode = selected.isNotEmpty(),
                                        onToggle = { toggleSel(selected, it0.key) { selected = it } },
                                        onLongPress = { toggleSel(selected, it0.key) { selected = it } },
                                        onInfo = { showInfo = it },
                                        onRename = { showRename = it },
                                        onMsg = { toast = it },
                                        onExtract = { extractApks(listOf(it0)) },
                                        onRefresh = { AppState.markDataChanged(); AppState.countsDirty = true; force++ },
                                        onPickInstall = { batchInstall = listOf(it) },
                                        onRepack = { repackTarget = it },
                                        onBeforeOpen = { saveAnchor() }
                                    )
                                }
                            }
                        } else {
                            items(count = display.size, key = { idx -> display[idx].key }, contentType = { "cell" }) { idx ->
                                val it0 = display[idx]
                                ListCell(
                                    ctx = ctx, nav = nav, item = it0, siblings = display, cat = cat, appTab = appTab,
                                    badge = if (it0.key == newestKey) newestBadge else null,
                                    audioState = if (cat == Cat.AUDIO) audioStateFor(it0.path) else 0,
                                    selected = selected.contains(it0.key),
                                    selectionMode = selected.isNotEmpty(),
                                    onToggle = { toggleSel(selected, it0.key) { selected = it } },
                                    onLongPress = { toggleSel(selected, it0.key) { selected = it } },
                                    onInfo = { showInfo = it },
                                    onRename = { showRename = it },
                                    onMsg = { toast = it },
                                    onExtract = { extractApks(listOf(it0)) },
                                    onRefresh = { AppState.markDataChanged(); force++ },
                                    onPickInstall = { batchInstall = listOf(it) },
                                    onRepack = { repackTarget = it },
                                    onBeforeOpen = { saveAnchor() }
                                )
                            }
                        }
                        item(key = "tail") { Spacer(Modifier.height(16.dp)) }
                    }
                }
            }
        }
    }

    showRename?.let { item ->
        RenameDialog(
            initial = item.name,
            onDismiss = { showRename = null },
            onConfirm = { newName ->
                showRename = null
                val err = FileOps.rename(item, newName)
                toast = err ?: "已重命名"
                AppState.markDataChanged()
                AppState.countsDirty = true
                force++
            }
        )
    }

    showBatch?.let { list ->
        BatchRenameDialog(
            items = list,
            onDismiss = { showBatch = null },
            onConfirm = { pairs ->
                showBatch = null
                val list = pairs.toList()
                // 几十上百个文件逐个 rename，放主线程会整页卡一下；改成后台跑完再回报
                runOp("正在重命名") {
                    withContext(Dispatchers.IO) {
                        var ok = 0
                        list.forEach { (item, newName) -> if (FileOps.rename(item, newName) == null) ok++ }
                        "批量重命名完成：$ok/${list.size}"
                    }
                }
            }
        )
    }

    repackTarget?.let { t ->
        RepackDialog(
            ctx = ctx,
            item = t,
            onDismiss = { repackTarget = null },
            onMsg = { toast = it },
            onRefresh = { AppState.markDataChanged(); AppState.countsDirty = true; force++ },
            // 「在文件夹中查看」：直接把这层盖掉，跳到他改出来的那个包所在目录
            onReveal = { f ->
                repackTarget = null
                val dir = f.parentFile?.absolutePath
                if (!dir.isNullOrBlank() && dir != root) nav.push(Screen.Browse(dir))
                else toast = "这个包就在当前目录：${f.name}"
            }
        )
    }

    if (showCopy) {
        DestPickerDialog(
            title = "复制 ${selItems.size} 项到",
            startDir = root,
            volumes = remember { try { repo.volumes() } catch (_: Throwable) { emptyList() } },
            onDismiss = { showCopy = false },
            onPick = { dest ->
                showCopy = false
                val list = selItems
                runOp("正在复制") { p ->
                    withContext(Dispatchers.IO) {
                        val ok = FileOps.copy(list, File(dest)) { d, t, n -> p(if (t > 0) d.toFloat() / t else 0f, n) }
                        "已复制 $ok 个到 $dest" + (FileOps.lastOpError?.let { "（$it）" } ?: "")
                    }
                }
            }
        )
    }

    if (showMove) {
        DestPickerDialog(
            title = "移动 ${selItems.size} 项到",
            startDir = root,
            volumes = remember { try { repo.volumes() } catch (_: Throwable) { emptyList() } },
            onDismiss = { showMove = false },
            onPick = { dest ->
                showMove = false
                val list = selItems
                runOp("正在移动") { p ->
                    withContext(Dispatchers.IO) {
                        val ok = FileOps.move(list, File(dest)) { d, t, n -> p(if (t > 0) d.toFloat() / t else 0f, n) }
                        "已移动 $ok 个到 $dest" + (FileOps.lastOpError?.let { "（$it）" } ?: "")
                    }
                }
            }
        )
    }

    if (showDelete) {
        val isTrash = cat == Cat.TRASH
        ConfirmDialog(
            title = if (isTrash) "彻底删除" else "移入回收站",
            text = if (isTrash) "选中的 ${selItems.size} 项将被彻底删除，无法恢复。"
            else "选中的 ${selItems.size} 项会移到回收站，可在回收站还原。",
            confirmText = if (isTrash) "彻底删除" else "移入回收站",
            danger = true,
            onDismiss = { showDelete = false },
            onConfirm = {
                showDelete = false
                val list = selItems
                runOp(if (isTrash) "正在彻底删除" else "正在移入回收站") {
                    val (msg, gone) = withContext(Dispatchers.IO) {
                        if (isTrash) {
                            val entries = TrashStore.list(ctx)
                            var ok = 0
                            val done = ArrayList<String>()
                            list.forEach { s ->
                                entries.firstOrNull { it.id == s.id }?.let {
                                    if (TrashStore.deletePermanent(ctx, it)) { ok++; done.add(s.path) }
                                }
                            }
                            "已彻底删除 $ok 项" to done
                        } else {
                            val ok = FileOps.deleteToTrash(ctx, list)
                            // 只有真正移走的才从列表里摘掉：按磁盘判，失败的留在原地不骗人
                            val done = list.filter { p -> try { !File(p.path).exists() } catch (_: Throwable) { false } }.map { it.path }
                            val m = when {
                                ok == list.size -> "已移入回收站：$ok 项"
                                ok == 0 -> "移入失败：" + (FileOps.lastTrashError ?: "没有成功")
                                else -> "已移入 $ok 项，${list.size - ok} 项失败：" + (FileOps.lastTrashError ?: "权限不足")
                            }
                            m to done
                        }
                    }
                    // 立刻从当前列表里消失，不等扫描、不等缓存过期
                    if (gone.isNotEmpty()) patchLocal(remove = gone.toSet())
                    msg
                }
            }
        )
    }

    if (showRestoreConfirm) {
        ConfirmDialog(
            title = "还原文件",
            text = "把选中的 ${selItems.size} 项还原到原来的位置。",
            onDismiss = { showRestoreConfirm = false },
            onConfirm = {
                showRestoreConfirm = false
                val list = selItems
                runOp("正在还原") {
                    val (msg, gone) = withContext(Dispatchers.IO) {
                        val entries = TrashStore.list(ctx)
                        var ok = 0
                        var failMsg = ""
                        val done = ArrayList<String>()
                        list.forEach { s ->
                            entries.firstOrNull { it.id == s.id }?.let { e ->
                                val err = TrashStore.restore(ctx, e)
                                if (err == null) { ok++; done.add(s.path) } else failMsg = err
                            }
                        }
                        (if (ok > 0) "已还原 $ok 项" else failMsg.ifEmpty { "还原失败" }) to done
                    }
                    if (gone.isNotEmpty()) patchLocal(remove = gone.toSet())
                    msg
                }
            }
        )
    }

    if (showRestoreDefaultConfirm) {
        ConfirmDialog(
            title = "恢复默认文件名",
            text = "按记录的原始文件名恢复，并用文件头识别真实类型、自动修正扩展名。",
            onDismiss = { showRestoreDefaultConfirm = false },
            onConfirm = {
                showRestoreDefaultConfirm = false
                val list = selItems
                runOp("正在恢复默认名") {
                    withContext(Dispatchers.IO) {
                        var ok = 0
                        var skipped = 0
                        var fail = 0
                        var errMsg = ""
                        list.forEach { s ->
                            val f = File(s.path)
                            if (!f.exists()) {
                                fail++
                                if (errMsg.isEmpty()) errMsg = "文件不存在"
                                return@forEach
                            }
                            val target = FileOps.defaultNameOf(s)
                            if (target == f.name) { skipped++; return@forEach }
                            val e = FileOps.restoreDefault(s)
                            if (e == null) ok++ else { fail++; if (errMsg.isEmpty()) errMsg = e }
                        }
                        val sb = StringBuilder("恢复默认名：")
                        if (ok > 0) sb.append("已恢复 $ok 项") else sb.append("没有需要恢复的")
                        if (skipped > 0) sb.append(" · $skipped 项本来就是默认名")
                        if (fail > 0) sb.append(" · $fail 项失败（").append(errMsg).append("）")
                        sb.toString()
                    }
                }
            }
        )
    }

    // 单个压缩包：先问要查看内容还是重新压缩
    archiveChoice?.let { item ->
        AlertDialog(
            onDismissRequest = { archiveChoice = null },
            shape = RoundedCornerShape(22.dp),
            title = { Text(item.name, fontSize = 15.sp, maxLines = 2) },
            text = { Text("这个压缩包要做什么？", fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = {
                    archiveChoice = null
                    nav.push(Screen.ArchiveView(item.path))
                }) { Text("查看 / 解压内容") }
            },
            dismissButton = {
                TextButton(onClick = {
                    archiveChoice = null
                    compressItems = listOf(item)
                }) { Text("压缩成新包") }
            }
        )
    }

    if (showNewDoc) {
        val docDir = remember {
            try {
                File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOCUMENTS).absolutePath)
                    .takeIf { it.exists() || it.mkdirs() }
                    ?: File(android.os.Environment.getExternalStorageDirectory(), "Download")
            } catch (_: Throwable) {
                File(android.os.Environment.getExternalStorageDirectory(), "Download")
            }
        }
        NewDocDialog(
            initialDir = docDir,
            onDismiss = { showNewDoc = false },
            onCreate = { fullName, targetDir ->
                val (f, why) = FileOps.createFileEx(targetDir, fullName)
                if (f == null) {
                    // 不关弹窗：把系统的真实原因留在弹窗里，用户改个名字就能接着建
                    return@NewDocDialog why ?: "未知原因"
                }
                showNewDoc = false
                try {
                    android.widget.Toast.makeText(ctx, "已创建 ${f.name}", android.widget.Toast.LENGTH_SHORT).show()
                } catch (_: Throwable) {}
                run {
                    // 通知系统媒体库，别的分类/搜索也能立刻看到这个新文件
                    try {
                        android.media.MediaScannerConnection.scanFile(
                            ctx, arrayOf(f.absolutePath), null, null
                        )
                    } catch (_: Throwable) { }
                    val isDoc = TypeDetect.catOf(f.name) == Cat.DOC
                    com.luogen.filehub.data.LocalScan.invalidate()
                    // 新文件马上进列表，不用退出再进
                    patchLocal(
                        add = listOf(
                            FileItem(
                                path = f.absolutePath, name = f.name, size = f.length(),
                                modified = f.lastModified(), mime = TypeDetect.mimeOf(f.name)
                            )
                        )
                    )
                    AppState.countsDirty = true
                    if (isDoc) {
                        // 按时间排序，新建的就是最新的，直接出现在最上面
                        sortMode = SortMode.TIME
                        asc = false
                        Prefs.setSort(sortScope, sortMode, asc)
                        force++
                        scope.launch {
                            // 等媒体库把新文件收进去再刷一次，免得刚建完列表里还是旧的顺序
                            kotlinx.coroutines.delay(450)
                            force++
                            try { if (gridMode) gridState.animateScrollToItem(0) else listState.animateScrollToItem(0) } catch (_: Throwable) {}
                        }
                        toast = "已创建 ${f.name}"
                    } else {
                        force++
                        newDocTip = Triple(f.name, f.absolutePath, false)
                    }
                }
                null
            }
        )
    }

    newDocTip?.let { (name, path, _) ->
        AlertDialog(
            onDismissRequest = { newDocTip = null },
            shape = RoundedCornerShape(22.dp),
            title = { Text("已创建，但不在文档里") },
            text = {
                Column {
                    Text("「$name」的后缀不属于文档格式，所以它不会出现在文档列表里。", fontSize = 13.sp)
                    Spacer(Modifier.height(6.dp))
                    val cat = TypeDetect.catOf(name, "")
                    val catTitle = when (cat) {
                        Cat.IMAGE -> "图片"
                        Cat.VIDEO -> "视频"
                        Cat.AUDIO -> "音频"
                        Cat.DOC -> "文档"
                        Cat.APP -> if (name.substringAfterLast('.', "").lowercase() in APK_EXT)
                            "应用 · 安装包" else "应用"
                        Cat.ARCHIVE -> "压缩包"
                        else -> "我的文件"
                    }
                    val typeLabel = TypeDetect.labelOf(name, "", File(path))
                        .ifBlank {
                            name.substringAfterLast('.', "").uppercase().let { if (it.isBlank()) "未知文件" else "$it 文件" }
                        }
                    Text("它属于「$catTitle」分类，文件类型是「$typeLabel」。", fontSize = 12.sp, color = TextDim)
                    Spacer(Modifier.height(6.dp))
                    Text("到「$catTitle」里就能找到它；「我的文件」里也一直能看到。", fontSize = 12.sp, color = TextDim)
                    Spacer(Modifier.height(6.dp))
                    Text(path, fontSize = 10.sp, color = TextDim, maxLines = 3)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    newDocTip = null
                    openItem(ctx, nav, FileItem(path = path, name = name, mime = ""), listOf())
                }) { Text("去查看") }
            },
            dismissButton = { TextButton(onClick = { newDocTip = null }) { Text("知道了") } }
        )
    }

    archiveDone?.let { (msg, path) ->
        ArchiveDoneDialog(
            msg = msg,
            path = path,
            onView = {
                archiveDone = null
                nav.push(Screen.ArchiveView(path))
            },
            onDismiss = { archiveDone = null }
        )
    }

    encryptDone?.let { (msg, dir) ->
        EncryptDoneDialog(
            msg = msg,
            dir = dir,
            onView = {
                encryptDone = null
                nav.push(Screen.Browse(dir))
            },
            onDismiss = { encryptDone = null }
        )
    }

    encryptItems?.let { list ->
        EncryptFilesDialog(
            items = list,
            onDismiss = { encryptItems = null },
            onFinished = { msg, dir ->
                encryptItems = null
                selected = emptySet()
                AppState.markDataChanged()
                AppState.countsDirty = true
                force++
                encryptDone = msg to dir
            }
        )
    }

    convertItem?.let { one ->
        ConvertDialog(
            src = one,
            startDir = root,
            onDismiss = { convertItem = null },
            onOpenTarget = { p ->
                convertItem = null
                AppState.markDataChanged()
                AppState.countsDirty = true
                force++
                openItem(ctx, nav, FileItem(path = p, name = File(p).name, size = File(p).length()), emptyList())
            }
        )
    }

    compressItems?.let { list ->
        CompressDialog(
            items = list,
            startDir = root,
            onDismiss = { compressItems = null },
            onFinished = { msg, path ->
                compressItems = null
                selected = emptySet()
                AppState.markDataChanged()
                AppState.countsDirty = true
                force++
                archiveDone = msg to path
            }
        )
    }

    showInfo?.let { item ->
        if (!isFolder(item) && item.ext.lowercase() in setOf("apk", "xapk", "apks", "apkm")) {
            ApkDetailsDialog(item = item, onDismiss = { showInfo = null })
        } else {
            InfoDialog(
                title = item.label.ifEmpty { item.name },
                rows = infoRows(item),
                onCopy = {
                    clipboard.setText(AnnotatedString(it))
                    toast = "路径已复制"
                },
                onDismiss = { showInfo = null },
                folderToMeasure = if (isFolder(item)) File(item.path) else null
            )
        }
    }

    batchInstall?.let { apks ->
        BatchInstallDialog(
            apks = apks,
            onDismiss = { batchInstall = null },
            onFinished = {
                batchInstall = null
                selected = emptySet()
                AppState.markDataChanged()
                AppState.countsDirty = true
                force++
            }
        )
    }

    batchUninstall?.let { apps ->
        BatchUninstallDialog(
            apps = apps,
            onDismiss = { batchUninstall = null },
            onFinished = {
                batchUninstall = null
                selected = emptySet()
                AppState.markDataChanged()
                AppState.countsDirty = true
                force++
            }
        )
    }

    prog?.let { ProgressDialog(it.title, it.progress, it.msg) }

    toast?.let { t ->
        AlertDialog(
            onDismissRequest = { toast = null },
            shape = RoundedCornerShape(22),
            title = { Text("提示") },
            text = { Text(t) },
            confirmButton = { TextButton(onClick = { toast = null }) { Text("知道了") } }
        )
    }
}

private fun catTitle(cat: Cat, appTab: Int): String = when (cat) {
    Cat.APP -> if (appTab == 0) "应用 · 已安装" else "应用 · 安装包"
    else -> cat.title
}

private fun emptyText(cat: Cat): String = when (cat) {
    Cat.IMAGE -> "还没有扫描到图片"
    Cat.VIDEO -> "还没有扫描到视频"
    Cat.AUDIO -> "还没有扫描到音频"
    Cat.DOC -> "还没有扫描到文档"
    Cat.APP -> "没有找到安装包"
    Cat.ARCHIVE -> "还没有扫描到压缩包"
    Cat.FAV -> "还没有收藏任何文件"
    Cat.DOWNLOAD -> "最近没有下载记录"
    Cat.TRASH -> "回收站是空的"
    else -> "这里还没有内容"
}

/**
 * 这一行是不是当前在放的那一首：1=正在播放 2=暂停但停在这一首 0=不是。
 * 注意必须在每一行自己的组合里调用（读的是播放器的可变状态），这样切歌时那一行才会立刻重画。
 */
internal fun audioStateFor(path: String): Int {
    val cur = AudioHub.playlist.getOrNull(AudioHub.index) ?: return 0
    // 容器的解包副本与容器路径是同一首歌：按容器身份比较，否则返回列表后不会高亮
    val a = try { com.luogen.filehub.data.Lgx.containerOf(cur) } catch (_: Throwable) { cur }
    val b = try { com.luogen.filehub.data.Lgx.containerOf(path) } catch (_: Throwable) { path }
    val same = a == b
    if (!same) return 0
    return if (AudioHub.playing) 1 else 2
}

internal fun toggleSel(current: Set<String>, key: String, setter: (Set<String>) -> Unit) {
    setter(if (current.contains(key)) current - key else current + key)
}

private fun openByCat(
    ctx: Context,
    nav: NavStack,
    item: FileItem,
    siblings: List<FileItem>,
    cat: Cat,
    appTab: Int,
    toast: (String) -> Unit
) {
    if (cat == Cat.TRASH) {
        toast("点右侧菜单可还原 / 彻底删除")
        return
    }
    if (cat == Cat.APP) {
        if (appTab == 1) {
            // XAPK/APKS/APKM 不是普通 APK：直接交系统安装器必然解析失败。
            // 只有普通 .apk 仍走原来的系统安装流程；容器进我们自己的分包安装页。
            if (isApkContainer(item.path)) {
                nav.push(Screen.SplitInstall(item.path))
            } else {
                FileOps.installApkWhy(ctx, item.path)?.let { toast(it) }
            }
        } else {
            FileOps.launchApp(ctx, item.packageName)?.let { toast(it) }
        }
        return
    }
    if (item.isDir) {
        nav.push(Screen.Browse(item.path))
        return
    }
    openItem(ctx, nav, item, siblings)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GridCell(
    item: FileItem,
    badge: String? = null,
    audioState: Int = 0,
    selected: Boolean,
    selectionMode: Boolean,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onLongPress: () -> Unit
) {
    FastLongPress {
    Box(
        Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(12))
            .background(SurfaceDark)
            .combinedClickable(
                onClick = { if (selectionMode) onToggle() else onOpen() },
                onLongClick = { if (!selectionMode) onLongPress() }
            )
    ) {
        ThumbBox(Modifier.fillMaxSize(), item, corner = 12)
        if (!badge.isNullOrBlank() && !selectionMode) {
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(BrandBlue.copy(alpha = 0.92f))
                    .padding(horizontal = 5.dp, vertical = 1.5.dp)
            ) {
                Text(badge, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
        if (selectionMode) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(22.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (selected) BrandBlue else Color(0x66000000)),
                contentAlignment = Alignment.Center
            ) {
                if (selected) Icon(Icons.Filled.Check, null, tint = Color.White, modifier = Modifier.size(14.dp))
            }
        }
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(if (audioState > 0) BrandBlue.copy(alpha = 0.92f) else Color(0x99000000))
                .padding(horizontal = 6.dp, vertical = 4.dp)
        ) {
            Text(
                (if (audioState == 1) "▶ " else if (audioState == 2) "❚❚ " else "") + item.name,
                fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White
            )
        }
    }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ListCell(
    ctx: Context,
    nav: NavStack,
    item: FileItem,
    siblings: List<FileItem>,
    cat: Cat,
    appTab: Int,
    badge: String? = null,
    audioState: Int = 0,
    selected: Boolean,
    selectionMode: Boolean,
    onToggle: () -> Unit,
    onLongPress: () -> Unit,
    onInfo: (FileItem) -> Unit,
    onRename: (FileItem) -> Unit,
    onMsg: (String) -> Unit,
    onExtract: () -> Unit,
    onRefresh: () -> Unit,
    onPickInstall: ((FileItem) -> Unit)? = null,
    onRepack: ((FileItem) -> Unit)? = null,
    onBeforeOpen: () -> Unit = {}
) {
    var menu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val installed = cat == Cat.APP && appTab == 0

    FileRow(
        item = item,
        selected = selected,
        selectionMode = selectionMode,
        badge = badge,
        audioState = audioState,
        onClick = {
            if (selectionMode) onToggle()
            else {
                // 点下去的这一刻就把“我从哪一点进去的”记准，之后列表再怎么刷新都不会挪错
                onBeforeOpen()
                openByCat(ctx, nav, item, siblings, cat, appTab, onMsg)
            }
        },
        onLongClick = { if (!selectionMode) onLongPress() },
        trailing = {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, null, tint = TextDim) }
                if (menu) {
                    DropdownMenu(
                    expanded = menu,
                    onDismissRequest = { menu = false },
                    shape = RoundedCornerShape(16)
                ) {
                    DropdownMenuItem(text = { Text("详情") }, onClick = { menu = false; onInfo(item) })
                    if (installed) {
                        DropdownMenuItem(text = { Text("打开应用") }, onClick = {
                            menu = false
                            FileOps.launchApp(ctx, item.packageName)?.let { onMsg(it) }
                        })
                        DropdownMenuItem(text = { Text("提取安装包") }, onClick = { menu = false; onExtract() })
                        DropdownMenuItem(text = { Text("应用信息") }, onClick = {
                            menu = false
                            FileOps.openAppInfo(ctx, item.packageName)
                        })
                        DropdownMenuItem(text = { Text("卸载") }, onClick = {
                            menu = false
                            FileOps.uninstall(ctx, item.packageName)
                        })
                    } else if (cat == Cat.ARCHIVE) {
                        DropdownMenuItem(text = { Text("解压 / 查看内容") }, onClick = {
                            menu = false
                            nav.push(Screen.ArchiveView(item.path))
                        })
                        DropdownMenuItem(text = { Text("解压到 Download") }, onClick = {
                            menu = false
                            scope.launch {
                                onMsg("正在解压…")
                                val dest = File(
                                    android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
                                    item.name.substringBeforeLast('.').ifEmpty { item.name }
                                )
                                val r = try {
                                    withContext(Dispatchers.IO) { ArchiveUtil.extract(File(item.path), dest) }
                                } catch (e: ArchivePasswordRequired) {
                                    onMsg("这个压缩包已加密，请先进入压缩包页面输入密码后再解压")
                                    return@launch
                                } catch (t: Throwable) {
                                    onMsg("解压失败：${t.message ?: "未知原因"}")
                                    return@launch
                                }
                                onMsg(r.message)
                                onRefresh()
                            }
                        })
                    } else if (cat == Cat.APP && appTab == 1) {
                        DropdownMenuItem(text = { Text("安装") }, onClick = {
                            menu = false
                            if (isApkContainer(item.path)) nav.push(Screen.SplitInstall(item.path))
                            else onPickInstall?.invoke(item)
                        })
                        DropdownMenuItem(text = { Text("分享") }, onClick = { menu = false; FileOps.share(ctx, listOf(item)) })
                        DropdownMenuItem(text = { Text("移入回收站") }, onClick = {
                            menu = false
                            scope.launch {
                                val n = withContext(Dispatchers.IO) { FileOps.deleteToTrash(ctx, listOf(item)) }
                                onMsg(if (n > 0) "已移入回收站" else (FileOps.lastTrashError ?: "移入失败"))
                                onRefresh()
                            }
                        })
                    }
                    if (cat == Cat.TRASH) {
                        DropdownMenuItem(text = { Text("还原") }, onClick = {
                            menu = false
                            scope.launch {
                                val msg = withContext(Dispatchers.IO) {
                                    TrashStore.list(ctx).firstOrNull { it.id == item.id }?.let {
                                        TrashStore.restore(ctx, it) ?: "已还原"
                                    }
                                }
                                msg?.let { onMsg(it); onRefresh() }
                            }
                        })
                        DropdownMenuItem(text = { Text("彻底删除") }, onClick = {
                            menu = false
                            scope.launch {
                                val e = withContext(Dispatchers.IO) { TrashStore.list(ctx).firstOrNull { it.id == item.id } }
                                if (e == null) {
                                    onMsg("这条记录已经不在了")
                                } else {
                                    val ok = withContext(Dispatchers.IO) { TrashStore.deletePermanent(ctx, e) }
                                    onMsg(if (ok) "已彻底删除" else "删除失败：文件被占用或没有权限")
                                    onRefresh()
                                }
                            }
                        })
                    } else if (!installed) {
                        if (TypeDetect.catOf(item.name, item.mime) == Cat.AUDIO) {
                            DropdownMenuItem(text = { Text("加入播放列表") }, onClick = {
                                menu = false
                                val n = AudioHub.enqueue(listOf(item.path), ctx)
                                onMsg(if (n > 0) "已加入播放列表" else "这首歌已经在列表里了")
                            })
                        }
                        if (isApkFile(item.path) || isApkContainer(item.path)) {
                            DropdownMenuItem(text = { Text("改包共存 / 自定义") }, onClick = {
                                menu = false
                                onRepack?.invoke(item)
                            })
                        }
                        DropdownMenuItem(text = { Text("重命名") }, onClick = { menu = false; onRename(item) })
                        DropdownMenuItem(text = { Text("恢复默认名") }, onClick = {
                            menu = false
                            scope.launch {
                                val (err, wasDefault) = withContext(Dispatchers.IO) {
                                    val d = FileOps.defaultNameOf(item) == item.name
                                    FileOps.restoreDefault(item) to d
                                }
                                onMsg(err ?: if (wasDefault) "本来就是默认名字" else "已恢复默认名")
                                onRefresh()
                            }
                        })
                        DropdownMenuItem(text = { Text(if (Prefs.isFav(item.path)) "取消收藏" else "收藏") }, onClick = {
                            menu = false
                            onMsg(if (Prefs.toggleFav(item.path)) "已收藏" else "已取消收藏")
                            onRefresh()
                        })
                        DropdownMenuItem(text = { Text("分享") }, onClick = { menu = false; FileOps.share(ctx, listOf(item)) })
                        DropdownMenuItem(text = { Text("复制路径") }, onClick = {
                            menu = false
                            clipboard.setText(AnnotatedString(item.path))
                            onMsg("路径已复制")
                        })
                        DropdownMenuItem(text = { Text("移入回收站") }, onClick = {
                            menu = false
                            scope.launch {
                                val n = withContext(Dispatchers.IO) { FileOps.deleteToTrash(ctx, listOf(item)) }
                                onMsg(if (n > 0) "已移入回收站" else (FileOps.lastTrashError ?: "移入失败"))
                                onRefresh()
                            }
                        })
                    }
                }
                }
            }
        }
    )
}

@Composable
internal fun ActionPanel(actions: List<ActionSpec>) {
    Surface(color = SurfaceDark, shadowElevation = 8.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp)) {
            actions.chunked(5).forEach { rowActions ->
                Row(Modifier.fillMaxWidth()) {
                    rowActions.forEach { act ->
                        Column(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12))
                                .clickable(onClick = act.run)
                                .padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(act.icon, null, tint = BrandBlue, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.height(3.dp))
                            Text(act.label, fontSize = 10.sp, color = TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    repeat(5 - rowActions.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

private fun infoRows(item: FileItem): List<Pair<String, String>> {
    val rows = ArrayList<Pair<String, String>>()
    val folder = isFolder(item)
    val installedApp = isAppPackageEntry(item)
    if (installedApp) {
        // 已安装应用：包名最后一段只是反向域名，不是扩展名，这里绝不显示成扩展名
        rows.add("应用名" to item.label.ifEmpty { item.name })
        rows.add("包名" to item.packageName)
        if (item.versionName.isNotEmpty()) rows.add("版本" to item.versionName)
        rows.add("大小" to item.size.toSizeText())
        rows.add("类型" to "已安装应用（Android App）")
        if (item.installTime > 0) rows.add("安装时间" to item.installTime.toFullTime())
        if (item.updateTime > 0 && item.updateTime != item.installTime) rows.add("最近更新" to item.updateTime.toFullTime())
        if (item.extra.isNotEmpty()) rows.add("来源" to item.extra)
        if (item.path.isNotEmpty()) rows.add("安装包路径" to item.path)
        return rows
    }
    rows.add("名称" to item.name)
    if (item.label.isNotEmpty() && item.label != item.name) rows.add("应用名" to item.label)
    if (item.packageName.isNotEmpty()) rows.add("包名" to item.packageName)
    if (item.versionName.isNotEmpty()) rows.add("版本" to item.versionName)
    rows.add("大小" to if (folder) "文件夹（不统计总大小）" else item.size.toSizeText())
    if (item.modified > 0) rows.add("修改时间" to item.modified.toFullTime())
    if (!folder && item.ext.isNotEmpty()) rows.add("扩展名" to item.ext.uppercase())
    if (!folder) {
        // 后缀被改过但内容是标准音频：显示真实内容，播放照常走
        try {
            val real = com.luogen.filehub.data.DrmAudio.contentFormat(File(item.path))
            val spoken = real.orEmpty()
            if (spoken.isNotBlank() && !spoken.split('/').first().equals(item.ext.uppercase(), true)) {
                rows.add("实际内容" to "$spoken（按文件头实测；后缀写 ${item.ext.uppercase()}，照常按音频播放）")
            }
        } catch (_: Throwable) {}
        val drm = try { com.luogen.filehub.data.DrmAudio.probe(item.name, File(item.path)) } catch (_: Throwable) { null }
        if (drm != null && drm.locked) {
            rows.add("格式（实测）" to drm.display)
            rows.add("说明" to "后缀写着 ${item.ext.uppercase()}，但文件头不是标准 ${item.ext.uppercase()}：外面套了加密壳，只能 ${drm.vendor} 官方客户端解")
        }
    }
    rows.add(
        "文件类型" to when {
            folder -> "文件夹"
            item.ext == "apk" -> "APK 安装包（单包，交给系统安装器）"
            item.ext == "xapk" -> "XAPK 分包安装包（ZIP 容器，可能含多个 APK / OBB）"
            item.ext == "apks" -> "APKS 分包安装包（Android App Bundle 的 .apks 集合）"
            item.ext == "apkm" -> "APKM 分包安装包（APKMirror 的分包容器）"
            else -> TypeDetect.labelOf(item.name, item.mime, if (item.path.isNotEmpty()) File(item.path) else null)
        }
    )
    if (item.path.isNotEmpty()) rows.add("完整路径" to item.path)
    val f = File(item.path)
    // APK/XAPK 本身是 ZIP 容器，做“文件头识别”只会得出 ZIP，反而误导，直接跳过
    val skipMagic = folder || item.ext in setOf("apk", "xapk", "apks", "apkm", "aab")
    if (!skipMagic && f.exists() && f.isFile) {
        val magic = TypeDetect.detectByMagic(f)
        rows.add("文件头识别" to TypeDetect.magicLabel(item.name, magic))
        TypeDetect.containerNote(item.name, magic)?.let { rows.add("说明" to it) }
        TypeDetect.mismatchHint(f)?.let { rows.add("提示" to it) }
    }
    if (item.extra.isNotEmpty()) rows.add("备注" to item.extra)
    return rows
}
