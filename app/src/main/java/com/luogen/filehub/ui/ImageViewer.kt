package com.luogen.filehub.ui

import android.content.Context
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.AudioHub
import com.luogen.filehub.data.FileOps
import com.luogen.filehub.data.Prefs
import com.luogen.filehub.data.TypeDetect
import com.luogen.filehub.model.Cat
import com.luogen.filehub.model.FileItem
import com.luogen.filehub.model.toFullTime
import com.luogen.filehub.model.toSizeText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ImageViewerScreen(nav: NavStack, paths: List<String>, start: Int, listScope: String = "dir") {
    val ctx = LocalContext.current
    SystemBars(dark = true)
    val clipboard = LocalClipboardManager.current
    if (paths.isEmpty()) {
        Box(Modifier.fillMaxSize().background(Color.Black))
        return
    }
    val scope = rememberCoroutineScope()
    // 用可观察列表：重命名后标题、详情、大小立刻跟着变，不用退出重进
    // 恢复时先把整组列表算好再建 pager：内容和左上角第几张一定对得上
    val boot = remember {
        if (paths.size > 1) paths to start else restoreImageGroup(ctx, paths.first(), listScope)
    }
    val pages = remember { mutableStateListOf<String>().apply { addAll(boot.first) } }
    val pagerState = rememberPagerState(
        initialPage = boot.second.coerceIn(0, pages.size - 1),
        pageCount = { pages.size }
    )
    var chrome by remember { mutableStateOf(true) }
    var infoFor by remember { mutableStateOf<String?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    var renameFor by remember { mutableStateOf<String?>(null) }
    var zoomed by remember { mutableStateOf(false) }
    var selectMode by remember { mutableStateOf(false) }
    var playFor by remember { mutableStateOf<String?>(null) }
    // 0=深色棋盘 1=白底 2=纯黑；透明图（图标、白色描边）换底就能看清
    var bgMode by remember { mutableStateOf(0) }
    // 看原图：默认关。8000×8000 的照片一进来就按“原图”解码，等于每次翻图都申请 256MB 位图，
    // 之前那张图一点开就闪退、重开 App 又因为恢复到这个页面继续闪退，根因就在这个默认值。
    // 现在默认只解屏幕尺寸的高清版，用户主动点「看原图」或放大到 1.6 倍才去解更大的一版（也有安全上限）。
    var wantFull by remember { mutableStateOf(false) }

    /**
     * 返回键归图片页自己管。
     * 图片页是「盖在列表上面」的，宿主列表并没有被销毁；如果它自己不下手，
     * 这一下返回就会被下面的目录页吃掉（比如在子文件夹里，它会悄悄退回上一级），
     * 表现就是「第一次点返回没反应，要再点一次才退出」。视频/文档是整页推进的，没有这个问题。
     */
    BackHandler(enabled = true) {
        // 不管有没有放大，返回就是退出预览；放大状态不该多吃一次返回键
        if (selectMode) selectMode = false else nav.pop()
    }

    LaunchedEffect(pagerState.currentPage) {
        zoomed = false
        pages.getOrNull(pagerState.currentPage)?.let { Prefs.setLastViewer("image", it) }
    }

    val cur = pages.getOrNull(pagerState.currentPage) ?: pages.firstOrNull() ?: ""
    fun itemOf(p: String) = FileItem(path = p, name = File(p).name, size = File(p).length(), mime = TypeDetect.mimeOf(p))

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            userScrollEnabled = !zoomed
        ) { page ->
            val pp = pages.getOrNull(page) ?: return@HorizontalPager
            ImagePage(
                path = pp,
                onTap = { chrome = !chrome },
                onLongPress = { selectMode = true },
                onZoomChange = { zoomed = it },
                onEdgeNext = {
                    if (pagerState.currentPage < pages.size - 1) {
                        zoomed = false
                        scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                    }
                },
                bgMode = bgMode,
                fullRequest = wantFull,
                onEdgePrev = {
                    if (pagerState.currentPage > 0) {
                        zoomed = false
                        scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) }
                    }
                }
            )
        }

        playFor?.let { p ->
            androidx.compose.ui.window.Dialog(onDismissRequest = { playFor = null }, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .clickable { playFor = null },
                    contentAlignment = Alignment.Center
                ) {
                    androidx.compose.ui.viewinterop.AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { c ->
                            android.widget.ImageView(c).apply {
                                setBackgroundColor(android.graphics.Color.BLACK)
                                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                                if (android.os.Build.VERSION.SDK_INT >= 28) {
                                    try {
                                        val src = android.graphics.ImageDecoder.createSource(File(p))
                                        val d = android.graphics.ImageDecoder.decodeDrawable(src)
                                        if (d is android.graphics.drawable.AnimatedImageDrawable) {
                                            d.repeatCount = android.graphics.drawable.AnimatedImageDrawable.REPEAT_INFINITE
                                            setImageDrawable(d)
                                            d.start()
                                        } else {
                                            setImageDrawable(d)
                                        }
                                    } catch (_: Throwable) {
                                    }
                                } else {
                                    setImageDrawable(MovieDrawable(File(p)))
                                }
                            }
                        }
                    )
                    Text(
                        "点任意处关闭 · 动图正在循环播放",
                        color = Color(0xCCFFFFFF),
                        fontSize = 11.sp,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 40.dp)
                    )
                }
            }
        }

        val animated = remember(cur) { com.luogen.filehub.data.ImageAnim.isAnimated(cur) }

        if (chrome) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Color(0x99000000))
                    .padding(horizontal = 6.dp, vertical = 8.dp)
                    .align(Alignment.TopStart),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { nav.pop() }) { Icon(Icons.Filled.ArrowBack, null, tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text(File(cur).name, color = Color.White, fontSize = 14.sp, maxLines = 1)
                    Text(
                        "${pagerState.currentPage + 1} / ${pages.size}" + if (animated) " · 动图" else "",
                        color = if (animated) Color(0xFF7FB2FF) else Color(0xCCFFFFFF),
                        fontSize = 11.sp
                    )
                }
                if (animated) {
                    Text(
                        "▶ 动图",
                        color = Color(0xFF0D1117),
                        fontSize = 11.sp,
                        maxLines = 1,
                        modifier = Modifier
                            .background(Color(0xFF7FB2FF), androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
                            .clickable { playFor = cur }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                }
                IconButton(onClick = { infoFor = cur }) { Icon(Icons.Filled.Info, null, tint = Color.White) }
                IconButton(onClick = { FileOps.share(ctx, listOf(itemOf(cur))) }) {
                    Icon(Icons.Filled.Share, null, tint = Color.White)
                }
            }

            // 底部功能栏（紧凑一行，图标和文字并排，不会被屏幕边缘裁掉）
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Color(0x99000000))
                    .padding(vertical = 2.dp)
                    .horizontalScroll(rememberScrollState())
                    .align(Alignment.BottomCenter),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (animated) {
                    MiniAction("播动图", Icons.Filled.PlayCircle) { playFor = cur }
                }
                MiniAction("分享", Icons.Filled.Share) { FileOps.share(ctx, listOf(itemOf(cur))) }
                MiniAction(
                    if (Prefs.isFav(cur)) "已收藏" else "收藏",
                    if (Prefs.isFav(cur)) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder
                ) {
                    toast = if (Prefs.toggleFav(cur)) "已收藏" else "已取消收藏"
                    AppState.markDataChanged()
                    AppState.countsDirty = true
                }
                MiniAction("重命名", Icons.Filled.DriveFileRenameOutline) { renameFor = cur }
                MiniAction("删除", Icons.Filled.DeleteOutline) {
                    val gone = cur
                    val n = FileOps.deleteToTrash(ctx, listOf(itemOf(gone)))
                    if (n <= 0) {
                        toast = "删除失败"
                    } else {
                        AppState.markDataChanged()
                        AppState.countsDirty = true
                        val i = pages.indexOf(gone)
                        if (i >= 0) pages.removeAt(i)
                        if (pages.isEmpty()) {
                            nav.pop()
                        } else {
                            val next = i.coerceIn(0, pages.size - 1)
                            zoomed = false
                            scope.launch { try { pagerState.scrollToPage(next) } catch (_: Throwable) {} }
                            toast = "已移入回收站，已切到下一张"
                        }
                    }
                }
                MiniAction(if (wantFull) "原图开" else "看原图", Icons.Filled.HighQuality) {
                    wantFull = !wantFull
                    toast = if (wantFull) "已切到高清原图（超大图会按设备能承受的上限采样，不会闪退）" else "已切回适配屏幕的高清版"
                }
                MiniAction(
                    when (bgMode) { 1 -> "白底" ; 2 -> "黑底" ; else -> "棋盘底" },
                    Icons.Filled.Contrast
                ) {
                    bgMode = (bgMode + 1) % 3
                    toast = when (bgMode) {
                        1 -> "换成白底：透明图看得更清楚"
                        2 -> "换成纯黑底"
                        else -> "换成深色棋盘底"
                    }
                }
                MiniAction("多选", Icons.Filled.Checklist) { selectMode = true }
                MiniAction("详情", Icons.Filled.Info) { infoFor = cur }
            }
        }

        // 长按进来的勾选页：盖在最上面，pager 保持挂载，退出时不重新加载
        if (selectMode) {
            MediaSelectScreen(
                paths = pages.toList(),
                initial = pages.getOrNull(pagerState.currentPage.coerceIn(0, pages.size - 1)),
                onExit = { selectMode = false },
                onRemoved = { gone, msg ->
                    pages.removeAll { it in gone }
                    selectMode = false
                    if (pages.isEmpty()) nav.pop() else {
                        val nx = pagerState.currentPage.coerceIn(0, pages.size - 1)
                        scope.launch { try { pagerState.scrollToPage(nx) } catch (_: Throwable) {} }
                        if (msg.isNotEmpty()) toast = msg
                    }
                }
            )
        }
    }

    infoFor?.let { path ->
        val f = File(path)
        val bounds = remember(path) {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, o)
            "${o.outWidth} × ${o.outHeight}"
        }
        val exifRows = remember(path) { com.luogen.filehub.data.ExifInfo.rows(path) }
        // 从罗根容器解包出来的预览副本：先说明来源，避免“明明是 .lgxi 却显示 JPG”的误解
        val provRows = remember(path) { com.luogen.filehub.data.Lgx.provenanceRows(f) }
        InfoDialog(
            title = com.luogen.filehub.data.Lgx.displayName(f),
            rows = provRows + listOf(
                "分辨率" to bounds,
                "大小" to f.length().toSizeText(),
                "修改时间" to f.lastModified().toFullTime(),
                "格式" to com.luogen.filehub.model.extOf(f.name).uppercase() +
                    (if (provRows.isEmpty()) "" else "（容器内原始格式）"),
                "文件类型" to (if (provRows.isEmpty()) TypeDetect.labelOf(f.name, TypeDetect.mimeOf(f.name), f)
                    else "容器内文件 · " + TypeDetect.labelOf(f.name, TypeDetect.mimeOf(f.name), f)),
                "动图" to if (com.luogen.filehub.data.ImageAnim.isAnimated(path)) "是（可循环播放）" else "否",
                "应用版本" to appVersion(ctx)
            ) + exifRows + listOf(if (provRows.isEmpty()) "完整路径" to path else "预览缓存" to path),
            onCopy = { clipboard.setText(AnnotatedString(it)); toast = "路径已复制" },
            onDismiss = { infoFor = null }
        )
    }

    renameFor?.let { p ->
        RenameDialog(
            initial = com.luogen.filehub.data.Lgx.displayName(File(p)),
            onDismiss = { renameFor = null },
            onConfirm = { newName ->
                renameFor = null
                // 容器解包出来的副本：重命名改的是真正的 .lgx 容器，不是缓存里的临时文件
                if (com.luogen.filehub.data.Lgx.provenance(File(p)) != null) {
                    val e2 = com.luogen.filehub.data.Lgx.renamePreview(File(p), newName)
                    com.luogen.filehub.ui.AppState.markDataChanged()
                    toast = e2 ?: "已重命名为「$newName」"
                } else {
                val err = FileOps.rename(itemOf(p), newName)
                if (err == null) {
                    val dir = File(p).parentFile
                    val target = dir?.let { File(it, newName.trim()) }
                    val np = if (target != null && target.exists()) target.absolutePath else p
                    val i = pages.indexOf(p)
                    if (i >= 0) pages[i] = np
                    com.luogen.filehub.ui.AppState.markDataChanged()
                    toast = "已重命名为「${File(np).name}」"
                } else {
                    toast = err
                }
                }
            }
        )
    }

    toast?.let { t ->
        AlertDialog(
            onDismissRequest = { toast = null },
            shape = RoundedCornerShape(22.dp),
            title = { Text("提示") },
            text = { Text(t) },
            confirmButton = { TextButton(onClick = { toast = null }) { Text("知道了") } }
        )
    }
}

