package com.luogen.filehub.ui

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.Message
import android.util.Base64
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    private val onDone: (String) -> Unit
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
            val safe = name.ifBlank { "网页下载_${System.currentTimeMillis()}.$extGuess" }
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
            onDone("已保存：${target.name}")
        } catch (e: Throwable) {
            onDone("下载失败：${e.message ?: "未知原因"}")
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
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { nav.pop() }) {
                        Icon(Icons.Filled.ArrowBack, "返回", tint = TextMain)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            title, fontSize = 15.sp, color = TextMain, maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            file.name, fontSize = 10.sp, color = TextDim, maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = {
                        // 系统下载器里的东西都在这儿，一点就跳到下载列表
                        try {
                            ctx.startActivity(
                                Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        } catch (_: Throwable) {
                            toast = "这台设备没有下载列表界面"
                        }
                    }) { Icon(Icons.Filled.Download, "下载", tint = TextMain) }
                    IconButton(onClick = { engineDlg = true }) {
                        Icon(Icons.Filled.Settings, "默认搜索", tint = TextMain)
                    }
                    if (!isUrl) IconButton(onClick = {
                        // 源码用语法高亮看，比纯文本舒服
                        if (com.luogen.filehub.data.CodeLang.of(com.luogen.filehub.model.extOf(path)) != null) {
                            nav.push(Screen.CodeView(path))
                        } else {
                            nav.push(Screen.TextView(path))
                        }
                    }) {
                        Icon(Icons.Filled.Code, "源码", tint = BrandBlue)
                    }
                    IconButton(onClick = { webRef?.reload() }) {
                        Icon(Icons.Filled.Refresh, "刷新", tint = TextMain)
                    }
                    IconButton(onClick = {
                        val ok = try {
                            val uri = android.provider.MediaStore.Files.getContentUri("external")
                            // 外部浏览器打开：走 FileProvider，交给用户选浏览器
                            FileOps.openWithOther(ctx, path, "text/html")
                        } catch (_: Throwable) { false }
                        toast = if (ok) null else "没有找到能打开网页的应用"
                    }) {
                        Icon(Icons.Filled.OpenInBrowser, "浏览器", tint = TextMain)
                    }
                    if (!isUrl) IconButton(onClick = {
                        FileOps.share(ctx, listOf(FileItem(path = path, name = file.name, mime = "text/html")))
                    }) {
                        Icon(Icons.Filled.Share, "分享", tint = TextMain)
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
                                loadWithOverviewMode = true
                                useWideViewPort = true
                                setSupportZoom(true)
                                builtInZoomControls = true
                                displayZoomControls = false
                                cacheMode = WebSettings.LOAD_DEFAULT
                                defaultTextEncodingName = "UTF-8"
                                // 本地网页常要读同目录的 css/js/图片，甚至发请求，这两个必须放开
                                @Suppress("DEPRECATION")
                                allowFileAccessFromFileURLs = true
                                @Suppress("DEPRECATION")
                                allowUniversalAccessFromFileURLs = true
                            }
                            webViewClient = object : WebViewClient() {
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
                                            val req = DownloadManager.Request(Uri.parse(url)).apply {
                                                setTitle(name)
                                                setNotificationVisibility(
                                                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                                                )
                                                setDestinationInExternalPublicDir(
                                                    Environment.DIRECTORY_DOWNLOADS, name
                                                )
                                                CookieManager.getInstance().getCookie(url)?.let {
                                                    addRequestHeader("Cookie", it)
                                                }
                                                addRequestHeader("User-Agent", settings.userAgentString)
                                            }
                                            (ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager)
                                                .enqueue(req)
                                            dlHint = "已开始下载：$name（进度在通知栏）"
                                        } catch (e: Throwable) {
                                            dlHint = "下载失败：${e.message ?: "系统下载器不可用"}"
                                        }
                                    }
                                    else -> dlHint = "这个下载链接不受支持：${url.take(40)}"
                                }
                            }
                            addJavascriptInterface(
                                BlobBridge(ctx) { msg -> dlHint = msg },
                                "AndroidBridge"
                            )
                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(v: WebView?, newProgress: Int) {
                                    progress = newProgress
                                }

                                override fun onReceivedTitle(v: WebView?, t: String?) {
                                    if (!t.isNullOrBlank()) title = t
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
                            if (startUrl != null) loadUrl(startUrl) else loadUrl(Uri.fromFile(file).toString())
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
            (dlHint ?: toast)?.let {
                Surface(
                    color = SurfaceDark, shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp)
                ) { Text(it, fontSize = 12.sp, color = TextMain, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) }
            }
        }
    }
}
