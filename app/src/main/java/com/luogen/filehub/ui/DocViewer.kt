package com.luogen.filehub.ui

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.luogen.filehub.data.DocHtml
import com.luogen.filehub.data.FileOps
import com.luogen.filehub.data.HtmlToDocx
import com.luogen.filehub.data.OfficeText
import com.luogen.filehub.model.FileItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** 文档渲染结果缓存：同一文件来回进出不用反复解析 */
private object DocCache {
    private val map = HashMap<String, DocHtml.Result>()
    fun get(key: String): DocHtml.Result? = map[key]
    fun put(key: String, v: DocHtml.Result) { if (map.size > 6) map.clear(); map[key] = v }
}

private class DocBridge(private val onHtml: (String) -> Unit) {
    @JavascriptInterface
    fun save(html: String) {
        Handler(Looper.getMainLooper()).post { onHtml(html) }
    }
}

/**
 * 文档查看 / 编辑页：docx/xlsx/pptx/odt/rtf/doc 一律转成带样式的 HTML 用 WebView 渲染，
 * 所以标题、粗斜体、字色、表格边框、合并单元格、幻灯片版式、插图都能看到。
 * 顶部「编辑」打开富文本编辑（加粗/斜体/下划线/标题/列表），保存时另存为新的 .docx，不覆盖原文件。
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun DocViewerScreen(nav: NavStack, path: String) {
    val ctx = LocalContext.current
    val file = remember(path) { File(path) }
    val key = remember(path) { path + "|" + file.length() + "|" + file.lastModified() }

    var html by remember(path) { mutableStateOf(DocCache.get(key)?.html) }
    var note by remember(path) { mutableStateOf(DocCache.get(key)?.note) }
    var loading by remember(path) { mutableStateOf(html == null) }
    var editing by remember(path) { mutableStateOf(false) }
    var web by remember(path) { mutableStateOf<WebView?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    var pendingHtml by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(key) {
        if (html != null) return@LaunchedEffect
        loading = true
        val res = withContext(Dispatchers.IO) { DocHtml.build(file) }
        DocCache.put(key, res)
        html = res.html
        note = res.note
        loading = false
    }

    LaunchedEffect(toast) {
        val t = toast ?: return@LaunchedEffect
        kotlinx.coroutines.delay(2600)
        if (toast == t) toast = null
    }

    // 保存：编辑后的 HTML → 真正的 .docx，另存到原文件旁边
    LaunchedEffect(pendingHtml) {
        val content = pendingHtml ?: return@LaunchedEffect
        saving = true
        val saved = withContext(Dispatchers.IO) {
            val base = file.nameWithoutExtension
            var target = File(file.parentFile, "$base-编辑版.docx")
            var n = 2
            while (target.exists()) { target = File(file.parentFile, "$base-编辑版($n).docx"); n++ }
            if (HtmlToDocx.save(content, target)) target else null
        }
        saving = false
        pendingHtml = null
        toast = if (saved != null) "已另存为 ${saved.name}" else "保存失败：没有写入权限，或存储空间不足"
    }

    BackHandler(enabled = true) {
        if (editing) {
            editing = false
            web?.evaluateJavascript(
                "(function(){var p=document.querySelector('.paper');p.removeAttribute('contenteditable');document.body.classList.remove('editing');})()",
                null
            )
        } else nav.pop()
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
                        Text(file.name, fontSize = 14.sp, color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val kind = file.name.substringAfterLast('.', "").uppercase().uppercase()
                        Text(
                            when {
                                loading -> "正在还原排版…"
                                editing -> "编辑中 · 保存会另存为新 docx"
                                else -> "$kind · 版式已还原"
                            },
                            fontSize = 10.sp, color = if (editing) BrandBlue else TextDim, maxLines = 1
                        )
                    }
                    IconButton(onClick = {
                        val txt = with(OfficeText) { runCatching { cacheText(ctx, file) }.getOrNull() }
                        if (txt != null) nav.push(Screen.TextView(txt.absolutePath))
                        else toast = "这个文档抽不出纯文字（可能全是图片）"
                    }) { Icon(Icons.Filled.Article, "纯文本", tint = TextMain) }
                    IconButton(onClick = {
                        if (!editing) {
                            editing = true
                            web?.evaluateJavascript(
                                "(function(){var p=document.querySelector('.paper');p.setAttribute('contenteditable','true');document.body.classList.add('editing');p.focus();})()",
                                null
                            )
                        } else {
                            web?.evaluateJavascript(
                                "(function(){if(window.AndroidDoc){AndroidDoc.save(document.querySelector('.paper').innerHTML);}})()",
                                null
                            )
                        }
                    }) {
                        Icon(
                            if (editing) Icons.Filled.Save else Icons.Filled.Edit,
                            if (editing) "保存" else "编辑",
                            tint = if (editing) BrandBlue else TextMain
                        )
                    }
                    IconButton(onClick = {
                        FileOps.share(ctx, listOf(FileItem(path = path, name = file.name, mime = "")))
                    }) { Icon(Icons.Filled.Share, "分享", tint = TextMain) }
                    IconButton(onClick = {
                        val ok = FileOps.openWithOther(ctx, path, "")
                        if (!ok) toast = "没有找到能打开文档的应用"
                    }) { Icon(Icons.Filled.OpenInBrowser, "其它应用", tint = TextMain) }
                }
                if (editing) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val cmds = listOf(
                            "粗体" to "bold", "斜体" to "italic", "下划线" to "underline",
                            "标题" to "formatBlock:h2", "正文" to "formatBlock:p",
                            "项目符号" to "insertUnorderedList", "撤销" to "undo", "重做" to "redo"
                        )
                        for ((label, cmd) in cmds) {
                            TextButton(onClick = {
                                val js = if (cmd.startsWith("formatBlock:")) {
                                    "document.execCommand('formatBlock',false,'${cmd.substringAfter(':')}')"
                                } else "document.execCommand('$cmd',false,null)"
                                web?.evaluateJavascript(js, null)
                            }) { Text(label, fontSize = 12.sp, color = BrandBlue) }
                        }
                        TextButton(onClick = {
                            editing = false
                            web?.evaluateJavascript(
                                "(function(){var p=document.querySelector('.paper');p.removeAttribute('contenteditable');document.body.classList.remove('editing');})()",
                                null
                            )
                        }) { Text("退出编辑", fontSize = 12.sp, color = TextDim) }
                    }
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            val body = html
            if (loading || body == null) {
                Column(
                    Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(color = BrandBlue)
                    Spacer(Modifier.height(12.dp))
                    Text("正在还原排版、表格和图片…", color = TextDim, fontSize = 12.sp)
                }
            } else {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { c ->
                        WebView(c).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            setBackgroundColor(0xFFEEF1F6.toInt())
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                allowFileAccess = true
                                loadWithOverviewMode = true
                                useWideViewPort = true
                                setSupportZoom(true)
                                builtInZoomControls = true
                                displayZoomControls = false
                                defaultTextEncodingName = "UTF-8"
                                textZoom = 100
                            }
                            webViewClient = WebViewClient()
                            webChromeClient = WebChromeClient()
                            addJavascriptInterface(DocBridge { h -> pendingHtml = h }, "AndroidDoc")
                            web = this
                            loadDataWithBaseURL(null, body, "text/html", "UTF-8", null)
                        }
                    },
                    update = { w ->
                        if (w.tag != key) {
                            w.tag = key
                            w.loadDataWithBaseURL(null, body, "text/html", "UTF-8", null)
                        }
                    },
                    onRelease = { w ->
                        try { w.loadUrl("about:blank"); w.destroy() } catch (_: Throwable) {}
                    }
                )
                if (saving) {
                    Surface(color = SurfaceDark, shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                        modifier = Modifier.align(Alignment.Center)) {
                        Text("正在保存…", color = TextMain, fontSize = 13.sp, modifier = Modifier.padding(16.dp))
                    }
                }
            }
            toast?.let {
                Surface(
                    color = SurfaceDark, shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp)
                ) {
                    Text(it, fontSize = 12.sp, color = TextMain, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                }
            }
            if (note != null && !editing) {
                Surface(
                    color = androidx.compose.ui.graphics.Color(0xFFFFF4E0),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
                    modifier = Modifier.align(Alignment.TopCenter).padding(8.dp)
                ) {
                    Text(
                        note!!, fontSize = 11.sp, color = androidx.compose.ui.graphics.Color(0xFF8A5300),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}
