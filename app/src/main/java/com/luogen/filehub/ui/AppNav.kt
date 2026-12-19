package com.luogen.filehub.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.luogen.filehub.data.FileRepo
import com.luogen.filehub.data.Prefs
import com.luogen.filehub.model.Cat

/**
 * 当前这层页面是不是「被上面的查看页盖住了」。
 * 盖住时，下面的列表绝不能再抢返回键——否则你在图片里按一下，它会在底下悄悄退回上一级，
 * 表现就是「按一次没反应，按第二次直接跳回更上层」。
 */
val LocalPageCovered = compositionLocalOf { false }

@Composable
fun AppNav(ctx: Context, nav: NavStack) {
    val repo = remember { FileRepo(ctx) }

    // 每次导航变化立刻落盘：被后台清理后重新打开仍回到这一页/这一层
    LaunchedEffect(nav.current) {
        // 但「从外部 App 打开」产生的查看页不落盘：它指向缓存副本，过期清理后恢复出来只会是坏页面
        if (!refsExternalCache(ctx, nav.current)) {
            try { Prefs.saveNavRoutes(nav.routes()) } catch (_: Throwable) {}
        }
    }

    BackHandler(enabled = nav.stack.size > 1) { nav.pop() }

    // 看图片时，把下面的列表“留在原地继续存在”，查看页盖在它上面。
    // 这样返回时列表根本没有被销毁再重建，也就不会重新排一次、位置纹丝不动。
    val cur = nav.current
    val under = nav.stack.getOrNull(nav.stack.size - 2)
    val imgOverlay = if (cur is Screen.ImageView && under != null) cur else null
    // 文档/文本查看页也做成“盖在列表上”，不要销毁下面的文档列表再重建。
    // 文档页一旦把 WebView 加载出来，返回时销毁/重建列表正是那一秒卡顿的来源；
    // 覆盖层返回只是把上面这层揭掉，列表还在原地。
    val docOverlay = if (cur is Screen.DocView && under != null) cur else null
    val textOverlay = if (cur is Screen.TextView && under != null) cur else null
    val overlay: Screen? = imgOverlay ?: docOverlay ?: textOverlay
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalPageCovered provides (overlay != null)) {
            ScreenBody(ctx, nav, repo, if (overlay != null) under!! else cur)
        }
        when (overlay) {
            is Screen.ImageView -> ImageViewerScreen(nav, overlay.paths, overlay.start, overlay.scope)
            is Screen.DocView -> DocViewerScreen(nav, overlay.path)
            is Screen.TextView -> TextViewerScreen(nav, overlay.path, readOnly = overlay.readOnly)
            else -> {}
        }
    }
}

@Composable
private fun ScreenBody(ctx: Context, nav: NavStack, repo: FileRepo, s: Screen) {
    when (s) {
        is Screen.Home -> HomeScreen(ctx, nav, repo)

        is Screen.CatList -> when (s.cat) {
            Cat.CLEAN -> CleanupScreen(ctx, nav, repo)
            Cat.VAULT -> VaultScreen(ctx, nav, repo)
            Cat.FILE -> BrowseScreen(
                ctx, nav, repo,
                android.os.Environment.getExternalStorageDirectory().absolutePath,
                "browse:cat:" + s.id
            )
            else -> FileListScreen(ctx, nav, repo, s.cat)
        }

        is Screen.Browse -> BrowseScreen(ctx, nav, repo, s.dir, "browse:" + s.id)
        is Screen.ImageView -> ImageViewerScreen(nav, s.paths, s.start, s.scope)
        is Screen.VideoView -> VideoViewerScreen(nav, s.paths, s.start, s.scope)
        is Screen.AudioView -> AudioViewerScreen(nav, s.paths, s.start, s.autoPlay)
        is Screen.ExternalVideo -> ExternalVideoScreen(nav, s.uri, s.name)
        is Screen.TextView -> TextViewerScreen(nav, s.path, readOnly = s.readOnly)
        is Screen.WebView -> WebViewerScreen(nav, s.path, sourcePath = s.sourcePath)
        // 外部链接再次送进来时，用 id 重新建一个 WebViewer，避免旧页面被复用后
        // 只弹“正在打开网页”但内容不刷新
        is Screen.WebUrl -> androidx.compose.runtime.key(s.id) {
            WebViewerScreen(nav, "", startUrl = s.url)
        }
        is Screen.DocView -> DocViewerScreen(nav, s.path)
        is Screen.PdfView -> PdfViewerScreen(nav, s.path)
        is Screen.ArchiveView -> ArchiveViewerScreen(ctx, nav, s.path)
        is Screen.FontView -> FontViewerScreen(nav, s.path)
        is Screen.Keystore -> KeystoreViewerScreen(nav, s.path)
        is Screen.CodeView -> CodeViewerScreen(nav, s.path)
        is Screen.SvgView -> SvgViewerScreen(nav, s.path)
        is Screen.Model3D -> Model3DViewerScreen(nav, s.path)
        is Screen.Bytecode -> BytecodeScreen(ctx, nav, s.path)
        is Screen.Rom -> RomScreen(nav, s.path)
        is Screen.Retro -> RetroScreen(s.path) { nav.pop() }
        is Screen.Score -> ScoreViewerScreen(nav, s.path)
        is Screen.SelfTest -> SelfTestScreen(nav)
        is Screen.GlobalSearch -> GlobalSearchScreen(ctx, nav, repo, s.query)
        is Screen.CleanCat -> CleanCatScreen(ctx, nav, repo, s.cat)
        is Screen.AppClean -> AppCleanScreen(ctx, nav, s.packageName)
        is Screen.Vault -> VaultScreen(ctx, nav, repo)
        is Screen.Ftp -> FtpScreen(ctx, nav)
        is Screen.UsbTool -> UsbToolScreen(ctx, nav)
        is Screen.Remote -> RemoteScreen(ctx, nav, s.prefill)
        is Screen.VaultViewer -> ArchiveViewerScreen(ctx, nav, s.cachedPath)
        is Screen.SplitInstall -> SplitInstallScreen(nav, s.path)
    }
}

/** 这个页面的内容是不是来自「外部打开」的缓存副本 */
private fun refsExternalCache(ctx: Context, s: Screen): Boolean {
    val dir = com.luogen.filehub.data.ExternalOpen.dir(ctx).absolutePath + java.io.File.separator
    if (s is Screen.ExternalVideo) return true
    val p = when (s) {
        is Screen.ImageView -> s.paths.firstOrNull()
        is Screen.VideoView -> s.paths.firstOrNull()
        is Screen.AudioView -> s.paths.firstOrNull()
        is Screen.TextView -> s.path
        is Screen.PdfView -> s.path
        is Screen.ArchiveView -> s.path
        is Screen.Keystore -> s.path
        else -> null
    }
    return p != null && p.startsWith(dir)
}
