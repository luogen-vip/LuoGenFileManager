package com.luogen.filehub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.Lgx
import com.luogen.filehub.data.TypeDetect
import com.luogen.filehub.model.Cat
import com.luogen.filehub.model.FileItem
import com.luogen.filehub.model.nameNoExt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 转换 / 打包对话框。
 *
 * 原则：
 * - 能真转码的才叫转码（图片 jpg/png/webp 用系统编解码器重编码；文本重写成 txt/md/html）
 * - 其余一律“无损封装”成罗根容器：原字节 + sha256 校验，绝不改一个字节，绝不只改后缀
 * - 目标格式按源文件类别过滤：选的是图片就只列图片相关目标，不混进压缩包/视频
 */
private data class Target(val title: String, val desc: String, val ext: String, val mode: String)

@Composable
fun ConvertDialog(
    src: FileItem,
    startDir: String,
    onDismiss: () -> Unit,
    onOpenTarget: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val f = File(src.path)
    val isLgx = Lgx.isLgx(f)
    val cat = com.luogen.filehub.data.TypeDetect.catOfFile(f, src.mime)
    var target by remember { mutableStateOf<Target?>(null) }
    var showDest by remember { mutableStateOf(false) }
    var prog by remember { mutableStateOf<Prog?>(null) }
    var donePath by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    // 音频/视频转音频的专业参数：0 表示“默认（跟源一致）”
    var bitrate by remember { mutableStateOf(0) }
    var srate by remember { mutableStateOf(0) }
    var sch by remember { mutableStateOf(0) }
    val paramModes = setOf("M4A", "WAV", "FLAC", "V2A_M4A", "V2A_WAV", "V2A_FLAC")

    val targets: List<Target> = buildList {
        if (isLgx) {
            val h = Lgx.header(f)
            val orig = h?.optString("name").orEmpty().ifBlank { "原始文件" }
            add(Target("还原原始文件", "按头部记录还原为 $orig（原字节，sha256 校验）", "orig", "UNPACK"))
        }
        when (cat) {
            Cat.IMAGE -> add(Target("罗根图片 · .lgxi", "无损封装：原字节装进 LGX1 容器，不改画质", "lgxi", "LGX"))
            Cat.VIDEO -> {
                add(Target("罗根视频 · .lgxv", "无损封装：原字节装进 LGX1 容器，不改画质", "lgxv", "LGX"))
                if (!isLgx && f.name.substringAfterLast('.', "").lowercase() != "mp4")
                    add(Target("MP4 · .mp4", "真转换（换封装）：只把视频/音频轨道搬进 MP4，不重编码，画质不变", "mp4", "REMUX"))
                // MediaMuxer 的 3GP 输出从 Android 8.0（API 26）才有，旧系统直接不显示这个目标
                if (android.os.Build.VERSION.SDK_INT >= 26)
                    add(Target("3GP · .3gp", "真转换（换封装）：为老设备/小体积换容器，画质不变", "3gp", "REMUX3"))
                add(Target("WebM · .webm", "真转换（换封装）：仅 VP8/VP9 编码可装，其它编码会提示", "webm", "REMUXW"))
                if (!isLgx) {
                    add(Target("提取音频 · M4A", "真转码：把视频里的音轨解出来，重新用 AAC 编码成 M4A，可调码率/采样率/声道", "m4a", "V2A_M4A"))
                    add(Target("提取音频 · WAV", "真转码：把视频里的音轨解成 PCM 写成 WAV，可调采样率/声道", "wav", "V2A_WAV"))
                    add(Target("提取音频 · FLAC", "真转码：用系统 FLAC 编码器做无损压缩，设备不支持会明确提示", "flac", "V2A_FLAC"))
                }
            }
            Cat.AUDIO -> {
                add(Target("罗根音频 · .lgxa", "无损封装：原音频字节不变，带 sha256 校验", "lgxa", "LGX"))
                if (!isLgx) {
                    add(Target("WAV · .wav", "真转码：解成 PCM 16bit 写标准 WAV，任何播放器都能放", "wav", "WAV"))
                    add(Target("M4A · .m4a", "真转码：重新用 AAC 编码封装成 M4A，体积通常比 WAV 小很多", "m4a", "M4A"))
                    add(Target("FLAC · .flac", "真转码：无损压缩（体积比 WAV 小），设备不支持会明确提示", "flac", "FLAC"))
                }
            }
            Cat.ARCHIVE -> {
                add(Target("罗根压缩包 · .lgxz", "无损封装：整包原样装进容器", "lgxz", "LGX"))
                if (!isLgx) {
                    if (src.name.endsWith(".zip", true)) add(Target("TAR · .tar", "真转换：解包后按 TAR 重新打包，条目内容原样", "tar", "Z2T"))
                    if (src.name.endsWith(".tar", true)) add(Target("ZIP · .zip", "真转换：解包后按 ZIP 重新打包，条目内容原样", "zip", "T2Z"))
                }
            }
            Cat.DOC -> {
                add(Target("罗根文档 · .lgxd", "无损封装：原文原样装进容器", "lgxd", "LGX"))
                add(Target("纯文本 · .txt", "真转码：按嗅探到的编码解码后写成 UTF-8 文本", "txt", "TXT"))
                add(Target("Markdown · .md", "真转码：标题 + 正文 UTF-8", "md", "TXT"))
                add(Target("HTML · .html", "真转码：生成可直接打开的网页", "html", "TXT"))
            }
            else -> add(Target("罗根通用容器 · .lgx", "无损封装：原字节 + 头信息", "lgx", "LGX"))
        }
        if (cat == Cat.IMAGE) {
            add(Target("JPEG · .jpg", "真转码：解码后以质量 95 重新编码", "jpg", "IMG"))
            add(Target("PNG · .png", "真转码：无损重新编码", "png", "IMG"))
            add(Target("WebP · .webp", "真转码：系统编码器（安卓 11+ 为无损）", "webp", "IMG"))
            add(Target("BMP · .bmp", "真转码：写出 24 位标准位图，任何设备都能开", "bmp", "IMG"))
            add(Target("TIFF · .tif", "真转码：未压缩 RGB TIFF，印刷/扫描常用", "tif", "IMG"))
        }
    }

    fun run(destDir: String) {
        val t = target ?: return
        val dir = File(destDir)
        val base = nameNoExt(src.name).ifEmpty { "转换" }
        val destName = when (t.mode) {
            "UNPACK" -> Lgx.header(f)?.optString("name").orEmpty().ifBlank { "$base.restored" }
            else -> "$base.${t.ext}"
        }
        val dest = File(dir, destName)
        if (dest.exists()) {
            err = "目标位置已经有同名文件：$destName，换一个保存位置或先改名"
            return
        }
        prog = Prog("正在处理", null, t.title)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                val msg: String? = when (t.mode) {
                    "LGX" -> if (Lgx.pack(f, when (cat) {
                        Cat.IMAGE -> "image"; Cat.VIDEO -> "video"; Cat.AUDIO -> "audio"
                        Cat.ARCHIVE -> "archive"; Cat.DOC -> "document"; else -> "other"
                    }, dest)) null else "打包失败：可能存储空间不足"
                    "IMG" -> if (Lgx.imageConvert(f, dest, t.ext)) null else "系统图片编码器不支持重编码成 ${t.ext.uppercase()}"
                    "TXT" -> if (Lgx.textConvert(f, dest, t.ext)) null else "这个文件不是可解码的文本，转不了"
                    "UNPACK" -> if (Lgx.extract(ctx, f, dir) != null) null else "解包失败：容器损坏或存储空间不足"
                    "WAV" -> com.luogen.filehub.data.MediaConv.toWav(f, dest, srate, sch)
                    "M4A" -> com.luogen.filehub.data.MediaConv.toM4a(f, dest, bitrate, srate, sch)
                    "FLAC" -> com.luogen.filehub.data.MediaConv.toFlac(f, dest, srate, sch)
                    "V2A_M4A" -> com.luogen.filehub.data.MediaConv.toM4a(f, dest, bitrate, srate, sch)
                    "V2A_WAV" -> com.luogen.filehub.data.MediaConv.toWav(f, dest, srate, sch)
                    "V2A_FLAC" -> com.luogen.filehub.data.MediaConv.toFlac(f, dest, srate, sch)
                    "REMUX" -> com.luogen.filehub.data.MediaConv.remux(f, dest, false)
                    "REMUX3" -> com.luogen.filehub.data.MediaConv.remux(f, dest, true)
                    "REMUXW" -> {
                        if (!src.name.endsWith(".webm", true)) "WebM 需要源视频是 VP8/VP9 编码，这个文件不是"
                        else com.luogen.filehub.data.MediaConv.remuxWebm(f, dest)
                    }
                    "Z2T" -> com.luogen.filehub.data.MediaConv.zipToTar(f, dest)
                    "T2Z" -> com.luogen.filehub.data.MediaConv.tarToZip(f, dest)
                    else -> "未知的转换目标"
                }
                msg
            }
            prog = null
            if (result == null && dest.exists() && dest.length() > 0) {
                donePath = dest.absolutePath
                // 让系统立刻收录：否则新文件在媒体库里“忽上忽下”，列表排序也跟着抖
                try {
                    AppState.suppressMediaReloadUntil = System.currentTimeMillis() + 2500
                    android.media.MediaScannerConnection.scanFile(ctx, arrayOf(dest.absolutePath), null, null)
                } catch (_: Throwable) {}
            }
            else err = result ?: "转换失败：可能是存储空间不足"
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isLgx) "罗根容器 · 还原 / 再封装" else "转换格式", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text(src.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
                Text(
                    "当前类别：" + when (cat) {
                        Cat.IMAGE -> "图片"; Cat.VIDEO -> "视频"; Cat.AUDIO -> "音频"
                        Cat.ARCHIVE -> "压缩包"; Cat.DOC -> "文档"; else -> "其它文件"
                    } + "　·　" + TypeDetect.labelOf(src.name, src.mime, f),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                targets.forEach { t ->
                    val sel = target?.title == t.title
                    Row(
                        Modifier.fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .background(
                                if (sel) MaterialTheme.colorScheme.primary.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                                RoundedCornerShape(10.dp)
                            )
                            .clickable { target = t; err = null }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(t.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text(t.desc, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (sel) Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                    }
                }
                if (target?.mode in paramModes) {
                    Spacer(Modifier.height(10.dp))
                    Text("转换参数（不改就是默认：跟随源文件）", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    if (target?.mode in setOf("M4A", "V2A_M4A")) {
                        ParamRow("码率", bitrate, listOf(
                            0 to "默认 128k", 64 to "64k", 96 to "96k", 128 to "128k", 192 to "192k", 256 to "256k", 320 to "320k"
                        )) { bitrate = it }
                    }
                    ParamRow("采样率", srate, listOf(
                        0 to "默认（源）", 22050 to "22.05k", 44100 to "44.1k", 48000 to "48k"
                    )) { srate = it }
                    ParamRow("声道", sch, listOf(
                        0 to "默认（源）", 1 to "单声道", 2 to "立体声"
                    )) { sch = it }
                }
                err?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
                donePath?.let { p ->
                    Spacer(Modifier.height(10.dp))
                    Text("已完成：", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text(File(p).name + "（" + File(p).length().toSizeText() + "）", fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            if (donePath != null) {
                TextButton(onClick = { onOpenTarget(donePath!!); onDismiss() }) { Text("查看文件") }
            } else {
                TextButton(enabled = target != null && prog == null, onClick = { showDest = true }) {
                    Text("选择保存位置")
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(if (donePath != null) "完成" else "取消") } }
    )

    if (showDest) {
        DestPickerDialog(
            title = "保存到",
            startDir = startDir,
            onDismiss = { showDest = false },
            onPick = { dest -> showDest = false; run(dest) }
        )
    }

    prog?.let { ProgressDialog(it.title, it.progress, it.msg) }
}

@Composable
private fun ParamRow(label: String, selected: Int, opts: List<Pair<Int, String>>, onPick: (Int) -> Unit) {
    Column(Modifier.padding(top = 6.dp)) {
        val curText = opts.firstOrNull { it.first == selected }?.second ?: opts.first().second
        Text("$label：$curText", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            opts.forEach { (v, t) ->
                val sel = v == selected
                Text(
                    t,
                    fontSize = 11.5.sp,
                    modifier = Modifier
                        .background(
                            if (sel) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            RoundedCornerShape(8.dp)
                        )
                        .clickable { onPick(v) }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}

private fun Long.toSizeText(): String = when {
    this >= 1024L * 1024 -> String.format("%.2f MB", this / 1024.0 / 1024.0)
    this >= 1024 -> String.format("%.1f KB", this / 1024.0)
    else -> "$this 字节"
}
