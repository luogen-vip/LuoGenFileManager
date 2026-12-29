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
import androidx.compose.foundation.gestures.scrollBy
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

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
    if (remember(path) { File(path).length() > 128L * 1024 }) {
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
    // 编辑框的唯一状态：必须整份 TextFieldValue 存下来。
    // 之前只存 text + selection，每次重组都把 composition（输入法正在拼的那段）重置成 null，
    // 语音输入法连续上屏时就会出现「一句话重复两三遍」——它以为还在拼，又提交了一次。
    var editValue by remember(path) { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue("")) }
    val saveScope = rememberCoroutineScope()
    var toast by remember { mutableStateOf<String?>(null) }
    var openInfo by remember { mutableStateOf(false) }
    // 原文件编码 + BOM：保存时按原样写回，GBK / UTF-16 不会被转成 UTF-8 变乱码
    var enc by remember(path) { mutableStateOf(Charsets.UTF_8) }
    // 原文件不是 UTF-8 时，保存前问一句「转 UTF-8 还是保持原编码」，避免发给别人一片乱码
    var askEnc by remember { mutableStateOf(false) }
    var pendingSave by remember { mutableStateOf<((String?) -> Unit)?>(null) }
    // 「回到光标」按钮的触发计数
    var jumpTick by remember { mutableIntStateOf(0) }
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
    fun saveNow(cs: java.nio.charset.Charset): String {
        val encoded = text.toByteArray(cs)
        val same = try { String(encoded, cs) == text } catch (_: Throwable) { false }
        if (!same) return "这种编码存不下这些字符，请选 UTF-8 保存"
        // 只有编码没变时才保留原来的 BOM；改编码就不带 BOM，免得别的软件又读岔
        val head = if (cs == enc && bom.isNotEmpty() &&
            (cs == Charsets.UTF_8 || cs == Charsets.UTF_16LE || cs == Charsets.UTF_16BE)
        ) bom else ByteArray(0)
        val ok = com.luogen.filehub.data.AtomicWrite.bytes(file, head + encoded)
        if (!ok) return "保存失败：原文件没有被改动（可能是空间不足、只读或文件被占用）"
        return "已保存（${cs.name()}，${text.length} 字符）"
    }

    /**
     * 真正执行一次保存：编码 → 原子写 → fsync → 回读校验 → 更新列表，全在 IO 线程。
     * 这些之前都在点击回调里同步跑，写盘 fsync 一慢整个界面就冻住几秒（长按松手时最明显）。
     */
    fun doSave(force: java.nio.charset.Charset? = null, onDone: (String?) -> Unit) {
        if (saving) return
        // 原编码不是 UTF-8（比如 GBK）：先问清楚再写，否则发给别人/别的 App 打开就是乱码
        if (force == null && enc != Charsets.UTF_8) {
            pendingSave = onDone
            askEnc = true
            return
        }
        val target = force ?: Charsets.UTF_8
        saving = true
        saveScope.launch {
            val body = text
            val msg = try {
                withContext(Dispatchers.IO) {
                    val m = saveNow(target)
                    if (m.startsWith("保存失败") || m.startsWith("这种编码")) return@withContext m
                    // 回读校验：按刚写进去的编码解回来，必须和编辑框里完全一致
                    val back = try { file.readBytes() } catch (_: Throwable) { ByteArray(0) }
                    val head = if (target == enc && bom.isNotEmpty()) bom.size else 0
                    val backText = try { String(back, head, (back.size - head).coerceAtLeast(0), target) } catch (_: Throwable) { "" }
                    if (backText != body) throw IllegalStateException("写入后校验不一致（可能没有写入权限）")
                    enc = target
                    bom = if (head > 0) back.copyOf(head) else ByteArray(0)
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
            // 预览里已经选中一段：先取消选中，还停在预览页，不会一下退回上一级
            !previewSel.collapsed -> previewSel = androidx.compose.ui.text.TextRange.Zero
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
                            IconButton(onClick = { jumpTick++ }) {
                                Icon(Icons.Filled.VerticalAlignBottom, "回到光标")
                            }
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
                                editValue = androidx.compose.ui.text.input.TextFieldValue(text, previewSel)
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
                    PreviewTextBody(
                        text.ifEmpty { "（读不出可显示的内容）" },
                        previewSel,
                        { previewSel = it },
                        Modifier.fillMaxSize()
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
                    EditTextBody(
                        value = editValue,
                        onValue = { v ->
                            editValue = v
                            if (text != v.text) text = v.text
                            editSel = v.selection
                        },
                        focusRequester = editFocus,
                        jumpTick = jumpTick,
                        modifier = Modifier.fillMaxSize()
                    )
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
                    PreviewTextBody(text, previewSel, { previewSel = it }, Modifier.fillMaxSize())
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

    if (askEnc) {
        AlertDialog(
            onDismissRequest = { askEnc = false; pendingSave = null },
            title = { Text("保存编码") },
            text = {
                Text(
                    "这个文件原本是 ${enc.name()} 编码。发给别人或用别的 App 打开时，往往按 UTF-8 读，" +
                        "就会显示成一堆乱码（内容还能恢复，但很麻烦）。\n\n" +
                        "建议转成 UTF-8：通用、跨设备不乱码。如果这个文件要拿回老软件里继续用，" +
                        "再选「保持 ${enc.name()}」。",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val cb = pendingSave
                    askEnc = false; pendingSave = null
                    if (cb != null) doSave(Charsets.UTF_8, cb)
                }) { Text("转成 UTF-8 保存") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        val cb = pendingSave
                        askEnc = false; pendingSave = null
                        if (cb != null) doSave(enc, cb)
                    }) { Text("保持 ${enc.name()}") }
                    TextButton(onClick = { askEnc = false; pendingSave = null }) { Text("取消") }
                }
            }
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
 * 编辑正文：自己管滚动，输入框不自己滚。
 *  - 抓选区把手往下拖：手指压到上下边缘就持续滚，并且把选区末端跟到手指（另一根手指也能滚）
 *  - 打字时自动把光标带进可视区
 *  - 顶栏「回到光标」按钮：一下跳到光标所在位置
 */
@Composable
private fun EditTextBody(
    value: TextFieldValue,
    onValue: (TextFieldValue) -> Unit,
    focusRequester: FocusRequester?,
    jumpTick: Int,
    modifier: Modifier = Modifier
) {
    val scroll = rememberScrollState()
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var viewport by remember { mutableIntStateOf(0) }
    val pad = with(LocalDensity.current) { 10.dp.toPx() }
    var dragging by remember { mutableStateOf(false) }
    var anchor by remember { mutableIntStateOf(-1) }
    var pos by remember { mutableStateOf(Offset.Zero) }
    val cur = rememberUpdatedState(value)

    // 拖把手期间：压边就滚，选中末端始终跟着手指
    LaunchedEffect(dragging) {
        if (!dragging) return@LaunchedEffect
        while (isActive) {
            val lay = layout
            val vh = viewport
            if (lay == null || vh <= 0) break
            val edge = vh * 0.10f
            val dy = when {
                pos.y < edge -> -((edge - pos.y) * 0.7f)
                pos.y > vh - edge -> (pos.y - (vh - edge)) * 0.7f
                else -> 0f
            }
            if (dy != 0f) scroll.scrollBy(dy)
            val a = anchor
            if (a >= 0) {
                val t = cur.value.text
                val off = clampOff(lay, pos.x, pos.y, scroll.value, pad, t.length)
                val r = TextRange(min(a, off), max(a, off))
                if (r != cur.value.selection) onValue(cur.value.copy(selection = r, composition = null))
            }
            withFrameNanos { }
        }
    }

    // 打字 / 光标移动：把光标带进可视区
    LaunchedEffect(value.selection, value.text, viewport) {
        val lay = layout ?: return@LaunchedEffect
        if (!value.selection.collapsed) return@LaunchedEffect
        // 输入法正在拼字时不要动滚动，免得拼字过程被打断重复上屏
        if (value.composition != null) return@LaunchedEffect
        if (viewport <= 0) return@LaunchedEffect
        val r = try { lay.getCursorRect(value.selection.start) } catch (_: Throwable) { return@LaunchedEffect }
        val top = r.top + pad - scroll.value
        val bottom = r.bottom + pad - scroll.value
        when {
            top < 0f -> scroll.animateScrollTo((scroll.value + top).toInt().coerceAtLeast(0))
            bottom > viewport -> scroll.animateScrollTo((scroll.value + (bottom - viewport)).toInt().coerceAtLeast(0))
        }
    }

    // 「回到光标」
    LaunchedEffect(jumpTick) {
        if (jumpTick <= 0) return@LaunchedEffect
        val lay = layout ?: return@LaunchedEffect
        val r = try { lay.getCursorRect(value.selection.max) } catch (_: Throwable) { return@LaunchedEffect }
        scroll.animateScrollTo((r.top.toInt() - viewport / 3).coerceAtLeast(0))
    }

    Box(modifier.onSizeChanged { viewport = it.height }) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            BasicTextField(
                value = value,
                onValueChange = onValue,
                onTextLayout = { layout = it },
                textStyle = androidx.compose.ui.text.TextStyle(
                    color = TextMain, fontSize = 13.sp, lineHeight = 20.sp,
                    fontFamily = FontFamily.Monospace
                ),
                cursorBrush = SolidColor(BrandBlue),
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                    .padding(10.dp)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            val lay0 = layout ?: return@awaitEachGesture
                            // 1) 抓在选区把手上 → 直接进入「拖动扩选」模式（压边自动滚 + 末端跟手）
                            val hit = handleHit(lay0, cur.value.selection, down.position, scroll.value, pad)
                            var anchorLocal = when (hit) {
                                1 -> cur.value.selection.max
                                2 -> cur.value.selection.min
                                else -> -1
                            }
                            var engaged = anchorLocal >= 0
                            if (engaged) {
                                anchor = anchorLocal
                                pos = down.position
                                dragging = true
                            } else {
                                // 2) 没抓把手：先当普通滚动处理；
                                //    但如果这期间已经出现了选区（长按选中后继续拖），就改成扩选
                                var lastY = down.position.y
                                var moved = 0f
                                loop@ while (true) {
                                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    val dy = ch.position.y - lastY
                                    lastY = ch.position.y
                                    if (!ch.pressed) break
                                    moved += abs(dy)
                                    if (moved <= viewConfiguration.touchSlop) continue
                                    val sel = cur.value.selection
                                    if (!sel.collapsed) {
                                        // 长按已经选中一段：接着拖就是要扩选，锚点取离手指远的那一端
                                        val t = cur.value.text
                                        val dOff = clampOff(lay0, down.position.x, down.position.y, scroll.value, pad, t.length)
                                        anchorLocal = if (abs(dOff - sel.min) <= abs(dOff - sel.max)) sel.max else sel.min
                                        anchor = anchorLocal
                                        pos = ch.position
                                        dragging = true
                                        ch.consume()
                                        break@loop
                                    }
                                    ch.consume()
                                    if (dy != 0f) scroll.dispatchRawDelta(-dy)
                                }
                            }
                            if (!dragging) return@awaitEachGesture
                            try {
                                while (true) {
                                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    pos = ch.position
                                    if (!ch.pressed) break
                                    ch.consume()
                                }
                            } finally {
                                dragging = false
                                anchor = -1
                            }
                        }
                    }
            )
        }
    }
}

