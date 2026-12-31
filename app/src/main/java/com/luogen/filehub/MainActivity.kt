package com.luogen.filehub.ui

import android.Manifest
import android.content.Context
import android.app.SearchManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.luogen.filehub.data.Prefs
import com.luogen.filehub.ui.AppNav
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

private val archiveOpenScope = kotlinx.coroutines.CoroutineScope(
    kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main
)

class MainActivity : ComponentActivity() {
    /** 只用于大文件的后台复制；页面不在也不影响已经发起的一次打开 */
    /** 外部传进来的「文件直链」：先问一句是下载还是用浏览器看 */
    private val pendingDirectLink = mutableStateOf<String?>(null)
    /** 已经处理过的外部文件，避免同一个 intent 在 onResume 里被重复打开 */
    private var handledIntentUri: String? = null
    /** 外部传进来的网址（分享/用其他应用打开），只处理一次 */
    private var handledWebUrl: String? = null
    /** 回前台时最近文件签名：只有真的变了才清缓存重扫，避免每次 resume 都全量重建文档分类 */
    private var resumeSig: String? = null

    private val extScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate
    )

    override fun onDestroy() {
        try { extScope.cancel() } catch (_: Throwable) {}
        try { com.luogen.filehub.data.MediaWatcher.stop() } catch (_: Throwable) {}
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val fromLauncher = intent?.action == Intent.ACTION_MAIN &&
            intent?.hasCategory(Intent.CATEGORY_LAUNCHER) == true &&
            intent?.getBooleanExtra("open_audio", false) != true
        if (intent?.getBooleanExtra("open_audio", false) == true) AppState.audioOpenRequested = true
        if (intent?.getBooleanExtra("open_ftp", false) == true) AppState.ftpOpenRequested = true
        intent?.getStringExtra("open_cat")?.let { AppState.catOpenRequested = it }
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        // 启动就在后台把音频库/容器索引热起来：之后点任何一首（尤其是 lgxa）都能立刻拿到完整队列
        Thread {
            try { com.luogen.filehub.data.FileRepo(this).audios() } catch (_: Throwable) {}
        }.start()
        try { com.luogen.filehub.data.FileWidgets.update(this); com.luogen.filehub.data.FileWidgets.schedule(this) } catch (_: Throwable) {}
        // 无障碍开关秒级感知：从设置里开/关，回来立刻就知道
        try { com.luogen.filehub.data.UninstallCenter.watch(this) } catch (_: Throwable) {}
        try { com.luogen.filehub.data.QuickShortcuts.refresh(this) } catch (_: Throwable) {}
        // 上次批量安装被系统杀了？进来先说一句，别让用户以为都装完了
        try {
            // 先拿真实安装状态核对上一次：装上了就说装上了，绝不再笼统地说「被中断」
            val note = com.luogen.filehub.data.InstallCenter.reconcilePending(this)
            if (note != null) {
                android.widget.Toast.makeText(this, note, android.widget.Toast.LENGTH_LONG).show()
            } else {
                val n = com.luogen.filehub.data.InstallCenter.interruptedCount(this)
                if (n > 0) {
                    android.widget.Toast.makeText(
                        this,
                        "上次批量安装被打断了：还有 $n 个没处理完，需要的话重新勾选再装一次",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                    com.luogen.filehub.data.InstallCenter.clearInterrupted(this)
                }
            }
        } catch (_: Throwable) {}
        // 文件变化监听：下载/删除/移动/新建后界面立刻刷新，不靠手动刷新或杀后台
        try {
            com.luogen.filehub.data.MediaWatcher.start(this) {
                AppState.markDataChanged()
            }
        } catch (_: Throwable) {}
        // 先把上次的播放队列接回来，再恢复导航，播放页才知道该回到哪首歌
        try { com.luogen.filehub.data.AudioHub.ensure(this) } catch (_: Throwable) {}
        // 从桌面图标重新进入时，如果上一次是暂停/划掉后台留下的“表面正在播”，
        // 先真正暂停。只有用户点歌曲/点播放键/点通知栏播放，才允许出声。
        try {
            if (fromLauncher) com.luogen.filehub.data.AudioHub.pauseForLauncherOpen()
        } catch (_: Throwable) {}
        // 进程被清理后重新打开：导航栈回到上次的位置，而不是永远回首页
        try { AppState.restoreSearchFilters() } catch (_: Throwable) {}
        // 从下载/浏览/外部入口直接打开 XAPK/APKS/APKM：统一进分包安装页。
        val splitPath = intent?.getStringExtra("open_split")?.takeIf { File(it).isFile }
        // 被别的 App「用罗根文件管家打开」拉起来时：不恢复上次页面，直接把文件打开成首屏
        val notifyWeb = intent?.getStringExtra("open_web")?.takeIf {
            it.startsWith("http://", true) || it.startsWith("https://", true)
        }
        val web = if (notifyWeb != null || splitPath != null) null else webUrlOf(intent)
        val req = if (web == null && notifyWeb == null && splitPath == null) externalReqOf(intent) else null
        if (splitPath != null) {
            try { AppState.nav.popToHome() } catch (_: Throwable) {}
            AppState.nav.push(Screen.SplitInstall(splitPath))
        } else if (notifyWeb != null) {
            startExternalWeb(notifyWeb)
        } else if (web != null) {
            // GitHub 等 App 用 Custom Tabs 拉起我们时，必须由这个 Activity 自己承载网页。
            // 网页统一由 MainActivity 承载，不再跳独立 Activity、也不再 finish()；
            // 这样返回键能回到文件管家首页，GitHub 等授权 App 也不会误判“浏览器已关闭”。
            startExternalWeb(web)
        } else if (req != null) {
            try { AppState.nav.popToHome() } catch (_: Throwable) {}
            startExternalOpen(req)
        } else {
            try { AppState.nav.restore(Prefs.navRoutes()) } catch (_: Throwable) {}
        }
        // 状态栏与导航栏都刷成页面同色的浅底，配深色图标，顶部不再是一条黑块
        try {
            val barColor = 0xFFF5F7FB.toInt()
            window.statusBarColor = barColor
            window.navigationBarColor = barColor
            androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = true
                isAppearanceLightNavigationBars = true
            }
        } catch (_: Throwable) {
        }
        setContent {
            AppTheme {
                // 全局长按判定统一缩短：列表、网格、保险箱、搜索结果的勾选框都能更早弹出来
                com.luogen.filehub.ui.FastLongPress {
                    AppRoot()
                    pendingDirectLink.value?.let { url ->
                        val name = directNameOf(url)
                        AlertDialog(
                            onDismissRequest = { pendingDirectLink.value = null },
                            title = { Text("这是文件直链") },
                            text = { Text("$name\n\n可以直接用罗根下载（支持断点续传、GitHub 镜像加速、多线程分段），也可以只用浏览器打开这个链接。") },
                            confirmButton = {
                                TextButton(onClick = {
                                    pendingDirectLink.value = null
                                    try {
                                        val nm = name.ifBlank { "download_${System.currentTimeMillis()}" }
                                        com.luogen.filehub.data.DownloadHub.enqueue(
                                            this@MainActivity, url, nm, "application/octet-stream", null, null
                                        )
                                        AppState.nav.popToHome()
                                        com.luogen.filehub.ui.AppState.downloadsOpenRequested = true
                                    } catch (t: Throwable) {
                                        toast("加进下载失败：${t.message ?: "未知原因"}")
                                    }
                                }) { Text("下载") }
                            },
                            dismissButton = {
                                TextButton(onClick = {
                                    pendingDirectLink.value = null
                                    try { AppState.nav.push(Screen.WebUrl(url)) } catch (_: Throwable) {}
                                }) { Text("用浏览器打开") }
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onPause() {
        try {
            Prefs.saveNavRoutes(AppState.nav.routes())
            // commit 会卡主线程：留到 onStop（转场动画结束后）再落盘，别卡在转场帧里
        } catch (_: Throwable) {}
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // 系统卸载弹窗关掉、我们重新拿到焦点：把被后台启动限制拦住的“下一个”补发出去
        try { com.luogen.filehub.data.UninstallCenter.onFocus(hasFocus) } catch (_: Throwable) {}
    }

    override fun onResume() {
        super.onResume()
        try { com.luogen.filehub.data.InstallCenter.setAppFg(true) } catch (_: Throwable) {}
        try {
            com.luogen.filehub.data.MediaWatcher.start(this) {
                AppState.markDataChanged()
            }
        } catch (_: Throwable) {}
        // 在别的 App 下载/删除/移动后回到本 App：先做一次很轻的“最近文件”探活，
        // 只有签名真的变了才 markDataChanged（无条件清缓存会让每次回前台都同步重扫 1600 个目录）。
        // 这个查询必须放 IO：MediaStore 忙的时候一次 recent(12) 也能卡住主线程近 1 秒。
        try {
            extScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val sig = try {
                    com.luogen.filehub.data.FileRepo(this@MainActivity).recent(12)
                        .joinToString("|") { it.path + ":" + it.size + ":" + it.modified }
                } catch (_: Throwable) { null }
                if (sig == null) return@launch
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                    if (resumeSig != null && sig != resumeSig) AppState.markDataChanged()
                    resumeSig = sig
                }
            }
        } catch (_: Throwable) {}
        // 回到前台时顺手探一下目录索引的浅层，别的 App 刚建的文件夹马上能搜到
        try { com.luogen.filehub.data.DirIndex.probeAsync(this) } catch (_: Throwable) {}
        // FTP 开关状态变了，长按菜单里的那条快捷方式要跟着变
        try { com.luogen.filehub.data.QuickShortcuts.refresh(this) } catch (_: Throwable) {}
        // 每次回前台都重读一次无障碍状态：从设置里刚开/刚关都能立刻反映
        try { com.luogen.filehub.data.UninstallCenter.watch(this); com.luogen.filehub.data.UninstallCenter.refreshAcc() } catch (_: Throwable) {}
        // 批量安装还在跑：从系统安装页退回我们这里，立刻把下一个接着弹出来
        try { com.luogen.filehub.data.InstallCenter.onAppResume() } catch (_: Throwable) {}
        // 兜底：万一 onCreate 那一下没接到（系统重建、intent 被后置等），回到前台时再认一次
        try {
            val web = webUrlOf(intent)
            if (web != null) {
                // 网址就走网页通道，别再当成文件去读一遍
                if (web != handledWebUrl) startExternalWeb(web)
            } else {
                val req = externalReqOf(intent)
                if (req != null && req.uri.toString() != handledIntentUri) startExternalOpen(req)
            }
        } catch (_: Throwable) {}
    }

    override fun onStop() {
        try { Prefs.flush() } catch (_: Throwable) {}
        // 切后台就把网页 cookie 落盘：进程随时可能被系统杀掉，没落盘就等于“登录没了”
        try { com.luogen.filehub.data.CookieStore.flush() } catch (_: Throwable) {}
        try { com.luogen.filehub.data.InstallCenter.setAppFg(false) } catch (_: Throwable) {}
        try { com.luogen.filehub.data.MediaWatcher.stop() } catch (_: Throwable) {}
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val fromLauncher = intent.action == Intent.ACTION_MAIN &&
            intent.hasCategory(Intent.CATEGORY_LAUNCHER) &&
            !intent.getBooleanExtra("open_audio", false)
        if (fromLauncher) {
            try { com.luogen.filehub.data.AudioHub.pauseForLauncherOpen() } catch (_: Throwable) {}
        }
        if (intent.getBooleanExtra("open_audio", false)) AppState.audioOpenRequested = true
        if (intent.getBooleanExtra("open_ftp", false)) AppState.ftpOpenRequested = true
        intent.getStringExtra("open_cat")?.let { AppState.catOpenRequested = it }
        val splitPath = intent.getStringExtra("open_split")?.takeIf { File(it).isFile }
        if (splitPath != null) {
            try { AppState.nav.popToHome() } catch (_: Throwable) {}
            AppState.nav.push(Screen.SplitInstall(splitPath))
            return
        }
        val notifyWeb = intent.getStringExtra("open_web")?.takeIf {
            it.startsWith("http://", true) || it.startsWith("https://", true)
        }
        if (notifyWeb != null) {
            startExternalWeb(notifyWeb)
            return
        }
        val web = webUrlOf(intent)
        if (web != null) {
            startExternalWeb(web)
            return
        }
        val req = externalReqOf(intent)
        if (req != null) {
            try { AppState.nav.popToHome() } catch (_: Throwable) {}
            startExternalOpen(req)
        }
    }

    /** 从「用其他应用打开」的网址、「分享」或文字选择里取出要打开的网址 */
    private fun webUrlOf(i: Intent?): String? {
        if (i == null) return null
        when (i.action) {
            Intent.ACTION_VIEW -> {
                val d = i.data?.toString() ?: return null
                return d.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
            }
            Intent.ACTION_SEND -> {
                if (i.type?.startsWith("text/") != true) return null
                @Suppress("DEPRECATION")
                val txt = i.getStringExtra(Intent.EXTRA_TEXT) ?: return null
                return searchUrlOf(txt)
            }
            // 系统长按文字选「网页搜索 / 用浏览器搜索」时走这个 action
            Intent.ACTION_WEB_SEARCH, Intent.ACTION_SEARCH -> {
                val q = i.getStringExtra(SearchManager.QUERY)
                    ?: i.getStringExtra(Intent.EXTRA_TEXT)
                return searchUrlOf(q)
            }
            // 部分系统/输入法的文字选择菜单走 PROCESS_TEXT
            Intent.ACTION_PROCESS_TEXT -> {
                @Suppress("DEPRECATION")
                val txt = i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
                return searchUrlOf(txt)
            }
            else -> return null
        }
    }

    /** 把选中的文字变成可打开的网址：本来就是网址就直开，否则用百度搜索 */
    private fun searchUrlOf(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isBlank()) return null
        val found = Regex("https?://[^\\s\\u3000\"<>）)】]+").find(text)
        if (found != null) return found.value
        if (text.startsWith("http://", true) || text.startsWith("https://", true)) return text
        if (Regex("^[A-Za-z0-9._-]+\\.[A-Za-z0-9._-]+(/.*)?$").matches(text)) {
            return "https://$text"
        }
        return "https://www.baidu.com/s?wd=" + Uri.encode(text)
    }

    /** 直接用内置浏览器打开外部传来的网址：不沿用上次那个页面的地址 */
    private fun startExternalWeb(url: String) {
        handledWebUrl = url
        // 链接直接指向一个文件（.apk/.zip/.mp4…）先问下载还是浏览器，别闷头去渲染
        if (looksLikeFileLink(url)) {
            try { AppState.nav.popToHome() } catch (_: Throwable) {}
            pendingDirectLink.value = url
            toast("这是文件直链，选下载或浏览器打开")
            return
        }
        try {
            AppState.nav.popToHome()
            AppState.nav.push(Screen.WebUrl(url))
            toast("正在打开网页")
        } catch (t: Throwable) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (_: Throwable) {
                toast("打不开这个网址")
            }
        }
    }

    /** 网页扩展名不代表文件；这些就是普通页面，仍然走浏览器 */
    private val PAGE_EXT = setOf("html", "htm", "xhtml", "shtml", "php", "asp", "aspx", "jsp", "do", "action", "cgi")

    private fun directNameOf(url: String): String {
        val seg = try { Uri.parse(url).lastPathSegment ?: "" } catch (_: Throwable) { "" }
        val decoded = try { Uri.decode(seg) } catch (_: Throwable) { seg }
        return decoded.ifBlank { "下载文件" }
    }

    /** 判断是不是“点开就是一个文件”的直链：看路径最后一段有没有文件扩展名 */
    private fun looksLikeFileLink(url: String): Boolean {
        val seg = try { Uri.parse(url).lastPathSegment ?: return false } catch (_: Throwable) { return false }
        val ext = seg.substringAfterLast('.', "").lowercase()
        if (ext.isBlank() || ext.length > 6) return false
        if (ext in PAGE_EXT) return false
        return ext.all { it.isLetterOrDigit() }
    }

    private data class OpenReq(val uri: Uri, val name: String, val mime: String)

    /** 判断这次启动是不是「打开某个文件」，并把 uri / 文件名 / mime 取出来 */
    private fun externalReqOf(i: Intent?): OpenReq? {
        if (i == null) return null
        val action = i.action
        if (action != Intent.ACTION_VIEW && action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return null
        val uri = i.data ?: run {
            @Suppress("DEPRECATION")
            i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        } ?: return null
        val scheme = uri.scheme?.lowercase()
        if (scheme.isNullOrBlank()) return null
        // 网址不是文件：交给网页通道，这里直接退出，避免又提示“读取不到文件内容”
        if (scheme == "http" || scheme == "https") return null
        return try {
            // 有些文件管理器不带 type，从 content provider 或后缀再取一次，避免“能选到我们、却判定不出类型”
            val mime = i.type?.takeIf { it.isNotBlank() && it != "application/octet-stream" }
                ?: runCatching { contentResolver.getType(uri) }.getOrNull().orEmpty()
            OpenReq(uri, com.luogen.filehub.data.ExternalOpen.nameOf(this, uri, uri.lastPathSegment ?: "外部文件"), mime)
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * 真正打开外部传来的文件。
     * 复制一律在后台线程做：主线程碰一下就卡，几 MB 的文件都足以让人看到“无响应”。
     */
    private fun startExternalOpen(req: OpenReq) {
        handledIntentUri = req.uri.toString()
        // 视频直接交给播放器读原始地址：几百 MB 的视频不用复制一份，点开就播
        val nameLow = req.name.lowercase()
        val isVideo = req.mime.startsWith("video/") ||
            nameLow.endsWith(".mp4") || nameLow.endsWith(".mkv") || nameLow.endsWith(".webm") ||
            nameLow.endsWith(".mov") || nameLow.endsWith(".avi") || nameLow.endsWith(".3gp") ||
            nameLow.endsWith(".m4v") || nameLow.endsWith(".flv") || nameLow.endsWith(".ts") ||
            nameLow.endsWith(".m3u8")
        // 立刻给一个“收到了”的反馈：能看见这句，就说明系统确实把文件交给我们了
        toast("正在打开：${req.name}")
        if (isVideo) {
            AppState.nav.push(Screen.ExternalVideo(req.uri.toString(), req.name))
            return
        }
        AppState.externalBusy = req.name
        extScope.launch {
            val eo = com.luogen.filehub.data.ExternalOpen
            val item = try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    eo.materialize(this@MainActivity, req.uri.toString(), req.name, req.mime)
                }
            } finally {
                AppState.externalBusy = null
            }
            if (item == null) {
                toast("读取不到文件内容（可能另一个应用没有授予读取权限）")
            } else {
                openSafely(item)
            }
        }
    }

    private fun openSafely(item: com.luogen.filehub.model.FileItem) {
        try {
            openItem(this, AppState.nav, item, listOf(item))
        } catch (t: Throwable) {
            toast("这个文件打不开：${item.name}")
        }
    }

    private fun toast(msg: String) {
        try {
            android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show()
        } catch (_: Throwable) {
        }
    }
}

/** 从没有 NavStack 的界面（下载面板等）打开分包安装页；普通 APK 返回 false。 */
fun openSplitInstall(ctx: Context, path: String): Boolean {
    if (!com.luogen.filehub.data.SplitApk.isContainer(path)) return false
    return try {
        ctx.startActivity(
            Intent(ctx, MainActivity::class.java)
                .putExtra("open_split", path)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    } catch (_: Throwable) {
        false
    }
}

fun hasAllFilesAccess(ctx: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= 30) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }
}

@Composable
fun AppRoot() {
    val ctx = LocalContext.current
    val nav = AppState.nav
    var granted by remember { mutableStateOf(hasAllFilesAccess(ctx)) }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        granted = hasAllFilesAccess(ctx) || result.values.any { it }
        if (granted) { AppState.invalidateCounts(); AppState.dropAllLists() }
    }

    // 预热目录缓存，复制/移动选择目标文件夹时第一次打开也快
    LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val ext = android.os.Environment.getExternalStorageDirectory().absolutePath
            val common = mutableListOf(ext, "/storage")
            listOf(
                android.os.Environment.DIRECTORY_DOWNLOADS,
                android.os.Environment.DIRECTORY_DCIM,
                android.os.Environment.DIRECTORY_PICTURES,
                android.os.Environment.DIRECTORY_MOVIES,
                android.os.Environment.DIRECTORY_MUSIC,
                android.os.Environment.DIRECTORY_DOCUMENTS
            ).forEach { common.add("$ext/$it") }
            com.luogen.filehub.ui.DirCache.prewarm(common)
            // 目录索引：读上次落盘的那份，并顺手在后台刷新，搜索时就不必现扫
            try { com.luogen.filehub.data.DirIndex.init(ctx) } catch (_: Throwable) {}
        }
    }

    var showPerm by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(500)
        if (!hasAllFilesAccess(ctx)) showPerm = true
    }
    // 从系统设置回来时自动检测：只在 ON_RESUME 查一次。
    // 原来的 while(true) 每 1.2 秒查一次 PackageManager，页面看不见也在跑，纯属耗电。
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                val now = hasAllFilesAccess(ctx)
                if (now && !granted) {
                    granted = true
                    AppState.invalidateCounts()
                    AppState.dropAllLists()
                }
                if (now) showPerm = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    LaunchedEffect(AppState.ftpOpenRequested) {
        if (AppState.ftpOpenRequested) {
            AppState.ftpOpenRequested = false
            try { nav.push(Screen.Ftp) } catch (_: Throwable) {}
        }
    }
    LaunchedEffect(AppState.catOpenRequested) {
        val name = AppState.catOpenRequested
        if (name != null) {
            AppState.catOpenRequested = null
            catByName(name)?.let { c ->
                try {
                    AppState.nav.popToHome()
                    AppState.nav.push(Screen.CatList(c))
                } catch (_: Throwable) {}
            }
        }
    }
    LaunchedEffect(AppState.audioOpenRequested) {
        if (AppState.audioOpenRequested) {
            AppState.audioOpenRequested = false
            try {
                if (com.luogen.filehub.data.AudioHub.playlist.isNotEmpty()) {
                    // 先回到首页再进播放页：点几次卡片也只会有一层播放页，
                    // 不会出现“按返回没反应、要连按两下才回首页”
                    nav.popToHome()
                    nav.push(Screen.AudioView(com.luogen.filehub.data.AudioHub.playlist, com.luogen.filehub.data.AudioHub.index, autoPlay = false))
                }
            } catch (_: Throwable) {}
        }
    }
    // 通知栏播放控制需要通知权限（Android 13+）
    if (Build.VERSION.SDK_INT >= 33) {
        val nm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
        LaunchedEffect(Unit) {
            try {
                val ok = androidx.core.content.ContextCompat.checkSelfPermission(
                    ctx, android.Manifest.permission.POST_NOTIFICATIONS
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                if (!ok) nm.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            } catch (_: Throwable) {}
        }
    }
    AppNav(ctx, nav)

    // 加密文件解密入口：任何页面点开 .lgc 都从这里要密码
    com.luogen.filehub.ui.CryptUi.target?.let { t ->
        com.luogen.filehub.ui.DecryptDialog(
            item = t,
            onDismiss = { com.luogen.filehub.ui.CryptUi.target = null },
            onOpened = { f ->
                com.luogen.filehub.ui.CryptUi.target = null
                openItem(
                    ctx, nav,
                    com.luogen.filehub.model.FileItem(path = f.absolutePath, name = f.name, mime = ""),
                    listOf()
                )
            }
        )
    }

    // 从别的 App 转进来的大文件要复制一份，复制期间给明确提示，别让人以为点了没反应
    AppState.externalBusy?.let { busyName ->
        Box(
            Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0x88000000)),
            contentAlignment = Alignment.Center
        ) {
            Column(
                Modifier
                    .background(SurfaceDark, RoundedCornerShape(16.dp))
                    .padding(horizontal = 26.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator(color = BrandBlue, strokeWidth = 2.5.dp, modifier = Modifier.size(30.dp))
                Spacer(Modifier.height(12.dp))
                Text("正在打开…", color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                if (busyName.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(busyName, color = TextDim, fontSize = 12.sp, maxLines = 2)
                }
            }
        }
    }

    if (showPerm) {
        AlertDialog(
            onDismissRequest = { },
            title = { Text("需要所有文件访问权限") },
            text = {
                Text("授权后才能真正扫描、预览、复制、移动、压缩和解压手机里的全部文件。首页已经可以先看，随时点下面去授权。", fontSize = 14.sp)
            },
            confirmButton = {
                TextButton(onClick = {
                    if (Build.VERSION.SDK_INT >= 30) {
                        try {
                            ctx.startActivity(
                                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + ctx.packageName))
                            )
                        } catch (_: Throwable) {
                            ctx.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                        }
                    } else {
                        permLauncher.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
                    }
                }) { Text("去授权") }
            },
            dismissButton = {
                TextButton(onClick = {
                    granted = hasAllFilesAccess(ctx)
                    if (granted) {
                        showPerm = false
                    } else {
                        android.widget.Toast.makeText(ctx, "还没有授权，部分文件可能看不到", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }) { Text("我已授权，重新检测") }
            }
        )
    }
}

