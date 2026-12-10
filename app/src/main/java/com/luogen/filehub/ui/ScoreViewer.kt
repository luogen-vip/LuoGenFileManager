package com.luogen.filehub.ui

import android.annotation.SuppressLint
import android.media.MediaPlayer
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.luogen.filehub.data.ScoreView
import com.luogen.filehub.data.SvgPreview
import java.io.File

/** 乐谱页：钢琴卷帘/小节列表 + MIDI 直接播放 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ScoreViewerScreen(nav: NavStack, path: String) {
    val f = remember(path) { File(path) }
    var url by remember(path) { mutableStateOf<String?>(null) }
    var error by remember(path) { mutableStateOf("") }
    var playing by remember(path) { mutableStateOf(false) }
    var player by remember(path) { mutableStateOf<MediaPlayer?>(null) }
    val ctx = androidx.compose.ui.platform.LocalContext.current

    LaunchedEffect(path) {
        try {
            val p = ScoreView.page(ctx, f)
            if (p == null) error = "这个乐谱解不开：文件可能是空的、被截断，或者用了当前还不认识的编码。"
            else url = "file://$p"
        } catch (e: Throwable) {
            error = "解析出错：${e.message}"
        }
    }

    DisposableEffect(path) {
        onDispose {
            try { player?.release() } catch (_: Throwable) {}
            player = null
        }
    }

    BackHandler { nav.pop() }

    Column(Modifier.fillMaxSize().background(Color(0xFF0F1116))) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { nav.pop() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color(0xFFE6E8EE))
            }
            Column(Modifier.weight(1f)) {
                Text(f.name, color = Color(0xFFE6E8EE), fontSize = 15.sp, maxLines = 1)
                Text(
                    "乐谱 · " + SvgPreview.sizeText(f.length()),
                    color = Color(0xFF8C93A8), fontSize = 11.sp
                )
            }
            if (ScoreView.canPlay(f.name)) {
                Text(
                    if (playing) "■ 停止" else "▶ 播放",
                    color = if (playing) Color(0xFFFFB4A9) else Color(0xFF8FC3FF),
                    fontSize = 13.sp,
                    modifier = Modifier
                        .padding(end = 14.dp)
                        .background(Color(0xFF1C2130), androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                        .clickable {
                            if (playing) {
                                try { player?.stop() } catch (_: Throwable) {}
                                try { player?.release() } catch (_: Throwable) {}
                                player = null
                                playing = false
                            } else {
                                try {
                                    val mp = MediaPlayer()
                                    mp.setDataSource(f.absolutePath)
                                    mp.setOnCompletionListener {
                                        playing = false
                                        try { it.release() } catch (_: Throwable) {}
                                        player = null
                                    }
                                    mp.prepare()
                                    mp.start()
                                    player = mp
                                    playing = true
                                } catch (e: Throwable) {
                                    playing = false
                                    android.widget.Toast.makeText(
                                        ctx,
                                        "这台设备的系统 MIDI 播放器打不开这个文件：${e.message}",
                                        android.widget.Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                )
            }
        }
        if (error.isNotBlank()) {
            Column(Modifier.padding(20.dp)) {
                Text("打不开这个乐谱", color = Color(0xFFFF8A80), fontSize = 16.sp)
                Spacer(Modifier.height(8.dp))
                Text(error, color = Color(0xFFB8BECC), fontSize = 13.sp)
            }
            return@Column
        }
        val u = url
        if (u == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("正在解析乐谱…", color = Color(0xFF6D7A8C), fontSize = 13.sp)
            }
        } else {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                onRelease = { wv -> try { wv.loadUrl("about:blank"); wv.destroy() } catch (_: Throwable) {} },
                factory = { c ->
                    WebView(c).apply {
                        setBackgroundColor(android.graphics.Color.rgb(15, 17, 22))
                        settings.javaScriptEnabled = false
                        settings.textZoom = 100
                        loadUrl(u)
                    }
                }
            )
        }
    }
}
