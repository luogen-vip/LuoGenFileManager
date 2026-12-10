package com.luogen.filehub.ui

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.Message
import android.util.Base64
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.ValueCallback
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.BrowseHistory
import com.luogen.filehub.data.DownloadHub
import com.luogen.filehub.data.SearchIntent
import com.luogen.filehub.data.WebUa
import com.luogen.filehub.data.FileOps
import com.luogen.filehub.model.FileItem
import java.io.File
import java.io.FileOutputStream

/** 把字符串安全塞进 JS 字面量（org.json.JSONArray.quote 在部分 SDK 里不可用） */
private fun jsQuote(s: String): String {
    val sb = StringBuilder("\"")
    for (c in s) {
        when (c) {
            '\\' -> sb.append("\\\\")
            '"' -> sb.append("\\\"")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            '\t' -> sb.append("\\t")
            else -> if (c.code < 0x20) sb.append("\\u%04x".format(c.code)) else sb.append(c)
        }
    }
    return sb.append('"').toString()
}

/** 网页里 blob: 下载（很多网页用 JS 现场生成文件）没法交给系统下载器，先转 base64 再落盘 */
private class BlobBridge(
    private val ctx: Context,
    private val onDone: (String) -> Unit,
    private val onFile: (File, String) -> Unit = { _, _ -> }
) {
    @JavascriptInterface
    fun saveBase64(name: String, mime: String, b64: String) {
        try {
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            val extGuess = when {
                mime.contains("png") -> "png"
                mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
                mime.contains("pdf") -> "pdf"
                mime.contains("zip") -> "zip"
                mime.contains("json") -> "json"
                mime.contains("csv") -> "csv"
                mime.contains("html") -> "html"
                mime.contains("mpeg") || mime.contains("mp3") -> "mp3"
                mime.contains("mp4") -> "mp4"
                mime.contains("text") -> "txt"
                else -> "bin"
            }
            // 网页给的文件名完全不可信：带 ../ 或斜杠就能写到下载目录以外，
            // 必须去路径、去控制字符、去非法符号后再落盘
            val clean = name.replace('\\', '/').substringAfterLast('/')
                .map { c -> if (c.code < 32 || c in "\u0000:*?\"<>|") '_' else c }.joinToString("")
                .trim().trimEnd('.')
            val safe = clean.ifBlank { "网页下载_${System.currentTimeMillis()}.$extGuess" }.take(180)
            var dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!dir.exists()) dir.mkdirs()
            var out = File(dir, safe)
            if (!dir.canWrite()) {
                dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: ctx.filesDir
                if (!dir.exists()) dir.mkdirs()
                out = File(dir, safe)
            }
            var n = 1
            var target = out
            val base = out.nameWithoutExtension
            val ext = out.extension.let { if (it.isEmpty()) "" else ".$it" }
            while (target.exists()) target = File(dir, "$base(${n++})$ext")
            FileOutputStream(target).use { it.write(bytes) }
            try { onFile(target, mime) } catch (_: Throwable) {}
            onDone("已保存：${target.name}（下载记录里也能看到）")
        } catch (e: Throwable) {
            onDone("下载失败：${e.message ?: "未知原因"}")
        }
    }

    @JavascriptInterface
    fun copyText(text: String) {
        try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("网页复制", text))
            onDone("已复制到剪贴板")
        } catch (_: Throwable) {
        }
    }

    @JavascriptInterface
    fun fail(reason: String) {
        onDone("下载失败：$reason")
    }
}

/**
 * 本地网页预览：用系统 WebView 真正把 HTML 渲染出来（能点链接、能滚动、能跑页面脚本），
 * 顶栏留了「源码」随时切回纯文本看代码，也能丢给外部浏览器打开或直接分享文件。
 */
@SuppressLint("SetJavaScriptEnabled")
private data class OpenTarget(
    val pkg: String,
    val cls: String,
    val label: String,
    val icon: android.graphics.Bitmap?
)

