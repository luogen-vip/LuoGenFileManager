package com.luogen.filehub.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.FileOps
import com.luogen.filehub.data.TypeDetect
import com.luogen.filehub.model.Cat
import com.luogen.filehub.model.FileItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.rememberCoroutineScope
import java.io.File

/**
 * 浏览图片 / 视频时长按（图片）或多选（视频）进来的选择页：
 * 三列缩略图 + 勾选，可以分享、批量删除；删完自动回到查看页，由调用方处理剩下还有没有内容。
 */
@Composable
fun MediaSelectScreen(
    paths: List<String>,
    initial: String?,
    onExit: () -> Unit,
    onRemoved: (Set<String>) -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf(setOfNotNull(initial)) }
    var busy by remember { mutableStateOf(false) }
    var showCopy by remember { mutableStateOf(false) }
    var showMove by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    // 复制/移动一律从「内部存储第一层」开始选，和文件管理首页一致
    val rootDir = remember { android.os.Environment.getExternalStorageDirectory().absolutePath }
    // 卷列表放到后台取，避免进选择页那一下卡顿
    var vols by remember { mutableStateOf(emptyList<com.luogen.filehub.model.VolumeInfo>()) }
    LaunchedEffect(Unit) {
        vols = withContext(Dispatchers.IO) { try { com.luogen.filehub.data.FileRepo(ctx).volumes() } catch (_: Throwable) { emptyList() } }
    }

    fun itemOf(p: String) = FileItem(path = p, name = File(p).name, size = File(p).length(), mime = TypeDetect.mimeOf(p))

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
                TextButton(enabled = selected.isNotEmpty() && !busy, onClick = {
                    val list = selected.toList()
                    scope.launch {
                        withContext(Dispatchers.IO) { FileOps.share(ctx, list.map { itemOf(it) }) }
                    }
                }) { Text("分享", color = if (selected.isEmpty()) TextDim else BrandBlue, fontSize = 14.sp) }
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
                            .clickable {
                                selected = if (on) selected - p else selected + p
                            }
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

            // 底部操作条
            Surface(color = SurfaceDark) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SelAction("删除", Icons.Filled.DeleteOutline, if (selected.isEmpty()) TextDim else DangerRed,
                        enabled = selected.isNotEmpty() && !busy) {
                        val list = selected.toList()
                        busy = true
                        scope.launch {
                            val n = withContext(Dispatchers.IO) { FileOps.deleteToTrash(ctx, list.map { itemOf(it) }) }
                            busy = false
                            if (n > 0) {
                                AppState.markDataChanged()
                                AppState.countsDirty = true
                                onRemoved(selected)
                            } else toast = "删除失败"
                        }
                    }
                    SelAction("复制", Icons.Filled.ContentCopy, if (selected.isEmpty()) TextDim else TextMain,
                        enabled = selected.isNotEmpty() && !busy) { showCopy = true }
                    SelAction("移动", Icons.Filled.DriveFileMove, if (selected.isEmpty()) TextDim else TextMain,
                        enabled = selected.isNotEmpty() && !busy) { showMove = true }
                    SelAction("分享", Icons.Filled.Share, BrandBlue, enabled = selected.isNotEmpty() && !busy) {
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
                    busy = true
                    scope.launch {
                        val n = withContext(Dispatchers.IO) { FileOps.copy(list.map { itemOf(it) }, File(dest)) }
                        busy = false
                        AppState.markDataChanged()
                        toast = if (n > 0) "已复制 $n 项到 ${File(dest).name}" else "复制失败"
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
                    busy = true
                    scope.launch {
                        val n = withContext(Dispatchers.IO) { FileOps.move(list.map { itemOf(it) }, File(dest)) }
                        busy = false
                        if (n > 0) {
                            AppState.markDataChanged()
                            AppState.countsDirty = true
                            onRemoved(selected)
                        } else toast = "移动失败"
                    }
                }
            )

            toast?.let { t ->
                androidx.compose.material3.AlertDialog(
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
private fun androidx.compose.foundation.layout.RowScope.SelAction(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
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
        Spacer(Modifier.size(4.dp))
        Text(label, color = tint, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}
