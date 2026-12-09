package com.luogen.filehub.ui

import android.content.Context
import android.os.Environment
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.RemoteEntry
import com.luogen.filehub.data.RemoteFs
import com.luogen.filehub.data.RemoteHub
import com.luogen.filehub.data.RemoteNode
import com.luogen.filehub.data.RemoteStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private val PROTOCOLS = listOf(
    "webdav" to "WebDAV", "alist" to "AList", "ftp" to "FTP", "ftps" to "FTPS（加密）",
    "sftp" to "SFTP（SSH）", "smb" to "SMB / NAS"
)

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun RemoteScreen(ctx: Context, nav: NavStack, prefill: String? = null) {
    var saved by remember { mutableStateOf(RemoteStore.load(ctx)) }
    var editing by remember { mutableStateOf<RemoteEntry?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var conn by remember { mutableStateOf<RemoteEntry?>(null) }
    var path by remember { mutableStateOf("/") }
    var nodes by remember { mutableStateOf<List<RemoteNode>>(emptyList()) }
    // 浏览历史：每一层目录连同列表一起记住，返回上一级直接用内存里的，不再发请求
    // （连接断掉/切后台回来时，联网取上一级必失败，就是“返回没反应”的原因）
    val hist = remember { mutableStateListOf<Pair<String, List<RemoteNode>>>() }
    var busy by remember { mutableStateOf(false) }
    var stage by remember { mutableStateOf("") }
    var elapsed by remember { mutableStateOf(0) }
    LaunchedEffect(busy) {
        if (busy) { elapsed = 0; while (busy) { kotlinx.coroutines.delay(1000); elapsed++ } }
    }
    var error by remember { mutableStateOf<String?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    var fs by remember { mutableStateOf<RemoteFs?>(null) }
    var menuFor by remember { mutableStateOf<RemoteNode?>(null) }
    var infoFor by remember { mutableStateOf<RemoteNode?>(null) }
    val scope = rememberCoroutineScope()

    // 从地址栏/搜索框带进来的地址：解析后直接弹连接确认
    LaunchedEffect(prefill) {
        if (!prefill.isNullOrBlank()) {
            RemoteStore.parseUrl(prefill)?.let { editing = it; showAdd = true; }
        }
    }

    // 每次连接/进目录都算一代请求：点了返回或换了地址，旧请求回来直接丢掉，
    // 不会把上一页的结果写进新页面，也不会因为旧请求没回来就让界面一直“忙”
    val reqGen = remember { intArrayOf(0) }

    fun saveEntry(e: RemoteEntry) {
        saved = RemoteStore.upsert(ctx, e.copy(name = e.name.ifBlank { e.display() }))
    }

    fun openConnect(e: RemoteEntry) {
        // 先把这次编辑/新增的连接落盘：连不上也保留你刚改的地址，方便再改
        saveEntry(e)
        val gen = ++reqGen[0]
        busy = true; error = null; nodes = emptyList()
        stage = "正在连接 ${e.host}${if (e.port > 0) ":" + e.port else ""}…"
        conn = e
        path = e.path.ifBlank { "/" }
        val old = fs
        fs = null
        if (old != null) scope.launch(Dispatchers.IO) { try { old.close() } catch (_: Throwable) {} }
        scope.launch {
            try {
                val f = withContext(Dispatchers.IO) { RemoteHub.blockingTimeout(15000L) { RemoteHub.open(e) } }
                if (gen != reqGen[0]) {
                    withContext(Dispatchers.IO) { try { f.close() } catch (_: Throwable) {} }
                    return@launch
                }
                stage = "正在读取目录…"
                val list = withContext(Dispatchers.IO) { RemoteHub.blockingTimeout(15000L) { f.list(e.path.ifBlank { "/" }) } }
                if (gen != reqGen[0]) {
                    withContext(Dispatchers.IO) { try { f.close() } catch (_: Throwable) {} }
                    return@launch
                }
                fs = f
                nodes = list
                hist.clear()
                hist.add((e.path.ifBlank { "/" }) to list)
            } catch (t: Throwable) {
                if (gen == reqGen[0]) error = RemoteHub.explain(t, e)
            } finally {
                if (gen == reqGen[0]) { busy = false; stage = "" }
            }
        }
    }

    fun contentName(uri: android.net.Uri): String {
        return try {
            ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "upload.bin"
        } catch (_: Throwable) { "upload.bin" }
    }

    /** 把用户选的文件传到当前远程目录；没权限/只读会如实说明 */
    fun uploadUri(uri: android.net.Uri) {
        val f = fs ?: return
        val entry = conn ?: return
        val dir = path
        val gen = ++reqGen[0]
        busy = true; error = null
        stage = "正在上传到 ${dir} …"
        scope.launch {
            var tmp: File? = null
            try {
                val name = contentName(uri)
                val tf = File(ctx.cacheDir, "up_" + System.currentTimeMillis() + "_" + name.replace('/', '_').replace('\\', '_'))
                tmp = tf
                withContext(Dispatchers.IO) {
                    ctx.contentResolver.openInputStream(uri)?.use { ins ->
                        tf.outputStream().use { os -> ins.copyTo(os, 64 * 1024) }
                    } ?: throw RuntimeException("读不到这个文件（可能没有访问权限）")
                }
                stage = "正在上传 ${name} …"
                withContext(Dispatchers.IO) { RemoteHub.blockingTimeout(180000L) { f.upload(tf, dir) } }
                val list = withContext(Dispatchers.IO) { RemoteHub.blockingTimeout(15000L) { f.list(dir) } }
                if (gen == reqGen[0]) {
                    nodes = list
                    if (hist.isNotEmpty() && hist.last().first == dir) hist[hist.lastIndex] = dir to list
                    toast = "已上传：$name"
                }
            } catch (t: Throwable) {
                if (gen == reqGen[0]) error = RemoteHub.explain(t, entry)
            } finally {
                try { tmp?.delete() } catch (_: Throwable) {}
                if (gen == reqGen[0]) { busy = false; stage = "" }
            }
        }
    }

    // 选文件（系统文件选择器，任何目录都能上传）
    val pickUpload = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u ->
        if (u != null) uploadUri(u)
    }

    fun load(p: String) {
        val f = fs ?: return
        val entry = conn ?: return
        val gen = ++reqGen[0]
        busy = true; error = null
        stage = "正在读取 ${p} …"
        scope.launch {
            try {
                val list = withContext(Dispatchers.IO) { RemoteHub.blockingTimeout(15000L) { f.list(p) } }
                if (gen != reqGen[0]) return@launch
                nodes = list
                path = p
                if (hist.isNotEmpty() && hist.last().first == p) hist[hist.lastIndex] = p to list
                else hist.add(p to list)
            } catch (t: Throwable) {
                if (gen == reqGen[0]) error = RemoteHub.explain(t, entry)
            } finally {
                if (gen == reqGen[0]) { busy = false; stage = "" }
            }
        }
    }

    // 返回上一级：优先用浏览历史里记住的上一级（不发请求，连接断了也能退）
    fun goUp() {
        reqGen[0]++          // 作废正在进行的加载，返回立刻生效
        busy = false
        error = null
        stage = ""
        if (conn == null) return
        if (hist.size >= 2) {
            hist.removeAt(hist.lastIndex)
            val top = hist.last()
            path = top.first
            nodes = top.second
            return
        }
        // 已经在最外层（或还没成功连上任何目录）：退出连接，回到连接列表
        val old = fs
        fs = null; conn = null; nodes = emptyList(); path = "/"
        hist.clear()
        if (old != null) scope.launch(Dispatchers.IO) { try { old.close() } catch (_: Throwable) {} }
    }

    BackHandler(enabled = conn != null) { goUp() }

    if (conn != null) {
        // ---------- 浏览远程目录 ----------
        Scaffold(containerColor = BgDeep, topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(conn!!.display(), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${conn!!.proto.uppercase()} · $path", fontSize = 11.sp, color = TextDim)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { goUp() }) { Icon(Icons.Filled.ArrowBack, "返回") }
                },
                actions = {
                    IconButton(onClick = { load(path) }) { Icon(Icons.Filled.Cloud, "刷新") }
                    IconButton(onClick = {
                        try { pickUpload.launch("*/*") } catch (_: Throwable) { toast = "系统文件选择器打不开" }
                    }) { Icon(Icons.Filled.CloudUpload, "上传文件") }
                    IconButton(onClick = { menuFor = null; infoFor = null; showAdd = true }) { Icon(Icons.Filled.Add, "添加连接") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = SurfaceDark)
            )
        }) {
            Column(Modifier.padding(it).fillMaxSize()) {
                if (busy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (nodes.isEmpty()) {
                        Text(
                            if (elapsed > 0) "$stage  已等 ${elapsed}s（最多 20s 会给结果）" else stage,
                            fontSize = 12.sp, color = TextDim, modifier = Modifier.padding(16.dp)
                        )
                    }
                }
                error?.let { msg ->
                    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.padding(12.dp).clip(RoundedCornerShape(10.dp))) {
                        Text(msg, color = MaterialTheme.colorScheme.onErrorContainer, fontSize = 12.sp, modifier = Modifier.padding(10.dp))
                    }
                }
                LazyColumn(Modifier.fillMaxSize()) {
                    items(nodes, key = { it.path + it.name }) { n ->
                        Row(
                            Modifier.fillMaxWidth()
                                .combinedClickable(
                                    onClick = { if (n.dir) load(n.path) else infoFor = n },
                                    onLongClick = { menuFor = n }
                                )
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                if (n.dir) Icons.Filled.Folder else Icons.Filled.InsertDriveFile, null,
                                tint = if (n.dir) BrandBlue else TextDim, modifier = Modifier.size(26.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(n.name, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    (if (n.dir) "文件夹" else sizeText(n.size)) +
                                        if (n.modified > 0) " · " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(n.modified)) else "",
                                    fontSize = 11.sp, color = TextDim
                                )
                            }
                            IconButton(onClick = { menuFor = n }) { Icon(Icons.Filled.MoreVert, "操作") }
                        }
                        HorizontalDivider(color = SurfaceDark2, thickness = 1.dp)
                    }
                    if (nodes.isEmpty() && !busy && error == null) {
                        item {
                            Text("这个目录是空的", color = TextDim, fontSize = 13.sp, modifier = Modifier.padding(24.dp))
                        }
                    }
                }
            }
        }
    } else {
        // ---------- 已保存的连接 ----------
        Scaffold(containerColor = BgDeep, topBar = {
            TopAppBar(
                title = { Text("远程存储", fontSize = 18.sp, fontWeight = FontWeight.SemiBold) },
                navigationIcon = { IconButton(onClick = { nav.pop() }) { Icon(Icons.Filled.ArrowBack, "返回") } },
                actions = { IconButton(onClick = { showAdd = true }) { Icon(Icons.Filled.Add, "添加连接") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = SurfaceDark)
            )
        }) {
            Column(Modifier.padding(it).fillMaxSize()) {
                Text(
                    "支持 WebDAV / AList / FTP / FTPS / SFTP / SMB（NAS）。点已保存的连接直接连，不需要再输账号密码。",
                    fontSize = 11.sp, color = TextDim, modifier = Modifier.padding(16.dp, 10.dp)
                )
                if (saved.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Filled.Cloud, null, tint = TextDim, modifier = Modifier.size(54.dp))
                            Spacer(Modifier.height(10.dp))
                            Text("还没有添加远程存储", color = TextDim, fontSize = 13.sp)
                            Spacer(Modifier.height(12.dp))
                            Button(onClick = { showAdd = true }) { Text("添加连接") }
                        }
                    }
                } else {
                    LazyColumn {
                        items(saved, key = { it.id }) { e ->
                            Row(
                                Modifier.fillMaxWidth().clickable { openConnect(e) }.padding(16.dp, 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Filled.Cloud, null, tint = BrandBlue, modifier = Modifier.size(28.dp))
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(e.name.ifBlank { e.display() }, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${e.proto.uppercase()} · ${e.host}${if (e.port > 0) ":" + e.port else ""}${e.path.ifBlank { "" }}",
                                        fontSize = 11.sp, color = TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(onClick = { editing = e; showAdd = true }) { Icon(Icons.Filled.Settings, "编辑") }
                                IconButton(onClick = {
                                    saved = RemoteStore.remove(ctx, e.id)
                                }) { Icon(Icons.Filled.Delete, "删除", tint = TextDim) }
                            }
                            HorizontalDivider(color = SurfaceDark2, thickness = 1.dp)
                        }
                    }
                }
            }
        }
    }

    // ---------- 添加/编辑连接 ----------
    if (showAdd) {
        val base = editing ?: RemoteEntry(UUID.randomUUID().toString(), "webdav", "", 80, "", "", "/", "")
        var proto by remember { mutableStateOf(base.proto) }
        var host by remember { mutableStateOf(base.host) }
        var port by remember { mutableStateOf(if (base.port > 0) base.port.toString() else RemoteHub.defaultPort(base.proto).toString()) }
        var user by remember { mutableStateOf(base.user) }
        var pass by remember { mutableStateOf(base.pass) }
        var pathText by remember { mutableStateOf(base.path.ifBlank { "/" }) }
        var name by remember { mutableStateOf(base.name) }
        var anon by remember { mutableStateOf(base.user.isBlank()) }
        AlertDialog(
            onDismissRequest = { showAdd = false; editing = null },
            title = { Text(if (editing == null) "添加远程连接" else "编辑连接", fontSize = 17.sp) },
            text = {
                Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
                    Text("协议", fontSize = 12.sp, color = TextDim)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        PROTOCOLS.forEach { (k, label) ->
                            FilterChip(selected = proto == k, onClick = {
                                proto = k
                                port = RemoteHub.defaultPort(k).toString()
                                if (k == "smb" && pathText == "/") pathText = ""
                            }, label = { Text(label, fontSize = 11.sp) })
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = host, onValueChange = { host = it },
                        label = { Text(if (proto == "smb") "主机 / IP" else "主机或完整地址（可带 http://）") },
                        singleLine = true, modifier = Modifier.fillMaxWidth()
                    )
                    // 地址前缀能看出协议时给个提示：输在 SFTP 框里却写了 ftp://，一键切过去
                    run {
                        val low = host.trim().lowercase()
                        val typed = when {
                            low.startsWith("ftp://") -> "ftp"
                            low.startsWith("ftps://") -> "ftps"
                            low.startsWith("sftp://") -> "sftp"
                            low.startsWith("smb://") -> "smb"
                            low.startsWith("davs://") || low.startsWith("webdavs://") -> "webdav"
                            low.startsWith("dav://") || low.startsWith("webdav://") -> "webdav"
                            low.startsWith("alist://") -> "alist"
                            low.startsWith("http://") || low.startsWith("https://") -> "webdav"
                            else -> null
                        }
                        if (typed != null && typed != proto && !(typed == "webdav" && proto == "alist")) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.padding(top = 6.dp).fillMaxWidth()
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "地址看起来是 ${typed.uppercase()} 的，当前选的是 ${proto.uppercase()}",
                                        fontSize = 12.sp,
                                        modifier = Modifier.weight(1f).padding(start = 10.dp, top = 8.dp, bottom = 8.dp)
                                    )
                                    TextButton(onClick = {
                                        proto = typed
                                        port = RemoteHub.defaultPort(typed).toString()
                                        if (typed != "webdav" && typed != "alist") host = host.substringAfter("://")
                                    }) { Text("切换为 ${typed.uppercase()}") }
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = port, onValueChange = { port = it.filter { c -> c.isDigit() } },
                        label = { Text("端口") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = pathText, onValueChange = { pathText = it },
                        label = { Text(if (proto == "smb") "共享名/子目录（如 share 或 share/music）" else "起始目录") },
                        singleLine = true, modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = anon, onCheckedChange = { anon = it; if (it) { user = ""; pass = "" } })
                        Text("匿名登录（无需账号）", fontSize = 13.sp)
                    }
                    if (!anon) {
                        OutlinedTextField(value = user, onValueChange = { user = it }, label = { Text("用户名") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = pass, onValueChange = { pass = it }, label = { Text("密码") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("备注名（可空）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text(
                        "提示：FTP/FTPS 默认 21/990，SFTP 22，SMB 445，WebDAV 80（HTTPS 服务器填 443）。AList 的 WebDAV 地址一般是 http://主机:5244/dav。",
                        fontSize = 11.sp, color = TextDim, modifier = Modifier.padding(top = 8.dp)
                    )
                }
            },
            confirmButton = {
                fun buildEntry(): RemoteEntry {
                    val p = port.toIntOrNull() ?: RemoteHub.defaultPort(proto)
                    return RemoteEntry(
                        id = editing?.id ?: UUID.randomUUID().toString(),
                        proto = proto,
                        host = host.trim().let { h ->
                            if (proto == "webdav" || proto == "alist") h
                            else if (h.contains("://")) h.substringAfter("://") else h
                        }, port = p,
                        user = if (anon) "" else user.trim(), pass = if (anon) "" else pass,
                        path = pathText.trim().ifBlank { if (proto == "smb") "" else "/" }, name = name.trim()
                    )
                }
                Row {
                    // 只保存不连接：地址先落盘，连不连再单独决定
                    TextButton(onClick = {
                        saveEntry(buildEntry())
                        showAdd = false; editing = null
                    }, enabled = host.isNotBlank()) { Text("保存") }
                    // 连接：先保存再连；连不上也保留这次改的地址，错误原因照实提示
                    TextButton(onClick = {
                        val e = buildEntry()
                        showAdd = false; editing = null
                        openConnect(e)
                    }, enabled = host.isNotBlank()) { Text("连接") }
                }
            },
            dismissButton = { TextButton(onClick = { showAdd = false; editing = null }) { Text("取消") } }
        )
    }

    // ---------- 文件操作菜单 ----------
    menuFor?.let { n ->
        AlertDialog(
            onDismissRequest = { menuFor = null },
            title = { Text(n.name, fontSize = 16.sp) },
            text = {
                Column {
                    Text("位置：${n.path}", fontSize = 11.sp, color = TextDim)
                    Spacer(Modifier.height(8.dp))
                    if (!n.dir) TextButton(onClick = {
                        val f = fs ?: return@TextButton
                        val e = conn ?: return@TextButton
                        menuFor = null; busy = true
                        scope.launch {
                            try {
                                var dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                                if (!dir.exists()) dir.mkdirs()
                                if (!dir.canWrite()) dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: ctx.filesDir
                                val out = File(dir, n.name)
                                withContext(Dispatchers.IO) { RemoteHub.blockingTimeout(120000L) { f.download(n, out) } }
                                toast = "已下载到 ${out.absolutePath}"
                            } catch (t: Throwable) { toast = RemoteHub.explain(t, e) }
                            busy = false
                        }
                    }) { Text("下载到手机") }
                    TextButton(onClick = {
                        val f = fs ?: return@TextButton
                        val e = conn ?: return@TextButton
                        menuFor = null; busy = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { RemoteHub.blockingTimeout(30000L) { f.delete(n) } }
                                toast = "已删除"
                                val cur = path
                                nodes = withContext(Dispatchers.IO) { RemoteHub.blockingTimeout(15000L) { f.list(cur) } }
                            } catch (t: Throwable) { toast = RemoteHub.explain(t, e) }
                            busy = false
                        }
                    }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { infoFor = n; menuFor = null }) { Text("属性") }
                }
            },
            confirmButton = { TextButton(onClick = { menuFor = null }) { Text("取消") } }
        )
    }

    infoFor?.let { n ->
        val e = conn
        AlertDialog(
            onDismissRequest = { infoFor = null },
            title = { Text("属性", fontSize = 16.sp) },
            text = {
                Column {
                    Text("名称：${n.name}", fontSize = 13.sp)
                    Text("路径：${n.path}", fontSize = 13.sp)
                    Text("类型：${if (n.dir) "文件夹" else "文件"}", fontSize = 13.sp)
                    if (!n.dir) Text("大小：${sizeText(n.size)}", fontSize = 13.sp)
                    if (n.modified > 0) Text("修改：${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(n.modified))}", fontSize = 13.sp)
                    if (e != null) Text("服务器：${e.proto.uppercase()} ${e.host}", fontSize = 12.sp, color = TextDim)
                }
            },
            confirmButton = { TextButton(onClick = { infoFor = null }) { Text("关闭") } }
        )
    }

    toast?.let {
        AlertDialog(
            onDismissRequest = { toast = null },
            title = { Text("提示", fontSize = 16.sp) },
            text = { Text(it, fontSize = 13.sp) },
            confirmButton = { TextButton(onClick = { toast = null }) { Text("好") } }
        )
    }
}

private fun sizeText(b: Long): String {
    if (b <= 0) return "0 B"
    val u = arrayOf("B", "KB", "MB", "GB", "TB")
    var v = b.toDouble(); var i = 0
    while (v >= 1024 && i < u.size - 1) { v /= 1024; i++ }
    return String.format(Locale.US, if (v >= 100) "%.0f %s" else "%.2f %s", v, u[i])
}
