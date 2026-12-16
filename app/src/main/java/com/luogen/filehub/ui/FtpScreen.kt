package com.luogen.filehub.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Environment
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.FtpClientRecord
import com.luogen.filehub.data.FtpManager
import com.luogen.filehub.data.FtpSettings
import com.luogen.filehub.data.Prefs
import com.luogen.filehub.model.toFullTime
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FtpScreen(ctx: Context, nav: NavStack) {
    var cfg by remember { mutableStateOf(FtpManager.settings(ctx)) }
    var portText by remember { mutableStateOf(cfg.port.toString()) }
    var user by remember { mutableStateOf(cfg.user) }
    var pass by remember { mutableStateOf(cfg.pass) }
    // 这个密码是本地 FTP 用的一次性口令，默认明文显示；看得见、能复制，才不会出现“随机 12 位却完全不知道是什么”。
    var showPass by remember { mutableStateOf(true) }
    var anon by remember { mutableStateOf(cfg.anonymous) }
    var readOnly by remember { mutableStateOf(cfg.readOnly) }
    var rootWhole by remember { mutableStateOf(cfg.root != Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath) }
    var toast by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val running = FtpManager.running
    val address = FtpManager.address
    val clients = FtpManager.clients

    fun copyFtpText(label: String, value: String) {
        try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(label, value))
            toast = "$label 已复制"
        } catch (_: Throwable) {
            toast = "复制失败，请长按输入框手动复制"
        }
    }

    // 开着 FTP 时每 2 秒校一次地址：换 Wi‑Fi/热点后 IP 变了，界面要和电脑实际能连的地址一致
    LaunchedEffect(running) {
        while (running) {
            FtpManager.refreshAddress()
            kotlinx.coroutines.delay(2000)
        }
    }

    // 共享范围修改要立即生效：运行中直接用新配置重启监听端口，旧连接会断开
    fun applyRoot(whole: Boolean) {
        if (whole == rootWhole) return
        rootWhole = whole
        val root = if (whole) Environment.getExternalStorageDirectory().absolutePath
        else Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath
        val s = FtpSettings(
            port = portText.toIntOrNull()?.takeIf { it in 1024..65535 } ?: cfg.port,
            user = user.ifBlank { cfg.user },
            pass = pass,
            anonymous = anon,
            readOnly = readOnly,
            root = root
        )
        cfg = s
        if (FtpManager.running) {
            busy = true
            val err = FtpManager.applySettings(ctx, s)
            busy = false
            toast = err ?: if (whole) "已切换为整个内部存储。电脑端请断开后重新连接，即可看到全部内容。"
            else "已切换为仅 Download 文件夹。电脑端请断开后重新连接，只能看到下载内容。"
        } else {
            Prefs.setFtpSettings(ctx, s)
            toast = if (whole) "共享范围已设为整个内部存储，开启 FTP 后生效"
            else "共享范围已设为仅 Download 文件夹，开启 FTP 后生效"
        }
    }

    /** 输入即保存：手动改完密码后直接清后台/重进，也不会回到上一次的随机密码。 */
    fun saveDraft() {
        if (FtpManager.running) return
        val root = if (rootWhole) Environment.getExternalStorageDirectory().absolutePath
        else Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath
        Prefs.saveFtpDraft(ctx, FtpSettings(
            port = portText.toIntOrNull()?.takeIf { it in 1024..65535 } ?: cfg.port,
            user = user,
            pass = pass,
            anonymous = anon,
            readOnly = readOnly,
            root = root
        ))
    }

    Scaffold(
        containerColor = BgDeep,
        topBar = {
            Column(Modifier.background(SurfaceDark)) {
                TopAppBar(
                    title = {
                        Column {
                            Text("FTP 无线传输", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = TextMain)
                            Text(if (running) "正在运行 · 同一 WiFi 下电脑可直接访问" else "未开启", fontSize = 11.sp, color = TextDim)
                        }
                    },
                    navigationIcon = { IconButton(onClick = { nav.pop() }) { Icon(Icons.Filled.ArrowBack, null, tint = TextMain) } },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = SurfaceDark)
                )
            }
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp)
        ) {
            // 状态卡
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18)).background(SurfaceDark)
                    .border(1.dp, BorderSoft, RoundedCornerShape(18)).padding(16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Wifi, null, tint = if (running) GoodGreen else TextDim, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (running) "FTP 正在运行" else "FTP 未开启", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextMain)
                }
                if (running) {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(address, color = BrandBlue, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f), maxLines = 1)
                        IconButton(onClick = {
                            try {
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("ftp", address))
                                toast = "地址已复制"
                            } catch (_: Throwable) {}
                        }) { Icon(Icons.Filled.ContentCopy, null, tint = TextDim) }
                    }
                    Text(
                        "电脑资源管理器地址栏输入：${address}\n用户名：${if (anon) "anonymous（匿名）" else user}    密码：${if (anon) "任意" else pass}\n端口：${cfg.port}    根目录：${cfg.root}",
                        color = TextDim, fontSize = 11.sp
                    )
                } else {
                    Text("开启后通知栏会常驻显示地址；切后台、小窗都不会断开，只要不手动停止就一直能访问。", color = TextDim, fontSize = 11.sp)
                }
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = {
                        if (running) {
                            FtpManager.stop(ctx)
                            toast = "已停止 FTP"
                        } else {
                            val port = portText.toIntOrNull()
                            when {
                                port == null || port !in 1024..65535 -> toast = "端口要填 1024–65535 之间的数字"
                                !anon && user.isBlank() -> toast = "请填写用户名，或开启匿名访问"
                                !anon && pass.isBlank() -> toast = "请填写密码，或开启匿名访问"
                                else -> {
                                    val root = if (rootWhole) Environment.getExternalStorageDirectory().absolutePath
                                    else Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath
                                    val s = FtpSettings(port, user.ifBlank { "luogen" }, pass, anon, readOnly, root)
                                    val err = FtpManager.start(ctx, s)
                                    cfg = s
                                    toast = err ?: "FTP 已开启，通知栏会显示地址"
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = if (running) DangerRed else BrandBlue)
                ) { Text(if (running) "停止 FTP" else "开启 FTP") }
            }

            Spacer(Modifier.height(14.dp))

            // 设置
            Text("设置", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = TextMain)
            Spacer(Modifier.height(8.dp))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18)).background(SurfaceDark).padding(14.dp)) {
                OutlinedTextField(
                    value = portText, onValueChange = {
                        portText = it.filter { c -> c.isDigit() }.take(5)
                        saveDraft()
                    },
                    label = { Text("端口（默认 2121）") }, singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(), enabled = !running
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = user, onValueChange = { user = it; saveDraft() }, label = { Text("用户名") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = !running && !anon
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = pass, onValueChange = { pass = it; saveDraft() }, label = { Text("密码（随机生成，可修改）") },
                    singleLine = true,
                    visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPass = !showPass }) {
                            Icon(
                                if (showPass) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                if (showPass) "隐藏密码" else "显示密码",
                                tint = TextDim
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(), enabled = !running && !anon
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { copyFtpText("FTP 密码", pass) }, enabled = pass.isNotBlank()) {
                        Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("复制密码", fontSize = 12.sp)
                    }
                    TextButton(
                        onClick = {
                            pass = Prefs.newFtpPassword()
                            showPass = true
                            saveDraft()
                            toast = "已生成新的 12 位随机密码；开启 FTP 后电脑端使用这个密码"
                        },
                        enabled = !running && !anon
                    ) {
                        Icon(Icons.Filled.Refresh, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("重新生成", fontSize = 12.sp)
                    }
                }
                Text(
                    "密码默认明文显示，方便在同一 WiFi 的电脑上输入；修改会立即自动保存。" +
                        "FTP 运行中请先停止再改密码，重新开启后立即按新密码校验。",
                    fontSize = 10.sp, color = TextDim
                )
                Spacer(Modifier.height(6.dp))
                SwitchRow("允许匿名访问（anonymous，不输密码）", anon, enabled = !running) { anon = it; saveDraft() }
                SwitchRow("只读模式（电脑只能下载，不能改手机文件）", readOnly, enabled = !running) { readOnly = it; saveDraft() }
                Spacer(Modifier.height(6.dp))
                Text("共享范围（运行中也能切换，切换后电脑需重新连接）", fontSize = 12.sp, color = TextDim)
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().clickable { applyRoot(true) }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = rootWhole, onClick = { applyRoot(true) })
                        Text("整个内部存储", fontSize = 13.sp, color = TextMain, modifier = Modifier.weight(1f))
                    }
                    Row(
                        Modifier.fillMaxWidth().clickable { applyRoot(false) }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = !rootWhole, onClick = { applyRoot(false) })
                        Text("仅 Download 文件夹", fontSize = 13.sp, color = TextMain, modifier = Modifier.weight(1f))
                    }
                    if (running) {
                        Text("当前共享根目录：${cfg.root}", fontSize = 10.sp, color = TextDim)
                    }
                }
                Text("提示：手机和电脑要连同一个 WiFi；电脑防火墙如拦截，允许“专用网络”即可。", fontSize = 10.sp, color = TextDim)
            }

            Spacer(Modifier.height(14.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("连接过的设备", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = TextMain)
                Spacer(Modifier.weight(1f))
                if (clients.isNotEmpty()) {
                    Text("清除离线", fontSize = 12.sp, color = BrandBlue, modifier = Modifier.clickable { FtpManager.clearOffline() })
                }
            }
            Spacer(Modifier.height(8.dp))
            if (clients.isEmpty()) {
                Text("还没有设备连接。电脑连上后会显示 IP、连接时间、在线状态。", fontSize = 11.sp, color = TextDim)
            } else {
                clients.forEach { c -> ClientRow(c, onDelete = { FtpManager.deleteClient(c.id) }) }
            }
            Text(
                "说明：FTP 协议本身不携带设备型号，系统名称只能显示为 IP；在线状态和最后一次活动时间实时更新。",
                fontSize = 10.sp, color = TextDim, modifier = Modifier.padding(top = 8.dp)
            )
            Spacer(Modifier.height(30.dp))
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

@Composable
private fun SwitchRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 12.sp, color = if (enabled) TextMain else TextDim, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun ClientRow(c: FtpClientRecord, onDelete: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(12)).background(SurfaceDark)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(8.dp).clip(RoundedCornerShape(50))
                .background(if (c.online) GoodGreen else TextDim)
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(c.ip, fontSize = 13.sp, color = TextMain, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                (if (c.online) "在线" else "离线") + " · 连接于 " + c.connectedAt.toFullTime() + " · 最后活动 " + c.lastSeen.toFullTime(),
                fontSize = 10.sp, color = TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        if (!c.online) {
            IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, null, tint = TextDim, modifier = Modifier.size(18.dp)) }
        }
    }
}