class NavStack {
    val stack = mutableStateListOf<Screen>(Screen.Home)

    val current: Screen get() = stack.last()

    fun push(s: Screen) {
        if (stack.size > 24) stack.removeAt(1)
        stack.add(s)
    }

    fun pop() {
        if (stack.size > 1) stack.removeAt(stack.size - 1)
    }

    fun popToHome() {
        while (stack.size > 1) stack.removeAt(stack.size - 1)
    }

    fun replace(s: Screen) {
        if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
        stack.add(s)
    }

    /** 把整个导航栈编码成字符串，进程被清理后还能原样恢复 */
    fun routes(): List<String> = stack.map { it.route() }

    fun restore(routes: List<String>) {
        if (routes.isEmpty()) return
        val out = ArrayList<Screen>()
        routes.forEach { route ->
            val s = routeToScreen(route) ?: return@forEach
            // routeToScreen 每次都 new 一个实例，用引用相等永远比不出重复，恢复后会堆出
            // 一串同路由页面，用户要连按好几次返回才能退出去。按 route 去重才对。
            if (s !is Screen.Home && out.none { it.route() == s.route() }) out.add(s)
        }
        if (out.isEmpty()) return
        stack.clear()
        stack.add(Screen.Home)
        out.take(23).forEach { stack.add(it) }
    }
}

