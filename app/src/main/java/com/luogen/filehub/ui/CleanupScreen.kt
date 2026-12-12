package com.luogen.filehub.ui

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.luogen.filehub.data.*
import com.luogen.filehub.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class CleanReport(
    val storage: StorageInfo = StorageInfo(),
    val catSizes: Map<Cat, Long> = emptyMap(),
    val junk: List<CleanItem> = emptyList(),
    val duplicates: List<DuplicateGroup> = emptyList(),
    val large: List<FileItem> = emptyList(),
    val apps: List<AppUsage> = emptyList(),
    val specials: List<AppUsage> = emptyList(),
    val hasUsageAccess: Boolean = false,
    val hasAllFiles: Boolean = true
) {
    val safeJunk: List<CleanItem> get() = junk.filter { it.level == "安全" }
    val safeSize: Long get() = safeJunk.sumOf { it.item.size }
    val dupSize: Long get() = duplicates.sumOf { it.canFree }
    val largeSize: Long get() = large.sumOf { it.size }
    val appTotal: Long get() = apps.sumOf { it.total }
}

private data class ScanFlag(
    val cat: Boolean = true,
    val junk: Boolean = true,
    val dup: Boolean = true,
    val large: Boolean = true,
    val apps: Boolean = true
)

private val SPECIAL_APPS = listOf(
    "com.tencent.mm" to "微信",
    "com.tencent.mobileqq" to "QQ",
    "com.ss.android.ugc.aweme" to "抖音",
    "com.smile.gifmaker" to "快手",
    "tv.danmaku.bili" to "哔哩哔哩",
    "com.tencent.qqlive" to "腾讯视频",
    "com.qiyi.video" to "爱奇艺",
    "com.youku.phone" to "优酷",
    "com.sina.weibo" to "微博",
    "com.xingin.xhs" to "小红书",
    "com.baidu.tieba" to "贴吧",
    "com.zhihu.android" to "知乎",
    "org.telegram.messenger" to "Telegram",
    "com.discord" to "Discord",
    "com.taobao.taobao" to "淘宝",
    "com.jingdong.app.mall" to "京东",
    "com.xunmeng.pinduoduo" to "拼多多",
    "com.sankuai.meituan" to "美团",
    "com.ss.android.article.news" to "今日头条",
    "com.android.chrome" to "Chrome",
    "com.microsoft.emmx" to "Edge",
    "com.quark.browser" to "夸克",
    "com.UCMobile" to "UC浏览器"
)

private fun specialOf(apps: List<AppUsage>): List<AppUsage> {
    val installed = apps.filter { !it.system }
    return SPECIAL_APPS.mapNotNull { (pkg, alias) ->
        installed.firstOrNull { it.packageName == pkg } ?: installed.firstOrNull { it.label.contains(alias, true) }
    }.distinctBy { it.packageName }
}

/** 清理页离开去应用详情/系统页再回来时，先用这份内存快照秒开，不重新转圈。 */
private object CleanupCache {
    var report: CleanReport? = null
    var flags: ScanFlag? = null
    var query: String = ""
    var at: Long = 0L
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CleanupScreen(ctx: Context, nav: NavStack, repo: FileRepo) {
    val scope = rememberCoroutineScope()
    var report by remember {
        val cached = CleanupCache.report?.takeIf { System.currentTimeMillis() - CleanupCache.at < 10 * 60 * 1000L }
        mutableStateOf(cached ?: CleanReport(storage = AppState.storage ?: StorageInfo(), hasAllFiles = AppStorage.allFilesAccess()))
    }
    var scan by remember {
        val cached = CleanupCache.flags?.takeIf { System.currentTimeMillis() - CleanupCache.at < 10 * 60 * 1000L }
        mutableStateOf(cached ?: ScanFlag())
    }
    var refresh by remember { mutableStateOf(0) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedLarge by remember { mutableStateOf<Set<String>>(emptySet()) }
    var appQuery by remember { mutableStateOf(CleanupCache.query) }
    LaunchedEffect(appQuery) { CleanupCache.query = appQuery }
    var prog by remember { mutableStateOf<Prog?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    var confirmClean by remember { mutableStateOf(false) }
    var confirmDup by remember { mutableStateOf<DuplicateGroup?>(null) }
    var confirmLarge by remember { mutableStateOf<FileItem?>(null) }
    var autoOn by remember { mutableStateOf(AutoClean.enabled(ctx)) }
    var autoHours by remember { mutableStateOf(AutoClean.intervalHours(ctx)) }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = AppState.scrollOf("cleanup"))
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex }.collect { AppState.keepScroll("cleanup", it) }
    }

