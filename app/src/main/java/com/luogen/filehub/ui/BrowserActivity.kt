package com.luogen.filehub.ui

import android.content.Intent
import android.net.Uri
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
 */
class BrowserActivity : ComponentActivity() {
    private lateinit var nav: NavStack
    private var url by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        nav = NavStack()
        openFrom(intent)
        setContent {
            AppTheme {
                if (nav.current is Screen.Home) {
                    LaunchedEffect(Unit) { finish() }
                } else {
                    key(url) { WebViewerScreen(nav, "", startUrl = url) }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (openFrom(intent)) {
            nav.popToHome()
            nav.push(Screen.WebUrl(url))
        }
    }

    private fun openFrom(i: Intent?): Boolean {
        if (i == null) return false
        val http = i.data?.toString()?.takeIf {
            it.startsWith("http://", true) || it.startsWith("https://", true)
        }
        val extra = i.getStringExtra("open_web")?.takeIf {
            it.startsWith("http://", true) || it.startsWith("https://", true)
        }
        val u = http ?: extra ?: return false
        url = u
        if (nav.current !is Screen.WebUrl) nav.push(Screen.WebUrl(u))
        return true
    }
}
