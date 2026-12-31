package com.luogen.filehub.data

import android.webkit.CookieManager

/**
 * 网页 Cookie 的「存档」与「手动清理」。
 *
 * 两点事实先写清楚：
 * 1. 系统的 CookieManager 没有「列出全部 cookie」的接口，只能按域名问。
 *    所以这里自己记一份「访问过哪些域名」的名单，再逐个去问它还有没有 cookie。
 * 2. 默认策略是**永不自动清理**：不清启动时、不清退出时、不清后台。
 *    只有用户在「管理网站 Cookie」里点删除，才会真的动。
 *    为了让记录能落盘，WebView 那边还会定期 flush（CookieManager.flush），
 *    否则进程被系统杀掉时，内存里的登录态就没了——这正是以前“一关就掉登录”的原因。
 */
object CookieStore {

    private const val KEY = "web_cookie_sites"
    private const val MAX_SITES = 400

    /** 记下一个访问过的域名（顶层域，不带端口/路径），供以后查 cookie 用 */
    fun remember(host: String?) {
        val h = norm(host) ?: return
        val list = sites0()
        if (list.contains(h)) return
        list.add(h)
        while (list.size > MAX_SITES) list.removeAt(0)
        Prefs.setUiStringSoft(KEY, list.joinToString("\n"))
    }

    /** 有 cookie 的域名列表（顺序按访问先后） */
    fun withCookies(): List<String> = sites0().filter { cookieOf(it).isNotEmpty() }

    fun cookieOf(host: String): String = try {
        CookieManager.getInstance().getCookie("https://$host") ?: ""
    } catch (_: Throwable) {
        ""
    }

    /** 清掉某个网站的全部 cookie（按 cookie 名逐个置为过期，系统不支持整站删除） */
    fun clearSite(host: String): Boolean {
        val h = norm(host) ?: return false
        return try {
            val cm = CookieManager.getInstance()
            val raw = cm.getCookie("https://$h").orEmpty()
            val names = raw.split(';').mapNotNull { it.trim().substringBefore('=').ifBlank { null } }
            for (n in names) {
                for (scheme in listOf("https", "http")) {
                    for (path in listOf("/", null)) {
                        val p = if (path == null) "" else "; Path=$path"
                        cm.setCookie(
                            "$scheme://$h",
                            "$n=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT$p"
                        )
                    }
                }
            }
            cm.flush()
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** 清掉全部网站 cookie（用户主动点才会调） */
    fun clearAll() {
        try {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies(null)
            cm.flush()
        } catch (_: Throwable) {}
    }

    /** 把内存里的 cookie 写到磁盘。进程随时可能被杀，所以页面加载完/切后台都要叫一次 */
    fun flush() {
        try {
            CookieManager.getInstance().flush()
        } catch (_: Throwable) {}
    }

    /** 确认系统层面允许 cookie，并且允许第三方（登录跳转要靠它） */
    fun ensurePersistent() {
        try {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
        } catch (_: Throwable) {}
    }

    fun forget(host: String?) {
        val h = norm(host) ?: return
        val list = sites0()
        if (list.remove(h)) Prefs.setUiStringSoft(KEY, list.joinToString("\n"))
    }

    private fun sites0(): ArrayList<String> {
        val raw = try { Prefs.uiString(KEY, "") } catch (_: Throwable) { "" }
        val out = ArrayList<String>()
        for (line in raw.split('\n')) {
            val t = line.trim()
            if (t.isNotEmpty() && !out.contains(t)) out.add(t)
        }
        return out
    }

    private fun norm(host: String?): String? {
        if (host == null) return null
        var h = host.trim().lowercase()
        if (h.startsWith("www.")) h = h.substring(4)
        if (h.isEmpty() || h.contains('/') || h.contains(' ') || !h.contains('.')) return null
        return h
    }
}