@Composable
private fun ImagePage(
    path: String,
    bgMode: Int = 0,
    fullRequest: Boolean = false,
    onTap: () -> Unit,
    onLongPress: () -> Unit = {},
    onZoomChange: (Boolean) -> Unit,
    onEdgeNext: () -> Unit,
    onEdgePrev: () -> Unit
) {
    val ctx = LocalContext.current
    val config = LocalConfiguration.current
    // req 是“像素”：以前拿 dp 当像素，1080 是硬编码，现在按真实屏幕像素取长边
    val req = with(androidx.compose.ui.platform.LocalDensity.current) {
        maxOf(config.screenWidthDp.dp.toPx(), config.screenHeightDp.dp.toPx()).toInt().coerceIn(1080, 1600)
    }
    var bmp by remember(path) { mutableStateOf(Thumbs.peek("$req|$path")) }
    var hi by remember(path) { mutableStateOf(Thumbs.peekFull(path)) }
    var attempt by remember(path) { mutableStateOf(0) }
    var done by remember(path) { mutableStateOf(false) }
    LaunchedEffect(path, attempt) {
        if (bmp == null) {
            if (attempt > 0) Thumbs.forget("$req|$path")
            bmp = Thumbs.load(ctx, path, false, req = req)
        }
        done = true
    }
    // 双指缩放：手指离开后保持当前比例；放大后可自由拖动，拖到左右边缘再拖才翻页
    var scale by remember(path) { mutableStateOf(1f) }
    // 放大到 1.6 倍以上，或用户点了“看原图”，才去解原图
    // 同一张图最多尝试一次“高清解码”：失败就安心用适配版，别在每次缩放/重组时反复解大图
    var fullTried by remember(path) { mutableStateOf(false) }
    LaunchedEffect(path, fullRequest, scale > 1.6f) {
        if (hi == null && !fullTried && (fullRequest || scale > 1.6f)) {
            fullTried = true
            hi = Thumbs.loadFull(ctx, path)
        }
    }
    var offset by remember(path) { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var paged by remember { mutableStateOf(false) }
    LaunchedEffect(scale) { onZoomChange(scale > 1.01f) }

    // 放大后拖动：跟手的同时给一点“甩出去”的惯性，不是一格一格挪
    val pagerScope = rememberCoroutineScope()
    var flingJob by remember(path) { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    fun clamped(o: Offset, s: Float): Offset {
        val mx = (size.width * (s - 1f) / 2f).coerceAtLeast(0f)
        val my = (size.height * (s - 1f) / 2f).coerceAtLeast(0f)
        return Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
    }

    fun startFling(v: Offset) {
        if (scale <= 1.01f) return
        if (v.getDistance() < 30f) return
        // 抛的速度放大：轻扫一下也能飞出去一大段，像滚列表那种“一甩就走好远”
        var vx = v.x * 2.8f
        var vy = v.y * 2.8f
        flingJob?.cancel()
        flingJob = pagerScope.launch {
            var last = 0L
            while (kotlin.math.abs(vx) > 8f || kotlin.math.abs(vy) > 8f) {
                val dt = withFrameNanos { now ->
                    val d = if (last == 0L) 0.016f else ((now - last) / 1_000_000_000f).coerceIn(0.001f, 0.04f)
                    last = now
                    d
                }
                val want = Offset(offset.x + vx * dt, offset.y + vy * dt)
                val got = clamped(want, scale)
                offset = got
                // 顶到边界就停住，不做无意义的空转
                if (got.x != want.x) vx = 0f
                if (got.y != want.y) vy = 0f
                val f = kotlin.math.exp(-1.5f * dt)
                vx *= f
                vy *= f
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { size = it }
            .pointerInput(path, size) {
                // 只有双指、或者已经放大时才接管手势；没放大时单指左右滑必须交给翻页
                awaitEachGesture {
                    flingJob?.cancel()
                    var multi = false
                    var active = true
                    val tracker = androidx.compose.ui.input.pointer.util.VelocityTracker()
                    var releaseV = Offset.Zero
                    // 轻点=显示/隐藏按钮，长按=多选；这两件事放在同一个手势循环里，放大后也一样有效
                    var downMs = 0L
                    var startPos = Offset.Zero
                    var moved = 0f
                    var lastMs = 0L
                    var longFired = false
                    while (active) {
                        val event = awaitPointerEvent()
                        val firstCh = event.changes.firstOrNull()
                        if (firstCh != null) {
                            if (downMs == 0L) {
                                downMs = firstCh.uptimeMillis
                                startPos = firstCh.position
                            } else {
                                moved = maxOf(moved, (firstCh.position - startPos).getDistance())
                            }
                            lastMs = firstCh.uptimeMillis
                            tracker.addPosition(firstCh.uptimeMillis, firstCh.position)
                            if (!longFired && lastMs - downMs > 2000L && moved < 24f && !multi) {
                                longFired = true
                                onLongPress()
                            }
                        }
                        val pressed = event.changes.count { it.pressed }
                        if (pressed >= 2) multi = true
                        if (multi || scale > 1.01f) {
                            // 只有确实按着两根以上手指才算缩放；手指抬起那一下
                            // calculateZoom 会突然给出一个小于 1 的值，把已经放大的比例缩回去，
                            // 结果可拖动范围变得很小——看起来就是“怎么滑都只挪一小点”
                            val zoom = if (pressed >= 2) event.calculateZoom() else 1f
                            // 1.5 倍跟手：放大后一次滑动能挪得更远，不然总感觉一格一格挪
                            val pan = event.calculatePan() * 1.5f
                            val ns = (scale * zoom).coerceIn(1f, 8f)
                            val mx = (size.width * (ns - 1f) / 2f).coerceAtLeast(0f)
                            val my = (size.height * (ns - 1f) / 2f).coerceAtLeast(0f)
                            val nx = (offset.x + pan.x).coerceIn(-mx, mx)
                            val ny = (offset.y + pan.y).coerceIn(-my, my)
                            if (ns <= 1.01f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                scale = ns
                                // 拼到边缘继续往里拖，才翻上一张/下一张
                                if (mx > 0f && nx >= mx - 1f && pan.x > 24f && !paged) {
                                    paged = true
                                    onEdgePrev()
                                } else if (mx > 0f && nx <= -mx + 1f && pan.x < -24f && !paged) {
                                    paged = true
                                    onEdgeNext()
                                }
                                offset = Offset(nx, ny)
                            }
                            event.changes.forEach { it.consume() }
                        }
                        if (event.changes.all { !it.pressed }) {
                            active = false
                            releaseV = try {
                                val v = tracker.calculateVelocity()
                                Offset(v.x, v.y)
                            } catch (_: Throwable) {
                                Offset.Zero
                            }
                        }
                    }
                    val flipped = paged
                    paged = false
                    // 没挪动、没长按、时间也短：当成一次轻点
                    if (!flipped) {
                        if (!longFired && moved < 24f && lastMs - downMs < 600L) onTap()
                        else startFling(releaseV)
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        // 极淡的棋盘格底：透明 PNG（图标、白色描边）在黑底上会整片看不见，这样至少能看出内容
        Box(Modifier.fillMaxSize().drawBehind {
            when (bgMode) {
                1 -> drawRect(Color.White)
                2 -> drawRect(Color.Black)
                else -> {
                    drawRect(Color(0xFF101010))
                    val cell = 14f * density
                    var y = 0f
                    var row = 0
                    while (y < size.height) {
                        var x = 0f
                        var col = row
                        while (x < size.width) {
                            if (col % 2 == 0) drawRect(Color(0xFF1B1B1B), Offset(x, y), androidx.compose.ui.geometry.Size(cell, cell))
                            x += cell
                            col++
                        }
                        y += cell
                        row++
                    }
                }
            }
        })
        val b = hi ?: bmp
        if (b != null) {
            Image(
                bitmap = b,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
                contentScale = ContentScale.Fit
            )
        } else if (!done) {
            Icon(Icons.Filled.Photo, null, tint = Color(0x33FFFFFF), modifier = Modifier.size(64.dp))
        } else {
            // 解不出来别只留一块黑屏：给个明确的说法，并让用户用系统看图打开
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Filled.BrokenImage, null, tint = Color(0x66FFFFFF), modifier = Modifier.size(56.dp))
                Spacer(Modifier.height(10.dp))
                Text("这张图没能解码出来", color = Color(0xCCFFFFFF), fontSize = 13.sp)
                Spacer(Modifier.height(4.dp))
                Text(File(path).name, color = Color(0x77FFFFFF), fontSize = 11.sp, maxLines = 1)
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "重新解码",
                        color = Color(0xFF7FB2FF),
                        fontSize = 13.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0x22FFFFFF))
                            .clickable { attempt++ }
                            .padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                    Text(
                        "用系统看图打开",
                        color = Color(0xFF7FB2FF),
                        fontSize = 13.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0x22FFFFFF))
                            .clickable { FileOps.openWithOther(ctx, path, "image/*") }
                            .padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GlobalSearchScreen(ctx: Context, nav: NavStack, repo: com.luogen.filehub.data.FileRepo, initial: String) {
    // 恢复上次的搜索词与结果：点进文件再返回不会白屏重搜
    val startQuery = if (initial.isNotBlank()) initial else AppState.searchQuery
    var query by remember { mutableStateOf(startQuery) }
    var results by remember {
        mutableStateOf(if (AppState.searchResultsFor == startQuery) AppState.searchResults else emptyList())
    }
    var loading by remember { mutableStateOf(false) }
    var searched by remember {
        mutableStateOf(startQuery.isNotBlank() && AppState.searchResultsFor == startQuery)
    }
    var filt by remember { mutableStateOf(AppState.searchFilt) }
    var excluded by remember { mutableStateOf(AppState.searchExcluded) }
    var showExclude by remember { mutableStateOf(false) }
    // 搜索结果也支持长按勾选 + 底部同样的那排操作
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    // 勾选态单独记：取消全选只是取消勾选，仍然停在勾选状态，只有返回/左上角箭头才退出
    var selMode by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableStateOf(0) }
    var showRename by remember { mutableStateOf<FileItem?>(null) }
    var showBatch by remember { mutableStateOf<List<FileItem>?>(null) }
    var showCopy by remember { mutableStateOf(false) }
    var showMove by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var showInfo by remember { mutableStateOf<FileItem?>(null) }
    var compressItems by remember { mutableStateOf<List<FileItem>?>(null) }
    var encryptItems by remember { mutableStateOf<List<FileItem>?>(null) }
    var encryptDone by remember { mutableStateOf<Pair<String, String>?>(null) }
    var archiveChoice by remember { mutableStateOf<FileItem?>(null) }
    var archiveDone by remember { mutableStateOf<Pair<String, String>?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    var prog by remember { mutableStateOf<Prog?>(null) }

    fun clearSearch() {
        query = ""
        AppState.searchQuery = ""
        AppState.searchResultsFor = ""
        AppState.searchResults = emptyList()
    }

    // 搜索页返回：勾选态先退回普通态 → 再清空搜索词 → 最后才退出这一页，绝不一步跳回首页
    BackHandler(enabled = selMode || query.isNotBlank()) {
        if (selMode) {
            selMode = false
            selected = emptySet()
        } else clearSearch()
    }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        delay(120)
        try { focus.requestFocus() } catch (_: Throwable) {}
        keyboard?.show()
    }

    // 边打边搜：MediaStore 的 LIKE 查询，不再全盘索引
    LaunchedEffect(query, refreshTick) {
        // 重命名/删除/移动过之后强制重新查一次，不用吃旧结果
        if (refreshTick > 0) AppState.searchResultsFor = ""
        val q = query.trim()
        AppState.searchQuery = q
        if (q.isEmpty()) Prefs.setUiStringSoft("search_query", "")
        else Prefs.setUiStringSoft("search_query", q)
        if (q.isEmpty()) {
            results = emptyList()
            searched = false
            loading = false
            AppState.searchResults = emptyList()
            AppState.searchResultsFor = ""
            return@LaunchedEffect
        }
        if (AppState.searchResultsFor == q && AppState.searchResults.isNotEmpty()) {
            results = AppState.searchResults
            searched = true
            loading = false
            return@LaunchedEffect
        }
        loading = true
        delay(180)
        val r = withContext(Dispatchers.IO) {
            val date = com.luogen.filehub.data.DateSearch.parse(q)
            val media = try { repo.searchAll(q, if (date != null) 1000 else 200) } catch (_: Throwable) { emptyList() }
            // 刚生成/刚下载/刚改名的文件，媒体库还没索引（或索引成 0 字节）：
            // 这时再扫一遍常用目录 + 查自己记过的加密文件索引，保证搜得到、大小也对
            val dirHit = try { com.luogen.filehub.data.DirIndex.find(null, q, 50) } catch (_: Throwable) { emptyList() }
            // 日期搜索不只看文件名：目录索引和磁盘扫描也要按修改时间补一遍
            val dateDirs = if (date != null) try { com.luogen.filehub.data.DirIndex.findByDate(date, 200) } catch (_: Throwable) { emptyList() } else emptyList()
            val dateScan = if (date != null) try {
                com.luogen.filehub.data.QuickFind.searchDeep(com.luogen.filehub.model.Cat.FILE, q, 800)
            } catch (_: Throwable) { emptyList() } else emptyList()
            // 已经按名字命中过目录，就不用再全盘兜底扫了（那是搜索慢的主要来源）
            val needScan = date != null || (dirHit.isEmpty() &&
                (media.isEmpty() || media.size < 3 || q.contains(".") || media.any { it.size <= 0L }))
            val extraScan = if (date == null && needScan) try { repo.scanFallback(q, 200) } catch (_: Throwable) { emptyList() } else emptyList()
            val mine = try { com.luogen.filehub.data.CryptIndex.find(q) } catch (_: Throwable) { emptyList() }
            // 文件夹不在 MediaStore 里，单独从目录索引里捞
            val dirs = (dirHit + dateDirs).distinctBy { it.path }
            // 已经不存在的条目直接丢掉：删进回收站/在别处删掉后，搜索结果不能还留着它
            (media + extraScan + dateScan + mine + dirs).distinctBy { it.path }
                .mapNotNull { it2 ->
                    val f = java.io.File(it2.path)
                    if (!f.exists()) null
                    else it2.copy(
                        size = if (f.isDirectory) 0L else f.length(),
                        modified = f.lastModified().takeIf { t -> t > 0L } ?: it2.modified
                    )
                }
                // 日期搜索放在磁盘时间校正之后：结果里显示的日期一定和详情页一致。
                .filter { date == null || com.luogen.filehub.data.DateSearch.matches(it, q, date) }
        }
        results = r
        searched = true
        loading = false
        AppState.searchResults = r
        AppState.searchResultsFor = q
    }
    LaunchedEffect(filt, excluded) {
        AppState.searchFilt = filt
        AppState.searchExcluded = excluded
        AppState.persistSearchFilters(filt, excluded)
    }

    val filteredShown = remember(results, filt, excluded) {
        results.filter {
            val c = TypeDetect.catOf(it.name, it.mime)
            // 选了具体分类就只显示该分类的文件；文件夹只属于「我的文件」，不混进音频/图片/文档。
            val categoryOk = when {
                filt == null -> true
                it.isDir -> filt == Cat.FILE
                else -> c == filt
            }
            categoryOk && c !in excluded
        }
    }
    // 输入的是真实路径：文件就列这一个文件，文件夹就把它里面的内容全列出来
    // 搜索词变化时的勾选规则，和分类页保持完全一致：
    // 进搜索先暂存并隐藏勾选，退出搜索（清空搜索词）再把原来的勾选原样恢复
    var lastQuery by remember { mutableStateOf(query) }
    var stashSel by remember { mutableStateOf<Set<String>>(emptySet()) }
    var stashMode by remember { mutableStateOf(false) }
    LaunchedEffect(query) {
        if (query != lastQuery) {
            val leaving = lastQuery.isNotBlank() && query.isBlank()
            val entering = lastQuery.isBlank() && query.isNotBlank()
            if (entering) {
                stashSel = selected
                stashMode = selMode
                selected = emptySet()
                selMode = false
            } else if (leaving) {
                // 搜索页清空搜索词后本来就是空白页，勾选先留着不显示，避免空页上出现“已选 N 项”
                selected = emptySet()
                selMode = false
            } else {
                selected = emptySet()
                selMode = false
            }
            lastQuery = query
        }
    }
    val isPathQuery = PathJump.looksLikePath(query)
    var pathItems by remember { mutableStateOf<List<FileItem>>(emptyList()) }
    var pathNote by remember { mutableStateOf("") }
    LaunchedEffect(query, refreshTick, AppState.dataVersion) {
        val pr = if (isPathQuery) withContext(Dispatchers.IO) { PathProbe.probe(query) } else null
        val hit = pr?.takeIf { it.kind == PathProbe.FILE || it.kind == PathProbe.DIR }
        pathItems = hit?.items ?: emptyList()
        pathNote = pr?.note ?: ""
    }
    // 路径结果也跟随上面的类型筛选
    val pathShown = remember(pathItems, filt, excluded) {
        if (filt == null && excluded.isEmpty()) pathItems
        else pathItems.filter {
            val c = TypeDetect.catOf(it.name, it.mime)
            (filt == null || c == filt) && c !in excluded
        }
    }
    val shown = if (pathItems.isNotEmpty()) pathShown else filteredShown
    val selItems = remember(selected, shown) { shown.filter { selected.contains(it.key) } }
    val rootPath = android.os.Environment.getExternalStorageDirectory().absolutePath

    fun refreshResults() {
        AppState.markDataChanged()
        AppState.countsDirty = true
        AppState.searchResultsFor = ""
        refreshTick++
    }

    fun runOp(title: String, block: suspend (p: (Float, String) -> Unit) -> String) {
        scope.launch {
            prog = Prog(title, null, "准备中…")
            val msg = try {
                block { p, m -> prog = Prog(title, p, m) }
            } catch (t: Throwable) {
                "操作失败：${t.message ?: t.javaClass.simpleName}"
            }
            prog = null
            toast = msg
            selected = emptySet()
            selMode = false
            refreshResults()
        }
    }

    if (showExclude) {
        val cats = listOf(Cat.IMAGE to "图片", Cat.VIDEO to "视频", Cat.AUDIO to "音频", Cat.DOC to "文档", Cat.ARCHIVE to "压缩包", Cat.APP to "应用")
        AlertDialog(
            onDismissRequest = { showExclude = false },
            title = { Text("排除这些类型") },
            text = {
                Column {
                    cats.forEach { (c, name) ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = c in excluded,
                                onCheckedChange = { on ->
                                    excluded = if (on) excluded + c else excluded - c
                                }
                            )
                            Text(name, fontSize = 14.sp)
                        }
                    }
                    Text("勾选的类型不会出现在搜索结果里", fontSize = 11.sp, color = TextDim)
                }
            },
            confirmButton = { TextButton(onClick = { showExclude = false }) { Text("完成") } },
            dismissButton = {
                TextButton(onClick = { excluded = emptySet(); showExclude = false }) { Text("清空排除") }
            }
        )
    }

    Scaffold(
        containerColor = BgDeep,
        topBar = {
            Column(Modifier.background(SurfaceDark)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = {
                        when {
                            selMode -> {
                                selMode = false
                                selected = emptySet()
                            }
                            query.isNotBlank() -> clearSearch()
                            else -> nav.pop()
                        }
                    }) { Icon(Icons.Filled.ArrowBack, null, tint = TextMain) }
                    if (selMode) {
                        Text(
                            "已选 ${selected.size} 项", color = TextMain,
                            fontSize = 16.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = {
                            selected = if (shown.isNotEmpty() && selected.size == shown.size) emptySet()
                            else shown.map { it.key }.toSet()
                        }) { Icon(Icons.Filled.Checklist, null, tint = TextMain) }
                    } else {
                        Row(
                            Modifier
                                .weight(1f)
                                .height(44.dp)
                                .clip(RoundedCornerShape(22))
                                .background(SurfaceDark2)
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Filled.Search, null, tint = TextDim, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(8.dp))
                            Box(Modifier.weight(1f)) {
                                BasicTextField(
                                    value = query,
                                    onValueChange = {
                                        query = it
                                        AppState.searchQuery = it.trim()
                                    },
                                    singleLine = true,
                                    modifier = Modifier.focusRequester(focus),
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = TextMain, fontSize = 14.sp)
                                )
                                if (query.isEmpty()) Text("文件名、今天、2026-08-28…", color = TextDim, fontSize = 13.sp)
                            }
                            if (query.isNotEmpty()) {
                                Icon(Icons.Filled.Close, null, tint = TextDim, modifier = Modifier.size(17.dp).clickable { clearSearch() })
                            }
                        }
                    }
                }
                if (!selMode && query.isNotBlank()) PathJumpBar(nav, query, Cat.FILE)
                if (!selMode && query.isNotBlank()) {
                    SearchIntentBar(raw = query, localCount = shown.size) { hit ->
                        val url = when (hit) {
                            is com.luogen.filehub.data.SearchIntent.Result.Url -> hit.url
                            is com.luogen.filehub.data.SearchIntent.Result.Search -> hit.url
                        }
                        nav.push(Screen.WebUrl(url))
                    }
                }
                if (query.isNotBlank() && pathNote.isNotEmpty() && pathItems.isEmpty()) PathHintBar(pathNote)
                Text(
                    when {
                        loading -> "正在搜索…"
                        selMode -> if (selected.isEmpty()) "点任意一项勾选，或点右上角全选" else "点右上角可全选 / 取消全选"
                        pathItems.isNotEmpty() -> "路径下共 ${pathItems.size} 项 · 可长按勾选"
                        isPathQuery && searched -> pathNote.ifEmpty { "这个文件夹是空的" }
                        searched -> "找到 ${shown.size} 个结果"
                        else -> "输入文件名或任意关键词"
                    },
                    color = TextDim, fontSize = 11.sp, modifier = Modifier.padding(start = 16.dp, bottom = 8.dp)
                )
            }
        },
        bottomBar = {
            if (selMode && selected.isNotEmpty()) {
                val apkView = singleApk(selItems)?.let { one ->
                    ActionSpec("查看包内", Icons.Filled.Inventory2) { nav.push(Screen.ArchiveView(one.path)) }
                }
                ActionPanel(
                    listOfNotNull(apkView) + listOf(
                        ActionSpec("加入列表", Icons.Filled.PlaylistAdd) {
                            val audio = selItems.filter { TypeDetect.catOf(it.name, it.mime) == Cat.AUDIO }
                            if (audio.isEmpty()) toast = "选中的文件里没有音频"
                            else {
                                val n = AudioHub.enqueue(audio.map { it.path }, ctx)
                                toast = if (n > 0) "已加入 $n 首到播放列表" else "这些歌已经在列表里了"
                                selected = emptySet()
                            }
                        },
                        ActionSpec("分享", Icons.Filled.Share) { FileOps.share(ctx, selItems) },
                        ActionSpec("复制", Icons.Filled.ContentCopy) { showCopy = true },
                        ActionSpec("移动", Icons.Filled.DriveFileMove) { showMove = true },
                        ActionSpec("删除", Icons.Filled.Delete) { showDelete = true },
                        ActionSpec("重命名", Icons.Filled.DriveFileRenameOutline) {
                            if (selItems.size == 1) showRename = selItems[0] else showBatch = selItems
                        },
                        ActionSpec("收藏", Icons.Filled.Bookmark) {
                            selItems.forEach { Prefs.toggleFav(it.path) }
                            AppState.markDataChanged()
                            AppState.countsDirty = true
                            toast = "收藏状态已更新"
                            selected = emptySet()
                            selMode = false
                        },
                        ActionSpec(
                            if (selItems.size == 1 && isArchiveFile(selItems[0])) "查看 / 解压 / 压缩" else "压缩",
                            Icons.Filled.FolderZip
                        ) {
                            if (selItems.size == 1 && isArchiveFile(selItems[0])) archiveChoice = selItems[0]
                            else compressItems = selItems
                        },
                        ActionSpec("加密文件", Icons.Filled.Lock) { encryptItems = selItems },
                        ActionSpec("详情", Icons.Filled.Info) {
                            if (selItems.size == 1) showInfo = selItems[0] else toast = "只能看单个文件详情"
                        }
                    )
                )
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                query.isBlank() -> EmptyView("输入文件名、今天、昨天或日期开始搜索")
                isPathQuery && pathItems.isEmpty() -> EmptyView(pathNote.ifEmpty { "这个文件夹是空的，里面没有文件" })
                pathItems.isNotEmpty() && pathShown.isEmpty() -> EmptyView("这个分类下没有文件，换成「全部」看看")
                shown.isEmpty() && searched -> EmptyView("没有匹配的文件")
                else -> {
                    val searchKey = if (pathItems.isNotEmpty()) "gsearch:path:${query.trim()}" else "gsearch"
                    // 同一个搜索条件复用同一个滚动状态对象，点进文件返回位置不变
                    val searchList = remember(searchKey) { AppState.listStateOf(searchKey) }
                    LazyColumn(Modifier.fillMaxSize(), state = searchList) {
                    items(count = shown.size, key = { shown[it].key }) { idx ->
                        val item = shown[idx]
                        FileRow(
                            item = item,
                            selected = selected.contains(item.key),
                            selectionMode = selMode,
                            onClick = {
                                if (selMode) {
                                    toggleSel(selected, item.key) { selected = it }
                                    // 手动把最后一个勾去掉 → 自动回到普通态（点“全选/取消全选”清空则不算）
                                    if (selected.isEmpty()) selMode = false
                                } else openItem(ctx, nav, item, shown)
                            },
                            onLongClick = {
                                selMode = true
                                selected = selected + item.key
                            },
                            trailing = { Text(itemCat(item).title, color = TextDim, fontSize = 11.sp) }
                        )
                    }
                    }
                }
            }
        }
    }

    showRename?.let { item ->
        RenameDialog(initial = item.name, onDismiss = { showRename = null }, onConfirm = { nn ->
            showRename = null
            val err = FileOps.rename(item, nn)
            toast = err ?: "已重命名"
            selected = emptySet()
            selMode = false
            refreshResults()
        })
    }

    showBatch?.let { list ->
        BatchRenameDialog(
            items = list,
            onDismiss = { showBatch = null },
            onConfirm = { pairs ->
                showBatch = null
                var ok = 0
                pairs.forEach { (item, newName) -> if (FileOps.rename(item, newName) == null) ok++ }
                toast = "批量重命名完成：$ok/${pairs.size}"
                selected = emptySet()
                selMode = false
                refreshResults()
            }
        )
    }

    if (showCopy) {
        DestPickerDialog(
            title = "复制 ${selItems.size} 项到",
            startDir = rootPath,
            volumes = remember { try { repo.volumes() } catch (_: Throwable) { emptyList() } },
            onDismiss = { showCopy = false },
            onPick = { dest ->
                showCopy = false
                val list = selItems
                runOp("正在复制") { p ->
                    withContext(Dispatchers.IO) {
                        val ok = FileOps.copy(list, File(dest)) { d, t, n -> p(if (t > 0) d.toFloat() / t else 0f, n) }
                        "已复制 $ok 项" + (FileOps.lastOpError?.let { "（$it）" } ?: "")
                    }
                }
            }
        )
    }

    if (showMove) {
        DestPickerDialog(
            title = "移动 ${selItems.size} 项到",
            startDir = rootPath,
            volumes = remember { try { repo.volumes() } catch (_: Throwable) { emptyList() } },
            onDismiss = { showMove = false },
            onPick = { dest ->
                showMove = false
                val list = selItems
                runOp("正在移动") { p ->
                    withContext(Dispatchers.IO) {
                        val ok = FileOps.move(list, File(dest)) { d, t, n -> p(if (t > 0) d.toFloat() / t else 0f, n) }
                        "已移动 $ok 项" + (FileOps.lastOpError?.let { "（$it）" } ?: "")
                    }
                }
            }
        )
    }

    if (showDelete) {
        ConfirmDialog(
            title = "移入回收站",
            text = "选中的 ${selItems.size} 项会移到回收站，可在回收站还原。",
            confirmText = "移入回收站",
            danger = true,
            onDismiss = { showDelete = false },
            onConfirm = {
                showDelete = false
                val list = selItems
                runOp("正在移入回收站") {
                    withContext(Dispatchers.IO) { "已移入回收站：${FileOps.deleteToTrash(ctx, list)} 项" }
                }
            }
        )
    }

    compressItems?.let { list ->
        CompressDialog(
            items = list,
            startDir = rootPath,
            onDismiss = { compressItems = null },
            onFinished = { msg, path ->
                compressItems = null
                selected = emptySet()
                selMode = false
                refreshResults()
                archiveDone = msg to path
            }
        )
    }

    archiveDone?.let { (msg, path) ->
        ArchiveDoneDialog(
            msg = msg,
            path = path,
            onView = {
                archiveDone = null
                nav.push(Screen.ArchiveView(path))
            },
            onDismiss = { archiveDone = null }
        )
    }

    encryptDone?.let { (msg, dir) ->
        EncryptDoneDialog(
            msg = msg,
            dir = dir,
            onView = {
                encryptDone = null
                nav.push(Screen.Browse(dir))
            },
            onDismiss = { encryptDone = null }
        )
    }

    encryptItems?.let { list ->
        EncryptFilesDialog(
            items = list,
            onDismiss = { encryptItems = null },
            onFinished = { msg, dir ->
                encryptItems = null
                selected = emptySet()
                selMode = false
                refreshResults()
                encryptDone = msg to dir
            }
        )
    }

    archiveChoice?.let { item ->
        AlertDialog(
            onDismissRequest = { archiveChoice = null },
            shape = RoundedCornerShape(22.dp),
            title = { Text(item.name, fontSize = 15.sp, maxLines = 2) },
            text = { Text("这个压缩包要做什么？", fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = {
                    archiveChoice = null
                    nav.push(Screen.ArchiveView(item.path))
                }) { Text("查看 / 解压内容") }
            },
            dismissButton = {
                TextButton(onClick = {
                    archiveChoice = null
                    compressItems = listOf(item)
                }) { Text("压缩成新包") }
            }
        )
    }

    showInfo?.let { item ->
        InfoDialog(
            title = item.name,
            rows = listOf(
                "名称" to item.name,
                "大小" to if (isFolder(item)) "文件夹（不统计总大小）" else item.size.toSizeText(),
                "路径" to item.path,
                "类型" to if (isFolder(item)) "文件夹" else TypeDetect.labelOf(item.name, item.mime, if (item.path.isNotEmpty()) File(item.path) else null),
                "分类" to if (isFolder(item)) "文件夹" else TypeDetect.catOfFile(java.io.File(item.path), item.mime).title
            ),
            onCopy = { clipboard.setText(AnnotatedString(it)); toast = "已复制" },
            onDismiss = { showInfo = null },
            folderToMeasure = if (isFolder(item)) File(item.path) else null
        )
    }

    prog?.let { ProgressDialog(it.title, it.progress, it.msg) }
    toast?.let { t ->
        AlertDialog(
            onDismissRequest = { toast = null }, title = { Text("提示") }, text = { Text(t) },
            confirmButton = { TextButton(onClick = { toast = null }) { Text("知道了") } }
        )
    }
}