    // 页面先显示缓存/上次数据，再逐段扫描补数字；绝不整页转圈等全部扫完。
    LaunchedEffect(report, scan) {
        // 每段扫完就更新快照；从应用详情返回时连半截进度一起恢复，绝不重新整页转圈。
        CleanupCache.report = report
        CleanupCache.flags = scan
        CleanupCache.at = System.currentTimeMillis()
    }

    LaunchedEffect(refresh, AppState.cleanDirty) {
        // 从应用详情/系统页返回：3 分钟内有快照就先显示，绝不整页重扫
        val snap = CleanupCache.report
        val snapFlags = CleanupCache.flags
        if (refresh == 0 && !AppState.cleanDirty && snap != null &&
            System.currentTimeMillis() - CleanupCache.at < 10 * 60 * 1000L) {
            val hasUsage = try { repo.hasUsageAccess() } catch (_: Throwable) { snap.hasUsageAccess }
            val hasAll = AppStorage.allFilesAccess()
            report = snap.copy(hasUsageAccess = hasUsage, hasAllFiles = hasAll)
            if (hasUsage && !snap.hasUsageAccess) {
                val usages = withContext(Dispatchers.IO) { try { repo.appUsages().filter { !it.system } } catch (_: Throwable) { emptyList() } }
                report = report.copy(apps = usages, specials = specialOf(usages), hasUsageAccess = true)
            }
            if (snapFlags != null && !snapFlags.cat && !snapFlags.junk && !snapFlags.dup && !snapFlags.large && !snapFlags.apps) {
                scan = snapFlags
                return@LaunchedEffect
            }
            if (snapFlags != null) scan = snapFlags
        } else {
            scan = ScanFlag()
        }
        val needCat = scan.cat
        val needJunk = scan.junk
        val needApps = scan.apps
        val needDup = scan.dup
        val needLarge = scan.large
        val st = withContext(Dispatchers.IO) {
            try { repo.storage() } catch (_: Throwable) { report.storage }
        }
        report = report.copy(storage = st, hasAllFiles = AppStorage.allFilesAccess())
        AppState.storeStorage(st)
        if (!needCat && report.catSizes.isNotEmpty()) AppState.cleanSizes = report.catSizes

        if (needCat) {
            val sizes = withContext(Dispatchers.IO) {
                val m = HashMap<Cat, Long>()
                try {
                    m[Cat.IMAGE] = repo.images().sumOf { it.size }
                    m[Cat.VIDEO] = repo.videos().sumOf { it.size }
                    m[Cat.AUDIO] = repo.audios().sumOf { it.size }
                    m[Cat.DOC] = repo.docs().sumOf { it.size }
                    m[Cat.ARCHIVE] = repo.archives().sumOf { it.size }
                    m[Cat.APP] = repo.apkFiles().sumOf { it.size }
                    m[Cat.TRASH] = TrashStore.totalSize(ctx)
                } catch (_: Throwable) {}
                m
            }
            report = report.copy(catSizes = sizes)
            AppState.cleanSizes = sizes
            scan = scan.copy(cat = false)
        }

        if (needJunk) {
            val junk = withContext(Dispatchers.IO) { try { CleanScan.junk(ctx) } catch (_: Throwable) { emptyList() } }
            report = report.copy(junk = junk)
            selected = selected.filter { k -> junk.any { it.item.key == k } }.toSet()
            scan = scan.copy(junk = false)
        }

        if (needApps) {
            val hasUsage = withContext(Dispatchers.IO) { try { repo.hasUsageAccess() } catch (_: Throwable) { false } }
            report = report.copy(hasUsageAccess = hasUsage)
            val usages = withContext(Dispatchers.IO) {
                try { repo.appUsages().filter { !it.system } } catch (_: Throwable) { emptyList() }
            }
            report = report.copy(apps = usages, specials = specialOf(usages), hasUsageAccess = hasUsage)
            scan = scan.copy(apps = false)
        }

        if (needDup) {
            val dups = withContext(Dispatchers.IO) { try { CleanScan.duplicates() } catch (_: Throwable) { emptyList() } }
            report = report.copy(duplicates = dups)
            scan = scan.copy(dup = false)
        }

        if (needLarge) {
            val large = withContext(Dispatchers.IO) { try { CleanScan.largeFiles() } catch (_: Throwable) { emptyList() } }
            report = report.copy(large = large)
            selectedLarge = selectedLarge.filter { k -> large.any { it.key == k } }.toSet()
            scan = scan.copy(large = false)
        }
        AppState.cleanDirty = false
    }

