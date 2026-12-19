package com.luogen.filehub.data

import android.content.Context
import android.content.SharedPreferences
import com.luogen.filehub.model.SortMode
import org.json.JSONObject

object Prefs {
    private lateinit var sp: SharedPreferences
    /** 给后台刷新（小组件等）用的应用上下文 */
    var appCtx: Context? = null
        private set

    const val KEY_VAULT_CREDS = "vault_creds"

    /** 桌面 FTP 快捷方式的临时口令：只存在本应用私有偏好里，别的应用猜不到 */
    fun ftpShortcutToken(c: Context): String {
        init(c)
        val old = sp.getString("ftp_shortcut_token", null)
        if (!old.isNullOrBlank()) return old
        val t = java.util.UUID.randomUUID().toString().replace("-", "")
        sp.edit().putString("ftp_shortcut_token", t).apply()
        return t
    }

    // ---------- FTP ----------
    private fun randomPassword(): String {
        val chars = "23456789abcdefghjkmnpqrstuvwxyzABCDEFGHJKMNPQRSTUVWXYZ"
        val rnd = java.security.SecureRandom()
        return buildString { repeat(12) { append(chars[rnd.nextInt(chars.length)]) } }
    }

    /** 给设置页的“重新生成”按钮用；生成的 12 位密码只保存在本机。 */
    fun newFtpPassword(): String = randomPassword()

    fun ftpSettings(c: Context): FtpSettings {
        val defRoot = android.os.Environment.getExternalStorageDirectory().absolutePath
        val savedPass = sp.getString("ftp_pass", null)
        val migrated = sp.getBoolean("ftp_pass_migrated", false)
        // 只迁移一次：旧版固定默认密码 123456 等同于公开可读。
        // 用户后来主动把密码改成 123456 时不能再偷偷换掉，否则下次打开界面密码就“变了”。
        val pass = when {
            savedPass.isNullOrBlank() -> randomPassword().also {
                sp.edit().putString("ftp_pass", it).putBoolean("ftp_pass_migrated", true).apply()
            }
            !migrated && savedPass == "123456" -> randomPassword().also {
                sp.edit().putString("ftp_pass", it).putBoolean("ftp_pass_migrated", true).apply()
            }
            else -> savedPass
        }
        return FtpSettings(
            port = sp.getInt("ftp_port", 2121),
            user = sp.getString("ftp_user", "luogen") ?: "luogen",
            pass = pass,
            anonymous = sp.getBoolean("ftp_anon", false),
            readOnly = sp.getBoolean("ftp_ro", false),
            root = sp.getString("ftp_root", defRoot) ?: defRoot
        )
    }

    fun setFtpSettings(c: Context, s: FtpSettings) {
        commit {
            putInt("ftp_port", s.port)
            putString("ftp_user", s.user)
            putString("ftp_pass", s.pass)
            putBoolean("ftp_pass_migrated", true)
            putBoolean("ftp_anon", s.anonymous)
            putBoolean("ftp_ro", s.readOnly)
            putString("ftp_root", s.root)
        }
    }

    /**
     * 设置页边输入边保存的草稿：账号密码必须同步落盘。
     * 用户输入完直接上滑清理后台时，apply 的异步写盘可能还没完成；这里用 commit，
     * 保证重新打开 App 读到的是刚输入的密码，而不是上一次的随机密码。
     */
    fun saveFtpDraft(c: Context, s: FtpSettings) {
        commit {
            putInt("ftp_port", s.port)
            putString("ftp_user", s.user)
            putString("ftp_pass", s.pass)
            putBoolean("ftp_pass_migrated", true)
            putBoolean("ftp_anon", s.anonymous)
            putBoolean("ftp_ro", s.readOnly)
            putString("ftp_root", s.root)
        }
    }

    fun init(c: Context) {
        appCtx = c.applicationContext
        if (!::sp.isInitialized) {
            sp = c.applicationContext.getSharedPreferences("lgfm", Context.MODE_PRIVATE)
        }
    }

