package com.luogen.filehub.ui

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.luogen.filehub.data.UsbCapacity
import com.luogen.filehub.data.UsbFs
import com.luogen.filehub.data.UsbPartTable
import com.luogen.filehub.data.UsbDeviceInfo
import com.luogen.filehub.data.UsbFat32
import com.luogen.filehub.data.UsbImageMeta
import com.luogen.filehub.data.UsbImageProbe
import com.luogen.filehub.data.UsbMassStorage
import com.luogen.filehub.data.UsbStorageGuard
import com.luogen.filehub.data.UsbTaskHub
import com.luogen.filehub.data.UsbTaskState
import com.luogen.filehub.model.toSizeText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val WarnOrange = Color(0xFFEA580C)
private val WarnBg = Color(0xFFFFF7ED)
private val GoodBg = Color(0xFFECFDF5)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UsbToolScreen(ctx: Context, nav: NavStack) {
    val mgr = remember { UsbMassStorage.manager(ctx) }
    var devices by remember { mutableStateOf(UsbMassStorage.devices(ctx)) }
    var selectedId by remember { mutableStateOf(devices.firstOrNull()?.deviceId) }
    var permissionTick by remember { mutableStateOf(0) }
    var infoTick by remember { mutableStateOf(0) }
    val selectedDevice: UsbDevice? = devices.firstOrNull { it.deviceId == selectedId } ?: devices.firstOrNull()
    var mounted by remember { mutableStateOf(UsbStorageGuard.mountedForDevice(ctx, selectedDevice)) }
    var info by remember { mutableStateOf<UsbDeviceInfo?>(null) }
    var loadingInfo by remember { mutableStateOf(false) }
    var imageUri by remember { mutableStateOf<Uri?>(null) }
    var imageMeta by remember { mutableStateOf<UsbImageMeta.Meta?>(null) }
    var probe by remember { mutableStateOf<UsbImageProbe.Result?>(null) }
    var verify by remember { mutableStateOf(true) }
    var confirmingWrite by remember { mutableStateOf(false) }
    var confirmingFormat by remember { mutableStateOf(false) }
    var formatLabel by remember { mutableStateOf("LUOGEN") }
    var clusterSec by remember { mutableStateOf(0) }
    var formatFs by remember { mutableStateOf(UsbFs.FAT32) }
    var formatTable by remember { mutableStateOf(UsbPartTable.MBR) }
    var formatNotice by remember { mutableStateOf<String?>(null) }
    var fsMenu by remember { mutableStateOf(false) }
    var tableMenu by remember { mutableStateOf(false) }
    val task by UsbTaskHub.state.collectAsState()
    val scope = rememberCoroutineScope()

    val permissionAction = remember { ctx.packageName + ".USB_PERMISSION" }
    val hasPermission = selectedDevice?.let { UsbMassStorage.hasPermission(ctx, it) } == true
    val isRunning = task.running

    fun say(msg: String) {
        android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show()
    }

    fun recheck(showToast: Boolean = true) {
        devices = UsbMassStorage.devices(ctx)
        val sel = devices.firstOrNull { it.deviceId == selectedId } ?: devices.firstOrNull()
        if (selectedId == null || devices.none { it.deviceId == selectedId }) {
            selectedId = sel?.deviceId
        }
        mounted = UsbStorageGuard.mountedForDevice(ctx, sel)
        info = null
        infoTick++
        if (showToast) {
            when {
                sel == null -> say("没有检测到 U 盘；请检查 OTG 线和系统授权")
                mounted.isNotEmpty() -> say("已重新检测：系统仍挂载着 ${mounted.size} 个卷，请先在系统设置里安全移除")
                else -> say("已重新检测，正在读取原始容量…")
            }
        }
    }

    // 监听 U 盘插拔 / 系统卸载状态；只刷新列表，不自动写盘
    DisposableEffect(Unit) {
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                devices = UsbMassStorage.devices(ctx)
                val sel = devices.firstOrNull { it.deviceId == selectedId } ?: devices.firstOrNull()
                mounted = UsbStorageGuard.mountedForDevice(ctx, sel)
                if (selectedId == null || devices.none { it.deviceId == selectedId }) {
                    selectedId = devices.firstOrNull()?.deviceId
                }
            }
        }
        val f = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(Intent.ACTION_MEDIA_MOUNTED)
            addAction(Intent.ACTION_MEDIA_UNMOUNTED)
            addAction(Intent.ACTION_MEDIA_EJECT)
            addAction(Intent.ACTION_MEDIA_REMOVED)
            addDataScheme("file")
        }
        try { ContextCompat.registerReceiver(ctx, r, f, ContextCompat.RECEIVER_NOT_EXPORTED) } catch (_: Throwable) {}
        onDispose { try { ctx.unregisterReceiver(r) } catch (_: Throwable) {} }
    }

    // 系统 USB 授权结果
    DisposableEffect(Unit) {
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                if (i?.action == permissionAction) {
                    permissionTick++
                    val ok = i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (!ok) say("没有授予 U 盘访问权限")
                }
            }
        }
        val f = IntentFilter(permissionAction)
        try { ContextCompat.registerReceiver(ctx, r, f, ContextCompat.RECEIVER_NOT_EXPORTED) } catch (_: Throwable) {}
        onDispose { try { ctx.unregisterReceiver(r) } catch (_: Throwable) {} }
    }

    // 每 1 秒刷新系统挂载状态；安全移除后，写入按钮会自动解锁
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            val d = UsbMassStorage.devices(ctx)
            if (d.size != devices.size || d.map { it.deviceId } != devices.map { it.deviceId }) {
                devices = d
                if (selectedId == null || d.none { it.deviceId == selectedId }) selectedId = d.firstOrNull()?.deviceId
            }
            val sel = d.firstOrNull { it.deviceId == selectedId } ?: d.firstOrNull()
            mounted = UsbStorageGuard.mountedForDevice(ctx, sel)
        }
    }

    // 只有没被系统挂载时才去抢占接口读容量/分区表；挂载中读会把系统缓存搅乱
    LaunchedEffect(selectedId, permissionTick, infoTick, mounted, isRunning) {
        val dev = selectedDevice
        if (dev == null || !hasPermission || mounted.isNotEmpty() || isRunning) {
            info = null
            return@LaunchedEffect
        }
        loadingInfo = true
        val r = withContext(Dispatchers.IO) { UsbMassStorage.probe(ctx, dev) }
        info = r
        loadingInfo = false
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        imageUri = uri
        imageMeta = null
        probe = null
        try {
            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Throwable) {}
        scope.launch {
            val meta = withContext(Dispatchers.IO) { UsbImageMeta.read(ctx, uri) }
            val p = withContext(Dispatchers.IO) { UsbImageProbe.probe(ctx, uri, meta) }
            imageMeta = meta
            probe = p
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("U 盘工具", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = TextMain)
                        Text(if (isRunning) "任务进行中 · 可在通知栏查看" else "原始写盘 · 多格式格式化 · 设备检测", fontSize = 11.sp, color = TextDim)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { nav.pop() }) { Icon(Icons.Filled.ArrowBack, null, tint = TextMain) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = SurfaceDark)
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp)
        ) {
            // 说明
            CardBox {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Usb, null, tint = BrandBlue, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("无 root · USB Host 直连", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextMain)
                        Text(
                            "原始写盘支持 ISO / IMG / BIN；格式化支持 FAT32 / FAT16 / exFAT / NTFS / ext2 / ext3 / ext4，分区表可选 MBR / GPT。写盘和格式化都会清空目标 U 盘，操作前必须先在系统里安全移除 U 盘；挂载中不会强行写入。",
                            fontSize = 11.sp, color = TextDim, lineHeight = 16.sp
                        )
                    }
                }
            }

            if (devices.isEmpty()) {
                Spacer(Modifier.height(12.dp))
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Warning, null, tint = WarnOrange, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("没有检测到 USB 大容量存储设备", fontWeight = FontWeight.SemiBold, color = TextMain, fontSize = 14.sp)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("请用 OTG 转接头插好 U 盘，并在系统弹窗里允许访问。若系统没有识别，可换一根支持数据传输的 OTG 线。", color = TextDim, fontSize = 11.sp, lineHeight = 16.sp)
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(onClick = { recheck() }) { Text("重新检测") }
                }
            }

            selectedDevice?.let { dev ->
                Spacer(Modifier.height(12.dp))
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Storage, null, tint = BrandBlue, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                try { dev.productName?.takeIf { it.isNotBlank() } ?: dev.deviceName } catch (_: Throwable) { dev.deviceName },
                                fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = TextMain,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                listOfNotNull(
                                    try { dev.manufacturerName?.takeIf { it.isNotBlank() } } catch (_: Throwable) { null },
                                    "USB ${dev.deviceId}"
                                ).joinToString(" · "),
                                fontSize = 11.sp, color = TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (!hasPermission) {
                            TextButton(onClick = {
                                val flags = if (Build.VERSION.SDK_INT >= 31)
                                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                                else PendingIntent.FLAG_UPDATE_CURRENT
                                val pi = PendingIntent.getBroadcast(
                                    ctx, 1001,
                                    Intent(permissionAction).setPackage(ctx.packageName), flags
                                )
                                mgr.requestPermission(dev, pi)
                            }) { Text("授权访问", color = BrandBlue, fontSize = 12.sp) }
                        } else {
                            Text("已授权", color = GoodGreen, fontSize = 11.sp)
                        }
                    }

                    if (mounted.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12)).background(WarnBg).padding(10.dp)
                        ) {
                            Text("系统还挂载着 U 盘，不能直写", color = WarnOrange, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            Text(
                                mounted.joinToString("；") { it.name + (if (it.fs.isNotBlank()) "（${it.fs}）" else "") },
                                color = TextDim, fontSize = 11.sp
                            )
                            Spacer(Modifier.height(8.dp))
                            Row {
                                OutlinedButton(onClick = {
                                    try {
                                        ctx.startActivity(Intent(Settings.ACTION_MEMORY_CARD_SETTINGS))
                                    } catch (_: Throwable) {
                                        try { ctx.startActivity(Intent(Settings.ACTION_SETTINGS)) } catch (_: Throwable) {}
                                    }
                                }) { Text("去安全移除") }
                                Spacer(Modifier.width(8.dp))
                                OutlinedButton(onClick = { recheck() }) { Text("重新检测") }
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    if (loadingInfo) {
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = BrandBlue)
                    } else {
                        val cap = info?.capacity
                        if (cap != null) {
                            InfoRow("容量", cap.bytes.toSizeText())
                            InfoRow("逻辑扇区", "${cap.blockSize} 字节 · ${cap.sectors} 个扇区")
                            if (info?.scheme?.isNotBlank() == true) InfoRow("分区表", info!!.scheme)
                            val parts = info?.partitions.orEmpty()
                            if (parts.isNotEmpty()) {
                                Spacer(Modifier.height(6.dp))
                                Text("分区", fontSize = 11.sp, color = TextDim, fontWeight = FontWeight.SemiBold)
                                parts.take(8).forEach { p ->
                                    Text(
                                        "#${p.index} ${p.scheme} · ${p.type} · ${p.bytes.toSizeText()}" +
                                            if (p.name.isNotBlank()) " · ${p.name}" else "",
                                        fontSize = 11.sp, color = TextMain, lineHeight = 16.sp
                                    )
                                }
                            }
                        } else if (mounted.isNotEmpty()) {
                            Text("安全移除后才能读取原始容量/分区表；当前可读取的是系统挂载卷。", fontSize = 11.sp, color = TextDim)
                            mounted.forEach { v ->
                                InfoRow(v.name, if (v.total > 0) "${v.free.toSizeText()} 可用 / ${v.total.toSizeText()}" else (v.fs.ifBlank { "格式未知" }))
                            }
                        } else if (info?.error?.isNotBlank() == true) {
                            Text(info!!.error, fontSize = 11.sp, color = WarnOrange)
                        } else {
                            Text("授权并安全移除 U 盘后读取容量与分区表。", fontSize = 11.sp, color = TextDim)
                        }
                    }
                }
            }

            // 写盘
            Spacer(Modifier.height(12.dp))
            CardBox {
                Text("原始写盘", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextMain)
                Text("把镜像的每个字节按扇区写入 U 盘；不会解压、不会改镜像内容。", fontSize = 11.sp, color = TextDim, lineHeight = 16.sp)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { imagePicker.launch(arrayOf("*/*")) },
                    enabled = !isRunning
                ) { Text(if (imageUri == null) "选择 ISO / IMG / BIN" else "重新选择镜像") }

                imageMeta?.let { m ->
                    Spacer(Modifier.height(8.dp))
                    Text(m.name, fontWeight = FontWeight.Medium, fontSize = 13.sp, color = TextMain, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("${m.size.toSizeText()} · ${probe?.kind.orEmpty()}", fontSize = 11.sp, color = TextDim)
                    probe?.let { p ->
                        if (p.valid) {
                            Text(p.message.ifBlank { "镜像结构有效，可以写入" }, fontSize = 11.sp, color = if (p.udf) WarnOrange else GoodGreen, lineHeight = 16.sp)
                        } else {
                            Text(p.message, fontSize = 11.sp, color = WarnOrange, lineHeight = 16.sp)
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = verify, onCheckedChange = { verify = it }, enabled = !isRunning)
                    Text("写完后逐块回读校验（更慢，但能发现坏块/断写）", fontSize = 11.sp, color = TextDim)
                }

                val canWrite = imageUri != null && imageMeta != null && probe?.valid == true &&
                    hasPermission && mounted.isEmpty() && !isRunning
                Button(
                    onClick = { confirmingWrite = true },
                    enabled = canWrite,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = BrandBlue)
                ) { Text("开始写入 U 盘") }
                if (!hasPermission) Text("先点设备卡里的“授权访问”。", fontSize = 11.sp, color = WarnOrange)
                else if (mounted.isNotEmpty()) Text("先安全移除 U 盘，否则不会开始写盘。", fontSize = 11.sp, color = WarnOrange)
                else if (probe != null && probe?.valid != true) Text("当前文件没有通过镜像结构检查，不能写盘。", fontSize = 11.sp, color = WarnOrange)
            }

            // 格式化
            Spacer(Modifier.height(12.dp))
            CardBox {
                Text("格式化 U 盘", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextMain)
                Text("全部在手机端无 root 直接写文件系统结构，不调用系统 mkfs，不依赖电脑。卷标可自定义；分区表可选 MBR 或 GPT。", fontSize = 11.sp, color = TextDim, lineHeight = 16.sp)
                Spacer(Modifier.height(10.dp))
                val cap = info?.capacity
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("文件系统", fontSize = 12.sp, color = TextDim, modifier = Modifier.width(70.dp))
                    Box {
                        OutlinedButton(onClick = { fsMenu = true }, enabled = !isRunning) {
                            Text(formatFs.title, fontSize = 13.sp)
                            Icon(Icons.Filled.ArrowDropDown, null, modifier = Modifier.size(16.dp))
                        }
                        DropdownMenu(expanded = fsMenu, onDismissRequest = { fsMenu = false }) {
                            UsbFs.entries.forEach { f ->
                                DropdownMenuItem(
                                    text = { Text(f.title, fontSize = 13.sp) },
                                    onClick = { formatFs = f; fsMenu = false }
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("分区表", fontSize = 12.sp, color = TextDim, modifier = Modifier.width(70.dp))
                    Box {
                        OutlinedButton(onClick = { tableMenu = true }, enabled = !isRunning) {
                            Text(formatTable.title, fontSize = 13.sp)
                            Icon(Icons.Filled.ArrowDropDown, null, modifier = Modifier.size(16.dp))
                        }
                        DropdownMenu(expanded = tableMenu, onDismissRequest = { tableMenu = false }) {
                            UsbPartTable.entries.forEach { t ->
                                DropdownMenuItem(
                                    text = { Text(t.title, fontSize = 13.sp) },
                                    onClick = { formatTable = t; tableMenu = false }
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    when {
                        cap != null -> "当前容量 ${cap.bytes.toSizeText()}，将创建 ${formatTable.title} + ${formatFs.title} 单分区"
                        mounted.isNotEmpty() -> "已识别 U 盘，但系统还挂载着 ${mounted.size} 个卷；安全移除后才能读取原始容量并格式化"
                        else -> "授权并安全移除 U 盘后读取容量，才能格式化"
                    },
                    fontSize = 11.sp, color = TextDim
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        when {
                            !hasPermission -> say("先点设备卡里的“授权访问”")
                            mounted.isNotEmpty() -> formatNotice = mounted.joinToString("；") {
                                it.name + if (it.fs.isNotBlank()) "（${it.fs}）" else ""
                            }
                            cap == null -> {
                                infoTick++
                                say(if (info?.error?.isNotBlank() == true) "读取容量失败：${info!!.error}" else "正在读取 U 盘容量，请稍等…")
                            }
                            else -> confirmingFormat = true
                        }
                    },
                    enabled = hasPermission && selectedDevice != null && !isRunning,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = WarnOrange)
                ) { Text("格式化 U 盘 · ${formatFs.title}") }
                Spacer(Modifier.height(8.dp))
                Text("支持情况", fontSize = 11.sp, color = TextDim, fontWeight = FontWeight.SemiBold)
                Text("FAT32 / FAT16 / exFAT / NTFS / ext2 / ext3 / ext4：真实创建，MBR 或 GPT 单分区", fontSize = 11.sp, color = TextMain)
                Text("说明：FAT32 单文件上限 4 GB；FAT16 分区上限 4 GB；exFAT/NTFS 适合大文件；ext2/ext3/ext4 主要给 Linux / 电视盒子识别，Android 手机通常不会自动挂载。", fontSize = 11.sp, color = TextDim, lineHeight = 16.sp)
            }

            // 任务进度
            if (task.running || task.done) {
                Spacer(Modifier.height(12.dp))
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (task.done && task.ok) Icons.Filled.CheckCircle else if (task.done) Icons.Filled.ErrorOutline else Icons.Filled.Info,
                            null,
                            tint = if (task.done && task.ok) GoodGreen else if (task.done) WarnOrange else BrandBlue,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (task.done) (if (task.ok) "${task.kind}完成" else "${task.kind}失败") else "正在${task.kind}",
                            fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = TextMain
                        )
                    }
                    if (task.fileName.isNotBlank()) Text(task.fileName, fontSize = 12.sp, color = TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(8.dp))
                    if (task.running) {
                        LinearProgressIndicator(
                            progress = { if (task.total > 0) task.progress.toFloat() / task.total.toFloat() else 0f },
                            modifier = Modifier.fillMaxWidth(),
                            color = BrandBlue
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "${task.stage} · ${task.percent}% · ${task.progress.toSizeText()} / ${task.total.toSizeText()}",
                            fontSize = 11.sp, color = TextMain
                        )
                        if (task.speedBytesPerSec > 0) {
                            Text(
                                "速度 ${task.speedBytesPerSec.toSizeText()}/s" +
                                    if (task.remainingSec >= 0) " · 预计剩余 ${task.remainingSec} 秒" else "",
                                fontSize = 11.sp, color = TextDim
                            )
                        }
                    }
                    if (task.message.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(task.message, fontSize = 11.sp, color = if (task.done && !task.ok) WarnOrange else TextDim, lineHeight = 16.sp)
                    }
                    if (task.running) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = { UsbTaskHub.cancel(ctx) }) { Text("取消任务", color = WarnOrange) }
                    } else if (task.done) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = { UsbTaskHub.reset() }) { Text("清除结果") }
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
        }
    }

    if (confirmingWrite && selectedDevice != null && imageUri != null && imageMeta != null && probe?.valid == true) {
        WriteConfirmDialog(
            deviceName = try { selectedDevice.productName?.takeIf { it.isNotBlank() } ?: selectedDevice.deviceName } catch (_: Throwable) { selectedDevice.deviceName },
            capacity = info?.capacity,
            imageName = imageMeta!!.name,
            imageSize = imageMeta!!.size,
            verify = verify,
            onDismiss = { confirmingWrite = false },
            onConfirm = {
                confirmingWrite = false
                UsbTaskHub.startWrite(ctx, selectedDevice.deviceId, imageUri!!, imageMeta!!.name, imageMeta!!.size, verify)
            }
        )
    }

    if (confirmingFormat && selectedDevice != null) {
        FormatConfirmDialog(
            deviceName = try { selectedDevice.productName?.takeIf { it.isNotBlank() } ?: selectedDevice.deviceName } catch (_: Throwable) { selectedDevice.deviceName },
            capacity = info?.capacity,
            fs = formatFs,
            table = formatTable,
            label = formatLabel,
            onLabel = { formatLabel = it.take(if (formatFs == UsbFs.NTFS) 32 else 11) },
            cluster = clusterSec,
            onCluster = { clusterSec = it },
            onDismiss = { confirmingFormat = false },
            onConfirm = {
                confirmingFormat = false
                UsbTaskHub.startFormat(ctx, selectedDevice.deviceId, formatFs, formatTable, formatLabel.ifBlank { "LUOGEN" }, clusterSec)
            }
        )
    }

    if (formatNotice != null) {
        AlertDialog(
            onDismissRequest = { formatNotice = null },
            title = { Text("系统还挂载着 U 盘", fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text("当前挂载卷：", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text(formatNotice!!, fontSize = 12.sp, color = TextDim, lineHeight = 16.sp)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "U 盘只要还被系统挂着，就不能直写原始扇区：内核缓存和直写会打架，格式化可能损坏盘。请先到系统设置里对两个卷都点“安全移除/卸载”，再回来点重新检测。",
                        color = WarnOrange, fontSize = 12.sp, lineHeight = 17.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    formatNotice = null
                    try { ctx.startActivity(Intent(Settings.ACTION_MEMORY_CARD_SETTINGS)) }
                    catch (_: Throwable) { try { ctx.startActivity(Intent(Settings.ACTION_SETTINGS)) } catch (_: Throwable) {} }
                }) { Text("去安全移除") }
            },
            dismissButton = { TextButton(onClick = { formatNotice = null; recheck() }) { Text("我已卸载，重新检测") } }
        )
    }
}

