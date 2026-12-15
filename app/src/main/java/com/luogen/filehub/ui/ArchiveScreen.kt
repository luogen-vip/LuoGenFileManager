package com.luogen.filehub.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.luogen.filehub.data.ArchiveEntry
import com.luogen.filehub.data.ArchivePasswordRequired
import com.luogen.filehub.data.ArchiveUtil
import com.luogen.filehub.data.ArchiveWrongPassword
import com.luogen.filehub.data.FileOps
import com.luogen.filehub.data.TypeDetect
import com.luogen.filehub.model.Cat
import com.luogen.filehub.model.FileItem
import com.luogen.filehub.model.extOf
import com.luogen.filehub.model.nameNoExt
import com.luogen.filehub.model.toSizeText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveViewerScreen(ctx: Context, nav: NavStack, path: String) {
    val file = remember(path) { File(path) }
    val scope = rememberCoroutineScope()
    // 上次预览解到 cache 的文件可能留下明文/旧内容：进页面先清掉超过 1 小时的缓存
    LaunchedEffect(Unit) {
        listOf("arcview", "nested").forEach { name ->
            val d = File(ctx.cacheDir, name)
            d.listFiles()?.forEach { f ->
                if (System.currentTimeMillis() - f.lastModified() > 60L * 60 * 1000) runCatching { f.deleteRecursively() }
            }
        }
    }
    var entries by remember { mutableStateOf<List<ArchiveEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var skipBroken by remember { mutableStateOf(true) }
    var showDest by remember { mutableStateOf(false) }
    var prog by remember { mutableStateOf<Prog?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    // 搜索词只在本次进入有效，不跨页面恢复：以前恢复旧搜索词时，
    // 第一次返回只会清搜索，看起来就是「点了没反应，要按两次」
    var filter by remember(path) { mutableStateOf("") }
    // 压缩包内部当前所在的“文件夹”（以 / 结尾的前缀，空 = 根）
    // 直接用 AppState 里的共享状态（不是页面内私有变量）：
    // 页面重建后，旧的返回回调也改得到同一个状态，不会再出现「第一次返回没反应」
    val prefixState = remember(path) { AppState.archivePrefixState(path) }
    var prefix by prefixState
    // 注意：这里绝不能在组合过程中写 prefix（会触发无限重组、整页卡死）。
    // 尾斜杠的规范统一放在 rowsAt() 和设置处处理。
    var pendingEntry by remember { mutableStateOf<ArchiveEntry?>(null) }
    var nestedEntry by remember { mutableStateOf<ArchiveEntry?>(null) }
    var doneDir by remember { mutableStateOf<String?>(null) }
    var doneMsg by remember { mutableStateOf("") }

    // 密码相关：压缩包加密、或某个加密条目要密码时，都从这里要密码
    var password by remember(path) { mutableStateOf<String?>(null) }
    var pwdPrompt by remember { mutableStateOf(false) }
    var pwdInput by remember { mutableStateOf("") }
    var pwdError by remember { mutableStateOf<String?>(null) }
    var pwdWrong by remember { mutableStateOf(false) }
    var pwdNeedForEntry by remember { mutableStateOf<String?>(null) }
    var pwdTick by remember { mutableStateOf(0) }
    var pwdChecking by remember { mutableStateOf(false) }
    var pwdUnverified by remember { mutableStateOf(false) }
    var retryAfterPwd by remember { mutableStateOf<(() -> Unit)?>(null) }

    fun askPassword(hint: String?, wrong: Boolean, retry: (() -> Unit)?) {
        pwdNeedForEntry = hint
        pwdWrong = wrong
        if (!wrong) pwdInput = ""
        pwdError = if (wrong) "密码不正确，再试一次" else null
        retryAfterPwd = retry
        pwdChecking = false
        pwdPrompt = true
    }

    fun friendlyShort(t: Throwable?): String {
        val m = t?.message ?: "未知错误"
        return if (m.length > 60) m.take(60) + "…" else m
    }

    val focusMgr = androidx.compose.ui.platform.LocalFocusManager.current
    fun clearFilter() {
        filter = ""
        AppState.setArchiveFilter(path, "")
    }
    // 离开这个压缩包时把遗留搜索词清掉，下次进来是干净的一层
    DisposableEffect(path) {
        onDispose { try { AppState.setArchiveFilter(path, "") } catch (_: Throwable) {} }
    }
    LaunchedEffect(path) { focusMgr.clearFocus(force = true) }
    // 层级用「栈」记：进目录压一层，返回/上一级弹一层。不再用字符串算父目录，
    // 尾斜杠、多段斜杠这些坑从根上不会再有。
    fun segsOf(p: String): List<String> {
        val out = mutableListOf("")
        if (p.isBlank()) return out
        var acc = ""
        p.trimEnd('/').split('/').forEach { seg ->
            if (seg.isNotEmpty()) {
                acc = if (acc.isEmpty()) "$seg/" else "$acc$seg/"
                out += acc
            }
        }
        return out
    }
    var levels by remember(path) { mutableStateOf(segsOf(AppState.archivePrefix(path))) }
    // 别处直接改了 prefix（点文件后回到它所在目录、或恢复上次层级）时，把栈同步过来
    LaunchedEffect(prefix) {
        if (levels.lastOrNull() != prefix) levels = segsOf(prefix)
    }

    fun goUp(): Boolean {
        if (filter.isNotBlank()) { clearFilter(); return true }
        return if (levels.size > 1) {
            levels = levels.dropLast(1)
            prefix = levels.last()
            true
        } else false
    }

    fun enterDir(full: String) {
        filter = ""
        levels = if (levels.lastOrNull() == full) levels else levels + full
        prefix = full
    }
    // 只挂一个返回处理：先收键盘/清搜索，再退一层，最后才离开压缩包。
    // 之前挂两个处理器时，键盘没关或搜索残留都会把第一次返回「吃掉」，看起来像点了没反应。
    BackHandler(enabled = true) {
        focusMgr.clearFocus(force = true)
        if (!goUp()) {
            AppState.setArchivePrefix(path, "")
            nav.pop()
        }
    }

    LaunchedEffect(path, password, pwdTick) {
        loading = true
        val pw = password
        val r: Pair<com.luogen.filehub.data.ArchiveResult?, Throwable?> = withContext(Dispatchers.IO) {
            try { ArchiveUtil.list(file, pw) to null } catch (t: Throwable) { null to t }
        }
        pwdChecking = false
        if (r.first != null) {
            val res = r.first!!
            entries = res.entries
            error = if (!res.ok) ArchiveUtil.friendlyError(file, res.message) else null
            loading = false
            if (res.ok && pw != null) {
                // 密码对了：关掉密码框，正常显示内容
                pwdPrompt = false
                pwdWrong = false
                pwdError = null
            } else if (!res.ok && pwdPrompt) {
                // 密码框还开着：把原因写在框里，别让用户以为点了没反应
                pwdError = ArchiveUtil.friendlyError(file, res.message.ifBlank { "读取失败" })
            }
            // 能列出文件名的压缩包不在打开时就问密码：点具体加密条目、或解压时再问，
            // 只有连文件名单都读不出来（下面的异常分支）才会一进来就要密码
        } else {
            val t = r.second
            entries = emptyList()
            error = when (t) {
                is ArchiveWrongPassword -> "密码不正确"
                is ArchivePasswordRequired -> "这个压缩包已加密，需要密码"
                else -> "读取失败：${t?.message ?: "未知错误"}"
            }
            if (t is ArchivePasswordRequired || t is ArchiveWrongPassword) {
                if (pwdPrompt) pwdError = "密码不正确，再试一次"
                else askPassword(null, t is ArchiveWrongPassword, null)
            } else if (pwdPrompt) {
                pwdError = "用这个密码打不开：${friendlyShort(t)}"
            }
            loading = false
        }
    }

    /** 解压时撞到密码问题 → 弹框要密码，输完自动重试刚才那步 */
    fun handlePwd(t: Throwable, retry: () -> Unit): Boolean {
        if (t is ArchivePasswordRequired || t is ArchiveWrongPassword) {
            askPassword(null, t is ArchiveWrongPassword, retry)
            return true
        }
        return false
    }

    val root = android.os.Environment.getExternalStorageDirectory().absolutePath
    // 压缩包里其实是扁平路径；这里按当前前缀折叠成“一层”：子目录只出现一行，可以点进去
    class Row(val entry: ArchiveEntry?, val name: String, val isDir: Boolean, val fullPath: String)

    /** 某一层的行（纯函数，给自愈逻辑复用；不掺搜索过滤） */
    fun rowsAt(pfx: String): List<Row> {
        val out = ArrayList<Row>()
        val seenDir = HashSet<String>()
        val pre = if (pfx.isEmpty() || pfx.endsWith("/")) pfx else "$pfx/"
        for (e in entries) {
            if (e.name == pre) continue                       // 目录条目本身不算子项
            if (pre.isNotEmpty() && !e.name.startsWith(pre, ignoreCase = true)) continue
            val rest = e.name.substring(pre.length).trimStart('/')
            if (rest.isEmpty()) continue
            val slash = rest.indexOf('/')
            if (slash >= 0) {
                val d = rest.substring(0, slash + 1)
                // 完整路径不靠拼接，直接用真实条目名的前一段：保证和 entries 里的名字逐字一致
                val full = e.name.substring(0, pre.length + slash + 1)
                if (d != "/" && seenDir.add(d)) out.add(Row(null, d, true, full))
            } else {
                out.add(Row(e, rest, e.isDir, pre + rest))
            }
        }
        return out
    }

    val shown = remember(entries, filter, prefix) {
        val r = rowsAt(prefix)
        if (filter.isBlank()) r else r.filter { it.name.contains(filter, true) }
    }

    // 兜底自愈：万一记住的层级和这个压缩包的实际路径对不上（大小写、旧记录、嵌套包），
    // 就自动往上一层层退，退到有内容的那层；一层都对不上就回根目录。绝不留一整页空白。
    LaunchedEffect(entries, prefix) {
        if (entries.isEmpty() || prefix.isEmpty()) return@LaunchedEffect
        if (rowsAt(prefix).isNotEmpty()) return@LaunchedEffect
        // 用「这一层能不能列出东西」判断，而不是只比名字前缀：
        // 名字前缀能对上但列不出内容（只剩一个同名目录条目）时，也继续往上退
        var seg = prefix.trimEnd('/')
        while (seg.isNotEmpty()) {
            seg = seg.substringBeforeLast('/', "")
            val probe = if (seg.isEmpty()) "" else "$seg/"
            if (rowsAt(probe).isNotEmpty() || probe.isEmpty()) {
                prefix = probe
                return@LaunchedEffect
            }
        }
        prefix = ""
    }

    fun extractAll(dest: String) {
        scope.launch {
            prog = Prog("正在解压", null, "准备中…")
            var pwdIssue: Throwable? = null
            val r = withContext(Dispatchers.IO) {
                try {
                    ArchiveUtil.extract(file, File(dest), skipBroken, password) { done, total, cur ->
                        prog = Prog("正在解压", if (total > 0) done.toFloat() / total else null, cur)
                    }
                } catch (t: Throwable) {
                    pwdIssue = t
                    null
                }
            }
            prog = null
            val issue = pwdIssue
            if (issue != null) {
                if (!handlePwd(issue) { extractAll(dest) }) toast = "解压失败：${issue.message ?: "未知错误"}"
                return@launch
            }
            if (r != null && r.ok) {
                pwdPrompt = false
                pwdWrong = false
                doneDir = dest
                doneMsg = r.message
            } else if (r != null) {
                toast = r.message
            }
        }
    }

    // 包中包：内层压缩包先解到缓存，再作为新的压缩包页面打开；如果内层也加密，会在新页面再要一次密码
    fun openNested(entry: ArchiveEntry) {
        if (entry.encrypted && password == null) {
            askPassword(entry.name, false) { retryAfterPwd = null; openNested(entry) }
            return
        }
        scope.launch {
            prog = Prog("正在解出内层压缩包", null, entry.name)
            var pwdIssue: Throwable? = null
            val out = withContext(Dispatchers.IO) {
                try {
                    val dir = File(ctx.cacheDir, "nested/" + System.currentTimeMillis())
                    dir.mkdirs()
                    val r = ArchiveUtil.extractOne(file, entry.name, dir, password)
                    if (!r.ok) throw IllegalStateException(r.message)
                    // 多层路径必须按安全相对路径找；只按最后一段会在缓存根目录扑空
                    val resolved = com.luogen.filehub.data.SafePath.resolve(dir, entry.name)
                    resolved?.takeIf { it.isFile }
                        ?: dir.walkTopDown().firstOrNull { it.isFile }
                } catch (t: Throwable) {
                    pwdIssue = t
                    null
                }
            }
            prog = null
            val issue = pwdIssue
            if (issue != null) {
                if (!handlePwd(issue) { openNested(entry) }) toast = "打开失败：${issue.message ?: "未知错误"}"
                return@launch
            }
            if (out != null) nav.push(Screen.ArchiveView(out.absolutePath))
            else toast = "没能解出这个内层压缩包"
        }
    }

    fun extractThis(entry: ArchiveEntry) {
        // 加密条目还没密码：先要密码，输对了解压会自动继续
        if (entry.encrypted && password == null) {
            askPassword(entry.name, false) { retryAfterPwd = null; extractThis(entry) }
            return
        }
        scope.launch {
            val base = File(
                android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
                nameNoExt(file.name)
            )
            prog = Prog("正在解压", null, entry.name)
            var pwdIssue: Throwable? = null
            val r = withContext(Dispatchers.IO) {
                try { ArchiveUtil.extractOne(file, entry.name, base, password) } catch (t: Throwable) {
                    pwdIssue = t
                    null
                }
            }
            prog = null
            val issue = pwdIssue
            if (issue != null) {
                if (!handlePwd(issue) { extractThis(entry) }) toast = "解压失败：${issue.message ?: "未知错误"}"
                return@launch
            }
            if (r != null && r.ok) {
                pwdPrompt = false
                pwdWrong = false
                doneDir = base.absolutePath
                doneMsg = r.message
                toast = "已解压：${entry.name}"
            } else if (r != null) {
                toast = r.message
            }
        }
    }

    /** 直接在应用里预览压缩包内的单个条目：解到缓存，不落到 Download */
    fun previewThis(entry: ArchiveEntry) {
        if (entry.encrypted && password == null) {
            askPassword(entry.name, false) { retryAfterPwd = null; previewThis(entry) }
            return
        }
        scope.launch {
            // 每次预览用独立目录：同名同 hash 的旧缓存绝不能复用，失败时也不会打开上一次的内容
            val cache = File(ctx.cacheDir, "arcview/" + System.currentTimeMillis())
            cache.mkdirs()
            prog = Prog("正在解出这一个文件", null, entry.name)
            val r = withContext(Dispatchers.IO) {
                try { ArchiveUtil.extractOne(file, entry.name, cache, password) } catch (_: Throwable) { null }
            }
            prog = null
            // 条目名可能是 a/b/App.kt 这种多层路径，safeTarget 会把目录结构原样落在 cache 下；
            // 不能只按最后一段文件名去 cache 根目录找，否则多层条目会“解压成功但预览找不到”。
            // 先用 SafePath 还原安全相对路径；safeTarget 若因同名改成 name(1)，再递归兜底找。
            val direct = com.luogen.filehub.data.SafePath.resolve(cache, entry.name)
            val target = direct?.takeIf { it.isFile }
                ?: cache.walkTopDown().firstOrNull { it.isFile }
            if (target != null && target.exists() && target.isFile) {
                pendingEntry = null
                openItem(
                    ctx, nav,
                    com.luogen.filehub.model.FileItem(
                        path = target.absolutePath,
                        name = target.name,
                        size = target.length(),
                        mime = ""
                    ),
                    emptyList()
                )
            } else {
                toast = when {
                    r == null -> "这个条目解不出来：可能加密了，或者本身已损坏"
                    !r.ok -> "预览失败：${r.message}"
                    else -> "已经解出内容，但没找到可预览的文件，请改用“解压到 Download”"
                }
            }
        }
    }

    Scaffold(
        containerColor = BgDeep,
        topBar = {
            Column(Modifier.background(SurfaceDark)) {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                if (prefix.isEmpty()) file.name else file.name + " / " + prefix.trimEnd('/'),
                                fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, color = TextMain
                            )
                            Text(
                                "${ArchiveUtil.formatName(file)} · ${entries.size} 个条目 · ${file.length().toSizeText()}" +
                                    (if (entries.any { it.encrypted }) " · 含加密内容" else ""),
                                fontSize = 11.sp, color = TextDim
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = {
                            focusMgr.clearFocus(force = true)
                            if (!goUp()) {
                                AppState.setArchivePrefix(path, "")
                                nav.pop()
                            }
                        }) { Icon(Icons.Filled.ArrowBack, null, tint = TextMain) }
                    },
                    actions = {
                        IconButton(onClick = {
                            FileOps.share(ctx, listOf(FileItem(path = path, name = file.name, mime = "application/octet-stream")))
                        }) { Icon(Icons.Filled.Share, null, tint = TextMain) }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = SurfaceDark)
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 2.dp)
                        .height(44.dp)
                        .clip(RoundedCornerShape(22))
                        .background(SurfaceDark2)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.Search, null, tint = TextDim, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f)) {
                        BasicTextField(
                            value = filter,
                            onValueChange = { filter = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = TextMain, fontSize = 13.sp)
                        )
                        if (filter.isEmpty()) Text("在压缩包里搜索条目…", color = TextDim, fontSize = 13.sp)
                    }
                }
                // 面包屑：现在在第几层一眼看到，任意一层点一下就跳回去
                if (prefix.isNotEmpty()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            file.name,
                            fontSize = 11.5.sp, color = BrandBlue,
                            maxLines = 1,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    focusMgr.clearFocus(force = true)
                                    prefix = ""
                                }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                        var acc = ""
                        prefix.trimEnd('/').split('/').forEach { seg ->
                            if (seg.isNotEmpty()) {
                                acc = if (acc.isEmpty()) "$seg/" else "$acc$seg/"
                                val target = acc
                                Text("/", fontSize = 11.sp, color = TextDim)
                                Text(
                                    seg,
                                    fontSize = 11.5.sp,
                                    color = if (target == prefix) TextMain else BrandBlue,
                                    maxLines = 1,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            focusMgr.clearFocus(force = true)
                                            prefix = target
                                        }
                                        .padding(horizontal = 6.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
        },
        bottomBar = {
            Surface(color = SurfaceDark, shadowElevation = 8.dp) {
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    ActionItem("解压全部", Icons.Filled.Unarchive) { showDest = true }
                    ActionItem("解压到 Download", Icons.Filled.Download) {
                        val d = File(
                            android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
                            nameNoExt(file.name)
                        )
                        extractAll(d.absolutePath)
                    }
                    ActionItem("其他应用打开", Icons.Filled.OpenInNew) { FileOps.openWith(ctx, path) }
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = BrandBlue, strokeWidth = 2.5.dp)
                }
                error != null && entries.isEmpty() -> Column(Modifier.fillMaxSize().padding(20.dp)) {
                    Text(error!!, color = DangerRed, fontSize = 13.sp)
                    Spacer(Modifier.height(10.dp))
                    Row {
                        Button(onClick = { askPassword(null, pwdWrong, null) }) { Text("输入密码") }
                        Spacer(Modifier.width(10.dp))
                        OutlinedButton(onClick = { FileOps.openWith(ctx, path) }) { Text("用其他应用打开") }
                    }
                }
                else -> {
                    // 记住滚动位置：从压缩包里点文件/嵌套压缩包看完返回，停在原来那一行
                    val scrollKey = path + "|" + prefix
                    key(scrollKey) {
                    val memo = AppState.archiveScroll(scrollKey)
                    val listState = rememberLazyListState(
                        initialFirstVisibleItemIndex = memo?.first ?: 0,
                        initialFirstVisibleItemScrollOffset = memo?.second ?: 0
                    )
                    DisposableEffect(Unit) {
                        onDispose {
                            try {
                                AppState.setArchiveScroll(
                                    scrollKey,
                                    listState.firstVisibleItemIndex,
                                    listState.firstVisibleItemScrollOffset
                                )
                            } catch (_: Throwable) {}
                        }
                    }
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    if (prefix.isNotEmpty()) {
                        item {
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable {
                                        focusMgr.clearFocus(force = true)
                                        goUp()
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Filled.KeyboardArrowUp, null, tint = BrandBlue, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("上一级", fontSize = 13.sp, color = BrandBlue)
                            }
                        }
                    }
                    item {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = skipBroken, onCheckedChange = { skipBroken = it })
                            Text("跳过损坏的条目", fontSize = 12.sp, color = TextDim)
                            Spacer(Modifier.weight(1f))
                            Text("点条目可单独解压查看", fontSize = 11.sp, color = TextDim)
                        }
                    }
                    items(count = shown.size) { idx ->
                        val row = shown[idx]
                        val e = row.entry
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    // 先把焦点和键盘收掉：键盘开着时系统会先把返回事件用于关键盘，
                                    // 就会出现「第一次返回没反应、要按第二次」
                                    focusMgr.clearFocus(force = true)
                                    if (row.isDir) {
                                        enterDir(row.fullPath)
                                    } else if (e != null) {
                                        // 记的是这个文件真实的父目录，返回时不会对不上
                                        val dir = e.name.substringBeforeLast('/', "")
                                        AppState.setArchivePrefix(path, if (dir.isEmpty()) "" else "$dir/")
                                        if (isArchiveFile(FileItem(path = e.name, name = e.name.substringAfterLast('/'), mime = "")))
                                            nestedEntry = e
                                        else pendingEntry = e
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(10))
                                    .background(catColor(if (row.isDir) Cat.FILE else catOfName(row.name)).copy(alpha = 0.12f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    if (row.isDir) Icons.Filled.FolderOpen else itemIconFor(row.name),
                                    null,
                                    tint = catColor(if (row.isDir) Cat.FILE else catOfName(row.name)),
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(row.name, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, color = TextMain)
                                if (!row.isDir && e != null) Text(e.size.toSizeText(), fontSize = 11.sp, color = TextDim)
                            }
                            if (e?.encrypted == true) {
                                Icon(Icons.Filled.Lock, null, tint = WarnAmber, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                            }
                            if (!row.isDir) Icon(Icons.Filled.Unarchive, null, tint = TextDim, modifier = Modifier.size(16.dp))
                        }
                    }
                    if (shown.isEmpty() && !loading) {
                        item {
                            Column(Modifier.fillMaxWidth().padding(20.dp)) {
                                Text(
                                    if (prefix.isEmpty()) "这个压缩包里没有可显示的内容"
                                    else "这一层没有内容：${prefix.trimEnd('/')}",
                                    color = TextDim, fontSize = 12.5.sp, lineHeight = 18.sp
                                )
                                Spacer(Modifier.height(8.dp))
                                Row {
                                    if (prefix.isNotEmpty()) {
                                        androidx.compose.material3.TextButton(onClick = { prefix = "" }) {
                                            Text("回到压缩包根目录", color = BrandBlue, fontSize = 12.5.sp)
                                        }
                                    }
                                    androidx.compose.material3.TextButton(onClick = { pwdTick++ }) {
                                        Text("重新读一遍", color = BrandBlue, fontSize = 12.5.sp)
                                    }
                                }
                            }
                        }
                    }
                    item { Spacer(Modifier.height(16.dp)) }
                    }
                    }
                }
            }
        }
    }

    if (showDest) {
        DestPickerDialog(
            title = "解压到",
            startDir = root,
            onDismiss = { showDest = false },
            onPick = { dest ->
                showDest = false
                extractAll(dest)
            }
        )
    }

    nestedEntry?.let { e ->
        AlertDialog(
            onDismissRequest = { nestedEntry = null },
            shape = RoundedCornerShape(22.dp),
            title = { Text("压缩包里的压缩包") },
            text = {
                Text(
                    "「${e.name.substringAfterLast('/')}」本身也是个压缩包。要在应用里直接打开它吗？" +
                        "里面如果还加密，会再让你输一次密码。",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val entry = e
                    nestedEntry = null
                    openNested(entry)
                }) { Text("打开这个压缩包") }
            },
            dismissButton = { TextButton(onClick = { nestedEntry = null }) { Text("取消") } }
        )
    }

    pendingEntry?.let { e ->
        AlertDialog(
            onDismissRequest = { pendingEntry = null },
            shape = RoundedCornerShape(22.dp),
            title = { Text("查看「${e.name.substringAfterLast('/')}」") },
            text = {
                Text(
                    "可以直接预览（只解到缓存，不占 Download 空间）；也可以解压到 Download/${nameNoExt(file.name)} 留在手机里。",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val entry = e
                    previewThis(entry)
                }) { Text("直接预览") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        val entry = e
                        pendingEntry = null
                        extractThis(entry)
                    }) { Text("解压到 Download") }
                    TextButton(onClick = { pendingEntry = null }) { Text("取消") }
                }
            }
        )
    }

    doneDir?.let { dir ->
        AlertDialog(
            onDismissRequest = { doneDir = null },
            shape = RoundedCornerShape(22.dp),
            title = { Text("解压完成") },
            text = { Text(if (doneMsg.isNotBlank()) "$doneMsg\n\n已解压到：\n$dir" else "已解压到：\n$dir", fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = {
                    doneDir = null
                    nav.push(Screen.Browse(dir))
                }) { Text("去查看") }
            },
            dismissButton = { TextButton(onClick = { doneDir = null }) { Text("留在这里") } }
        )
    }

    if (pwdPrompt) {
        AlertDialog(
            onDismissRequest = { pwdPrompt = false; retryAfterPwd = null },
            shape = RoundedCornerShape(22.dp),
            title = { Text(if (pwdWrong) "密码不正确" else "这个压缩包需要密码") },
            text = {
                Column {
                    Text(
                        (pwdNeedForEntry?.let { "「${it.substringAfterLast('/')}」是加密的，需要密码才能解压查看。" }
                            ?: "这个文件和里面的内容已经加密，输入正确密码后才能查看或解压。") +
                            "\n部分压缩包里的文件加密方式不同，如果这个密码不对，可以再试其他密码。",
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = pwdInput,
                        onValueChange = { pwdInput = it; pwdError = null; pwdUnverified = false },
                        singleLine = true,
                        label = { Text("密码") },
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    pwdError?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(it, color = DangerRed, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !pwdChecking, onClick = {
                    val v = pwdInput
                    if (v.isEmpty()) {
                        pwdError = "密码不能为空"
                    } else {
                        fun accept() {
                            password = v
                            pwdPrompt = false
                            pwdWrong = false
                            pwdError = null
                            pwdUnverified = false
                            val again = retryAfterPwd
                            retryAfterPwd = null
                            if (again != null) again.invoke() else pwdTick++
                        }
                        if (pwdUnverified) {
                            // 用户已经确认“无法校验也要试”，直接带入，不再反复卡在密码框
                            accept()
                        } else {
                            pwdError = null
                            pwdChecking = true
                            scope.launch {
                                val okv = withContext(Dispatchers.IO) {
                                    try { ArchiveUtil.verify(file, v) } catch (_: Throwable) { null }
                                }
                                pwdChecking = false
                                if (okv == false) {
                                    pwdWrong = true
                                    pwdError = "密码不正确，再试一次"
                                } else if (okv == null) {
                                    pwdUnverified = true
                                    pwdError = "这个格式无法预检密码；确认要直接用这个密码尝试吗？"
                                } else accept()
                            }
                        }
                    }
                }) { Text(if (pwdChecking) "正在验证…" else if (pwdUnverified) "仍然尝试" else "确定") }
            },
            dismissButton = {
                TextButton(onClick = { pwdPrompt = false; retryAfterPwd = null }) { Text("取消") }
            }
        )
    }

    prog?.let { ProgressDialog(it.title, it.progress, it.msg) }
    toast?.let {
        AlertDialog(
            onDismissRequest = { toast = null },
            shape = RoundedCornerShape(22.dp),
            title = { Text("提示") },
            text = { Text(it) },
            confirmButton = { TextButton(onClick = { toast = null }) { Text("知道了") } }
        )
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.ActionItem(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Column(
        Modifier
            .weight(1f)
            .clip(RoundedCornerShape(12))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, null, tint = BrandBlue, modifier = Modifier.size(20.dp))
        Spacer(Modifier.height(3.dp))
        Text(label, fontSize = 10.sp, color = TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun catOfName(name: String): Cat = TypeDetect.catOf(name, "")

private fun itemIconFor(name: String) = when (extOf(name)) {
    in TypeDetect.IMAGE_EXT -> Icons.Filled.Photo
    in TypeDetect.VIDEO_EXT -> Icons.Filled.Videocam
    in TypeDetect.AUDIO_EXT -> Icons.Filled.Audiotrack
    in TypeDetect.DOC_EXT -> docIcon(extOf(name))
    in TypeDetect.ARCHIVE_EXT -> Icons.Filled.FolderZip
    "apk" -> Icons.Filled.Apps
    else -> certKeyIconFor(name) ?: Icons.Filled.Description
}
