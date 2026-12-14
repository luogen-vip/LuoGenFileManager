package com.luogen.filehub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.FileOps
import com.luogen.filehub.model.toSizeText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import com.luogen.filehub.data.Prefs
import com.luogen.filehub.model.FileItem
import com.luogen.filehub.model.extOf
import com.luogen.filehub.model.nameNoExt


/** APK/XAPK/APKS/APKM 统一详情：不只在安装包分类，任何文件列表长按都能看到。 */
@Composable
fun ApkDetailsDialog(item: FileItem, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var meta by remember(item.path) { mutableStateOf<com.luogen.filehub.data.ApkMeta?>(null) }
    LaunchedEffect(item.path) {
        meta = withContext(Dispatchers.IO) { com.luogen.filehub.data.ApkMeta.read(ctx, item.path) }
    }
    val baseRows = listOf(
        "名称" to item.name,
        "大小" to item.size.toSizeText(),
        "路径" to item.path,
        "文件类型" to when (item.ext.lowercase()) {
            "apk" -> "APK 安装包"
            "xapk" -> "XAPK 分包安装包"
            "apks" -> "APKS 分包安装包"
            "apkm" -> "APKM 分包安装包"
            else -> item.ext.uppercase()
        }
    )
    val extra = meta?.rows() ?: listOf("读取状态" to "正在读取安装包信息…")
    InfoDialog(
        title = item.label.ifEmpty { item.name },
        rows = baseRows + extra,
        onCopy = { /* 路径复制交给 InfoDialog 自带的“复制”入口 */ },
        onDismiss = onDismiss,
        folderToMeasure = null
    )
}

@Composable
fun RenameDialog(
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val base = nameNoExt(initial)
    var value by remember(initial) {
        mutableStateOf(TextFieldValue(initial, selection = TextRange(0, base.length)))
    }
    var muteWarn by remember { mutableStateOf(Prefs.extWarnMuted()) }
    // 只比较“最后一个点”后面的真实扩展名；只改主体、删掉前面文件名里的点，不算改扩展名
    val oldExt = extOf(initial)
    val newExt = extOf(value.text.trim())
    val extChanged = newExt != oldExt

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(22.dp),
        title = { Text("重命名") },
        text = {
            Column {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    label = { Text("文件名（含扩展名）") },
                    modifier = Modifier.fillMaxWidth()
                )
                // 勾过“以后不再提示”就真的不再显示（之前只存了设置、显示时没判断，所以一直提醒）
                if (extChanged && !Prefs.extWarnMuted()) {
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = muteWarn, onCheckedChange = { muteWarn = it })
                        Text("以后不再提示", fontSize = 12.sp, color = TextDim)
                    }
                    Text(
                        "⚠️ 你修改了扩展名（${extOf(initial).ifEmpty { "无" }} → ${extOf(value.text).ifEmpty { "无" }}）。" +
                            "扩展名与真实内容不一致时，文件可能打不开或无法播放，可随时用「恢复默认」还原。",
                        color = WarnAmber, fontSize = 12.sp
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (muteWarn) Prefs.muteExtWarn()
                onConfirm(value.text)
            }) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
