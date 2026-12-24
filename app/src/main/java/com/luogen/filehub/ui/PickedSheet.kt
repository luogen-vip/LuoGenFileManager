package com.luogen.filehub.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.model.FileItem
import java.io.File

/**
 * 已选清单：跨文件夹、跨搜索词攒起来的勾选，全在这里。
 * 解决“选过的文件散在好几个文件夹里、根本记不住选了哪些、只能手忙脚乱全取消”的问题——
 * 这里能看到每一项来自哪个目录，可以一项项去掉，也可以一键清空。
 */
@Composable
fun PickedSheet(onDismiss: () -> Unit) {
    val picked = AppState.picked
    val items = picked.values.toList()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (items.isEmpty()) "还没有勾选任何文件" else "已选 ${items.size} 项",
                fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TextMain
            )
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    "这些是从不同文件夹 / 不同搜索结果里攒起来的。点右边 ✕ 去掉某一项，或者下面「全部清空」。",
                    fontSize = 11.sp, color = TextDim, modifier = Modifier.padding(bottom = 8.dp)
                )
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    items(items, key = { it.key }) { item ->
                        PickedRow(item) { AppState.pickRemove(listOf(item)) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { AppState.pickClear(); onDismiss() }) { Text("全部清空", color = DangerRed) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
        containerColor = SurfaceDark
    )
}

@Composable
private fun PickedRow(item: FileItem, onRemove: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(item.name, fontSize = 13.sp, color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                parentOf(item.path),
                fontSize = 10.sp, color = TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(6.dp))
        Icon(
            Icons.Filled.Close, "从已选里去掉", tint = TextDim,
            modifier = Modifier.size(26.dp).clickable(onClick = onRemove).padding(4.dp)
        )
    }
}

private fun parentOf(path: String): String {
    if (path.isEmpty()) return ""
    val f = try { File(path).parent } catch (_: Throwable) { null }
    return f ?: ""
}
