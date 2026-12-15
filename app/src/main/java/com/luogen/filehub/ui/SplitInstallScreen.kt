package com.luogen.filehub.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Android
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.SplitApk
import com.luogen.filehub.model.FileItem
import com.luogen.filehub.model.toSizeText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * XAPK / APKS / APKM 的真实安装页：
 * 先解包、读每个 APK 的包名/版本/签名/ABI/密度/语言，再按本机筛选；
 * 用户能看到每个分包为什么被选中/为什么被跳过，最后一次性写进同一个系统安装会话。
 * 普通 .apk 不会进这个页面。
 */
@Composable
fun SplitInstallScreen(nav: NavStack, path: String) {
    val ctx = LocalContext.current
    var plan by remember { mutableStateOf<SplitApk.Plan?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var installing by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var icon by remember { mutableStateOf<ImageBitmap?>(null) }
    var pendingInstall by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun canInstallUnknown(): Boolean =
        Build.VERSION.SDK_INT < 26 || runCatching { ctx.packageManager.canRequestPackageInstalls() }.getOrDefault(false)

    fun installNow(p: SplitApk.Plan) {
        if (installing) return
        installing = true
        notice = null
        scope.launch {
            val err = withContext(Dispatchers.IO) { SplitApk.install(ctx, p, p.selected) }
            installing = false
            if (err != null) {
                notice = err
            } else {
                notice = "已交给系统安装器：请在弹出的安装页确认。装完后回到这里即可。"
            }
        }
    }

    val settingsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (!pendingInstall) return@rememberLauncherForActivityResult
        pendingInstall = false
        val p = plan
        if (p == null) return@rememberLauncherForActivityResult
        if (canInstallUnknown()) {
            notice = "已允许「安装未知应用」，继续安装…"
            installNow(p)
        } else {
            notice = "还没允许「安装未知应用」。可以再点安装按钮，会重新打开这个授权页。"
        }
    }

    fun requestInstall(p: SplitApk.Plan) {
        if (installing) return
        if (Build.VERSION.SDK_INT >= 26 && !canInstallUnknown()) {
            pendingInstall = true
            notice = "需要「安装未知应用」权限，正在打开系统设置；允许后会自动继续安装。"
            val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
            try {
                settingsLauncher.launch(i)
            } catch (_: Throwable) {
                pendingInstall = false
                notice = "打不开系统设置：请在 设置 → 应用 → 罗根文件管家 → 安装未知应用 里手动允许"
            }
            return
        }
        installNow(p)
    }

    LaunchedEffect(path) {
        loading = true
        error = null
        plan = null
        try {
            val p = withContext(Dispatchers.IO) { SplitApk.inspect(ctx, path).getOrThrow() }
            plan = p
        } catch (t: Throwable) {
            error = t.message ?: "解析失败"
        } finally {
            loading = false
        }
    }

    LaunchedEffect(plan?.container?.absolutePath) {
        val p = plan ?: return@LaunchedEffect
        icon = AppIcons.load(
            ctx,
            FileItem(path = p.container.absolutePath, name = p.container.name,
                packageName = p.packageName, label = p.label)
        )
    }

    LaunchedEffect(notice) {
        if (notice?.startsWith("已交给") == true) {
            delay(1200)
            if (!installing) nav.pop()
        }
    }

    BackHandler { if (!installing) nav.pop() }

    Column(Modifier.fillMaxSize().background(BgDeep).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { if (!installing) nav.pop() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = TextMain)
            }
            Text(
                "安装分包",
                fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextMain,
                modifier = Modifier.weight(1f)
            )
        }

        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text("正在解包并读取每个 APK…", fontSize = 13.sp, color = TextDim)
                }
            }
            error != null -> Column(Modifier.fillMaxSize().padding(24.dp)) {
                Text("无法安装", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = DangerRed)
                Spacer(Modifier.height(12.dp))
                Text(error ?: "", fontSize = 13.sp, color = TextMain)
                Spacer(Modifier.height(20.dp))
                TextButton(onClick = { nav.pop() }) { Text("关闭") }
            }
            plan != null -> {
                val p = plan!!
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)
                ) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(54.dp).clip(RoundedCornerShape(12.dp)).background(SurfaceDark2),
                                contentAlignment = Alignment.Center
                            ) {
                                val b = icon
                                if (b != null) Image(b, p.label, Modifier.fillMaxSize())
                                else Icon(Icons.Filled.Android, null, tint = TextDim, modifier = Modifier.size(28.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(p.label, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = TextMain,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${p.kind} · ${p.packageName}",
                                    fontSize = 11.sp, color = TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "版本 ${p.versionName.ifBlank { p.versionCode.toString() }} · 最低安装版本（minSdk）API ${p.minSdk} · ${p.size.toSizeText()}",
                                    fontSize = 11.sp, color = TextDim
                                )
                                Text(
                                    "目标 Android 版本（targetSdk）${p.targetSdk.takeIf { it > 0 }?.let { "API $it" } ?: "未声明"} · 编译 Android 版本（compileSdk）${p.compileSdk.takeIf { it > 0 }?.let { "API $it" } ?: "无法读取"}",
                                    fontSize = 11.sp, color = TextDim
                                )
                                Text(
                                    "CPU 架构（ABI）${p.abis.ifEmpty { listOf("纯 Java/Kotlin，未发现原生库") }.joinToString("、")}",
                                    fontSize = 11.sp, color = TextDim,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "语言资源 ${buildList { add("默认语言（未声明具体语言）"); p.languages.forEach { add(com.luogen.filehub.data.ApkLocale.label(it)) } }.let { if (it.size > 8) it.take(8).joinToString("、") + " 等 ${it.size} 种" else it.joinToString("、") }}",
                                    fontSize = 11.sp, color = TextDim,
                                    maxLines = 3, overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    }

                    if (p.blockedReason != null) {
                        item { TipCard("不能安装", p.blockedReason ?: "", DangerRed) }
                    }
                    p.warnings.forEach { w ->
                        item { TipCard(null, w, if (w.contains("不一致") || w.contains("拒绝")) DangerRed else WarnAmber) }
                    }
                    if (p.languages.isNotEmpty()) {
                        val local = try { java.util.Locale.getDefault().toLanguageTag() } catch (_: Throwable) { "" }
                        val hit = p.languages.any {
                            val l = it.replace('_', '-')
                            l.equals(local, true) || local.startsWith(l + "-", true) || l.startsWith(local.substringBefore('-') + "-", true)
                        }
                        if (!hit) {
                            item {
                                TipCard(
                                    "语言提示",
                                    "资源表里没有本机语言（$local），安装后界面可能显示默认语言；不影响安装。",
                                    WarnAmber
                                )
                            }
                        }
                    }
                    if (p.obbs.isNotEmpty()) {
                        item {
                            TipCard(
                                "OBB 数据",
                                "会复制 ${p.obbs.size} 个 OBB 到 Android/obb/${p.packageName}/；需要「所有文件访问」权限。",
                                BrandBlue
                            )
                        }
                    }

                    item {
                        Text(
                            "分包 ${p.selected.size} / ${p.items.size}",
                            fontSize = 13.sp, fontWeight = FontWeight.Bold, color = TextMain,
                            modifier = Modifier.padding(top = 12.dp, bottom = 6.dp)
                        )
                        Text(
                            "基础包固定包含；下面勾选的分包会写进同一个安装会话。同一模块的 CPU / 密度 / 语言组只能选一个。",
                            fontSize = 11.sp, color = TextDim
                        )
                        Spacer(Modifier.height(6.dp))
                    }

                    items(p.items, key = { it.entryName }) { item ->
                        val checked = p.selected.any { it.entryName == item.entryName }
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (checked) Color(0xFFF0F5FF) else SurfaceDark)
                                .clickable(enabled = !installing && !item.isBase) {
                                    val base = p.items.firstOrNull { it.isBase } ?: return@clickable
                                    val names = p.selected.map { it.entryName }.toMutableSet()
                                    if (checked) names.remove(item.entryName) else names.add(item.entryName)
                                    names.add(base.entryName)
                                    val np = SplitApk.reselect(ctx, p, names)
                                    plan = np
                                }
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = null,
                                enabled = !item.isBase && !installing
                            )
                            Spacer(Modifier.width(4.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    item.displayName,
                                    fontSize = 13.sp, color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    buildString {
                                        if (item.isBase) append("基础包 · 必须安装")
                                        else {
                                            append(if (checked) "已选择" else "已跳过")
                                            item.group?.let {
                                                append(" · ")
                                                append(when (it) {
                                                    "abi" -> "CPU 架构"
                                                    "density" -> "密度"
                                                    "language" -> "语言"
                                                    else -> it
                                                })
                                            }
                                        }
                                        append(" · ${item.size.toSizeText()}")
                                        if (item.versionName.isNotBlank()) append(" · v${item.versionName}")
                                    },
                                    fontSize = 10.sp, color = if (checked) BrandBlueDeep else TextDim
                                )
                                val why = item.skipReasonText(ctx, checked)
                                if (why.isNotBlank()) {
                                    Text(why, fontSize = 10.sp, color = if (checked) GoodGreen else TextDim)
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                    }

                    item { Spacer(Modifier.height(10.dp)) }
                }

                Column(Modifier.fillMaxWidth().padding(14.dp)) {
                    val block = p.blockedReason
                    val count = p.selected.size
                    Button(
                        onClick = { if (!installing && block == null && count > 0) requestInstall(p) },
                        enabled = !installing && block == null && count > 0,
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        if (installing) CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                        else Text(if (block != null) "无法安装" else "安装 $count 个分包", fontWeight = FontWeight.Bold)
                    }
                    val n = notice
                    if (n != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            n, fontSize = 12.sp,
                            color = when {
                                n.contains("已交给") || n.contains("已允许") -> GoodGreen
                                n.contains("正在打开") || n.contains("继续安装") -> BrandBlue
                                else -> DangerRed
                            }
                        )
                    }
                }
            }
        }
    }
}

private fun SplitApk.Item.skipReasonText(ctx: android.content.Context, checked: Boolean): String {
    if (checked) return ""
    return when (group) {
        "abi" -> "CPU 架构 $variant 与本机不匹配"
        "density" -> "屏幕密度 $variant dpi 与本机不匹配"
        "language" -> "语言 $variant 不是本机语言"
        else -> ""
    }
}

@Composable
private fun TipCard(title: String?, text: String, color: Color) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(SurfaceDark)
            .padding(10.dp)
    ) {
        if (title != null) {
            Text(title, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = color)
            Spacer(Modifier.height(2.dp))
        }
        Text(text, fontSize = 11.sp, color = TextDim)
    }
}
