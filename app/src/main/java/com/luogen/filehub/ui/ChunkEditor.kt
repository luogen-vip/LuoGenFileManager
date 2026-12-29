package com.luogen.filehub.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VerticalAlignBottom
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.FileOps
import com.luogen.filehub.data.TextSniff
import com.luogen.filehub.data.TypeDetect
import com.luogen.filehub.model.FileItem
import com.luogen.filehub.model.toSizeText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.Charset
import java.util.Random

/**
 * 大文本编辑器：整篇读进内存，按字符切成小块渲染。
 *
 * 这样做的原因：
 * 1. 只读一次盘、只存一份字符数据，往后翻不用再读盘 —— 不会再出现“每段都载入中”；
 * 2. 每块约 8 千字，只渲染屏幕上看得到的几块，几十 MB 也不会把主线程卡死；
 * 3. 点铅笔立刻进编辑（数据早在内存里），保存时按块顺序直接写盘，不拼大字符串。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChunkEditorScreen(nav: NavStack, path: String) {
    val ctx = LocalContext.current
    val file = remember(path) { File(path) }
    // 原文件编码 + BOM 只在打开时嗅一次；保存按原编码写回，避免 GBK/UTF-16 变乱码。
    // 万一自动嗅探还是判错，用户可以在菜单里手动按 UTF-8 / GB18030 重读，不会把文件写坏。
    var encodingOverride by remember(path) { mutableStateOf<Charset?>(null) }
    val sn = remember(path, encodingOverride) {
        val auto = TextSniff.sniffFile(file)
        if (encodingOverride == null) auto
        else TextSniff.Sniffed(encodingOverride!!, ByteArray(0))
    }
    val scope = rememberCoroutineScope()

    // 必须是 SnapshotStateList：普通 ArrayList 改了界面不一定会重组，
    // 会出现“清空后还显示旧内容、输入的字存不进去、保存成 0 B”的问题
    val blocks = remember(path) { mutableStateListOf<String>() }
    val origin = remember(path) { HashMap<Int, String>() }
    var loaded by remember(path) { mutableStateOf(false) }
    var loadError by remember(path) { mutableStateOf<String?>(null) }
    var binary by remember(path) { mutableStateOf(false) }
    var editMode by remember(path) { mutableStateOf(false) }
    var dirty by remember(path) { mutableStateOf(false) }
    // 刚保存过就不再追问“要不要保存”，避免保存完返回还被拦
    var justSaved by remember(path) { mutableStateOf(false) }
    var saving by remember(path) { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    var askExit by remember { mutableStateOf(false) }
    var openInfo by remember { mutableStateOf(false) }
    var truncated by remember(path) { mutableStateOf(false) }
    var reloadKey by remember(path) { mutableStateOf(0) }
    // 分块数量/结构变化时自增：让 LazyColumn 按新结构重建，避免访问已删除的下标
    var structure by remember(path) { mutableStateOf(0) }
    var menuOpen by remember { mutableStateOf(false) }
    var askClear by remember { mutableStateOf(false) }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val listState = rememberLazyListState()
    // 清空全文后自动把光标放到第一行并弹出键盘，不用手动点
    val focusTop = remember { FocusRequester() }
    var focusTick by remember { mutableStateOf(0) }
    // 当前光标所在的块：顶栏「回到光标」直接滚到它
    var activeBlock by remember { mutableIntStateOf(0) }
    // 原文件不是 UTF-8 时，保存前问一句「转 UTF-8 / 保持原编码」
    var askEnc by remember { mutableStateOf(false) }
    var pendingStay by remember { mutableStateOf(false) }

    val maxBytes = 32L * 1024 * 1024

    // 小文件不分块：一个输入框装得下，全选删除就是整篇全选
    val blockChars = if (file.length() <= 128L * 1024) Int.MAX_VALUE else 8000

    LaunchedEffect(path, reloadKey) {
        loaded = false
        loadError = null
        blocks.clear()
        structure++
        val pair = withContext(Dispatchers.IO) {
            try {
                Pair(readBlocks(file, blockChars, maxBytes, sn.charset), null as String?)
            } catch (t: Throwable) {
                Pair(null as ReadOut?, t.message ?: t.javaClass.simpleName)
            }
        }
        val data = pair.first
        val err = pair.second
        if (data == null) {
            loadError = err ?: "读取失败"
            return@LaunchedEffect
        }
        binary = data.binary
        truncated = data.truncated
        blocks.clear()
        blocks.addAll(data.blocks)
        structure++
        loaded = true
    }

    fun discard() {
        origin.clear()
        dirty = false
        justSaved = false
        editMode = false
        reloadKey++
    }

    /** stay = true：保存后继续留在编辑页；false：保存完回到预览页 */
    fun doSave(stay: Boolean = false, force: java.nio.charset.Charset? = null) {
        if (saving) return
        if (truncated) { toast = "超过 32 MB 的文件只读预览，不能保存"; return }
        // 原编码不是 UTF-8：先问清楚，否则发给别人 / 别的 App 打开就是乱码
        if (force == null && sn.charset != Charsets.UTF_8) {
            pendingStay = stay
            askEnc = true
            return
        }
        val writeCharset = force ?: sn.charset
        val writeBom = if (writeCharset == sn.charset) sn.bom else ByteArray(0)
        saving = true
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                var tmp: File? = null
                try {
                    val dir = file.absoluteFile.parentFile ?: throw IllegalStateException("找不到上级目录")
                    tmp = File(dir, "." + file.name + ".lgsave" + Random().nextInt(9999))
                    tmp.outputStream().use { os ->
                        if (writeBom.isNotEmpty()) os.write(writeBom)
                        BufferedWriter(OutputStreamWriter(os, writeCharset), 256 * 1024).use { w ->
                            for (i in blocks.indices) w.write(blocks[i])
                        }
                    }
                    val t = tmp
                    // 失败时绝不截断原文件，也不删除唯一完好的临时副本
                    val ok = com.luogen.filehub.data.AtomicWrite.write(file) { out ->
                        t.inputStream().use { it.copyTo(out) }
                    }
                    if (!ok) throw java.io.IOException("保存失败，原文件未改动；恢复副本在 ${t.name}")
                    try { t.delete() } catch (_: Throwable) {}
                    // 从别的 App 转进来的文件只会改到缓存副本，必须写回原文件，
                    // 否则“提示保存成功”，原文件一点没变
                    val back = com.luogen.filehub.data.ExternalOpen.writeBack(ctx, file.absolutePath, file)
                    Result.success(back)
                } catch (th: Throwable) {
                    try { tmp?.delete() } catch (_: Throwable) {}
                    Result.failure(th)
                }
            }
            saving = false
            if (r.isSuccess) {
                origin.clear()
                dirty = false
                justSaved = true
                com.luogen.filehub.ui.AppState.patchFile(file.absolutePath)
                if (!stay) editMode = false
                val back = r.getOrNull()
                toast = when (back) {
                    true -> "已保存并写回原文件（${file.length().toSizeText()}）"
                    false -> "已保存副本（${file.length().toSizeText()}），原文件不可写"
                    else -> "已保存（${file.length().toSizeText()}）"
                }
            } else {
                toast = "保存失败：${r.exceptionOrNull()?.message ?: "可能没有写入权限"}"
            }
        }
    }

    fun back() {
        when {
            dirty && !justSaved -> askExit = true
            editMode -> editMode = false
            else -> nav.pop()
        }
    }

    BackHandler { back() }

    Scaffold(
        containerColor = BgDeep,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(file.name, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(
                            file.length().toSizeText() + " · " + when {
                                editMode -> "编辑中"
                                binary -> "可能乱码 · 可编辑"
                                truncated -> "只读预览（超过 32 MB）"
                                com.luogen.filehub.data.ExternalOpen.sourceOf(ctx, path) != null -> "外部文件 · 保存会写回原处"
                                else -> "可编辑"
                            },
                            fontSize = 11.sp, color = TextDim
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { back() }) { Icon(Icons.Filled.ArrowBack, null) }
                },
                actions = {
                    if (saving) {
                        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(18.dp), color = BrandBlue, strokeWidth = 2.dp)
                        }
                    } else if (!truncated) {
                        if (editMode) {
                            IconButton(onClick = {
                                scope.launch {
                                    try { listState.animateScrollToItem(activeBlock.coerceIn(0, (blocks.size - 1).coerceAtLeast(0))) } catch (_: Throwable) {}
                                }
                            }) { Icon(Icons.Filled.VerticalAlignBottom, "回到光标", tint = TextDim) }
                            IconButton(onClick = { doSave(stay = true) }, enabled = dirty && !saving) {
                                Icon(Icons.Filled.Save, null, tint = if (dirty) GoodGreen else TextDim)
                            }
                        }
                        IconButton(onClick = {
                            // 编辑中按绿勾 = 完成并保存（有改动才写盘），不再只退出编辑却不保存
                            if (editMode && dirty) doSave(stay = false) else editMode = !editMode
                        }) {
                            Icon(
                                if (editMode) Icons.Filled.Check else Icons.Filled.Edit, null,
                                tint = if (editMode) GoodGreen else BrandBlue
                            )
                        }
                        Box {
                            IconButton(onClick = { menuOpen = true }) {
                                Icon(Icons.Filled.MoreVert, null, tint = TextDim)
                            }
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text("复制全文", fontSize = 13.sp) },
                                    onClick = {
                                        menuOpen = false
                                        scope.launch {
                                            // 拼全文放到后台线程，几 MB 也不会卡住界面
                                            val all = withContext(Dispatchers.IO) { blocks.joinToString("") }
                                            if (all.isEmpty()) {
                                                toast = "没有可复制的内容"
                                            } else {
                                                clipboard.setText(androidx.compose.ui.text.AnnotatedString(all))
                                                toast = "已复制全文（${all.length} 字符）"
                                            }
                                        }
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(if (truncated) "清空全文（大文件只读）" else "清空全文", fontSize = 13.sp) },
                                    enabled = !truncated,
                                    onClick = { menuOpen = false; askClear = true }
                                )
                                DropdownMenuItem(
                                    text = { Text("按 UTF-8 重新读取", fontSize = 13.sp) },
                                    onClick = {
                                        menuOpen = false
                                        encodingOverride = Charsets.UTF_8
                                        origin.clear(); dirty = false; editMode = false; reloadKey++
                                        toast = "已按 UTF-8 重新读取"
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("按 GB18030 重新读取", fontSize = 13.sp) },
                                    onClick = {
                                        menuOpen = false
                                        encodingOverride = Charset.forName("GB18030")
                                        origin.clear(); dirty = false; editMode = false; reloadKey++
                                        toast = "已按 GB18030 重新读取"
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("放弃修改并重新载入", fontSize = 13.sp) },
                                    onClick = {
                                        menuOpen = false
                                        origin.clear(); dirty = false; editMode = false; reloadKey++
                                    }
                                )
                            }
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
                    val fi = FileItem(
                        path = path, name = file.name, size = file.length(),
                        mime = TypeDetect.mimeOf(file.name)
                    )
                    DocAction("分享", Icons.Filled.Share) { FileOps.share(ctx, listOf(fi)) }
                    DocAction("详情", Icons.Filled.Info) { openInfo = true }
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).imePadding()) {
            when {
                loadError != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("打不开这个文件：$loadError", color = DangerRed, fontSize = 13.sp)
                }
                !loaded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = BrandBlue)
                }
                else -> LazyColumn(Modifier.fillMaxSize(), state = listState) {
                    if (truncated) {
                        item {
                            Surface(color = WarnAmber.copy(alpha = 0.12f)) {
                                Text(
                                    "文件超过 32 MB，这里先只显示前 32 MB；要完整编辑建议用电脑打开。",
                                    color = WarnAmber, fontSize = 11.sp,
                                    modifier = Modifier.fillMaxWidth().padding(10.dp)
                                )
                            }
                        }
                    }
                    items(count = blocks.size, key = { "$structure#$it" }) { idx ->
                        val piece = blocks.getOrNull(idx) ?: ""
                        TextBlock(
                            index = idx,
                            text = piece,
                            editable = editMode && !truncated,
                            focusRequester = if (idx == 0) focusTop else null,
                            focusTick = focusTick,
                            onFocusBlock = { activeBlock = idx },
                            onEdited = { newText ->
                                if (idx in blocks.indices) {
                                    if (!origin.containsKey(idx)) origin[idx] = blocks[idx]
                                    blocks[idx] = newText
                                    if (!dirty) dirty = true
                                    justSaved = false
                                }
                            }
                        )
                    }
                    item { Spacer(Modifier.height(80.dp)) }
                }
            }
        }
    }

    if (askEnc) {
        AlertDialog(
            onDismissRequest = { askEnc = false },
            title = { Text("保存编码") },
            text = {
                Text(
                    "这个文件原本是 ${sn.charset.name()} 编码。发给别人或用别的 App 打开时，多数会按 UTF-8 读，" +
                        "就变成一片乱码。\n\n建议转成 UTF-8；要拿回老软件继续用，再选「保持 ${sn.charset.name()}」。",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val stay = pendingStay
                    askEnc = false
                    doSave(stay = stay, force = Charsets.UTF_8)
                }) { Text("转成 UTF-8 保存") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        val stay = pendingStay
                        askEnc = false
                        doSave(stay = stay, force = sn.charset)
                    }) { Text("保持 ${sn.charset.name()}") }
                    TextButton(onClick = { askEnc = false }) { Text("取消") }
                }
            }
        )
    }

    if (askClear) {
        AlertDialog(
            onDismissRequest = { askClear = false },
            title = { Text("清空全文？") },
            text = { Text("会把整篇内容清空成空白，退出编辑前不会写入文件；想恢复可以点「不保存」或菜单里的「放弃修改并重新载入」。") },
            confirmButton = {
                TextButton(onClick = {
                    askClear = false
                    blocks.clear()
                    blocks.add("")
                    structure++
                    origin.clear()
                    editMode = true
                    dirty = true
                    focusTick++
                    scope.launch {
                        try { listState.scrollToItem(0) } catch (_: Throwable) {}
                        delay(120)
                        try { focusTop.requestFocus() } catch (_: Throwable) {}
                    }
                    toast = "已清空，光标已回到第一行；点保存才会写进文件"
                }) { Text("清空") }
            },
            dismissButton = { TextButton(onClick = { askClear = false }) { Text("取消") } }
        )
    }

    if (askExit) {
        AlertDialog(
            onDismissRequest = { askExit = false },
            title = { Text("还没保存") },
            text = { Text("你修改了内容但没有保存。两个选择都会回到预览页。") },
            confirmButton = { TextButton(onClick = { askExit = false; doSave(stay = false) }) { Text("保存") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { askExit = false; discard() }) { Text("不保存") }
                    TextButton(onClick = { askExit = false }) { Text("继续编辑") }
                }
            }
        )
    }

    if (openInfo) {
        val rows = listOf(
            "文件名" to file.name,
            "大小" to file.length().toSizeText(),
            "类型" to TypeDetect.labelOf(file.name, TypeDetect.mimeOf(file.name), file),
            "修改时间" to try { file.lastModified().toString() } catch (_: Throwable) { "" },
            "当前编码" to sn.charset.name(),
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
                        Spacer(Modifier.height(8.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { openInfo = false }) { Text("知道了") } }
        )
    }

    LaunchedEffect(toast) {
        toast?.let {
            android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_SHORT).show()
            toast = null
        }
    }
}

