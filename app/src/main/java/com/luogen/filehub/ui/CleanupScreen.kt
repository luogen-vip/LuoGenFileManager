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
    val hasUsageAccess: Boolean = false
) {
    val safeJunk: List<CleanItem> get() = junk.filter { it.level == "安全" }
    val safeSize: Long get() = safeJunk.sumOf { it.item.size }
    val dupSize: Long get() = duplicates.sumOf { it.canFree }
    val largeSize: Long get() = large.sumOf { it.size }
    val appTotal: Long get() = apps.sumOf { it.total }
}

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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CleanupScreen(ctx: Context, nav: NavStack, repo: FileRepo) {
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<CleanReport?>(null) }
    var loading by remember { mutableStateOf(true) }
    var refresh by remember { mutableStateOf(0) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedLarge by remember { mutableStateOf<Set<String>>(emptySet()) }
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

    LaunchedEffect(refresh, AppState.cleanDirty) {
        loading = report == null
        withContext(Dispatchers.IO) {
            val st = try { repo.storage() } catch (_: Throwable) { StorageInfo() }
            val sizes = HashMap<Cat, Long>()
            try {
                sizes[Cat.IMAGE] = repo.images().sumOf { it.size }
                sizes[Cat.VIDEO] = repo.videos().sumOf { it.size }
                sizes[Cat.AUDIO] = repo.audios().sumOf { it.size }
                sizes[Cat.DOC] = repo.docs().sumOf { it.size }
                sizes[Cat.ARCHIVE] = repo.archives().sumOf { it.size }
                sizes[Cat.APP] = repo.apkFiles().sumOf { it.size }
                sizes[Cat.TRASH] = TrashStore.totalSize(ctx)
            } catch (_: Throwable) {}
            val junk = try { CleanScan.junk(ctx) } catch (_: Throwable) { emptyList() }
            val dups = try { CleanScan.duplicates() } catch (_: Throwable) { emptyList() }
            val large = try { CleanScan.largeFiles() } catch (_: Throwable) { emptyList() }
            val hasUsage = try { repo.hasUsageAccess() } catch (_: Throwable) { false }
            val usages = try { repo.appUsages() } catch (_: Throwable) { emptyList() }
            val installed = usages.filter { !it.system }
            val special = SPECIAL_APPS.mapNotNull { (pkg, alias) ->
                installed.firstOrNull { it.packageName == pkg } ?: installed.firstOrNull { it.label.contains(alias, true) }
            }.distinctBy { it.packageName }
            withContext(Dispatchers.Main) {
                report = CleanReport(st, sizes, junk, dups, large, installed, special, hasUsage)
                AppState.storeStorage(st)
                AppState.cleanSizes = sizes
                AppState.cleanDirty = false
                selected = selected.filter { k -> junk.any { it.item.key == k } }.toSet()
                selectedLarge = selectedLarge.filter { k -> large.any { it.key == k } }.toSet()
            }
        }
        loading = false
    }

    // 从系统「应用存储」页回来时，占用必须立刻刷新，而不是停在旧数字
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME && report != null) refresh++
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    val reportNow = report
    Scaffold(
        containerColor = BgDeep,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("清理中心", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text(
                            if (reportNow == null) "正在扫描存储…"
                            else "已用 ${reportNow.storage.used.toSizeText()} / 共 ${reportNow.storage.total.toSizeText()}",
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
                val chosenJunk = reportNow?.junk?.filter { selected.contains(it.item.key) }.orEmpty()
                val chosenLarge = reportNow?.large?.filter { selectedLarge.contains(it.key) }.orEmpty()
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
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (loading || reportNow == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = BrandBlue) }
            } else {
                LazyColumn(Modifier.fillMaxSize(), state = listState) {
                    item { StorageOverview(reportNow) }
                    item {
                        OneTapCard(reportNow, onClean = {
                            if (reportNow.safeJunk.isEmpty()) toast = "没有可一键清理的安全垃圾"
                            else confirmClean = true
                        })
                    }

                    item { SectionTitle("应用占用与专清") }
                    if (!reportNow.hasUsageAccess) {
                        item {
                            PermissionCard {
                                try {
                                    ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                } catch (_: Throwable) { toast = "系统没有提供使用情况访问设置页" }
                            }
                        }
                    }
                    if (reportNow.specials.isNotEmpty()) {
                        item { SubTitle("常用应用专清（点进去由系统存储管理清理，返回自动刷新）") }
                        items(count = reportNow.specials.size) { idx -> AppUsageRow(reportNow.specials[idx], "去清理") { FileOps.openAppInfo(ctx, reportNow.specials[idx].packageName) } }
                    }
                    item { SubTitle("全部应用占用（${reportNow.apps.size} 个，按占用排序）") }
                    items(count = reportNow.apps.size) { idx ->
                        val a = reportNow.apps[idx]
                        AppUsageRow(a, "存储") { FileOps.openAppInfo(ctx, a.packageName) }
                    }

                    item { SectionTitle("推荐清理") }
                    item { JumpCard(Icons.Filled.DeleteSweep, "垃圾文件", "${reportNow.junk.size} 项 · 安全可清 ${reportNow.safeSize.toSizeText()}", "立即清理") {
                        if (reportNow.safeJunk.isEmpty()) toast = "没有可一键清理的安全垃圾，可在下方逐项勾选"
                        else confirmClean = true
                    } }
                    item { JumpCard(Icons.Filled.ContentCopy, "重复文件", "${reportNow.duplicates.size} 组 · 可省 ${reportNow.dupSize.toSizeText()}", "去查看") { toast = "重复文件分组在下方，可直接“只留最新”" } }
                    item { JumpCard(Icons.Filled.FolderOpen, "大文件", "${reportNow.large.size} 个 · ${reportNow.largeSize.toSizeText()}", "去查看") { toast = "大文件列表在下方，可勾选后清理" } }

                    item { SectionTitle("专项清理") }
                    item {
                        val order = listOf(Cat.IMAGE, Cat.VIDEO, Cat.AUDIO, Cat.DOC, Cat.ARCHIVE, Cat.APP)
                        Column(Modifier.padding(horizontal = 16.dp)) {
                            order.chunked(3).forEach { row ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    row.forEach { c ->
                                        val size = reportNow.catSizes[c] ?: 0L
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
                                                Text(size.toSizeText(), fontSize = 10.sp, color = TextDim, maxLines = 1)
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
                    if (reportNow.junk.isEmpty()) item { EmptyHint("没有发现临时/日志/空文件") }
                    items(count = reportNow.junk.size) { idx ->
                        val j = reportNow.junk[idx]
                        JunkRow(j, selected.contains(j.item.key)) {
                            selected = if (selected.contains(j.item.key)) selected - j.item.key else selected + j.item.key
                        }
                    }

                    item { SectionTitle("重复文件（内容完全相同）") }
                    if (reportNow.duplicates.isEmpty()) item { EmptyHint("没有发现 1MB 以上的完全重复文件") }
                    items(count = reportNow.duplicates.size) { idx ->
                        val g = reportNow.duplicates[idx]
                        DuplicateCard(g, onKeepNewest = { confirmDup = g })
                    }

                    item { SectionTitle("大文件（超过 100MB，默认不勾选）") }
                    if (reportNow.large.isEmpty()) item { EmptyHint("没有发现 100MB 以上的单个文件") }
                    items(count = reportNow.large.size) { idx ->
                        val f = reportNow.large[idx]
                        LargeRow(f, selectedLarge.contains(f.key), {
                            selectedLarge = if (selectedLarge.contains(f.key)) selectedLarge - f.key else selectedLarge + f.key
                        }, { confirmLarge = f })
                    }

                    item { SectionTitle("自动清理") }
                    item { AutoCleanCard(autoOn, autoHours, onToggle = { on ->
                        autoOn = on
                        AutoClean.set(ctx, on, autoHours)
                        toast = if (on) "已开启：每 ${autoHours} 小时检查一次（系统可能顺延）" else "已关闭自动清理"
                    }, onHours = { h ->
                        autoHours = h
                        if (autoOn) AutoClean.set(ctx, true, h)
                        toast = "自动清理间隔已设为 ${h} 小时"
                    }) }

                    item { Spacer(Modifier.height(80.dp)) }
                }
            }
        }
    }

    if (confirmClean) {
        val oneTap = selected.isEmpty() && selectedLarge.isEmpty()
        val chosenJunk = reportNow?.let { r ->
            r.junk.filter { selected.contains(it.item.key) || (oneTap && it.level == "安全") }
        }.orEmpty()
        val chosenLarge = reportNow?.let { r -> r.large.filter { selectedLarge.contains(it.key) } }.orEmpty()
        val chosen = chosenJunk + chosenLarge.map { CleanItem(it, "谨慎", "大文件，清理前请确认") }
        val bytes = chosen.sumOf { it.item.size }
        ConfirmDialog(
            title = if (oneTap) "一键清理安全垃圾" else "清理选中项",
            text = "将清理 ${chosen.size} 项，约 ${bytes.toSizeText()}。只处理临时/日志/空文件和你勾选的内容；照片、聊天记录、文档不会动。",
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
                            if (c.item.isDir) {
                                val before = try { FileOps.sizeOf(f) } catch (_: Throwable) { 0L }
                                val fine = if (f.absolutePath == ctx.cacheDir.absolutePath) {
                                    var all = true
                                    f.listFiles()?.forEach { if (!FileOps.deleteRecursive(it)) all = false }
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
                    toast = "已处理 $ok 项，释放/移出 ${freed.toSizeText()}；存储数字已重新读取"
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
                    withContext(Dispatchers.IO) {
                        FileOps.deleteToTrash(ctx, g.files.drop(1).map { it.copy(name = it.name) })
                    }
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
                Text("${(ratio * 100).toInt()}%", fontSize = 36.sp, fontWeight = FontWeight.Bold, color = if (ratio > .9f) DangerRed else BrandBlue)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("已用 ${r.storage.used.toSizeText()}", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text("剩余 ${r.storage.free.toSizeText()} · 共 ${r.storage.total.toSizeText()}", fontSize = 11.sp, color = TextDim)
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
private fun OneTapCard(r: CleanReport, onClean: () -> Unit) {
    Surface(Modifier.padding(horizontal = 16.dp).fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = SurfaceDark) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.CleaningServices, null, tint = BrandBlue, modifier = Modifier.size(30.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(if (r.safeSize > 0) "可一键清理 ${r.safeSize.toSizeText()}" else "暂无可一键清理的安全垃圾", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text("临时文件、日志、空文件；不碰照片/聊天/文档", fontSize = 10.sp, color = TextDim)
            }
            Button(onClick = onClean, shape = RoundedCornerShape(12.dp)) { Text("清理") }
        }
    }
}

@Composable
private fun PermissionCard(onOpen: () -> Unit) {
    Surface(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = WarnAmber.copy(alpha = .10f)) {
        Column(Modifier.padding(12.dp)) {
            Text("应用数据统计需要“使用情况访问”权限", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text("不开也能用垃圾清理，但只能看到安装包大小，不能显示每个应用的数据/缓存。", fontSize = 10.sp, color = TextDim)
            TextButton(onClick = onOpen, contentPadding = PaddingValues(0.dp)) { Text("去系统设置开启") }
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
