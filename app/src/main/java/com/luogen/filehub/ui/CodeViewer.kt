package com.luogen.filehub.ui

import androidx.activity.compose.BackHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.CodeLang
import java.io.File

private val C_COMMENT = Color(0xFF6D7A8C)
private val C_STRING = Color(0xFF9BD67A)
private val C_KEYWORD = Color(0xFFC792EA)
private val C_TYPE = Color(0xFFFFCB6B)
private val C_NUMBER = Color(0xFFF78C6C)
private val C_PLAIN = Color(0xFFDCE0E8)
private val C_LINENO = Color(0xFF5A6474)

private const val MAX_LINES = 8000

/**
 * 代码预览：语法高亮 + 精确行号（一个编号严格对应一行），默认自动换行。
 * 关掉换行时是「整块内容横向滑动」，不再是每行各自滑。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CodeViewerScreen(nav: NavStack, path: String) {
    val f = remember(path) { File(path) }
    val lang = remember(path) { CodeLang.ofName(f.name) }
    var lines by remember(path) { mutableStateOf<List<AnnotatedString>>(emptyList()) }
    var loading by remember(path) { mutableStateOf(true) }
    var truncated by remember(path) { mutableStateOf(false) }
    var wrap by remember(path) { mutableStateOf(true) }
    var rawText by remember(path) { mutableStateOf("") }
    var toast by remember(path) { mutableStateOf<String?>(null) }
    var pressLine by remember(path) { mutableStateOf(-1) }
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(path) {
        // 读 2MB 文件 + 逐行高亮在主线程跑会卡死输入/返回；整段计算放到 Default。
        val result = withContext(Dispatchers.Default) {
        val out = ArrayList<AnnotatedString>()
        var cut = false
        var text = ""
        try {
            val maxBytes = 2L * 1024 * 1024
            text = if (f.length() > maxBytes) {
                java.io.FileInputStream(f).use { ins ->
                    val buf = ByteArray(maxBytes.toInt())
                    var n = 0
                    while (n < buf.size) {
                        val r = ins.read(buf, n, buf.size - n)
                        if (r <= 0) break
                        n += r
                    }
                    String(buf, 0, n, Charsets.UTF_8)
                }
            } else f.readText()

            var inBlock = false
            // split 出来多少行就是多少行：文件末尾的换行不再额外多出一个空行编号
            val raw = text.split("\n")
            val real = if (raw.size > 1 && raw.last().isEmpty()) raw.dropLast(1) else raw
            real.forEachIndexed { idx, l0 ->
                if (idx < MAX_LINES) {
                    val l = l0.removeSuffix("\r")
                    val r = highlight(l, lang, inBlock)
                    out.add(r.first)
                    inBlock = r.second
                } else cut = true
            }
        } catch (_: Throwable) {
        }
        Triple(out, cut, text)
        }
        lines = result.first
        rawText = result.third
        truncated = result.second
        loading = false
    }

    BackHandler { nav.pop() }
    LaunchedEffect(toast) {
        val t = toast ?: return@LaunchedEffect
        kotlinx.coroutines.delay(1800)
        if (toast == t) toast = null
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF12141A))
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, top = 6.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { nav.pop() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = C_PLAIN)
            }
            Column(Modifier.weight(1f)) {
                Text(f.name, color = C_PLAIN, fontSize = 15.sp, maxLines = 1)
                val tip = toast
                Text(
                    tip ?: ("${lang?.name ?: "纯文本"} · ${lines.size} 行 · ${sizeText(f.length())}" +
                        if (truncated) " · 只显示前 $MAX_LINES 行" else ""),
                    color = if (tip != null) Color(0xFF7FB2FF) else Color(0xFF8C93A8),
                    fontSize = 11.sp,
                    maxLines = 1
                )
            }
            if (f.length() <= 2L * 1024 * 1024) {
                Text(
                    "编辑",
                    color = Color(0xFF7FB2FF),
                    fontSize = 12.sp,
                    modifier = Modifier
                        .padding(end = 4.dp)
                        .clickable { nav.push(Screen.TextView(path)) }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                )
            }
            IconButton(onClick = {
                // 直接复制纯文本，不靠长按选择：几万行的文件长按「全选」会把主线程卡死
                val clip = rawText
                if (clip.isEmpty()) {
                    toast = "没有可复制的内容"
                } else {
                    clipboard.setText(AnnotatedString(clip))
                    toast = "已复制 ${lines.size} 行（${clip.length} 个字符）"
                }
            }) {
                Icon(Icons.Filled.ContentCopy, contentDescription = "复制全部", tint = C_PLAIN)
            }
            Text(
                if (wrap) "自动换行 开" else "自动换行 关",
                color = if (wrap) Color(0xFF0D1117) else Color(0xFFB8BECC),
                fontSize = 12.sp,
                modifier = Modifier
                    .padding(end = 8.dp)
                    .background(
                        if (wrap) Color(0xFF7FB2FF) else Color(0xFF1D2432),
                        RoundedCornerShape(20.dp)
                    )
                    .clickable { wrap = !wrap }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }

        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("正在读取…", color = C_LINENO, fontSize = 13.sp)
            }
            return
        }

        // 行数一多，Compose 的「长按 → 全选」要traverse上千个 Text，直接卡死主线程（用户遇到的死机就是这个）。
        // 所以大文件关掉长按选择，改成右上角一键复制；小文件照旧可以拖动选中。
        val allowSelect = lines.size <= 60
        if (allowSelect) {
            SelectionContainer {
                val base = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                val scrollMod = if (wrap) base else base.horizontalScroll(rememberScrollState())
                Column(scrollMod.padding(bottom = 24.dp)) {
                    lines.forEachIndexed { idx, line -> CodeRow(idx, line, wrap = wrap) }
                }
            }
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
                items(count = lines.size) { idx ->
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = { pressLine = idx },
                                onLongClick = { pressLine = idx }
                            )
                    ) {
                        CodeRow(idx, lines[idx], wrap = wrap)
                    }
                }
                item {
                    Text(
                        "这个文件 ${lines.size} 行。长按任意一行 → 「全选并复制」可以一次拿走整份内容；" +
                            "行数太多时长按拖选会被系统拖慢，所以这里用复制代替拖选。",
                        color = Color(0xFF8C93A8),
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        }
    }

    if (pressLine >= 0) {
        CopySheet(
            lineCount = lines.size,
            lineIndex = pressLine,
            lineText = lines.getOrNull(pressLine)?.text ?: "",
            onSelectAll = {
                val all = rawText
                pressLine = -1
                if (all.isEmpty()) {
                    toast = "没有可复制的内容"
                } else {
                    clipboard.setText(AnnotatedString(all))
                    toast = "已全选并复制：${lines.size} 行 / ${all.length} 字符"
                }
            },
            onCopyLine = {
                val one = lines.getOrNull(pressLine)?.text ?: ""
                pressLine = -1
                clipboard.setText(AnnotatedString(one))
                toast = "已复制这一行（${one.length} 字符）"
            },
            onDismiss = { pressLine = -1 }
        )
    }
}

@Composable
private fun CodeRow(index: Int, line: AnnotatedString, wrap: Boolean) {
    Row(Modifier.fillMaxWidth()) {
        Text(
            (index + 1).toString(),
            color = C_LINENO,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
            modifier = Modifier
                .width(46.dp)
                .padding(end = 10.dp, top = 2.dp, bottom = 2.dp)
        )
        Text(
            if (line.text.isEmpty()) AnnotatedString(" ") else line,
            color = C_PLAIN,
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
            softWrap = wrap,
            lineHeight = 19.sp,
            modifier = Modifier
                .then(if (wrap) Modifier.weight(1f) else Modifier)
                .padding(end = 16.dp, top = 2.dp, bottom = 2.dp)
        )
    }
}

@Composable
private fun CopySheet(
    lineCount: Int,
    lineIndex: Int,
    lineText: String,
    onSelectAll: () -> Unit,
    onCopyLine: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (lineIndex >= 0) "第 ${lineIndex + 1} 行" else "复制", fontSize = 15.sp) },
        text = {
            Text(
                "整份共 $lineCount 行。选「全选并复制」会把全部内容放进剪贴板，不会卡界面；" +
                    "选「复制这一行」只拿当前这一行。",
                fontSize = 13.sp, lineHeight = 19.sp
            )
        },
        confirmButton = {
            TextButton(onClick = onSelectAll) { Text("全选并复制", fontSize = 13.sp) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onCopyLine) { Text("复制这一行", fontSize = 13.sp) }
                TextButton(onClick = onDismiss) { Text("取消", fontSize = 13.sp) }
            }
        }
    )
}

private fun sizeText(n: Long): String = when {
    n >= 1024L * 1024 -> String.format("%.1f MB", n / 1024.0 / 1024)
    n >= 1024 -> String.format("%.1f KB", n / 1024.0)
    else -> "$n B"
}

/** 单行高亮；返回新的块注释状态 */
private fun highlight(line: String, lang: CodeLang.Lang?, inBlockIn: Boolean): Pair<AnnotatedString, Boolean> {
    if (lang == null) return AnnotatedString(line) to false
    val blockStart = lang.blockComment?.first
    val blockEnd = lang.blockComment?.second
    val b = AnnotatedString.Builder(line)
    var i = 0
    var inBlock = inBlockIn
    if (!inBlock) {
        val trimmed = line.trimStart()
        if (lang.lineComment.any { it.isNotEmpty() && trimmed.startsWith(it) }) {
            return AnnotatedString(line, SpanStyle(color = C_COMMENT)) to false
        }
    }
    while (i < line.length) {
        if (inBlock) {
            val end = if (blockEnd != null) line.indexOf(blockEnd, i) else -1
            if (end < 0) {
                b.addStyle(SpanStyle(color = C_COMMENT), i, line.length)
                i = line.length
            } else {
                b.addStyle(SpanStyle(color = C_COMMENT), i, end + blockEnd!!.length)
                i = end + blockEnd.length
                inBlock = false
            }
            continue
        }
        val c = line[i]
        if (blockStart != null && blockEnd != null && line.startsWith(blockStart, i)) {
            val end = line.indexOf(blockEnd, i + blockStart.length)
            if (end < 0) {
                b.addStyle(SpanStyle(color = C_COMMENT), i, line.length)
                inBlock = true
                i = line.length
            } else {
                b.addStyle(SpanStyle(color = C_COMMENT), i, end + blockEnd.length)
                i = end + blockEnd.length
            }
            continue
        }
        val lc = lang.lineComment.firstOrNull { it.isNotEmpty() && line.startsWith(it, i) }
        if (lc != null) {
            b.addStyle(SpanStyle(color = C_COMMENT), i, line.length)
            i = line.length
            continue
        }
        if (c == '"' || c == '\'' || c == '`') {
            var j = i + 1
            while (j < line.length) {
                if (line[j] == '\\') { j += 2; continue }
                if (line[j] == c) { j++; break }
                j++
            }
            b.addStyle(SpanStyle(color = C_STRING), i, minOf(j, line.length))
            i = minOf(j, line.length)
            continue
        }
        if (c.isDigit()) {
            var j = i
            while (j < line.length && (line[j].isLetterOrDigit() || line[j] == '.' || line[j] == '_')) j++
            b.addStyle(SpanStyle(color = C_NUMBER), i, j)
            i = j
            continue
        }
        if (c.isLetter() || c == '_') {
            var j = i
            while (j < line.length && (line[j].isLetterOrDigit() || line[j] == '_')) j++
            val w = line.substring(i, j)
            when {
                lang.keywords.contains(w) -> b.addStyle(SpanStyle(color = C_KEYWORD), i, j)
                lang.types.contains(w) -> b.addStyle(SpanStyle(color = C_TYPE), i, j)
            }
            i = j
            continue
        }
        i++
    }
    return b.toAnnotatedString() to inBlock
}