    // 从系统授权页回来只重新检测权限/应用占用，不把整个页面清空重扫。
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                scope.launch {
                    delay(450)
                    val current = report
                    val hasUsage = repo.hasUsageAccess()
                    val hasAll = AppStorage.allFilesAccess()
                    if (current.hasUsageAccess != hasUsage || current.hasAllFiles != hasAll) {
                        report = current.copy(hasUsageAccess = hasUsage, hasAllFiles = hasAll)
                    }
                    if (hasUsage && !current.hasUsageAccess || hasAll && !current.hasAllFiles) {
                        val usages = withContext(Dispatchers.IO) {
                            try { repo.appUsages().filter { !it.system } } catch (_: Throwable) { emptyList() }
                        }
                        val now = report
                        report = now.copy(apps = usages, specials = specialOf(usages), hasUsageAccess = hasUsage, hasAllFiles = hasAll)
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    val filteredSpecials = report.specials.filter {
        appQuery.isBlank() || it.label.contains(appQuery, true) || it.packageName.contains(appQuery, true)
    }
    val filteredApps = report.apps.filter {
        appQuery.isBlank() || it.label.contains(appQuery, true) || it.packageName.contains(appQuery, true)
    }

    Scaffold(
        containerColor = BgDeep,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("清理中心", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text(
                            if (report.storage.total <= 0) "正在读取存储…"
                            else "已用 ${report.storage.used.toSizeText()} / 共 ${report.storage.total.toSizeText()}",
                            fontSize = 11.sp, color = TextDim
                        )
                    }
                },
                navigationIcon = { IconButton(onClick = { nav.pop() }) { Icon(Icons.Filled.ArrowBack, null, tint = TextMain) } },
                actions = {
                    IconButton(onClick = { refresh++ }) { Icon(Icons.Filled.Refresh, null, tint = TextMain) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BgDeep)
            )
        },
        bottomBar = {
            if (selected.isNotEmpty() || selectedLarge.isNotEmpty()) {
                val chosenJunk = report.junk.filter { selected.contains(it.item.key) }
                val chosenLarge = report.large.filter { selectedLarge.contains(it.key) }
                val bytes = chosenJunk.sumOf { it.item.size } + chosenLarge.sumOf { it.size }
                Surface(color = SurfaceDark) {
                    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("已选 ${chosenJunk.size + chosenLarge.size} 项", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text("可释放 ${bytes.toSizeText()}", fontSize = 11.sp, color = TextDim)
                        }
                        TextButton(onClick = { selected = emptySet(); selectedLarge = emptySet() }) { Text("取消") }
                        Button(onClick = { confirmClean = true }, shape = RoundedCornerShape(12.dp)) { Text("清理") }
                    }
                }
            }
        }
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), state = listState) {
            item { StorageOverview(report) }

            item {
                OneTapCard(report, scan.junk, onClean = {
                    if (report.safeJunk.isEmpty()) toast = "没有可一键清理的安全垃圾"
                    else confirmClean = true
                })
            }

            item { SectionTitle("应用占用与专清") }
            item {
                OutlinedTextField(
                    value = appQuery, onValueChange = { appQuery = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    singleLine = true,
                    label = { Text("搜索应用", fontSize = 11.sp) },
                    placeholder = { Text("应用名称或包名", fontSize = 11.sp) },
                    leadingIcon = { Icon(Icons.Filled.Search, null, modifier = Modifier.size(18.dp)) },
                    trailingIcon = {
                        if (appQuery.isNotEmpty()) IconButton(onClick = { appQuery = "" }) {
                            Icon(Icons.Filled.Close, null, modifier = Modifier.size(16.dp))
                        }
                    },
                    textStyle = LocalTextStyle.current.copy(fontSize = 13.sp)
                )
            }
            if (!report.hasAllFiles) {
                item {
                    PermissionCard(
                        "需要「所有文件访问」才能读取应用缓存",
                        "没有这个权限，只能看到安装包大小；开启后才能显示 Android/data 里的缓存并按应用清理。",
                        "去开启所有文件访问",
                        open = {
                            try {
                                ctx.startActivity(
                                    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, android.net.Uri.parse("package:" + ctx.packageName))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            } catch (_: Throwable) {
                                try { ctx.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Throwable) {}
                            }
                        }
                    )
                }
            }
            if (!report.hasUsageAccess) {
                item {
                    PermissionCard(
                        "应用数据统计需要「使用情况访问」",
                        "不开也能清理垃圾和缓存；开启后会显示每个应用的数据/缓存大小。刚在系统里打开的话，返回后会自动检测。",
                        "去系统设置开启",
                        open = {
                            try {
                                ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            } catch (_: Throwable) { toast = "系统没有提供使用情况访问设置页" }
                        },
                        recheck = {
                            scope.launch {
                                val now = repo.hasUsageAccess()
                                report = report.copy(hasUsageAccess = now)
                                if (now) {
                                    val usages = withContext(Dispatchers.IO) { repo.appUsages().filter { !it.system } }
                                    report = report.copy(apps = usages, specials = specialOf(usages), hasUsageAccess = true)
                                    toast = "已检测到使用情况访问，应用数据已刷新"
                                } else toast = "还没有检测到授权，请在系统页面确认开关已打开"
                            }
                        }
                    )
                }
            }
            if (scan.apps) item { ScanBar("正在读取已安装应用…") }
            if (filteredSpecials.isNotEmpty()) {
                item { SubTitle("常用应用专清（点应用看缓存和文件，返回不会重扫）") }
                items(count = filteredSpecials.size) { i ->
                    AppUsageRow(filteredSpecials[i], "去清理") { nav.push(Screen.AppClean(filteredSpecials[i].packageName)) }
                }
            }
            item { SubTitle("全部应用（${filteredApps.size} 个，按占用排序）") }
            if (!scan.apps && filteredApps.isEmpty()) item { EmptyHint(if (appQuery.isBlank()) "没有读取到已安装应用" else "没有匹配「$appQuery」的应用") }
            items(count = filteredApps.size) { i ->
                AppUsageRow(filteredApps[i], "清理") { nav.push(Screen.AppClean(filteredApps[i].packageName)) }
            }

            item { SectionTitle("推荐清理") }
            item {
                JumpCard(Icons.Filled.DeleteSweep, "垃圾文件", "${report.junk.size} 项 · 安全可清 ${report.safeSize.toSizeText()}", if (scan.junk) "扫描中" else "立即清理") {
                    if (scan.junk) toast = "还在扫描，稍等一下"
                    else if (report.safeJunk.isEmpty()) toast = "没有可一键清理的安全垃圾，可在下方逐项勾选"
                    else confirmClean = true
                }
            }
            item {
                JumpCard(Icons.Filled.ContentCopy, "重复文件", "${report.duplicates.size} 组 · 可省 ${report.dupSize.toSizeText()}", if (scan.dup) "扫描中" else "去查看") {
                    toast = if (scan.dup) "还在扫描重复文件，稍等一下" else "重复文件分组在下方，可直接“只留最新”"
                }
            }
            item {
                JumpCard(Icons.Filled.FolderOpen, "大文件", "${report.large.size} 个 · ${report.largeSize.toSizeText()}", if (scan.large) "扫描中" else "去查看") {
                    toast = if (scan.large) "还在扫描大文件，稍等一下" else "大文件列表在下方，可勾选后清理"
                }
            }

            item { SectionTitle("专项清理") }
            item {
                val order = listOf(Cat.IMAGE, Cat.VIDEO, Cat.AUDIO, Cat.DOC, Cat.ARCHIVE, Cat.APP)
                Column(Modifier.padding(horizontal = 16.dp)) {
                    order.chunked(3).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { c ->
                                val size = report.catSizes[c] ?: 0L
                                Surface(
                                    modifier = Modifier.weight(1f).clickable {
                                        if (c == Cat.APP) nav.push(Screen.CatList(Cat.APP))
                                        else nav.push(Screen.CleanCat(c))
                                    },
                                    shape = RoundedCornerShape(16.dp), color = SurfaceDark
                                ) {
                                    Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                        Icon(catIcon(c), null, tint = catColor(c), modifier = Modifier.size(24.dp))
                                        Spacer(Modifier.height(6.dp))
                                        Text(c.title, fontSize = 12.sp)
                                        Text(if (scan.cat) "统计中" else size.toSizeText(), fontSize = 10.sp, color = TextDim, maxLines = 1)
                                    }
                                }
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                }
            }

            item { SectionTitle("垃圾与临时文件") }
            if (scan.junk) item { ScanBar("正在扫描垃圾、空文件和应用缓存…") }
            else if (report.junk.isEmpty()) item { EmptyHint("没有发现临时/日志/空文件") }
            if (!scan.junk) {
                items(count = report.junk.size) { i ->
                    val j = report.junk[i]
                    JunkRow(j, selected.contains(j.item.key)) {
                        selected = if (selected.contains(j.item.key)) selected - j.item.key else selected + j.item.key
                    }
                }
            }

            item { SectionTitle("重复文件（内容完全相同）") }
            if (scan.dup) item { ScanBar("正在按大小/头哈希/SHA-256 比对…") }
            else if (report.duplicates.isEmpty()) item { EmptyHint("没有发现 1MB 以上的完全重复文件") }
            if (!scan.dup) {
                items(count = report.duplicates.size) { i ->
                    DuplicateCard(report.duplicates[i]) { confirmDup = report.duplicates[i] }
                }
            }

            item { SectionTitle("大文件（超过 100MB，默认不勾选）") }
            if (scan.large) item { ScanBar("正在查找 100MB 以上的文件…") }
            else if (report.large.isEmpty()) item { EmptyHint("没有发现 100MB 以上的单个文件") }
            if (!scan.large) {
                items(count = report.large.size) { i ->
                    val f = report.large[i]
                    LargeRow(f, selectedLarge.contains(f.key), {
                        selectedLarge = if (selectedLarge.contains(f.key)) selectedLarge - f.key else selectedLarge + f.key
                    }, { confirmLarge = f })
                }
            }

            item { SectionTitle("自动清理") }
            item {
                AutoCleanCard(autoOn, autoHours, onToggle = { on ->
                    autoOn = on
                    AutoClean.set(ctx, on, autoHours)
                    toast = if (on) "已开启：每 ${autoHours} 小时检查一次（系统可能顺延）" else "已关闭自动清理"
                }, onHours = { h ->
                    autoHours = h
                    if (autoOn) AutoClean.set(ctx, true, h)
                    toast = "自动清理间隔已设为 ${h} 小时"
                })
            }

            item { Spacer(Modifier.height(80.dp)) }
        }
    }

    if (confirmClean) {
        val oneTap = selected.isEmpty() && selectedLarge.isEmpty()
        val chosenJunk = report.junk.filter { selected.contains(it.item.key) || (oneTap && it.level == "安全") }
        val chosenLarge = report.large.filter { selectedLarge.contains(it.key) }
        val chosen = chosenJunk + chosenLarge.map { CleanItem(it, "谨慎", "大文件，清理前请确认") }
        val bytes = chosen.sumOf { it.item.size }
        ConfirmDialog(
            title = if (oneTap) "一键清理安全垃圾" else "清理选中项",
            text = "将清理 ${chosen.size} 项，约 ${bytes.toSizeText()}。只处理临时/日志/空文件、应用缓存和你勾选的内容；照片、聊天记录、账号数据不会动。",
            confirmText = "清理", danger = true,
            onDismiss = { confirmClean = false },
            onConfirm = {
                confirmClean = false
                scope.launch {
                    prog = Prog("正在清理", 0f, "准备中…")
                    var freed = 0L
                    var ok = 0
                    withContext(Dispatchers.IO) {
                        chosen.forEachIndexed { i, c ->
                            prog = Prog("正在清理", i.toFloat() / chosen.size.coerceAtLeast(1), c.item.name)
                            val f = File(c.item.path)
                            if (c.reason.startsWith("应用缓存") || c.reason.startsWith("缩略图缓存")) {
                                val before = try { FileOps.sizeOf(f) } catch (_: Throwable) { 0L }
                                var all = true
                                try { f.listFiles()?.forEach { if (!FileOps.deleteRecursive(it)) all = false } } catch (_: Throwable) { all = false }
                                if (all) { ok++; freed += before }
                            } else if (c.item.isDir) {
                                val before = try { FileOps.sizeOf(f) } catch (_: Throwable) { 0L }
                                val fine = if (f.absolutePath == ctx.cacheDir.absolutePath) {
                                    var all = true
                                    try { f.listFiles()?.forEach { if (!FileOps.deleteRecursive(it)) all = false } } catch (_: Throwable) { all = false }
                                    all
                                } else if (f.listFiles()?.isEmpty() != false) FileOps.deleteRecursive(f) else false
                                if (fine) { ok++; freed += before }
                            } else if (c.reason.startsWith("大文件")) {
                                if (FileOps.deleteToTrash(ctx, listOf(c.item)) > 0) { ok++; freed += c.item.size }
                            } else if (FileOps.deleteRecursive(f)) { ok++; freed += c.item.size }
                        }
                    }
                    prog = null
                    selected = emptySet()
                    refresh++
                    toast = "已处理 $ok 项，释放 ${freed.toSizeText()}；存储数字已重新读取"
                }
            }
        )
    }
    confirmDup?.let { g ->
        ConfirmDialog(
            title = "清理重复文件",
            text = "这组有 ${g.files.size} 个内容完全相同的文件，每个 ${g.size.toSizeText()}。将保留最新的一份，其余 ${g.files.size - 1} 份移入回收站。",
            confirmText = "保留最新，清理其余", danger = true,
            onDismiss = { confirmDup = null },
            onConfirm = {
                confirmDup = null
                scope.launch {
                    prog = Prog("正在清理重复文件", 0f, g.files.firstOrNull()?.name ?: "")
                    withContext(Dispatchers.IO) { FileOps.deleteToTrash(ctx, g.files.drop(1)) }
                    prog = null
                    refresh++
                    toast = "已把 ${g.files.size - 1} 份重复文件移入回收站"
                }
            }
        )
    }
    confirmLarge?.let { f ->
        ConfirmDialog(
            title = "删除大文件",
            text = "确定删除「${f.name}」（${f.size.toSizeText()}）？会移入回收站，确认不再需要后再彻底删除。",
            confirmText = "移入回收站", danger = true,
            onDismiss = { confirmLarge = null },
            onConfirm = {
                confirmLarge = null
                scope.launch {
                    withContext(Dispatchers.IO) { FileOps.deleteToTrash(ctx, listOf(f)) }
                    selectedLarge = selectedLarge - f.key
                    refresh++
                    toast = "已移入回收站：${f.name}"
                }
            }
        )
    }

    prog?.let { ProgressDialog(it.title, it.progress, it.msg) }
    toast?.let {
        AlertDialog(onDismissRequest = { toast = null }, title = { Text("提示") }, text = { Text(it) },
            confirmButton = { TextButton(onClick = { toast = null }) { Text("知道了") } })
    }
}