sealed class Screen {
    object Home : Screen()
    // id 让分类页在查看器返回后仍是同一个页面实例，目录/搜索状态不会丢
    data class CatList(val cat: com.luogen.filehub.model.Cat, val id: Long = System.nanoTime()) : Screen()
    // id 让每一次“从某处点进文件夹”都是一个独立浏览页，返回不会串目录
    data class Browse(val dir: String, val id: Long = System.nanoTime()) : Screen()
    // scope：dir=从某个文件夹点进来的（只看这个文件夹），cat=从「图片/视频」分类点进来的（全机同类都算）
    data class ImageView(val paths: List<String>, val start: Int, val scope: String = "dir") : Screen()
    data class VideoView(val paths: List<String>, val start: Int, val scope: String = "dir") : Screen()
    data class AudioView(val paths: List<String>, val start: Int, val autoPlay: Boolean = true) : Screen()
    /** 视频直接播放外部传来的 content:// 地址，不复制、不占空间 */
    data class ExternalVideo(val uri: String, val name: String) : Screen()
    data class TextView(val path: String, val readOnly: Boolean = false) : Screen()
    // 本地网页：用内置 WebView 真渲染（可切源码、可外部浏览器打开、可分享）
    // sourcePath：由 EML/字幕等原文件生成的缓存网页；源码编辑必须写回原文件，不能改缓存
    data class WebView(val path: String, val sourcePath: String? = null) : Screen()
    /** 直接看一个网址（搜索、粘贴链接用），不落地文件 */
    data class WebUrl(val url: String, val id: Long = System.nanoTime()) : Screen()
    // 文档：docx/xlsx/pptx/odt/rtf/doc 还原排版后用 WebView 渲染，可富文本编辑另存
    data class DocView(val path: String) : Screen()
    data class PdfView(val path: String) : Screen()
    data class ArchiveView(val path: String) : Screen()
    /** 字体文件：用系统字体引擎直接渲染样张 */
    data class FontView(val path: String) : Screen()
    /** JKS/PKCS12/BKS 等密钥库：可输入仓库密码/别名密码，只读查看证书与指纹 */
    data class Keystore(val path: String) : Screen()
    data class Model3D(val path: String) : Screen()
    /** 字节码 / 可执行文件：dex、class、elf(.so/.o/.ko)、.a、vdex、oat */
    data class Bytecode(val path: String) : Screen()
    /** 游戏 ROM：识别机型、检查文件头，并交给本机已装模拟器打开 */
    data class Rom(val path: String) : Screen()
    /** 内置内核直接玩 */
    data class Retro(val path: String) : Screen()
    /** 乐谱：MIDI 钢琴卷帘（可播放）/ MuseScore / MusicXML */
    data class Score(val path: String) : Screen()
    /** 格式自检：内置样本逐条验证 */
    object SelfTest : Screen()
    /** 代码：语法高亮 + 行号 */
    data class CodeView(val path: String) : Screen()
    /** SVG / SVGZ：预览 · 源码 · 十六进制 · 导出 PNG */
    data class SvgView(val path: String) : Screen()
    data class GlobalSearch(val query: String) : Screen()
    data class CleanCat(val cat: com.luogen.filehub.model.Cat) : Screen()
    data class AppClean(val packageName: String) : Screen()
    object Vault : Screen()
    object Ftp : Screen()
    object UsbTool : Screen()
    data class Remote(val prefill: String? = null) : Screen()
    data class VaultViewer(val cachedPath: String, val name: String) : Screen()
    /** XAPK / APKS / APKM 的分包安装页 */
    data class SplitInstall(val path: String) : Screen()
}

