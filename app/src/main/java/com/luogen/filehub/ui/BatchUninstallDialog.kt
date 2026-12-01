package com.luogen.filehub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.UninstallCenter
import com.luogen.filehub.model.FileItem
import kotlinx.coroutines.delay

/**
 * 批量卸载确认页：
 * 勾了哪些应用 → 逐个列出图标+名字（怕看错）→ 选「手动逐个」还是「自动卸载（无障碍）」
 * → 没授权就跳去开 → 回来再确认一遍 → 才开始。
 */
@Composable
fun BatchUninstallDialog(
    apps: List<FileItem>,
    onDismiss: () -> Unit,
    onFinished: () -> Unit
) {
    val ctx = LocalContext.current
    var step by remember { mutableStateOf(Step.CHOOSE) }
    // 清单可以逐个撇掉：不想卸的那个点右边的 × 就行，不用把整个弹窗取消重选
    val remaining = remember(apps) { androidx.compose.runtime.mutableStateListOf<FileItem>().apply { addAll(apps) } }

    // 无障碍状态：UninstallCenter 挂了系统监听 + 这里再补一层 300ms 轮询，开关一动就生效
    val accOn = UninstallCenter.accEnabled
    LaunchedEffect(step) {
        if (step == Step.PERM) {
            while (true) {
                if (UninstallCenter.refreshAcc()) {
                    step = Step.CONFIRM
                    break
                }
                delay(300)
            }
        }
    }

    // 卸载跑完自动切到“已完成”
    LaunchedEffect(step) {
        if (step == Step.RUN) {
            while (UninstallCenter.running) {
                // 跑的时候也一直盯着无障碍开关：用户去设置里关掉，这里立刻停
                if (UninstallCenter.auto) UninstallCenter.refreshAcc()
                delay(300)
            }
            step = Step.DONE
        }
    }

    val jobs = remaining.map { UninstallCenter.Job(it.packageName, it.label.ifEmpty { it.name }) }

    AlertDialog(
        onDismissRequest = { if (step != Step.RUN) onDismiss() },
        shape = RoundedCornerShape(22.dp),
        title = {
            Text(
                when (step) {
                    Step.CHOOSE -> if (remaining.isEmpty()) "没有要卸载的应用" else "卸载 ${remaining.size} 个应用"
                    Step.PERM -> "需要无障碍权限"
                    Step.CONFIRM -> "确认开始卸载 ${remaining.size} 个？"
                    Step.RUN -> "正在卸载"
                    Step.DONE -> "卸载结果"
                }
            )
        },
        text = {
            when (step) {
                Step.CHOOSE -> Column {
                    Text(
                        if (remaining.isEmpty()) "已经把要卸载的应用都撇掉了。"
                        else "请确认下面的应用是不是你要卸载的，卸载后数据会一起清除、无法恢复。不想卸的点右边 × 去掉。",
                        fontSize = 12.sp,
                        color = Color(0xFF6B778C)
                    )
                    val sysCount = remaining.count { UninstallCenter.isSystemApp(ctx, it.packageName) }
                    if (sysCount > 0) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "其中 $sysCount 个是系统应用，系统可能不允许卸载，失败时会告诉你原因。",
                            fontSize = 11.sp,
                            color = Color(0xFFD97706)
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    AppList(remaining) { item -> remaining.removeAll { it.key == item.key } }
                }

                Step.PERM -> Column {
                    Text(
                        "自动卸载需要「无障碍」权限，它只帮你在系统的卸载弹窗里点「卸载 / 确定」，" +
                            "一个点完再点下一个；平时不会读取屏幕上的任何东西。",
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("开启路径：设置 → 无障碍 → 已下载的服务 → 罗根文件管家 · 自动卸载", fontSize = 12.sp, color = Color(0xFF6B778C))
                    Spacer(Modifier.height(10.dp))
                    Text("开启后回到这里，会再让你确认一遍才开始。", fontSize = 12.sp, color = Color(0xFF6B778C))
                }

                Step.CONFIRM -> Column {
                    Text("确定要开始卸载下面这 ${remaining.size} 个应用吗？卸载后无法恢复。", fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    AppList(remaining) { item -> remaining.removeAll { it.key == item.key } }
                }

                Step.RUN -> Column {
                    Text(
                        if (UninstallCenter.currentLabel.isNotEmpty())
                            "正在卸载 ${(UninstallCenter.doneCount + 1).coerceAtMost(UninstallCenter.total.coerceAtLeast(1))}/${UninstallCenter.total}：${UninstallCenter.currentLabel}" +
                                if (UninstallCenter.retrying) "（第一次没成功，正在重试）" else ""
                        else "正在卸载…",
                        fontSize = 13.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(10.dp))
                    val total = UninstallCenter.total.coerceAtLeast(1)
                    LinearProgressIndicator(
                        progress = { UninstallCenter.doneCount.toFloat() / total },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "已完成 ${UninstallCenter.doneCount} / ${UninstallCenter.total}",
                        fontSize = 12.sp,
                        color = Color(0xFF6B778C)
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (UninstallCenter.auto) "正在自动点系统弹窗里的「卸载」，请不要锁屏；系统那个「完成」也会帮你点掉。"
                        else "请在弹出的系统窗口里点「卸载」；如果点「取消」，会记成「已取消」并自动弹下一个。",
                        fontSize = 12.sp,
                        color = Color(0xFF6B778C)
                    )
                }

                Step.DONE -> Column(Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
                    Text(UninstallCenter.message ?: "已结束", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(UninstallCenter.results, key = { it.pkg + it.label }) { r ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                                Text(
                                    when {
                                        r.ok -> "✓"
                                        r.cancelled -> "—"
                                        else -> "✕"
                                    },
                                    fontSize = 13.sp,
                                    color = when {
                                        r.ok -> Color(0xFF16A34A)
                                        r.cancelled -> Color(0xFF8A93A6)
                                        else -> Color(0xFFDC2626)
                                    },
                                    modifier = Modifier.width(20.dp)
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        r.label.ifEmpty { r.pkg },
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = Color(0xFF101828)
                                    )
                                    if (!r.ok) {
                                        Text(
                                            r.reason.ifEmpty { if (r.cancelled) "已取消" else "卸载失败" },
                                            fontSize = 11.sp,
                                            color = if (r.cancelled) Color(0xFF8A93A6) else Color(0xFFDC2626)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            when (step) {
                Step.CHOOSE -> TextButton(enabled = remaining.isNotEmpty(), onClick = {
                    if (remaining.isEmpty()) return@TextButton
                    if (UninstallCenter.refreshAcc()) step = Step.CONFIRM else step = Step.PERM
                }) { Text("自动卸载", color = if (remaining.isEmpty()) Color(0xFFB6BECD) else Color(0xFF2563EB)) }
                Step.PERM -> TextButton(onClick = { UninstallCenter.openAccessibilitySettings(ctx) }) { Text("去开启") }
                Step.CONFIRM -> TextButton(enabled = remaining.isNotEmpty(), onClick = {
                    if (remaining.isEmpty()) return@TextButton
                    UninstallCenter.start(ctx, jobs, true)
                    step = Step.RUN
                }) { Text("开始卸载", color = if (remaining.isEmpty()) Color(0xFFB6BECD) else Color(0xFFDC2626)) }
                Step.RUN -> TextButton(onClick = { UninstallCenter.stop("已手动停止") }) { Text("停止") }
                Step.DONE -> TextButton(onClick = { onDismiss(); onFinished() }) { Text("完成") }
            }
        },
        dismissButton = {
            when (step) {
                Step.CHOOSE -> TextButton(enabled = remaining.isNotEmpty(), onClick = {
                    if (remaining.isEmpty()) return@TextButton
                    UninstallCenter.start(ctx, jobs, false)
                    step = Step.RUN
                }) {
                    Text("手动逐个卸", color = if (remaining.isEmpty()) Color(0xFFB6BECD) else Color(0xFF2563EB))
                }
                Step.PERM -> TextButton(onClick = { onDismiss() }) { Text("稍后") }
                Step.CONFIRM -> TextButton(onClick = { onDismiss() }) { Text("取消") }
                Step.RUN -> {}
                Step.DONE -> {}
            }
        }
    )
}

private enum class Step { CHOOSE, PERM, CONFIRM, RUN, DONE }

@Composable
private fun AppList(apps: List<FileItem>, onRemove: ((FileItem) -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(apps, key = { it.key }) { a -> AppRow(a, onRemove) }
        }
    }
}

@Composable
private fun AppRow(item: FileItem, onRemove: ((FileItem) -> Unit)? = null) {
    val ctx = LocalContext.current
    var bmp by remember(item.key) { mutableStateOf(AppIcons.peek(item)) }
    LaunchedEffect(item.key) {
        if (bmp == null) bmp = AppIcons.load(ctx, item)
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(Color(0xFFF7F9FC)).padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(Color(0xFFE8EEF9)),
            contentAlignment = Alignment.Center
        ) {
            val b = bmp
            if (b != null) {
                androidx.compose.foundation.Image(
                    bitmap = b,
                    contentDescription = null,
                    modifier = Modifier.size(34.dp),
                    contentScale = ContentScale.Crop
                )
            } else {
                Icon(Icons.Filled.Android, null, modifier = Modifier.size(20.dp), tint = Color(0xFF2563EB))
            }
        }
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.label.ifEmpty { item.name },
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = Color(0xFF101828)
            )
            val sys = remember(item.packageName) {
                item.packageName.isNotEmpty() && UninstallCenter.isSystemApp(ctx, item.packageName)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (item.packageName.isNotEmpty()) {
                    Text(
                        item.packageName,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = Color(0xFF8A93A6),
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }
                if (sys) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "系统应用",
                        fontSize = 9.sp,
                        color = Color(0xFFD97706),
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFFFFF4E5))
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }
        }
        if (onRemove != null) {
            androidx.compose.material3.IconButton(
                onClick = { onRemove(item) },
                modifier = Modifier.size(30.dp)
            ) {
                Icon(
                    androidx.compose.material.icons.Icons.Filled.Close,
                    contentDescription = "不卸载这个",
                    tint = Color(0xFF98A2B3),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
