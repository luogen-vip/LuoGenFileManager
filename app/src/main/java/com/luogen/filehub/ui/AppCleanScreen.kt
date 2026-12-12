package com.luogen.filehub.ui

import com.luogen.filehub.model.*

import android.content.Context
import android.content.Intent
import android.net.Uri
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
import com.luogen.filehub.data.AppStorage
import com.luogen.filehub.data.CacheClear
import com.luogen.filehub.data.FileRepo
import com.luogen.filehub.data.UninstallCenter
import com.luogen.filehub.data.UninstallService
import com.luogen.filehub.data.AppStorageEntry
import com.luogen.filehub.data.FileOps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun appStorageLabel(ctx: Context, pkg: String): String = try {
    val pm = ctx.packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
} catch (_: Throwable) { pkg }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppCleanScreen(ctx: Context, nav: NavStack, packageName: String) {
    val scope = rememberCoroutineScope()
    val repo = remember { FileRepo(ctx) }
    var label by remember { mutableStateOf(appStorageLabel(ctx, packageName)) }
    var usageCache by remember { mutableStateOf(0L) }
    var usageData by remember { mutableStateOf(0L) }
    var usageApk by remember { mutableStateOf(0L) }
    var lastCacheDone by remember { mutableStateOf(CacheClear.doneAt) }
    var entries by remember { mutableStateOf<List<AppStorageEntry>?>(null) }
    var hasAll by remember { mutableStateOf(AppStorage.allFilesAccess()) }
    var cacheSize by remember { mutableStateOf(0L) }
    var refresh by remember { mutableStateOf(0) }
    var toast by remember { mutableStateOf<String?>(null) }
    var confirmClean by remember { mutableStateOf(false) }
    var prog by remember { mutableStateOf<Prog?>(null) }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = AppState.scrollOf("appclean:$packageName"))
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex }.collect { AppState.keepScroll("appclean:$packageName", it) }
    }

    LaunchedEffect(packageName, refresh) {
        hasAll = AppStorage.allFilesAccess()
        withContext(Dispatchers.IO) {
            label = appStorageLabel(ctx, packageName)
            entries = AppStorage.entries(ctx, packageName)
            cacheSize = AppStorage.cacheSize(packageName)
            val u = try { repo.appUsages().firstOrNull { it.packageName == packageName } } catch (_: Throwable) { null }
            if (u != null) {
                usageCache = u.cacheBytes
                usageData = u.dataBytes
                usageApk = u.apkBytes
            }
        }
    }

    // 从系统「所有文件访问」页回来时只重新读这个应用的目录，不把整个清理中心打回重扫
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                scope.launch {
                    delay(450)
                    val now = AppStorage.allFilesAccess()
                    if (now != hasAll) {
                        hasAll = now
                        if (now) refresh++
                    }
                    if (CacheClear.doneAt != lastCacheDone) {
                        lastCacheDone = CacheClear.doneAt
                        refresh++
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    val entryList = entries
    val safeEntries = entryList?.filter { it.safeCache }.orEmpty()
    val otherEntries = entryList?.filter { !it.safeCache }.orEmpty()
    val totalSize = entryList?.sumOf { it.size } ?: 0L
    val effectiveCache = maxOf(cacheSize, usageCache)

    Scaffold(
        containerColor = BgDeep,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(label, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            when {
                                entryList == null -> "正在读取应用目录…"
                                !hasAll -> "未开启所有文件访问"
                                totalSize <= 0 -> "没有可读的外部文件"
                                else -> "外部文件 ${totalSize.toSizeText()} · 缓存 ${effectiveCache.toSizeText()}"
                            },
                            fontSize = 11.sp, color = TextDim
                        )
                    }
                },
                navigationIcon = { IconButton(onClick = { nav.pop() }) { Icon(Icons.Filled.ArrowBack, null, tint = TextMain) } },
                actions = {
                    TextButton(onClick = { FileOps.openAppInfo(ctx, packageName) }) { Text("系统存储", fontSize = 12.sp) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BgDeep)
            )
        }
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), state = listState) {
            item {
                Surface(Modifier.padding(16.dp).fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = SurfaceDark) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.CleaningServices, null, tint = BrandBlue, modifier = Modifier.size(30.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("应用缓存 ${effectiveCache.toSizeText()}", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                Text("只清 cache/code_cache，账号、聊天、数据库和 OBB 游戏数据不动", fontSize = 10.sp, color = TextDim)
                            }
                            Button(onClick = { confirmClean = true }, enabled = safeEntries.isNotEmpty(), shape = RoundedCornerShape(12.dp)) {
                                Text("清理缓存", fontSize = 12.sp)
                            }
                        }
                        if (usageData > 0 || usageCache > 0 || usageApk > 0) {
                            Spacer(Modifier.height(7.dp))
                            Text(
                                "安装包 ${usageApk.toSizeText()} · 数据 ${usageData.toSizeText()} · 缓存 ${usageCache.toSizeText()}",
                                fontSize = 10.sp, color = TextDim
                            )
                        }
                        if (safeEntries.isEmpty()) {
                            Spacer(Modifier.height(7.dp))
                            Text(
                                "Android 11 起系统禁止第三方直接读取其它应用的 Android/data；点下面让无障碍带你到系统应用详情，只点「清除缓存」，不碰账号数据。",
                                fontSize = 10.sp, color = WarnAmber
                            )
                            Row {
                                TextButton(onClick = {
                                    if (!UninstallCenter.isAccessibilityEnabled(ctx)) {
                                        UninstallCenter.openAccessibilitySettings(ctx)
                                        toast = "请先开启罗根的无障碍服务，回来再点自动清缓存"
                                    } else {
                                        CacheClear.start(ctx, packageName)
                                        UninstallService.instance?.kickCache()
                                        toast = "已打开系统应用详情，无障碍会自动点「清除缓存」"
                                    }
                                }, contentPadding = PaddingValues(0.dp)) { Text("自动清缓存（需无障碍）", fontSize = 12.sp) }
                                TextButton(onClick = { FileOps.openAppInfo(ctx, packageName) }, contentPadding = PaddingValues(start = 10.dp)) { Text("系统存储页", fontSize = 12.sp) }
                            }
                        }
                        if (!hasAll) {
                            Spacer(Modifier.height(8.dp))
                            Text("当前没有「所有文件访问」权限，读不到其它应用的 Android/data，只能显示空目录。", fontSize = 11.sp, color = WarnAmber)
                            TextButton(onClick = {
                                try {
                                    ctx.startActivity(
                                        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + ctx.packageName))
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                } catch (_: Throwable) {
                                    try { ctx.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Throwable) {}
                                }
                            }, contentPadding = PaddingValues(0.dp)) { Text("去开启所有文件访问") }
                        }
                    }
                }
            }

            if (entryList == null) {
                item { AppScanBar("正在读取 ${label} 的目录…") }
            } else {
                item { AppSectionTitle("可清理缓存（安全）") }
                if (safeEntries.isEmpty()) item { AppEmptyHint("没有可读取的缓存文件；可能这个应用没有外部缓存，或系统拒绝访问。") }
                items(count = safeEntries.size) { i ->
                    AppFileRow(safeEntries[i], true) {
                        val e = safeEntries[i]
                        openItem(ctx, nav, FileItem(path = e.path, name = e.name, size = e.size, isDir = e.isDir, modified = 0L), emptyList())
                    }
                }

                item { AppSectionTitle("账号/聊天/游戏数据（不直接清理）") }
                if (otherEntries.isEmpty()) item { AppEmptyHint("没有发现可读的外部数据目录。") }
                items(count = otherEntries.size) { i ->
                    AppFileRow(otherEntries[i], false) {
                        val e = otherEntries[i]
                        openItem(ctx, nav, FileItem(path = e.path, name = e.name, size = e.size, isDir = e.isDir, modified = 0L), emptyList())
                    }
                }

                item { AppSectionTitle("说明") }
                item {
                    Text(
                        "「清理缓存」只删除 cache 和 code_cache 里的临时文件，清完由应用自动重建，不会退出登录。" +
                            "files、databases、shared_prefs、OBB、Android/media 都只展示，不默认删除。",
                        fontSize = 11.sp, color = TextDim, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }
                item { TextButton(onClick = { FileOps.openAppInfo(ctx, packageName) }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("去系统存储页查看全部数据", fontSize = 12.sp) } }
            }
            item { Spacer(Modifier.height(80.dp)) }
        }
    }

    if (confirmClean) {
        ConfirmDialog(
            title = "清理 ${label} 缓存",
            text = "将清理 ${cacheSize.toSizeText()} 的 cache/code_cache。账号、聊天、数据库、OBB 游戏数据不动；清完应用会自动重建缓存。",
            confirmText = "清理缓存", danger = true,
            onDismiss = { confirmClean = false },
            onConfirm = {
                confirmClean = false
                scope.launch {
                    prog = Prog("正在清理缓存", 0f, label)
                    val r = withContext(Dispatchers.IO) { AppStorage.cleanCache(packageName) }
                    prog = null
                    refresh++
                    AppState.cleanDirty = true
                    toast = "已清理 ${r.first.toSizeText()}，共 ${r.second} 项；账号和聊天数据未动"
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
private fun AppFileRow(e: AppStorageEntry, safe: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (safe) Icons.Filled.CleaningServices else Icons.Filled.Lock,
            null, tint = if (safe) GoodGreen else TextDim, modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Text(e.name, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(e.kind, fontSize = 10.sp, color = if (safe) GoodGreen else TextDim, maxLines = 1)
        }
        Text(e.size.toSizeText(), fontSize = 11.sp, color = TextDim)
    }
}


@Composable
private fun AppScanBar(text: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = BrandBlue)
        Spacer(Modifier.width(9.dp))
        Text(text, fontSize = 11.sp, color = TextDim)
    }
}

@Composable
private fun AppSectionTitle(text: String) {
    Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextMain,
        modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 6.dp))
}

@Composable
private fun AppEmptyHint(text: String) {
    Text(text, color = TextDim, fontSize = 12.sp, modifier = Modifier.padding(16.dp))
}