private val FONT_EXT = setOf("ttf", "otf", "ttc", "otc", "dfont", "pfb", "pfm", "woff", "woff2", "eot", "hwt", "mtz", "theme", "hwt2", "ztheme")

/** 直接进 ROM 页的主机格式（zip/7z 这类仍走压缩包浏览） */
private val ROM_DIRECT_EXT = setOf(
    "nes", "unf", "unif", "fds", "sfc", "smc", "swc", "fig", "bs",
    "gb", "gbc", "gba", "nds", "3ds", "cci", "cxi", "3dsx", "n64", "z64", "v64",
    "gen", "smd", "32x", "sms", "gg", "sg", "pce", "sgx", "ngp", "ngc",
    "vb", "lnx", "a26", "a52", "a78", "j64", "jag", "vec", "col", "int",
    "wad", "wbfs", "wia", "rvz", "gcm", "wud", "wux", "wup", "rpx",
    "nsp", "xci", "nca", "nro", "nsz", "pbp", "cso", "chd", "xex", "xbe", "rom"
)

private fun enc(s: String): String = try { android.net.Uri.encode(s) } catch (_: Throwable) { s }
private fun dec(s: String): String = try { android.net.Uri.decode(s) } catch (_: Throwable) { s }

private fun Screen.route(): String = when (this) {
    is Screen.Home -> "home"
    is Screen.CatList -> "cat|" + cat.name
    is Screen.Browse -> "browse|" + id + "|" + enc(dir)
    is Screen.ImageView -> "image|" + scope + "|" + enc(paths.getOrNull(start) ?: paths.firstOrNull().orEmpty())
    is Screen.VideoView -> "video|" + scope + "|" + enc(paths.getOrNull(start) ?: paths.firstOrNull().orEmpty())
    is Screen.AudioView -> "audio|" + start
    is Screen.ExternalVideo -> "extvideo|" + enc(uri) + "|" + enc(name)
    is Screen.TextView -> "text|" + enc(path) + (if (readOnly) "|ro" else "")
    is Screen.WebView -> "web|" + enc(path) + "|" + enc(sourcePath ?: "")
    is Screen.WebUrl -> "weburl|" + enc(url)
    is Screen.DocView -> "doc|" + enc(path)
    is Screen.PdfView -> "pdf|" + enc(path)
    is Screen.ArchiveView -> "archive|" + enc(path)
    is Screen.FontView -> "font|" + enc(path)
    is Screen.Keystore -> "keystore|" + enc(path)
    is Screen.Model3D -> "model3d|" + enc(path)
    is Screen.Bytecode -> "bytecode|" + enc(path)
    is Screen.Rom -> "rom|" + enc(path)
    is Screen.Retro -> "retro|" + enc(path)
    is Screen.Score -> "score|" + enc(path)
    is Screen.SelfTest -> "selftest"
    is Screen.CodeView -> "code|" + enc(path)
    is Screen.SvgView -> "svg|" + enc(path)
    is Screen.GlobalSearch -> "search|" + enc(query)
    is Screen.CleanCat -> "clean|" + cat.name
    is Screen.AppClean -> "appclean|" + enc(packageName)
    is Screen.Vault -> "vault"
    is Screen.Ftp -> "ftp"
    is Screen.UsbTool -> "usbtool"
    is Screen.Remote -> "remote|" + enc(prefill ?: "")
    is Screen.VaultViewer -> "vv|" + enc(cachedPath) + "|" + enc(name)
    is Screen.SplitInstall -> "splitinstall|" + enc(path)
}

private fun catByName(name: String): com.luogen.filehub.model.Cat? =
    com.luogen.filehub.model.Cat.values().firstOrNull { it.name == name }

