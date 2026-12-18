package com.luogen.filehub.ui

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.luogen.filehub.data.AudioHub
import com.luogen.filehub.data.FileOps
import com.luogen.filehub.data.Lyrics
import com.luogen.filehub.data.Prefs
import com.luogen.filehub.data.TypeDetect
import com.luogen.filehub.model.FileItem
import com.luogen.filehub.model.extOf
import com.luogen.filehub.model.nameNoExt
import com.luogen.filehub.model.toFullTime
import com.luogen.filehub.model.toSizeText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun VideoViewerScreen(nav: NavStack, paths: List<String>, start: Int, listScope: String = "dir") {
    val ctx = LocalContext.current
    SystemBars(dark = true)
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    if (paths.isEmpty()) return
    // 可观察列表：重命名后标题、详情立即更新
    // 恢复时先把整组列表算好再建播放器，序号和内容保证对得上
    val boot = remember {
        if (paths.size > 1) paths to start
        else restoreVideoGroup(ctx, paths.first(), listScope)
    }
    val pages = remember { mutableStateListOf<String>().apply { addAll(boot.first) } }
    var index by remember { mutableStateOf(boot.second.coerceIn(0, pages.size - 1)) }
    var chrome by remember { mutableStateOf(true) }
    var duration by remember { mutableStateOf(0L) }
    var position by remember { mutableStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var infoFor by remember { mutableStateOf<String?>(null) }
    var renameFor by remember { mutableStateOf<String?>(null) }
    var selectMode by remember { mutableStateOf(false) }
    var boxH by remember { mutableStateOf(0) }
    val bottomGuard = with(androidx.compose.ui.platform.LocalDensity.current) { 118.dp.toPx() }
    var scrubbing by remember { mutableStateOf(false) }
    var scrub by remember { mutableStateOf(0L) }
    val scope = rememberCoroutineScope()

    val player = remember {
        ExoPlayer.Builder(ctx).build().also { runCatching { it.setHandleAudioBecomingNoisy(true) } }
    }

    LaunchedEffect(Unit) { AudioHub.pauseForVideo() }

    DisposableEffect(Unit) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) {
                    duration = player.duration.coerceAtLeast(0)
                }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                playing = false
                duration = 0
                position = 0
                errorText = when (error.errorCode) {
                    androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                    androidx.media3.common.PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ->
                        "系统解码器不支持这个视频的编码，内置播放器放不了（可分享或用电脑转成 MP4）"
                    androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FAILED ->
                        "这个视频解码时报错（文件可能损坏或编码不完整）"
                    androidx.media3.common.PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
                        "文件不存在或已被移动"
                    androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
                    androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ->
                        "这个视频的封装/编码系统读不了（比如 Ogg Theora、RMVB 这类）"
                    else -> "这个视频播不了：${error.errorCodeName}"
                }
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            try { player.stop(); player.clearMediaItems() } catch (_: Throwable) {}
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                try { player.release() } catch (_: Throwable) {}
            }
        }
    }

    fun togglePlay() {
        if (errorText != null) return
        val p = player
        val ended = p.playbackState == Player.STATE_ENDED ||
            (p.duration > 0 && p.currentPosition >= p.duration - 80)
        if (ended) {
            p.seekTo(0)
            position = 0
            p.play()
        } else if (p.isPlaying) p.pause() else p.play()
    }

    fun load(i: Int) {
        if (i !in pages.indices) return
        index = i
        val path = pages[i]
        Prefs.setLastViewer("video", path)
        // 切到下一段时先把上一段的时长/进度/错误清干净：
        // 否则上一段是 00:00 的黑屏，下一段会先显示它的旧数字，看着像“整组都坏了”
        duration = 0
        position = 0
        playing = false
        scrubbing = false
        scrub = 0
        errorText = null
        try { player.stop(); player.clearMediaItems() } catch (_: Throwable) {}
        scope.launch {
            // 罗根视频容器本身不是 mp4：播放/探测前先在后台解出真实文件（解出来的副本会复用）
            val real = withContext(Dispatchers.IO) {
                try {
                    val f = File(path)
                    if (com.luogen.filehub.data.Lgx.isLgx(f))
                        com.luogen.filehub.data.Lgx.extract(ctx, f) ?: f
                    else f
                } catch (_: Throwable) { File(path) }
            }
            val reason = withContext(Dispatchers.IO) {
                try { com.luogen.filehub.data.VideoProbe.unsupportedReason(real) } catch (_: Throwable) { null }
            }
            // 探测期间用户可能已经滑到别的片子：以当前 index 为准，别把结果盖回去
            if (index != i || pages.getOrNull(index) != path) return@launch
            if (!real.isFile) {
                errorText = "罗根容器解包失败：文件可能已被截断，这一段播不了"
                return@launch
            }
            if (reason != null) {
                errorText = reason
                return@launch
            }
            player.setMediaItem(MediaItem.fromUri(Uri.fromFile(real)))
            player.prepare()
            player.playWhenReady = true
        }
    }

    LaunchedEffect(Unit) { load(index) }

    LaunchedEffect(playing) {
        while (playing) {
            position = player.currentPosition
            duration = player.duration.coerceAtLeast(0)
            delay(400)
        }
    }

    LaunchedEffect(selectMode) { if (selectMode) player.pause() }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        AndroidView(
            factory = { c ->
                PlayerView(c).apply {
                    useController = false
                    this.player = player
                }
            },
            modifier = Modifier.fillMaxSize(),
            update = { it.player = player }
        )

        // 透明手势层：专门接「轻点显示/隐藏按钮」和「左右滑切上一个/下一个」，
        // 播放器视图自己会吃掉触摸事件，隔一层才稳定
        Box(
            Modifier
                .fillMaxSize()
                .onSizeChanged { boxH = it.height }
                .pointerInput(index, pages.size) { detectTapGestures { chrome = !chrome } }
                .pointerInput(index, pages.size, boxH) {
                    var total = 0f
                    var allow = false
                    detectHorizontalDragGestures(
                        // 只有从画面中上部开始滑才切换视频；在进度条/按钮那一片不算
                        onDragStart = { off -> allow = boxH > 0 && off.y < boxH - bottomGuard },
                        onDragEnd = {
                            if (allow && abs(total) > 90f) {
                                if (total < 0) load(index + 1) else load(index - 1)
                            }
                            total = 0f
                            allow = false
                        },
                        onHorizontalDrag = { _, dragAmount -> if (allow) total += dragAmount }
                    )
                }
        )

        errorText?.let { msg ->
            Column(
                Modifier
                    .fillMaxSize()
                    .background(Color(0xE6000000))
                    .padding(horizontal = 28.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Filled.ErrorOutline, null, tint = Color(0xFF7EA6FF), modifier = Modifier.size(42.dp))
                Spacer(Modifier.height(14.dp))
                Text("这个视频放不了", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                Text(msg, color = Color(0xCCFFFFFF), fontSize = 13.sp, lineHeight = 20.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Spacer(Modifier.height(22.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { infoFor = pages[index] }) { Text("详情") }
                    OutlinedButton(onClick = { FileOps.openWith(ctx, pages[index]) }) { Text("用其它应用打开") }
                    if (index < pages.size - 1) {
                        Button(onClick = { load(index + 1) }) { Text("下一个") }
                    }
                }
                if (pages.size > 1) {
                    Spacer(Modifier.height(10.dp))
                    Text("左右滑仍可切到其它视频，这一段不会被影响", color = Color(0x66FFFFFF), fontSize = 11.sp)
                }
            }
        }

        if (chrome) {
            // 顶栏：文件名 / 序号 / 上一个下一个
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Color(0x99000000))
                    .padding(horizontal = 6.dp, vertical = 6.dp)
                    .align(Alignment.TopStart),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { nav.pop() }) { Icon(Icons.Filled.ArrowBack, null, tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text(com.luogen.filehub.data.Lgx.displayName(File(pages[index])), color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${index + 1} / ${pages.size}", color = Color(0xCCFFFFFF), fontSize = 11.sp)
                }
                IconButton(onClick = { load(index - 1) }, enabled = index > 0) {
                    Icon(Icons.Filled.SkipPrevious, null, tint = if (index > 0) Color.White else Color(0x55FFFFFF))
                }
                IconButton(onClick = { load(index + 1) }, enabled = index < pages.size - 1) {
                    Icon(Icons.Filled.SkipNext, null, tint = if (index < pages.size - 1) Color.White else Color(0x55FFFFFF))
                }
            }

            // 中间：后退 10 秒 / 播放暂停 / 前进 10 秒
            Row(
                Modifier.align(Alignment.Center),
                horizontalArrangement = Arrangement.spacedBy(22.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = {
                    if (duration <= 0) { toast = "视频还在准备，稍等一下再快退"; return@IconButton }
                    player.seekTo((player.currentPosition - 10000).coerceAtLeast(0)); position = player.currentPosition
                }) {
                    Icon(Icons.Filled.Replay10, null, tint = Color.White, modifier = Modifier.size(30.dp))
                }
                Box(
                    Modifier.size(56.dp).clip(CircleShape).background(Color(0x66000000)).clickable { togglePlay() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, null,
                        tint = Color.White, modifier = Modifier.size(34.dp)
                    )
                }
                IconButton(onClick = {
                    val dur = if (duration > 0) duration else player.duration
                    if (dur <= 0) { toast = "视频还在准备，稍等一下再快进"; return@IconButton }
                    player.seekTo((player.currentPosition + 10000).coerceAtMost(dur)); position = player.currentPosition
                }) {
                    Icon(Icons.Filled.Forward10, null, tint = Color.White, modifier = Modifier.size(30.dp))
                }
            }

            // 底部：进度条 + 时间 + 操作（紧凑一行，不再挡住进度条）
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Color(0xB3000000))
                    .align(Alignment.BottomCenter)
                    .padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 6.dp)
            ) {
                val dur = duration.coerceAtLeast(1L)
                Slider(
                    value = (if (scrubbing) scrub else position).coerceIn(0L, dur).toFloat(),
                    onValueChange = { v -> scrubbing = true; scrub = v.toLong() },
                    onValueChangeFinished = {
                        val target = scrub.coerceIn(0L, player.duration.coerceAtLeast(0L))
                        player.seekTo(target)
                        position = target
                        scrubbing = false
                    },
                    valueRange = 0f..dur.toFloat(),
                    modifier = Modifier.fillMaxWidth().height(24.dp)
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(fmtTime(position), color = Color(0xCCFFFFFF), fontSize = 10.sp)
                    Text(fmtTime(duration), color = Color(0xCCFFFFFF), fontSize = 10.sp)
                }

                val p = pages[index]
                val fi = FileItem(path = p, name = File(p).name, size = File(p).length(), mime = TypeDetect.mimeOf(p))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MiniAction("分享", Icons.Filled.Share) { FileOps.share(ctx, listOf(fi)) }
                    MiniAction(
                        if (Prefs.isFav(p)) "已收藏" else "收藏",
                        if (Prefs.isFav(p)) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder
                    ) {
                        toast = if (Prefs.toggleFav(p)) "已收藏" else "已取消收藏"
                        AppState.markDataChanged()
                        AppState.countsDirty = true
                    }
                    MiniAction("重命名", Icons.Filled.DriveFileRenameOutline) { renameFor = p }
                    MiniAction("删除", Icons.Filled.DeleteOutline) {
                        val gone = p
                        val n = FileOps.deleteToTrash(ctx, listOf(fi))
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
                                load(i.coerceIn(0, pages.size - 1))
                                toast = "已移入回收站，已播放下一个"
                            }
                        }
                    }
                    MiniAction("多选", Icons.Filled.Checklist) { selectMode = true }
                    MiniAction("详情", Icons.Filled.Info) { infoFor = p }
                }
            }
        }

        // 选择页盖在最上面，播放器保持挂载，返回时不会黑屏
        if (selectMode) {
            MediaSelectScreen(
                paths = pages.toList(),
                initial = pages.getOrNull(index.coerceIn(0, pages.size - 1)),
                onExit = { selectMode = false },
                onRemoved = { gone, msg ->
                    val keep = index.coerceIn(0, pages.size - 1)
                    val nowPos = pages.getOrNull(keep)
                    pages.removeAll { it in gone }
                    selectMode = false
                    if (pages.isEmpty()) nav.pop() else {
                        val nx = if (nowPos != null) pages.indexOf(nowPos) else -1
                        load(if (nx >= 0) nx else keep.coerceIn(0, pages.size - 1))
                        if (msg.isNotEmpty()) toast = msg
                    }
                }
            )
        }
    }

    infoFor?.let { p ->
        val f = File(p)
        InfoDialog(
            title = com.luogen.filehub.data.Lgx.displayName(f),
            rows = com.luogen.filehub.data.Lgx.provenanceRows(f) + listOf(
                "大小" to f.length().toSizeText(),
                "时长" to (if (player.duration > 0) fmtTime(player.duration) else "读不出来（可能是系统不支持的编码）"),
                "文件类型" to (if (com.luogen.filehub.data.Lgx.provenance(f) != null)
                    "容器内文件 · " + TypeDetect.labelOf(f.name) else TypeDetect.labelOf(f.name)),
                "修改时间" to f.lastModified().toFullTime(),
                (if (com.luogen.filehub.data.Lgx.provenance(f) != null) "预览缓存" else "完整路径") to p
            ),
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
                if (com.luogen.filehub.data.Lgx.provenance(File(p)) != null) {
                    val e2 = com.luogen.filehub.data.Lgx.renamePreview(File(p), newName)
                    com.luogen.filehub.ui.AppState.markDataChanged()
                    toast = e2 ?: "已重命名为「$newName」"
                } else {
                val err = FileOps.rename(
                    FileItem(path = p, name = File(p).name, size = File(p).length(), mime = TypeDetect.mimeOf(p)),
                    newName
                )
                if (err == null) {
                    val dir = File(p).parentFile
                    val target = dir?.let { File(it, newName.trim()) }
                    val np = if (target != null && target.exists()) target.absolutePath else p
                    val keep = try { player.currentPosition } catch (_: Throwable) { 0L }
                    if (index in pages.indices) pages[index] = np
                    try {
                        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(np))))
                        player.prepare()
                        player.seekTo(keep)
                        player.playWhenReady = true
                    } catch (_: Throwable) {
                    }
                    AppState.markDataChanged()
                    toast = "已重命名为「${File(np).name}」"
                } else {
                    toast = err
                }
                }
            }
        )
    }

    toast?.let {
        AlertDialog(
            onDismissRequest = { toast = null },
            shape = RoundedCornerShape(22.dp),
            title = { Text("提示") },
            text = { Text(it) },
            confirmButton = { TextButton(onClick = { toast = null }) { Text("知道了") } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioViewerScreen(nav: NavStack, paths: List<String>, start: Int, autoPlay: Boolean = true) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    if (paths.isEmpty()) return

    val initialCover = remember(paths, start) {
        paths.getOrNull(start.coerceIn(0, paths.size - 1))
            ?.let { AudioHub.peekCover(it, 400)?.asImageBitmap() }
    }
    var cover by remember { mutableStateOf<ImageBitmap?>(initialCover) }
    var swirl by remember { mutableStateOf(Prefs.swirl(paths[start.coerceIn(0, paths.size - 1)])) }
    var toast by remember { mutableStateOf<String?>(null) }
    var seekDrag by remember { mutableStateOf<Float?>(null) }
    var pendingSeek by remember { mutableStateOf<Long?>(null) }
    var queueOpen by remember { mutableStateOf(false) }
    var infoOpen by remember { mutableStateOf(false) }
    var showLyrics by remember { mutableStateOf(false) }
    var lyricDoc by remember { mutableStateOf<Lyrics.Doc?>(null) }
    var lyricTrack by remember { mutableStateOf("") }
    var lyricLoading by remember { mutableStateOf(false) }
    var lyricIdentity by remember { mutableStateOf("") }
    var lyricOffset by remember { mutableStateOf(0) }
    var lyricManual by remember { mutableStateOf(false) }

    val hub = AudioHub
    val startIdx = start.coerceIn(0, paths.size - 1)
    val target0 = paths[startIdx]
    // 点的这首歌和播放器里正在响的是不是同一首（容器与其解包副本算同一首）
    fun sameTrack(a: String?, b: String): Boolean {
        if (a == null) return false
        return try {
            com.luogen.filehub.data.Lgx.containerOf(a) == com.luogen.filehub.data.Lgx.containerOf(b)
        } catch (_: Throwable) { a == b }
    }
    // 刚点进来时，播放器里可能还是上一首：先用你点的那首顶上；
    // 一旦本页把队列交给播放器，就必须一直跟随播放器的 index。
    // 不能每次重组都拿「播放器当前是不是还等于最初点的那首」当开关：下一曲后它必然不相等，
    // 会被误判成“还没开始播放”，页面就卡在最初那首，导致歌名和封面不跟着下一曲走。
    var followHubQueue by remember(paths, start) {
        mutableStateOf(!autoPlay || sameTrack(hub.currentPath(), target0))
    }
    val queuePaths = if (followHubQueue) hub.playlist.ifEmpty { paths } else paths
    val index = if (followHubQueue) hub.index.coerceIn(0, queuePaths.lastIndex.coerceAtLeast(0)) else startIdx
    val currentPath = queuePaths.getOrNull(index) ?: target0
    val lyricNow = lyricDoc.takeIf { lyricTrack == currentPath }
    BackHandler(enabled = showLyrics) { showLyrics = false }
    // 切歌时先把上一首歌词清掉（lyricTrack 与 currentPath 不等时界面也不会拿旧歌词凑数），
    // 再按新路径重新找内嵌/同名/手动歌词。异步加载带路径校验，慢一点的下一首歌词不会串到新歌上。
    LaunchedEffect(currentPath) {
        val path = currentPath
        lyricTrack = path
        lyricDoc = null
        lyricLoading = true
        val id = try { AudioHub.coverIdentity(path) } catch (_: Throwable) { path }
        lyricIdentity = id
        lyricOffset = Lyrics.offset(ctx, id)
        lyricManual = Lyrics.manualFile(ctx, id).exists()
        val loaded = withContext(Dispatchers.IO) {
            try { Lyrics.forTrack(ctx, path) } catch (_: Throwable) { null }
        }
        if (lyricTrack == path) {
            lyricDoc = loaded
            lyricLoading = false
        }
    }
    // 首次进入：如果已经在播同一首就接着看，否则从当前这首开始播
    LaunchedEffect(Unit) {
        if (!autoPlay) {
            followHubQueue = true
            return@LaunchedEffect
        }
        val i = start.coerceIn(0, paths.size - 1)
        val target = paths[i]
        val cur = hub.currentPath()
        if (!sameTrack(cur, target)) {
            hub.play(paths, i, ctx)
        } else {
            // 同一首歌：之前只是暂停了（或后台被清理后停在 IDLE），点进来就该接着播，
            // 不能让用户再点一次播放键；已经在播就什么都不用做
            if (!hub.playing) hub.ensurePlaying(ctx)
        }
        // play() 已经把 playlist/index 同步换到点的那首；从这里开始一律跟随播放器，
        // 下一曲/上一曲/列表点歌时，标题和封面才会一起变。
        followHubQueue = true
    }
    LaunchedEffect(Unit) {
        while (true) {
            hub.tick()
            pendingSeek?.let { target ->
                if (kotlin.math.abs(hub.position - target) < 1200) pendingSeek = null
            }
            delay(250)
        }
    }

    val playing = hub.playing
    val position = hub.position
    val duration = hub.duration

    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            try {
                val dir = File(ctx.filesDir, "covers")
                dir.mkdirs()
                // 文件名跟“容器本体”走：解包缓存路径会变，按缓存路径存会下次就找不到
                val containerForCover = com.luogen.filehub.data.Lgx.containerOf(currentPath)
                val identity = AudioHub.coverIdentity(currentPath)
                val target = File(dir, "cover_" + AudioHub.coverFileTag(identity) + ".img")
                ctx.contentResolver.openInputStream(uri)?.use { ins ->
                    target.outputStream().use { fos -> ins.copyTo(fos) }
                }
                // 三个身份都写：当前（可能是解包副本）、稳定身份、容器本体。任何一个路径进来都能找到这张封面
                Prefs.setCover(currentPath, target.absolutePath)
                Prefs.setCover(identity, target.absolutePath)
                val container = com.luogen.filehub.data.Lgx.provenance(File(currentPath))?.optString("srcPath").orEmpty()
                if (container.isNotBlank()) Prefs.setCover(container, target.absolutePath)
                com.luogen.filehub.ui.Thumbs.forgetPath(currentPath)
                com.luogen.filehub.ui.Thumbs.forgetPath(identity)
                scope.launch { cover = Thumbs.load(ctx, target.absolutePath, false, 400) }
                hub.notifyCoverChanged()
                toast = "封面已更新（首页和通知栏同步生效）"
            } catch (_: Throwable) {
                toast = "设置封面失败"
            }
        }
    }

    val lyricPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val pathAtPick = currentPath
        val idAtPick = try { AudioHub.coverIdentity(pathAtPick) } catch (_: Throwable) { pathAtPick }
        scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                try {
                    ctx.contentResolver.openInputStream(uri)?.use { ins ->
                        val max = 2 * 1024 * 1024
                        val buf = ByteArray(max)
                        var got = 0
                        while (got < max) {
                            val r = ins.read(buf, got, max - got)
                            if (r <= 0) break
                            got += r
                        }
                        buf.copyOf(got)
                    } ?: ByteArray(0)
                } catch (_: Throwable) { ByteArray(0) }
            }
            if (bytes.isEmpty()) { toast = "这个歌词文件是空的"; return@launch }
            val charset = try { com.luogen.filehub.data.TextSniff.sniff(bytes).charset } catch (_: Throwable) { Charsets.UTF_8 }
            val text = try { String(bytes, charset) } catch (_: Throwable) { "" }
            val parsed = Lyrics.parse(text, "手动上传")
            if (parsed == null) {
                toast = "没认出歌词内容。支持 LRC、增强 LRC、SRT、ASS、VTT 和普通 TXT"
                return@launch
            }
            val saved = Lyrics.saveManual(ctx, idAtPick, text)
            if (saved == null) { toast = "歌词保存失败"; return@launch }
            if (pathAtPick == currentPath) {
                lyricTrack = pathAtPick
                lyricDoc = parsed
                lyricIdentity = idAtPick
                lyricManual = true
                showLyrics = true
                lyricLoading = false
                toast = "歌词已换上（${parsed.lines.size} 行）"
            } else {
                toast = "歌词已保存到刚才那首歌，切回去就能看到"
            }
        }
    }

    fun changeLyricOffset(delta: Int) {
        lyricOffset = (lyricOffset + delta).coerceIn(-120000, 120000)
        Lyrics.setOffset(ctx, lyricIdentity, lyricOffset)
    }

    fun reloadLyrics() {
        scope.launch {
            lyricLoading = true
            val path = currentPath
            val d = withContext(Dispatchers.IO) {
                try { Lyrics.forTrack(ctx, path) } catch (_: Throwable) { null }
            }
            if (path == currentPath) {
                lyricTrack = path
                lyricDoc = d
                lyricLoading = false
                lyricManual = Lyrics.manualFile(ctx, lyricIdentity).exists()
            }
        }
    }

    LaunchedEffect(currentPath, hub.coverTick) {
        swirl = Prefs.swirl(currentPath)
        // 同一首歌重新进入/返回时内存缓存直接出图；切到下一曲时先清掉上一曲的封面，
        // 不能把上一首的图继续挂在下一首上。没缓存时才解一次，解完立刻换。
        val cached = AudioHub.peekCover(currentPath, 400)?.asImageBitmap()
        cover = cached
        if (cached != null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            try { AudioHub.coverBitmap(ctx, currentPath, 400)?.asImageBitmap() } catch (_: Throwable) { null }
        }
        if (loaded != null) cover = loaded
    }

    // 自己累计角度：暂停停在原处，继续播放接着转，拖动进度条不会回零
    var rotation by remember { mutableStateOf(0f) }
    LaunchedEffect(swirl, playing) {
        while (swirl && playing) {
            kotlinx.coroutines.delay(50)
            rotation = (rotation + 1.5f) % 360f
        }
    }
    val angle = rotation

    Column(
        Modifier
            .fillMaxSize()
            .background(BgDeep)
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (showLyrics) showLyrics = false else nav.pop() }) {
                Icon(Icons.Filled.ArrowBack, null)
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { showLyrics = !showLyrics }) {
                Icon(
                    Icons.Filled.Subtitles, "歌词",
                    tint = if (showLyrics) BrandBlue else TextDim
                )
            }
            IconButton(onClick = { coverPicker.launch("image/*") }) {
                Icon(Icons.Filled.AddPhotoAlternate, null, tint = TextDim)
            }
            IconButton(onClick = { infoOpen = true }) {
                Icon(Icons.Filled.Info, "音频信息", tint = TextDim)
            }
            IconButton(onClick = {
                swirl = !swirl
                Prefs.setSwirl(currentPath, swirl)
            }) { Icon(Icons.Filled.RotateRight, null, tint = if (swirl) BrandBlue else TextDim) }
        }

        if (showLyrics) {
            Spacer(Modifier.height(6.dp))
            key(currentPath) {
                LyricsPanel(
                    doc = lyricNow,
                    loading = lyricLoading,
                    position = seekDrag?.let { (it * duration).toLong() } ?: pendingSeek ?: position,
                    duration = duration,
                    userOffset = lyricOffset,
                    hasManual = lyricManual,
                    // 高度和封面态“20+250+22+88+18”这块严格对齐：
                    // 切到歌词时进度条和上一曲/播放/下一曲不会往上跳。
                    modifier = Modifier.height(386.dp).fillMaxWidth(),
                    onSeek = { ms ->
                        hub.seekTo(ms.coerceIn(0L, duration.coerceAtLeast(0L)))
                        if (!hub.playing) hub.toggle()
                    },
                    onExit = { showLyrics = false },
                    onUpload = { lyricPicker.launch("*/*") },
                    onOffset = { delta -> changeLyricOffset(delta) },
                    onResetOffset = { lyricOffset = 0; Lyrics.setOffset(ctx, lyricIdentity, 0) },
                    onClearManual = {
                        scope.launch {
                            withContext(Dispatchers.IO) { Lyrics.clearManual(ctx, lyricIdentity) }
                            lyricManual = false
                            reloadLyrics()
                        }
                    }
                )
            }
            Spacer(Modifier.height(6.dp))
        } else {
            Spacer(Modifier.height(20.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .size(250.dp)
                        .clip(CircleShape)
                        .background(SurfaceDark2)
                        .rotate(angle)
                        .clickable {
                            // 不管有没有歌词都进歌词页：没有歌词就在页里显示“没找到 + 上传”，
                            // 而不是只弹一句提示、把用户挡在封面页。
                            showLyrics = true
                        },
                    contentAlignment = Alignment.Center
                ) {
                    val c = cover
                    if (c != null) {
                        Image(c, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    } else {
                        Icon(Icons.Filled.MusicNote, null, tint = BrandBlue, modifier = Modifier.size(64.dp))
                    }
                }
            }

            Spacer(Modifier.height(22.dp))
            // 标题区整体固定高度（歌名最多两行 + 信息行都算在里面）：
            // 不管歌名一行还是两行，这里占的高度完全一样，下面的进度条和按钮永远不动
            Box(Modifier.fillMaxWidth().height(88.dp), contentAlignment = Alignment.Center) {
                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        nameNoExt(com.luogen.filehub.data.Lgx.displayName(File(currentPath))),
                        fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        lineHeight = 24.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "${com.luogen.filehub.model.extOf(com.luogen.filehub.data.Lgx.displayName(File(currentPath))).uppercase()} · ${File(currentPath).length().toSizeText()} · ${index + 1}/${queuePaths.size}",
                        color = TextDim, fontSize = 12.sp, maxLines = 1,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
        }
        val shownPos = seekDrag?.let { (it * duration).toLong() } ?: pendingSeek ?: position
        val sliderValue = if (duration > 0) shownPos.toFloat() / duration else 0f
        Slider(
            value = sliderValue.coerceIn(0f, 1f),
            onValueChange = { seekDrag = it },
            onValueChangeFinished = {
                seekDrag?.let {
                    val target = (it * duration).toLong()
                    hub.seekTo(target)
                    pendingSeek = target   // 等播放器真的走到这里再交还进度，避免进度条来回跳
                }
                seekDrag = null
            },
            colors = SliderDefaults.colors(thumbColor = BrandBlue, activeTrackColor = BrandBlue)
        )
        Row(Modifier.fillMaxWidth()) {
            Text(fmtTime(seekDrag?.let { (it * duration).toLong() } ?: pendingSeek ?: position), color = TextDim, fontSize = 11.sp)
            Spacer(Modifier.weight(1f))
            Text(fmtTime(duration), color = TextDim, fontSize = 11.sp)
        }

        Spacer(Modifier.height(10.dp))
        // 五格等宽：循环、上一曲、播放、下一曲、列表，全部严格居中，左右对称
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.width(52.dp), contentAlignment = Alignment.Center) {
                IconButton(onClick = { hub.cycleRepeat() }) {
                    Icon(
                        when (hub.repeatMode) {
                            1 -> Icons.Filled.RepeatOne
                            2 -> Icons.Filled.Shuffle
                            else -> Icons.Filled.Repeat
                        },
                        "播放模式",
                        tint = if (hub.repeatMode != 0) BrandBlue else TextDim
                    )
                }
            }
            Box(Modifier.width(52.dp), contentAlignment = Alignment.Center) {
                IconButton(onClick = { hub.prev() }) {
                    Icon(Icons.Filled.SkipPrevious, "上一曲", tint = TextDim, modifier = Modifier.size(30.dp))
                }
            }
            Surface(
                onClick = { hub.toggle() },
                shape = RoundedCornerShape(18.dp),
                color = BrandBlue,
                modifier = Modifier.size(62.dp)
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, null,
                        tint = Color.White, modifier = Modifier.size(30.dp))
                }
            }
            Box(Modifier.width(52.dp), contentAlignment = Alignment.Center) {
                IconButton(onClick = { hub.next() }) {
                    Icon(Icons.Filled.SkipNext, "下一曲", tint = TextDim, modifier = Modifier.size(30.dp))
                }
            }
            Box(Modifier.width(52.dp), contentAlignment = Alignment.Center) {
                IconButton(onClick = { queueOpen = true }) {
                    Icon(Icons.Filled.PlaylistPlay, "播放列表", tint = BrandBlue, modifier = Modifier.size(26.dp))
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            when (hub.repeatMode) { 1 -> "单曲循环"; 2 -> "随机播放"; else -> "顺序播放" },
            color = TextDim, fontSize = 11.sp, modifier = Modifier.fillMaxWidth(),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        if (!showLyrics) Spacer(Modifier.weight(1f))
        Text(
            "返回、小窗、后台都会继续播放 · 通知栏可控制",
            color = Color(0x33FFFFFF), fontSize = 10.sp,
            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
    }

    if (infoOpen) {
        AudioInfoDialog(currentPath, onDismiss = { infoOpen = false })
    }

    if (queueOpen) {
        PlayQueueDialog(
            queue = queuePaths,
            current = hub.index,
            playing = hub.playing,
            pausedPath = hub.pausedAt,
            onPlay = { i ->
                queueOpen = false
                hub.playQueueAt(i, ctx)
            },
            onRestart = { queueOpen = false; hub.restart() },
            onRemove = { i ->
                hub.removeAt(i)
                if (hub.playlist.isEmpty()) {
                    queueOpen = false
                    nav.pop()
                }
            },
            onDismiss = { queueOpen = false }
        )
    }

    toast?.let {
        AlertDialog(
            onDismissRequest = { toast = null },
            title = { Text("提示") },
            text = { Text(it) },
            confirmButton = { TextButton(onClick = { toast = null }) { Text("知道了") } }
        )
    }
}

private fun shortSource(s: String): String = s
    .replace("音频内嵌歌词", "内嵌")
    .replace("手动上传", "手动")
    .replace("同名歌词 ", "同名 ")

/**
 * 歌词页：支持有时间戳的 LRC/增强 LRC/SRT/ASS/VTT（自动滚动、高亮、点句跳播），
 * 也支持没有时间戳的静态歌词（只展示、用户自己滑）。
 *
 * 注意：position 传进来的是“界面当前显示的位置”（拖动进度条时是拖动目标），
 * 所以拖进度条时歌词高亮也会跟着预览位置走，而不是停在旧播放点。
 */
@Composable
private fun LyricsPanel(
    doc: Lyrics.Doc?,
    loading: Boolean,
    position: Long,
    duration: Long,
    userOffset: Int,
    hasManual: Boolean,
    modifier: Modifier = Modifier,
    onSeek: (Long) -> Unit,
    onExit: () -> Unit,
    onUpload: () -> Unit,
    onOffset: (Int) -> Unit,
    onResetOffset: () -> Unit,
    onClearManual: () -> Unit
) {
    val lines = doc?.lines.orEmpty()
    val baseOffset: Long = ((doc?.offsetMs ?: 0) + userOffset).toLong()
    val timed = doc?.timed == true
    val active = if (timed) {
        lines.indices.lastOrNull { lines[it].timeMs >= 0 && lines[it].timeMs + baseOffset <= position } ?: -1
    } else -1
    val listState = rememberLazyListState()
    var userHoldUntil by remember(doc) { mutableStateOf(0L) }
    var manualFocus by remember(doc) { mutableStateOf<Int?>(null) }
    val latestActive by rememberUpdatedState(active)

    // 手动浏览歌词后，4 秒没有继续拖动就回到“当前句居中”的自动跟随。
    LaunchedEffect(manualFocus, userHoldUntil) {
        val mf = manualFocus ?: return@LaunchedEffect
        val wait = (userHoldUntil - System.currentTimeMillis()).coerceAtLeast(0L)
        delay(wait)
        if (manualFocus == mf && System.currentTimeMillis() >= userHoldUntil) manualFocus = null
    }

    Box(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF141B26), Color(0xFF0A0E14))))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onExit() }
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "歌词",
                        color = Color(0xFFF2F5FA), fontSize = 15.sp, fontWeight = FontWeight.Bold
                    )
                    Text(
                        when {
                            loading -> "正在找这首歌的歌词…"
                            doc == null -> "没有找到歌词"
                            doc.static -> "静态歌词 · ${shortSource(doc.source)}"
                            else -> "自动居中 · ${shortSource(doc.source)}"
                        },
                        color = Color(0xFF9AA6B8), fontSize = 10.5.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    if (doc == null) "上传歌词" else "换歌词",
                    fontSize = 12.sp, color = BrandBlue,
                    modifier = Modifier.clickable { onUpload() }.padding(horizontal = 8.dp, vertical = 8.dp)
                )
                Text(
                    "收起", fontSize = 12.sp, color = Color(0xFFB7C0CE),
                    modifier = Modifier.clickable { onExit() }.padding(horizontal = 8.dp, vertical = 8.dp)
                )
            }
            if (doc != null && doc.timed) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("偏移", fontSize = 10.5.sp, color = Color(0xFF9AA6B8))
                    Text(
                        "-0.5s", fontSize = 11.sp, color = BrandBlue,
                        maxLines = 1, softWrap = false,
                        modifier = Modifier.clickable { onOffset(-500) }.padding(horizontal = 5.dp, vertical = 4.dp)
                    )
                    Text(
                        String.format(java.util.Locale.US, "%+.1fs", userOffset / 1000f),
                        fontSize = 11.sp, color = Color(0xFFF2F5FA),
                        maxLines = 1, softWrap = false
                    )
                    Text(
                        "+0.5s", fontSize = 11.sp, color = BrandBlue,
                        maxLines = 1, softWrap = false,
                        modifier = Modifier.clickable { onOffset(500) }.padding(horizontal = 5.dp, vertical = 4.dp)
                    )
                    Text(
                        "归零", fontSize = 11.sp, color = Color(0xFF9AA6B8),
                        maxLines = 1, softWrap = false,
                        modifier = Modifier.clickable { onResetOffset() }.padding(horizontal = 5.dp, vertical = 4.dp)
                    )
                    if (hasManual) {
                        Text(
                            "恢复", fontSize = 11.sp, color = Color(0xFF9AA6B8),
                            maxLines = 1, softWrap = false,
                            modifier = Modifier.clickable { onClearManual() }.padding(horizontal = 5.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            when {
                loading -> {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = BrandBlue, modifier = Modifier.size(26.dp))
                        Text("正在读取…", color = Color(0xFF9AA6B8), fontSize = 12.sp, modifier = Modifier.padding(top = 54.dp))
                    }
                }
                doc == null || lines.isEmpty() -> {
                    Column(
                        Modifier.fillMaxWidth().weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Filled.MusicNote, null, tint = Color(0xFF8E99AB), modifier = Modifier.size(38.dp))
                        Spacer(Modifier.height(8.dp))
                        Text("这首歌没有找到歌词", color = Color(0xFFF2F5FA), fontSize = 15.sp)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "可以放同名 .lrc/.txt/.srt/.ass/.vtt 在歌曲旁边，或直接上传。",
                            color = Color(0xFF9AA6B8), fontSize = 11.sp, textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = onUpload,
                            colors = ButtonDefaults.buttonColors(containerColor = BrandBlue),
                            shape = RoundedCornerShape(12.dp)
                        ) { Text("上传歌词", fontSize = 13.sp) }
                    }
                }
                else -> if (timed) {
                    // 7 个固定槽位：当前句永远在第 4 格正中；开头/结尾/短歌词用空格补齐，
                    // 不再依赖 LazyColumn 的滚动位置，所以不会出现“蓝字永远在最底下”。
                    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                        val slotHeight = maxHeight / 7
                        val autoFocus = if (latestActive >= 0) latestActive else 0
                        val focusTarget = (manualFocus ?: autoFocus).coerceIn(0, lines.lastIndex)
                        val animatedFocus by animateFloatAsState(
                            targetValue = focusTarget.toFloat(),
                            animationSpec = tween(durationMillis = 220),
                            label = "lyricFocus"
                        )
                        val base = kotlin.math.floor(animatedFocus).toInt()
                        val frac = animatedFocus - base
                        Box(
                            Modifier
                                .fillMaxSize()
                                .clipToBounds()
                                .pointerInput(doc, lines.size, slotHeight) {
                                    var acc = 0f
                                    var baseFocus = 0
                                    detectVerticalDragGestures(
                                        onDragStart = {
                                            baseFocus = manualFocus ?: (latestActive.coerceAtLeast(0))
                                            acc = 0f
                                            userHoldUntil = System.currentTimeMillis() + 4000
                                        },
                                        onVerticalDrag = { change, dy ->
                                            change.consume()
                                            acc += dy
                                            val step = slotHeight.toPx().coerceAtLeast(1f)
                                            val n = (acc / step).toInt()
                                            if (n != 0) {
                                                acc -= n * step
                                                baseFocus = (baseFocus - n).coerceIn(0, lines.lastIndex)
                                                manualFocus = baseFocus
                                                userHoldUntil = System.currentTimeMillis() + 4000
                                            }
                                        },
                                        onDragEnd = { userHoldUntil = System.currentTimeMillis() + 4000 },
                                        onDragCancel = { userHoldUntil = System.currentTimeMillis() + 4000 }
                                    )
                                }
                        ) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .offset { IntOffset(0, -(frac * slotHeight.toPx()).roundToInt()) }
                            ) {
                                for (off in -3..4) {
                                    val idx = base + off
                                    if (idx in lines.indices) {
                                        val line = lines[idx]
                                        LyricLineView(
                                            line = line,
                                            isActive = idx == active,
                                            past = line.timeMs >= 0 && line.timeMs + baseOffset < position,
                                            timed = true,
                                            position = position,
                                            baseOffset = baseOffset,
                                            modifier = Modifier.height(slotHeight),
                                            onClick = {
                                                if (line.timeMs >= 0) {
                                                    manualFocus = idx
                                                    userHoldUntil = System.currentTimeMillis() + 4000
                                                    onSeek((line.timeMs + baseOffset).coerceIn(0L, duration.coerceAtLeast(0L)))
                                                }
                                            }
                                        )
                                    } else {
                                        Spacer(Modifier.height(slotHeight))
                                    }
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        Modifier.fillMaxWidth().weight(1f),
                        state = listState,
                        contentPadding = PaddingValues(top = 8.dp, bottom = 12.dp)
                    ) {
                        itemsIndexed(
                            items = lines,
                            key = { i, line -> "$i|${line.timeMs}|${line.text.hashCode()}" }
                        ) { i, line ->
                            LyricLineView(
                                line = line,
                                isActive = false,
                                past = false,
                                timed = false,
                                position = position,
                                baseOffset = baseOffset,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {}
                            )
                        }
                    }
                }
            }
            Text(
                if (timed) "点词跳播 · 上下滑浏览 · 松手 4 秒自动跟随"
                else "静态歌词 · 上下滑动浏览 · 点空白或按返回收起",
                color = Color(0x99AAB4C4), fontSize = 10.sp,
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp, top = 2.dp),
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun LyricLineView(
    line: Lyrics.Line,
    isActive: Boolean,
    past: Boolean,
    timed: Boolean,
    position: Long,
    baseOffset: Long,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val right = if (isActive) {
        Icon(
            Icons.Filled.PlayArrow, "从这句播放",
            tint = BrandBlue, modifier = Modifier.size(16.dp)
        )
    } else if (timed && line.timeMs >= 0) {
        Icon(
            Icons.Filled.PlayArrow, "从这句播放",
            tint = Color(0x225E6675), modifier = Modifier.size(16.dp)
        )
    } else null
    Row(
        modifier
            .fillMaxWidth()
            .background(
                if (isActive) Color(0x142F6BFF) else Color.Transparent,
                RoundedCornerShape(8.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.weight(1f)) {
            if (isActive && line.words.size >= 2) {
                Text(
                    buildAnnotatedString {
                        val pos = position - baseOffset
                        line.words.forEach { w ->
                            withStyle(
                                SpanStyle(
                                    color = if (w.timeMs <= pos) BrandBlue else Color(0xFFE4E9F2),
                                    fontWeight = if (w.timeMs <= pos) FontWeight.Bold else FontWeight.Normal
                                )
                            ) { append(w.text) }
                        }
                    },
                    fontSize = 16.sp, lineHeight = 18.sp, textAlign = TextAlign.Center,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                Text(
                    line.text,
                    color = when {
                        isActive -> BrandBlue
                        past -> Color(0xFF8E99AB)
                        timed -> Color(0xFFE4E9F2)
                        else -> Color(0xFFD7DEE9)
                    },
                    fontSize = if (isActive) 16.sp else 13.5.sp,
                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                    lineHeight = if (isActive) 18.sp else 17.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        if (right != null) {
            Box(Modifier.width(22.dp), contentAlignment = Alignment.Center) { right }
        }
    }
}

/** 音频信息单独看：标签、时长、码率、采样率、声道、大小、路径 */
@Composable
private fun AudioInfoDialog(path: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var rows by remember(path) { mutableStateOf<List<Pair<String, String>>?>(null) }

    LaunchedEffect(path) {
        rows = withContext(Dispatchers.IO) {
            val f = File(path)
            val out = ArrayList<Pair<String, String>>()
            val prov = com.luogen.filehub.data.Lgx.provenance(f)
            val innerName = prov?.optString("origName").orEmpty().ifBlank { f.name }
            val innerExt = extOf(innerName).uppercase()
            out.add("文件名" to com.luogen.filehub.data.Lgx.displayName(f))
            if (prov != null) {
                out.add("来源容器" to "罗根音频（LGX1）")
                out.add("原始文件" to innerName)
                prov.optString("sha256").takeIf { it.isNotBlank() }?.let { out.add("SHA-256" to it) }
            }
            val drm = if (prov == null) try { com.luogen.filehub.data.DrmAudio.probe(f.name, f) } catch (_: Throwable) { null } else null
            out.add("格式" to when {
                prov != null -> "$innerExt（容器内原始格式）"
                drm != null && drm.locked -> drm.display
                else -> innerExt
            })
            if (drm != null && drm.locked) out.add("说明" to drm.headline + " · " + drm.advice)
            out.add("大小" to f.length().toSizeText())
            out.add("位置" to (prov?.optString("srcPath")?.takeIf { it.isNotBlank() } ?: (f.parent ?: "")))
            val mmr = android.media.MediaMetadataRetriever()
            try {
                mmr.setDataSource(f.absolutePath)
                fun meta(k: Int): String = try { mmr.extractMetadata(k) ?: "" } catch (_: Throwable) { "" }
                meta(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION).toLongOrNull()?.let {
                    if (it > 0) out.add("时长" to fmtTime(it))
                }
                meta(android.media.MediaMetadataRetriever.METADATA_KEY_BITRATE).toLongOrNull()?.let {
                    if (it > 0) out.add("码率" to "${it / 1000} kbps")
                }
                meta(android.media.MediaMetadataRetriever.METADATA_KEY_SAMPLERATE).takeIf { it.isNotBlank() }
                    ?.let { out.add("采样率" to "$it Hz") }
                meta(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE).takeIf { it.isNotBlank() }
                    ?.let { out.add("标题" to it) }
                meta(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST).takeIf { it.isNotBlank() }
                    ?.let { out.add("艺术家" to it) }
                meta(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM).takeIf { it.isNotBlank() }
                    ?.let { out.add("专辑" to it) }
                meta(android.media.MediaMetadataRetriever.METADATA_KEY_YEAR).takeIf { it.isNotBlank() }
                    ?.let { out.add("年份" to it) }
            } catch (_: Throwable) {
            } finally {
                try { mmr.release() } catch (_: Throwable) {}
            }
            out
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("音频信息") },
        text = {
            val r = rows
            if (r == null) {
                Text("正在读取…", color = Color(0xFF6B7280), fontSize = 12.sp)
            } else {
                androidx.compose.foundation.layout.Column(
                    Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())
                ) {
                    r.forEach { (k, v) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            // 弹窗是浅底，值必须用深色，否则白字白底什么都看不见
                            Text(k, color = Color(0xFF6B7280), fontSize = 12.sp, modifier = Modifier.width(64.dp))
                            Text(v, color = Color(0xFF14171F), fontSize = 12.5.sp)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}

@Composable
private fun PlayQueueDialog(
    queue: List<String>,
    current: Int,
    playing: Boolean,
    pausedPath: String?,
    onPlay: (Int) -> Unit,
    onRestart: () -> Unit,
    onRemove: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    var picked by remember { mutableStateOf(-1) }
    LaunchedEffect(picked) {
        if (picked >= 0) {
            delay(140)
            onPlay(picked)
            picked = -1
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("播放列表 · ${queue.size} 首", fontSize = 16.sp) },
        text = {
            if (queue.isEmpty()) {
                Text("播放列表是空的", color = TextDim, fontSize = 13.sp)
            } else {
                val listState = androidx.compose.foundation.lazy.rememberLazyListState(
                    initialFirstVisibleItemIndex = current.coerceIn(0, (queue.size - 3).coerceAtLeast(0))
                )
                androidx.compose.foundation.lazy.LazyColumn(
                    Modifier.fillMaxWidth().heightIn(max = 420.dp),
                    state = listState
                ) {
                    items(count = queue.size, key = { i -> "$i|${queue[i]}" }) { i ->
                        val name = com.luogen.filehub.data.Lgx.displayName(File(queue[i]))
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                if (picked >= 0) return@clickable
                                // 点的是正在播的这一首：直接从头重播，不走“切换”流程
                                if (i == current) onRestart() else picked = i
                            }.padding(vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                if (i == current || i == picked) Icons.Filled.VolumeUp else Icons.Filled.MusicNote,
                                null,
                                tint = if (i == current || i == picked) BrandBlue else TextDim,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(name, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    color = if (i == current || i == picked) BrandBlue else Color.Unspecified)
                                Text(if (i == picked) "正在切换…"
                                    else if (i == current && playing) "正在播放"
                                    else if (queue[i] == pausedPath) "已暂停"
                                    else "第 ${i + 1} 首",
                                    fontSize = 10.sp, color = TextDim)
                            }
                            IconButton(onClick = { onRemove(i) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Filled.Close, "从列表移除", tint = TextDim, modifier = Modifier.size(16.dp))
                            }
                        }
                        HorizontalDivider(color = Color(0x14000000), thickness = 0.5.dp)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}

fun fmtTime(ms: Long): String {
    if (ms <= 0) return "00:00"
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
}

/**
 * 外部应用交给我们的视频：直接把原始 content:// 地址丢给播放器，
 * 不复制、不额外占空间，几百 MB 也是点开就播。想留下再看可以点「保存到下载」。
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun ExternalVideoScreen(nav: NavStack, uriString: String, name: String) {
    SystemBars(dark = true)
    val ctx = LocalContext.current
    val uri = remember(uriString) { Uri.parse(uriString) }
    var toast by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var chrome by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()

    val player = remember {
        ExoPlayer.Builder(ctx).build().also { runCatching { it.setHandleAudioBecomingNoisy(true) } }
    }

    DisposableEffect(Unit) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                toast = "这个视频播不了：${error.errorCodeName}"
            }
        }
        player.addListener(l)
        onDispose {
            player.removeListener(l)
            player.release()
        }
    }

    LaunchedEffect(uriString) {
        try {
            player.setMediaItem(MediaItem.fromUri(uri))
            player.prepare()
            player.playWhenReady = true
        } catch (t: Throwable) {
            toast = "这个视频打不开：${t.message ?: t.javaClass.simpleName}"
        }
    }

    fun saveToDownloads() {
        if (saving) return
        saving = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val dir = android.os.Environment.getExternalStoragePublicDirectory(
                        android.os.Environment.DIRECTORY_DOWNLOADS
                    )
                    dir.mkdirs()
                    val f = com.luogen.filehub.data.ExternalOpen.uniquePublic(dir, name)
                    val ins = ctx.contentResolver.openInputStream(uri) ?: return@withContext false
                    ins.use { i -> f.outputStream().use { o -> i.copyTo(o, 256 * 1024) } }
                    com.luogen.filehub.data.MediaWatcher.scheduleNotify()
                    true
                } catch (_: Throwable) { false }
            }
            saving = false
            toast = if (ok) "已保存到「下载」：$name" else "保存失败（可能没有存储权限）"
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { c -> PlayerView(c).apply { useController = true; this.player = player } },
            modifier = Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { chrome = !chrome } },
            update = { it.player = player }
        )
        if (chrome) {
            Row(
                Modifier.fillMaxWidth().background(Color(0x99000000))
                    .padding(horizontal = 6.dp, vertical = 8.dp).align(Alignment.TopStart),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { nav.pop() }) {
                    Icon(Icons.Filled.ArrowBack, null, tint = Color.White)
                }
                Column(Modifier.weight(1f)) {
                    Text(name, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("直接播放原文件 · 不复制", color = Color(0xFFAAAAAA), fontSize = 10.sp)
                }
                if (saving) {
                    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                    }
                } else {
                    IconButton(onClick = { saveToDownloads() }) {
                        Icon(Icons.Filled.Download, null, tint = Color.White)
                    }
                }
            }
        }
    }

    toast?.let {
        AlertDialog(
            onDismissRequest = { toast = null },
            title = { Text("提示") },
            text = { Text(it) },
            confirmButton = { TextButton(onClick = { toast = null }) { Text("知道了") } }
        )
    }
}

/** 视频页底部紧凑按钮：图标和文字同一行，整条高度低，不会盖住进度条 */
@Composable
internal fun MiniAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = Color(0xEEFFFFFF), modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, color = Color(0xEEFFFFFF), fontSize = 11.sp, maxLines = 1)
    }
}

/** 进程被杀后重建视频列表：分类进的=全机视频，文件夹进的=该文件夹；并定位到最后播放的那一个 */
private fun restoreVideoGroup(ctx: android.content.Context, only: String, scope: String): Pair<List<String>, Int> {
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
            com.luogen.filehub.data.FileRepo(ctx).videos().map { it.path }.filter { File(it).exists() }
        } catch (_: Throwable) {
            emptyList<String>()
        }
        if (all.size > 1) list = all
    }
    if (list.isEmpty()) list = listOf(only)
    val want = Prefs.lastViewer("video")
    val idx = (if (want != null) list.indexOf(want) else -1).let { if (it >= 0) it else list.indexOf(only) }.coerceAtLeast(0)
    return list to idx
}
