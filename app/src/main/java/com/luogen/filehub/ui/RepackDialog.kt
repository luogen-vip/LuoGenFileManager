package com.luogen.filehub.ui

import android.content.Context
import android.os.Environment
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.ApkRepack
import com.luogen.filehub.data.FileOps
import com.luogen.filehub.model.FileItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 改包共存对话框：换包名 / 版本名 / 版本号 / 应用名 → 重签名（v1+v2）→ 另存一个新安装包。
 * 原包不动，新包可以直接和旧版并存安装。
 */
@Composable
fun RepackDialog(
    ctx: Context,
    item: FileItem,
    onDismiss: () -> Unit,
    onMsg: (String) -> Unit,
    onRefresh: () -> Unit,
    onReveal: (File) -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()

    var loading by remember { mutableStateOf(true) }
    var loadErr by remember { mutableStateOf<String?>(null) }
    var apk by remember { mutableStateOf<File?>(null) }
    var innerEntry by remember { mutableStateOf<String?>(null) }
    var oldPkg by remember { mutableStateOf("") }
    var oldSize by remember { mutableStateOf(0L) }

    // 用 TextFieldValue 存包名：点「随机」后把光标挪到末尾，输入框会自动滚到右边，
    // 一眼就能看到改掉的后缀（之前只改尾部、框里显示的还是开头，看着像没变）
    var pkgField by remember { mutableStateOf(TextFieldValue("")) }
    var made by remember { mutableStateOf(emptyList<ApkRepack.Outcome>()) }
    var label by remember { mutableStateOf("") }
    var verName by remember { mutableStateOf("") }
    var verCode by remember { mutableStateOf("") }
    var renameRefs by remember { mutableStateOf(true) }
    var randomKey by remember { mutableStateOf(false) }

    var busy by remember { mutableStateOf(false) }
    val stepFlow = remember { MutableStateFlow("") }
    val step by stepFlow.collectAsState()
    var result by remember { mutableStateOf<ApkRepack.Outcome?>(null) }
    var err by remember { mutableStateOf<String?>(null) }

    // 「随机」要避开已经装在机器上的包名，否则改出来会跟别的 App 撞名
    val installed: (String) -> Boolean = remember {
        { p -> runCatching { ctx.packageManager.getPackageInfo(p, 0) }.isSuccess }
    }

    LaunchedEffect(item.path) {
        val prepared = withContext(Dispatchers.IO) {
            runCatching {
                val src = File(item.path)
                if (isApkContainer(item.path)) {
                    val entry = ApkRepack.baseApkEntry(src)
                        ?: throw IllegalStateException("这个容器里找不到 base 主包，改不了")
                    val dst = File(ctx.cacheDir, "repack-src-${System.currentTimeMillis()}.apk")
                    ApkRepack.extractInner(src, entry, dst)
                    Triple(dst, entry, src)
                } else {
                    Triple(src, null, src)
                }
            }
        }
        prepared.onSuccess { triple ->
            innerEntry = triple.second
            apk = triple.first
            val info = withContext(Dispatchers.IO) { readArchiveInfo(ctx, triple.first) }
            if (info == null) {
                loadErr = "读不出这个安装包的信息（可能已损坏或被加固）"
            } else {
                oldPkg = info.first
                pkgField = TextFieldValue(info.first, TextRange(info.first.length))
                label = info.second
                verName = info.third
                verCode = info.fourth
                oldSize = triple.first.length()
            }
        }.onFailure {
            loadErr = it.message ?: "准备失败"
        }
        loading = false
    }

    // 生成过程中把内容自动滚到底，别让人以为没反应
    LaunchedEffect(busy, result) {
        if (busy || result != null) {
            scroll.animateScrollTo(scroll.maxValue.coerceAtLeast(0))
        }
    }

    fun start() {
        val src = apk ?: return
        val np = pkgField.text.trim()
        if (!ApkRepack.isValidPackage(np)) {
            err = "包名要像 com.example.app 这样，每段字母开头"
            return
        }
        val code = verCode.trim().toLongOrNull()
        if (code == null || code <= 0) {
            err = "版本号要填正整数（比如 1、2、100）"
            return
        }
        err = null
        busy = true
        stepFlow.value = "准备中…"
        scope.launch {
            // 用原文件（容器）所在目录，别用从容器里抽出来的临时包所在目录（那是应用缓存，用户找不到）
            val outDir = withContext(Dispatchers.IO) { outDirFor(File(item.path)) }
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    ApkRepack.run(
                        ctx = ctx,
                        src = src,
                        outDir = outDir,
                        opts = ApkRepack.Options(
                            newPackage = np.takeIf { it != oldPkg },
                            newVersionName = verName.trim().ifBlank { null },
                            newVersionCode = code,
                            newLabel = label.trim().ifBlank { null },
                            renameRefs = renameRefs,
                            randomKey = randomKey,
                            v1 = true
                        ),
                        onStep = { stepFlow.value = it }
                    )
                }
            }
            busy = false
            r.onSuccess {
                made = made + it
                result = it
                onMsg("已生成 ${it.file.name}")
                onRefresh()
            }.onFailure {
                err = it.message ?: "生成失败"
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        shape = RoundedCornerShape(22.dp),
        title = { Text(if (result != null) "生成成功" else "改包共存") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(scroll)) {

                // ---------- 生成完：只显示结果，不再显示表单 ----------
                val r0 = result
                if (r0 != null) {
                    Text(
                        "新包已经写好，点下面「安装」就能装。",
                        fontSize = 13.sp,
                        color = TextMain,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.height(8.dp))
                    Surface(color = SurfaceDark2, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(
                                r0.file.name,
                                fontSize = 12.sp,
                                color = TextMain,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(6.dp))
                            Text("包名：${r0.packageName}", fontSize = 11.sp, color = TextDim)
                            Text("版本：${r0.versionName}（${r0.versionCode}）", fontSize = 11.sp, color = TextDim)
                            Text("应用名：${r0.label}", fontSize = 11.sp, color = TextDim)
                            Text(
                                "大小：${android.text.format.Formatter.formatFileSize(ctx, r0.file.length())}",
                                fontSize = 11.sp, color = TextDim
                            )
                            Text(
                                "签名：${r0.certFingerprint}（${if (r0.signSchemes.isEmpty()) "?" else r0.signSchemes.joinToString("+")} 签名）",
                                fontSize = 11.sp, color = TextDim
                            )
                            Text("位置：${r0.file.absolutePath}", fontSize = 11.sp, color = TextDim)
                            if (r0.warnings.isNotEmpty()) {
                                Spacer(Modifier.height(4.dp))
                                Text(r0.warnings.joinToString("；"), fontSize = 11.sp, color = WarnAmber)
                            }
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = {
                                    val ok = FileOps.installApk(ctx, r0.file.absolutePath)
                                    if (!ok) onMsg("没直接唤起安装器，文件已保存：${r0.file.name}")
                                }) { Text("安装") }
                                TextButton(onClick = {
                                    FileOps.share(
                                        ctx,
                                        listOf(
                                            FileItem(
                                                path = r0.file.absolutePath,
                                                name = r0.file.name,
                                                mime = "application/vnd.android.package-archive"
                                            )
                                        )
                                    )
                                }) { Text("分享") }
                                TextButton(onClick = { onReveal(r0.file) }) { Text("在文件夹中查看") }
                                TextButton(onClick = {
                                    result = null
                                    val np = ApkRepack.suggestPackage(oldPkg, pkgField.text, installed)
                                    pkgField = TextFieldValue(np, TextRange(np.length))
                                }) { Text("再改一个") }
                            }
                        }
                    }
                    if (made.size > 1) {
                        Spacer(Modifier.height(10.dp))
                        Text("本次已生成 ${made.size} 个", fontSize = 12.sp, color = TextDim, fontWeight = FontWeight.Medium)
                        made.forEach { m ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    m.file.name,
                                    fontSize = 11.sp,
                                    color = TextMain,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { onReveal(m.file) }) { Text("定位", fontSize = 11.sp) }
                            }
                        }
                    }
                    return@Column
                }

                // ---------- 表单 ----------
                if (loading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.width(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("正在读安装包…", fontSize = 13.sp, color = TextDim)
                    }
                    return@Column
                }
                loadErr?.let {
                    Text(it, fontSize = 13.sp, color = WarnAmber)
                    return@Column
                }

                Text(
                    item.name,
                    fontSize = 13.sp,
                    color = TextMain,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    (if (innerEntry != null) "来自容器内 $innerEntry · " else "") +
                        "原包 $oldPkg · ${android.text.format.Formatter.formatFileSize(ctx, oldSize)}",
                    fontSize = 11.sp,
                    color = TextDim
                )
                Spacer(Modifier.height(12.dp))

                Row(verticalAlignment = Alignment.Bottom) {
                    OutlinedTextField(
                        value = pkgField,
                        onValueChange = { pkgField = it },
                        singleLine = true,
                        label = { Text("包名") },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            val np = ApkRepack.suggestPackage(oldPkg, pkgField.text, installed)
                            // 光标放末尾：输入框自己滚到右侧，落后缀立刻可见
                            pkgField = TextFieldValue(np, TextRange(np.length))
                        }
                    ) { Text("随机") }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    singleLine = true,
                    label = { Text("应用名") },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row {
                    OutlinedTextField(
                        value = verName,
                        onValueChange = { verName = it },
                        singleLine = true,
                        label = { Text("版本名") },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedTextField(
                        value = verCode,
                        onValueChange = { verCode = it.filter { c -> c.isDigit() } },
                        singleLine = true,
                        label = { Text("版本号") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = renameRefs, enabled = !busy, onCheckedChange = { renameRefs = it })
                    Text("同步改 provider/权限前缀（共存时需要）", fontSize = 12.sp, color = TextDim)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = randomKey, enabled = !busy, onCheckedChange = { randomKey = it })
                    Text("用随机新签名（每次都不一样；不勾则用内置签名，同一把能覆盖升级）", fontSize = 12.sp, color = TextDim)
                }

                Text(
                    "说明：原包不会动，新包另存一份；包名一改就等于另一个应用，可以和原来的同时装着。" +
                        (if (innerEntry != null) "容器（XAPK/APKS/APKM）只能改内层主包，靠分包的应用可能装不全。" else ""),
                    fontSize = 11.sp,
                    color = TextDim
                )

                if (made.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text("本次已生成", fontSize = 12.sp, color = TextDim, fontWeight = FontWeight.Medium)
                    made.forEach { m ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                m.file.name,
                                fontSize = 11.sp, color = TextMain,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { onReveal(m.file) }) { Text("定位", fontSize = 11.sp) }
                        }
                    }
                }

                if (busy) {
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Spacer(Modifier.height(6.dp))
                    Text(step.ifBlank { "处理中…" }, fontSize = 12.sp, color = TextDim)
                }

                err?.let {
                    Spacer(Modifier.height(10.dp))
                    Text("失败：$it", fontSize = 12.sp, color = WarnAmber)
                }
            }
        },
        confirmButton = {
            if (result == null) {
                TextButton(
                    onClick = { start() },
                    enabled = !loading && !busy && loadErr == null
                ) { Text(if (busy) "生成中…" else "开始生成") }
            } else {
                TextButton(onClick = onDismiss) { Text("完成") }
            }
        },
        dismissButton = {
            if (result == null) TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") }
        }
    )
}

