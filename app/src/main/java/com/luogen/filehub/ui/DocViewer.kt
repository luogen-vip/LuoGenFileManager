package com.luogen.filehub.ui

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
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

/** 选区记忆 + 存选区后再执行命令：解决“点工具栏没反应”（点按钮时 WebView 失焦、选区丢失） */
private const val JS_SETUP = """
(function(){
  if(window.__docReady) return; window.__docReady=true;
  window.__range=null;
  document.addEventListener('selectionchange',function(){
    var s=window.getSelection();
    if(s&&s.rangeCount>0){try{window.__range=s.getRangeAt(0).cloneRange();}catch(e){}}
  });
  window.startEdit=function(){
    var p=document.querySelector('.paper'); if(!p) return;
    p.setAttribute('contenteditable','true'); document.body.classList.add('editing');
    p.focus();
  };
  window.stopEdit=function(){
    var p=document.querySelector('.paper'); if(!p) return;
    p.removeAttribute('contenteditable'); document.body.classList.remove('editing');
  };
  window.applyCmd=function(cmd,val){
    var p=document.querySelector('.paper'); if(!p) return 'no-paper';
    p.focus();
    var s=window.getSelection();
    if(window.__range){try{s.removeAllRanges();s.addRange(window.__range);}catch(e){}}
    try{document.execCommand('styleWithCSS',false,true);}catch(e){}
    document.execCommand(cmd,false,val||null);
    if(s&&s.rangeCount>0){try{window.__range=s.getRangeAt(0).cloneRange();}catch(e){}}
    return 'ok';
  };
})();
"""

