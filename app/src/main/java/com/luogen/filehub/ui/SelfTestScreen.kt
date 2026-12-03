package com.luogen.filehub.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.SelfTestService
import com.luogen.filehub.data.SelfTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * 格式自检：程序自己造样本，逐条跑真实解析。
 * 真正的解析跑在独立进程里（SelfTestService），就算某个格式把进程崩了，
 * 这里也只是停下来告诉你"崩在哪一条"，不会把整个 App 带走。
 */
@Composable
fun SelfTestScreen(nav: NavStack) {
    val ctx = LocalContext.current
    val items = remember { mutableStateListOf<SelfTest.Item>() }
    var running by remember { mutableStateOf(false) }
    var current by remember { mutableStateOf("准备中…") }
    var crashNote by remember { mutableStateOf<String?>(null) }
    var runId by remember { mutableStateOf(0) }

    LaunchedEffect(runId) {
        items.clear()
        crashNote = null
        running = true
        current = "正在启动自检进程…"
        val out = SelfTestService.resultFile(ctx)
        try { out.writeText("") } catch (_: Throwable) {}
        SelfTestService.start(ctx)

        var done = false
        var lastLen = -1L
        var idleMs = 0L
        while (!done) {
            delay(350)
            val txt = withContext(Dispatchers.IO) {
                try { if (out.exists()) out.readText() else "" } catch (_: Throwable) { "" }
            }
            if (txt.length.toLong() != lastLen) {
                lastLen = txt.length.toLong()
                idleMs = 0
            } else {
                idleMs += 350
            }
            if (txt.isEmpty()) {
                // 进程还没写出第一行：给它 6 秒
                if (idleMs > 6000) {
                    crashNote = "自检进程没能启动（可能被系统限制了后台服务）"
                    done = true
                }
                continue
            }
            val parsed = ArrayList<SelfTest.Item>()
            var step = ""
            var finished = false
            var errorLine: String? = null
            txt.lineSequence().forEach { line ->
                when {
                    line.startsWith("@step\t") -> step = line.removePrefix("@step\t")
                    line == "@done" -> finished = true
                    line.startsWith("@error\t") -> errorLine = line.removePrefix("@error\t")
                    line.startsWith("@") -> {}
                    line.isNotBlank() -> {
                        val parts = line.split('\t')
                        if (parts.size >= 2) {
                            val ok = when (parts[1]) { "true" -> true; "false" -> false; else -> null }
                            parsed.add(SelfTest.Item(parts[0], ok, parts.getOrElse(2) { "" }))
                        }
                    }
                }
            }
            items.clear()
            items.addAll(parsed)
            if (step.isNotEmpty()) current = step
            if (finished) {
                running = false
                done = true
                if (errorLine != null && items.isEmpty()) crashNote = "自检进程报错：$errorLine"
            } else if (idleMs > 9000) {
                // 进程已经不写东西了，多半是被某个格式崩掉了
                running = false
                done = true
                crashNote = "自检进程崩在「${step.ifEmpty { "未知步骤" }}」这一条（原生崩溃，App 本身没受影响）。跳过它，其他 ${items.count { it.ok == true }} 条正常。"
            }
        }
    }

    BackHandler { nav.pop() }

    Column(Modifier.fillMaxSize().background(Color(0xFF0F1116))) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { nav.pop() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color(0xFFE6E8EE))
            }
            Column(Modifier.weight(1f)) {
                Text("格式自检", color = Color(0xFFE6E8EE), fontSize = 16.sp)
                Text(
                    if (running) "正在跑：$current"
                    else {
                        val ok = items.count { it.ok == true }
                        "通过 $ok / ${items.size}" + if (ok < items.size) " · 失败 ${items.size - ok}" else " · 全部正常"
                    },
                    color = Color(0xFF8C93A8), fontSize = 11.sp, maxLines = 2
                )
            }
            TextButton(onClick = { if (!running) runId++ }) {
                Text(if (running) "跑着呢" else "重跑", color = if (running) Color(0xFF5A6072) else Color(0xFF7FB2FF), fontSize = 12.sp)
            }
        }
        crashNote?.let { note ->
            Text(
                note,
                color = Color(0xFFFFB4A9), fontSize = 11.5.sp, lineHeight = 16.sp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)
                    .background(Color(0xFF2A1B1D), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            )
        }
        Box(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                items(items) { it2 ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 5.dp)
                            .background(Color(0xFF1A1F2B), RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            when (it2.ok) {
                                true -> "✔"
                                false -> "✖"
                                null -> "…"
                            },
                            color = when (it2.ok) {
                                true -> Color(0xFF7FE3A0)
                                false -> Color(0xFFFF8A80)
                                null -> Color(0xFF8C93A8)
                            },
                            fontSize = 14.sp,
                            modifier = Modifier.width(24.dp)
                        )
                        Column(Modifier.weight(1f)) {
                            Text(it2.name, color = Color(0xFFE6E8EE), fontSize = 13.5.sp)
                            if (it2.detail.isNotBlank()) {
                                Text(
                                    it2.detail,
                                    color = if (it2.ok == true) Color(0xFF8C93A8) else Color(0xFFFFB4A9),
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp
                                )
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
            if (running) {
                Box(Modifier.fillMaxSize().background(Color(0xAA0F1116)), contentAlignment = Alignment.Center) {
                    Text("正在逐个跑解析：$current", color = Color(0xFFB8BECC), fontSize = 13.sp)
                }
            }
        }
    }
}