/** 读 APK 文件里的包名 / 应用名 / 版本（用系统的解析器，比手写清单解析更准，能拿到资源里的名字） */
private fun readArchiveInfo(ctx: Context, apk: File): Quadruple? {
    return try {
        val pm = ctx.packageManager
        val ai = pm.getPackageArchiveInfo(apk.absolutePath, 0) ?: return null
        val app = ai.applicationInfo
        var label = ai.packageName
        if (app != null) {
            app.sourceDir = apk.absolutePath
            app.publicSourceDir = apk.absolutePath
            label = runCatching { pm.getApplicationLabel(app).toString() }.getOrDefault(ai.packageName)
        }
        Quadruple(
            ai.packageName,
            label,
            ai.versionName ?: "1.0",
            ai.longVersionCode.toString()
        )
    } catch (_: Throwable) {
        null
    }
}

private data class Quadruple(
    val first: String,
    val second: String,
    val third: String,
    val fourth: String
)

/** 输出目录：优先放源文件旁边，写不了就放 Download */
private fun outDirFor(src: File): File {
    val parent = src.absoluteFile.parentFile
    if (parent != null && parent.canWrite()) {
        val probe = File(parent, ".repack-probe")
        try {
            probe.writeText("x")
            probe.delete()
            return parent
        } catch (_: Throwable) {
        }
    }
    val dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
    if (!dl.exists()) dl.mkdirs()
    return if (dl.canWrite()) dl else src.absoluteFile.parentFile ?: dl
}
