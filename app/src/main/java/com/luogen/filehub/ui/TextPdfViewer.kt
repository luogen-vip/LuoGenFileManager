package com.luogen.filehub.ui

import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.FileOps
import com.luogen.filehub.data.TypeDetect
import com.luogen.filehub.model.FileItem
import com.luogen.filehub.model.toFullTime
import com.luogen.filehub.model.toSizeText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextViewerScreen(nav: NavStack, path: String, readOnly: Boolean = false) {
    val ctx = LocalContext.current
    val file = remember(path) { File(path) }
    // 大文件走分块编辑器：能看也能改，不会因为字数多把主线程卡死
    if (remember(path) { File(path).length() > 32L * 1024 }) {
        ChunkEditorScreen(nav, path)
        return
    }
    var text by remember(path) { mutableStateOf("") }
    var original by remember(path) { mutableStateOf("") }
    var editing by remember(path) { mutableStateOf(false) }
    var loading by remember(path) { mutableStateOf(true) }
    var editable by remember(path) { mutableStateOf(true) }
    var binary by remember(path) { mutableStateOf(false) }
    var truncated by remember(path) { mutableStateOf(false) }
    var bigFile by remember(path) { mutableStateOf(false) }
    var askExit by remember { mutableStateOf(false) }
    // 保存要写盘 + fsync + 回读校验，全部在后台线程做；保存中禁用按钮，避免连点排一串
    var saving by remember { mutableStateOf(false) }
    // 预览里的选中区间、编辑框里的选中区间：都自己存着，
    // 键盘弹出/焦点变化/重组都不会把选中范围弄丢。
    var previewSel by remember(path) { mutableStateOf(androidx.compose.ui.text.TextRange.Zero) }
    var editSel by remember(path) { mutableStateOf(androidx.compose.ui.text.TextRange.Zero) }
    val saveScope = rememberCoroutineScope()
    var toast by remember { mutableStateOf<String?>(null) }
    var openInfo by remember { mutableStateOf(false) }
    // 原文件编码 + BOM：保存时按原样写回，GBK / UTF-16 不会被转成 UTF-8 变乱码
    var enc by remember(path) { mutableStateOf(Charsets.UTF_8) }
    var bom by remember(path) { mutableStateOf(ByteArray(0)) }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    // 点铅笔进编辑后直接把焦点给输入框，键盘自己弹出来，不用再点一下
    val editFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(editing) {
        if (editing) {
            try { editFocus.requestFocus() } catch (_: Throwable) {}
        } else {
            // 退出编辑后清掉旧的选区，免得下次打开还带着一段莫名其妙的高亮
            previewSel = androidx.compose.ui.text.TextRange.Zero
            editSel = androidx.compose.ui.text.TextRange.Zero
        }
    }

    LaunchedEffect(path) {
        withContext(Dispatchers.IO) {
            val ok = try { TypeDetect.looksText(file) || file.length() == 0L } catch (_: Throwable) { false }
            // 二进制/非 UTF-8 也照样显示出来（可能乱码）
            // 大文本只读：几百万字的字符串塞进可编辑控件会把主线程卡死（就是“无响应”那种）
            val limit = 2L * 1024 * 1024
            val cut = file.length() > limit
            val bytes = try {
                if (cut) {
                    java.io.FileInputStream(file).use { ins ->
                        val buf = ByteArray(limit.toInt())
                        var n = 0
                        while (n < buf.size) {
                            val r = ins.read(buf, n, buf.size - n)
                            if (r <= 0) break
                            n += r
                        }
                        buf.copyOf(n)
                    }
                } else file.readBytes()
            } catch (_: Throwable) {
                null
            }
            val sn = if (bytes != null) com.luogen.filehub.data.TextSniff.sniff(bytes)
            else com.luogen.filehub.data.TextSniff.Sniffed(Charsets.UTF_8, ByteArray(0))
            val content = if (bytes != null) com.luogen.filehub.data.TextSniff.decode(bytes) else ""
            // 超过 128 KB 就不给编辑了：几十万字的输入框一样会卡主线程，只读预览更稳
            val big = file.length() > 128L * 1024
            withContext(Dispatchers.Main) {
                editable = !big && !cut && !readOnly
                binary = !ok
                truncated = cut
                bigFile = big
                text = content
                original = content
                enc = sn.charset
                bom = sn.bom
                loading = false
            }
        }
    }

    /** 按原编码写回；原编码存不下新字符时才退回 UTF-8，并把原因说出来 */
    fun saveNow(): String {
        val encoded = text.toByteArray(enc)
        val same = try { String(encoded, enc) == text } catch (_: Throwable) { false }
        val data = if (same) bom + encoded else text.toByteArray(Charsets.UTF_8)
        val ok = com.luogen.filehub.data.AtomicWrite.bytes(file, data)
        if (!ok) return "保存失败：原文件没有被改动（可能是空间不足、只读或文件被占用）"
        return if (same) "已保存（${enc.name()}，${text.length} 字符）"
        else "原编码 ${enc.name()} 存不下新内容，已按 UTF-8 保存"
    }

    /**
     * 真正执行一次保存：编码 → 原子写 → fsync → 回读校验 → 更新列表，全在 IO 线程。
     * 这些之前都在点击回调里同步跑，写盘 fsync 一慢整个界面就冻住几秒（长按松手时最明显）。
     */
    fun doSave(onDone: (String?) -> Unit) {
        if (saving) return
        saving = true
        saveScope.launch {
            val body = text
            val msg = try {
                withContext(Dispatchers.IO) {
                    val m = saveNow()
                    // 回读校验，确保真的写进磁盘
                    val back = try { file.readText() } catch (_: Throwable) { "" }
                    if (enc == Charsets.UTF_8 && back != body) {
                        throw IllegalStateException("写入后校验不一致（可能没有写入权限）")
                    }
                    m
                }
            } catch (t: Throwable) {
                "保存失败：${t.message ?: t.javaClass.simpleName}"
            }
            if (!msg.startsWith("保存失败")) {
                original = body
                editing = false
                AppState.patchFile(path)
            }
            saving = false
            onDone(msg)
        }
    }

    BackHandler {
        when {
            editing && text != original -> askExit = true
            editing -> { text = original; editing = false }   // 没改就退出编辑，回到预览
            else -> nav.pop()
        }
    }

    Scaffold(
        containerColor = BgDeep,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(file.name, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(
                            "${file.length().toSizeText()} · " + when {
                                editing -> "编辑中（未保存）"
                                readOnly -> "预览缓存 · 只读（改动不会写回原文件）"
                                bigFile || truncated -> "大文件 · 只读预览"
                                binary -> "乱码/二进制 · 可编辑"
                                else -> "可编辑文本"
                            },
                            fontSize = 11.sp, color = TextDim
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = {
                        when {
                            editing && text != original -> askExit = true
                            editing -> { text = original; editing = false }
                            else -> nav.pop()
                        }
                    }) { Icon(Icons.Filled.ArrowBack, null) }
                },
                actions = {
                    IconButton(onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(text)); toast = "全文已复制" }) {
                        Icon(Icons.Filled.ContentCopy, null)
                    }
                    if (editable) {
                        if (editing) {
                            IconButton(
                                enabled = !saving,
                                onClick = { doSave { msg -> toast = msg } }
                            ) {
                                if (saving) CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = GoodGreen
                                ) else Icon(Icons.Filled.Save, null, tint = GoodGreen)
                            }
                        } else {
                            IconButton(onClick = {
                                // 预览里已经选好了一段（比如要删的整段），进编辑时把选区带上，
                                // 键盘弹出来选区还在，可以直接删，不用再重新划一遍。
                                editSel = previewSel
                                editing = true
                            }) { Icon(Icons.Filled.Edit, null) }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BgDeep)
            )
        },
        bottomBar = {
            Surface(color = SurfaceDark) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    val fi = FileItem(path = path, name = file.name, size = file.length(), mime = TypeDetect.mimeOf(file.name))
                    DocAction("分享", Icons.Filled.Share) { FileOps.share(ctx, listOf(fi)) }
                    DocAction("详情", Icons.Filled.Info) { openInfo = true }
                    DocAction("删除", Icons.Filled.DeleteOutline) {
                        if (FileOps.deleteToTrash(ctx, listOf(fi)) > 0) {
                            AppState.markDataChanged(); AppState.countsDirty = true; nav.pop()
                        }
                    }
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = BrandBlue) }
                !editable -> Column(Modifier.fillMaxSize()) {
                    Surface(color = WarnAmber.copy(alpha = 0.12f)) {
                        Text(
                            if (readOnly)
                                "这是从原文件生成的预览缓存，只读显示；这里保存不会写回原文件，要改内容请打开原文件。"
                            else if (bigFile || truncated)
                                "文件较大（${file.length().toSizeText()}），已切换为只读预览，只显示前 2 MB。大文件逐段渲染，不会卡住；需要完整编辑请用电脑端或其他编辑器。"
                            else
                                "这个文件可能是二进制或特殊编码，下面是按文本方式直接显示的内容，出现乱码是正常的；不能在这里编辑。",
                            color = WarnAmber, fontSize = 11.sp, modifier = Modifier.fillMaxWidth().padding(12.dp)
                        )
                    }
                    TextBodyView(
                        androidx.compose.ui.text.input.TextFieldValue(text.ifEmpty { "（读不出可显示的内容）" }, previewSel),
                        { previewSel = it.selection },
                        editable = false,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                editing -> Column(Modifier.fillMaxSize()) {
                    if (binary) {
                        Surface(color = WarnAmber.copy(alpha = 0.12f)) {
                            Text(
                                "这是按文本显示的乱码/二进制内容，保存后会以纯文本覆盖原文件。",
                                color = WarnAmber, fontSize = 11.sp, modifier = Modifier.fillMaxWidth().padding(10.dp)
                            )
                        }
                    }
                    Box(
                        Modifier.fillMaxSize().padding(8.dp)
                            .border(1.dp, TextDim.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                            .clip(RoundedCornerShape(8.dp))
                    ) {
                        TextBodyView(
                            androidx.compose.ui.text.input.TextFieldValue(text, editSel),
                            { v ->
                                text = v.text
                                editSel = v.selection
                            },
                            editable = true,
                            modifier = Modifier.fillMaxSize(),
                            focusRequester = editFocus
                        )
                    }
                }
                text.isEmpty() -> Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(Icons.Filled.Article, null, tint = TextDim, modifier = Modifier.size(42.dp))
                    Spacer(Modifier.height(10.dp))
                    Text("这个文件是空的", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                    Text("文件里没有任何内容（0 字节），不是没有加载出来。点右上角编辑可以直接写内容。", fontSize = 12.sp, color = TextDim)
                }
                else -> Column(Modifier.fillMaxSize()) {
                    if (binary || truncated) {
                        Surface(color = WarnAmber.copy(alpha = 0.12f)) {
                            Text(
                                (if (truncated) "文件较大，只显示前 2 MB；" else "") +
                                    "乱码是二进制内容按文本显示的结果，点右上角编辑可以直接改写并保存覆盖。",
                                color = WarnAmber, fontSize = 11.sp, modifier = Modifier.fillMaxWidth().padding(10.dp)
                            )
                        }
                    }
                    TextBodyView(
                        androidx.compose.ui.text.input.TextFieldValue(text, previewSel),
                        { previewSel = it.selection },
                        editable = false,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }

    if (openInfo) {
        val rows = listOf(
            "文件名" to file.name,
            "大小" to file.length().toSizeText(),
            "类型" to TypeDetect.labelOf(file.name, TypeDetect.mimeOf(file.name), file),
            "修改时间" to try { file.lastModified().toString() } catch (_: Throwable) { "" },
            "路径" to path
        )
        AlertDialog(
            onDismissRequest = { openInfo = false },
            title = { Text("文件详情") },
            text = {
                Column {
                    rows.forEach { (k, v) ->
                        Text(k, fontSize = 11.sp, color = TextDim)
                        Text(v, fontSize = 13.sp, color = TextMain)
                        Spacer(Modifier.height(6.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { openInfo = false }) { Text("关闭") } }
        )
    }

    if (askExit) {
        AlertDialog(
            onDismissRequest = { askExit = false },
            title = { Text("还没保存") },
            text = { Text("你修改了内容但没有保存。要保存吗？两个选择都会回到预览页。") },
            confirmButton = {
                TextButton(onClick = {
                    askExit = false
                    doSave { msg -> toast = msg }
                }) { Text("保存") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        text = original
                        editing = false
                        askExit = false
                    }) { Text("不保存") }
                    TextButton(onClick = { askExit = false }) { Text("继续编辑") }
                }
            }
        )
    }

    LaunchedEffect(toast) {
        toast?.let {
            android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_SHORT).show()
            toast = null
        }
    }
}

@Composable
internal fun DocAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Column(
        Modifier.clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, null, tint = BrandBlue, modifier = Modifier.size(20.dp))
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 10.sp, color = TextDim)
    }
}

