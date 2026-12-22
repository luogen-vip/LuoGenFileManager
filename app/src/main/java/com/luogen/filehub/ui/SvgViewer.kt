package com.luogen.filehub.ui

import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.luogen.filehub.data.SvgPreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * SVG / SVGZ 查看器：预览（常驻 WebView）、源码、编辑保存即时生效、十六进制、
 * 导出高清 PNG（相册 / 应用私有），导出后可直接点开查看。
 */
@Composable
fun SvgViewerScreen(nav: NavStack, path: String) {
    val ctx = LocalContext.current
    val f = remember(path) { File(path) }
    var src by remember(path) { mutableStateOf<String?>(null) }
    var valid by remember(path) { mutableStateOf(false) }
    var tab by remember(path) { mutableIntStateOf(0) }
    var loading by remember(path) { mutableStateOf(true) }
    var sizeLen by remember(path) { mutableStateOf(if (f.exists()) f.length() else 0L) }
    var toast by remember { mutableStateOf<String?>(null) }
    var askExport by remember { mutableStateOf(false) }
    var exportWidth by remember { mutableStateOf(2048) }
    var exportDest by remember { mutableStateOf(SvgPreview.Dest.PUBLIC) }
    var exportTransparent by remember { mutableStateOf(true) }
    var exporting by remember { mutableStateOf(false) }
    var exportedPath by remember { mutableStateOf<String?>(null) }
    var exportedMsg by remember { mutableStateOf("") }
    var editing by remember(path) { mutableStateOf(false) }
    var saving by remember(path) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var editText by remember(path) { mutableStateOf("") }
    var web by remember { mutableStateOf<WebView?>(null) }

    fun loadInto(wv: WebView?, s: String?) {
        if (wv == null || s == null) return
        wv.loadDataWithBaseURL(null, SvgPreview.html(s), "text/html", "utf-8", null)
    }

    LaunchedEffect(path) {
        val (s, len) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            SvgPreview.source(f) to f.length()
        }
        src = s
        valid = SvgPreview.looksValid(s)
        sizeLen = len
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
                        " · " + SvgPreview.sizeText(sizeLen) + if (editing) " · 编辑中" else "",
                    color = Color(0xFF8C93A8),
                    fontSize = 11.sp
                )
            }
            // 右侧动作固定在标题行，绝不挤动下面那排「预览 / 源码 / 十六进制」
            Row(
                Modifier.padding(end = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (editing) {
                    ActionPill(if (saving) "保存中…" else "保存", Color(0xFF9BD67A)) {
                        if (saving) return@ActionPill
                        val s = editText
                        if (s.isBlank() || !SvgPreview.looksValid(s)) {
                            toast = "这段内容不是有效的 SVG，没保存（要包含 <svg> … </svg>）"
                        } else {
                            // 写盘 + fsync 不能放主线程：大一点的文件会把界面冻住几秒
                            saving = true
                            scope.launch {
                                val err = withContext(Dispatchers.IO) {
                                    try {
                                        val ok = com.luogen.filehub.data.AtomicWrite.text(f, s)
                                        if (!ok) throw java.io.IOException("写入失败，原文件未改动（可能空间不足或被占用）")
                                        null
                                    } catch (e: Throwable) {
                                        "保存失败：${e.message ?: e.javaClass.simpleName}"
                                    }
                                }
                                saving = false
                                if (err != null) {
                                    toast = err
                                } else {
                                    src = s
                                    valid = true
                                    sizeLen = f.length()
                                    editing = false
                                    tab = 0
                                    loadInto(web, s)
                                    toast = "已保存 · 当前大小 " + SvgPreview.sizeText(sizeLen) + "，预览已按新内容刷新"
                                }
                            }
                        }
                    }
                    ActionPill("取消", Color(0xFFB8BECC)) { editing = false }
                } else if (tab == 1) {
                    if (src != null) ActionPill("编辑", Color(0xFF7FB2FF)) {
                        editText = src ?: ""
                        editing = true
                    }
                } else if (valid) {
                    ActionPill("导出 PNG", Color(0xFF7FB2FF)) { if (!exporting) askExport = true }
                }
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TabChip("预览", tab == 0, valid) { editing = false; tab = 0 }
            TabChip("源码", tab == 1, true) { tab = 1 }
            TabChip("十六进制", tab == 2, true) { tab = 2 }
            Spacer(Modifier.weight(1f))
        }

        if (!valid && !loading && !editing) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp)
                    .background(Color(0xFF2A1D1D), RoundedCornerShape(12.dp))
                    .padding(12.dp)
            ) {
                Text(
                    "这个 SVG 打不开：文件可能损坏、不是真正的 SVG，或者 .svgz 解压失败。\n" +
                        "下面直接给你看原始内容和十六进制，也可以点「编辑」把它改好再保存。",
                    color = Color(0xFFFFB4A9),
                    fontSize = 12.sp
                )
            }
        }

        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("正在读取…", color = Color(0xFF6D7A8C), fontSize = 13.sp)
            }
            return@Column
        }

        Box(Modifier.fillMaxSize()) {
            // 预览 WebView 常驻：切到源码/十六进制只是隐藏不销毁，回来不会重新加载
            if (src != null && valid) {
                AndroidView(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (tab == 0) Modifier else Modifier.size(0.dp)),
                    factory = { c ->
                        WebView(c).apply {
                            settings.javaScriptEnabled = false
                            setBackgroundColor(android.graphics.Color.WHITE)
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            loadDataWithBaseURL(null, SvgPreview.html(src!!), "text/html", "utf-8", null)
                            web = this
                        }
                    },
                    update = { wv -> web = wv },
                    // WebView 不 destroy 会一直占着渲染进程和几十兆内存，来回切几次就可能被系统杀
                    onRelease = { wv -> try { wv.loadUrl("about:blank"); wv.destroy() } catch (_: Throwable) {} }
                )
            }

            if (tab == 1) {
                if (editing) {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .background(Color(0xFF12141A))
                    ) {
                        BasicTextField(
                            value = editText,
                            onValueChange = { editText = it },
                            textStyle = TextStyle(
                                color = Color(0xFFDCE0E8),
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                lineHeight = 18.sp
                            ),
                            cursorBrush = SolidColor(Color(0xFF7FB2FF)),
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(14.dp)
                        )
                    }
                } else {
                    SelectionContainer {
                        Column(
                            Modifier
                                .fillMaxSize()
                                .background(Color(0xFF12141A))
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
            }

            if (tab == 2) {
                var hex by remember(path) { mutableStateOf("") }
                LaunchedEffect(path) { hex = SvgPreview.hexDump(f) }
                SelectionContainer {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .background(Color(0xFF12141A))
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

    // 导出设置
    if (askExport) {
        val ratio = remember(src) { src?.let { SvgPreview.aspect(it) } ?: 1f }
        AlertDialog(
            onDismissRequest = { askExport = false },
            title = { Text("导出高清 PNG") },
            text = {
                Column {
                    Text("尺寸（高度按原图比例）", color = Color(0xFF8C93A8), fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(1024, 2048, 4096).forEach { w ->
                            TabChip(
                                if (w == 2048) "2048 宽" else "$w",
                                exportWidth == w,
                                true
                            ) { exportWidth = w }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "按比例约 ${exportWidth} × ${if (ratio > 0f) (exportWidth / ratio).toInt() else exportWidth} 像素",
                        color = Color(0xFF6D7A8C),
                        fontSize = 11.sp
                    )
                    Spacer(Modifier.height(14.dp))
                    Text("保存位置", color = Color(0xFF8C93A8), fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TabChip("相册（推荐）", exportDest == SvgPreview.Dest.PUBLIC, true) {
                            exportDest = SvgPreview.Dest.PUBLIC
                        }
                        TabChip("应用私有", exportDest == SvgPreview.Dest.PRIVATE, true) {
                            exportDest = SvgPreview.Dest.PRIVATE
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (exportDest == SvgPreview.Dest.PUBLIC)
                            "存到 Pictures/罗根文件管家，系统相册、其他文件管理器都能直接看到。"
                        else
                            "存到本应用私有目录，最干净，但其他应用看不到。",
                        color = Color(0xFF6D7A8C),
                        fontSize = 11.sp
                    )
                    Spacer(Modifier.height(14.dp))
                    Text("背景", color = Color(0xFF8C93A8), fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TabChip("透明", exportTransparent, true) { exportTransparent = true }
                        TabChip("白色", !exportTransparent, true) { exportTransparent = false }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (exportTransparent)
                            "输出真正的 32 位 PNG（带 alpha 通道），叠在任何底色上都透明，微信/网页都能直接用。"
                        else
                            "铺白底输出，适合直接当头像或发朋友圈。",
                        color = Color(0xFF6D7A8C),
                        fontSize = 11.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    askExport = false
                    val s = src
                    if (s == null) {
                        toast = "源码读不出来，没法导出"
                        return@TextButton
                    }
                    exporting = true
                    SvgPreview.exportAsync(
                        ctx, s, exportWidth, exportDest, f.nameWithoutExtension, exportTransparent
                    ) { p, m ->
                        exporting = false
                        if (p != null) {
                            exportedPath = p
                            exportedMsg = m
                        } else {
                            toast = m
                        }
                    }
                }) { Text("导出") }
            },
            dismissButton = {
                TextButton(onClick = { askExport = false }) { Text("取消") }
            }
        )
    }

    // 导出成功：可以直接点开看
    exportedPath?.let { p ->
        AlertDialog(
            onDismissRequest = { exportedPath = null },
            title = { Text("导出成功") },
            text = {
                Column {
                    Text(exportedMsg, color = Color(0xFFB8BECC), fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    Text(p, color = Color(0xFF7FB2FF), fontSize = 11.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    exportedPath = null
                    nav.push(Screen.ImageView(listOf(p), 0, "dir"))
                }) { Text("查看图片") }
            },
            dismissButton = {
                TextButton(onClick = { exportedPath = null }) { Text("知道了") }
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

@Composable
private fun TabChip(text: String, active: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .height(30.dp)
            .background(
                if (active) Color(0xFF7FB2FF) else Color(0xFF1D2432),
                RoundedCornerShape(20.dp)
            )
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            color = when {
                !enabled -> Color(0xFF5A6474)
                active -> Color(0xFF0D1117)
                else -> Color(0xFFB8BECC)
            },
            fontSize = 12.sp,
            maxLines = 1,
            softWrap = false
        )
    }
}

/** 标题栏右侧的胶囊按钮，高度固定，不会把下面那排标签顶下去 */
@Composable
private fun ActionPill(text: String, bg: Color, onClick: () -> Unit) {
    Box(
        Modifier
            .height(30.dp)
            .background(bg, RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Color(0xFF0D1117), fontSize = 12.sp, maxLines = 1, softWrap = false)
    }
}
