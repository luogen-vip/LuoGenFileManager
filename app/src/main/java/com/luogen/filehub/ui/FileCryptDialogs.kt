package com.luogen.filehub.ui

import android.media.MediaScannerConnection
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.CryptIndex
import com.luogen.filehub.data.FileCrypt
import com.luogen.filehub.model.FileItem
import com.luogen.filehub.model.nameNoExt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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

private fun uniqueFile(dir: File, name: String): File {
    var f = File(dir, name)
    if (!f.exists()) return f
    val dot = name.lastIndexOf('.')
    val stem = if (dot > 0) name.substring(0, dot) else name
    val ext = if (dot > 0) name.substring(dot) else ""
    var i = 1
    while (f.exists()) {
        f = File(dir, "$stem ($i)$ext")
        i++
    }
    return f
}

/**
 * 加密结果放哪：
 * - 只选 1 个文件：父目录下建同名文件夹（重名自动加 1、2），加密文件放里面
 * - 选多个：统一放一个「加密结果 时间」文件夹，全在一起，不会散落找不到
 */
fun encryptDestDir(files: List<File>): File {
    if (files.isEmpty()) return File("/")
    if (files.size == 1) {
        val src = files[0]
        val parent = src.parentFile ?: File("/")
        return uniqueFolder(parent, nameNoExt(src.name).ifBlank { "加密文件" })
    }
    val parents = files.mapNotNull { it.parentFile?.absolutePath }.distinct()
    val base = if (parents.size == 1) File(parents[0]) else
        File(android.os.Environment.getExternalStorageDirectory(), "Download")
    val stamp = SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.CHINA).format(Date())
    val dir = File(base, "加密结果 $stamp")
    dir.mkdirs()
    return dir
}

/** 选中若干文件 → 加密成 .lgc */
@Composable
fun EncryptFilesDialog(items: List<FileItem>, onDismiss: () -> Unit, onFinished: (String, String) -> Unit) {
    val ctx = LocalContext.current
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
                    if (files.size == 1)
                        "用一个密码把这个文件加密成 .lgc，原文件不动。\n加密结果会放进和它同名的文件夹里。"
                    else
                        "用一个密码把这 ${files.size} 个文件加密成 .lgc，原文件不动。\n" +
                            "加密结果会统一放进同一个「加密结果」文件夹，方便你找到。",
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
                    LinearProgressIndicator(progress = { prog.first }, modifier = Modifier.fillMaxWidth())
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
                    items.any { it.isDir || File(it.path).isDirectory } -> err = "文件夹不能单独加密，先压成压缩包再加密"
                    files.isEmpty() -> err = "没有可加密的文件"
                    pwd.isEmpty() -> err = "请先输入密码"
                    pwd.length < 4 -> err = "密码太短，至少 4 位"
                    pwd2.isEmpty() -> err = "请再输一次密码确认"
                    pwd != pwd2 -> err = "两次输入的密码不一样"
                    else -> {
                        err = null
                        busy = true
                        scope.launch {
                            val srcs = files.map { File(it.path) }
                            val destDir = withContext(Dispatchers.IO) { encryptDestDir(srcs) }
                            var ok = 0
                            var fail = ""
                            val made = ArrayList<File>()
                            srcs.forEachIndexed { idx, src ->
                                prog = (idx.toFloat() / srcs.size) to src.name
                                val r = withContext(Dispatchers.IO) {
                                    try {
                                        val out = uniqueFile(destDir, src.name + "." + FileCrypt.EXT)
                                        FileCrypt.encrypt(src, out, pwd) { d, total ->
                                            if (total > 0) prog = (idx + d.toFloat() / total) / srcs.size to src.name
                                        }
                                        made.add(out)
                                        null
                                    } catch (t: Throwable) {
                                        t.message ?: "加密失败"
                                    }
                                }
                                if (r == null) ok++ else fail = r
                            }
                            if (made.isNotEmpty()) CryptIndex.addAll(made.map { it.absolutePath })
                            // 让系统媒体库也认识这些新文件，搜索结果里才有真实大小
                            if (made.isNotEmpty()) {
                                try {
                                    MediaScannerConnection.scanFile(
                                        ctx, made.map { it.absolutePath }.toTypedArray(), null, null
                                    )
                                } catch (_: Throwable) { }
                            }
                            busy = false
                            prog = 1f to ""
                            if (ok > 0) {
                                onFinished(
                                    "已加密 $ok 个文件" + (if (fail.isNotEmpty()) "，$fail" else ""),
                                    destDir.absolutePath
                                )
                            } else {
                                err = "加密失败：$fail"
                            }
                        }
                    }
                }
            }) { Text(if (busy) "正在加密…" else "开始加密") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("取消") } }
    )
}

/** 加密完成：告诉你在哪，能直接去看 */
@Composable
fun EncryptDoneDialog(msg: String, dir: String, onView: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(22.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.CheckCircle, null, tint = BrandBlue, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("加密完成", fontSize = 16.sp)
            }
        },
        text = {
            Column {
                Text(msg, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Text("加密结果在这里：", fontSize = 11.sp, color = TextDim)
                Text(dir, fontSize = 11.sp, color = TextDim, maxLines = 3)
            }
        },
        confirmButton = { TextButton(onClick = onView) { Text("去查看") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("知道了") } }
    )
}

/** 点开 .lgc：要密码 → 解到缓存 → 交给正常打开流程 */
@Composable
fun DecryptDialog(item: FileItem, onDismiss: () -> Unit, onOpened: (File) -> Unit) {
    val ctx = LocalContext.current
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
                        if (r == null) err = "密码不正确，再试一次" else onOpened(r)
                    }
                }
            }) { Text(if (busy) "正在验证…" else "确定") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("取消") } }
    )
}
