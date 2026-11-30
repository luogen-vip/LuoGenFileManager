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
    var accOn by remember { mutableStateOf(false) }

    // 从系统设置回来、或者用户中途关掉无障碍，这里都能感知到
    LaunchedEffect(step) {
        if (step == Step.PERM || step == Step.RUN) {
            while (true) {
                accOn = UninstallCenter.isAccessibilityEnabled(ctx)
                if (step == Step.PERM && accOn) {
                    step = Step.CONFIRM
                    break
                }
                delay(500)
            }
        }
    }

    // 卸载跑完自动切到“已完成”
    LaunchedEffect(step) {
        if (step == Step.RUN) {
            while (UninstallCenter.running) delay(300)
            step = Step.DONE
        }
    }

    val jobs = remember(apps) { apps.map { UninstallCenter.Job(it.packageName, it.label.ifEmpty { it.name }) } }

    AlertDialog(
        onDismissRequest = { if (step != Step.RUN) onDismiss() },
        shape = RoundedCornerShape(22.dp),
        title = {
            Text(
                when (step) {
                    Step.CHOOSE -> "卸载 ${apps.size} 个应用"
                    Step.PERM -> "需要无障碍权限"
                    Step.CONFIRM -> "确认开始卸载？"
                    Step.RUN -> "正在卸载"
                    Step.DONE -> "卸载结果"
                }
            )
        },
        text = {
            when (step) {
                Step.CHOOSE -> Column {
                    if (apps.size > 1) {
                        Text(
                            "请确认下面的应用是不是你要卸载的，卸载后数据会一起清除、无法恢复。",
                            fontSize = 12.sp,
                            color = Color(0xFF6B778C)
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                    AppList(apps)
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
                    Text("确定要开始卸载下面这 ${apps.size} 个应用吗？卸载后无法恢复。", fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    AppList(apps)
                }

                Step.RUN -> Column {
                    Text(
                        if (UninstallCenter.currentLabel.isNotEmpty())
                            "正在卸载 ${UninstallCenter.doneCount + 1}/${UninstallCenter.total}：${UninstallCenter.currentLabel}"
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
                        if (UninstallCenter.auto) "正在自动点系统弹窗里的「卸载」，请不要锁屏。" else "请在弹出的系统窗口里点「卸载」，卸完会自动弹下一个。",
                        fontSize = 12.sp,
                        color = Color(0xFF6B778C)
                    )
                }

                Step.DONE -> Column {
                    Text(UninstallCenter.message ?: "已结束", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(6.dp))
                    Text("卸载完成的应用会从「已安装应用」里消失。", fontSize = 12.sp, color = Color(0xFF6B778C))
                }
            }
        },
        confirmButton = {
            when (step) {
                Step.CHOOSE -> TextButton(onClick = {
                    if (UninstallCenter.isAccessibilityEnabled(ctx)) step = Step.CONFIRM else step = Step.PERM
                }) { Text("自动卸载") }
                Step.PERM -> TextButton(onClick = { UninstallCenter.openAccessibilitySettings(ctx) }) { Text("去开启") }
                Step.CONFIRM -> TextButton(onClick = {
                    UninstallCenter.start(ctx, jobs, true)
                    step = Step.RUN
                }) { Text("开始卸载", color = Color(0xFFDC2626)) }
                Step.RUN -> TextButton(onClick = { UninstallCenter.stop("已手动停止") }) { Text("停止") }
                Step.DONE -> TextButton(onClick = { onDismiss(); onFinished() }) { Text("完成") }
            }
        },
        dismissButton = {
            when (step) {
                Step.CHOOSE -> TextButton(onClick = {
                    UninstallCenter.start(ctx, jobs, false)
                    step = Step.RUN
                }) {
                    Text("手动逐个卸", color = Color(0xFF2563EB))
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
private fun AppList(apps: List<FileItem>) {
    Column(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(apps, key = { it.key }) { a -> AppRow(a) }
        }
    }
}

@Composable
private fun AppRow(item: FileItem) {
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
        Column(Modifier.fillMaxWidth()) {
            Text(
                item.label.ifEmpty { item.name },
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = Color(0xFF101828)
            )
            if (item.packageName.isNotEmpty()) {
                Text(
                    item.packageName,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = Color(0xFF8A93A6)
                )
            }
        }
    }
}