@Composable
private fun CardBox(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18)).background(SurfaceDark)
            .border(1.dp, BorderSoft, RoundedCornerShape(18)).padding(14.dp),
        content = content
    )
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, fontSize = 11.sp, color = TextDim, modifier = Modifier.width(64.dp))
        Text(value, fontSize = 11.sp, color = TextMain, modifier = Modifier.weight(1f), lineHeight = 16.sp)
    }
}

@Composable
private fun WriteConfirmDialog(
    deviceName: String,
    capacity: UsbCapacity?,
    imageName: String,
    imageSize: Long,
    verify: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    var checked by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("确认原始写入？", fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text("目标 U 盘：$deviceName", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                if (capacity != null) Text("容量：${capacity.bytes.toSizeText()} · 逻辑扇区 ${capacity.blockSize} 字节", fontSize = 12.sp, color = TextDim)
                Spacer(Modifier.height(8.dp))
                Text("镜像：$imageName", fontSize = 13.sp)
                Text("大小：${imageSize.toSizeText()}${if (verify) " · 写后校验" else " · 不校验"}", fontSize = 12.sp, color = TextDim)
                Spacer(Modifier.height(10.dp))
                Text(
                    "这会覆盖 U 盘从第 0 扇区开始的全部镜像大小范围，U 盘原有分区和数据会被破坏。",
                    color = WarnOrange, fontSize = 12.sp, lineHeight = 17.sp
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "原始写盘不需要先格式化：镜像会直接把分区表一起写进去。如果你只是想把 U 盘恢复成常用格式，请返回使用下面的“格式化 U 盘”。",
                    color = TextDim, fontSize = 11.sp, lineHeight = 16.sp
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = checked, onCheckedChange = { checked = it })
                    Text("我已备份/确认 U 盘数据不再需要", fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = checked) { Text("确认写入", color = WarnOrange) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun FormatConfirmDialog(
    deviceName: String,
    capacity: UsbCapacity?,
    fs: UsbFs,
    table: UsbPartTable,
    label: String,
    onLabel: (String) -> Unit,
    cluster: Int,
    onCluster: (Int) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    var checked by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("确认格式化 ${fs.title}？", fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text("目标 U 盘：$deviceName", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                if (capacity != null) Text("容量：${capacity.bytes.toSizeText()}", fontSize = 12.sp, color = TextDim)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = label,
                    onValueChange = onLabel,
                    label = { Text("卷标（FAT 最多 11 个字符）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (fs == UsbFs.FAT32) {
                    Spacer(Modifier.height(8.dp))
                    Text("簇大小", fontSize = 12.sp, color = TextDim)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0 to "自动", 8 to "4K", 16 to "8K", 32 to "16K", 64 to "32K").forEach { (sec, name) ->
                            FilterChip(
                                selected = cluster == sec,
                                onClick = { onCluster(sec) },
                                label = { Text(name, fontSize = 11.sp) }
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "会清空整个 U 盘并重建 ${table.title} + ${fs.title} 单分区，原有数据全部丢失。卷标会按文件系统规则保存；簇大小自动按容量选择。",
                    color = WarnOrange, fontSize = 12.sp, lineHeight = 17.sp
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = checked, onCheckedChange = { checked = it })
                    Text("我已确认 U 盘数据不再需要", fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = checked) { Text("确认格式化", color = WarnOrange) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