/**
 * 一块文本：预览时是能选中的 Text，编辑时是输入框。
 * 内容直接从内存取，不存在异步加载，也就不会闪“载入中”。
 */
@Composable
private fun TextBlock(
    index: Int,
    text: String,
    editable: Boolean,
    focusRequester: FocusRequester? = null,
    focusTick: Int = 0,
    onFocusBlock: (Int) -> Unit = {},
    onEdited: (String) -> Unit
) {
    if (!editable) {
        SelectionContainer {
            Text(
                text,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 1.dp),
                color = TextMain, fontSize = 13.sp,
                fontFamily = FontFamily.Monospace, lineHeight = 19.sp
            )
        }
    } else {
        var value by remember(index) { mutableStateOf(TextFieldValue(text)) }
        LaunchedEffect(text) {
            if (value.text != text) value = TextFieldValue(text)
        }
        // 清空后把光标移到最前面并聚焦（会弹出键盘）
        LaunchedEffect(focusTick) {
            if (focusRequester != null && focusTick > 0) {
                value = TextFieldValue(value.text, TextRange(0))
                delay(60)
                try { focusRequester.requestFocus() } catch (_: Throwable) {}
            }
        }
        BasicTextField(
            value = value,
            onValueChange = { nv ->
                value = nv
                onEdited(nv.text)
            },
            modifier = Modifier
                .fillMaxWidth()
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .onFocusChanged { if (it.isFocused) onFocusBlock(index) }
                .padding(horizontal = 10.dp, vertical = 1.dp),
            textStyle = TextStyle(
                color = TextMain, fontSize = 13.sp,
                fontFamily = FontFamily.Monospace, lineHeight = 19.sp
            ),
            cursorBrush = SolidColor(BrandBlue)
        )
    }
}

