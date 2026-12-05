package com.luogen.filehub.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.luogen.filehub.data.GameRom
import com.luogen.filehub.data.RetroCore
import com.luogen.filehub.data.RetroCores
import com.luogen.filehub.data.RetroPlayer
import com.luogen.filehub.data.RetroSession

@Composable
fun RetroScreen(path: String, onExit: () -> Unit) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val core: RetroCore? = remember(path) {
        val f = java.io.File(path)
        val sys = GameRom.sysOf(path)
        RetroCores.coreForDisc(f) ?: sys?.let {
            RetroCores.coreForSystem(it.short, path.substringAfterLast('.', "").lowercase())
        }
    }
    val session = remember(path) { core?.let { RetroSession(ctx, path, it) } }
    val rects = remember { mutableStateMapOf<Int, Rect>() }

    var error by remember { mutableStateOf<String?>(null) }
    var ff by remember { mutableStateOf(false) }
    var scan by remember { mutableStateOf(false) }
    var slot by remember { mutableStateOf(1) }
    var surfaceReady by remember { mutableStateOf(false) }
    var started by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf<String?>(null) }
    // 第一帧出来就收掉“正在启动内核…”的提示（原来它进去就等于永远显示）
    var booted by remember { mutableStateOf(false) }

    fun tip(m: String) = Toast.makeText(ctx, m, Toast.LENGTH_SHORT).show()

    // 等 Surface 与 GL 上下文就绪再加载内核：GPU 内核在 load_game 里就要用 GL
    LaunchedEffect(surfaceReady) {
        if (surfaceReady && !started && session != null) {
            started = true
            com.luogen.filehub.data.EmuLog.log(ctx, "surface ready, starting ${core?.id}")
            val ok = runCatching { session.start() }.getOrElse {
                com.luogen.filehub.data.EmuLog.log(ctx, "exception in start: ${it.javaClass.simpleName}: ${it.message}")
                error = "启动失败：" + (it.message ?: it.javaClass.simpleName)
                false
            }
            if (!ok && error == null) error = session.error
        }
    }

    DisposableEffect(path) {
        onDispose {
            started = false
            session?.stop()
        }
    }

    DisposableEffect(Unit) {
        val act = view.context as? Activity
        act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        act?.window?.let { w ->
            WindowCompat.setDecorFitsSystemWindows(w, false)
            WindowInsetsControllerCompat(w, view).apply {
                hide(WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
        onDispose {
            act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            act?.window?.let { w ->
                WindowInsetsControllerCompat(w, view).show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // 3 秒还没出画面就把内核诊断摊在屏幕上，黑屏不用猜
    LaunchedEffect(started) {
        if (!started) return@LaunchedEffect
        // 每 400ms 看一次，出帧就收提示；10 秒还没帧就把诊断摊出来
        var waited = 0
        while (waited < 10000) {
            kotlinx.coroutines.delay(400)
            waited += 400
            if (error != null) return@LaunchedEffect
            val d = runCatching { RetroPlayer.diag() }.getOrNull() ?: continue
            val frames = Regex("frames=(\\d+)").find(d)?.groupValues?.get(1)?.toLongOrNull() ?: -1
            if (frames > 0) {
                booted = true
                hint = null
                com.luogen.filehub.data.EmuLog.log(ctx, "diag $d")
                return@LaunchedEffect
            }
        }
        val dd = runCatching { RetroPlayer.diag() }.getOrNull()
        com.luogen.filehub.data.EmuLog.log(ctx, "diag(no frames) $dd")
        hint = "内核没出画面 · $dd"
    }

    BackHandler { onExit() }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { c ->
                SurfaceView(c).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(h: SurfaceHolder) {
                            com.luogen.filehub.data.EmuLog.log(c, "surfaceCreated ${h.surfaceFrame.width()}x${h.surfaceFrame.height()}")
                            RetroPlayer.setSurface(h.surface)
                            surfaceReady = true
                        }

                        override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, ht: Int) {
                            com.luogen.filehub.data.EmuLog.log(c, "surfaceChanged ${w}x${ht} fmt=${format}")
                            RetroPlayer.setSurface(h.surface)
                        }

                        override fun surfaceDestroyed(h: SurfaceHolder) {
                            RetroPlayer.setSurface(null)
                            surfaceReady = false
                        }
                    })
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        if (started && !booted && error == null && hint == null) {
            Text(
                "正在启动内核…（大镜像要十几秒）",
                color = Color(0x99FFFFFF), fontSize = 12.sp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 120.dp)
            )
        }

        hint?.let { t ->
            Text(
                t, color = Color(0xCCFFB86B), fontSize = 10.sp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp)
            )
        }

        // 全屏多点触控层：按键矩形来自真实布局，支持多指同按、手指滑动换键
        Box(
            Modifier.fillMaxSize().pointerInput(Unit) {
                awaitPointerEventScope {
                    val owned = HashMap<Long, Int>()
                    while (true) {
                        val e = awaitPointerEvent()
                        for (ch in e.changes) {
                            val pid = ch.id.value
                            if (!ch.pressed) {
                                owned.remove(pid)?.let { RetroPlayer.setButton(it, false) }
                                continue
                            }
                            var hit: Int? = null
                            for ((id, r) in rects) {
                                if (r.contains(ch.position)) {
                                    hit = id
                                    break
                                }
                            }
                            val prev = owned[pid]
                            if (prev != hit) {
                                if (prev != null) RetroPlayer.setButton(prev, false)
                                if (hit != null) {
                                    RetroPlayer.setButton(hit, true)
                                    owned[pid] = hit
                                } else {
                                    owned.remove(pid)
                                }
                            }
                        }
                        val alive = e.changes.map { it.id.value }.toSet()
                        val iter = owned.keys.iterator()
                        while (iter.hasNext()) {
                            val k = iter.next()
                            if (k !in alive) {
                                owned[k]?.let { b -> RetroPlayer.setButton(b, false) }
                                iter.remove()
                            }
                        }
                    }
                }
            }
        )

        if (error != null || core == null) {
            Column(
                Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center
            ) {
                Text(
                    core?.let { "内置内核：${it.label}（${it.engine}）" } ?: "这个文件没有匹配的内置内核",
                    color = Color(0xFFFFC857), fontSize = 16.sp, fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    error ?: "可以回到 ROM 页，用手机上已装的模拟器打开。",
                    color = Color(0xFFCCCCCC), fontSize = 13.sp
                )
                Spacer(Modifier.height(16.dp))
                ToolKey("返回", 90.dp, 38.dp) { onExit() }
            }
        }

        if (error == null && core != null) {
            Box(Modifier.fillMaxSize().padding(start = 14.dp, bottom = 10.dp), contentAlignment = Alignment.BottomStart) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    PadKey("▲", 4, 46.dp, rects)
                    Row {
                        PadKey("◀", 6, 46.dp, rects)
                        Spacer(Modifier.width(46.dp))
                        PadKey("▶", 7, 46.dp, rects)
                    }
                    PadKey("▼", 5, 46.dp, rects)
                }
            }

            Box(Modifier.fillMaxSize().padding(end = 16.dp, bottom = 10.dp), contentAlignment = Alignment.BottomEnd) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    PadKey("Y", 1, 44.dp, rects)
                    Row {
                        PadKey("X", 9, 44.dp, rects)
                        Spacer(Modifier.width(44.dp))
                        PadKey("A", 8, 44.dp, rects)
                    }
                    PadKey("B", 0, 44.dp, rects)
                }
            }

            Box(Modifier.fillMaxSize().padding(top = 44.dp, start = 12.dp), contentAlignment = Alignment.TopStart) {
                PadKey("L", 10, 60.dp, rects, round = false)
            }
            Box(Modifier.fillMaxSize().padding(top = 44.dp, end = 12.dp), contentAlignment = Alignment.TopEnd) {
                PadKey("R", 11, 60.dp, rects, round = false)
            }

            Box(Modifier.fillMaxSize().padding(bottom = 12.dp), contentAlignment = Alignment.BottomCenter) {
                Row {
                    PadKey("SELECT", 2, 62.dp, rects, round = false)
                    Spacer(Modifier.width(10.dp))
                    PadKey("START", 3, 62.dp, rects, round = false)
                }
            }
        }

        // 工具条最后画，优先接收点击
        Row(
            Modifier.fillMaxSize().padding(start = 10.dp, top = 8.dp, end = 10.dp),
            verticalAlignment = Alignment.Top
        ) {
            ToolKey("返回", 52.dp, 30.dp) { onExit() }
            Spacer(Modifier.width(6.dp))
            ToolKey("槽 $slot", 50.dp, 30.dp) { slot = if (slot >= 5) 1 else slot + 1 }
            Spacer(Modifier.width(6.dp))
            ToolKey("存档", 50.dp, 30.dp) { session?.let { tip(it.save(slot)) } }
            Spacer(Modifier.width(6.dp))
            ToolKey("读档", 50.dp, 30.dp) { session?.let { tip(it.load(slot)) } }
            Spacer(Modifier.width(6.dp))
            ToolKey(if (ff) "快进×4·开" else "快进", 68.dp, 30.dp) {
                ff = !ff
                RetroPlayer.setFastForward(ff)
                tip(if (ff) "快进 ×4 已开" else "快进已关")
            }
            Spacer(Modifier.width(6.dp))
            ToolKey("重置", 50.dp, 30.dp) { RetroPlayer.reset() }
            Spacer(Modifier.width(6.dp))
            ToolKey(if (scan) "扫描线·开" else "扫描线", 72.dp, 30.dp) {
                scan = !scan
                RetroPlayer.setScanlines(scan)
                tip(if (scan) "扫描线已开" else "扫描线已关")
            }
            Spacer(Modifier.width(6.dp))
            ToolKey("退出", 50.dp, 30.dp) { onExit() }
            if (ff) {
                Spacer(Modifier.width(6.dp))
                Text("×4", color = Color(0xFFFFD479), fontSize = 12.sp, modifier = Modifier.padding(top = 9.dp))
            }
            Spacer(Modifier.width(8.dp))
            Text(
                core?.label ?: "",
                color = Color(0xCCFFFFFF), fontSize = 11.sp, modifier = Modifier.padding(top = 9.dp)
            )
        }
    }
}

@Composable
private fun ToolKey(label: String, w: Dp, h: Dp, onClick: () -> Unit) {
    Box(
        Modifier
            .width(w)
            .height(h)
            .clip(RoundedCornerShape(7.dp))
            .background(Color(0x55202020))
            .pointerInput(label) {
                detectTapGestures(onPress = {
                    onClick()
                    try { tryAwaitRelease() } catch (_: Throwable) { }
                })
            },
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = Color(0xDDEBEBEB), fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

/** 只负责画和上报位置，按下/抬起统一由全屏触控层处理 */
@Composable
private fun PadKey(
    label: String,
    id: Int,
    size: Dp,
    rects: MutableMap<Int, Rect>,
    round: Boolean = true
) {
    Box(
        Modifier
            .size(size)
            .onGloballyPositioned { c -> rects[id] = c.boundsInRoot() }
            .clip(if (round) CircleShape else RoundedCornerShape(10.dp))
            .background(Color(0x38FFFFFF)),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = Color(0xF2FFFFFF), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}