/** 手指是不是压在选区两端的把手上（1=起点 2=终点 0=都不是） */
private fun handleHit(
    lay: TextLayoutResult,
    sel: TextRange,
    p: Offset,
    scrollValue: Int,
    pad: Float
): Int {
    if (sel.collapsed) return 0
    return try {
        val rs = lay.getCursorRect(sel.min)
        val re = lay.getCursorRect(sel.max)
        val cy = p.y + scrollValue
        fun near(l: Float, r: Float, t: Float, b: Float) =
            p.x >= l - 26f && p.x <= r + 26f && cy >= t - 40f && cy <= b + 40f
        when {
            near(rs.left, rs.right, rs.top, rs.bottom) -> 1
            near(re.left, re.right, re.top, re.bottom) -> 2
            else -> 0
        }
    } catch (_: Throwable) {
        0
    }
}

private fun clampOff(lay: TextLayoutResult, x: Float, y: Float, scrollValue: Int, pad: Float, len: Int): Int {
    val lx = (x - pad).coerceIn(0f, lay.size.width.toFloat())
    val ly = (y + scrollValue - pad).coerceIn(0f, (lay.size.height - 1).coerceAtLeast(0).toFloat())
    return try { lay.getOffsetForPosition(Offset(lx, ly)).coerceIn(0, len) } catch (_: Throwable) { 0 }
}

