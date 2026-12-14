package com.luogen.filehub.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.luogen.filehub.data.Prefs

/**
 * 桌面上的第二个入口：独立的「浏览器」图标。
 *
 * 它不复制一份 WebView 代码，而是复用同一个 [WebViewerScreen] 和同一个 App；
 * 这样默认浏览器 / Custom Tabs / 网页授权登录都还是罗根在跑，只是入口看起来是一个浏览器。
 *
 * 注意：从桌面点图标时系统只发 MAIN/LAUNCHER，没有网址，不能因为「没有网址」
 * 就把 Activity 直接 finish()，否则表现就是开屏一闪、立刻闪退。没有网址时
 * 打开上次浏览的页面；第一次没有记录就打开百度首页，让用户能直接输入网址。
 */
class BrowserActivity : ComponentActivity() {
    private lateinit var nav: NavStack
    private var url by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        nav = NavStack()
        if (!openFrom(intent)) {
            url = AppState.webLastUrl[BROWSER_HOME_KEY]?.takeIf { isHttp(it) } ?: "https://www.baidu.com"
            nav.push(Screen.WebUrl(url))
        }
        setContent {
            AppTheme {
                LaunchedEffect(nav.current) {
                    if (nav.current is Screen.Home) finish()
                }
                key(url) {
                    WebViewerScreen(
                        nav = nav,
                        path = "",
                        startUrl = url,
                        entryKeyOverride = BROWSER_HOME_KEY
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (openFrom(intent)) {
            try { nav.popToHome() } catch (_: Throwable) {}
            nav.push(Screen.WebUrl(url))
        }
    }

    private fun openFrom(i: Intent?): Boolean {
        if (i == null) return false
        val http = i.data?.toString()?.takeIf { isHttp(it) }
        val extra = i.getStringExtra("open_web")?.takeIf { isHttp(it) }
        val u = http ?: extra ?: return false
        url = u
        if (nav.current !is Screen.WebUrl) nav.push(Screen.WebUrl(u))
        return true
    }

    private fun isHttp(s: String): Boolean =
        s.startsWith("http://", true) || s.startsWith("https://", true)

    private companion object {
        const val BROWSER_HOME_KEY = "lgfm:browser:home"
    }
}