@Composable
private fun StorageOverview(r: CleanReport) {
    val ratio = if (r.storage.total > 0) r.storage.used.toFloat() / r.storage.total else 0f
    Surface(Modifier.padding(16.dp).fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = SurfaceDark) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (r.storage.total > 0) "${(ratio * 100).toInt()}%" else "…", fontSize = 36.sp, fontWeight = FontWeight.Bold, color = if (ratio > .9f) DangerRed else BrandBlue)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (r.storage.total > 0) "已用 ${r.storage.used.toSizeText()}" else "正在读取存储", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text(if (r.storage.total > 0) "剩余 ${r.storage.free.toSizeText()} · 共 ${r.storage.total.toSizeText()}" else "稍后自动刷新", fontSize = 11.sp, color = TextDim)
                }
            }
            Spacer(Modifier.height(12.dp))
            LinearProgressIndicator(
                progress = { ratio.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(9.dp),
                color = if (ratio > .9f) DangerRed else BrandBlue, trackColor = SurfaceDark2, drawStopIndicator = {}
            )
        }
    }
}

@Composable
private fun OneTapCard(r: CleanReport, scanning: Boolean, onClean: () -> Unit) {
    Surface(Modifier.padding(horizontal = 16.dp).fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = SurfaceDark) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.CleaningServices, null, tint = BrandBlue, modifier = Modifier.size(30.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        scanning -> "正在扫描可清理项…"
                        r.safeSize > 0 -> "可一键清理 ${r.safeSize.toSizeText()}"
                        else -> "暂无可一键清理的安全垃圾"
                    },
                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold
                )
                Text("临时文件、日志、空文件、应用缓存；不碰照片/聊天/账号", fontSize = 10.sp, color = TextDim)
            }
            Button(onClick = onClean, enabled = !scanning, shape = RoundedCornerShape(12.dp)) { Text("清理") }
        }
    }
}