/**
 * 只读预览正文：文字用普通 Text 画，选区由我们自己画、手势由我们自己收，
 * 所以不会出现“输入框把手势吃掉 → 选中之后页面既滚不动、也选不动”的问题。
 *  - 长按开始选词（中文按单字，英文数字按整词），按住继续拖就扩选/缩选；
 *  - 手指压到屏幕上下边缘会持续滚动，并且边滚边继续选，手指不动也照样滚；
 *  - 一个手指可选，另一个手指照常上下滑屏；
 *  - 点空白处取消选中，点文字不取消。
 */
@Composable
private fun PreviewTextBody(
    text: String,
    selection: TextRange,
    onSelection: (TextRange) -> Unit,
    modifier: Modifier = Modifier
) {
    if (text.length > 60_000) {
        BigTextBody(text, modifier)
        return
    }
    val scroll = rememberScrollState()
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var viewportH by remember { mutableIntStateOf(0) }
    val drag = remember { SelDrag() }
    // 拖动过程中的选区只放在这个本地状态里：
    // 每动一下只重画高亮（draw 阶段），不触发整页重组，所以拖起来是"跟手"的，不会一顿一顿
    var shown by remember { mutableStateOf(selection) }
    val curShown = rememberUpdatedState(shown)
    val density = LocalDensity.current
    val padPx = with(density) { 14.dp.toPx() }
    LaunchedEffect(selection) { if (!drag.dragging) shown = selection }

    // 拖选期间每帧：手指压边就滚；选中末端始终跟着手指（页面被另一根手指滚动了也照跟）
    LaunchedEffect(drag.dragging) {
        if (!drag.dragging) return@LaunchedEffect
        while (isActive) {
            val lay = layout
            if (lay == null || viewportH <= 0) break
            val edge = viewportH * 0.08f
            val y = drag.pos.y
            val d = when {
                y < edge -> -((edge - y) * 0.6f)
                y > viewportH - edge -> (y - (viewportH - edge)) * 0.6f
                else -> 0f
            }
            if (d != 0f) scroll.scrollBy(d)
            val a = drag.anchor
            if (a >= 0 && drag.extend) {
                val off = offViewport(lay, drag.pos.x, drag.pos.y, scroll.value, padPx)
                shown = TextRange(min(a, off), max(a, off))
            }
            withFrameNanos { }
        }
    }

    // 正文和工具条分成上下两块：工具条不再盖在正文上，点它的按钮也就不会被动到正文的手势吃掉
    Column(modifier.fillMaxSize()) {
    Box(
        Modifier.fillMaxWidth().weight(1f)
            .onSizeChanged { viewportH = it.height }
            .pointerInput(text) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val lay = layout ?: return@awaitEachGesture
                    val had = !curShown.value.collapsed
                    var anchor = -1
                    var active = false
                    var moved = false
                    val startPos = down.position
                    var lastPos = startPos

                    if (had) {
                        // 只有按在选区两端的“把手”上才接管这次手势；
                        // 其它地方一律不抢：页面照常上下滚，点一下就取消选中
                        val s0 = curShown.value
                        val handle = hitHandle(lay, s0, down.position.x, down.position.y, scroll.value, padPx)
                        if (handle != 0) {
                            // 按住把手：接管，拖动就扩/缩
                            down.consume()
                            anchor = if (handle == 1) s0.end else s0.start
                        }
                        // handle == 0：不接管，页面照常滚；抬手时如果没拖动就当作点按取消
                    } else {
                        val lp = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                        val off = offViewport(lay, lp.position.x, lp.position.y, scroll.value, padPx)
                        val (a, b) = wordRangeAt(text, off)
                        shown = TextRange(a, b)
                        onSelection(TextRange(a, b))
                        anchor = a
                        lastPos = lp.position
                        lp.consume()
                        active = true
                        drag.anchor = a
                        drag.pos = lp.position
                        drag.dragging = true
                    }

                    val second = HashMap<Long, Float>()
                    try {
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                            // 按住把手拖选时，第二根手指可以用来滚屏（那时滚动条被我们接住了）
                            if (active) {
                                var delta = 0f
                                for (c in ev.changes) {
                                    if (c.id == down.id) continue
                                    if (!c.pressed) { second.remove(c.id.value); continue }
                                    val prev = second[c.id.value]
                                    if (prev != null) delta += prev - c.position.y
                                    second[c.id.value] = c.position.y
                                    c.consume()
                                }
                                if (delta != 0f) scroll.dispatchRawDelta(delta)
                            }

                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            lastPos = ch.position
                            if (!moved && (lastPos - startPos).getDistance() > viewConfiguration.touchSlop) moved = true
                            if (had && !active && moved) {
                                active = true
                                drag.anchor = anchor
                                drag.dragging = true
                            }
                            if (active && moved) drag.extend = true
                            if (active) {
                                ch.consume()
                                drag.pos = lastPos
                                if (drag.extend) {
                                    val off = offViewport(lay, lastPos.x, lastPos.y, scroll.value, padPx)
                                    val a = drag.anchor
                                    if (a >= 0) shown = TextRange(min(a, off), max(a, off))
                                }
                            }
                            if (!ch.pressed) break
                        }
                    } finally {
                        drag.dragging = false
                        drag.anchor = -1
                        drag.extend = false
                    }

                    // 抬手：把最终选区同步给外层（工具条、进入编辑时要用）
                    if (active) onSelection(curShown.value)
                    else if (had && !moved) {
                        // 点了一下（没拖）= 取消选中
                        shown = TextRange.Zero
                        onSelection(TextRange.Zero)
                    }
                }
            }
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = TextMain
                ),
                onTextLayout = { layout = it },
                modifier = Modifier.fillMaxWidth().padding(14.dp).drawBehind {
                    val lay = layout ?: return@drawBehind
                    val s0 = shown
                    if (s0.collapsed) return@drawBehind
                    drawPath(lay.getPathForRange(s0.min, s0.max), BrandBlue.copy(alpha = 0.28f))
                    // 两头画上"把手"，让人一眼看出这段是可以拉的
                    try {
                        val r1 = lay.getCursorRect(s0.min)
                        val r2 = lay.getCursorRect(s0.max)
                        val h = max(r1.height, r2.height) * 1.15f
                        drawRoundRect(
                            color = BrandBlue,
                            topLeft = Offset(r1.left - 1.5f, r1.top - h * 0.1f),
                            size = androidx.compose.ui.geometry.Size(3.5f, h),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(2f)
                        )
                        drawRoundRect(
                            color = BrandBlue,
                            topLeft = Offset(r2.right - 2f, r2.top - h * 0.1f),
                            size = androidx.compose.ui.geometry.Size(3.5f, h),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(2f)
                        )
                    } catch (_: Throwable) {}
                }
            )
        }
    }

    if (!selection.collapsed) {
        val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
        Surface(color = SurfaceDark, shadowElevation = 6.dp, modifier = Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = {
                    val s0 = curShown.value
                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(text.substring(s0.min, s0.max)))
                }) { Text("复制", fontSize = 13.sp, color = BrandBlue) }
                TextButton(onClick = {
                    shown = TextRange(0, text.length)
                    onSelection(TextRange(0, text.length))
                }) { Text("全选", fontSize = 13.sp, color = BrandBlue) }
                TextButton(onClick = {
                    shown = TextRange.Zero
                    onSelection(TextRange.Zero)
                }) { Text("取消", fontSize = 13.sp, color = TextDim) }
            }
        }
    }
    }
}

