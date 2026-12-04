package com.luogen.filehub.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.FileOps
import java.io.File

/** 文档分类里能直接新建的常见文档格式 */
private val DOC_PRESETS = listOf(
    "记事本" to "txt",
    "Markdown" to "md",
    "JSON" to "json",
    "XML" to "xml",
    "网页" to "html",
    "表格" to "csv",
    "日志" to "log",
    "配置" to "ini",
    "YAML" to "yaml",
    "SQL" to "sql"
)

/**
 * 文档分类专用「新建文件」：先选预设格式，也能整个名字自己写。
 * 自己写的后缀不是文档格式也照样能建，建完会提示它跑到哪个分类去了。
 */
@Composable
fun NewDocDialog(
    initialDir: File,
    onDismiss: () -> Unit,
    /** 真正去建；成功返回 null，失败返回要显示给用户的原因（弹窗不关，直接红字告诉他） */
    onCreate: (String, File) -> String?
) {
    var dir by remember { mutableStateOf(initialDir) }
    var picking by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var ext by remember { mutableStateOf("txt") }
    var err by remember { mutableStateOf<String?>(null) }
    val toastCtx = androidx.compose.ui.platform.LocalContext.current
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) {
        try { focus.requestFocus(); keyboard?.show() } catch (_: Throwable) {}
    }

    // 用户自己写了带点的后缀，就以他写的为准
    fun fullName(): String {
        val typed = name.trim()
        if (typed.isEmpty()) return ""
        val dot = typed.lastIndexOf('.')
        return if (dot > 0 && dot < typed.length - 1) typed else "$typed.$ext"
    }

    val preview = remember(name, ext) { fullName() }

    AlertDialog(
        onDismissRequest = { keyboard?.hide(); onDismiss() },
        shape = RoundedCornerShape(22.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Description, null, tint = BrandBlue, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("新建文档", fontSize = 17.sp)
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                err?.let {
                    // 放在最上面：内容长的时候下面会被屏幕裁掉，放底部等于没提示
                    Surface(
                        color = DangerRed.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            it, color = DangerRed, fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                }
                Text("先选个格式，名字可以整个自己写（含后缀）。", fontSize = 11.sp, color = TextDim)
                Spacer(Modifier.height(10.dp))
                FlowChips(current = ext, onPick = { ext = it; err = null })
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; err = null },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    label = { Text("文件名") },
                    placeholder = { Text("不写后缀就自动用 .$ext", fontSize = 13.sp) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { keyboard?.hide() }),
                    shape = RoundedCornerShape(14.dp)
                )
                Text(
                    if (preview.isEmpty()) "完整文件名：会用默认名字" else "完整文件名：$preview",
                    fontSize = 11.sp, color = TextDim
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "建到：${dir.absolutePath}",
                        fontSize = 10.sp, color = TextDim, maxLines = 2,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { keyboard?.hide(); picking = true }) {
                        Text("换文件夹", fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val typed = name.trim()
                val n = if (typed.isEmpty()) "新建文档.$ext" else fullName()
                // 硬性不合法的名字先拦
                val problem = FileOps.nameProblem(dir, n, false)
                if (problem != null) {
                    err = problem
                } else {
                    // 真去写：写不进去就把系统的原话显示出来，不再“点了没反应”
                    val why = onCreate(n, dir)
                    if (why != null) {
                        err = "创建失败：$why"
                        try {
                            android.widget.Toast.makeText(
                                toastCtx, "创建失败：$why", android.widget.Toast.LENGTH_LONG
                            ).show()
                        } catch (_: Throwable) {}
                    } else {
                        keyboard?.hide()
                    }
                }
            }) { Text("创建") }
        },
        dismissButton = { TextButton(onClick = { keyboard?.hide(); onDismiss() }) { Text("取消") } }
    )

    if (picking) {
        DestPickerDialog(
            title = "建到哪个文件夹",
            startDir = dir.absolutePath,
            // 不能一路点到 /storage 之上，最多到内部存储根目录
            rootLimit = android.os.Environment.getExternalStorageDirectory().absolutePath,
            onDismiss = { picking = false },
            onPick = { picked ->
                picking = false
                dir = File(picked)
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowChips(current: String, onPick: (String) -> Unit) {
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        DOC_PRESETS.forEach { (label, e) ->
            val active = e == current
            AssistChip(
                onClick = { onPick(e) },
                shape = RoundedCornerShape(18),
                label = {
                    Text(
                        "$label .$e",
                        fontSize = 11.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal
                    )
                },
                colors = AssistChipDefaults.assistChipColors(
                    containerColor = if (active) BrandBlue.copy(alpha = 0.14f) else SurfaceDark2,
                    labelColor = if (active) BrandBlue else TextMain
                )
            )
        }
    }
}
