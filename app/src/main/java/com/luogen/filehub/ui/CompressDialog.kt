package com.luogen.filehub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.ArchiveUtil
import com.luogen.filehub.model.FileItem
import com.luogen.filehub.model.nameNoExt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 压缩对话框：选格式 → 可选加密（只有 ZIP 支持）→ 选加密算法 → 设密码 → 选保存位置。
 * 默认不加密，直接点“选择保存位置”就是普通 zip。
 */
@Composable
fun CompressDialog(
    items: List<FileItem>,
    startDir: String,
    onDismiss: () -> Unit,
    onFinished: (String) -> Unit,
    onView: (String) -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    var format by remember { mutableStateOf("zip") }
    var encrypt by remember { mutableStateOf(false) }
    var aes by remember { mutableStateOf(true) }
    var pwd by remember { mutableStateOf("") }
    var pwd2 by remember { mutableStateOf("") }
    var name by remember { mutableStateOf(defaultArchiveName(items)) }
    var err by remember { mutableStateOf<String?>(null) }
    var showDest by remember { mutableStateOf(false) }
    var prog by remember { mutableStateOf<Prog?>(null) }
    var doneMsg by remember { mutableStateOf<String?>(null) }
    var donePath by remember { mutableStateOf("") }

    val canEncrypt = format == "zip"
    LaunchedEffect(format) { if (!canEncrypt) encrypt = false else Unit }

    fun extFor(f: String) = if (f == "tar.gz") "tar.gz" else f

    fun doCompress(destDir: String) {
        err = null
        val base = name.trim().ifEmpty { defaultArchiveName(items) }
        val suffix = extFor(format)
        val out = uniqueTarget(File(destDir), "$base.$suffix")
        scope.launch {
            prog = Prog("正在压缩 ${items.size} 项", null, "准备中…")
            val r = withContext(Dispatchers.IO) {
                ArchiveUtil.compress(
                    files = items.map { File(it.path) },
                    out = out,
                    format = format,
                    password = if (encrypt && canEncrypt) pwd else null,
                    aes = aes
                ) { d, t, n ->
                    prog = Prog("正在压缩 ${items.size} 项", if (t > 0) d.toFloat() / t else null, n)
                }
            }
            prog = null
            if (r.ok) {
                doneMsg = r.message.ifBlank { "压缩完成" }
                donePath = out.absolutePath
                onFinished(r.message)
            } else {
                err = r.message
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(22.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.FolderZip, null, tint = BrandBlue, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("压缩 ${items.size} 项", fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
                Text("压缩格式", fontSize = 12.sp, color = TextDim)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "zip" to "ZIP",
                        "7z" to "7Z",
                        "tar" to "TAR",
                        "tar.gz" to "TAR.GZ"
                    ).forEach { (v, label) ->
                        FilterChip(
                            selected = format == v,
                            onClick = { format = v },
                            label = { Text(label, fontSize = 12.sp) }
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    when (format) {
                        "zip" -> "ZIP：兼容性最好，Windows、手机自带解压都认，支持设置密码。"
                        "7z" -> "7Z：压缩率最高、体积最小。7Z 格式本身有加密，但能生成 7z 的库不支持写密码，所以这里生成的是不带密码的 7z。"
                        "tar" -> "TAR：只打包不压缩，体积基本不变，适合保留原始大小，不支持密码。"
                        else -> "TAR.GZ：Linux/服务器上最常见，压缩率中等，不支持密码。"
                    },
                    fontSize = 11.sp, color = TextDim
                )

                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Lock, null, tint = if (canEncrypt) WarnAmber else TextDim, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("加密压缩", fontSize = 13.sp, color = if (canEncrypt) TextMain else TextDim)
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = encrypt && canEncrypt,
                        enabled = canEncrypt,
                        onCheckedChange = { encrypt = it },
                        modifier = Modifier.height(28.dp)
                    )
                }
                if (!canEncrypt) {
                    Text("当前格式不支持设密码，需要密码请选 ZIP。", fontSize = 11.sp, color = TextDim)
                }

                if (encrypt && canEncrypt) {
                    Spacer(Modifier.height(8.dp))
                    Text("加密算法", fontSize = 12.sp, color = TextDim)
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = aes,
                            onClick = { aes = true },
                            label = { Text("AES-256（推荐）", fontSize = 12.sp) }
                        )
                        FilterChip(
                            selected = !aes,
                            onClick = { aes = false },
                            label = { Text("ZipCrypto（老式）", fontSize = 12.sp) }
                        )
                    }
                    Text(
                        if (aes) "AES-256：WinRAR、7-Zip、Bandizip、手机常用解压工具都能打开，安全性最高，密码难破解。"
                        else "ZipCrypto：只适合很老的系统和老设备，强度弱、容易被暴力破解，除非老设备打不开才选它。",
                        fontSize = 11.sp, color = TextDim
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = pwd,
                        onValueChange = { pwd = it; err = null },
                        singleLine = true,
                        label = { Text("密码") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = pwd2,
                        onValueChange = { pwd2 = it; err = null },
                        singleLine = true,
                        label = { Text("再输一次密码") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "这个密码一定要记住：丢了密码谁也解不开（本应用也不保存密码）。",
                        fontSize = 11.sp, color = WarnAmber
                    )
                }

                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; err = null },
                    singleLine = true,
                    label = { Text("压缩包文件名") },
                    suffix = { Text(".${extFor(format)}", fontSize = 12.sp, color = TextDim) },
                    modifier = Modifier.fillMaxWidth()
                )

            }
            err?.let {
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(DangerRed.copy(alpha = 0.10f), RoundedCornerShape(10))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.Info, null, tint = DangerRed, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(it, color = DangerRed, fontSize = 12.sp)
                }
            }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when {
                    name.isBlank() -> err = "文件名不能为空"
                    encrypt && canEncrypt && pwd.isEmpty() -> err = "开启了加密，请先输入密码"
                    encrypt && canEncrypt && pwd2.isEmpty() -> err = "请再输一次密码确认（两遍必须一样）"
                    encrypt && canEncrypt && pwd != pwd2 -> err = "两次输入的密码不一样，请检查后重新输入"
                    else -> { err = null; showDest = true }
                }
            }) { Text("选择保存位置") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )

    doneMsg?.let { msg ->
        AlertDialog(
            onDismissRequest = { doneMsg = null; onDismiss() },
            shape = RoundedCornerShape(22.dp),
            title = { Text("压缩完成") },
            text = {
                Column {
                    Text(msg, fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    Text(donePath, fontSize = 11.sp, color = TextDim)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val p = donePath
                    doneMsg = null
                    onView(p)
                    onDismiss()
                }) { Text("查看压缩包") }
            },
            dismissButton = {
                TextButton(onClick = { doneMsg = null; onDismiss() }) { Text("知道了") }
            }
        )
    }

    if (showDest) {
        DestPickerDialog(
            title = "压缩包保存到",
            startDir = startDir,
            onDismiss = { showDest = false },
            onPick = { dest ->
                showDest = false
                doCompress(dest)
            }
        )
    }

    prog?.let { ProgressDialog(it.title, it.progress, it.msg) }
}

private fun defaultArchiveName(items: List<FileItem>): String {
    val first = items.firstOrNull() ?: return "压缩包"
    return if (items.size == 1) nameNoExt(first.name).ifEmpty { "压缩包" } else "压缩包"
}

private fun uniqueTarget(dir: File, name: String): File {
    if (!dir.exists()) dir.mkdirs()
    var out = File(dir, name)
    val dot = name.lastIndexOf('.')
    val base = if (dot > 0) name.substring(0, dot) else name
    val ext = if (dot > 0) name.substring(dot) else ""
    var i = 1
    while (out.exists()) {
        out = File(dir, "${base}_$i$ext")
        i++
    }
    return out
}