/** 列出系统里所有能打开这个链接的 App（浏览器、抖音、网盘…），让用户自己挑 */
private fun queryOpenTargets(ctx: Context, url: String): List<OpenTarget> {
    val out = ArrayList<OpenTarget>()
    val seen = HashSet<String>()
    try {
        val pm = ctx.packageManager
        val uri = Uri.parse(url)

        fun consume(list: List<android.content.pm.ResolveInfo>) {
            for (ri in list) {
                val ai = ri.activityInfo ?: continue
                if (ai.packageName == ctx.packageName) continue
                if (!seen.add(ai.packageName)) continue
                val label = try { ri.loadLabel(pm).toString() } catch (_: Throwable) { ai.packageName }
                val icon = try {
                    val d = ri.loadIcon(pm)
                    val w = if (d.intrinsicWidth > 0) d.intrinsicWidth else 96
                    val h = if (d.intrinsicHeight > 0) d.intrinsicHeight else 96
                    val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
                    val cv = android.graphics.Canvas(bmp)
                    d.setBounds(0, 0, w, h)
                    d.draw(cv)
                    bmp
                } catch (_: Throwable) { null }
                out.add(OpenTarget(ai.packageName, ai.name, label, icon))
            }
        }

        for (i in listOf(
            Intent(Intent.ACTION_VIEW, uri),
            Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        )) {
            try { consume(pm.queryIntentActivities(i, 0)) } catch (_: Throwable) {}
        }

        // 有些系统（含国产 ROM）即使声明了可见性，全局查询也只回默认浏览器。
        // 兜底：按包逐个问「你这个包里有没有能打开这个链接的页面」，显式指定包名就不受默认应用过滤。
        if (out.size <= 1) {
            val pkgs = try { pm.getInstalledPackages(0) } catch (_: Throwable) { emptyList() }
            for (p in pkgs) {
                val pkg = p.packageName ?: continue
                if (pkg == ctx.packageName || seen.contains(pkg)) continue
                for (i in listOf(
                    Intent(Intent.ACTION_VIEW, uri).setPackage(pkg),
                    Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(pkg)
                )) {
                    try { consume(pm.queryIntentActivities(i, 0)) } catch (_: Throwable) {}
                }
            }
        }
    } catch (_: Throwable) {}
    return out
}

/** 应用清单缓存：这个查询要遍历安装包，挺慢；几秒内重复点不该再等一次 */
private object OpenTargetCache {
    @Volatile var at = 0L
    @Volatile var list: List<OpenTarget> = emptyList()
}

private fun cachedOpenTargets(ctx: Context, url: String): List<OpenTarget> {
    val now = System.currentTimeMillis()
    val cached = OpenTargetCache.list
    if (cached.isNotEmpty() && now - OpenTargetCache.at < 5 * 60_000L) return cached
    val fresh = queryOpenTargets(ctx, url)
    if (fresh.isNotEmpty()) {
        OpenTargetCache.list = fresh
        OpenTargetCache.at = now
    }
    return fresh
}

