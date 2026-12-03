package com.luogen.filehub.ui

import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.luogen.filehub.data.SvgPreview
import java.io.File

/**
 * SVG / SVGZ 查看器：预览（真矢量渲染）、源码、十六进制三种视图，
 * 还能一键导出 1024 / 2048 / 4096 宽的高清 PNG。
 */
@Composable
fun SvgViewerScreen(nav: NavStack, path: String) {
    val ctx = LocalContext.current
    val f = remember(path) { File(path) }
    var src by remember(path) { mutableStateOf<String?>(null) }
    var valid by remember(path) { mutableStateOf(false) }
    var tab by remember(path) { mutableIntStateOf(0) }   // 0 预览 1 源码 2 十六进制
    var loading by remember(path) { mutableStateOf(true) }
    var toast by remember { mutableStateOf<String?>(null) }
    var askExport by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }

    LaunchedEffect(path) {
        val s = SvgPreview.source(f)
        src = s
        valid = SvgPreview.looksValid(s)
        loading = false
        if (!valid) tab = 1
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
                .padding(start = 4.dp, top = 6.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { nav.pop() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color(0xFFE6E8EE))
            }
            Column(Modifier.weight(1f)) {
                Text(f.name, color = Color(0xFFE6E8EE), fontSize = 15.sp, maxLines = 1)
                Text(
                    (if (valid) "矢量图 · SVG" else "SVG 解析失败 · 已切到源码") +
                        " · " + "${f.length() / 1024} KB",
                    color = Color(0xFF8C93A8),
                    fontSize = 11.sp
                )
            }
            if (valid) {
                Text(
                    "导出 PNG",
                    color = Color(0xFF7FB2FF),
                    fontSize = 12.sp,
                    modifier = Modifier
                        .padding(end = 10.dp)
                        .background(Color(0xFF1D2432), RoundedCornerShape(20.dp))
                        .let { m ->
                            m.then(
                                Modifier.androidTap { if (!exporting) askExport = true }
                            )
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        // 视图切换
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TabChip("预览", tab == 0, valid) { tab = 0 }
            TabChip("源码", tab == 1, true) { tab = 1 }
            TabChip("十六进制", tab == 2, true) { tab = 2 }
        }

        if (!valid && !loading) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp)
                    .background(Color(0xFF2A1D1D), RoundedCornerShape(12.dp))
                    .padding(12.dp)
            ) {
                Text(
                    "这个 SVG 打不开：文件可能损坏、不是真正的 SVG，或者 .svgz 解压失败。\n" +
                        "下面直接给你看原始内容和十六进制，方便判断问题出在哪。",
                    color = Color(0xFFFFB4A9),
                    fontSize = 12.sp
                )
            }
        }

        when (tab) {
            0 -> if (valid && src != null) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { c ->
                        WebView(c).apply {
                            settings.javaScriptEnabled = false
                            setBackgroundColor(android.graphics.Color.WHITE)
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            loadDataWithBaseURL(null, SvgPreview.html(src!!), "text/html", "utf-8", null)
                        }
                    },
                    update = { wv ->
                        // 视图切换回来时重新加载，避免白屏
                        if (src != null) wv.loadDataWithBaseURL(null, SvgPreview.html(src!!), "text/html", "utf-8", null)
                    }
                )
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(if (loading) "正在读取…" else "没有可预览的内容", color = Color(0xFF6D7A8C), fontSize = 13.sp)
                }
            }

            1 -> {
                SelectionContainer {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(14.dp)
                    ) {
                        Text(
                            src ?: "（读不出来：可能没有读取权限，或文件已损坏）",
                            color = Color(0xFFDCE0E8),
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 18.sp
                        )
                    }
                }
            }

            else -> {
                var hex by remember(path) { mutableStateOf("") }
                LaunchedEffect(path) { hex = SvgPreview.hexDump(f) }
                SelectionContainer {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(14.dp)
                    ) {
                        Text(
                            hex,
                            color = Color(0xFFDCE0E8),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 16.sp
                        )
                    }
                }
            }
        }
    }

    if (askExport) {
        AlertDialog(
            onDismissRequest = { askExport = false },
            title = { Text("导出高清 PNG") },
            text = { Text("选择导出宽度（高度按原图比例）：\n1024 宽适合发消息，2048 宽适合看细节，4096 宽适合打印/存档。") },
            confirmButton = {
                TextButton(onClick = {
                    askExport = false
                    doExport(ctx, src, 4096, f, { exporting = true }, { ok, msg ->
                        exporting = false
                        toast = if (ok) "已导出：$msg" else msg
                    })
                }) { Text("4096 宽") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        askExport = false
                        doExport(ctx, src, 2048, f, { exporting = true }, { ok, msg ->
                            exporting = false
                            toast = if (ok) "已导出：$msg" else msg
                        })
                    }) { Text("2048") }
                    TextButton(onClick = {
                        askExport = false
                        doExport(ctx, src, 1024, f, { exporting = true }, { ok, msg ->
                            exporting = false
                            toast = if (ok) "已导出：$msg" else msg
                        })
                    }) { Text("1024") }
                }
            }
        )
    }

    toast?.let { msg ->
        LaunchedEffect(msg) {
            kotlinx.coroutines.delay(3600)
            toast = null
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Text(
                msg,
                color = Color(0xFFE6E8EE),
                fontSize = 12.sp,
                modifier = Modifier
                    .padding(20.dp)
                    .background(Color(0xF0202430), RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            )
        }
    }

    if (exporting) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0x66000000)),
            contentAlignment = Alignment.Center
        ) {
            Column(
                Modifier
                    .background(Color(0xFF1B1F29), RoundedCornerShape(16.dp))
                    .padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator(color = Color(0xFF7FB2FF), strokeWidth = 2.dp, modifier = Modifier.size(26.dp))
                Spacer(Modifier.height(10.dp))
                Text("正在渲染高清图…", color = Color(0xFFDCE0E8), fontSize = 13.sp)
            }
        }
    }
}

private fun doExport(
    ctx: android.content.Context,
    src: String?,
    width: Int,
    f: File,
    onStart: () -> Unit,
    onDone: (Boolean, String) -> Unit
) {
    if (src == null) {
        onDone(false, "源码读不出来，没法导出")
        return
    }
    onStart()
    val out = File(SvgPreview.exportDir(ctx), f.nameWithoutExtension + "_" + width + "px.png")
    SvgPreview.exportPng(ctx, src, width, out, onDone)
}

@Composable
private fun TabChip(text: String, active: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Text(
        text,
        color = when {
            !enabled -> Color(0xFF5A6474)
            active -> Color(0xFF0D1117)
            else -> Color(0xFFB8BECC)
        },
        fontSize = 12.sp,
        modifier = Modifier
            .background(
                if (active) Color(0xFF7FB2FF) else Color(0xFF1D2432),
                RoundedCornerShape(20.dp)
            )
            .let { m -> if (enabled) m.then(Modifier.androidTap(onClick)) else m }
            .padding(horizontal = 14.dp, vertical = 6.dp)
    )
}

private fun Modifier.androidTap(onClick: () -> Unit): Modifier =
    this.then(clickable(onClick = onClick))