@Composable
private fun PermissionCard(title: String, text: String, action: String, open: () -> Unit, recheck: (() -> Unit)? = null) {
    Surface(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = WarnAmber.copy(alpha = .10f)) {
        Column(Modifier.padding(12.dp)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(text, fontSize = 10.sp, color = TextDim)
            Row {
                TextButton(onClick = open, contentPadding = PaddingValues(0.dp)) { Text(action, fontSize = 12.sp) }
                if (recheck != null) {
                    TextButton(onClick = recheck, contentPadding = PaddingValues(start = 10.dp)) { Text("重新检测", fontSize = 12.sp) }
                }
            }
        }
    }
}

@Composable
private fun AppUsageRow(a: AppUsage, action: String, onClick: () -> Unit) {
    val item = FileItem(path = "", name = a.label, packageName = a.packageName, label = a.label, size = a.total)
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        ThumbBox(Modifier.size(40.dp), item)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(a.label, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (a.dataBytes + a.cacheBytes > 0) "数据 ${a.dataBytes.toSizeText()} · 缓存 ${a.cacheBytes.toSizeText()} · 共 ${a.total.toSizeText()}"
                else "安装包 ${a.apkBytes.toSizeText()}（数据统计未授权）",
                fontSize = 10.sp, color = TextDim, maxLines = 1
            )
        }
        TextButton(onClick = onClick) { Text(action, fontSize = 12.sp) }
    }
}