/** 大文本分块 + 懒加载：几百万字也不会一次性排版，避免主线程卡死 */
@Composable
private fun BigTextBody(text: String, modifier: Modifier = Modifier) {
    if (text.length <= 60_000) {
        SelectionContainer {
            Text(
                text,
                modifier = modifier.verticalScroll(rememberScrollState()).padding(14.dp),
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace
            )
        }
        return
    }
    val blocks = remember(text) { splitBlocks(text, 6000) }
    LazyColumn(modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
        items(blocks.size) { i ->
            Text(
                blocks[i],
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
                color = TextMain
            )
        }
    }
}


/**
 * 正文（只读预览 + 编辑共用）：
 *  - 选中区间存在状态里，键盘弹出、重组都不会丢；
 *  - 手上有一段选中时，任意位置按住拖动就能继续扩/缩，压到屏幕上下边缘会自动滚动，
 *    滚动的同时选中跟着长到边缘（不是先松手再滑屏幕那种）；
 *  - 点空白处取消选中；只读状态下点文字不会把选中弄没。
 * 用 BasicTextField 而不是 Text，是因为只有它能把选区和文字坐标交给我们控制。
 */
@Composable
private fun TextBodyView(
    value: androidx.compose.ui.text.input.TextFieldValue,
    onValue: (androidx.compose.ui.text.input.TextFieldValue) -> Unit,
    editable: Boolean,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null
) {
    if (value.text.length > 60_000) {
        BigTextBody(value.text, modifier)
        return
    }
    val scroll = rememberScrollState()
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var viewportH by remember { mutableIntStateOf(0) }
    val drag = remember { SelDrag() }
    val cur = rememberUpdatedState(value)
    val innerFocus = remember { FocusRequester() }
    val density = LocalDensity.current

    // 拖选时手指压住上下边缘 → 持续滚动，并把选中一起扩到边缘位置（手指不动也照样滚）
    LaunchedEffect(drag.dragging) {
        if (!drag.dragging) return@LaunchedEffect
        while (isActive) {
            val lay = layout
            if (lay == null || viewportH <= 0) break
            // 触点坐标是相对文字区域（已去掉 14dp 内边距）的，换算视口时要补回这一段
            val padPx = with(density) { 14.dp.toPx() }
            val vpTop = scroll.value.toFloat() + padPx
            val vpBottom = vpTop + viewportH
            val edge = viewportH * 0.10f
            val y = drag.pos.y
            val d = when {
                y < vpTop + edge -> -((vpTop + edge - y) * 0.55f)
                y > vpBottom - edge -> ((y - (vpBottom - edge)) * 0.55f)
                else -> 0f
            }
            if (d != 0f) {
                scroll.dispatchRawDelta(d)
                val yy = drag.pos.y.coerceIn(vpTop + 1f, vpBottom - 1f)
                val off = lay.getOffsetForPosition(Offset(drag.pos.x, yy))
                if (drag.anchor >= 0) {
                    val a = drag.anchor
                    onValue(cur.value.copy(selection = TextRange(min(a, off), max(a, off))))
                }
            }
            withFrameNanos { }
        }
    }

    // 编辑时把光标拉回可见区，不然打字打到屏幕外自己都看不见
    LaunchedEffect(value.selection, value.text, viewportH) {
        if (!editable || drag.dragging) return@LaunchedEffect
        val lay = layout ?: return@LaunchedEffect
        if (viewportH <= 0) return@LaunchedEffect
        val caret = lay.getCursorRect(value.selection.max.coerceIn(0, value.text.length))
        val padPx = with(density) { 14.dp.toPx() }
        val vpTop = scroll.value.toFloat() + padPx
        val vpBottom = vpTop + viewportH
        val pad = with(density) { 40.dp.toPx() }
        if (caret.bottom + pad > vpBottom) scroll.dispatchRawDelta(caret.bottom + pad - vpBottom)
        else if (caret.top - pad < vpTop) scroll.dispatchRawDelta(caret.top - pad - vpTop)
    }

    Box(
        modifier.fillMaxSize()
            .onSizeChanged { viewportH = it.height }
            .pointerInput(Unit) {
                // 点在没有文字的地方＝取消选中
                detectTapGestures {
                    if (!cur.value.selection.collapsed) onValue(cur.value.copy(selection = TextRange.Zero))
                }
            }
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            BasicTextField(
                value = value,
                onValueChange = { v ->
                    // 只读预览：只接受选中范围的变化，文字本身不动
                    if (editable) onValue(v) else if (v.selection != value.selection) onValue(value.copy(selection = v.selection))
                },
                readOnly = !editable,
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = TextMain
                ),
                cursorBrush = SolidColor(BrandBlue),
                onTextLayout = { layout = it },
                modifier = Modifier.fillMaxWidth().padding(14.dp)
                    .then(if (editable) Modifier.focusRequester(focusRequester ?: innerFocus) else Modifier)
                    .pointerInput(editable) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            val lay = layout ?: return@awaitEachGesture
                            if (!editable) {
                                // 只读预览：这里的长按选词、拖动扩选、点按全由我们做，
                                // 输入框自己的那套手势不参与（否则抬手就把选中清掉）
                                try { (focusRequester ?: innerFocus).requestFocus() } catch (_: Throwable) {}
                                val sel0 = cur.value.selection
                                if (sel0.collapsed) {
                                    // 先等长按：手指一早就滑动 → 当作滚屏，交还给滚动
                                    val lp = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                                    val off = lay.getOffsetForPosition(lp.position)
                                    val (a, b) = wordRangeAt(cur.value.text, off)
                                    onValue(cur.value.copy(selection = TextRange(a, b)))
                                    drag.anchor = a
                                    drag.pos = lp.position
                                    drag.dragging = true
                                    lp.consume()
                                } else {
                                    val off0 = lay.getOffsetForPosition(down.position)
                                    drag.anchor = if (abs(off0 - sel0.start) <= abs(off0 - sel0.end)) sel0.end else sel0.start
                                    drag.pos = down.position
                                    down.consume()
                                }
                                var moving = true
                                try {
                                    while (true) {
                                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                        drag.pos = ch.position
                                        if (!moving && (ch.position - down.position).getDistance() > viewConfiguration.touchSlop) moving = true
                                        if (moving) {
                                            ch.consume()
                                            val off = lay.getOffsetForPosition(ch.position)
                                            val a = drag.anchor
                                            if (a >= 0) onValue(cur.value.copy(selection = TextRange(min(a, off), max(a, off))))
                                        }
                                        if (!ch.pressed) break
                                    }
                                } finally {
                                    drag.dragging = false
                                    drag.anchor = -1
                                }
                                return@awaitEachGesture
                            }
                            // 编辑态：只有已经有一段选中时才接管拖动，没选中就交给输入框点光标
                            val sel0 = cur.value.selection
                            if (sel0.collapsed) return@awaitEachGesture
                            val off0 = lay.getOffsetForPosition(down.position)
                            drag.anchor = if (abs(off0 - sel0.start) <= abs(off0 - sel0.end)) sel0.end else sel0.start
                            drag.pos = down.position
                            var moving = false
                            try {
                                while (true) {
                                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!ch.pressed) break
                                    drag.pos = ch.position
                                    if (!moving && (ch.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                                        moving = true
                                        drag.dragging = true
                                    }
                                    if (moving) {
                                        ch.consume()
                                        val off = lay.getOffsetForPosition(ch.position)
                                        val a = drag.anchor
                                        if (a >= 0) onValue(cur.value.copy(selection = TextRange(min(a, off), max(a, off))))
                                    }
                                }
                            } finally {
                                drag.dragging = false
                                drag.anchor = -1
                            }
                        }
                    }
            )
        }
    }
}

