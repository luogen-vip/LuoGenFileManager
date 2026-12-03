package com.luogen.filehub.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.BytecodeInfo
import com.luogen.filehub.data.FileOps
import com.luogen.filehub.model.FileItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** dex / class / elf / a / vdex / oat：把结构摊开给人看，而不是只说"打不开" */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BytecodeScreen(ctx: Context, nav: NavStack, path: String) {
    val file = remember(path) { File(path) }
    var report by remember(path) { mutableStateOf<BytecodeInfo.Report?>(null) }
    var failed by remember(path) { mutableStateOf<String?>(null) }
    var loading by remember(path) { mutableStateOf(true) }
    var q by remember(path) { mutableStateOf("") }

    LaunchedEffect(path) {
        loading = true
        val r = withContext(Dispatchers.IO) {
            try { BytecodeInfo.analyze(file) } catch (t: Throwable) { null }
        }
        if (r == null) failed = "这个文件的结构没能解析出来（不是标准的 dex/class/elf，或者文件被截断了）。可以点右上角交给别的应用。"
        report = r
        loading = false
    }

    Scaffold(
        containerColor = BgDeep,
        topBar = {
            Column(Modifier.background(SurfaceDark)) {
                TopAppBar(
                    title = {
                        Column {
                            Text(file.name, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, color = TextMain)
                            Text(
                                report?.title ?: "字节码结构",
                                fontSize = 11.sp, color = TextDim
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = { nav.pop() }) { Icon(Icons.Filled.ArrowBack, null, tint = TextMain) }
                    },
                    actions = {
                        IconButton(onClick = {
                            FileOps.openWith(ctx, path)
                        }) { Icon(Icons.Filled.OpenInNew, null, tint = TextMain) }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = SurfaceDark)
                )
            }
        }
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = BrandBlue, strokeWidth = 2.5.dp)
                }
                failed != null -> Column(Modifier.fillMaxSize().padding(20.dp)) {
                    Text(failed!!, color = TextDim, fontSize = 13.sp, lineHeight = 19.sp)
                }
                report != null -> {
                    val rep = report!!
                    val names = remember(rep, q) {
                        if (q.isBlank()) rep.names else rep.names.filter { it.contains(q, true) }
                    }
                    LazyColumn(Modifier.fillMaxSize()) {
                        item {
                            Card(
                                Modifier.fillMaxWidth().padding(12.dp),
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = SurfaceDark)
                            ) {
                                Column(Modifier.padding(14.dp)) {
                                    rep.fields.forEach { f ->
                                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                            Text(f.k, fontSize = 12.5.sp, color = TextDim, modifier = Modifier.width(96.dp))
                                            Text(f.v, fontSize = 12.5.sp, color = TextMain, modifier = Modifier.weight(1f))
                                        }
                                    }
                                    if (rep.note.isNotBlank()) {
                                        Spacer(Modifier.height(6.dp))
                                        Text(rep.note, fontSize = 11.5.sp, color = TextDim, lineHeight = 17.sp)
                                    }
                                }
                            }
                        }
                        if (rep.names.isNotEmpty()) {
                            item {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(rep.namesTitle, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = TextMain)
                                    Spacer(Modifier.weight(1f))
                                    Text("${names.size}", fontSize = 12.sp, color = TextDim)
                                }
                            }
                            item {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)
                                        .height(40.dp).clip(RoundedCornerShape(20.dp))
                                        .background(SurfaceDark2).padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Filled.Search, null, tint = TextDim, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Box(Modifier.weight(1f)) {
                                        BasicTextField(
                                            value = q,
                                            onValueChange = { q = it },
                                            singleLine = true,
                                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = TextMain, fontSize = 13.sp)
                                        )
                                        if (q.isEmpty()) Text("搜索类名 / 方法名…", color = TextDim, fontSize = 13.sp)
                                    }
                                }
                            }
                            items(names.size) { i ->
                                Text(
                                    names[i],
                                    fontSize = 12.5.sp,
                                    color = TextMain,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp)
                                )
                            }
                        }
                        item { Spacer(Modifier.height(20.dp)) }
                    }
                }
            }
        }
    }
}