    /** 设置类数据必须落盘：后台被清理后也要保留，不能只靠 apply 的内存态 */
    private fun commit(block: SharedPreferences.Editor.() -> Unit): Boolean {
        if (!::sp.isInitialized) return false
        return try { sp.edit().apply(block).commit() } catch (_: Throwable) { false }
    }

    /** 输入框类轻量状态先用 apply，onPause 时再统一 flush */
    private fun soft(block: SharedPreferences.Editor.() -> Unit) {
        if (!::sp.isInitialized) return
        try { sp.edit().apply(block).apply() } catch (_: Throwable) {}
    }

    fun flush() {
        commit { putLong("last_flush", System.currentTimeMillis()) }
    }

    fun uiInt(key: String, def: Int = 0): Int {
        if (!::sp.isInitialized) return def
        return try { sp.getInt("ui_$key", def) } catch (_: Throwable) { def }
    }

    fun uiBool(key: String, def: Boolean = false): Boolean {
        if (!::sp.isInitialized) return def
        return try { sp.getBoolean("ui_$key", def) } catch (_: Throwable) { def }
    }

    fun uiString(key: String, def: String = ""): String {
        if (!::sp.isInitialized) return def
        return try { sp.getString("ui_$key", def) ?: def } catch (_: Throwable) { def }
    }

    fun setUiInt(key: String, v: Int) = commit { putInt("ui_$key", v) }
    fun setUiBool(key: String, v: Boolean) = commit { putBoolean("ui_$key", v) }
    fun setUiString(key: String, v: String) = commit { putString("ui_$key", v) }
    /** 最后一次在查看器里停留的那一项，进程被杀后恢复要跳回它，而不是回到进入时的那张 */
    fun setLastViewer(kind: String, path: String) = soft { putString("last_view_$kind", path) }
    fun lastViewer(kind: String): String? = try { if (::sp.isInitialized) sp.getString("last_view_$kind", null) else null } catch (_: Throwable) { null }
    fun setUiStringSoft(key: String, v: String) = soft { putString("ui_$key", v) }

