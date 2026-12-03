package com.luogen.filehub.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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

/**
 * 代码预览：按语言做语法高亮 + 行号，Kotlin / Java / Python / JS / TS / C / C++ / Go / Rust / PHP …
 * 都能直接看，不用再丢给别的编辑器。
 */
@Composable
fun CodeViewerScreen(nav: NavStack, path: String) {
    val ctx = LocalContext.current
    val f = remember(path) { File(path) }
    val lang = remember(path) { CodeLang.ofName(f.name) }
    var lines by remember(path) { mutableStateOf<List<AnnotatedString>>(emptyList()) }
    var loading by remember(path) { mutableStateOf(true) }
    var truncated by remember(path) { mutableStateOf(false) }
    var rawText by remember(path) { mutableStateOf("") }
    var wrap by remember(path) { mutableStateOf(false) }

    LaunchedEffect(path) {
        val out = ArrayList<AnnotatedString>()
        var cut = false
        try {
            val maxBytes = 2L * 1024 * 1024
            val text = if (f.length() > maxBytes) {
                cut = true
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
            rawText = text
            var inBlock = false
            var count = 0
            text.lineSequence().forEach { line ->
                if (count < 20000) {
                    val r = highlight(line, lang, inBlock)
                    out.add(r.first)
                    inBlock = r.second
                    count++
                } else cut = true
            }
        } catch (_: Throwable) {
        }
        lines = out
        truncated = cut
        loading = false
    }

    BackHandler { nav.pop() }

    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF12141A))
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { nav.pop() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = C_PLAIN)
            }
            Column(Modifier.weight(1f)) {
                Text(f.name, color = C_PLAIN, fontSize = 15.sp, maxLines = 1)
                Text(
                    "${lang?.name ?: "纯文本"} · ${lines.size} 行 · ${sizeText(f.length())}" +
                        if (truncated) " · 只显示前一部分" else "",
                    color = Color(0xFF8C93A8),
                    fontSize = 11.sp
                )
            }
            Text(
                if (wrap) "不换行" else "自动换行",
                color = Color(0xFF7FB2FF),
                fontSize = 12.sp,
                modifier = Modifier
                    .padding(end = 6.dp)
                    .background(Color(0xFF1D2432), RoundedCornerShape(20.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp)
                    .let { m ->
                        m.then(
                            Modifier.androidClickable { wrap = !wrap }
                        )
                    }
            )
        }

        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("正在读取…", color = C_LINENO, fontSize = 13.sp)
            }
            return
        }

        SelectionContainer {
            LazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(lines) { idx, line ->
                    Row(Modifier.fillMaxWidth()) {
                        Text(
                            (idx + 1).toString(),
                            color = C_LINENO,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            textAlign = androidx.compose.ui.text.style.TextAlign.End,
                            modifier = Modifier
                                .width(46.dp)
                                .padding(end = 10.dp, top = 3.dp)
                        )
                        Text(
                            line,
                            color = C_PLAIN,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            softWrap = wrap,
                            lineHeight = 19.sp,
                            modifier = if (wrap) Modifier.weight(1f) else Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(end = 16.dp)
                                .padding(top = 3.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun Modifier.androidClickable(onClick: () -> Unit): Modifier =
    this.then(clickable(onClick = onClick))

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
    // 整行行注释
    if (!inBlock) {
        val trimmed = line.trimStart()
        if (lang.lineComment.any { it.isNotEmpty() && trimmed.startsWith(it) && it.length > 1 }) {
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
        // 块注释开始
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
        // 行注释
        val lc = lang.lineComment.firstOrNull { it.length > 1 && line.startsWith(it, i) }
        if (lc != null) {
            b.addStyle(SpanStyle(color = C_COMMENT), i, line.length)
            i = line.length
            continue
        }
        // 字符串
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
        // 数字
        if (c.isDigit()) {
            var j = i
            while (j < line.length && (line[j].isLetterOrDigit() || line[j] == '.' || line[j] == '_' || line[j] == 'x')) j++
            b.addStyle(SpanStyle(color = C_NUMBER), i, j)
            i = j
            continue
        }
        // 标识符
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