private class ReadOut(val blocks: List<String>, val binary: Boolean, val truncated: Boolean)

/** 只读一次：按 
 切块，单块最多 blockChars 个字符；超过 maxBytes 只读前面部分 */
private fun readBlocks(f: File, blockChars: Int, maxBytes: Long, cs: java.nio.charset.Charset): ReadOut {
    val out = ArrayList<String>()
    val isBinary = !sampleLooksText(f)
    val limit = f.length().coerceAtMost(maxBytes)
    val isTruncated = f.length() > maxBytes
    BufferedReader(InputStreamReader(FileInputStream(f), cs), 64 * 1024).use { r ->
        val sb = StringBuilder(8192)
        val buf = CharArray(16384)
        var readTotal = 0L
        while (readTotal < limit) {
            val n = r.read(buf)
            if (n <= 0) break
            readTotal += n
            var start = 0
            var i = 0
            while (i < n) {
                if (buf[i] == '\n') {
                    sb.append(buf, start, i - start + 1)
                    start = i + 1
                    if (sb.length >= blockChars) { out.add(sb.toString()); sb.setLength(0) }
                }
                i++
            }
            if (start < n) sb.append(buf, start, n - start)
            if (sb.length >= blockChars) { out.add(sb.toString()); sb.setLength(0) }
        }
        if (sb.isNotEmpty()) out.add(sb.toString())
    }
    if (out.isEmpty()) out.add("")
    return ReadOut(out, isBinary, isTruncated)
}

private fun sampleLooksText(f: File): Boolean {
    if (f.length() == 0L) return true
    return try {
        FileInputStream(f).use { ins ->
            val buf = ByteArray(8192)
            val n = ins.read(buf)
            if (n <= 0) return true
            var bad = 0
            var i = 0
            while (i < n) {
                val b = buf[i].toInt() and 0xFF
                if (b == 0) bad += 8
                else if (b < 9 || b in 14..31) bad++
                i++
            }
            bad.toDouble() / n < 0.02
        }
    } catch (_: Throwable) { true }
}
