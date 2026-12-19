package com.luogen.filehub.ui

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.print.PrintManager
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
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
    fun invalidate(path: String) { map.keys.removeAll { it.substringBefore('|') == path } }
}

private class DocBridge(
    private val onHtml: (String) -> Unit,
    private val onStats: (String) -> Unit,
    private val onHint: (String) -> Unit
) {
    @JavascriptInterface
    fun save(html: String) {
        Handler(Looper.getMainLooper()).post { onHtml(html) }
    }

    @JavascriptInterface
    fun hint(msg: String) {
        Handler(Looper.getMainLooper()).post { onHint(msg) }
    }

    @JavascriptInterface
    fun stats(chars: Int, cjk: Int, words: Int, paras: Int) {
        Handler(Looper.getMainLooper()).post {
            onStats("字符 ${chars} · 中文 ${cjk} 字 · 词 ${words} 个 · 段/行 ${paras}")
        }
    }
}

/** 编辑工具栏里的一个动作 */
private data class EditAct(val label: String, val cmd: String, val arg: String? = null)

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun DocViewerScreen(nav: NavStack, path: String) {
    val ctx = LocalContext.current
    val file = remember(path) { File(path) }
    val key = remember(path) { path + "|" + file.length() + "|" + file.lastModified() }
    // 后缀被删掉的文件也要能编辑：按内容认清它到底是什么（docx/xlsx/pptx/odt…）
    val ext = remember(path) {
        val e = file.name.substringAfterLast('.', "").lowercase()
        if (e.isNotEmpty()) e else (try { com.luogen.filehub.data.TypeDetect.detectDeep(file) ?: "" } catch (_: Throwable) { "" })
    }
    val canWriteBack = ext in setOf("docx", "docm", "dotx")
    val canEdit = ext !in setOf("db", "sqlite", "sqlite3", "db3", "sqlitedb")

    var html by remember(path) { mutableStateOf(DocCache.get(key)?.html) }
    var note by remember(path) { mutableStateOf(DocCache.get(key)?.note) }
    var loading by remember(path) { mutableStateOf(html == null) }
    var editing by remember(path) { mutableStateOf(false) }
    var web by remember(path) { mutableStateOf<WebView?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    var pendingHtml by remember { mutableStateOf<String?>(null) }
    var pendingMode by remember { mutableStateOf("docx") }  // overwrite / docx / html
    var saving by remember { mutableStateOf(false) }
    var askSave by remember { mutableStateOf(false) }

    // 编辑功能用到的弹窗状态
    var showSize by remember { mutableStateOf(false) }
    var showColor by remember { mutableStateOf(false) }
    var colorKind by remember { mutableStateOf("foreColor") }
    var showTable by remember { mutableStateOf(false) }
    var showLink by remember { mutableStateOf(false) }
    var showReplace by remember { mutableStateOf(false) }
    var showStats by remember { mutableStateOf(false) }
    var statsText by remember { mutableStateOf("") }
    var showArt by remember { mutableStateOf(false) }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val dataUrl = with(ctx) {
            try {
                val bytes = contentResolver.openInputStream(uri)?.use { ins ->
                    // 边读边卡上限：不能先 readBytes() 再判断大小，几 GB 的图会先 OOM
                    val max = 32L * 1024 * 1024
                    val buf = java.io.ByteArrayOutputStream()
                    val tmp = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = ins.read(tmp)
                        if (n <= 0) break
                        total += n
                        if (total > max) return@use null
                        buf.write(tmp, 0, n)
                    }
                    buf.toByteArray()
                } ?: return@with null
                val mime = contentResolver.getType(uri) ?: "image/png"
                "data:$mime;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
            } catch (_: Throwable) { null }
        }
        if (dataUrl == null) toast = "这张图片读不出来"
        else web?.evaluateJavascript("window.insertImage('$dataUrl');", null)
    }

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
        val mode = pendingMode
        val overwrite = mode == "overwrite"
        saving = true
        val result = withContext(Dispatchers.IO) {
            if (mode == "html") {
                val base = file.nameWithoutExtension
                var target = File(file.parentFile, "$base-编辑版.html")
                var n = 2
                while (target.exists()) { target = File(file.parentFile, "$base-编辑版($n).html"); n++ }
                if (com.luogen.filehub.data.AtomicWrite.text(target, content)) "已另存为 ${target.name}" else "保存失败：没有写入权限或空间不足"
            } else if (overwrite) {
                val tmp = File(ctx.cacheDir, "doc_overwrite_${System.currentTimeMillis()}.docx")
                if (!HtmlToDocx.save(content, tmp, template = file)) return@withContext "写不出来：临时空间不足"
                val writable = file.canWrite() || file.setWritable(true)
                if (!writable) { tmp.delete(); return@withContext "原文件不可写（只读目录，或被别的应用占用）" }
                val ok = com.luogen.filehub.data.AtomicWrite.write(file) { out ->
                    tmp.inputStream().use { it.copyTo(out) }
                }
                tmp.delete()
                if (ok) "已保存（覆盖原文件）" else "覆盖失败：原文件没有被改动（可能被占用或空间不足）"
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
            DocCache.invalidate(path)
            AppState.markDataChanged()
        }
    }

    /**
     * 关键：点按钮时 WebView 在系统层是失焦的，此时 execCommand 一律被忽略。
     * 所以先 requestFocus/requestFocusFromTouch，再 post 到下一帧执行，并让 JS 自己再 setTimeout 一拍。
     */
    fun run(js: String) {
        val w = web ?: return
        w.requestFocus()
        w.requestFocusFromTouch()
        w.postDelayed({
            w.evaluateJavascript("setTimeout(function(){ $js },0)", null)
        }, 40)
    }
    fun cmd(a: EditAct) = run("window.applyCmd('${a.cmd}',${if (a.arg == null) "null" else "'${a.arg}'"})")

    fun exitEdit() {
        editing = false
        web?.evaluateJavascript("window.stopEdit&&window.stopEdit();", null)
    }

    BackHandler(enabled = true) { if (editing) exitEdit() else nav.pop() }

    // ── 保存确认 ──
    if (askSave) {
        AlertDialog(
            onDismissRequest = { askSave = false },
            containerColor = SurfaceDark,
            title = { Text(if (canWriteBack) "保存修改" else "这种格式不能原样回写", color = TextMain, fontSize = 16.sp) },
            text = {
                Text(
                    if (canWriteBack)
                        "「覆盖原文件」直接改掉这份 ${ext.uppercase()}：以原文件为模板，只换正文，图片和样式关系保留。\n「另存为副本」在旁边生成一个 -编辑版.docx，原文件不动。"
                    else
                        ".$ext 的内部结构不是网页，直接写回去会把文件写坏，所以只能另存。\n「另存为副本」会生成 $BASE_SUFFIX，原文件不动。",
                    color = TextDim, fontSize = 13.sp, lineHeight = 20.sp
                )
            },
            confirmButton = {
                if (canWriteBack) TextButton(onClick = {
                    askSave = false; pendingMode = "overwrite"
                    run("window.AndroidDoc&&AndroidDoc.save(document.querySelector('.paper').innerHTML)")
                }) { Text("覆盖原文件", color = BrandBlue) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { askSave = false }) { Text("取消", color = TextDim) }
                    TextButton(onClick = {
                        askSave = false; pendingMode = "docx"
                        run("window.AndroidDoc&&AndroidDoc.save(document.querySelector('.paper').innerHTML)")
                    }) { Text("另存docx", color = BrandBlue) }
                    TextButton(onClick = {
                        askSave = false; pendingMode = "html"
                        run("window.AndroidDoc&&AndroidDoc.save(document.querySelector('.paper').innerHTML)")
                    }) { Text("另存HTML", color = BrandBlue) }
                }
            }
        )
    }

    // ── 字号 ──
    if (showSize) {
        AlertDialog(
            onDismissRequest = { showSize = false },
            containerColor = SurfaceDark,
            title = { Text("字号", color = TextMain, fontSize = 16.sp) },
            text = {
                Column {
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        for (s in listOf(12, 14, 16, 18, 20, 24, 28, 32, 40)) {
                            TextButton(onClick = { showSize = false; run("window.fmtSize($s)") }) {
                                Text("$s", color = BrandBlue, fontSize = 13.sp)
                            }
                        }
                    }
                    Text("先选中要改的文字，再点字号。", color = TextDim, fontSize = 11.sp)
                }
            },
            confirmButton = { TextButton(onClick = { showSize = false }) { Text("关闭", color = TextDim) } }
        )
    }

    // ── 颜色 ──
    if (showColor) {
        val palette = listOf(
            "#000000", "#333333", "#666666", "#999999", "#FFFFFF", "#E53935", "#FB8C00", "#FDD835",
            "#43A047", "#00ACC1", "#1E88E5", "#5E35B1", "#8E24AA", "#D81B60", "#6D4C41", "#00897B"
        )
        AlertDialog(
            onDismissRequest = { showColor = false },
            containerColor = SurfaceDark,
            title = { Text(if (colorKind == "foreColor") "字体颜色" else "高亮底色", color = TextMain, fontSize = 16.sp) },
            text = {
                Column {
                    for (row in palette.chunked(8)) {
                        Row {
                            for (c in row) {
                                Box(
                                    Modifier.padding(6.dp).size(28.dp).background(Color(android.graphics.Color.parseColor(c)), CircleShape)
                                        .border(1.dp, Color(0x33FFFFFF), CircleShape)
                                        .clickable {
                                            showColor = false
                                            if (colorKind == "foreColor") run("window.fmtColor('$c')")
                                            else run("window.fmtBg('$c')")
                                        }
                                )
                            }
                        }
                    }
                    Text("先选中文字再点颜色；高亮底色适合做标记。", color = TextDim, fontSize = 11.sp)
                }
            },
            confirmButton = { TextButton(onClick = { showColor = false }) { Text("关闭", color = TextDim) } }
        )
    }

    // ── 插入表格 ──
    if (showTable) {
        var rows by remember { mutableStateOf("3") }
        var cols by remember { mutableStateOf("3") }
        AlertDialog(
            onDismissRequest = { showTable = false },
            containerColor = SurfaceDark,
            title = { Text("插入表格", color = TextMain, fontSize = 16.sp) },
            text = {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("行数", color = TextDim, fontSize = 13.sp)
                        Spacer(Modifier.width(8.dp))
                        OutlinedTextField(
                            value = rows, onValueChange = { rows = it.filter { ch -> ch.isDigit() }.take(2) },
                            modifier = Modifier.width(80.dp), singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("列数", color = TextDim, fontSize = 13.sp)
                        Spacer(Modifier.width(8.dp))
                        OutlinedTextField(
                            value = cols, onValueChange = { cols = it.filter { ch -> ch.isDigit() }.take(2) },
                            modifier = Modifier.width(80.dp), singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val r = rows.toIntOrNull()?.coerceIn(1, 30) ?: 3
                    val c = cols.toIntOrNull()?.coerceIn(1, 10) ?: 3
                    showTable = false
                    run("window.insertTable($r,$c)")
                }) { Text("插入", color = BrandBlue) }
            },
            dismissButton = { TextButton(onClick = { showTable = false }) { Text("取消", color = TextDim) } }
        )
    }

    // ── 插入链接 ──
    if (showLink) {
        var url by remember { mutableStateOf("https://") }
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showLink = false },
            containerColor = SurfaceDark,
            title = { Text("插入链接", color = TextMain, fontSize = 16.sp) },
            text = {
                Column {
                    OutlinedTextField(value = url, onValueChange = { url = it }, singleLine = true, label = { Text("网址") })
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, label = { Text("显示文字（可空）") })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (!url.startsWith("http")) { toast = "网址要以 http:// 或 https:// 开头"; return@TextButton }
                    showLink = false
                    fun jsq(v: String) = v.replace("\\", "\\\\").replace("'", "\\'")
                    run("window.insertLink('${jsq(url)}','${jsq(text)}')")
                }) { Text("插入", color = BrandBlue) }
            },
            dismissButton = { TextButton(onClick = { showLink = false }) { Text("取消", color = TextDim) } }
        )
    }

    // ── 查找替换 ──
    if (showReplace) {
        var find by remember { mutableStateOf("") }
        var repl by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showReplace = false },
            containerColor = SurfaceDark,
            title = { Text("查找替换", color = TextMain, fontSize = 16.sp) },
            text = {
                Column {
                    OutlinedTextField(value = find, onValueChange = { find = it }, singleLine = true, label = { Text("查找") })
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = repl, onValueChange = { repl = it }, singleLine = true, label = { Text("替换为（留空=删除）") })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (find.isBlank()) { toast = "先输入要查找的内容"; return@TextButton }
                    showReplace = false
                    val f = find.replace("\\", "\\\\").replace("'", "\\'")
                    val r = repl.replace("\\", "\\\\").replace("'", "\\'")
                    web?.evaluateJavascript("window.replaceAll('$f','$r');", null)
                    toast = "已全部替换，可在文档里核对"
                }) { Text("全部替换", color = BrandBlue) }
            },
            dismissButton = { TextButton(onClick = { showReplace = false }) { Text("取消", color = TextDim) } }
        )
    }

    // ── 艺术字 ──
    if (showArt) {
        var artText by remember { mutableStateOf("罗根文件管家") }
        var artStyle by remember { mutableStateOf(0) }
        val artNames = listOf("落日金", "深海蓝", "霓虹紫", "薄荷绿", "琥珀黄")
        val artColors = listOf(
            listOf(0xFFFF2D55, 0xFFFF9500, 0xFFFFD60A),
            listOf(0xFF00C6FF, 0xFF0072FF, 0xFF00C6FF),
            listOf(0xFF8E2DE2, 0xFFFF0080, 0xFF8E2DE2),
            listOf(0xFF11998E, 0xFF38EF7D, 0xFF11998E),
            listOf(0xFFF7971E, 0xFFFFD200, 0xFFF7971E)
        )
        AlertDialog(
            onDismissRequest = { showArt = false },
            containerColor = SurfaceDark,
            title = { Text("艺术字", color = TextMain, fontSize = 16.sp) },
            text = {
                Column {
                    OutlinedTextField(
                        value = artText, onValueChange = { artText = it }, singleLine = true,
                        label = { Text("文字") }
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        for (i in artNames.indices) {
                            val cs = artColors[i]
                            val on = artStyle == i
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (on) Color(0x33FFFFFF) else Color(0x11FFFFFF),
                                modifier = Modifier.padding(end = 6.dp).clickable { artStyle = i }
                            ) {
                                Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                                    for (c in cs) {
                                        Box(Modifier.padding(horizontal = 1.dp).size(10.dp).background(Color(c), CircleShape))
                                    }
                                    Spacer(Modifier.width(6.dp))
                                    Text(artNames[i], color = if (on) BrandBlue else TextDim, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "光标放在正文里就直接插入一段艺术字；先选中文字再点，就是把那段字变成艺术字。",
                        color = TextDim, fontSize = 11.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val t = artText.replace("\\", "").replace("'", "").replace("\n", " ")
                    showArt = false
                    run("window.wordArt('$t',$artStyle)")
                }) { Text("插入", color = BrandBlue) }
            },
            dismissButton = { TextButton(onClick = { showArt = false }) { Text("取消", color = TextDim) } }
        )
    }

    if (showStats) {
        AlertDialog(
            onDismissRequest = { showStats = false },
            containerColor = SurfaceDark,
            title = { Text("字数统计", color = TextMain, fontSize = 16.sp) },
            text = { Text(statsText.ifBlank { "统计中…" }, color = TextDim, fontSize = 13.sp) },
            confirmButton = { TextButton(onClick = { showStats = false }) { Text("好", color = BrandBlue) } }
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
                    IconButton(onClick = { nav.pop() }) { Icon(Icons.Filled.ArrowBack, "返回", tint = TextMain) }
                    Column(Modifier.weight(1f)) {
                        Text(file.name, fontSize = 14.sp, color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            when {
                                loading -> "正在还原排版…"
                                saving -> "正在保存…"
                                editing -> if (canWriteBack) "编辑中 · 可覆盖原文件" else "编辑中 · 只能另存"
                                else -> "${ext.uppercase()} · 版式已还原"
                            },
                            fontSize = 10.sp, color = if (editing) BrandBlue else TextDim, maxLines = 1
                        )
                    }
                    IconButton(onClick = {
                        val txt = runCatching { OfficeText.cacheText(ctx, file) }.getOrNull()
                        if (txt != null) nav.push(Screen.TextView(txt.absolutePath, readOnly = true))
                        else toast = "这个文档抽不出纯文字（可能全是图片）"
                    }) { Icon(Icons.Filled.Article, "纯文本", tint = TextMain) }
                    if (canEdit) IconButton(onClick = {
                        if (!editing) { editing = true; run("window.startEdit&&window.startEdit();") }
                        else askSave = true
                    }) {
                        Icon(
                            if (editing) Icons.Filled.Save else Icons.Filled.Edit,
                            if (editing) "保存" else "编辑",
                            tint = if (editing) BrandBlue else TextMain
                        )
                    }
                    IconButton(onClick = {
                        try {
                            val pm = ctx.getSystemService(Context.PRINT_SERVICE) as? PrintManager
                            val w = web
                            if (pm != null && w != null) {
                                pm.print(file.name, w.createPrintDocumentAdapter(file.name), null)
                            } else toast = "这台设备没有打印服务，无法导出 PDF"
                        } catch (_: Throwable) { toast = "导出失败：打印服务不可用" }
                    }) { Icon(Icons.Filled.Print, "打印/导出PDF", tint = TextMain) }
                    IconButton(onClick = {
                        FileOps.share(ctx, listOf(FileItem(path = path, name = file.name, mime = "")))
                    }) { Icon(Icons.Filled.Share, "分享", tint = TextMain) }
                    IconButton(onClick = {
                        val ok = FileOps.openWithOther(ctx, path, "")
                        if (!ok) toast = "没有找到能打开文档的应用"
                    }) { Icon(Icons.Filled.OpenInBrowser, "其它应用", tint = TextMain) }
                }

                if (editing) {
                    BarRow {
                        EditBtn("撤销") { run("window.applyCmd('undo',null)") }
                        EditBtn("重做") { run("window.applyCmd('redo',null)") }
                        Divider1()
                        EditBtn("粗体", bold = true) { run("window.fmtToggle('b')") }
                        EditBtn("斜体", italic = true) { run("window.fmtToggle('i')") }
                        EditBtn("下划线", underline = true) { run("window.fmtToggle('u')") }
                        EditBtn("~~删~~") { run("window.fmtToggle('s')") }
                        EditBtn("x²") { run("window.fmtToggle('sup')") }
                        EditBtn("x₂") { run("window.fmtToggle('sub')") }
                        EditBtn("艺术字") { showArt = true }
                        Divider1()
                        EditBtn("字号") { showSize = true }
                        EditBtn("字色") { colorKind = "foreColor"; showColor = true }
                        EditBtn("高亮") { colorKind = "hiliteColor"; showColor = true }
                        EditBtn("清格式") { run("window.clearFmt()") }
                    }
                    BarRow {
                        EditBtn("正文") { run("window.setBlock('p')") }
                        EditBtn("H1") { run("window.setBlock('h1')") }
                        EditBtn("H2") { run("window.setBlock('h2')") }
                        EditBtn("H3") { run("window.setBlock('h3')") }
                        EditBtn("引用") { run("window.setBlock('blockquote')") }
                        Divider1()
                        EditBtn("左") { run("window.alignBlocks('left')") }
                        EditBtn("居中") { run("window.alignBlocks('center')") }
                        EditBtn("右") { run("window.alignBlocks('right')") }
                        EditBtn("两端") { run("window.alignBlocks('justify')") }
                        Divider1()
                        EditBtn("• 列表") { run("window.applyCmd('insertUnorderedList',null)") }
                        EditBtn("1. 列表") { run("window.applyCmd('insertOrderedList',null)") }
                        EditBtn("←缩进") { run("window.applyCmd('outdent',null)") }
                        EditBtn("缩进→") { run("window.applyCmd('indent',null)") }
                    }
                    BarRow {
                        EditBtn("插入表格") { showTable = true }
                        EditBtn("插入链接") { showLink = true }
                        EditBtn("插入图片") { imagePicker.launch("image/*") }
                        EditBtn("分割线") { run("window.insertHR()") }
                        Divider1()
                        EditBtn("插入日期") {
                            val d = java.text.SimpleDateFormat("yyyy年MM月dd日", java.util.Locale.CHINA).format(java.util.Date())
                            run("window.insertDate('$d')")
                        }
                        EditBtn("全选") { run("window.applyCmd('selectAll',null)") }
                        EditBtn("复制") { run("window.applyCmd('copy',null)") }
                        EditBtn("剪切") { run("window.applyCmd('cut',null)") }
                        Divider1()
                        EditBtn("查找替换") { showReplace = true }
                        EditBtn("字数") { showStats = true; run("window.stats()") }
                        EditBtn("退出编辑") { exitEdit() }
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
                                    view?.evaluateJavascript(DOC_EDITOR_JS, null)
                                }
                            }
                            webChromeClient = WebChromeClient()
                            addJavascriptInterface(
                                DocBridge({ h -> pendingHtml = h }, { s -> statsText = s }, { m -> toast = m }),
                                "AndroidDoc"
                            )
                            tag = key
                            web = this
                            loadDataWithBaseURL(null, body, "text/html", "UTF-8", null)
                        }
                    },
                    update = { w ->
                        if (w.tag != key) { w.tag = key; w.loadDataWithBaseURL(null, body, "text/html", "UTF-8", null) }
                    },
                    // 返回时先把页面切走，WebView 的销毁放到下一拍再做。
                    // loadUrl("about:blank") + destroy() 在部分机器上会同步卡 1 秒，
                    // 表现就是“按返回要等一秒才回去”。页面先回去，销毁异步做。
                    onRelease = { w ->
                        try { w.stopLoading() } catch (_: Throwable) {}
                        Handler(Looper.getMainLooper()).postDelayed({
                            try { w.destroy() } catch (_: Throwable) {}
                        }, 120)
                    }
                )
                if (saving) {
                    Surface(color = SurfaceDark, shape = RoundedCornerShape(12.dp), modifier = Modifier.align(Alignment.Center)) {
                        Text("正在保存…", color = TextMain, fontSize = 13.sp, modifier = Modifier.padding(16.dp))
                    }
                }
            }
            toast?.let {
                Surface(
                    color = SurfaceDark, shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp)
                ) {
                    Text(it, fontSize = 12.sp, color = TextMain, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                }
            }
            if (note != null && !editing) {
                Surface(
                    color = Color(0xFFFFF4E0), shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.align(Alignment.TopCenter).padding(8.dp)
                ) {
                    Text(note!!, fontSize = 11.sp, color = Color(0xFF8A5300), modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                }
            }
        }
    }
}

private const val BASE_SUFFIX = "-编辑版.docx"

@Composable
private fun BarRow(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

@Composable
private fun Divider1() {
    Box(Modifier.padding(horizontal = 4.dp).width(1.dp).height(18.dp).background(Color(0x22FFFFFF)))
}

@Composable
private fun EditBtn(
    label: String,
    bold: Boolean = false,
    italic: Boolean = false,
    underline: Boolean = false,
    onClick: () -> Unit
) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
        Text(
            label, fontSize = 12.sp, color = BrandBlue,
            fontWeight = if (bold) androidx.compose.ui.text.font.FontWeight.Bold else null,
            fontStyle = if (italic) androidx.compose.ui.text.font.FontStyle.Italic else null,
            textDecoration = if (underline) androidx.compose.ui.text.style.TextDecoration.Underline else null
        )
    }
}
