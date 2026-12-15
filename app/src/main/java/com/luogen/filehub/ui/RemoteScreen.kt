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
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Search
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
import com.luogen.filehub.data.FileOps
import com.luogen.filehub.data.NameSanitizer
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

/**
 * 远程浏览的会话状态放在页面外面：
 * 点预览、看图片/视频会 push 新页面，本页面被销毁重建——
 * 若只放在 remember 里，回来就退回“连接列表”，正是用户说的“预览完返回全丢了”。
 */
private object RemoteKeep {
    var conn by mutableStateOf<RemoteEntry?>(null)
    var path by mutableStateOf("/")
    var nodes by mutableStateOf<List<RemoteNode>>(emptyList())
    var fs by mutableStateOf<RemoteFs?>(null)
    val hist = mutableStateListOf<Pair<String, List<RemoteNode>>>()
    /** 连接列表滚动到第几项，回来还在原位 */
    var savedIndex by mutableStateOf(0)
    /** 每个远程目录上次滚到第几项：预览回来还停在原来那个文件上 */
    val scroll = mutableStateMapOf<String, Int>()

    fun reset(closeFs: Boolean) {
        if (closeFs) { try { fs?.close() } catch (_: Throwable) {} }
        fs = null; conn = null; path = "/"; nodes = emptyList(); hist.clear(); scroll.clear()
    }
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun RemoteScreen(ctx: Context, nav: NavStack, prefill: String? = null) {
    var saved by remember { mutableStateOf(RemoteStore.load(ctx)) }
    var editing by remember { mutableStateOf<RemoteEntry?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var conn by RemoteKeep::conn
    var path by RemoteKeep::path
    var nodes by RemoteKeep::nodes
    var fs by RemoteKeep::fs
    // 浏览历史：每一层目录连同列表一起记住，返回上一级直接用内存里的，不再发请求
    // （连接断掉/切后台回来时，联网取上一级必失败，就是“返回没反应”的原因）
    val hist = RemoteKeep.hist
    val savedListState = rememberLazyListState(initialFirstVisibleItemIndex = RemoteKeep.savedIndex)
    var busy by remember { mutableStateOf(false) }
    var stage by remember { mutableStateOf("") }
    var elapsed by remember { mutableStateOf(0) }
    LaunchedEffect(savedListState.firstVisibleItemIndex) { RemoteKeep.savedIndex = savedListState.firstVisibleItemIndex }
    LaunchedEffect(busy) {
        if (busy) { elapsed = 0; while (busy) { kotlinx.coroutines.delay(1000); elapsed++ } }
    }
    var error by remember { mutableStateOf<String?>(null) }
    var errorAuto by remember { mutableStateOf(false) }
    fun showErr(msg: String) {
        error = msg
        // 已经能看到目录/文件：只是一次操作失败或连接被断，几秒后自己收起来
        // 一开始就连不上、没有任何内容：常驻，等你去改地址
        errorAuto = nodes.isNotEmpty() || hist.isNotEmpty()
    }
    LaunchedEffect(error, errorAuto) {
        if (error != null && errorAuto) {
            kotlinx.coroutines.delay(4000)
            error = null
            errorAuto = false
        }
    }
    var toast by remember { mutableStateOf<String?>(null) }
    var menuFor by remember { mutableStateOf<RemoteNode?>(null) }
    var infoFor by remember { mutableStateOf<RemoteNode?>(null) }
    // 搜索 / 另存为 / 新建文件夹
    var searchOpen by remember { mutableStateOf(false) }
    var searchText by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<RemoteNode>?>(null) }
    var searching by remember { mutableStateOf(false) }
    var searchNote by remember { mutableStateOf("") }
    // 搜索单独开一条连接、单独代际；随时能停，不跟浏览抢同一条 FTP 连接
    val searchGen = remember { intArrayOf(0) }
    var searchJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var saveNode by remember { mutableStateOf<RemoteNode?>(null) }
    var showMkdir by remember { mutableStateOf(false) }
    var mkdirText by remember { mutableStateOf("") }
    var renameFor by remember { mutableStateOf<RemoteNode?>(null) }
    var renameText by remember { mutableStateOf("") }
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

    fun cancelSearch() {
        searchGen[0]++
        try { searchJob?.cancel() } catch (_: Throwable) {}
        searchJob = null
        searching = false
        searchNote = ""
    }

    fun saveEntry(e: RemoteEntry) {
        saved = RemoteStore.upsert(ctx, e.copy(name = e.name.ifBlank { e.display() }))
    }

    fun openConnect(e: RemoteEntry) {
        // 先把这次编辑/新增的连接落盘：连不上也保留你刚改的地址，方便再改
        saveEntry(e)
        val gen = ++reqGen[0]
        busy = true; error = null; nodes = emptyList()
        searchOpen = false; searchText = ""; searchResults = null
        cancelSearch()
        stage = "正在连接 ${e.host}${if (e.port > 0) ":" + e.port else ""}…"
        conn = e
        path = e.path.ifBlank { "/" }
        val old = fs
        fs = null
        if (old != null) scope.launch(Dispatchers.IO) { try { old.close() } catch (_: Throwable) {} }
        scope.launch {
            var opened: RemoteFs? = null
            try {
                val f = withContext(Dispatchers.IO) { RemoteHub.blockingTimeout(15000L) { RemoteHub.open(e) } }
                opened = f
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
                if (gen == reqGen[0] && opened != null && opened !== fs) {
                    withContext(Dispatchers.IO) { try { opened?.close() } catch (_: Throwable) {} }
                }
                if (gen == reqGen[0]) showErr(RemoteHub.explain(t, e))
            } finally {
                if (gen == reqGen[0]) { busy = false; stage = "" }
            }
        }
    }

    /**
     * 拿一个“活着”的连接：切后台、跳系统选择器都会让服务器把连接掐掉（Broken pipe）。
     * 每次操作先用当前目录探一下，探不通就静默重连，再继续做事——不再直接红字报错。
     */
    suspend fun liveFs(entry: RemoteEntry, dir: String): RemoteFs {
        val cur = RemoteKeep.fs
        if (cur != null) {
            val alive = withContext(Dispatchers.IO) {
                try { RemoteHub.blockingTimeout(8000L) { cur.list(dir) }; true } catch (_: Throwable) { false }
            }
            if (alive) return cur
            withContext(Dispatchers.IO) { try { cur.close() } catch (_: Throwable) {} }
            RemoteKeep.fs = null
        }
        stage = "连接已断开，正在重新连接…"
        val nf = withContext(Dispatchers.IO) { RemoteHub.blockingTimeout(15000L) { RemoteHub.open(entry) } }
        try {
            withContext(Dispatchers.IO) { RemoteHub.blockingTimeout(15000L) { nf.list(dir) } }
        } catch (t: Throwable) {
            withContext(Dispatchers.IO) { try { nf.close() } catch (_: Throwable) {} }
            throw t
        }
        RemoteKeep.fs = nf
        return nf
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
        val entry = conn ?: return
        val dir = path
        val gen = ++reqGen[0]
        busy = true; error = null
        stage = "正在上传到 ${dir} …"
        scope.launch {
            var tmp: File? = null
            try {
                val name = NameSanitizer.file(contentName(uri), "upload.bin")
                // 临时文件必须保留原文件名：远端按 file.name 命名，前缀会永久污染成 up_时间戳_xxx
                val tmpDir = File(ctx.cacheDir, "remote_up/" + System.currentTimeMillis()).apply { mkdirs() }
                val tf = File(tmpDir, name)
                tmp = tf
                withContext(Dispatchers.IO) {
                    ctx.contentResolver.openInputStream(uri)?.use { ins ->
                        tf.outputStream().use { os -> ins.copyTo(os, 64 * 1024) }
                    } ?: throw RuntimeException("读不到这个文件（可能没有访问权限）")
                }
                stage = "正在上传 ${name} …"
                val f = liveFs(entry, dir)
                withContext(Dispatchers.IO) { RemoteHub.blockingTimeout(if (tf.length() > 20L * 1024 * 1024) 600000L else 180000L) { f.upload(tf, dir) } }
                val list = withContext(Dispatchers.IO) { RemoteHub.blockingTimeout(15000L) { f.list(dir) } }
                if (gen == reqGen[0]) {
                    nodes = list
                    if (hist.isNotEmpty() && hist.last().first == dir) hist[hist.lastIndex] = dir to list
                    toast = "已上传：$name"
                }
            } catch (t: Throwable) {
                if (gen == reqGen[0]) showErr(RemoteHub.explain(t, entry))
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

    fun previewNode(n: RemoteNode): Boolean {
        val entry = conn ?: return false
        // 只对真能看的内容取预览；apk/exe/压缩包这类不偷偷下载、不误触安装，交给长按菜单
        val ext = if (n.name.contains('.')) n.name.substringAfterLast('.').lowercase() else ""
        if (ext.isNotEmpty() && ext !in PREVIEW_EXT) {
            toast = "这个格式（.$ext）不支持直接预览，可以用“下载到手机”或“另存为”存下来再看"
            return true
        }
        if (ext.isEmpty() && n.size > 50L * 1024 * 1024) {
            toast = "这个文件 ${sizeText(n.size)}，太大了，先下载再看"
            return true
        }
        if (n.size > 120L * 1024 * 1024) {
            toast = "这个文件 ${sizeText(n.size)}，太大了，直接「下载到手机」再看更稳"
            return true
        }
        clearPreviewCache(ctx)
        val gen = ++reqGen[0]
        busy = true; error = null
        stage = "正在取预览：${n.name}"
        scope.launch {
            val out = File(File(ctx.cacheDir, "remote_prev"), safeName(n.name))
            val dir0 = path
            try {
                val f = liveFs(entry, dir0)
                withContext(Dispatchers.IO) {
                    RemoteHub.blockingTimeout(if (n.size > 20L * 1024 * 1024) 300000L else 120000L) { f.download(n, out) }
                }
                if (gen == reqGen[0]) {
                    openItem(ctx, nav, com.luogen.filehub.model.FileItem(
                        path = out.absolutePath, name = out.name, size = out.length(), modified = n.modified, mime = ""
                    ), emptyList())
                }
            } catch (t: Throwable) {
                if (gen == reqGen[0]) {
                    showErr(RemoteHub.explain(t, entry) + "（可以先长按「下载到手机」）")
                    try { out.delete() } catch (_: Throwable) {}
                }
            } finally {
                if (gen == reqGen[0]) { busy = false; stage = "" }
            }
        }
        return true
    }

    fun saveAs(uri: android.net.Uri, n: RemoteNode) {
        val entry = conn ?: return
        val gen = ++reqGen[0]
        busy = true; error = null
        stage = "正在保存 ${n.name} …"
        scope.launch {
            val tmp = File(File(ctx.cacheDir, "remote_prev"), safeName(n.name))
            val dir0 = path
            try {
                val f = liveFs(entry, dir0)
                withContext(Dispatchers.IO) {
                    RemoteHub.blockingTimeout(if (n.size > 20L * 1024 * 1024) 300000L else 120000L) { f.download(n, tmp) }
                    ctx.contentResolver.openOutputStream(uri)?.use { os ->
                        tmp.inputStream().use { it.copyTo(os, 64 * 1024) }
                    } ?: throw RuntimeException("这个位置写不进去（可能是只读目录）")
                }
                if (gen == reqGen[0]) { toast = "已保存：${n.name}"; AppState.markDataChanged() }
            } catch (t: Throwable) {
                if (gen == reqGen[0]) showErr(RemoteHub.explain(t, entry))
            } finally {
                try { tmp.delete() } catch (_: Throwable) {}
                if (gen == reqGen[0]) { busy = false; stage = "" }
            }
        }
    }

    /** 在当前目录下面逐层找（最多 4 层、最多 40 个目录、200 条结果），服务器不支持搜索也能用 */
    /**
     * 搜索走独立连接：不占用正在浏览的那条连接，搜的时候照样能点文件夹。
     * 每个目录单独 10 秒上限，卡住的目录直接跳过，整体最多 60 秒一定给结果。
     */
    fun runSearch(q: String) {
        val entry = conn ?: return
        val word = q.trim()
        if (word.isBlank()) { toast = "先输入要搜索的关键字"; return }
        val root = path
        cancelSearch()
        val gen = ++searchGen[0]
        error = null
        searchResults = null
        searching = true
        searchNote = "正在搜索「$word」…"
        searchJob = scope.launch {
            var own: RemoteFs? = null
            try {
                val res = withContext(Dispatchers.IO) {
                    val deadline = System.currentTimeMillis() + 60000L
                    own = RemoteHub.blockingTimeout(25000L) { RemoteHub.open(entry) }
                    val out = ArrayList<RemoteNode>()
                    val queue = ArrayList<Pair<String, Int>>()
                    queue.add(root to 0)
                    var dirs = 0
                    var failed = 0
                    while (queue.isNotEmpty() && out.size < 200 && dirs < 25) {
                        if (gen != searchGen[0] || System.currentTimeMillis() > deadline) break
                        val cur = queue.removeAt(0)
                        dirs++
                        val list = try {
                            RemoteHub.blockingTimeout(10000L) { own!!.list(cur.first) }
                        } catch (_: Throwable) { failed++; null }
                        if (list != null) {
                            for (n in list) {
                                if (gen != searchGen[0]) break
                                if (n.name.contains(word, true) && out.size < 200) out.add(n)
                                if (n.dir && cur.second < 3 && queue.size < 200) queue.add(n.path to cur.second + 1)
                            }
                        }
                        // 进度写回界面（在主线程）
                        val d = dirs; val r = out.size; val fgd = failed
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            if (gen == searchGen[0]) searchNote = "正在搜索「$word」…已查 $d 个目录，找到 $r 个" +
                                if (fgd > 0) "（$fgd 个目录打不开，已跳过）" else ""
                        }
                    }
                    Pair(out.toList(), failed)
                }
                val found = res.first
                val failed = res.second
                if (gen == searchGen[0]) {
                    searchResults = found
                    searching = false
                    searchNote = ""
                    if (found.isEmpty() && failed > 0) {
                        showErr("搜索没搜到内容：有 $failed 个目录打不开（服务器限制目录列举或没权限），换个关键字或先点进去看看")
                    } else {
                        toast = if (found.isEmpty()) "没找到「$word」（在当前目录往下 3 层内）" else "找到 ${found.size} 个，点一下直接进/预览"
                    }
                }
            } catch (t: Throwable) {
                if (gen == searchGen[0]) {
                    searching = false
                    searchNote = ""
                    showErr("搜索没完成：" + RemoteHub.explain(t, entry))
                }
            } finally {
                val o = own
                if (o != null) withContext(Dispatchers.IO) { try { o.close() } catch (_: Throwable) {} }
            }
        }
    }

    // 另存为：直接写到你选的位置（系统文件选择器，不占额外空间）
    val pickSave = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val n = saveNode
        saveNode = null
        if (uri != null && n != null) saveAs(uri, n)
    }

    fun doRename() {
        val entry = conn ?: return
        val n = renameFor ?: return
        val nm = renameText.trim()
        val dir = path
        if (nm.isBlank()) { toast = "名字不能为空"; return }
        if (nm.contains("/") || nm.contains("\\") || nm == ".." || nm == ".") { toast = "名字里不能带斜杠或 .."; return }
        if (nm == n.name) { renameFor = null; return }
        val gen = ++reqGen[0]
        busy = true; error = null
        stage = "正在重命名为 $nm …"
        renameFor = null
        scope.launch {
            try {
                val f = liveFs(entry, dir)
                // 先查同目录是否已有同名项，避免 WebDAV/SMB 静默覆盖远端旧文件
                val exists = withContext(Dispatchers.IO) { RemoteHub.blockingTimeout(15000L) { f.list(dir) } }
                    .firstOrNull { it.name == nm }
                if (exists != null) {
                    if (gen == reqGen[0]) { toast = "目标已存在：$nm，请换一个名字"; busy = false; stage = "" }
                    return@launch
                }
                withContext(Dispatchers.IO) { RemoteHub.blockingTimeout(30000L) { f.rename(n, nm) } }
                val list = withContext(Dispatchers.IO) { RemoteHub.blockingTimeout(15000L) { f.list(dir) } }
                if (gen == reqGen[0]) {
                    nodes = list
                    searchResults = null
                    if (hist.isNotEmpty() && hist.last().first == dir) hist[hist.lastIndex] = dir to list
                    renameText = ""
                    toast = "已重命名为：$nm"
                }
            } catch (t: Throwable) {
                if (gen == reqGen[0]) showErr(RemoteHub.explain(t, entry))
            } finally {
                if (gen == reqGen[0]) { busy = false; stage = "" }
            }
        }
    }

    fun doMkdir() {
        val entry = conn ?: return
        val nm = mkdirText.trim()
        if (nm.isBlank()) { toast = "给文件夹起个名字"; return }
        if (nm.contains("/") || nm.contains("\\") || nm == ".." || nm == ".") {
            toast = "文件夹名只能是一个名字，不能带 / 或 .."; return
        }
        val dir = path
        val gen = ++reqGen[0]
        busy = true; error = null
        stage = "正在新建 $nm …"
        showMkdir = false
        scope.launch {
            try {
                val np = (if (dir.endsWith("/")) dir else "$dir/") + nm
                val f = liveFs(entry, dir)
                withContext(Dispatchers.IO) { RemoteHub.blockingTimeout(30000L) { f.mkdir(np) } }
                val list = withContext(Dispatchers.IO) { RemoteHub.blockingTimeout(15000L) { f.list(dir) } }
                if (gen == reqGen[0]) {
                    nodes = list
                    searchResults = null
                    if (hist.isNotEmpty() && hist.last().first == dir) hist[hist.lastIndex] = dir to list
                    mkdirText = ""
                    toast = "已新建文件夹：$nm"
                }
            } catch (t: Throwable) {
                if (gen == reqGen[0]) showErr(RemoteHub.explain(t, entry))
            } finally {
                if (gen == reqGen[0]) { busy = false; stage = "" }
            }
        }
    }

    fun load(p: String) {
        val entry = conn ?: return
        val gen = ++reqGen[0]
        busy = true; error = null
        stage = "正在读取 ${p} …"
        scope.launch {
            try {
                val f = liveFs(entry, p)
                val list = withContext(Dispatchers.IO) { RemoteHub.blockingTimeout(15000L) { f.list(p) } }
                if (gen != reqGen[0]) return@launch
                nodes = list
                path = p
                if (hist.isNotEmpty() && hist.last().first == p) hist[hist.lastIndex] = p to list
                else hist.add(p to list)
            } catch (t: Throwable) {
                if (gen == reqGen[0]) showErr(RemoteHub.explain(t, entry))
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
        searchOpen = false; searchText = ""; searchResults = null
        cancelSearch()
        clearPreviewCache(ctx)
        val old = RemoteKeep.fs
        RemoteKeep.reset(closeFs = false)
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
                    IconButton(onClick = { searchOpen = !searchOpen; if (!searchOpen) { searchText = ""; searchResults = null } }) {
                        Icon(if (searchOpen) Icons.Filled.Close else Icons.Filled.Search, "搜索")
                    }
                    IconButton(onClick = { mkdirText = ""; showMkdir = true }) { Icon(Icons.Filled.CreateNewFolder, "新建文件夹") }
                    IconButton(onClick = { load(path); searchResults = null }) { Icon(Icons.Filled.Cloud, "刷新") }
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
                if (searchOpen) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = searchText,
                            onValueChange = { searchText = it },
                            placeholder = { Text("在当前目录里搜…", fontSize = 12.sp, maxLines = 1) },
                            singleLine = true,
                            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp),
                            modifier = Modifier.weight(1f).height(52.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        if (searching) {
                            Button(
                                onClick = { cancelSearch() },
                                shape = RoundedCornerShape(22.dp),
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                                modifier = Modifier.height(48.dp)
                            ) { Text("停止", fontSize = 13.sp) }
                        } else {
                            Button(
                                onClick = { runSearch(searchText) },
                                shape = RoundedCornerShape(22.dp),
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                                modifier = Modifier.height(48.dp)
                            ) { Text("搜索", fontSize = 13.sp) }
                        }
                    }
                    if (searching || searchNote.isNotBlank()) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (searching) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(searchNote, fontSize = 11.sp, color = TextDim, maxLines = 2)
                        }
                    }
                }
                error?.let { msg ->
                    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.padding(12.dp).clip(RoundedCornerShape(10.dp))) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                msg,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f).padding(start = 10.dp, top = 10.dp, bottom = 10.dp)
                            )
                            IconButton(onClick = { error = null; errorAuto = false }) {
                                Icon(Icons.Filled.Close, "关闭", tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
                val shown = searchResults ?: nodes
                val listState = remember(path) { androidx.compose.foundation.lazy.LazyListState(RemoteKeep.scroll[path] ?: 0) }
                LaunchedEffect(listState.firstVisibleItemIndex, path) { RemoteKeep.scroll[path] = listState.firstVisibleItemIndex }
                LazyColumn(Modifier.fillMaxSize(), state = listState) {
                    if (searchResults != null) {
                        item {
                            Row(Modifier.fillMaxWidth().padding(16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("搜索结果 ${searchResults!!.size} 条 · 点一下直接进/预览", fontSize = 12.sp, color = TextDim, modifier = Modifier.weight(1f))
                                TextButton(onClick = { cancelSearch(); searchResults = null }) { Text("清除", fontSize = 12.sp) }
                            }
                        }
                    }
                    items(shown, key = { it.path + it.name }) { n ->
                        Row(
                            Modifier.fillMaxWidth()
                                .combinedClickable(
                                    onClick = {
                                        if (n.dir) { searchResults = null; load(n.path) }
                                        else if (!previewNode(n)) infoFor = n
                                    },
                                    onLongClick = { menuFor = n }
                                )
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                if (n.dir) Icons.Filled.Folder else (certKeyIconFor(n.name) ?: Icons.Filled.InsertDriveFile), null,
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
                    if (shown.isEmpty() && !busy && error == null) {
                        item {
                            Text(
                                if (searchResults != null) "没有匹配的文件" else "这个目录是空的",
                                color = TextDim, fontSize = 13.sp, modifier = Modifier.padding(24.dp)
                            )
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
                navigationIcon = { IconButton(onClick = {
                    RemoteKeep.reset(closeFs = true)
                    clearPreviewCache(ctx)
                    nav.pop()
                }) { Icon(Icons.Filled.ArrowBack, "返回") } },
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
                    LazyColumn(state = savedListState) {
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
                    // 协议识别：看前缀、端口、域名特征（ftp. 开头这类），全部协议都生效
                    run {
                        val g = guessProtocols(host, port, proto)
                        if (g != null) {
                            val sug = g.protos.first()
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.padding(top = 6.dp).fillMaxWidth()
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        if (g.protos.isNotEmpty()) "${g.reason}，看起来是 ${protoLabel(g.protos)}，当前选的是 ${proto.uppercase()}"
                                        else g.reason,
                                        fontSize = 12.sp,
                                        modifier = Modifier.weight(1f).padding(start = 10.dp, top = 8.dp, bottom = 8.dp)
                                    )
                                    if (g.protos.isNotEmpty()) {
                                        TextButton(onClick = {
                                            proto = sug
                                            port = RemoteHub.defaultPort(sug).toString()
                                            if (sug != "webdav" && sug != "alist") host = stripScheme(host)
                                        }) { Text("切换为 ${sug.uppercase()}") }
                                    }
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
                        "提示：FTP/FTPS 默认都用 21（FTPS 走显式加密；只有服务器是隐式加密时才填 990），SFTP 22，SMB 445，WebDAV 80（HTTPS 填 443）。AList 的 WebDAV 地址一般是 http://主机:5244/dav。",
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
            title = {
                Text(
                    n.name,
                    fontSize = 15.sp,
                    maxLines = 3,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
            },
            text = {
                Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
                    Text(
                        "位置：${n.path}",
                        fontSize = 11.sp,
                        color = TextDim,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(8.dp))
                    if (!n.dir) TextButton(onClick = { menuFor = null; previewNode(n) }) { Text("预览") }
                    if (!n.dir) TextButton(onClick = { menuFor = null; saveNode = n; try { pickSave.launch(n.name) } catch (_: Throwable) { toast = "系统文件选择器打不开" } }) { Text("另存为…（选保存位置）") }
                    if (!n.dir) TextButton(onClick = {
                        val e = conn ?: return@TextButton
                        menuFor = null; busy = true
                        stage = "正在下载 ${n.name} …"
                        scope.launch {
                            try {
                                val f = liveFs(e, path)
                                var dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                                if (!dir.exists()) dir.mkdirs()
                                if (!dir.canWrite()) dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: ctx.filesDir
                                val out = FileOps.uniqueTarget(dir, NameSanitizer.file(n.name, "remote_download"))
                                // 先写 .part：网络断/超时不会在下载目录里留下半截文件，误当成下载成功
                                val tmp = File(out.parentFile, out.name + ".part")
                                try {
                                    withContext(Dispatchers.IO) { RemoteHub.blockingTimeout(if (n.size > 20L * 1024 * 1024) 600000L else 120000L) { f.download(n, tmp) } }
                                    if (!tmp.renameTo(out)) {
                                        tmp.copyTo(out, overwrite = true); tmp.delete()
                                    }
                                    if (!out.exists()) throw java.io.IOException("下载结果为空")
                                } catch (t: Throwable) {
                                    try { tmp.delete() } catch (_: Throwable) {}
                                    throw t
                                }
                                toast = "已下载到 ${out.absolutePath}"
                                AppState.markDataChanged()
                            } catch (t: Throwable) { toast = RemoteHub.explain(t, e) }
                            busy = false
                        }
                    }) { Text("下载到手机") }
                    TextButton(onClick = {
                        val e = conn ?: return@TextButton
                        menuFor = null; busy = true
                        stage = "正在删除 ${n.name} …"
                        scope.launch {
                            try {
                                val cur = path
                                val f = liveFs(e, cur)
                                withContext(Dispatchers.IO) { RemoteHub.blockingTimeout(30000L) { f.delete(n) } }
                                toast = "已删除"
                                val nl = withContext(Dispatchers.IO) { RemoteHub.blockingTimeout(15000L) { f.list(cur) } }
                                nodes = nl
                                searchResults = null
                                if (hist.isNotEmpty() && hist.last().first == cur) hist[hist.lastIndex] = cur to nl
                            } catch (t: Throwable) { toast = RemoteHub.explain(t, e) }
                            busy = false
                        }
                    }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { renameText = n.name; renameFor = n; menuFor = null }) { Text("重命名") }
                    TextButton(onClick = { infoFor = n; menuFor = null }) { Text("属性") }
                }
            },
            confirmButton = { TextButton(onClick = { menuFor = null }) { Text("取消") } }
        )
    }

    renameFor?.let { n ->
        AlertDialog(
            onDismissRequest = { renameFor = null },
            title = { Text("重命名", fontSize = 16.sp) },
            text = {
                Column {
                    Text("原名：${n.name}", fontSize = 11.sp, color = TextDim)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = renameText, onValueChange = { renameText = it }, label = { Text("新名字") }, singleLine = true)
                }
            },
            confirmButton = { TextButton(onClick = { doRename() }) { Text("确定") } },
            dismissButton = { TextButton(onClick = { renameFor = null }) { Text("取消") } }
        )
    }

    if (showMkdir) {
        AlertDialog(
            onDismissRequest = { showMkdir = false },
            title = { Text("新建文件夹", fontSize = 16.sp) },
            text = {
                Column {
                    Text("会建在当前目录：$path", fontSize = 11.sp, color = TextDim)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = mkdirText, onValueChange = { mkdirText = it }, label = { Text("文件夹名") }, singleLine = true)
                }
            },
            confirmButton = { TextButton(onClick = { doMkdir() }) { Text("新建") } },
            dismissButton = { TextButton(onClick = { showMkdir = false }) { Text("取消") } }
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

private fun stripScheme(h: String): String =
    if (h.contains("://")) h.substringAfter("://").trimEnd('/') else h.trimEnd('/')

private fun protoLabel(ps: Set<String>): String = when {
    ps.contains("ftp") && ps.contains("ftps") -> "FTP / FTPS"
    ps.contains("webdav") && ps.contains("alist") -> "WebDAV / AList"
    ps.contains("alist") && ps.contains("webdav") -> "WebDAV / AList"
    else -> ps.first().uppercase()
}

private data class ProtoGuess(val protos: Set<String>, val reason: String)

/**
 * 前缀 + 域名特征 + 端口一起判断（端口是自动填的默认值，不能压过域名/前缀）：
 * 当前协议只要满足所有信号就不提示；有不满足就说明哪几条对不上，并给一键切换。
 * 前缀完全不认识（如 s123://）也会明确提示，不是静默。
 */
private fun guessProtocols(host: String, port: String, proto: String): ProtoGuess? {
    val raw = host.trim().lowercase()
    val signals = ArrayList<Pair<Set<String>, String>>()

    val scheme: Pair<Set<String>, String>? = when {
        raw.startsWith("ftps://") || raw.startsWith("ftpes://") || raw.startsWith("ftp+ssl://") ->
            setOf("ftps", "ftp") to "地址是加密 FTP（ftps://）开头"
        raw.startsWith("ftp://") -> setOf("ftp", "ftps") to "地址是 ftp:// 开头（也兼容 FTPS）"
        raw.startsWith("sftp://") || raw.startsWith("ssh://") -> setOf("sftp") to "地址是 SFTP（ssh://）开头"
        raw.startsWith("smb://") || raw.startsWith("cifs://") -> setOf("smb") to "地址是 SMB/CIFS 开头"
        raw.startsWith("alist://") -> setOf("alist", "webdav") to "地址是 alist:// 开头"
        raw.startsWith("webdavs://") || raw.startsWith("davs://") -> setOf("webdav", "alist") to "地址是 webdavs:// 开头"
        raw.startsWith("webdav://") || raw.startsWith("dav://") -> setOf("webdav", "alist") to "地址是 webdav:// 开头"
        raw.startsWith("http://") || raw.startsWith("https://") -> setOf("webdav", "alist") to "地址是 http(s):// 开头"
        else -> {
            // 写了前缀却不在支持列表里：直接告诉他这个前缀我们不认
            val sc = Regex("^([a-z][a-z0-9+.-]*)://").find(raw)?.groupValues?.get(1)
            if (sc != null) {
                signals.add(emptySet<String>() to "地址前缀“${sc}://”不是这里支持的任何一种协议（支持 ftp、ftps、sftp、smb、webdav、dav、alist、http(s)）")
            }
            null
        }
    }
    scheme?.let { signals.add(it) }

    val hostName = raw.substringBefore('/').substringBefore(':')
    val domain: Pair<Set<String>, String>? = when {
        hostName.startsWith("ftps.") || hostName.startsWith("ftpes.") || hostName.startsWith("ftps-") ->
            setOf("ftps", "ftp") to "域名 $hostName 是加密 FTP（FTPS）主机"
        hostName.startsWith("ftp.") || hostName.startsWith("ftp-") || hostName.contains(".ftp.") ||
            hostName.endsWith("-ftp") -> setOf("ftp", "ftps") to "域名 $hostName 是 FTP 主机"
        hostName.startsWith("sftp.") || hostName.startsWith("ssh.") -> setOf("sftp") to "域名 $hostName 是 SFTP 主机"
        hostName.startsWith("smb.") || hostName.startsWith("cifs.") || hostName.startsWith("nas.") ->
            setOf("smb") to "域名 $hostName 是 SMB/NAS 主机"
        hostName.startsWith("webdav.") || hostName.startsWith("dav.") ||
            hostName.contains("nextcloud") || hostName.contains("owncloud") ->
            setOf("webdav", "alist") to "域名 $hostName 是 WebDAV 服务"
        else -> null
    }
    domain?.let { signals.add(it) }

    when (port.trim().toIntOrNull()) {
        21, 2121 -> signals.add(setOf("ftp", "ftps") to "端口 $port 是 FTP 的")
        990 -> signals.add(setOf("ftps", "ftp") to "端口 990 是 FTPS 的")
        22, 2222 -> signals.add(setOf("sftp") to "端口 $port 是 SFTP 的")
        445 -> signals.add(setOf("smb") to "端口 445 是 SMB 的")
        5244 -> signals.add(setOf("alist", "webdav") to "端口 5244 是 AList 的")
    }

    if (signals.isEmpty()) return null
    if (signals.all { proto in it.first }) return null

    val bad = signals.filter { proto !in it.first }
    val inter = if (bad.isEmpty()) emptySet<String>()
        else bad.drop(1).fold(bad.first().first) { acc, p -> acc.intersect(p.first) }
    val protos = if (inter.isNotEmpty()) inter else bad.firstOrNull()?.first ?: emptySet()
    return ProtoGuess(protos, bad.joinToString("；") { it.second })
}

/** 点一下就能直接看的内容（其余类型不取预览，避免误下载/误安装） */
private val PREVIEW_EXT = setOf(
    "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif", "ico", "svg", "svgz",
    "mp4", "mkv", "webm", "avi", "mov", "3gp", "m4v", "ts", "flv", "wmv",
    "mp3", "flac", "wav", "aac", "m4a", "ogg", "oga", "opus", "ape", "wma", "aiff", "amr",
    "txt", "md", "json", "xml", "html", "htm", "css", "js", "kt", "java", "py", "log", "csv",
    "ini", "conf", "yml", "yaml", "sh", "sql", "pdf", "epub",
    "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "rtf",
    "srt", "ass", "vtt", "lrc", "cbz",
    "readme", "license", "licence", "changelog", "makefile", "install", "copying",
    "authors", "notice", "version", "todo", "manifest", "gemfile", "dockerfile",
    "tex", "rst", "toml", "properties", "gradle", "kts", "bat", "ps1", "cmd", "pl", "rb", "php",
    "c", "h", "cpp", "hpp", "go", "rs", "swift", "ts", "tsx", "jsx", "vue", "lua", "asm", "s"
)

/** 预览缓存整目录清掉：预览只留当前一个文件，不让缓存越堆越多 */
private fun clearPreviewCache(ctx: Context) {
    try {
        val d = File(ctx.cacheDir, "remote_prev")
        if (d.exists()) d.listFiles()?.forEach { try { it.delete() } catch (_: Throwable) {} }
        d.delete()
    } catch (_: Throwable) {}
}

private fun safeName(n: String): String = NameSanitizer.file(n, "remote_preview", 120)

private fun sizeText(b: Long): String {
    if (b <= 0) return "0 B"
    val u = arrayOf("B", "KB", "MB", "GB", "TB")
    var v = b.toDouble(); var i = 0
    while (v >= 1024 && i < u.size - 1) { v /= 1024; i++ }
    return String.format(Locale.US, if (v >= 100) "%.0f %s" else "%.2f %s", v, u[i])
}
