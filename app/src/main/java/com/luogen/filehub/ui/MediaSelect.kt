package com.luogen.filehub.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.FileOps
import com.luogen.filehub.data.Prefs
import com.luogen.filehub.data.TypeDetect
import com.luogen.filehub.model.Cat
import com.luogen.filehub.model.FileItem
import com.luogen.filehub.model.VolumeInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 浏览图片 / 视频时长按（图片）或点「多选」（视频）进来的勾选页：
 * 三列缩略图 + 勾选，可以全选、分享、收藏、复制、移动、批量删除。
 * 删除 / 移动后用 onRemoved 把「已经没有的项 + 要提示的话」交回查看页。
 */
@Composable
fun MediaSelectScreen(
    paths: List<String>,
    initial: String?,
    onExit: () -> Unit,
    onRemoved: (Set<String>, String) -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf(setOfNotNull(initial)) }
    var busy by remember { mutableStateOf(false) }
    var showCopy by remember { mutableStateOf(false) }
    var showMove by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }

    // 复制/移动一律从「内部存储第一层」开始选
    val rootDir = remember { android.os.Environment.getExternalStorageDirectory().absolutePath }
    var vols by remember { mutableStateOf(emptyList<VolumeInfo>()) }
    LaunchedEffect(Unit) {
        vols = withContext(Dispatchers.IO) {
            try { com.luogen.filehub.data.FileRepo(ctx).volumes() } catch (_: Throwable) { emptyList() }
        }
    }

    fun itemOf(p: String) = FileItem(path = p, name = File(p).name, size = File(p).length(), mime = TypeDetect.mimeOf(p))
    fun destLabel(path: String): String =
        if (path == rootDir || path == "/") "内部存储" else (File(path).name.ifEmpty { "内部存储" })

    BackHandler { onExit() }

    Surface(Modifier.fillMaxSize(), color = BgDeep) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { onExit() }) { Text("取消", color = TextDim, fontSize = 14.sp) }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("已选 ${selected.size} 个", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = TextMain)
                    Text("点缩略图继续勾选", fontSize = 11.sp, color = TextDim)
                }
                val allOn = selected.size == paths.size && paths.isNotEmpty()
                TextButton(onClick = {
                    selected = if (allOn) emptySet() else paths.toSet()
                }) { Text(if (allOn) "取消全选" else "全选", color = BrandBlue, fontSize = 14.sp) }
            }

            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(paths) { p ->
                    val on = p in selected
                    val fi = remember(p) { itemOf(p) }
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(SurfaceDark)
                            .clickable { selected = if (on) selected - p else selected + p }
                    ) {
                        Column {
                            Box(Modifier.fillMaxWidth().height(104.dp)) {
                                ThumbBox(Modifier.fillMaxSize(), fi, corner = 0)
                                if (TypeDetect.catOf(File(p).name, fi.mime) == Cat.VIDEO) {
                                    Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(26.dp).align(Alignment.Center))
                                }
                                Box(
                                    Modifier.align(Alignment.TopEnd).padding(4.dp).size(20.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (on) BrandBlue else Color(0x66000000)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (on) Icon(Icons.Filled.Check, null, tint = Color.White, modifier = Modifier.size(14.dp))
                                }
                            }
                            Text(
                                File(p).name, fontSize = 10.sp, color = TextMain, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
                item { Spacer(Modifier.height(8.dp)) }
            }

            Surface(color = SurfaceDark) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val empty = selected.isEmpty()
                    SelAction("删除", Icons.Filled.DeleteOutline, if (empty) TextDim else DangerRed, !empty && !busy) {
                        val list = selected.toList()
                        busy = true
                        scope.launch {
                            val n = withContext(Dispatchers.IO) { FileOps.deleteToTrash(ctx, list.map { itemOf(it) }) }
                            busy = false
                            if (n > 0) {
                                AppState.markDataChanged()
                                AppState.countsDirty = true
                                onRemoved(selected, "已移入回收站 $n 项")
                            } else toast = "删除失败"
                        }
                    }
                    SelAction("复制", Icons.Filled.ContentCopy, if (empty) TextDim else TextMain, !empty && !busy) { showCopy = true }
                    SelAction("移动", Icons.Filled.DriveFileMove, if (empty) TextDim else TextMain, !empty && !busy) { showMove = true }
                    SelAction("收藏", Icons.Filled.BookmarkBorder, if (empty) TextDim else WarnAmber, !empty && !busy) {
                        val list = selected.toList()
                        val allFav = list.all { Prefs.isFav(it) }
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                list.forEach { if (allFav) Prefs.removeFav(it) else Prefs.addFav(it) }
                            }
                            AppState.markDataChanged()
                            toast = if (allFav) "已取消收藏 ${list.size} 项" else "已收藏 ${list.size} 项"
                        }
                    }
                    SelAction("分享", Icons.Filled.Share, BrandBlue, !empty && !busy) {
                        val list = selected.toList()
                        scope.launch { withContext(Dispatchers.IO) { FileOps.share(ctx, list.map { itemOf(it) }) } }
                    }
                }
            }

            if (showCopy) DestPickerDialog(
                title = "复制到这",
                startDir = rootDir,
                volumes = vols,
                rootLimit = rootDir,
                onDismiss = { showCopy = false },
                onPick = { dest ->
                    showCopy = false
                    val list = selected.toList()
                    val label = destLabel(dest)
                    busy = true
                    toast = "正在复制 ${list.size} 项…"
                    scope.launch {
                        val n = withContext(Dispatchers.IO) { FileOps.copy(list.map { itemOf(it) }, File(dest)) }
                        busy = false
                        AppState.markDataChanged()
                        toast = if (n > 0) "已复制 $n 项到「$label」" + (FileOps.lastOpError?.let { "（$it）" } ?: "") else "复制失败（目标不可写）"
                    }
                }
            )

            if (showMove) DestPickerDialog(
                title = "移动到这",
                startDir = rootDir,
                volumes = vols,
                rootLimit = rootDir,
                onDismiss = { showMove = false },
                onPick = { dest ->
                    showMove = false
                    val list = selected.toList()
                    val label = destLabel(dest)
                    busy = true
                    scope.launch {
                        val n = withContext(Dispatchers.IO) { FileOps.move(list.map { itemOf(it) }, File(dest)) }
                        busy = false
                        if (n > 0) {
                            AppState.markDataChanged()
                            AppState.countsDirty = true
                            onRemoved(selected, "已移动 $n 项到「$label」")
                        } else {
                            toast = FileOps.lastOpError ?: "移动失败（目标不可写或已在同一目录）"
                        }
                    }
                }
            )

            toast?.let { t ->
                AlertDialog(
                    onDismissRequest = { toast = null },
                    title = { Text("提示") },
                    text = { Text(t) },
                    confirmButton = { TextButton(onClick = { toast = null }) { Text("知道了") } }
                )
            }
        }
    }
}

/** 选择页底部的单个操作按钮 */
@Composable
private fun RowScope.SelAction(
    label: String,
    icon: ImageVector,
    tint: Color,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Row(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(19.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, color = tint, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}