fun BatchRenameDialog(
    items: List<FileItem>,
    onDismiss: () -> Unit,
    onConfirm: (List<Pair<FileItem, String>>) -> Unit
) {
    var prefix by remember { mutableStateOf(nameNoExt(items.firstOrNull()?.name ?: "文件").trimEnd('0', '1', '2', '3', '4', '5', '6', '7', '8', '9', '_').ifEmpty { "文件" }) }
    var start by remember { mutableStateOf("1") }
    var pad by remember { mutableStateOf("2") }

    fun buildName(index: Int, ext: String): String {
        val n = (start.toIntOrNull() ?: 1) + index
        val p = pad.toIntOrNull()?.coerceIn(1, 5) ?: 2
        val num = n.toString().padStart(p, '0')
        return "$prefix$num" + if (ext.isNotEmpty()) ".$ext" else ""
    }

    val previews = items.take(3).mapIndexed { i, it -> buildName(i, extOf(it.name)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("批量重命名（${items.size} 项）") },
        text = {
            Column {
                OutlinedTextField(value = prefix, onValueChange = { prefix = it }, singleLine = true, label = { Text("前缀") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Row {
                    OutlinedTextField(value = start, onValueChange = { start = it.filter { c -> c.isDigit() } }, singleLine = true, label = { Text("起始序号") }, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    OutlinedTextField(value = pad, onValueChange = { pad = it.filter { c -> c.isDigit() }.take(1) }, singleLine = true, label = { Text("位数") }, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                Text("预览：", color = TextDim, fontSize = 12.sp)
                previews.forEach { p -> Text(p, fontSize = 13.sp, color = MaterialTheme.colorScheme.onBackground) }
                if (items.size > 3) Text("… 共 ${items.size} 个", fontSize = 12.sp, color = TextDim)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val pairs = items.mapIndexed { i, it -> it to buildName(i, extOf(it.name)) }
                    onConfirm(pairs)
                },
                enabled = prefix.isNotEmpty()
            ) { Text("按顺序重命名") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

/** 目录列表小缓存：复制/移动的目标选择器第一次打开也不再现场扫盘 */
/**
 * 「选择文件夹」弹窗用的目录缓存。
 * 以前只写不失效，所以你在外面新建的文件夹，弹窗里永远看不到（要退出重进或杀进程才对）。
 * 现在：短时效 + 每次打开都强制重读磁盘，新建/删除后全局清一次。
 */
object DirCache {
    private val map = java.util.concurrent.ConcurrentHashMap<String, List<java.io.File>>()
    private val at = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private const val TTL = 1500L

    fun peek(path: String): List<java.io.File>? = map[path]

    /** 有缓存且不算旧就直接用，否则读磁盘 */
    fun list(path: String): List<java.io.File> {
        val t = at[path] ?: 0L
        val hit = map[path]
        if (hit != null && System.currentTimeMillis() - t < TTL) return hit
        return refresh(path)
    }

    /** 绕过缓存，直接读磁盘并更新缓存（新建文件夹之后必须走这个） */
    fun refresh(path: String): List<java.io.File> {
        val l = read(java.io.File(path))
        map[path] = l
        at[path] = System.currentTimeMillis()
        return l
    }

    private fun read(dir: java.io.File): List<java.io.File> =
        (dir.listFiles() ?: emptyArray())
            .filter { it.isDirectory && !it.name.startsWith(".") }
            .sortedBy { it.name.lowercase() }

    fun invalidate(path: String) { map.remove(path); at.remove(path) }

    /** 任何新建/删除/移动/改名之后都清一次，保证下次弹窗是真实内容 */
    fun clear() { map.clear(); at.clear() }

    /** 后台预热几个最常用目录，弹窗直接有数据 */
    fun prewarm(paths: List<String>) {
        paths.forEach { p ->
            if (map[p] == null) runCatching {
                val l = read(java.io.File(p))
                map[p] = l
                at[p] = System.currentTimeMillis()
            }
        }
    }
}

@Composable
fun DestPickerDialog(
    title: String,
    startDir: String,
    volumes: List<com.luogen.filehub.model.VolumeInfo> = emptyList(),
    // 到这个目录为止不能再往上一层（比如内部存储的第一层），避免一直往上点
    rootLimit: String? = null,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit
) {
    // 没显式指定边界时，按「所在存储卷的根」当边界：内部存储最多到 /storage/emulated/0，
    // U盘/SD 卡最多到它自己的根，绝不让人一路点到 /storage 那层空目录
    fun volumeRootOf(path: String): String? {
        volumes.forEach { v ->
            if (path == v.path || path.startsWith(v.path.trimEnd('/') + "/")) return v.path
        }
        val ext = android.os.Environment.getExternalStorageDirectory().absolutePath
        if (path == ext || path.startsWith(ext.trimEnd('/') + "/")) return ext
        if (path.startsWith("/storage/")) {
            val parts = path.trim('/').split('/')
            if (parts.size >= 2) return "/storage/" + parts[1]
        }
        return null
    }

    var current by remember { mutableStateOf(java.io.File(startDir)) }
    val limit: String? = rootLimit ?: volumeRootOf(startDir)
    var dirs by remember { mutableStateOf(DirCache.peek(startDir) ?: emptyList()) }
    var newFolder by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }

    LaunchedEffect(current) {
        // 先用缓存秒出，再从磁盘重读一遍：刚新建的文件夹立刻就能看到
        dirs = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            DirCache.list(current.absolutePath)
        }
        dirs = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            DirCache.refresh(current.absolutePath)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.heightIn(max = 420.dp)) {
                if (volumes.isNotEmpty()) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        volumes.forEach { v ->
                            val active = current.absolutePath.startsWith(v.path)
                            androidx.compose.material3.AssistChip(
                                onClick = { current = java.io.File(v.path) },
                                label = { Text(if (v.removable) (v.name + " (U盘)") else v.name, fontSize = 12.sp) },
                                shape = RoundedCornerShape(20),
                                colors = androidx.compose.material3.AssistChipDefaults.assistChipColors(
                                    containerColor = if (active) BrandBlue.copy(alpha = 0.12f) else SurfaceDark2
                                )
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
                Text(current.absolutePath, color = TextDim, fontSize = 11.sp, maxLines = 2)
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val parent = current.parentFile
                    val canUp = parent != null && current.absolutePath != (limit ?: volumeRootOf(current.absolutePath))
                    TextButton(onClick = {
                        if (canUp) parent?.let { current = it }
                    }, enabled = canUp) { Text("上一层") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { newFolder = !newFolder }) { Text("新建文件夹") }
                }
                if (newFolder) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = newName, onValueChange = { newName = it },
                            singleLine = true, modifier = Modifier.weight(1f), label = { Text("文件夹名") }
                        )
                        TextButton(onClick = {
                            val created = FileOps.createFolder(current, newName)
                            if (created != null) {
                                newName = ""
                                newFolder = false
                                DirCache.invalidate(current.absolutePath)
                                dirs = DirCache.refresh(current.absolutePath)
                                current = created
                            }
                        }) { Text("创建") }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    dirs.forEach { d ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable { current = d }
                                .padding(vertical = 10.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Filled.Folder, null, tint = BrandBlue, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(d.name, fontSize = 14.sp, maxLines = 1)
                        }
                    }
                    if (dirs.isEmpty()) Text("（没有子文件夹）", color = TextDim, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onPick(current.absolutePath) }) { Text("选到这里") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirmText: String = "确定",
    dismissText: String = "取消",
    danger: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(22.dp),
        title = { Text(title) },
        text = { Text(text, fontSize = 14.sp) },
        confirmButton = {
            TextButton(onClick = { onConfirm(); onDismiss() }) {
                Text(confirmText, color = if (danger) DangerRed else BrandBlue)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(dismissText) } }
    )
}

/** 通用单选对话框（例如压缩格式） */
@Composable
fun ProgressDialog(title: String, progress: Float?, message: String) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(title) },
        text = {
            Column {
                if (progress != null && progress >= 0f) {
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                        color = BrandBlue,
                        trackColor = SurfaceDark2,
                        drawStopIndicator = {}
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("${(progress * 100).toInt()}%", fontSize = 12.sp, color = TextDim)
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = BrandBlue,
                        trackColor = SurfaceDark2
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(message, fontSize = 12.sp, color = TextDim, maxLines = 2)
            }
        },
        confirmButton = {}
    )
}

@Composable
fun InfoDialog(
    title: String,
    rows: List<Pair<String, String>>,
    onCopy: ((String) -> Unit)? = null,
    onDismiss: () -> Unit,
    folderToMeasure: File? = null
) {
    var folderSize by remember(folderToMeasure?.absolutePath) { mutableStateOf<Long?>(null) }
    var folderDone by remember(folderToMeasure?.absolutePath) { mutableStateOf(false) }
    LaunchedEffect(folderToMeasure?.absolutePath) {
        if (folderToMeasure != null) {
            folderSize = withContext(Dispatchers.IO) { FileOps.sizeOfOrNull(folderToMeasure) }
            folderDone = true
        }
    }
    val actualRows = if (folderToMeasure == null) rows else rows.map { (k, v) ->
        if (k == "大小") {
            k to when {
                !folderDone -> "正在计算…"
                folderSize != null -> folderSize!!.toSizeText()
                else -> "无法读取（权限不足或文件夹已不存在）"
            }
        } else k to v
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontSize = 16.sp) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                actualRows.forEach { (k, v) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
                        Text(k, color = TextDim, fontSize = 12.sp, modifier = Modifier.width(84.dp))
                        Text(v, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        if (onCopy != null && k.contains("路径")) {
                            Text("复制", color = BrandBlue, fontSize = 12.sp,
                                modifier = Modifier.clickable { onCopy(v) }.padding(start = 8.dp))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}

/** 压缩完成：只有一个弹窗，两个选择——看新包，或知道了 */
@Composable
fun ArchiveDoneDialog(msg: String, path: String, onView: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(22.dp),
        title = { Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.CheckCircle, null, tint = BrandBlue, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("压缩完成", fontSize = 16.sp)
        } },
        text = {
            Column {
                Text(msg, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Text(path, fontSize = 11.sp, color = TextDim, maxLines = 3)
            }
        },
        confirmButton = { TextButton(onClick = onView) { Text("查看压缩包") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("知道了") } }
    )
}