    // ---------- 导航栈（进程被清理后仍回到原处） ----------
    fun navRoutes(): List<String> {
        if (!::sp.isInitialized) return emptyList()
        return try {
            val raw = sp.getString("nav_routes", "[]") ?: "[]"
            val arr = org.json.JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optString(it, "").ifEmpty { null } }
        } catch (_: Throwable) { emptyList() }
    }

    fun saveNavRoutes(routes: List<String>) {
        val arr = org.json.JSONArray()
        // 「格式自检」不记：万一它把进程搞崩过，下次启动就不会自动又跳回去再崩一遍
        routes.filterNot { it.startsWith("selftest") }.takeLast(24).forEach { arr.put(it) }
        // 导航变化非常频繁：这里不能 commit() 同步刷盘。commit 会卡主线程
        // （慢存储上能卡近 1 秒），表现就是进文档/返回都要等一秒。
        // apply 先更新内存、异步落盘；真正需要同步落盘时由 onPause 的 flush() 统一 commit。
        soft { putString("nav_routes", arr.toString()) }
    }

    // ---------- 收藏 ----------
    fun favorites(): MutableSet<String> =
        (sp.getStringSet("fav_paths", emptySet()) ?: emptySet()).toMutableSet()

    fun isFav(path: String): Boolean = favorites().contains(path)

    fun toggleFav(path: String): Boolean {
        val set = favorites()
        val added = if (set.contains(path)) {
            set.remove(path); false
        } else {
            set.add(path); true
        }
        commit { putStringSet("fav_paths", set) }
        return added
    }

    fun addFav(path: String) {
        val set = favorites()
        set.add(path)
        commit { putStringSet("fav_paths", set) }
    }

    fun removeFav(path: String) {
        val set = favorites()
        set.remove(path)
        commit { putStringSet("fav_paths", set) }
    }

    // ---------- 排序（按分类各自独立保存：图片一套、视频一套、文档一套……互不影响） ----------
    private fun legacyMode(): SortMode {
        val v = sp.getString("sort_mode", "TIME") ?: "TIME"
        return try { SortMode.valueOf(v) } catch (_: Exception) { SortMode.TIME }
    }

    /** 第一次用某个分类时，沿用以前那套全局排序，用户不会觉得设置丢了 */
    fun sortMode(scope: String): SortMode {
        val v = sp.getString("sort_" + scope + "_mode", null) ?: return legacyMode()
        return try { SortMode.valueOf(v) } catch (_: Exception) { SortMode.TIME }
    }

    fun sortAsc(scope: String): Boolean =
        sp.getBoolean("sort_" + scope + "_asc", sp.getBoolean("sort_asc", false))

    fun setSort(scope: String, mode: SortMode, asc: Boolean) {
        commit { putString("sort_" + scope + "_mode", mode.name).putBoolean("sort_" + scope + "_asc", asc) }
    }

    /** 全部恢复成按时间（设置里的“重置排序”用） */
    // ---------- 显示隐藏文件 ----------
    fun showHidden(): Boolean = sp.getBoolean("show_hidden", true)
    // ---------- 扩展名警告 ----------
    fun extWarnMuted(): Boolean = sp.getBoolean("ext_warn_muted", false)
    fun muteExtWarn() = commit { putBoolean("ext_warn_muted", true) }

    // ---------- 原始文件名（用于“恢复默认”） ----------
    fun originalOf(path: String): String? {
        val raw = sp.getString("orig_names", null) ?: return null
        return try {
            JSONObject(raw).optString(path, "").ifEmpty { null }
        } catch (_: Exception) { null }
    }

    fun rememberOriginal(path: String, originalName: String) {
        if (originalOf(path) != null) return
        val obj = try { JSONObject(sp.getString("orig_names", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        try { obj.put(path, originalName) } catch (_: Exception) {}
        commit { putString("orig_names", obj.toString()) }
    }

    // ---------- 改名映射（解决 MediaStore 索引滞后：改完名列表还是旧名字/旧路径） ----------
    private fun renamesObj(): JSONObject? = try {
        JSONObject(sp.getString("renames", "{}") ?: "{}")
    } catch (_: Exception) { null }

    private fun saveRenames(obj: JSONObject) {
        // 只留最近 400 条，避免无限长大
        try {
            if (obj.length() > 400) {
                val keys = obj.keys().asSequence().toList()
                keys.take(keys.size - 400).forEach { obj.remove(it) }
            }
        } catch (_: Exception) {}
        commit { putString("renames", obj.toString()) }
    }

    /** 记下「旧路径 → 新路径」，列表查询时据此把 MediaStore 里的旧记录换成新名字 */
    fun recordRename(oldPath: String, newPath: String) {
        if (oldPath == newPath) return
        val obj = renamesObj() ?: JSONObject()
        try { obj.put(oldPath, newPath) } catch (_: Exception) {}
        saveRenames(obj)
    }

    fun forgetRename(oldPath: String) {
        val obj = renamesObj() ?: return
        if (obj.has(oldPath)) { obj.remove(oldPath); saveRenames(obj) }
    }

    /** 把列表里 MediaStore 还留着的旧路径/旧名字换成改名后的真实值，并去掉重复项 */
    fun applyRenames(items: List<com.luogen.filehub.model.FileItem>): List<com.luogen.filehub.model.FileItem> {
        val obj = renamesObj() ?: return items
        if (obj.length() == 0) return items
        var touched = false
        val out = ArrayList<com.luogen.filehub.model.FileItem>(items.size)
        for (it in items) {
            val np = try { obj.optString(it.path, "") } catch (_: Exception) { "" }
            if (np.isEmpty()) { out.add(it); continue }
            val nf = java.io.File(np)
            if (nf.exists()) {
                touched = true
                out.add(
                    it.copy(
                        path = np,
                        name = nf.name,
                        size = if (nf.isFile) nf.length() else it.size,
                        modified = if (nf.lastModified() > 0) nf.lastModified() else it.modified,
                        mime = if (it.mime.isEmpty()) com.luogen.filehub.data.TypeDetect.mimeOf(nf.name) else it.mime
                    )
                )
            } else {
                forgetRename(it.path)
                out.add(it)
            }
        }
        return if (touched) out.distinctBy { it.path } else out
    }

    /** 让系统媒体库立刻重新登记这两个路径，别让索引一直记着旧名字 */
    fun scanPaths(vararg paths: String) {
        val c = appCtx ?: return
        try {
            android.media.MediaScannerConnection.scanFile(c, paths, null, null)
        } catch (_: Throwable) {}
    }

    fun moveOriginal(from: String, to: String) {
        val obj = try { JSONObject(sp.getString("orig_names", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        val v = obj.optString(from, "")
        if (v.isNotEmpty()) {
            obj.remove(from)
            try { obj.put(to, v) } catch (_: Exception) {}
            commit { putString("orig_names", obj.toString()) }
        }
    }

    // ---------- 音频自定义封面 ----------
    private fun coverKey(path: String): String {
        // 用 64 位摘要，避免两个不同路径的 hashCode 撞在一起、互相顶掉封面
        val strong = try {
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(path.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
        } catch (_: Throwable) { null }
        return "cover2_" + (strong ?: path.hashCode().toString())
    }

    fun coverFor(path: String): String? =
        sp.getString(coverKey(path), null) ?: sp.getString("cover_" + path.hashCode(), null)

    fun setCover(path: String, coverPath: String?) {
        // 同时清掉旧键，避免旧键（32 位 hashCode）继续把别的文件串进来
        if (coverPath == null) commit { remove(coverKey(path)); remove("cover_" + path.hashCode()) }
        else commit { putString(coverKey(path), coverPath); remove("cover_" + path.hashCode()) }
    }

    fun swirl(path: String): Boolean = sp.getBoolean("swirl_" + path.hashCode(), true)
    fun setSwirl(path: String, v: Boolean) = commit { putBoolean("swirl_" + path.hashCode(), v) }

    // ---------- 保险箱 ----------
    fun vaultCredsRaw(): String = sp.getString(KEY_VAULT_CREDS, "[]") ?: "[]"
    fun setVaultCreds(raw: String) = commit { putString(KEY_VAULT_CREDS, raw) }
    fun failedAttempts(): Int = sp.getInt("vault_fails", 0)
    fun setFailedAttempts(n: Int) = commit { putInt("vault_fails", n) }
    fun lockUntil(): Long = sp.getLong("vault_lock_until", 0L)
    fun setLockUntil(t: Long) = commit { putLong("vault_lock_until", t) }

    // ---------- 首页统计缓存（重启也不用等扫描） ----------
    fun countsCache(): Map<com.luogen.filehub.model.Cat, Int> {
        val out = HashMap<com.luogen.filehub.model.Cat, Int>()
        try {
            val raw = sp.getString("counts_json", "") ?: ""
            if (raw.isNotEmpty()) {
                val o = JSONObject(raw)
                o.keys().forEach { k ->
                    val c = com.luogen.filehub.model.Cat.values().firstOrNull { it.name == k }
                    if (c != null) out[c] = o.optInt(k, 0)
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun setCountsCache(m: Map<com.luogen.filehub.model.Cat, Int>) {
        try {
            val o = JSONObject()
            m.forEach { (k, v) -> o.put(k.name, v) }
            sp.edit().putString("counts_json", o.toString()).apply()
        } catch (_: Throwable) {
        }
    }
}