@Composable
private fun JumpCard(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, sub: String, action: String, onClick: () -> Unit) {
    Surface(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = SurfaceDark) {
        Row(Modifier.clickable(onClick = onClick).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = BrandBlue, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text(sub, fontSize = 10.sp, color = TextDim)
            }
            Text(action, color = BrandBlue, fontSize = 12.sp)
        }
    }
}

@Composable
private fun JunkRow(j: CleanItem, checked: Boolean, onCheck: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onCheck).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = { onCheck() })
        Column(Modifier.weight(1f)) {
            Text(j.item.name, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(j.reason, fontSize = 10.sp, color = TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(j.item.size.toSizeText(), fontSize = 11.sp, color = TextDim)
            Text(j.level, fontSize = 9.sp, color = if (j.level == "安全") GoodGreen else WarnAmber)
        }
    }
}

@Composable
private fun DuplicateCard(g: DuplicateGroup, onKeepNewest: () -> Unit) {
    Surface(Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = SurfaceDark) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${g.files.size} 个完全相同的文件", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text("每个 ${g.size.toSizeText()} · 保留 1 份可省 ${g.canFree.toSizeText()}", fontSize = 10.sp, color = TextDim)
                }
                TextButton(onClick = onKeepNewest) { Text("只留最新", fontSize = 11.sp) }
            }
            g.files.take(3).forEach { f ->
                Text("· ${f.name}", fontSize = 10.sp, color = TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (g.files.size > 3) Text("· 还有 ${g.files.size - 3} 个", fontSize = 10.sp, color = TextDim)
        }
    }
}

