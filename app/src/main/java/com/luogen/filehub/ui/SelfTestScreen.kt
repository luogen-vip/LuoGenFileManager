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
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.SelfTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 格式自检：程序自己造样本，逐条跑真实解析，看看哪条链路真的通 */
@Composable
fun SelfTestScreen(nav: NavStack) {
    val ctx = LocalContext.current
    val items = remember { mutableStateListOf<SelfTest.Item>() }
    var running by remember { mutableStateOf(true) }
    var current by remember { mutableStateOf("准备中…") }

    LaunchedEffect(Unit) {
        val result = withContext(Dispatchers.IO) {
            SelfTest.run(ctx.applicationContext) { name ->
                current = name
            }
        }
        items.clear()
        items.addAll(result)
        running = false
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
                            Text(
                                it2.detail,
                                color = if (it2.ok == true) Color(0xFF8C93A8) else Color(0xFFFFB4A9),
                                fontSize = 11.sp,
                                lineHeight = 15.sp
                            )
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