/** 长按选中一段：英文/数字按整词，中文按单个字（一个汉字就是一个词） */
private fun wordRangeAt(text: String, offset: Int): Pair<Int, Int> {
    if (text.isEmpty()) return 0 to 0
    val o = offset.coerceIn(0, text.length - 1)
    val c = text[o]
    val cjk = c.code in 0x4E00..0x9FFF || c.code in 0x3400..0x4DBF || c.code in 0xF900..0xFAFF
    fun word(ch: Char) = ch.isLetterOrDigit() || ch == '_' || ch == '-'
    if (cjk || c.isWhitespace() || !word(c)) return o to (o + 1).coerceAtMost(text.length)
    var a = o
    var b = o + 1
    while (a > 0 && word(text[a - 1])) a--
    while (b < text.length && word(text[b])) b++
    return a to b
}

/** 拖选过程中的小状态：是否正在拖、最后触点（内容坐标）、锚点 */
private class SelDrag {
    var dragging by mutableStateOf(false)
    var pos by mutableStateOf(Offset.Zero)
    var anchor: Int = -1
}

/** 按行累积到约 [max] 字符，尽量不从行中间断开 */
private fun splitBlocks(text: String, max: Int): List<String> {
    val out = ArrayList<String>()
    val sb = StringBuilder()
    var start = 0
    while (start < text.length) {
        val end = minOf(text.length, start + 2048)
        var idx = text.lastIndexOf('\n', end - 1)
        if (idx <= start) idx = end - 1
        sb.append(text, start, idx + 1)
        start = idx + 1
        if (sb.length >= max) {
            out.add(sb.toString())
            sb.setLength(0)
        }
    }
    if (sb.isNotEmpty()) out.add(sb.toString())
    return out
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfViewerScreen(nav: NavStack, path: String) {
    val ctx = LocalContext.current
    val file = remember(path) { File(path) }
    var renderer by remember { mutableStateOf<PdfRenderer?>(null) }
    var pageCount by remember { mutableStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    var pdfFd by remember { mutableStateOf<ParcelFileDescriptor?>(null) }
    val lock = remember { Any() }

    LaunchedEffect(path) {
        try {
            val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            pdfFd = pfd
            val r = PdfRenderer(pfd)
            renderer = r
            pageCount = r.pageCount
        } catch (t: Throwable) {
            error = "PDF 打开失败：${t.message}"
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            try { renderer?.close() } catch (_: Throwable) {}
            // PdfRenderer.close() 不会关闭调用方传入的 fd；不关就是每开一次 PDF 漏一个文件描述符。
            try { pdfFd?.close() } catch (_: Throwable) {}
        }
    }

    Scaffold(
        containerColor = BgDeep,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(file.name, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(if (error != null) "打开失败" else "$pageCount 页 · ${file.length().toSizeText()}", fontSize = 11.sp, color = TextDim)
                    }
                },
                navigationIcon = { IconButton(onClick = { nav.pop() }) { Icon(Icons.Filled.ArrowBack, null) } },
                actions = {
                    IconButton(onClick = { FileOps.share(ctx, listOf(com.luogen.filehub.model.FileItem(path = path, name = file.name, mime = "application/pdf"))) }) {
                        Icon(Icons.Filled.Share, null)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BgDeep)
            )
        },
        bottomBar = {
            Surface(color = SurfaceDark) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    val pfi = FileItem(path = path, name = file.name, size = file.length(), mime = TypeDetect.mimeOf(file.name))
                    DocAction("分享", Icons.Filled.Share) { FileOps.share(ctx, listOf(pfi)) }
                    DocAction("详情", Icons.Filled.Info) {
                        toast = "${file.name}\n${file.length().toSizeText()} · ${pageCount} 页\n${path}"
                    }
                    DocAction("删除", Icons.Filled.DeleteOutline) {
                        if (FileOps.deleteToTrash(ctx, listOf(pfi)) > 0) {
                            AppState.markDataChanged(); AppState.countsDirty = true; nav.pop()
                        }
                    }
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                error != null -> Column(Modifier.fillMaxSize().padding(20.dp)) {
                    Text(error!!, color = DangerRed, fontSize = 13.sp)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { FileOps.openWith(ctx, path, "application/pdf") }) { Text("用其他应用打开") }
                }
                renderer == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = BrandBlue)
                }
                else -> PdfPages(renderer!!, pageCount, lock)
            }
        }
    }

    toast?.let {
        AlertDialog(onDismissRequest = { toast = null }, title = { Text("详情") }, text = { Text(it) },
            confirmButton = { TextButton(onClick = { toast = null }) { Text("知道了") } })
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PdfPages(renderer: PdfRenderer, pageCount: Int, lock: Any) {
    // 限制单页渲染宽度：一页 3000px 的 ARGB 位图就要 50 MB，翻两页就容易被系统杀掉
    val widthPx = with(LocalDensity.current) { 1000.dp.roundToPx() }.coerceAtMost(1600)
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(count = pageCount) { idx ->
                PdfPage(renderer, idx, widthPx, lock)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PdfPage(renderer: PdfRenderer, index: Int, widthPx: Int, lock: Any) {
    var bmp by remember(index) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(index) { mutableStateOf(false) }
    // 每一页自己缩放：缩小时单指仍然翻页；放大后单指拖动就是移动这一页，
    // 不会再和外面列表的上下滑动抢手势（以前整列一起放大，移动范围只有半个屏幕，很难用）。
    var scale by remember(index) { mutableStateOf(1f) }
    var offset by remember(index) { mutableStateOf(Offset.Zero) }
    var boxSize by remember(index) { mutableStateOf(IntSize.Zero) }
    val ts = rememberTransformableState { zoomChange, panChange, _ ->
        val ns = (scale * zoomChange).coerceIn(1f, 5f)
        val mx = (boxSize.width * (ns - 1f) / 2f).coerceAtLeast(0f)
        val my = (boxSize.height * (ns - 1f) / 2f).coerceAtLeast(0f)
        offset = if (ns <= 1.01f) Offset.Zero else Offset(
            (offset.x + panChange.x).coerceIn(-mx, mx),
            (offset.y + panChange.y).coerceIn(-my, my)
        )
        scale = ns
    }
    LaunchedEffect(index, widthPx) {
        val page1: Bitmap? = withContext(Dispatchers.IO) {
            try {
                synchronized(lock) {
                    renderer.openPage(index).use { page ->
                        val scale = widthPx.toFloat() / page.width
                        val h = (page.height * scale).toInt().coerceAtLeast(1)
                        val b = Bitmap.createBitmap(widthPx, h, Bitmap.Config.ARGB_8888)
                        b.eraseColor(AColor.WHITE)
                        page.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        b
                    }
                }
            } catch (_: Throwable) {
                null
            }
        }
        if (page1 != null) bmp = page1 else failed = true
    }
    Column(Modifier.fillMaxWidth()) {
        Text("第 ${index + 1} 页" + (if (scale > 1.01f) " · 双指缩放，单指拖动查看" else ""), color = TextDim, fontSize = 11.sp)
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier.fillMaxWidth()
                .clipToBounds()
                .onSizeChanged { boxSize = it }
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                }
                .transformable(ts, canPan = { scale > 1.01f })
                .background(SurfaceDark, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center
        ) {
            val b = bmp
            when {
                b != null -> Image(b.asImageBitmap(), "第${index + 1}页", Modifier.fillMaxWidth(), contentScale = androidx.compose.ui.layout.ContentScale.FillWidth)
                failed -> Text("这一页渲染失败", color = DangerRed, fontSize = 12.sp)
                else -> Box(Modifier.height(180.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = BrandBlue) }
            }
        }
    }
}