/** 进程被杀后重建图片列表：分类进的=全机图片，文件夹进的=该文件夹；并定位到最后看的那一张 */
private fun restoreImageGroup(ctx: android.content.Context, only: String, scope: String): Pair<List<String>, Int> {
    val f = File(only)
    val sibs = try {
        val cat = TypeDetect.catOf(f.name, TypeDetect.mimeOf(f.name))
        f.parentFile?.listFiles()?.filter { it.isFile && TypeDetect.catOf(it.name, TypeDetect.mimeOf(it.name)) == cat }
            ?.sortedBy { it.name.lowercase() }?.map { it.absolutePath } ?: emptyList()
    } catch (_: Throwable) {
        emptyList<String>()
    }
    var list = sibs
    if (scope == "cat") {
        val all = try {
            com.luogen.filehub.data.FileRepo(ctx).images().map { it.path }.filter { File(it).exists() }
        } catch (_: Throwable) {
            emptyList<String>()
        }
        if (all.size > 1) list = all
    }
    if (list.isEmpty()) list = listOf(only)
    val want = Prefs.lastViewer("image")
    val idx = (if (want != null) list.indexOf(want) else -1).let { if (it >= 0) it else list.indexOf(only) }.coerceAtLeast(0)
    return list to idx
}

private fun appVersion(ctx: android.content.Context): String = try {
    val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
    val code = if (android.os.Build.VERSION.SDK_INT >= 28) {
        pi.longVersionCode
    } else {
        @Suppress("DEPRECATION")
        pi.versionCode.toLong()
    }
    "v" + (pi.versionName ?: "?") + " (" + code + ")"
} catch (_: Throwable) {
    "未知"
}