private fun routeToScreen(route: String): Screen? {
    val p = route.split("|")
    fun path(i: Int): String? {
        if (i >= p.size) return null
        val v = dec(p[i])
        return v.ifEmpty { null }
    }
    return when (p.firstOrNull()) {
        "home" -> Screen.Home
        "cat" -> catByName(p.getOrNull(1) ?: "")?.let { Screen.CatList(it) }
        "browse" -> {
            val d = path(2) ?: return null
            val f = File(d)
            if (f.exists() && f.isDirectory) Screen.Browse(d, p.getOrNull(1)?.toLongOrNull() ?: (d.hashCode().toLong())) else null
        }
        "image", "video" -> {
            val isImg = p.firstOrNull() == "image"
            // 新格式 image|scope|path；老格式 image|path 按 dir 处理
            val sc = (p.getOrNull(1) ?: "").takeIf { it == "dir" || it == "cat" } ?: "dir"
            val raw = if (p.getOrNull(1) == "dir" || p.getOrNull(1) == "cat") p.getOrNull(2) else p.getOrNull(1)
            val f = raw?.let { dec(it) }?.let { File(it) }?.takeIf { it.exists() && it.isFile }
            f?.let { if (isImg) Screen.ImageView(listOf(it.absolutePath), 0, sc) else Screen.VideoView(listOf(it.absolutePath), 0, sc) }
        }
        "extvideo" -> {
            val u = path(1)
            if (u == null) null else Screen.ExternalVideo(u, path(2) ?: "视频")
        }
        "audio" -> {
            val hub = com.luogen.filehub.data.AudioHub
            if (hub.playlist.isEmpty()) null else Screen.AudioView(hub.playlist, hub.index.coerceIn(0, hub.playlist.size - 1), autoPlay = false)
        }
        "appclean" -> path(1)?.let { Screen.AppClean(it) }
        "text" -> path(1)?.let { File(it) }?.takeIf { it.exists() && it.isFile }?.let {
            Screen.TextView(it.absolutePath, path(2) == "ro")
        }
        "web" -> path(1)?.let { File(it) }?.takeIf { it.exists() && it.isFile }?.let {
            val src = path(2)?.takeIf { p -> p.isNotBlank() }?.let { p -> File(dec(p)) }?.absolutePath
            Screen.WebView(it.absolutePath, src)
        }
        "weburl" -> path(1)?.let { Screen.WebUrl(it) }
        "splitinstall" -> path(1)?.let { File(it) }?.takeIf { it.exists() && it.isFile }?.let { Screen.SplitInstall(it.absolutePath) }
        "doc" -> path(1)?.let { File(it) }?.takeIf { it.exists() && it.isFile }?.let { Screen.DocView(it.absolutePath) }
        "font" -> path(1)?.let { File(it) }?.takeIf { it.exists() && it.isFile }?.let { Screen.FontView(it.absolutePath) }
        "keystore" -> path(1)?.let { File(it) }?.takeIf { it.exists() && it.isFile }?.let { Screen.Keystore(it.absolutePath) }
        "model3d" -> path(1)?.let { File(it) }?.takeIf { it.exists() && it.isFile }?.let { Screen.Model3D(it.absolutePath) }
        "bytecode" -> path(1)?.let { File(it) }?.takeIf { it.exists() && it.isFile }?.let { Screen.Bytecode(it.absolutePath) }
        "rom" -> path(1)?.let { File(it) }?.takeIf { it.exists() && it.isFile }?.let { Screen.Rom(it.absolutePath) }
        "retro" -> path(1)?.let { File(it) }?.takeIf { it.exists() && it.isFile }?.let { Screen.Retro(it.absolutePath) }
        "score" -> path(1)?.let { File(it) }?.takeIf { it.exists() && it.isFile }?.let { Screen.Score(it.absolutePath) }
        "selftest" -> Screen.SelfTest
        "usbtool" -> Screen.UsbTool
        "code" -> path(1)?.let { File(it) }?.takeIf { it.exists() && it.isFile }?.let { Screen.CodeView(it.absolutePath) }
        "svg" -> path(1)?.let { File(it) }?.takeIf { it.exists() && it.isFile }?.let { Screen.SvgView(it.absolutePath) }
        "pdf" -> path(1)?.let { File(it) }?.takeIf { it.exists() && it.isFile }?.let { Screen.PdfView(it.absolutePath) }
        "archive" -> path(1)?.let { File(it) }?.takeIf { it.exists() && it.isFile }?.let { Screen.ArchiveView(it.absolutePath) }
        "search" -> path(1)?.let { Screen.GlobalSearch(it) }
        "clean" -> catByName(p.getOrNull(1) ?: "")?.let { Screen.CleanCat(it) }
        "vault" -> Screen.Vault
        "ftp" -> Screen.Ftp
        "remote" -> Screen.Remote(path(1)?.takeIf { it.isNotBlank() })
        "vv" -> {
            val c = path(1) ?: return null
            if (File(c).exists()) Screen.VaultViewer(c, dec(p.getOrNull(2) ?: "")) else null
        }
        else -> null
    }
}

/** 这个文件名能不能交给内置播放器（lgxa 等罗根音频容器按内部 kind 判断） */
private fun playableAudioName(name: String): Boolean {
    val e = name.substringAfterLast('.', "").lowercase()
    if (e in com.luogen.filehub.data.Lgx.EXTS)
        return com.luogen.filehub.data.Lgx.catOfExt(e) == com.luogen.filehub.model.Cat.AUDIO
    return com.luogen.filehub.data.AudioView.playable(name)
}

/** 真能播才进播放器：AIFF/CAF 未压缩走桥接，WMA/SPX/ALAC 之类直接讲清楚原因 */
private fun audioBlockReason(ctx: android.content.Context, f: File): String? =
    try { com.luogen.filehub.data.AudioBridge.reason(f) } catch (_: Throwable) { null }

private fun tellCantPlay(ctx: android.content.Context, f: File, reason: String) {
    android.widget.Toast.makeText(ctx, reason, android.widget.Toast.LENGTH_LONG).show()
}

/**
 * 播放队列：优先用当前页的兄弟列表（音频分类/搜索结果都算）；没有兄弟时扫同一目录补全。
 * 只放“真能播”的（滤掉 0 字节和放不了的格式），避免队列里混进 0:00 的条目。
 */
private fun audioQueueFor(
    item: com.luogen.filehub.model.FileItem,
    siblings: List<com.luogen.filehub.model.FileItem>
): Pair<List<String>, Int> {
    fun ok(it: com.luogen.filehub.model.FileItem): Boolean =
        !it.isDir && playableAudioName(it.name) &&
            try { File(it.path).length() > 0L } catch (_: Throwable) { false }
    var audios = siblings.filter { ok(it) }
    if (!audios.any { it.path == item.path }) {
        val disk = try { File(item.path).parentFile?.listFiles() } catch (_: Throwable) { null }
        if (!disk.isNullOrEmpty()) {
            val fromDisk = disk.filter { it.isFile && it.length() > 0L && playableAudioName(it.name) }
                .sortedBy { it.name.lowercase() }
                .map { com.luogen.filehub.model.FileItem(path = it.absolutePath, name = it.name, size = it.length(), modified = it.lastModified()) }
            if (fromDisk.any { it.path == item.path }) audios = fromDisk
        }
    }
    val list = if (audios.any { it.path == item.path }) audios.map { it.path } else listOf(item.path)
    return list to list.indexOf(item.path).coerceAtLeast(0)
}

/** 按分类组队列：容器（lgxv/lgxi…）也算同类；当前项一定在队列里 */
private fun mediaQueueFor(
    item: com.luogen.filehub.model.FileItem,
    siblings: List<com.luogen.filehub.model.FileItem>,
    cat: com.luogen.filehub.model.Cat
): Pair<List<String>, Int> {
    fun isCat(it: com.luogen.filehub.model.FileItem): Boolean =
        !it.isDir && try {
            com.luogen.filehub.data.TypeDetect.catOf(it.name, it.mime) == cat
        } catch (_: Throwable) { false }
    var list = siblings.filter { isCat(it) }
    if (!list.any { it.path == item.path }) {
        val disk = try { File(item.path).parentFile?.listFiles() } catch (_: Throwable) { null }
        if (!disk.isNullOrEmpty()) {
            val fromDisk = disk.filter { it.isFile }.filter { f ->
                try {
                    com.luogen.filehub.data.TypeDetect.catOfFile(f) == cat
                } catch (_: Throwable) { false }
            }.sortedBy { it.name.lowercase() }
                .map { com.luogen.filehub.model.FileItem(path = it.absolutePath, name = it.name, size = it.length(), modified = it.lastModified()) }
            if (fromDisk.any { it.path == item.path }) list = fromDisk
        }
    }
    val paths = if (list.any { it.path == item.path }) list.map { it.path } else listOf(item.path)
    return paths to paths.indexOf(item.path).coerceAtLeast(0)
}

/** 统一的“打开文件”入口：按类型跳对应查看器 */
private val WEB_EXT = setOf("html", "htm", "xhtml", "xht", "shtml", "shtm")