/**
 * 文档查看 / 编辑页。
 * 查看：docx/xlsx/pptx/odt/rtf/doc 一律还原成带样式的 HTML，用 WebView 渲染。
 * 编辑：docx/docm 可「覆盖原文件」保存（以原文件为模板，只换正文，图片和样式关系保留），也可另存副本；
 *       其它格式（xlsx/pptx/odt/old doc/rtf）结构不是 HTML，写回去会损坏文件，只能另存为 docx。
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun DocViewerScreen(nav: NavStack, path: String) {
    val ctx = LocalContext.current
    val file = remember(path) { File(path) }
    val key = remember(path) { path + "|" + file.length() + "|" + file.lastModified() }
    val ext = remember(path) { file.name.substringAfterLast('.', "").lowercase() }
    val canWriteBack = ext in setOf("docx", "docm", "dotx")
    val canEdit = ext !in setOf("db", "sqlite", "sqlite3", "db3", "sqlitedb")

    var html by remember(path) { mutableStateOf(DocCache.get(key)?.html) }
    var note by remember(path) { mutableStateOf(DocCache.get(key)?.note) }
    var loading by remember(path) { mutableStateOf(html == null) }
    var editing by remember(path) { mutableStateOf(false) }
    var web by remember(path) { mutableStateOf<WebView?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    var pendingHtml by remember { mutableStateOf<String?>(null) }
    var pendingOverwrite by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var askSave by remember { mutableStateOf(false) }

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
        kotlinx.coroutines.delay(2800)
        if (toast == t) toast = null
    }

    LaunchedEffect(pendingHtml) {
        val content = pendingHtml ?: return@LaunchedEffect
        val overwrite = pendingOverwrite
        saving = true
        val result = withContext(Dispatchers.IO) {
            if (overwrite) {
                val tmp = File(ctx.cacheDir, "doc_overwrite_${System.currentTimeMillis()}.docx")
                val ok = HtmlToDocx.save(content, tmp, template = file)
                if (!ok) return@withContext "写不出来：这台机器上没有可用的临时空间"
                val writable = file.canWrite() || file.setWritable(true)
                if (!writable) { tmp.delete(); return@withContext "原文件不可写（只读目录，或是别的应用正在占用）" }
                val copied = try {
                    tmp.inputStream().use { ins -> file.outputStream().use { out -> ins.copyTo(out) } }
                    true
                } catch (e: Throwable) { false }
                tmp.delete()
                if (!copied) "覆盖失败：${e_message(null)}，原文件可能正在被占用"
                else "已保存（覆盖原文件）"
            } else {
                val base = file.nameWithoutExtension
                var target = File(file.parentFile, "$base-编辑版.docx")
                var n = 2
                while (target.exists()) { target = File(file.parentFile, "$base-编辑版($n).docx"); n++ }
                if (HtmlToDocx.save(content, target, template = if (canWriteBack) file else null))
                    "已另存为 ${target.name}"
                else "保存失败：没有写入权限，或存储空间不足"
            }
        }
        saving = false
        pendingHtml = null
        toast = result
        if (overwrite && result.startsWith("已保存")) {
            editing = false
            web?.evaluateJavascript("window.stopEdit&&window.stopEdit();", null)
            DocCache.put(key, DocHtml.Result(html ?: "", note))
            AppState.markDataChanged()
        }
    }

    fun exitEdit() {
        editing = false
        web?.evaluateJavascript("window.stopEdit&&window.stopEdit();", null)
    }

    BackHandler(enabled = true) {
        if (editing) exitEdit() else nav.pop()
    }

    if (askSave) {
        AlertDialog(
            onDismissRequest = { askSave = false },
            containerColor = SurfaceDark,
            title = { Text(if (canWriteBack) "保存修改" else "这种格式不能原样回写", color = TextMain, fontSize = 16.sp) },
            text = {
                Text(
                    if (canWriteBack)
                        "「覆盖原文件」会直接改掉这份 ${ext.uppercase()}（图片、样式照样保留，正文用你改过的内容）。\n「另存为副本」会生成一个 -编辑版.docx，原文件不动。"
                    else
                        ".$ext 的结构不是网页，直接把改动写回去会把文件写坏，所以只能另存。\n点「另存为 docx」会在旁边生成 $file$BASE_SUFFIX 的副本，原文件不动。",
                    color = TextDim, fontSize = 13.sp, lineHeight = 20.sp
                )
            },
            confirmButton = {
                if (canWriteBack) TextButton(onClick = {
                    askSave = false
                    pendingOverwrite = true
                    web?.evaluateJavascript("window.AndroidDoc&&AndroidDoc.save(document.querySelector('.paper').innerHTML)", null)
                }) { Text("覆盖原文件", color = BrandBlue) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { askSave = false }) { Text("取消", color = TextDim) }
                    TextButton(onClick = {
                        askSave = false
                        pendingOverwrite = false
                        web?.evaluateJavascript("window.AndroidDoc&&AndroidDoc.save(document.querySelector('.paper').innerHTML)", null)
                    }) { Text("另存为副本", color = BrandBlue) }
                }
            }
        )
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
                        Text(
                            when {
                                loading -> "正在还原排版…"
                                saving -> "正在保存…"
                                editing -> if (canWriteBack) "编辑中 · 可覆盖原文件" else "编辑中 · 只能另存"
                                else -> "${ext.uppercase()} · 版式已还原"
                            },
                            fontSize = 10.sp,
                            color = if (editing) BrandBlue else TextDim, maxLines = 1
                        )
                    }
                    IconButton(onClick = {
                        val txt = runCatching { OfficeText.cacheText(ctx, file) }.getOrNull()
                        if (txt != null) nav.push(Screen.TextView(txt.absolutePath))
                        else toast = "这个文档抽不出纯文字（可能全是图片）"
                    }) { Icon(Icons.Filled.Article, "纯文本", tint = TextMain) }
                    if (canEdit) IconButton(onClick = {
                        if (!editing) {
                            editing = true
                            web?.evaluateJavascript("window.startEdit&&window.startEdit();", null)
                        } else {
                            askSave = true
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
                        data class Cmd(val label: String, val cmd: String, val arg: String? = null)
                        val cmds = listOf(
                            Cmd("粗体", "bold"), Cmd("斜体", "italic"), Cmd("下划线", "underline"),
                            Cmd("标题", "formatBlock", "h2"), Cmd("正文", "formatBlock", "p"),
                            Cmd("项目符号", "insertUnorderedList"), Cmd("缩进", "indent"),
                            Cmd("撤销", "undo"), Cmd("重做", "redo")
                        )
                        for (c in cmds) {
                            TextButton(onClick = {
                                val js = "window.applyCmd('${c.cmd}',${if (c.arg == null) "null" else "'${c.arg}'"})"
                                web?.requestFocus()
                                web?.evaluateJavascript(js, null)
                            }) { Text(c.label, fontSize = 12.sp, color = BrandBlue) }
                        }
                        TextButton(onClick = { exitEdit() }) { Text("退出编辑", fontSize = 12.sp, color = TextDim) }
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
                            }
                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView?, url: String?) {
                                    view?.evaluateJavascript(JS_SETUP, null)
                                }
                            }
                            webChromeClient = WebChromeClient()
                            addJavascriptInterface(DocBridge { h -> pendingHtml = h }, "AndroidDoc")
                            tag = key
                            web = this
                            loadDataWithBaseURL(null, body, "text/html", "UTF-8", null)
                        }
                    },
                    update = { w -> if (w.tag != key) { w.tag = key; w.loadDataWithBaseURL(null, body, "text/html", "UTF-8", null) } },
                    onRelease = { w ->
                        try { w.loadUrl("about:blank"); w.destroy() } catch (_: Throwable) {}
                    }
                )
                if (saving) {
                    Surface(
                        color = SurfaceDark, shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                        modifier = Modifier.align(Alignment.Center)
                    ) { Text("正在保存…", color = TextMain, fontSize = 13.sp, modifier = Modifier.padding(16.dp)) }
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

private const val BASE_SUFFIX = "-编辑版.docx"

private fun e_message(t: Throwable?): String = t?.message ?: "原因未知"