/** Android 9 以下没有 AnimatedImageDrawable，用 Movie 逐帧画 GIF */
private class MovieDrawable(private val file: File) : android.graphics.drawable.Drawable() {
    // 超大 GIF 解码失败/内存不够时直接当成静态图，别把进程带走
    private val movie: android.graphics.Movie? = try {
        android.graphics.Movie.decodeFile(file.absolutePath)
    } catch (o: OutOfMemoryError) {
        null
    } catch (_: Throwable) {
        null
    }
    private val started = android.os.SystemClock.uptimeMillis()
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            if (!isVisible) return          // 页面关掉/图被换掉后必须停，否则一直每 40ms 唤醒 CPU
            invalidateSelf()
            handler.postDelayed(this, 40)
        }
        // 用可辨识的 tag，方便 setVisible(false) 时一次性摘掉所有排队帧
    }

    override fun setVisible(visible: Boolean, restart: Boolean): Boolean {
        val changed = super.setVisible(visible, restart)
        handler.removeCallbacksAndMessages(null)
        if (visible && movie != null) handler.post(ticker)
        return changed
    }

    override fun draw(canvas: android.graphics.Canvas) {
        val m = movie ?: return
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w <= 0 || h <= 0) return
        val scale = minOf(w / m.width(), h / m.height())
        val dw = m.width() * scale
        val dh = m.height() * scale
        val left = bounds.left + ((w - dw) / 2).toInt()
        val top = bounds.top + ((h - dh) / 2).toInt()
        val t = ((android.os.SystemClock.uptimeMillis() - started) % (m.duration().coerceAtLeast(1) * 1L)).toInt()
        canvas.save()
        canvas.translate(left.toFloat(), top.toFloat())
        canvas.scale(scale, scale)
        m.setTime(t)
        m.draw(canvas, 0f, 0f)
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}
