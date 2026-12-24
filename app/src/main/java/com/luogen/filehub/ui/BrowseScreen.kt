package com.luogen.filehub.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.AudioHub
import com.luogen.filehub.data.DateSearch
import com.luogen.filehub.data.FileOps
import com.luogen.filehub.data.FileRepo
import com.luogen.filehub.data.Prefs
import com.luogen.filehub.data.Sorter
import com.luogen.filehub.model.Cat
import com.luogen.filehub.model.FileItem
import com.luogen.filehub.model.SortMode
import com.luogen.filehub.model.toSizeText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun BrowseScreen(
    ctx: Context,
    nav: NavStack,
    repo: FileRepo,
    dirPath: String,
    stateKey: String = "browse:" + dirPath
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    val startPath = dirPath
    val startDir = File(dirPath)
    val restored = AppState.browseCurrent(stateKey, dirPath)
    val initialDir = File(restored).takeIf {
        it.exists() && (it.absolutePath == startDir.absolutePath ||
            it.absolutePath.startsWith(startDir.absolutePath.trimEnd('/') + "/"))
    } ?: startDir
    var current by remember(stateKey) { mutableStateOf(initialDir) }
    var items by remember { mutableStateOf<List<FileItem>>(emptyList()) }
    var query by remember(stateKey) { mutableStateOf(AppState.browseQuery(stateKey, initialDir.absolutePath)) }
    // 目录浏览用自己的排序，不跟分类页互相影响
    var sortMode by remember { mutableStateOf(Prefs.sortMode("browse")) }
    var asc by remember { mutableStateOf(Prefs.sortAsc("browse")) }
    // 勾选放进全局池：换搜索词、进别的文件夹都保留，收集齐了一次性操作
    val picked = AppState.picked
    var refresh by remember { mutableStateOf(0) }
    var showNewFolder by remember { mutableStateOf(false) }
    var showNewFile by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var showRename by remember { mutableStateOf<FileItem?>(null) }
    var showDelete by remember { mutableStateOf(false) }
    var showCopy by remember { mutableStateOf(false) }
    var batchInstall by remember { mutableStateOf<List<FileItem>?>(null) }
    var showMove by remember { mutableStateOf(false) }
    var showInfo by remember { mutableStateOf<FileItem?>(null) }
    var compressItems by remember { mutableStateOf<List<FileItem>?>(null) }
    var convertItem by remember { mutableStateOf<FileItem?>(null) }
    var encryptItems by remember { mutableStateOf<List<FileItem>?>(null) }
    var encryptDone by remember { mutableStateOf<Pair<String, String>?>(null) }
    var archiveChoice by remember { mutableStateOf<FileItem?>(null) }
    var archiveDone by remember { mutableStateOf<Pair<String, String>?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    var prog by remember { mutableStateOf<Prog?>(null) }
    var loading by remember { mutableStateOf(false) }
    var loadedPath by remember { mutableStateOf("") }
    var showSpinner by remember { mutableStateOf(false) }
    val browseCache = remember { HashMap<String, List<FileItem>>() }
    var sortExpanded by remember { mutableStateOf(false) }
    val rootPath = android.os.Environment.getExternalStorageDirectory().absolutePath
    var volumes by remember { mutableStateOf<List<com.luogen.filehub.model.VolumeInfo>>(emptyList()) }
    LaunchedEffect(current.absolutePath) {
        volumes = withContext(Dispatchers.IO) { try { repo.volumes() } catch (_: Throwable) { emptyList() } }
    }
    // 搜索框里贴的是一条真实路径：文件就显示这个文件，文件夹就把它里面的内容全列出来
    var pathItems by remember { mutableStateOf<List<FileItem>>(emptyList()) }
    var pathNote by remember { mutableStateOf("") }
    var pathMode by remember { mutableStateOf(false) }
    LaunchedEffect(query, refresh, AppState.dataVersion) {
        val pr = if (PathJump.looksLikePath(query)) withContext(Dispatchers.IO) { PathProbe.probe(query) } else null
        val hit = pr?.takeIf { it.kind == PathProbe.FILE || it.kind == PathProbe.DIR }
        pathItems = hit?.items ?: emptyList()
        pathNote = pr?.note ?: ""
        pathMode = hit != null
    }
    // 每个文件夹一个独立滚动状态，进入新目录不会带着上个目录的位置跳一下
    val scrollKey = if (query.isNotBlank()) "browse:search:" + current.absolutePath
    else "browse:" + current.absolutePath
    // 同一个文件夹复用同一个滚动状态对象：返回时位置不偏不跳
    val listState = remember(scrollKey) { AppState.listStateOf(scrollKey) }
    var firstSortEffect by remember { mutableStateOf(true) }
    var prevQuery by remember { mutableStateOf(query) }
    LaunchedEffect(sortMode, asc, query) {
        if (firstSortEffect) {
            firstSortEffect = false
            prevQuery = query
            return@LaunchedEffect
        }
        val cleared = query.isBlank() && prevQuery.isNotBlank()
        prevQuery = query
        if (cleared) return@LaunchedEffect
        try { listState.scrollToItem(0) } catch (_: Throwable) {}
    }


    fun saveQuery() = AppState.setBrowseQuery(stateKey, current.absolutePath, query)

    // 切目录：先把当前目录的搜索词存起来，再把目标目录上次的搜索词恢复出来
    fun goTo(dir: File) {
        saveQuery()
        // 换文件夹不再清勾选：就是要在不同文件夹里凑齐文件再一起操作
        val q = AppState.browseQuery(stateKey, dir.absolutePath)
        query = q
        current = dir
        AppState.setBrowseCurrent(stateKey, dir.absolutePath)
    }

    fun goParent() {
        val parent = current.parentFile ?: return
        saveQuery()
        val q = AppState.browseQuery(stateKey, parent.absolutePath)
        query = q
        current = parent
        AppState.setBrowseCurrent(stateKey, parent.absolutePath)
    }

    LaunchedEffect(stateKey, current.absolutePath) {
        AppState.setBrowseCurrent(stateKey, current.absolutePath)
    }

    // 勾选态是当前页面状态：池里有勾选不代表一进来就是复选框模式
    val selMode = AppState.selMode
    var showPicked by remember { mutableStateOf(false) }
    // 勾选被清空时自动退出勾选态（全局状态，进文件夹/换页面都保持）
    LaunchedEffect(picked.size) { if (picked.isEmpty()) AppState.exitSel() }

    // 系统返回键：退出勾选 → 清搜索 → 上一级目录 → 退出，绝不从深层直接跳回总目录
    BackHandler(enabled = !LocalPageCovered.current) {
        when {
            selMode -> AppState.exitSel()
            query.isNotBlank() -> {
                AppState.setBrowseQuery(stateKey, current.absolutePath, "")
                query = ""
            }
            current.absolutePath != startPath && current.absolutePath != rootPath && current.parentFile != null ->
                goParent()
            else -> nav.pop()
        }
    }

    // 先秒出上次看过的同一文件夹缓存，再后台刷新；绝不先清空 -> 不再闪白/闪空
    LaunchedEffect(current.absolutePath) {
        showSpinner = false
        delay(220)
        if (loadedPath != current.absolutePath) showSpinner = true
    }
    LaunchedEffect(AppState.dataVersion) {
        // 任何地方下载/删除/移动/新建后，目录缓存立即作废
        browseCache.clear()
        refresh++
    }

    LaunchedEffect(current.absolutePath, refresh, AppState.dataVersion) {
        val path = current.absolutePath
        val changedDir = loadedPath != path
        if (changedDir) {
            val hit = browseCache[path]
            if (hit != null) {
                items = hit
                loadedPath = path
                loading = false
            } else {
                loading = true
            }
        }
        val loaded = withContext(Dispatchers.IO) { try { repo.listDir(current) } catch (_: Throwable) { emptyList() } }
        if (loaded.isNotEmpty() || changedDir) browseCache[path] = loaded
        items = loaded
        loadedPath = path
        loading = false
        showSpinner = false

    }
    // 当前文件夹有增删改名时自动刷新，不用手动点刷新
    DisposableEffect(current.absolutePath) {
        val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
        val obs = try {
            object : android.os.FileObserver(
                current.absolutePath,
                CREATE or DELETE or MOVED_TO or MOVED_FROM or MODIFY or CLOSE_WRITE
            ) {
                override fun onEvent(event: Int, path: String?) {
                    mainHandler.post { refresh++ }
                }
            }.also { it.startWatching() }
        } catch (_: Throwable) { null }
        onDispose { try { obs?.stopWatching() } catch (_: Throwable) {} }
    }

    val searchDate = remember(query) { DateSearch.parse(query.trim()) }
    val display = remember(items, query, sortMode, asc, pathItems, pathMode, searchDate) {
        if (pathMode) pathItems
        else {
            val f = if (query.isBlank()) items
            else items.filter { DateSearch.matches(it, query, searchDate) }
            Sorter.sort(f, sortMode, asc, dirsFirst = true)
        }
    }

    // ---- 进出位置归位：滚动时持续记“第一眼看到的那一项”，返回按项找回 ----
    val curDisplay by rememberUpdatedState(display)
    var restoring by remember(scrollKey) { mutableStateOf(AppState.anchorOf(scrollKey) != null) }
    fun headCount() = if (current.absolutePath == rootPath) volumes.count { it.removable } else 0
    fun saveAnchorNow() {
        if (restoring) return
        try {
            val idx = listState.firstVisibleItemIndex
            val off = listState.firstVisibleItemScrollOffset
            val k = curDisplay.getOrNull(idx - headCount())?.key ?: return
            // 停在最顶（连文件夹顶部的卷标卡都没滑走）就记“顶部”，新文件插到前面也继续留在顶
            val atTop = idx == 0 && off < 24
            AppState.keepAnchor(scrollKey, AppState.ListAnchor(k, off, false, idx, "", atTop))
        } catch (_: Throwable) {}
    }
    LaunchedEffect(scrollKey) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { saveAnchorNow() }
    }
    DisposableEffect(scrollKey) { onDispose { saveAnchorNow() } }
    var anchorDone by remember(scrollKey) { mutableStateOf(false) }
    LaunchedEffect(scrollKey, display.size, loading, loadedPath) {
        if (anchorDone) return@LaunchedEffect
        if (loading || display.isEmpty()) return@LaunchedEffect
        anchorDone = true
        val a = AppState.anchorOf(scrollKey)
        if (a == null) {
            restoring = false
            return@LaunchedEffect
        }
        if (a.atTop) {
            // 离开时在顶上，回来还在顶上；不能因为多了一个新文件就落到第二条
            try { listState.scrollToItem(0, 0) } catch (_: Throwable) {}
            restoring = false
            return@LaunchedEffect
        }
        val idx = curDisplay.indexOfFirst { it.key == a.key }
        if (idx < 0) {
            restoring = false
            return@LaunchedEffect
        }
        val curIdx = listState.firstVisibleItemIndex
        val curOff = listState.firstVisibleItemScrollOffset
        val already = curDisplay.getOrNull(curIdx - headCount())?.key == a.key && curOff == a.offset
        if (!already) {
            try { listState.scrollToItem(idx + headCount(), a.offset) } catch (_: Throwable) {}
        }
        restoring = false
    }
    val selItems = remember(picked.size, display) { picked.values.toList() }

    fun runOp(title: String, block: suspend (p: (Float, String) -> Unit) -> String) {
        scope.launch {
            prog = Prog(title, null, "准备中…")
            val msg = try { block { p, m -> prog = Prog(title, p, m) } } catch (t: Throwable) { "失败：${t.message}" }
            prog = null
            toast = msg
            AppState.markDataChanged()
            AppState.pickClear()
        }
    }

    Scaffold(
        containerColor = BgDeep,
        topBar = {
            Column(Modifier.background(SurfaceDark)) {
                TopAppBar(
                    title = {
                        Column {
                            val title = if (current.absolutePath == android.os.Environment.getExternalStorageDirectory().absolutePath ||
                                current.absolutePath == "/sdcard" || current.absolutePath == "/storage/emulated/0"
                            ) "内部存储" else current.name.ifEmpty { "内部存储" }
                            Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Text(current.absolutePath, fontSize = 11.sp, color = TextDim, maxLines = 1)
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = {
                            if (selMode) AppState.exitSel()
                            else if (query.isNotBlank()) {
                                AppState.setBrowseQuery(stateKey, current.absolutePath, "")
                                query = ""
                            }
                            else if (current.absolutePath != startPath && current.absolutePath != rootPath && current.parentFile != null) {
                                goParent()
                            } else {
                                nav.pop()
                            }
                        }) { Icon(Icons.Filled.ArrowBack, null, tint = TextMain) }
                    },
                    actions = {
                        if (picked.isNotEmpty()) IconButton(onClick = { showPicked = true }) {
                            Icon(Icons.Filled.FactCheck, null, tint = if (selMode) TextMain else BrandBlue)
                        }
                        if (selMode) IconButton(onClick = {
                            if (display.isNotEmpty() && display.all { picked.containsKey(it.key) }) AppState.pickClear()
                            else AppState.pickAdd(display)
                        }) { Icon(Icons.Filled.Checklist, null, tint = TextMain) }
                        Box {
                            IconButton(onClick = { sortExpanded = true }) { Icon(Icons.Filled.Sort, null, tint = TextMain) }
                            DropdownMenu(expanded = sortExpanded, onDismissRequest = { sortExpanded = false }, shape = RoundedCornerShape(16)) {
                                SortMode.values().forEach { m ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(m.title + if (sortMode == m) (if (asc) " ↑" else " ↓") else "",
                                                fontWeight = if (sortMode == m) FontWeight.Bold else FontWeight.Normal)
                                        },
                                        onClick = {
                                            if (sortMode == m) asc = !asc else { sortMode = m; asc = false }
                                            Prefs.setSort("browse", sortMode, asc)
                                            sortExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                        IconButton(onClick = { refresh++; toast = "已刷新" }) { Icon(Icons.Filled.Refresh, null, tint = TextMain) }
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
                                AppState.setBrowseQuery(stateKey, current.absolutePath, it)
                            },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = TextMain, fontSize = 13.sp)
                        )
                        if (query.isEmpty()) Text("文件名、今天、2026-08-28…", color = TextDim, fontSize = 13.sp)
                    }
                    if (query.isNotEmpty()) {
                        Icon(Icons.Filled.Close, null, tint = TextDim, modifier = Modifier.size(17.dp).clickable {
                            query = ""
                            AppState.setBrowseQuery(stateKey, current.absolutePath, "")
                        })
                    }
                }
                if (query.isNotBlank()) PathJumpBar(nav, query, Cat.FILE)
                if (query.isNotBlank() && pathNote.isNotEmpty()) PathHintBar(pathNote)
                if (query.isNotBlank()) {
                    SearchIntentBar(raw = query, localCount = display.size) { hit ->
                        val url = when (hit) {
                            is com.luogen.filehub.data.SearchIntent.Result.Url -> hit.url
                            is com.luogen.filehub.data.SearchIntent.Result.Search -> hit.url
                        }
                        nav.push(Screen.WebUrl(url))
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
        },
        floatingActionButton = {
            Column {
                if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 600) {
                    SmallFloatingActionButton(
                        onClick = { scope.launch { listState.animateScrollToItem(0) } },
                        containerColor = SurfaceDark, contentColor = BrandBlue
                    ) { Icon(Icons.Filled.VerticalAlignTop, null) }
                    Spacer(Modifier.height(8.dp))
                }
                SmallFloatingActionButton(onClick = { newName = ""; showNewFile = true }) {
                    Icon(Icons.Filled.NoteAdd, null)
                }
                Spacer(Modifier.height(8.dp))
                FloatingActionButton(onClick = { newName = ""; showNewFolder = true }) {
                    Icon(Icons.Filled.CreateNewFolder, null)
                }
            }
        },
        bottomBar = {
            if (selMode && picked.isNotEmpty()) {
                // 只要选中的全是 apk，就多一个「安装」：单个/多个都行，进去再选手动还是自动
                val allApk = selItems.isNotEmpty() && selItems.all { it.name.lowercase().endsWith(".apk") }
                val insAction = if (allApk) listOf(
                    ActionSpec("安装", Icons.Filled.Android) { batchInstall = selItems }
                ) else emptyList()
                val apkView = singleApk(selItems)?.let { one ->
                    ActionSpec("查看包内", Icons.Filled.Inventory2) { nav.push(Screen.ArchiveView(one.path)) }
                }
                ActionPanel(
                    insAction + listOfNotNull(apkView) + listOf(
                        ActionSpec("加入列表", Icons.Filled.PlaylistAdd) {
                            val audio = selItems.filter { com.luogen.filehub.data.TypeDetect.catOf(it.name, it.mime) == Cat.AUDIO }
                            if (audio.isEmpty()) toast = "选中的文件里没有音频"
                            else {
                                val n = AudioHub.enqueue(audio.map { it.path }, ctx)
                                toast = if (n > 0) "已加入 $n 首到播放列表" else "这些歌已经在列表里了"
                                AppState.pickClear()
                            }
                        },
                        ActionSpec("分享", Icons.Filled.Share) { FileOps.share(ctx, selItems) },
                        ActionSpec("复制", Icons.Filled.ContentCopy) { showCopy = true },
                        ActionSpec("移动", Icons.Filled.DriveFileMove) { showMove = true },
                        ActionSpec("删除", Icons.Filled.Delete) { showDelete = true },
                        ActionSpec("重命名", Icons.Filled.DriveFileRenameOutline) {
                            if (selItems.size == 1) showRename = selItems[0]
                            else toast = "多选时请到对应分类里做批量重命名"
                        },
                        ActionSpec("收藏", Icons.Filled.Bookmark) {
                            selItems.forEach { Prefs.toggleFav(it.path) }
                            AppState.markDataChanged()
                            AppState.countsDirty = true
                            toast = "已更新收藏"
                            AppState.pickClear()
                        },
                        ActionSpec(
                            if (selItems.size == 1 && isArchiveFile(selItems[0])) "查看 / 解压 / 压缩" else "压缩",
                            Icons.Filled.FolderZip
                        ) {
                            if (selItems.size == 1 && isArchiveFile(selItems[0])) archiveChoice = selItems[0]
                            else compressItems = selItems
                        },
                        ActionSpec("转换 / 打包", Icons.Filled.SwapHoriz) {
                            if (selItems.size == 1) convertItem = selItems[0]
                            else toast = "一次转换一个文件；多选请先只选一个"
                        },
                        ActionSpec("加密文件", Icons.Filled.Lock) { encryptItems = selItems },
                        ActionSpec("详情", Icons.Filled.Info) { if (selItems.size == 1) showInfo = selItems[0] },
                        ActionSpec("清空选择", Icons.Filled.Clear) { AppState.pickClear() }
                    )
                )
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            val ready = loadedPath == current.absolutePath
            if (!ready) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (showSpinner) CircularProgressIndicator(color = BrandBlue)
                }
            } else if (display.isEmpty()) {
                EmptyView(
                    when {
                        pathMode -> pathNote.ifEmpty { "这个文件夹是空的" }
                        pathNote.isNotEmpty() -> pathNote
                        query.isNotEmpty() -> "没有匹配项"
                        else -> "这个文件夹是空的"
                    }
                )
            } else {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    if (current.absolutePath == rootPath) {
                        val extraVols = volumes.filter { it.removable }
                        items(count = extraVols.size, key = { "vol_" + extraVols[it].path }) { idx ->
                            val v = extraVols[idx]
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable { goTo(File(v.path)) }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    Modifier.size(44.dp).background(BrandBlue.copy(alpha = 0.12f), RoundedCornerShape(10.dp)),
                                    contentAlignment = Alignment.Center
                                ) { Icon(Icons.Filled.Usb, null, tint = BrandBlue, modifier = Modifier.size(24.dp)) }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(v.name, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                    Text(
                                        if (v.total > 0) "U盘 · 剩余 ${v.free.toSizeText()} / 共 ${v.total.toSizeText()}" else "U盘",
                                        fontSize = 11.sp, color = TextDim
                                    )
                                }
                                Icon(Icons.Filled.ChevronRight, null, tint = TextDim, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    items(count = display.size, key = { display[it].key }) { idx ->
                        val item = display[idx]
                        var menu by remember { mutableStateOf(false) }
                        FileRow(
                            item = item,
                            selected = picked.containsKey(item.key),
                            selectionMode = selMode,
                            onClick = {
                                when {
                                    // 勾选态下点文件夹照样能进去看，不会因为“有勾选”就点不动
                                    item.isDir -> goTo(File(item.path))
                                    selMode -> AppState.pickToggle(item)
                                    item.path.endsWith(".apk", true) -> {
                                        // 单点 = 普通安装，交给系统安装器正常流程
                                        FileOps.installApkWhy(ctx, item.path)?.let { toast = it }
                                    }
                                    else -> openItem(ctx, nav, item, display)
                                }
                            },
                            onLongClick = {
                                AppState.enterSel()
                                if (picked.containsKey(item.key)) AppState.pickToggle(item) else AppState.pickAdd(listOf(item))
                            },
                            trailing = {
                                Box {
                                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, null, tint = TextDim) }
                                    if (menu) {
                                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                        DropdownMenuItem(text = { Text("详细信息") }, onClick = { menu = false; showInfo = item })
                                        if (!item.isDir && com.luogen.filehub.data.TypeDetect.catOf(item.name, item.mime) == Cat.AUDIO) {
                                            DropdownMenuItem(text = { Text("加入播放列表") }, onClick = {
                                                menu = false
                                                val n = AudioHub.enqueue(listOf(item.path), ctx)
                                                toast = if (n > 0) "已加入播放列表" else "这首歌已经在列表里了"
                                            })
                                        }
                                        DropdownMenuItem(text = { Text("重命名") }, onClick = { menu = false; showRename = item })
                                        DropdownMenuItem(text = { Text("恢复默认名") }, onClick = {
                                            menu = false
                                            val wasDefault = FileOps.defaultNameOf(item) == item.name
                                            val err = FileOps.restoreDefault(item)
                                            toast = err ?: if (wasDefault) "本来就是默认名字" else "已恢复默认名"
                                            AppState.markDataChanged()
                                        })
                                        DropdownMenuItem(text = { Text(if (Prefs.isFav(item.path)) "取消收藏" else "收藏") }, onClick = {
                                            menu = false
                                            toast = if (Prefs.toggleFav(item.path)) "已收藏" else "已取消收藏"
                                            AppState.markDataChanged()
                                            AppState.countsDirty = true
                                        })
                                        DropdownMenuItem(text = { Text("复制路径") }, onClick = {
                                            menu = false
                                            clipboard.setText(AnnotatedString(item.path))
                                            toast = "路径已复制"
                                        })
                                        DropdownMenuItem(text = { Text("移入回收站") }, onClick = {
                                            menu = false
                                            toast = if (FileOps.deleteToTrash(ctx, listOf(item)) > 0) "已移入回收站" else (FileOps.lastTrashError ?: "移入失败")
                                            AppState.markDataChanged()
                                        })
                                        if (current.absolutePath != rootPath && current.parentFile != null) {
                                            DropdownMenuItem(text = { Text("上一级") }, onClick = {
                                                menu = false
                                                current.parentFile?.let { current = it }
                                                AppState.countsDirty = true
                                            })
                                        }
                                    }
                                    }
                                }
                            }
                        )
                    }
                    item { Spacer(Modifier.height(80.dp)) }
                }
            }
        }
    }

    if (showNewFolder || showNewFile) {
        val isFolder = showNewFolder
        val focus = remember { FocusRequester() }
        val keyboard = LocalSoftwareKeyboardController.current
        LaunchedEffect(Unit) {
            focus.requestFocus()
            keyboard?.show()
        }
        AlertDialog(
            onDismissRequest = { showNewFolder = false; showNewFile = false },
            shape = RoundedCornerShape(22.dp),
            title = { Text(if (isFolder) "新建文件夹" else "新建文件") },
            text = {
                Column {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                        placeholder = { Text(if (isFolder) "输入文件夹名" else "输入文件名，如 note.txt", fontSize = 14.sp) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { keyboard?.hide() }),
                        shape = RoundedCornerShape(14.dp)
                    )
                    if (!isFolder) {
                        Spacer(Modifier.height(6.dp))
                        Text("文本类文件创建后可直接编辑；其他类型会创建空文件", fontSize = 11.sp, color = TextDim)
                    }
                    val problem = if (newName.isBlank()) null else FileOps.nameProblem(current, newName, isFolder)
                    if (problem != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(problem, fontSize = 11.sp, color = DangerRed)
                    } else if (newName.isNotBlank()) {
                        val warn = FileOps.nameSoftWarning(newName)
                        if (warn != null) {
                            Spacer(Modifier.height(6.dp))
                            Text(warn, fontSize = 11.sp, color = TextDim)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = newName.isNotBlank(),
                    onClick = {
                        val (f, why) = if (isFolder) FileOps.createFolderEx(current, newName)
                        else FileOps.createFileEx(current, newName)
                        if (f != null) {
                            showNewFolder = false; showNewFile = false; newName = ""
                            toast = if (isFolder) "已创建文件夹 ${f.name}" else "已创建文件 ${f.name}"
                            AppState.markDataChanged()
                            if (!isFolder && com.luogen.filehub.data.TypeDetect.catOf(f.name) == Cat.DOC) nav.push(Screen.TextView(f.absolutePath))
                        } else {
                            toast = "创建失败：${why ?: "未知原因"}"
                        }
                    }
                ) { Text("创建") }
            },
            dismissButton = { TextButton(onClick = { showNewFolder = false; showNewFile = false; newName = "" }) { Text("取消") } }
        )
    }

    batchInstall?.let { apks ->
        BatchInstallDialog(
            apks = apks,
            onDismiss = { batchInstall = null },
            onFinished = {
                batchInstall = null
                AppState.pickClear()
                AppState.markDataChanged()
                AppState.countsDirty = true
                refresh++
            }
        )
    }

    showRename?.let { item ->
        RenameDialog(initial = item.name, onDismiss = { showRename = null }, onConfirm = { nn ->
            showRename = null
            scope.launch {
                val err = withContext(Dispatchers.IO) { FileOps.rename(item, nn) }
                toast = err ?: "已重命名"
                AppState.markDataChanged()
            }
        })
    }

    if (showDelete) {
        ConfirmDialog(
            title = "移入回收站",
            text = "选中的 ${selItems.size} 项会被移到回收站。",
            confirmText = "移入回收站",
            danger = true,
            onDismiss = { showDelete = false },
            onConfirm = {
                val list = selItems
                runOp("正在移入回收站") {
                    withContext(Dispatchers.IO) {
                        run {
                            val n = FileOps.deleteToTrash(ctx, list)
                            if (n > 0) "已移入回收站 $n 项" else (FileOps.lastTrashError ?: "移入失败")
                        }
                    }
                }
            }
        )
    }

    if (showCopy) {
        DestPickerDialog(
            title = "复制到",
            startDir = current.absolutePath,
            volumes = remember { try { repo.volumes() } catch (_: Throwable) { emptyList() } },
            onDismiss = { showCopy = false },
            onPick = { dest ->
                showCopy = false
                val list = selItems
                runOp("正在复制") { p ->
                    withContext(Dispatchers.IO) {
                        val ok = FileOps.copy(list, File(dest)) { d, t, n -> p(if (t > 0) d.toFloat() / t else 0f, n) }
                        "已复制 $ok 项" + (FileOps.lastOpError?.let { "（$it）" } ?: "")
                    }
                }
            }
        )
    }

    if (showMove) {
        DestPickerDialog(
            title = "移动到",
            startDir = current.absolutePath,
            volumes = remember { try { repo.volumes() } catch (_: Throwable) { emptyList() } },
            onDismiss = { showMove = false },
            onPick = { dest ->
                showMove = false
                val list = selItems
                runOp("正在移动") { p ->
                    withContext(Dispatchers.IO) {
                        val ok = FileOps.move(list, File(dest)) { d, t, n -> p(if (t > 0) d.toFloat() / t else 0f, n) }
                        "已移动 $ok 项" + (FileOps.lastOpError?.let { "（$it）" } ?: "")
                    }
                }
            }
        )
    }

    convertItem?.let { one ->
        ConvertDialog(
            src = one,
            startDir = dirPath,
            onDismiss = { convertItem = null },
            onOpenTarget = { p ->
                convertItem = null
                AppState.markDataChanged()
                AppState.countsDirty = true
                refresh++
                openItem(ctx, nav, FileItem(path = p, name = File(p).name, size = File(p).length()), emptyList())
            }
        )
    }

    compressItems?.let { list ->
        CompressDialog(
            items = list,
            startDir = current.absolutePath,
            onDismiss = { compressItems = null },
            onFinished = { msg, path ->
                compressItems = null
                AppState.pickClear()
                refresh++
                AppState.markDataChanged()
                AppState.countsDirty = true
                archiveDone = msg to path
            }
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
                AppState.pickClear()
                refresh++
                AppState.markDataChanged()
                AppState.countsDirty = true
                encryptDone = msg to dir
            }
        )
    }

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

    showInfo?.let { item ->
        if (!isFolder(item) && item.ext.lowercase() in setOf("apk", "xapk", "apks", "apkm")) {
            ApkDetailsDialog(item = item, onDismiss = { showInfo = null })
        } else {
            InfoDialog(title = item.name, rows = listOf(
                "名称" to item.name,
                "大小" to if (isFolder(item)) "文件夹（不统计总大小）" else item.size.toSizeText(),
                "路径" to item.path,
                "类型" to if (isFolder(item)) "文件夹" else com.luogen.filehub.data.TypeDetect.labelOf(item.name, item.mime, if (item.path.isNotEmpty()) java.io.File(item.path) else null),
                "分类" to if (isFolder(item)) "文件夹" else com.luogen.filehub.data.TypeDetect.catOfFile(java.io.File(item.path), item.mime).title,
                "扩展名" to (if (isFolder(item)) "无" else item.ext.uppercase().ifEmpty { "无" })
            ), onCopy = { clipboard.setText(AnnotatedString(it)); toast = "已复制" }, onDismiss = { showInfo = null },
                folderToMeasure = if (isFolder(item)) File(item.path) else null)
        }
    }

    if (showPicked) PickedSheet { showPicked = false }

    prog?.let { ProgressDialog(it.title, it.progress, it.msg) }
    toast?.let { t ->
        AlertDialog(onDismissRequest = { toast = null }, title = { Text("提示") }, text = { Text(t) },
            confirmButton = { TextButton(onClick = { toast = null }) { Text("知道了") } })
    }
}

