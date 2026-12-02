package com.luogen.filehub.ui

import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.luogen.filehub.data.InstallCenter
import com.luogen.filehub.data.UninstallCenter
import com.luogen.filehub.model.FileItem
import kotlinx.coroutines.delay

/**
 * 批量安装确认页，思路和「批量卸载」完全对应：
 * 列出勾选的安装包（可 × 掉不想装的）→ 选手动逐个装 / 自动装（无障碍）
 * → 没授权就跳去开 → 回来再确认一遍 → 一个装完自动下一个。
 */
@Composable
fun BatchInstallDialog(
    apks: List<FileItem>,
    onDismiss: () -> Unit,
    onFinished: () -> Unit
) {
    val ctx = LocalContext.current
    var step by remember { mutableStateOf(InstStep.CHOOSE) }
    val remaining = remember(apks) {
        androidx.compose.runtime.mutableStateListOf<FileItem>().apply { addAll(apks) }
    }

    LaunchedEffect(step) {
        if (step == InstStep.PERM) {
            while (true) {
                if (UninstallCenter.refreshAcc()) {
                    step = InstStep.CONFIRM
                    break
                }
                delay(300)
            }
        }
    }

    LaunchedEffect(step) {
        if (step == InstStep.PERM_UNKNOWN) {
            while (true) {
                val ok = android.os.Build.VERSION.SDK_INT < 26 ||
                    runCatching { ctx.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
                if (ok) {
                    step = InstStep.CONFIRM
                    break
                }
                delay(400)
            }
        }
    }

    LaunchedEffect(step) {
        if (step == InstStep.RUN) {
            while (InstallCenter.running) {
                if (InstallCenter.auto) UninstallCenter.refreshAcc()
                delay(300)
            }
            step = InstStep.DONE
        }
    }

    val jobs = remaining.map { InstallCenter.Job(it.path, it.label.ifEmpty { it.name }) }
    val canUnknown = android.os.Build.VERSION.SDK_INT < 26 ||
        runCatching { ctx.packageManager.canRequestPackageInstalls() }.getOrDefault(true)

    AlertDialog(
        onDismissRequest = { if (step != InstStep.RUN) onDismiss() },
        shape = RoundedCornerShape(22.dp),
        title = {
            Text(
                when (step) {
                    InstStep.CHOOSE -> if (remaining.isEmpty()) "没有要安装的安装包" else "安装 ${remaining.size} 个应用"
                    InstStep.PERM -> "需要无障碍权限"
                    InstStep.PERM_UNKNOWN -> "需要「安装未知应用」权限"
                    InstStep.CONFIRM -> "确认开始安装 ${remaining.size} 个？"
                    InstStep.RUN -> "正在安装"
                    InstStep.DONE -> "安装结果"
                }
            )
        },
        text = {
            when (step) {
                InstStep.CHOOSE -> Column {
                    Text(
                        if (remaining.isEmpty()) "已经把要装的安装包都撇掉了。"
                        else "确认一下要装哪些，不想装的点右边 × 去掉。安装包来源不明的话请自己先确认安全。",
                        fontSize = 12.sp, color = Color(0xFF6B778C)
                    )
                    if (!canUnknown) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "还没允许「安装未知应用」，不打开的话装不了。",
                            fontSize = 11.sp, color = Color(0xFFD97706)
                        )
                        TextButton(onClick = {
                            try {
                                ctx.startActivity(
                                    android.content.Intent(
                                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                        android.net.Uri.parse("package:" + ctx.packageName)
                                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            } catch (_: Throwable) {}
                        }) { Text("去允许", fontSize = 12.sp) }
                    }
                    Spacer(Modifier.height(8.dp))
                    ApkList(remaining) { item -> remaining.removeAll { it.key == item.key } }
                }

                InstStep.PERM_UNKNOWN -> Column {
                    Text(
                        "这一个包要装，得先在系统设置里允许我们「安装未知应用」。开完回到这里，选好的 ${remaining.size} 个还在，不用重选。",
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("路径：设置 → 应用 → 罗根文件管家 → 安装未知应用 → 允许", fontSize = 12.sp, color = Color(0xFF6B778C))
                    Spacer(Modifier.height(10.dp))
                    Text("已经打开的，回来就会自动跳到「确认开始安装」。", fontSize = 12.sp, color = Color(0xFF6B778C))
                }

                InstStep.PERM -> Column {
                    Text(
                        "自动安装要借用「无障碍」权限，帮你在系统安装界面里点「继续安装 / 我已了解 / 完成」，" +
                            "一个装完自动开下一个；平时不读取屏幕内容。它和自动卸载用的是同一个权限。",
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("开启路径：设置 → 无障碍 → 已下载的服务 → 罗根文件管家 · 自动卸载", fontSize = 12.sp, color = Color(0xFF6B778C))
                    Spacer(Modifier.height(10.dp))
                    Text("开启后回到这里，会再让你确认一遍才开始。", fontSize = 12.sp, color = Color(0xFF6B778C))
                }

                InstStep.CONFIRM -> Column {
                    Text("确定要开始安装下面这 ${remaining.size} 个吗？", fontSize = 13.sp)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "自动模式会替你点「继续安装」、替你勾「我已了解风险」，等于代你确认；只对你自己选的安装包生效，请不要锁屏。",
                        fontSize = 11.sp, color = Color(0xFFD97706)
                    )
                    Spacer(Modifier.height(8.dp))
                    ApkList(remaining) { item -> remaining.removeAll { it.key == item.key } }
                }

                InstStep.RUN -> Column {
                    Text(
                        if (InstallCenter.currentLabel.isNotEmpty())
                            "正在安装 ${(InstallCenter.doneCount + 1).coerceAtMost(InstallCenter.total.coerceAtLeast(1))}/${InstallCenter.total}：${InstallCenter.currentLabel}"
                        else "正在安装…",
                        fontSize = 13.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        InstallCenter.stage.ifBlank { "正在准备…" },
                        fontSize = 12.sp, color = Color(0xFF2563EB)
                    )
                    if (!InstallCenter.message.isNullOrBlank()) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            InstallCenter.message!!,
                            fontSize = 11.sp, color = Color(0xFF6B778C),
                            maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (InstallCenter.debugLine.isNotBlank()) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            "诊断：" + InstallCenter.debugLine,
                            fontSize = 10.sp, color = Color(0xFF9AA4B2),
                            maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    val total = InstallCenter.total.coerceAtLeast(1)
                    LinearProgressIndicator(
                        progress = { InstallCenter.doneCount.toFloat() / total },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "已完成 ${InstallCenter.doneCount} / ${InstallCenter.total}",
                        fontSize = 12.sp, color = Color(0xFF6B778C)
                    )
                    Spacer(Modifier.height(8.dp))
                    if (InstallCenter.currentLabel.isNotEmpty()) {
                        Text(
                            "卡住不动？可以跳过这一个",
                            fontSize = 11.sp, color = Color(0xFF2563EB),
                            modifier = Modifier.clickable { InstallCenter.skipCurrent() }
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (InstallCenter.auto) "正在自动点系统安装界面，请不要锁屏；装完的「完成」也会帮你点掉。"
                        else "请在系统界面里点「继续安装 / 安装」；点取消会记成「已取消」并自动开下一个。",
                        fontSize = 12.sp, color = Color(0xFF6B778C)
                    )
                }

                InstStep.DONE -> Column(Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
                    Text(InstallCenter.message ?: "已结束", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    if (InstallCenter.results.any { !it.ok && (it.reason.contains("备案") || it.reason.contains("挡住")) }) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "有安装包被系统的「未备案 / 境外应用」校验挡住 → 去关掉校验试试",
                            fontSize = 12.sp, color = Color(0xFF2563EB),
                            modifier = Modifier.clickable {
                                try { InstallCenter.openInstallCheckSettings(ctx) } catch (_: Throwable) {}
                            }
                        )
                    }
                    if (InstallCenter.logs.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text("过程记录（遇到卡住照这个发我）", fontSize = 11.sp, color = Color(0xFF9AA4B2))
                        Column(
                            Modifier.fillMaxWidth().heightIn(max = 132.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            InstallCenter.logs.takeLast(10).forEach {
                                Text(it, fontSize = 10.sp, color = Color(0xFF8A93A6), maxLines = 1)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(InstallCenter.results, key = { it.path }) { r ->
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
                                        r.label.ifEmpty { r.path.substringAfterLast('/') },
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = Color(0xFF101828)
                                    )
                                    if (!r.ok) {
                                        Text(
                                            r.reason.ifEmpty { if (r.cancelled) "已取消" else "安装失败" },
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
                InstStep.CHOOSE -> TextButton(enabled = remaining.isNotEmpty(), onClick = {
                    if (remaining.isEmpty()) return@TextButton
                    if (UninstallCenter.refreshAcc()) step = InstStep.CONFIRM else step = InstStep.PERM
                }) { Text("自动安装", color = if (remaining.isEmpty()) Color(0xFFB6BECD) else Color(0xFF2563EB)) }
                InstStep.PERM -> TextButton(onClick = { UninstallCenter.openAccessibilitySettings(ctx) }) { Text("去开启") }
                InstStep.PERM_UNKNOWN -> TextButton(onClick = {
                    try {
                        ctx.startActivity(
                            android.content.Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                android.net.Uri.parse("package:" + ctx.packageName)
                            ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } catch (_: Throwable) {}
                }) { Text("去允许") }
                InstStep.CONFIRM -> TextButton(enabled = remaining.isNotEmpty(), onClick = {
                    if (remaining.isEmpty()) return@TextButton
                    // 没允许「安装未知应用」就先别启动：以前是在安装流程里被踢去设置，
                    // 回来整批已经结束，用户还得重新选一遍
                    val unknownOk = android.os.Build.VERSION.SDK_INT < 26 ||
                        runCatching { ctx.packageManager.canRequestPackageInstalls() }.getOrDefault(true)
                    if (!unknownOk) {
                        try {
                            ctx.startActivity(
                                android.content.Intent(
                                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    android.net.Uri.parse("package:" + ctx.packageName)
                                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        } catch (_: Throwable) {}
                        step = InstStep.PERM_UNKNOWN
                        return@TextButton
                    }
                    InstallCenter.start(ctx, jobs, true)
                    step = InstStep.RUN
                }) { Text("开始安装", color = if (remaining.isEmpty()) Color(0xFFB6BECD) else Color(0xFF2563EB)) }
                InstStep.RUN -> TextButton(onClick = { InstallCenter.stop("已手动停止") }) { Text("停止") }
                InstStep.DONE -> TextButton(onClick = { onDismiss(); onFinished() }) { Text("完成") }
            }
        },
        dismissButton = {
            when (step) {
                InstStep.CHOOSE -> TextButton(enabled = remaining.isNotEmpty(), onClick = {
                    if (remaining.isEmpty()) return@TextButton
                    val unknownOk = android.os.Build.VERSION.SDK_INT < 26 ||
                        runCatching { ctx.packageManager.canRequestPackageInstalls() }.getOrDefault(true)
                    if (!unknownOk) {
                        try {
                            ctx.startActivity(
                                android.content.Intent(
                                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    android.net.Uri.parse("package:" + ctx.packageName)
                                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        } catch (_: Throwable) {}
                        step = InstStep.PERM_UNKNOWN
                        return@TextButton
                    }
                    InstallCenter.start(ctx, jobs, false)
                    step = InstStep.RUN
                }) { Text("手动逐个装", color = if (remaining.isEmpty()) Color(0xFFB6BECD) else Color(0xFF2563EB)) }
                InstStep.PERM -> TextButton(onClick = { onDismiss() }) { Text("稍后") }
                InstStep.PERM_UNKNOWN -> TextButton(onClick = { onDismiss() }) { Text("稍后") }
                InstStep.CONFIRM -> TextButton(onClick = { onDismiss() }) { Text("取消") }
                InstStep.RUN -> {}
                InstStep.DONE -> {}
            }
        }
    )
}

private enum class InstStep { CHOOSE, PERM, PERM_UNKNOWN, CONFIRM, RUN, DONE }

@Composable
private fun ApkList(apps: List<FileItem>, onRemove: ((FileItem) -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(apps, key = { it.key }) { a -> ApkRow(a, onRemove) }
        }
    }
}

@Composable
private fun ApkRow(item: FileItem, onRemove: ((FileItem) -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(Color(0xFFF7F9FC)).padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val ctx = LocalContext.current
        val icon = remember(item.path) {
            runCatching {
                val pm = ctx.packageManager
                val ai = pm.getPackageArchiveInfo(item.path, 0) ?: return@runCatching null
                val app = ai.applicationInfo ?: return@runCatching null
                // 不设 sourceDir 的话 loadIcon 读不到资源，只会回一个系统默认图标
                app.sourceDir = item.path
                app.publicSourceDir = item.path
                pm.getApplicationIcon(app).toBitmap(96, 96).asImageBitmap()
            }.getOrNull()
        }
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(Color(0xFFE8EEF9)),
            contentAlignment = Alignment.Center
        ) {
            if (icon != null) {
                Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(34.dp))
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
            Text(
                item.name,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = Color(0xFF8A93A6)
            )
        }
        if (onRemove != null) {
            IconButton(onClick = { onRemove(item) }, modifier = Modifier.size(30.dp)) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = "不装这个",
                    tint = Color(0xFF98A2B3),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
