package com.luogen.filehub.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.KeystoreView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val KEY_ALIAS = Color(0xFF0F766E)
private val KEY_OK = Color(0xFF15803D)
private val KEY_WARN = Color(0xFFB45309)
private val KEY_BAD = DangerRed

/** 密钥库 / 证书仓库只读预览：密码只在内存里用，不保存、不导出私钥 */
@Composable
fun KeystoreViewerScreen(nav: NavStack, path: String) {
    val f = remember(path) { File(path) }
    var result by remember(path) { mutableStateOf<KeystoreView.Result?>(null) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    var loading by remember(path) { mutableStateOf(true) }
    var storePass by remember(path) { mutableStateOf("") }
    var keyPass by remember(path) { mutableStateOf("") }
    var storePassUsed by remember(path) { mutableStateOf("") }
    var keyPassUsed by remember(path) { mutableStateOf("") }
    var keyRetry by remember(path) { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val isDebugKeystore = f.name.equals("debug.keystore", ignoreCase = true)

    fun load(storeRaw: String, keyRaw: String) {
        // 输入法/粘贴常带首尾空格，密钥库口令基本不会以空格结尾；不去掉会一直判“密码错误”
        val store = storeRaw.trim()
        val key = keyRaw.trim()
        loading = true
        error = null
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                try { KeystoreView.parse(f, store, key) }
                catch (t: Throwable) { KeystoreView.ParseResult.Err("读取失败：${t.message ?: "未知原因"}", false, emptyList()) }
            }
            when (r) {
                is KeystoreView.ParseResult.Ok -> {
                    result = r.data
                    storePassUsed = store
                    keyPassUsed = key
                }
                is KeystoreView.ParseResult.Err -> {
                    result = null
                    error = r.message
                }
            }
            loading = false
        }
    }

    LaunchedEffect(path) {
        // 还没输入密码时只静默试一次：标准 debug.keystore 试默认口令 android，
        // 其它密钥库试空密码。空密码/默认口令能打开就直接显示；打不开也只显示密码面板，
        // 不能在用户还没输入前就红字报“密码不正确”，那会让人以为自己刚输错了。
        val auto = if (isDebugKeystore) "android" else ""
        if (isDebugKeystore) storePass = auto
        loading = true
        error = null
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                try { KeystoreView.parse(f, auto, "") }
                catch (_: Throwable) { null }
            }
            if (r is KeystoreView.ParseResult.Ok) result = r.data
            else { result = null; error = null }
            loading = false
        }
    }
    BackHandler { nav.pop() }

    Column(
        Modifier.fillMaxSize().background(Color(0xFFF7F9FC))
    ) {
        Row(
            Modifier.fillMaxWidth().background(SurfaceDark).padding(start = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { nav.pop() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = TextMain)
            }
            Column(Modifier.weight(1f)) {
                Text("密钥库预览", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                Text(
                    f.name + " · " + sizeText(f.length()),
                    fontSize = 11.sp, color = TextDim, maxLines = 1
                )
            }
        }
        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = BrandBlue)
            }
            return@Column
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)
        ) {
            WarningCard()
            result?.let { r ->
                SummaryCard(r)
                if (r.entries.any { it.keyNote.contains("不匹配") }) {
                    KeyPasswordRetry(
                        value = keyRetry,
                        onChange = { keyRetry = it },
                        onRetry = { load(storePassUsed, keyRetry) }
                    )
                }
                r.entries.forEachIndexed { i, e -> EntryCard(i + 1, e) }
                Spacer(Modifier.height(20.dp))
                Text(
                    "以上信息来自文件本身；没有做公共 CA 信任链校验。证书过期、自签名、证书链不连续会在对应位置标出。",
                    fontSize = 12.sp, color = TextDim, lineHeight = 18.sp
                )
            } ?: PasswordPanel(
                error = error,
                debugKeystore = isDebugKeystore,
                store = storePass,
                key = keyPass,
                onStore = { storePass = it },
                onKey = { keyPass = it },
                onLoad = { load(storePass, keyPass) },
                onEmpty = { load("", "") }
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun WarningCard() {
    Surface(
        color = Color(0xFFFEF2F2),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(14.dp)) {
            Text("这是签名密钥库，务必保存好", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = KEY_BAD)
            Spacer(Modifier.height(6.dp))
            Text(
                "里面可能有私钥。泄露文件或密码，别人可能冒用你的身份给 APK 签名。不要把文件、密码或截图发给别人；本页只读预览，不会导出私钥，也不会修改原文件。",
                fontSize = 12.sp, color = TextMain, lineHeight = 18.sp
            )
        }
    }
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun SummaryCard(r: KeystoreView.Result) {
    Surface(color = Color.White, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text("仓库信息", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
            Spacer(Modifier.height(8.dp))
            InfoRow("类型", r.storeType)
            InfoRow("安全提供程序", r.provider)
            InfoRow("记录数", "${r.entryCount} 条")
            InfoRow("密码", if (r.usedEmptyPassword) "空密码 / 无需密码即可读取" else "已用输入的密码读取")
            InfoRow("完整性", "已通过密码校验（能打开说明摘要/密码匹配）")
            r.notes.forEach {
                Spacer(Modifier.height(8.dp))
                Text(it, fontSize = 12.sp, color = TextDim, lineHeight = 18.sp)
            }
        }
    }
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun KeyPasswordRetry(value: String, onChange: (String) -> Unit, onRetry: () -> Unit) {
    Surface(color = Color(0xFFFFFBEB), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text("有私钥条目的密码不匹配", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = KEY_WARN)
            Text("证书信息已经显示；如果要知道私钥算法/格式，可以输入该别名的私钥密码再读一次。", fontSize = 12.sp, color = TextDim)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = value,
                onValueChange = onChange,
                label = { Text("私钥 / 别名密码（可留空）") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Button(onClick = onRetry, colors = ButtonDefaults.buttonColors(containerColor = BrandBlue)) {
                Text("重新读取私钥")
            }
        }
    }
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun EntryCard(index: Int, e: KeystoreView.EntryInfo) {
    Surface(color = Color.White, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text("条目 $index · ${e.alias}", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = KEY_ALIAS)
            Spacer(Modifier.height(4.dp))
            InfoRow("条目类型", e.type)
            if (e.keyAlgorithm.isNotBlank()) InfoRow("密钥算法", e.keyAlgorithm)
            if (e.keyFormat.isNotBlank()) InfoRow("密钥格式", e.keyFormat)
            if (e.keyNote.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    e.keyNote,
                    fontSize = 12.sp,
                    color = if (e.keyNote.contains("不匹配")) KEY_BAD else KEY_OK,
                    lineHeight = 18.sp
                )
            }
            if (e.chainNote.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(e.chainNote, fontSize = 12.sp, color = KEY_BAD, lineHeight = 18.sp)
            }
            if (e.certs.isEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("这个条目没有可读的 X.509 证书。", fontSize = 12.sp, color = TextDim)
            }
            e.certs.forEachIndexed { i, c ->
                Spacer(Modifier.height(12.dp))
                Text("证书 ${i + 1} / ${e.certs.size}", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = TextDim)
                CertBlock(c)
            }
        }
    }
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun CertBlock(c: KeystoreView.CertInfo) {
    Column(Modifier.fillMaxWidth()) {
        InfoRow("状态", c.status, if (c.status == "有效期内") KEY_OK else if (c.status == "已过期") KEY_BAD else KEY_WARN)
        InfoRow("证书版本", c.version)
        InfoRow("主题", c.subject)
        InfoRow("颁发者", c.issuer)
        InfoRow("序列号", c.serial, mono = true)
        InfoRow("生效时间", c.notBefore)
        InfoRow("到期时间", c.notAfter)
        InfoRow("签名算法", c.sigAlg + if (c.sigOid.isNotBlank()) "（${c.sigOid}）" else "")
        InfoRow("公钥", c.publicKey)
        InfoRow("SHA-1", c.sha1, mono = true)
        InfoRow("SHA-256", c.sha256, mono = true)
        if (c.san.isNotBlank()) InfoRow("备用名称", c.san)
        if (c.keyUsage.isNotBlank()) InfoRow("密钥用途", c.keyUsage)
        if (c.extendedUsage.isNotBlank()) InfoRow("扩展用途", c.extendedUsage)
        InfoRow("基本约束", c.basicConstraints)
        if (c.chainNote.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(c.chainNote, fontSize = 12.sp, color = KEY_WARN, lineHeight = 18.sp)
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String, color: Color = TextMain, mono: Boolean = false) {
    if (value.isBlank()) return
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.Top) {
        Text(label, fontSize = 12.sp, color = TextDim, modifier = Modifier.width(78.dp))
        SelectionContainer(Modifier.weight(1f)) {
            Text(
                value,
                fontSize = 12.sp,
                color = color,
                fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
                lineHeight = 17.sp
            )
        }
    }
}

@Composable
private fun PasswordPanel(
    error: String?,
    debugKeystore: Boolean,
    store: String,
    key: String,
    onStore: (String) -> Unit,
    onKey: (String) -> Unit,
    onLoad: () -> Unit,
    onEmpty: () -> Unit
) {
    Surface(color = Color.White, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text("需要密码或无法读取", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
            Spacer(Modifier.height(6.dp))
            Text(
                error ?: "这个密钥库可能设置了仓库密码。密码只用于本次内存解析，不会保存到磁盘。",
                fontSize = 12.sp, color = if (error == null) TextDim else KEY_BAD, lineHeight = 18.sp
            )
            if (debugKeystore) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "这是 debug.keystore：标准默认仓库密码是 android（7 位），私钥密码通常也是 android；别名是 androiddebugkey。不是手机开机密码。输入时别带首尾空格。",
                    fontSize = 12.sp, color = KEY_WARN, lineHeight = 18.sp
                )
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = store,
                onValueChange = onStore,
                label = { Text("仓库密码（Keystore password）") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = key,
                onValueChange = onKey,
                label = { Text("私钥 / 别名密码（可选，留空=仓库密码）") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onLoad,
                    colors = ButtonDefaults.buttonColors(containerColor = BrandBlue)
                ) { Text("解锁查看") }
                OutlinedButton(onClick = onEmpty) { Text("用空密码重试") }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "JKS/PKCS12 的仓库密码和私钥密码可以不同；如果只错私钥密码，证书信息仍然能显示，只有私钥信息会提示不匹配。",
                fontSize = 11.sp, color = TextDim, lineHeight = 17.sp
            )
        }
    }
}

private fun sizeText(n: Long): String = when {
    n >= 1024L * 1024 -> String.format("%.1f MB", n / 1024.0 / 1024.0)
    n >= 1024L -> String.format("%.1f KB", n / 1024.0)
    else -> "$n B"
}