@Composable
fun WebViewerScreen(nav: NavStack, path: String, startUrl: String? = null) {
    val isUrl = startUrl != null
    val ctx = androidx.compose.ui.platform.LocalContext.current
    SystemBars(dark = false)
    val file = remember(path) { File(path) }
    var progress by remember { mutableStateOf(0) }
    var webRef by remember { mutableStateOf<WebView?>(null) }
    var title by remember { mutableStateOf(file.name) }
    var toast by remember { mutableStateOf<String?>(null) }
    var dlHint by remember { mutableStateOf<String?>(null) }
    var engineDlg by remember { mutableStateOf(false) }
    // 网页里「上传/选择文件」：把系统选择器接上，选完把结果交回网页（真实上传）
    var fileCb by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    var showDownloads by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var showUa by remember { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    var openTargets by remember { mutableStateOf<List<OpenTarget>?>(null) }
    val pickScope = rememberCoroutineScope()
    var pickLoading by remember { mutableStateOf(false) }
    // 进页面就在后台先扫一遍，点的时候直接弹，不用等
    LaunchedEffect(Unit) {
        withContext(kotlinx.coroutines.Dispatchers.IO) {
            try { cachedOpenTargets(ctx, "https://www.baidu.com") } catch (_: Throwable) {}
        }
    }
    var openUrlForPick by remember { mutableStateOf("") }
    // 网页渲染进程崩过一次就 +1，用 key() 整块重建，不让整个 APP 跟着一起死
    var renderTick by remember { mutableIntStateOf(0) }
    // 顶部的地址/搜索框：不用退回文件列表也能接着搜、接着开新网址
    val entryKey = remember(startUrl, path) { startUrl ?: path }
    var addr by remember { mutableStateOf(AppState.webLastUrl[entryKey] ?: startUrl ?: "") }
    var addrEditing by remember { mutableStateOf(false) }
    var addrErr by remember { mutableStateOf<String?>(null) }
    val keyboard = LocalSoftwareKeyboardController.current
    var errRetriedFor by remember { mutableStateOf<String?>(null) }

    fun openFromBar() {
        val q = addr.trim()
        if (q.isEmpty()) return
        val url = try {
            when (val r = SearchIntent.parse(q)) {
                is SearchIntent.Result.Url -> r.url
                is SearchIntent.Result.Search -> r.url
                null -> if (q.startsWith("http://", true) || q.startsWith("https://", true) ||
                    q.startsWith("file://", true)
                ) q else SearchIntent.buildUrl(SearchIntent.defaultEngine(), q)
            }
        } catch (_: Throwable) {
            if (q.startsWith("http")) q else "https://$q"
        }
        addrEditing = false
        addrErr = null
        addr = url
        AppState.webLastUrl[entryKey] = url
        webRef?.let { w ->
            try { w.loadUrl(url) } catch (t: Throwable) {
                addrErr = "打不开：${t.message ?: "地址有问题"}"
            }
        } ?: run { addrErr = "网页还没准备好，稍等一下再点" }
    }
    val pickLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val cb = fileCb
        fileCb = null
        try {
            cb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res.resultCode, res.data))
        } catch (_: Throwable) {
            cb?.onReceiveValue(null)
        }
    }

    // 页面里点返回：优先退回上一页，退到头才离开这个页面
    BackHandler(enabled = true) {
        val w = webRef
        if (w != null && w.canGoBack()) w.goBack() else nav.pop()
    }

    LaunchedEffect(toast) {
        val t = toast ?: return@LaunchedEffect
        kotlinx.coroutines.delay(2200)
        if (toast == t) toast = null
    }
    if (engineDlg) EngineSettingsDialog { engineDlg = false }
    if (showDownloads) DownloadPanelDialog { showDownloads = false }
    if (showUa) UaSettingsDialog(
        onDismiss = { showUa = false },
        onChanged = { ua ->
            try {
                val desktop = com.luogen.filehub.data.WebUa.isDesktop()
                webRef?.settings?.apply {
                    userAgentString = ua
                    loadWithOverviewMode = !desktop
                    useWideViewPort = true
                    textZoom = 100
                    setSupportZoom(true)
                    builtInZoomControls = true
                    displayZoomControls = false
                }
                val cur = webRef?.url
                if (!cur.isNullOrBlank()) webRef?.loadUrl(cur) else webRef?.reload()
                addrErr = null
                toast = if (desktop) "已切到电脑版，可以左右拖动看完整页面" else "已切换浏览器标识"
            } catch (_: Throwable) {}
        }
    )
    openTargets?.let { list ->
        AlertDialog(
            onDismissRequest = { openTargets = null },
            confirmButton = {
                TextButton(onClick = { openTargets = null }) { Text("取消") }
            },
            title = { Text("用哪个应用打开") },
            text = {
                androidx.compose.foundation.lazy.LazyColumn(
                    modifier = Modifier.heightIn(max = 420.dp)
                ) {
                    items(list.size) { i ->
                        val t = list[i]
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                openTargets = null
                                try {
                                    val it2 = Intent(Intent.ACTION_VIEW, Uri.parse(openUrlForPick))
                                    it2.setClassName(t.pkg, t.cls)
                                    it2.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    ctx.startActivity(it2)
                                } catch (e: Throwable) {
                                    toast = "打不开：${e.message ?: t.label}"
                                }
                            }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (t.icon != null) {
                                Image(
                                    bitmap = t.icon.asImageBitmap(),
                                    contentDescription = null,
                                    modifier = Modifier.size(28.dp)
                                )
                                Spacer(Modifier.width(12.dp))
                            }
                            Text(t.label, fontSize = 14.sp, color = TextMain, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        )
    }
    if (showHistory) HistoryPanelDialog(
        onDismiss = { showHistory = false },
        onOpen = { u ->
            showHistory = false
            addrEditing = false
            addr = u
            try { webRef?.loadUrl(u) } catch (_: Throwable) {}
        }
    )

    LaunchedEffect(dlHint) {
        val t = dlHint ?: return@LaunchedEffect
        kotlinx.coroutines.delay(3200)
        if (dlHint == t) dlHint = null
    }

    Scaffold(
        containerColor = BgDeep,
        topBar = {
            Column(Modifier.background(SurfaceDark)) {
                Row(
                    Modifier.fillMaxWidth().height(38.dp)
                        .padding(horizontal = 2.dp, vertical = 0.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { nav.pop() }) {
                        Icon(Icons.Filled.ArrowBack, "返回", tint = TextMain)
                    }
                    Column(Modifier.weight(1f).padding(end = 4.dp)) {
                        if (isUrl) {
                            // 网址页：大标题就是当前网页标题（还没加载出来时显示域名）
                            val shown = title.ifBlank {
                                try { android.net.Uri.parse(addr).host ?: "网页" } catch (_: Throwable) { "网页" }
                            }
                            Text(
                                shown, fontSize = 15.5.sp, color = TextMain, maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                (webRef?.url ?: startUrl ?: "").let { u ->
                                    try { android.net.Uri.parse(u).host ?: "" } catch (_: Throwable) { "" }
                                }, fontSize = 10.sp, color = TextDim, maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else {
                            Text(
                                file.name, fontSize = 15.sp, color = TextMain, maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "本地 HTML", fontSize = 10.sp, color = TextDim, maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    IconButton(onClick = { showUa = true }) {
                        Icon(Icons.Filled.PhoneAndroid, "浏览器标识", tint = TextMain)
                    }
                    IconButton(onClick = { showDownloads = true }) {
                        Icon(Icons.Filled.Download, "下载记录", tint = TextMain)
                    }
                    IconButton(onClick = {
                        // 用当前地址重新请求，比 reload() 稳：大页面 / 视频页 reload 容易把渲染进程搞崩
                        val w = webRef
                        try {
                            if (w != null) {
                                val u = w.url
                                if (!u.isNullOrBlank() && u.startsWith("http")) w.loadUrl(u) else w.reload()
                            } else {
                                renderTick++
                            }
                        } catch (_: Throwable) {
                            renderTick++
                        }
                    }) {
                        Icon(Icons.Filled.Refresh, "刷新", tint = TextMain)
                    }
                    // 其余动作收进「更多」，把位置让给标题：网址页一眼能看清自己在哪个站
                    Box {
                        IconButton(onClick = { showMore = true }) {
                            Icon(Icons.Filled.MoreVert, "更多", tint = TextMain)
                        }
                        DropdownMenu(expanded = showMore, onDismissRequest = { showMore = false }) {
                            DropdownMenuItem(text = { Text("默认搜索") }, onClick = {
                                showMore = false; engineDlg = true
                            })
                            DropdownMenuItem(text = { Text("用其他应用打开") }, onClick = {
                                showMore = false
                                val url = webRef?.url ?: startUrl
                                if (isUrl || (url != null && url.startsWith("http"))) {
                                    // 先列清单让用户挑，不直接跳默认浏览器（有缓存就立刻弹）
                                    val target = url ?: ""
                                    val hit = OpenTargetCache.list
                                    val fresh = hit.isNotEmpty() && System.currentTimeMillis() - OpenTargetCache.at < 5 * 60_000L
                                    if (fresh) {
                                        openUrlForPick = target
                                        openTargets = hit
                                    } else {
                                        pickLoading = true
                                        toast = "正在查找能打开的应用…"
                                        pickScope.launch {
                                            val list = withContext(kotlinx.coroutines.Dispatchers.IO) {
                                                try { cachedOpenTargets(ctx, target) } catch (_: Throwable) { emptyList() }
                                            }
                                            pickLoading = false
                                            if (list.isEmpty()) {
                                                toast = "系统里没有能打开这个链接的应用"
                                            } else {
                                                openUrlForPick = target
                                                openTargets = list
                                            }
                                        }
                                    }
                                } else {
                                    val ok = try {
                                        FileOps.openWithOther(ctx, path, "text/html")
                                    } catch (_: Throwable) { false }
                                    toast = if (ok) null else "没有找到能打开这个文件的应用"
                                }
                            })
                            DropdownMenuItem(text = { Text("复制链接") }, onClick = {
                                showMore = false
                                val u = webRef?.url ?: if (isUrl) startUrl else ""
                                if (u.isNullOrBlank()) {
                                    toast = "现在还没有可复制的链接"
                                } else {
                                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("链接", u))
                                    toast = "链接已复制"
                                }
                            })
                            if (!isUrl) DropdownMenuItem(text = { Text("看网页源码") }, onClick = {
                                showMore = false
                                if (com.luogen.filehub.data.CodeLang.of(com.luogen.filehub.model.extOf(path)) != null) {
                                    nav.push(Screen.CodeView(path))
                                } else {
                                    nav.push(Screen.TextView(path))
                                }
                            })
                            if (!isUrl) DropdownMenuItem(text = { Text("分享这个文件") }, onClick = {
                                showMore = false
                                FileOps.share(ctx, listOf(FileItem(path = path, name = file.name, mime = "text/html")))
                            })
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(start = 10.dp, end = 6.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.weight(1f)
                            .background(SurfaceDark2, RoundedCornerShape(50))
                            .padding(start = 14.dp, end = 4.dp, top = 7.dp, bottom = 7.dp)
                    ) {
                        if (addr.isEmpty()) {
                            Text("输入网址，或输入要搜的内容", fontSize = 12.5.sp, color = TextDim, maxLines = 1)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            BasicTextField(
                                value = addr,
                                onValueChange = { addr = it; addrEditing = true; addrErr = null },
                                singleLine = true,
                                textStyle = TextStyle(fontSize = 12.5.sp, color = TextMain),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                keyboardActions = KeyboardActions(onGo = {
                                    // 输入法回车 = 前往：不用再多点一下
                                    openFromBar()
                                    keyboard?.hide()
                                }),
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                Icons.Filled.History, "浏览历史",
                                tint = TextDim,
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(RoundedCornerShape(50))
                                    .clickable { showHistory = true }
                                    .padding(4.dp)
                            )
                        }
                    }
                    Text(
                        "前往",
                        fontSize = 13.sp,
                        color = BrandBlue,
                        modifier = Modifier
                            .clickable { openFromBar() }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
                addrErr?.let { msg ->
                    Row(
                        Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            msg, fontSize = 11.sp, color = DangerRed,
                            modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            "重新加载", fontSize = 11.5.sp, color = BrandBlue,
                            modifier = Modifier.clickable {
                                addrErr = null
                                val cur = webRef?.url
                                try {
                                    if (!cur.isNullOrBlank()) webRef?.loadUrl(cur) else renderTick++
                                } catch (_: Throwable) { renderTick++ }
                            }.padding(6.dp)
                        )
                    }
                }
                if (progress in 1..99) {
                    LinearProgressIndicator(
                        progress = { progress / 100f },
                        modifier = Modifier.fillMaxWidth().height(2.dp),
                        color = BrandBlue
                    )
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (!isUrl && !file.exists()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("这个网页文件已经不在了", color = TextDim)
                }
            } else {
                key(renderTick) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { c ->
                        WebView(c).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            setBackgroundColor(0xFFFFFFFF.toInt())
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                databaseEnabled = true
                                allowFileAccess = true
                                allowContentAccess = true
                                // 电脑版 UA：别把整页缩成一屏（缩了就字小还拖不动），保持原始宽度可以左右拖
                                loadWithOverviewMode = !com.luogen.filehub.data.WebUa.isDesktop()
                                useWideViewPort = true
                                setSupportZoom(true)
                                builtInZoomControls = true
                                displayZoomControls = false
                                cacheMode = WebSettings.LOAD_DEFAULT
                                // 别用 WebView 默认 UA（里面带 "; wv"），不少网站看到 wv 就直接拒绝/踢成错误页
                                userAgentString = WebUa.current()
                                defaultTextEncodingName = "UTF-8"
                                // 让网页里的视频/音乐能自己播，不要等用户再点一下（很多播放站点了没反应就是这个）
                                mediaPlaybackRequiresUserGesture = false
                                javaScriptCanOpenWindowsAutomatically = true
                                setGeolocationEnabled(true)
                                // https 页面里混着 http 的图片/视频：不拦，否则整页变“网页无法打开”
                                @Suppress("DEPRECATION")
                                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                                // 本地网页常要读同目录的 css/js/图片，甚至发请求，这两个必须放开
                                @Suppress("DEPRECATION")
                                allowFileAccessFromFileURLs = true
                                @Suppress("DEPRECATION")
                                allowUniversalAccessFromFileURLs = true
                            }
                            webViewClient = object : WebViewClient() {
                                // 渲染进程崩了：默认行为是连 APP 一起杀掉（用户看到的就是“直接回到桌面”）。
                                // 这里接管，销毁这一个 WebView 再重建，APP 活着，页面自动重来。
                                override fun onRenderProcessGone(
                                    view: WebView?,
                                    detail: RenderProcessGoneDetail?
                                ): Boolean {
                                    try { view?.destroy() } catch (_: Throwable) {}
                                    webRef = null
                                    toast = "网页渲染进程重启了一下，正在重新加载"
                                    renderTick++
                                    return true
                                }

                                override fun onPageStarted(v: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                    super.onPageStarted(v, url, favicon)
                                    if (!addrEditing && !url.isNullOrBlank()) addr = url
                                    // 换页/重试时把上一页的错误条清掉，别让「重新加载」一直挂着
                                    addrErr = null
                                    if (!url.isNullOrBlank()) {
                                        if (url.startsWith("http")) AppState.webLastUrl[entryKey] = url
                                        try { BrowseHistory.record(ctx, url) } catch (_: Throwable) {}
                                    }
                                }

                                // 证书有问题的站（小站、过期证书很常见）：按你的要求继续打开，但不假装安全
                                override fun onReceivedSslError(
                                    v: WebView?,
                                    handler: SslErrorHandler?,
                                    error: android.net.http.SslError?
                                ) {
                                    toast = "这个网站证书有问题，已继续打开；别在这种页面输密码"
                                    handler?.proceed()
                                }

                                override fun onReceivedError(
                                    v: WebView?,
                                    request: android.webkit.WebResourceRequest?,
                                    error: android.webkit.WebResourceError?
                                ) {
                                    super.onReceivedError(v, request, error)
                                    if (request?.isForMainFrame == true) {
                                        val u = request.url?.toString()
                                        addrErr = "这个地址没打开：" + (error?.description?.toString() ?: "网络不通")
                                        // 很多站第一次请求会被抖动/重定向打断，自动再拉一次，别直接甩个错误页
                                        if (!u.isNullOrBlank() && errRetriedFor != u) {
                                            errRetriedFor = u
                                            try {
                                                v?.postDelayed({
                                                    try { v.loadUrl(u) } catch (_: Throwable) {}
                                                }, 800)
                                            } catch (_: Throwable) {}
                                        }
                                    }
                                }

                                override fun onPageFinished(v: WebView?, url: String?) {
                                    super.onPageFinished(v, url)
                                    val pgTitle = v?.title
                                    if (!pgTitle.isNullOrBlank()) title = pgTitle
                                    if (!addrEditing && !url.isNullOrBlank()) addr = url
                                    // 网页的 navigator.clipboard 在 WebView 里会被系统直接拒（就是你看到的那句“请开启剪贴板权限”）。
                                    // 装一个转发：网页以为复制成功了，实际写进系统剪贴板。
                                    try {
                                        v?.evaluateJavascript(
                                            "(function(){try{" +
                                                "var w=function(t){try{AndroidBridge.copyText(''+t);}catch(e){}};" +
                                                "if(navigator.clipboard){navigator.clipboard.writeText=function(t){w(t);return Promise.resolve();};" +
                                                "navigator.clipboard.write=function(it){try{it.forEach(function(c){c.getType('text/plain').then(function(b){b.text().then(w);});});}catch(e){}return Promise.resolve();};}" +
                                                "document.execCommand&&(window.__oldExec=document.execCommand);" +
                                                "document.execCommand=function(c){if(c==='copy'){var s='';try{s=window.getSelection().toString();}catch(e){}" +
                                                "if(s){w(s);return true;}}return window.__oldExec?window.__oldExec.apply(document,arguments):false;};" +
                                                "}catch(e){}})()",
                                            null
                                        )
                                    } catch (_: Throwable) {}
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: android.webkit.WebResourceRequest?
                                ): Boolean {
                                    val url = request?.url?.toString() ?: return false
                                    // http/https/file 都在本页内处理，其它协议（tel:、mailto: 等）交给系统
                                    return if (url.startsWith("http") || url.startsWith("file") ||
                                        url.startsWith("about") || url.startsWith("data") ||
                                        url.startsWith("javascript")
                                    ) false else {
                                        try {
                                            ctx.startActivity(
                                                Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            )
                                        } catch (_: Throwable) {}
                                        true
                                    }
                                }
                            }
                            settings.setSupportMultipleWindows(true)
                            // 网页里的下载链接：http/https 交给系统下载器，blob:/data: 自己接住落盘
                            setDownloadListener { url, _, contentDisposition, mime, _ ->
                                when {
                                    url.startsWith("blob:") || url.startsWith("data:") -> {
                                        val js = "(function(){var u=" + jsQuote(url) + ";" +
                                            "if(u.indexOf('data:')===0){var p=u.split(',');" +
                                            "AndroidBridge.saveBase64('', '', p[1]||'');return;}" +
                                            "fetch(u).then(function(r){return r.blob();}).then(function(b){" +
                                            "var fr=new FileReader();fr.onload=function(){var d=fr.result;" +
                                            "AndroidBridge.saveBase64('',''+b.type,d.substring(d.indexOf(',')+1));};" +
                                            "fr.readAsDataURL(b);}).catch(function(e){AndroidBridge.fail('页面生成的文件读取失败');});})()"
                                        evaluateJavascript(js, null)
                                    }
                                    url.startsWith("http") -> {
                                        try {
                                            val name = android.webkit.URLUtil.guessFileName(
                                                url, contentDisposition, mime
                                            )
                                            // 不跳外部下载器：直接进 APP 内置下载面板，能看真实进度、断点续传、重命名
                                            val same = DownloadHub.findSame(url)
                                            if (same != null) {
                                                showDownloads = true
                                                dlHint = "这个文件已经在下载列表里，没有重复下载"
                                            } else {
                                                DownloadHub.enqueue(
                                                    ctx, url, name, mime ?: "",
                                                    CookieManager.getInstance().getCookie(url),
                                                    settings.userAgentString
                                                )
                                                showDownloads = true
                                                dlHint = "已加入下载：$name"
                                            }
                                        } catch (e: Throwable) {
                                            dlHint = "下载失败：${e.message ?: "未知原因"}"
                                        }
                                    }
                                    else -> dlHint = "这个下载链接不受支持：${url.take(40)}"
                                }
                            }
                            addJavascriptInterface(
                                BlobBridge(ctx, { msg -> dlHint = msg }) { f, m ->
                                    DownloadHub.addLocalFile(ctx, f, m)
                                },
                                "AndroidBridge"
                            )
                            webChromeClient = object : WebChromeClient() {
                                // 网页要摄像头/麦克风（扫码、语音、直播）就给它，不然点了没反应
                                override fun onPermissionRequest(request: PermissionRequest?) {
                                    try { request?.grant(request.resources) } catch (_: Throwable) {}
                                }

                                override fun onGeolocationPermissionsShowPrompt(
                                    origin: String?,
                                    callback: GeolocationPermissions.Callback?
                                ) {
                                    callback?.invoke(origin, true, false)
                                }

                                // 网页 alert/confirm 默认会被静默吞掉，看起来像按钮坏了
                                override fun onJsAlert(
                                    view: WebView?, url: String?, message: String?,
                                    result: android.webkit.JsResult?
                                ): Boolean {
                                    try {
                                        android.app.AlertDialog.Builder(ctx)
                                            .setMessage(message ?: "")
                                            .setPositiveButton("知道了") { _, _ -> result?.confirm() }
                                            .setOnCancelListener { result?.cancel() }
                                            .show()
                                    } catch (_: Throwable) { result?.confirm() }
                                    return true
                                }

                                override fun onJsConfirm(
                                    view: WebView?, url: String?, message: String?,
                                    result: android.webkit.JsResult?
                                ): Boolean {
                                    try {
                                        android.app.AlertDialog.Builder(ctx)
                                            .setMessage(message ?: "")
                                            .setPositiveButton("确定") { _, _ -> result?.confirm() }
                                            .setNegativeButton("取消") { _, _ -> result?.cancel() }
                                            .setOnCancelListener { result?.cancel() }
                                            .show()
                                    } catch (_: Throwable) { result?.confirm() }
                                    return true
                                }

                                // 网页点「浏览 / 上传」时弹系统文件选择器；不实现这个回调，点了就完全没反应
                                override fun onShowFileChooser(
                                    webView: WebView?,
                                    cb: ValueCallback<Array<Uri>>?,
                                    params: FileChooserParams?
                                ): Boolean {
                                    fileCb?.onReceiveValue(null)
                                    fileCb = cb
                                    return try {
                                        val intent = params?.createIntent()
                                            ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                                                type = "*/*"
                                                addCategory(Intent.CATEGORY_OPENABLE)
                                            }
                                        pickLauncher.launch(intent)
                                        true
                                    } catch (_: Throwable) {
                                        fileCb = null
                                        false
                                    }
                                }

                                override fun onProgressChanged(v: WebView?, newProgress: Int) {
                                    progress = newProgress
                                }

                                override fun onReceivedTitle(v: WebView?, t: String?) {
                                    if (!t.isNullOrBlank()) {
                                        title = t
                                        try { BrowseHistory.updateTitle(ctx, v?.url, t) } catch (_: Throwable) {}
                                    }
                                }

                                // target=_blank / window.open：不让它静默失联，拦下来在当前页打开
                                override fun onCreateWindow(
                                    view: WebView?,
                                    isDialog: Boolean,
                                    isUserGesture: Boolean,
                                    resultMsg: Message?
                                ): Boolean {
                                    val temp = WebView(ctx)
                                    temp.webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(
                                            v: WebView?,
                                            request: WebResourceRequest?
                                        ): Boolean {
                                            request?.url?.let { u -> view?.loadUrl(u.toString()) }
                                            try { temp.destroy() } catch (_: Throwable) {}
                                            return true
                                        }
                                    }
                                    (resultMsg?.obj as? WebView.WebViewTransport)?.webView = temp
                                    resultMsg?.sendToTarget()
                                    return true
                                }
                            }
                            webRef = this
                            val remembered = AppState.webLastUrl[entryKey]
                            when {
                                // 明确要打开某个网址时，必须以这个为准：
                                // 以前 remembered 优先，输错/新输的地址会被“上次打开过的网站”顶掉
                                startUrl != null -> loadUrl(startUrl)
                                remembered != null && file.absolutePath.isBlank() -> loadUrl(remembered)
                                else -> loadUrl(Uri.fromFile(file).toString())
                            }
                        }
                    },
                    onRelease = { w ->
                        try {
                            w.stopLoading()
                            w.loadUrl("about:blank")
                            w.destroy()
                        } catch (_: Throwable) {}
                    }
                )
                }
            }
            (dlHint ?: toast)?.let {
                Surface(
                    color = SurfaceDark, shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp)
                ) { Text(it, fontSize = 12.sp, color = TextMain, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) }
            }
        }
    }
}