/** 按下的位置是不是落在选区两端的把手上（1=起点把手，2=终点把手，0=都不是） */
private fun hitHandle(
    lay: TextLayoutResult,
    sel: TextRange,
    x: Float,
    y: Float,
    scrollValue: Int,
    pad: Float
): Int {
    val lx = x - pad
    val cy = y + scrollValue - pad
    return try {
        val rs = lay.getCursorRect(sel.min)
        val re = lay.getCursorRect(sel.max)
        fun near(l: Float, r: Float, t: Float, b: Float) =
            lx >= l - 30f && lx <= r + 30f && cy >= t - 44f && cy <= b + 44f
        when {
            near(rs.left, rs.right, rs.top, rs.bottom) -> 1
            near(re.left, re.right, re.top, re.bottom) -> 2
            else -> 0
        }
    } catch (_: Throwable) {
        0
    }
}

private fun insideText(lay: TextLayoutResult, x: Float, y: Float, scrollValue: Int, pad: Float): Boolean {
    val cy = y + scrollValue
    return x >= pad && x <= pad + lay.size.width && cy >= pad && cy <= pad + lay.size.height
}

/** 视口坐标 → 文字内的字符偏移（除以滚动偏移后，再减掉 14dp 内边距） */
private fun offViewport(lay: TextLayoutResult, x: Float, y: Float, scrollValue: Int, pad: Float): Int {
    val lx = (x - pad).coerceIn(0f, lay.size.width.toFloat())
    val contentY = y + scrollValue
    val ly = (contentY - pad).coerceIn(0f, (lay.size.height - 1).coerceAtLeast(0).toFloat())
    return lay.getOffsetForPosition(Offset(lx, ly))
}

private fun offAt(lay: TextLayoutResult, x: Float, y: Float, pad: Float): Int {
    val lx = (x - pad).coerceIn(0f, lay.size.width.toFloat())
    val ly = (y - pad).coerceIn(0f, lay.size.height.toFloat() - 1f)
    return lay.getOffsetForPosition(Offset(lx, ly))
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
    // 只有手指真的挪过才根据触点改选区：否则长按选好的那段会被“同一位置”的触点算成空选区，
    // 表现就是闪一下就没了
    var extend by mutableStateOf(false)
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