fun openItem(ctx: Context, nav: NavStack, item: com.luogen.filehub.model.FileItem, siblings: List<com.luogen.filehub.model.FileItem>) {
    // 本应用加密的单文件：先要密码，解开到缓存再走正常打开流程
    if (com.luogen.filehub.data.FileCrypt.isEncrypted(item.name)) {
        com.luogen.filehub.ui.CryptUi.target = item
        return
    }
    val file = File(item.path)
    if (!file.exists()) {
        android.widget.Toast.makeText(ctx, "文件不存在或已被移动：${item.name}", android.widget.Toast.LENGTH_LONG).show()
        return
    }
    // 搜索结果里可能混着文件夹：点文件夹必须进目录，不能当文件丢给系统
    if (file.isDirectory) {
        nav.push(Screen.Browse(file.absolutePath))
        return
    }
    // XAPK / APKS / APKM 是分包容器，不能交系统安装器（系统只会把它当坏 APK）。
    // 这里放在所有“打开文件”分支之前，所以文件列表、搜索、下载、U 盘、外部应用
    // “用罗根打开”点到同一个文件时，都会进同一个分包安装页，不再各走各的。
    if (com.luogen.filehub.data.SplitApk.isContainer(file.absolutePath)) {
        nav.push(Screen.SplitInstall(file.absolutePath))
        return
    }
    // 罗根 LGX1 容器：解包成真实文件，再走它原本的打开方式（画质/音质原样，不二次编码）
    if (com.luogen.filehub.data.Lgx.isLgx(file)) {
        val kind = try { com.luogen.filehub.data.Lgx.catOfFile(file) } catch (_: Throwable) { com.luogen.filehub.model.Cat.FILE }
        if (kind == com.luogen.filehub.model.Cat.AUDIO) {
            // 罗根音频容器直接交给播放器（解包在后台线程按需做）：
            // 队列一进去就是完整列表、返回位置也和别的音频一样，不用先在主线程解包卡一下
            val (list, idx) = audioQueueFor(item, siblings)
            nav.push(Screen.AudioView(list, idx))
            return
        }
        if (kind == com.luogen.filehub.model.Cat.VIDEO) {
            // 视频容器：和普通视频进同一个查看器，队列是“所有视频”（含容器），
            // 每一段在播放前才在后台解包 —— 所以左右滑照样能滑、能播
            val (list, idx) = mediaQueueFor(item, siblings, com.luogen.filehub.model.Cat.VIDEO)
            val sameDir = File(item.path).parentFile?.absolutePath
            val allSame = list.all { f -> File(f).parentFile?.absolutePath == sameDir }
            nav.push(Screen.VideoView(list, idx, if (allSame) "dir" else "cat"))
            return
        }
        if (kind == com.luogen.filehub.model.Cat.IMAGE) {
            // 图片容器同理：缩略图和原图都由 Thumbs 解容器，队列不再退化成单张
            val (list, idx) = mediaQueueFor(item, siblings, com.luogen.filehub.model.Cat.IMAGE)
            val sameDir = File(item.path).parentFile?.absolutePath
            val allSame = list.all { f -> File(f).parentFile?.absolutePath == sameDir }
            nav.push(Screen.ImageView(list, idx, if (allSame) "dir" else "cat"))
            return
        }
        val out = try { com.luogen.filehub.data.Lgx.extract(ctx, file) } catch (_: Throwable) { null }
        if (out != null && out.exists()) {
            val dm = out.length()
            openItem(ctx, nav, item.copy(path = out.absolutePath, name = out.name, size = dm, mime = ""), emptyList())
            return
        }
        android.widget.Toast.makeText(ctx, "罗根容器解包失败：文件可能被截断", android.widget.Toast.LENGTH_LONG).show()
        return
    }
    // ICO / CUR / ICNS 图标：系统图库不认，这里解成位图再看
    if (com.luogen.filehub.data.IcoDecoder.supports(item.name)) {
        val bmp = try { com.luogen.filehub.data.IcoDecoder.decode(file) } catch (_: Throwable) { null }
        if (bmp != null) {
            try {
                val dir = File(ctx.cacheDir, "icons")
                if (!dir.exists()) dir.mkdirs()
                val out = File(dir, item.name.hashCode().toString() + ".png")
                java.io.FileOutputStream(out).use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                nav.push(Screen.ImageView(listOf(out.absolutePath), 0, "dir"))
                return
            } catch (_: Throwable) {
            }
        }
    }
    // 邮件 .eml：解析主题、收发件人、正文与附件
    if (com.luogen.filehub.data.MailView.supports(item.name)) {
        val page = try { com.luogen.filehub.data.MailView.page(ctx, file) } catch (_: Throwable) { null }
        if (page != null) {
            nav.push(Screen.WebView(page, file.absolutePath))
            return
        }
    }
    // 电子书 .epub：按 spine 顺序拼正文
    if (com.luogen.filehub.data.EbookView.supports(item.name)) {
        val page = try { com.luogen.filehub.data.EbookView.page(ctx, file) } catch (_: Throwable) { null }
        if (page != null) {
            nav.push(Screen.WebView(page, file.absolutePath))
            return
        }
    }
    // 漫画包 .cbz/.cbr/.cbt：解出图片按页看
    if (com.luogen.filehub.data.ComicView.supports(item.name)) {
        android.widget.Toast.makeText(ctx, "正在解开漫画包…", android.widget.Toast.LENGTH_SHORT).show()
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        Thread {
            val pages = try { com.luogen.filehub.data.ComicView.pages(ctx.applicationContext, file) } catch (_: Throwable) { emptyList() }
            handler.post {
                if (pages.isNotEmpty()) {
                    nav.push(Screen.ImageView(pages, 0, "dir"))
                } else {
                    val diag = try {
                        com.luogen.filehub.data.ComicView.diagnose(ctx.applicationContext, file)
                    } catch (_: Throwable) { null }
                    if (diag != null) nav.push(Screen.WebView(diag, file.absolutePath))
                    else android.widget.Toast.makeText(ctx, "这个漫画包解不开，也没读出目录", android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
        return
    }
    // 密钥库 .keystore/.jks/.p12/.bks…：先走可输入密码的只读查看器；
    // 只有它不认识的证书文件才交给 CertView。
    if (com.luogen.filehub.data.KeystoreView.supports(item.name)) {
        nav.push(Screen.Keystore(item.path))
        return
    }
    // 证书 .cer/.crt/.pem/.pfx：解出主体、颁发者、有效期、公钥
    if (com.luogen.filehub.data.CertView.supports(item.name)) {
        val page = try { com.luogen.filehub.data.CertView.page(ctx, file) } catch (_: Throwable) { null }
        if (page != null) {
            nav.push(Screen.WebView(page, file.absolutePath))
            return
        }
    }
    // 快捷方式 .lnk/.url/.desktop/.webloc：读目标路径、参数、网址
    if (com.luogen.filehub.data.LinkView.supports(item.name)) {
        val page = try { com.luogen.filehub.data.LinkView.page(ctx, file) } catch (_: Throwable) { null }
        if (page != null) {
            nav.push(Screen.WebView(page, file.absolutePath))
            return
        }
    }
    // 字幕 / 歌词：时间轴列表
    if (com.luogen.filehub.data.SubtitleView.supports(item.name)) {
        val page = try { com.luogen.filehub.data.SubtitleView.page(ctx, file) } catch (_: Throwable) { null }
        if (page != null) {
            nav.push(Screen.WebView(page, file.absolutePath))
            return
        }
    }
    // 抓包 .har/.pcap/.pcapng
    if (com.luogen.filehub.data.NetCapture.supports(item.name)) {
        val page = try { com.luogen.filehub.data.NetCapture.page(ctx, file) } catch (_: Throwable) { null }
        if (page != null) {
            nav.push(Screen.WebView(page, file.absolutePath))
            return
        }
    }
    // 地图数据 .geojson
    if (com.luogen.filehub.data.GeoView.supports(item.name)) {
        val page = try { com.luogen.filehub.data.GeoView.page(ctx, file) } catch (_: Throwable) { null }
        if (page != null) {
            nav.push(Screen.WebView(page, file.absolutePath))
            return
        }
    }
    // 乐谱：MIDI 画钢琴卷帘（可播放），MuseScore / MusicXML 按小节列出
    if (com.luogen.filehub.data.ScoreView.supports(item.name)) {
        nav.push(Screen.Score(item.path))
        return
    }
    // 电子书正文：mobi / azw / azw3 / pdb / fb2
    if (com.luogen.filehub.data.MobiText.supports(item.name)) {
        val page = try { com.luogen.filehub.data.MobiText.page(ctx, file) } catch (_: Throwable) { null }
        if (page != null) {
            nav.push(Screen.WebView(page, file.absolutePath))
            return
        }
    }
    // 音频：默认直接进播放器（同目录的音频排成播放列表，波形画在播放页里）
    if (com.luogen.filehub.data.AudioView.supports(item.name)) {
        // 版权加密壳（酷狗 KGG/KGM、网易云 NCM、QQ QMC、酷我 KWM、Apple M4P、Audible AAX…）：
        // 先判断内容再判断名字，别把“碰巧叫 xxx.kgg.flac”的真 FLAC 误判成加密
        // 罗根容器是我们自己的格式，不需要探加密；普通音频也只看文件头，开销很小
        val drm = if (com.luogen.filehub.data.Lgx.isLgx(file)) null else
            try { com.luogen.filehub.data.DrmAudio.probe(item.name, file) } catch (_: Throwable) { null }
        if (drm != null && drm.locked) {
            nav.push(Screen.WebView(com.luogen.filehub.data.DrmAudio.page(ctx, file.absolutePath, drm), file.absolutePath))
            return
        }
        // 先按真实内容判断：WMA/SPX/ALAC、压缩的 AIFC/CAF 直接讲原因，不塞给播放器
        // （ape/wv 这些“能出标签页”的格式不做拦截，照旧走下面的信息页）
        val earlyExt = item.name.substringAfterLast('.', "").lowercase()
        if (earlyExt in com.luogen.filehub.data.AudioBridge.EXT ||
            earlyExt in setOf("wma", "wmv", "asf", "spx", "alac")
        ) {
            audioBlockReason(ctx, file)?.let { r -> tellCantPlay(ctx, file, r); return }
        }
        if (com.luogen.filehub.data.AudioView.playable(item.name)) {
            if (try { file.length() } catch (_: Throwable) { 0L } <= 0L) {
                android.widget.Toast.makeText(ctx, "这个音频是 0 字节的空文件，播放不了：${item.name}", android.widget.Toast.LENGTH_LONG).show()
                return
            }
            val (list, idx) = audioQueueFor(item, siblings)
            nav.push(Screen.AudioView(list, idx))
            return
        }
        // 系统解码器放不了的（ape/wv/wma/aiff/au…）：给波形或标签，并写清为什么没直接播
        val page = try { com.luogen.filehub.data.AudioView.page(ctx, file) } catch (_: Throwable) { null }
        if (page != null) {
            nav.push(Screen.WebView(page, file.absolutePath))
            return
        }
    }
    // 相机 RAW：挖内嵌 JPEG 预览图
    if (com.luogen.filehub.data.RawView.supports(item.name)) {
        android.widget.Toast.makeText(ctx, "正在从 RAW 里取预览图…", android.widget.Toast.LENGTH_SHORT).show()
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        Thread {
            val pics = try { com.luogen.filehub.data.RawView.extract(ctx.applicationContext, file) } catch (_: Throwable) { emptyList() }
            handler.post {
                if (pics.isNotEmpty()) nav.push(Screen.ImageView(pics, 0, "dir"))
                else android.widget.Toast.makeText(ctx, "这个 RAW 里没找到可用的内嵌预览图（少数机型不写预览）", android.widget.Toast.LENGTH_LONG).show()
            }
        }.start()
        return
    }
    // GIMP 工程：画布尺寸 + 图层清单
    if (com.luogen.filehub.data.XcfView.supports(item.name)) {
        val page = try { com.luogen.filehub.data.XcfView.page(ctx, file) } catch (_: Throwable) { null }
        if (page != null) {
            nav.push(Screen.WebView(page, file.absolutePath))
            return
        }
    }
    // DjVu 扫描书
    if (com.luogen.filehub.data.DjvuView.supports(item.name)) {
        val page = try { com.luogen.filehub.data.DjvuView.page(ctx, file) } catch (_: Throwable) { null }
        if (page != null) {
            nav.push(Screen.WebView(page, file.absolutePath))
            return
        }
    }
    // 日历 .ics / 通讯录 .vcf
    val cardPage = try { com.luogen.filehub.data.TextExtra.cardPage(ctx, file) } catch (_: Throwable) { null }
    if (cardPage != null) {
        nav.push(Screen.WebView(cardPage, file.absolutePath))
        return
    }
    // 3D 模型：可旋转缩放查看（必须排在结构说明前面，否则 dae/3mf 会被结构页截走）
    if (com.luogen.filehub.data.Mesh3D.supports(item.name)) {
        nav.push(Screen.Model3D(item.path))
        return
    }
    // MIDI / Tracker 模块 / FON 点阵字体：给一页结构说明，能看懂里面有什么
    if (com.luogen.filehub.data.BinaryInfo.supports(item.name)) {
        val page = try { com.luogen.filehub.data.BinaryInfo.page(ctx, file) } catch (_: Throwable) { null }
        if (page != null) {
            nav.push(Screen.WebView(page, file.absolutePath))
            return
        }
    }
    // Windows 动态光标 .ani：抽出每一帧，按多图浏览
    if (com.luogen.filehub.data.AniCursor.supports(item.name)) {
        val frames = try { com.luogen.filehub.data.AniCursor.framesToCache(ctx, file) } catch (_: Throwable) { emptyList() }
        if (frames.isNotEmpty()) {
            nav.push(Screen.ImageView(frames, 0, "dir"))
            return
        }
    }
    // 读二进制结构也能预览的：苹果 plist/描述文件、Windows PE 与快捷方式、RPM 包、
    // BT 种子、Sketch 设计稿、Pages/Numbers/Keynote、OFD 版式文档、WebAssembly 模块
    if (com.luogen.filehub.data.FormatMore.supports(item.name)) {
        val page = try { com.luogen.filehub.data.FormatMore.page(ctx, file) } catch (_: Throwable) { null }
        if (page != null) {
            nav.push(Screen.WebView(page.absolutePath, file.absolutePath))
            return
        }
    }
    // 系统图库不认的老式/专业位图（QOI / TGA / PNM / farbfeld / WBMP / XBM / PCX / DDS）
    if (com.luogen.filehub.data.ImageDecodeExtra.supports(item.name)) {
        val cached = try { com.luogen.filehub.data.ImageDecodeExtra.decodeToCache(ctx, file) } catch (_: Throwable) { null }
        if (cached != null) {
            nav.push(Screen.ImageView(listOf(cached), 0, "dir"))
            return
        }
    }
    // SVG / SVGZ：走专门的矢量查看器（可看源码、导出高清 PNG），
    // 不能丢给图片查看器——它渲染不了矢量，只会是一张白图
    if (com.luogen.filehub.data.SvgPreview.supports(item.name)) {
        nav.push(Screen.SvgView(item.path))
        return
    }
    // SQLite 家族（.db / .sqlite / .db-wal / .db-shm / .db-journal）：
    // 真去读库结构，WAL/SHM 连主库的表和几行数据一起展示，不是只给一句“不支持”
    if (com.luogen.filehub.data.SqliteView.supports(file, item.name)) {
        val page = try { com.luogen.filehub.data.SqliteView.page(ctx, file) } catch (_: Throwable) { null }
        if (page != null) {
            nav.push(Screen.WebView(page.absolutePath, file.absolutePath))
            return
        }
    }
    // 抓包 / FITS / DICOM / 种子 / GGUF：真解析内容，不再只给一句“不支持预览”
    if (com.luogen.filehub.data.DeepView.supports(item.name)) {
        val page = try { com.luogen.filehub.data.DeepView.page(ctx, file) } catch (_: Throwable) { null }
        if (page != null) {
            nav.push(Screen.WebView(page.absolutePath, file.absolutePath))
            return
        }
    }
    val cat = com.luogen.filehub.data.TypeDetect.catOfFile(file, item.mime)
    when (cat) {
        com.luogen.filehub.model.Cat.IMAGE -> {
            val images = siblings.filter { com.luogen.filehub.data.TypeDetect.catOf(it.name, it.mime) == com.luogen.filehub.model.Cat.IMAGE }
            val list = if (images.any { it.path == item.path }) images.map { it.path } else listOf(item.path)
            val idx = list.indexOf(item.path).coerceAtLeast(0)
            val sameDir = File(item.path).parentFile?.absolutePath
            val scope = if (list.all { File(it).parentFile?.absolutePath == sameDir }) "dir" else "cat"
            nav.push(Screen.ImageView(list, idx, scope))
        }
        com.luogen.filehub.model.Cat.VIDEO -> {
            val videos = siblings.filter { com.luogen.filehub.data.TypeDetect.catOf(it.name, it.mime) == com.luogen.filehub.model.Cat.VIDEO }
            val list = if (videos.any { it.path == item.path }) videos.map { it.path } else listOf(item.path)
            val idx = list.indexOf(item.path).coerceAtLeast(0)
            val sameDir = File(item.path).parentFile?.absolutePath
            val scope = if (list.all { File(it).parentFile?.absolutePath == sameDir }) "dir" else "cat"
            nav.push(Screen.VideoView(list, idx, scope))
        }
        com.luogen.filehub.model.Cat.AUDIO -> {
            val len = try { file.length() } catch (_: Throwable) { 0L }
            if (len <= 0L) {
                android.widget.Toast.makeText(ctx, "这个音频是 0 字节的空文件，播放不了：${item.name}", android.widget.Toast.LENGTH_LONG).show()
                return
            }
            audioBlockReason(ctx, file)?.let { r -> tellCantPlay(ctx, file, r); return }
            if (!playableAudioName(item.name)) {
                // 分类时被认成音频、但解码器放不了的（mod/xm/dss/vox/tak…）：
                // 不要硬塞给播放器显示 0:00，能出波形/标签就给页面，不能就明说
                val page = try { com.luogen.filehub.data.AudioView.page(ctx, file) } catch (_: Throwable) { null }
                if (page != null) {
                    nav.push(Screen.WebView(page, file.absolutePath))
                } else {
                    android.widget.Toast.makeText(ctx, "这个音频格式内置播放器放不了：${item.name}", android.widget.Toast.LENGTH_LONG).show()
                }
                return
            }
            val (list, idx) = audioQueueFor(item, siblings)
            nav.push(Screen.AudioView(list, idx))
        }
        com.luogen.filehub.model.Cat.ARCHIVE -> {
            // ZIP/ROM 解析会读中央目录、解出条目，绝不能在主线程做，否则大包直接 ANR。
            val ext = item.name.substringAfterLast('.', "").lowercase()
            android.widget.Toast.makeText(ctx, "正在分析压缩包…", android.widget.Toast.LENGTH_SHORT).show()
            archiveOpenScope.launch {
                if (ext == "zip") {
                    val arcade = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.luogen.filehub.data.GameRom.isArcadeZip(File(item.path))
                    }
                    if (arcade) {
                        nav.push(Screen.Rom(item.path))
                        return@launch
                    }
                    val roms = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.luogen.filehub.data.GameRom.zipRoms(File(item.path))
                    }
                    if (roms.isNotEmpty()) {
                        val out = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            com.luogen.filehub.data.GameRom.extractRom(ctx, File(item.path), roms)
                        }
                        if (out != null) {
                            ctx.startActivity(
                                android.content.Intent(ctx, com.luogen.filehub.ui.EmuActivity::class.java)
                                    .putExtra("rom", out.absolutePath)
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                            return@launch
                        }
                    }
                    nav.push(Screen.ArchiveView(item.path))
                    return@launch
                }
                val hasCore = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.luogen.filehub.data.RetroCores.coreForDisc(File(item.path)) != null
                }
                val isMdRom = if (ext == "md") kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.luogen.filehub.data.GameRom.looksSegaRom(File(item.path))
                } else true
                val directRom = com.luogen.filehub.data.GameRom.isRomPath(item.path, item.name) &&
                    item.name.substringAfterLast('.', "").lowercase() in ROM_DIRECT_EXT &&
                    (ext != "md" || isMdRom)
                if (hasCore || directRom) nav.push(Screen.Rom(item.path))
                else nav.push(Screen.ArchiveView(item.path))
            }
            return
        }
        else -> {
            // 游戏 ROM（.nes/.gba/.nds/.xci… 平时会被归到「文件」）：先给 ROM 页
            val e0 = item.ext.lowercase()
            val isMdRom = e0 == "md" && com.luogen.filehub.data.GameRom.looksSegaRom(file)
            if ((e0 in ROM_DIRECT_EXT && e0 != "md") || isMdRom) {
                nav.push(Screen.Rom(item.path))
                return
            }
            // 没有后缀（比如把「你好.txt」改名成「你好」）：按内容判断它到底是什么，照样用对的查看器打开
            val ext0 = item.ext
            val effExt = if (ext0.isNotEmpty()) ext0
            else (try { com.luogen.filehub.data.TypeDetect.detectDeep(file) } catch (_: Throwable) { null } ?: "")
            val probeName = if (ext0.isEmpty() && effExt.isNotEmpty()) "probe." + effExt else item.name
            val ext = effExt
            // Office/文档：还原排版后用内置浏览器内核渲染（标题、表格、图片、幻灯片版式都在）
            if (com.luogen.filehub.data.DocHtml.supports(probeName)) {
                nav.push(Screen.DocView(item.path))
                return
            }
            // 其余可抽文字的文档：给纯文本查看
            if (com.luogen.filehub.data.OfficeText.supports(probeName)) {
                val txt = com.luogen.filehub.data.OfficeText.cacheText(ctx, file)
                if (txt != null) {
                    nav.push(Screen.TextView(txt.absolutePath, readOnly = true))
                    return
                }
                android.widget.Toast.makeText(
                    ctx,
                    "这个文档里没抽出可显示的文字（可能内容全是图片，或文件已损坏）",
                    android.widget.Toast.LENGTH_LONG
                ).show()
                return
            }
            // 网页文件必须排在代码分支前面：html/htm 也属于「代码语言」，但用户要的是渲染后的网页
            if (ext in WEB_EXT) {
                nav.push(Screen.WebView(item.path))
                return
            }
            // 代码文件：语法高亮预览（Kotlin / Java / Python / JS / TS / C / C++ / Go / Rust …）
            // 还有一大批“其实都是文本”的格式（toml/ini/sql/proto/gitignore/log/dockerfile…）
            if ((com.luogen.filehub.data.TextExtra.isCodeText(item.name) ||
                    com.luogen.filehub.data.CodeLangMore.isSourceName(item.name) ||
                    com.luogen.filehub.data.TypeDetectUltra3.LANG_EXT.contains(ext)) &&
                file.length() <= 4L * 1024 * 1024
            ) {
                nav.push(Screen.CodeView(item.path))
                return
            }
            // dex / class / so / elf / a / vdex / oat：按结构打开，能看类名、方法名、架构
            val magicNow = try { com.luogen.filehub.data.TypeDetect.detectByMagic(file) } catch (_: Throwable) { null }
            // 其实都是 zip 的包：jar / aar / whl / nupkg / ipa / xpi / jmod / war / ear / har
            // 以前点了会掉到「结构说明」页，现在直接当压缩包浏览，里面的类、资源都能翻
            if (ext in setOf("jar", "aar", "whl", "nupkg", "ipa", "xpi", "jmod", "war", "ear", "har", "orx", "j2me") &&
                (magicNow == "zip" || magicNow == null)
            ) {
                nav.push(Screen.ArchiveView(item.path))
                return
            }
            if (com.luogen.filehub.data.BytecodeInfo.supports(ext) ||
                magicNow == "dex" || magicNow == "class" || magicNow == "elf"
            ) {
                nav.push(Screen.Bytecode(item.path))
                return
            }
            if (com.luogen.filehub.data.CodeLang.of(ext) != null && file.length() <= 4L * 1024 * 1024) {
                nav.push(Screen.CodeView(item.path))
                return
            }
            // 字体文件/字体包：直接渲染样张（TTF / OTF / TTC / OTC / WOFF / HWT / MTZ / ITZ…）；
            // 后缀被改成别的（比如 .bin / .dat），文件头是 sfnt 也照样按字体打开
            // .itz 不直接进字体页：先看 ZIP 里有没有字体，音轨仍走音频播放器
            if (ext in FONT_EXT || com.luogen.filehub.data.FontPack.shouldPreview(file)) {
                nav.push(Screen.FontView(item.path))
                return
            }
            // CSV / TSV / PSV：按表格显示，比纯文本好读
            if (com.luogen.filehub.data.CsvHtml.supports(probeName) && file.length() in 1..(16L * 1024 * 1024)) {
                val page = try { com.luogen.filehub.data.CsvHtml.page(ctx, file) } catch (_: Throwable) { null }
                if (page != null) {
                    nav.push(Screen.WebView(page.absolutePath, file.absolutePath))
                    return
                }
            }
            when {
                ext == "pdf" -> nav.push(Screen.PdfView(item.path))
                ext in WEB_EXT -> nav.push(Screen.WebView(item.path))
                ext in com.luogen.filehub.data.TypeDetect.TEXT_EXT -> nav.push(Screen.TextView(item.path))
                ext == "apk" -> com.luogen.filehub.data.FileOps.installApk(ctx, item.path)
                // 未知后缀（比如自己改的 tx2）：先嗅探内容，是文本就用内置查看器，不再甩给系统
                else -> if (com.luogen.filehub.data.TypeDetect.looksText(file)) {
                    nav.push(Screen.TextView(item.path))
                } else {
                    // 不认识的格式也先给一页「这是什么文件、为什么打不开、文件头长啥样」，
                    // 不再一上来就弹系统选择框；要交给别的应用，页面顶部的「其它应用」随时能点
                    val page = try {
                        com.luogen.filehub.data.FileIntro.page(ctx, file)
                    } catch (_: Throwable) { null }
                    if (page != null) nav.push(Screen.WebView(page.absolutePath, file.absolutePath))
                    else android.widget.Toast.makeText(
                        ctx, "这个文件读不出来：可能被删除、没有权限，或存储卡已拔出", android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }
}