@Composable
private fun LargeRow(f: FileItem, checked: Boolean, onCheck: () -> Unit, onDelete: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onCheck).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = { onCheck() })
        Icon(Icons.Filled.InsertDriveFile, null, tint = TextDim, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(f.name, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${f.size.toSizeText()} · ${dateText(f.modified)}", fontSize = 10.sp, color = TextDim)
        }
        TextButton(onClick = onDelete) { Text("删除", color = DangerRed, fontSize = 11.sp) }
    }
}

@Composable
private fun AutoCleanCard(on: Boolean, hours: Int, onToggle: (Boolean) -> Unit, onHours: (Int) -> Unit) {
    Surface(Modifier.padding(horizontal = 16.dp).fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = SurfaceDark) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("自动清理", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text("默认关闭；只清临时/日志/0 字节文件，不碰照片和聊天记录", fontSize = 10.sp, color = TextDim)
                }
                Switch(checked = on, onCheckedChange = onToggle)
            }
            if (on) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(24 to "每天", 72 to "每 3 天", 168 to "每周").forEach { (h, label) ->
                        FilterChip(selected = hours == h, onClick = { onHours(h) }, label = { Text(label, fontSize = 10.sp) })
                    }
                }
                Text("系统可能为省电顺延执行时间；打开 App 时也会自动补一次。", fontSize = 9.sp, color = TextDim)
            }
        }
    }
}

@Composable
private fun ScanBar(text: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = BrandBlue)
        Spacer(Modifier.width(9.dp))
        Text(text, fontSize = 11.sp, color = TextDim)
    }
}

private fun dateText(ms: Long): String = try {
    java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.CHINA).format(java.util.Date(ms))
} catch (_: Throwable) { "" }

@Composable
private fun SectionTitle(text: String) {
    Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextMain,
        modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 6.dp))
}

@Composable
private fun SubTitle(text: String) {
    Text(text, fontSize = 10.sp, color = TextDim, modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 2.dp))
}

@Composable
private fun EmptyHint(text: String) {
    Text(text, color = TextDim, fontSize = 12.sp, modifier = Modifier.padding(16.dp))
}
