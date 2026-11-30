package com.luogen.filehub.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.FileCrypt
import com.luogen.filehub.model.FileItem
import com.luogen.filehub.model.nameNoExt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 点开 .lgc 时挂起的等待解密目标，由 AppRoot 统一弹密码框 */
object CryptUi {
    var target by mutableStateOf<FileItem?>(null)
    var lastError by mutableStateOf<String?>(null)
}

/** 同名文件夹：已存在就加 (1)、(2)… */
fun uniqueFolder(parent: File, base: String): File {
    var f = File(parent, base)
    var i = 1
    while (f.exists()) {
        f = File(parent, "$base ($i)")
        i++
    }
    f.mkdirs()
    return f
}

/** 选中若干文件 → 加密成 .lgc（每个文件放自己的同名文件夹里） */
@Composable
fun EncryptFilesDialog(items: List<FileItem>, onDismiss: () -> Unit, onFinished: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var pwd by remember { mutableStateOf("") }
    var pwd2 by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var prog by remember { mutableStateOf(0f to "") }

    val files = items.filter { File(it.path).isFile }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        shape = RoundedCornerShape(22.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Lock, null, tint = WarnAmber, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("加密 ${files.size} 个文件", fontSize = 17.sp)
            }
        },
        text = {
            Column {
                Text(
                    "用一个密码把这 ${files.size} 个文件加密成 .lgc，原文件不动。" +
                        "\n每个加密文件会放进和它同名的文件夹里。",
                    fontSize = 12.sp, color = TextDim
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = pwd,
                    onValueChange = { pwd = it; err = null },
                    singleLine = true,
                    label = { Text("密码") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = pwd2,
                    onValueChange = { pwd2 = it; err = null },
                    singleLine = true,
                    label = { Text("再输一次密码") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Text("密码一定要记住：丢了谁也解不开（本应用不保存密码）。", fontSize = 11.sp, color = WarnAmber)

                if (busy) {
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(
                        progress = { prog.first },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(prog.second, fontSize = 11.sp, color = TextDim, maxLines = 1)
                }
                err?.let {
                    Spacer(Modifier.height(10.dp))
                    Surface(color = DangerRed.copy(alpha = 0.10f), shape = RoundedCornerShape(10)) {
                        Text(it, color = DangerRed, fontSize = 12.sp, modifier = Modifier.padding(10.dp))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                when {
                    files.isEmpty() -> err = "选中的都不是文件（文件夹不能单独加密，先压成压缩包）"
                    pwd.isEmpty() -> err = "请先输入密码"
                    pwd.length < 4 -> err = "密码太短，至少 4 位"
                    pwd2.isEmpty() -> err = "请再输一次密码确认"
                    pwd != pwd2 -> err = "两次输入的密码不一样"
                    else -> {
                        err = null
                        busy = true
                        scope.launch {
                            var ok = 0
                            var fail = ""
                            files.forEachIndexed { idx, it ->
                                prog = (idx.toFloat() / files.size) to it.name
                                val src = File(it.path)
                                val r = withContext(Dispatchers.IO) {
                                    try {
                                        val folder = uniqueFolder(src.parentFile ?: src, nameNoExt(src.name))
                                        val out = File(folder, src.name + "." + FileCrypt.EXT)
                                        FileCrypt.encrypt(src, out, pwd) { d, total ->
                                            if (total > 0) prog = (idx + d.toFloat() / total) / files.size to it.name
                                        }
                                        null
                                    } catch (t: Throwable) {
                                        t.message ?: "加密失败"
                                    }
                                }
                                if (r == null) ok++ else fail = r
                            }
                            busy = false
                            prog = 1f to ""
                            onFinished(if (ok > 0) "已加密 $ok 个文件" + (if (fail.isNotEmpty()) "，$fail" else "") else "加密失败：$fail")
                        }
                    }
                }
            }) { Text(if (busy) "正在加密…" else "开始加密") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("取消") } }
    )
}

/** 点开 .lgc：要密码 → 解到缓存 → 交给正常打开流程 */
@Composable
fun DecryptDialog(item: FileItem, onDismiss: () -> Unit, onOpened: (File) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var pwd by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        shape = RoundedCornerShape(22.dp),
        title = { Text("这个文件已加密") },
        text = {
            Column {
                Text("「${item.name}」是加密文件，输入密码后才能打开。", fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = pwd,
                    onValueChange = { pwd = it; err = null },
                    singleLine = true,
                    label = { Text("密码") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )
                if (busy) {
                    Spacer(Modifier.height(10.dp))
                    Text("正在解密…", fontSize = 11.sp, color = TextDim)
                }
                err?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = DangerRed, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                if (pwd.isEmpty()) {
                    err = "密码不能为空"
                } else {
                    err = null
                    busy = true
                    scope.launch {
                        val src = File(item.path)
                        val r = withContext(Dispatchers.IO) {
                            try {
                                if (!FileCrypt.verify(src, pwd)) return@withContext null
                                FileCrypt.decryptToTemp(src, ctx.cacheDir, pwd)
                            } catch (t: Throwable) {
                                null
                            }
                        }
                        busy = false
                        if (r == null) {
                            err = "密码不正确，再试一次"
                        } else {
                            onOpened(r)
                        }
                    }
                }
            }) { Text(if (busy) "正在验证…" else "确定") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("取消") } }
    )
}
