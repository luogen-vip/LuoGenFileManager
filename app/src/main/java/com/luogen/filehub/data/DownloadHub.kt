package com.luogen.filehub.data

import android.content.Context
import android.os.Environment
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/** 一条下载记录 */
data class DlItem(
    val id: Long,
    val url: String,
    val name: String,
    val mime: String,
    val total: Long = -1L,
    val done: Long = 0L,
    val status: Int = WAIT,       // WAIT / RUN / DONE / FAIL
    val path: String? = null,
    val err: String? = null
) {
    companion object {
        const val WAIT = 0
        const val RUN = 1
        const val DONE = 2
        const val FAIL = 3
    }

    val finished get() = status == DONE
    val percent: Float
        get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else if (status == DONE) 1f else 0f
}

/**
 * APP 内置下载器：网页右上角下载按钮点开的面板就是它。
 * 真三件事：真进度（边收边报已下/总量）、断点续传（.part + Range）、下完能重命名/分享/删除。
 * 不跳外部下载器，也不假装成功——失败会把具体原因写进记录里。
 */
object DownloadHub {

    val list = mutableStateListOf<DlItem>()
    private val jobs = ConcurrentHashMap<Long, Job>()
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loaded = false
    private var seq = 0L

    fun dirOf(ctx: Context): File {
        var dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (dir == null || (!dir.exists() && !dir.mkdirs()) || !dir.canWrite()) {
            dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: ctx.filesDir
            if (!dir.exists()) dir.mkdirs()
        }
        return dir
    }

    private fun manifest(ctx: Context) = File(ctx.filesDir, "downloads.json")

    @Synchronized
    fun ensureLoaded(ctx: Context) {
        if (loaded) return
        loaded = true
        try {
            val f = manifest(ctx)
            if (!f.exists()) return
            val arr = JSONArray(f.readText())
            val out = ArrayList<DlItem>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val st = o.optInt("status", DlItem.DONE)
                // 上次没下完的一律标失败，可点重试续传
                val fixed = if (st == DlItem.RUN || st == DlItem.WAIT) DlItem.FAIL else st
                out += DlItem(
                    id = o.optLong("id"),
                    url = o.optString("url"),
                    name = o.optString("name"),
                    mime = o.optString("mime"),
                    total = o.optLong("total", -1L),
                    done = o.optLong("done", 0L),
                    status = fixed,
                    path = o.optString("path").ifBlank { null },
                    err = if (fixed == DlItem.FAIL) "上次没下完（可点重试接着下）" else null
                )
            }
            main.post { list.clear(); list.addAll(out.sortedByDescending { it.id }) }
            seq = (out.maxOfOrNull { it.id } ?: 0L) + 1
        } catch (_: Throwable) {
        }
    }

    private fun save(ctx: Context) {
        try {
            val arr = JSONArray()
            list.forEach { d ->
                arr.put(JSONObject().apply {
                    put("id", d.id); put("url", d.url); put("name", d.name); put("mime", d.mime)
                    put("total", d.total); put("done", d.done); put("status", d.status)
                    put("path", d.path ?: ""); put("err", d.err ?: "")
                })
            }
            manifest(ctx).writeText(arr.toString())
        } catch (_: Throwable) {
        }
    }

    private fun update(id: Long, f: (DlItem) -> DlItem) {
        main.post {
            val i = list.indexOfFirst { it.id == id }
            if (i >= 0) list[i] = f(list[i])
        }
    }

    private fun unique(dir: File, name: String): File {
        var t = File(dir, name)
        if (!t.exists()) return t
        val base = name.substringBeforeLast('.', name)
        val dot = if (name.contains('.')) "." + name.substringAfterLast('.') else ""
        var n = 1
        while (t.exists()) t = File(dir, "$base(${n++})$dot")
        return t
    }

    /** 网页里点了下载：立刻进面板，边下边更新 */
    fun enqueue(
        ctx: Context,
        url: String,
        name: String,
        mime: String,
        cookie: String? = null,
        ua: String? = null
    ): DlItem {
        ensureLoaded(ctx)
        val id = System.currentTimeMillis() * 10 + (seq++ % 10)
        val item = DlItem(id = id, url = url, name = name, mime = mime, status = DlItem.WAIT)
        main.post { list.add(0, item) }
        start(ctx, item, cookie, ua)
        return item
    }

    fun retry(ctx: Context, id: Long) {
        val d = list.firstOrNull { it.id == id } ?: return
        if (d.status == DlItem.RUN) return
        update(id) { it.copy(status = DlItem.WAIT, err = null) }
        start(ctx, d.copy(status = DlItem.WAIT, err = null), null, null)
    }

    private fun start(ctx: Context, item: DlItem, cookie: String?, ua: String?) {
        val appCtx = ctx.applicationContext
        val job = scope.launch {
            val dir = dirOf(appCtx)
            val safeName = item.name.ifBlank { "文件_${item.id}" }
            val part = File(dir, "$safeName.part")
            var conn: HttpURLConnection? = null
            try {
                update(item.id) { it.copy(status = DlItem.RUN, err = null) }
                var existing = if (part.exists()) part.length() else 0L
                conn = (URL(item.url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 20000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", ua ?: "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
                    setRequestProperty("Accept", "*/*")
                    if (existing > 0) setRequestProperty("Range", "bytes=$existing-")
                    if (!cookie.isNullOrBlank()) setRequestProperty("Cookie", cookie)
                }
                val code = conn.responseCode
                if (code == 416) { // 断点位置已经越界，说明之前其实下完了
                    part.delete()
                    existing = 0
                }
                if (code !in 200..299) {
                    val reason = when (code) {
                        401, 403 -> "服务器不让下（HTTP $code，可能需要登录或链接已过期）"
                        404 -> "链接失效了（HTTP 404，文件已被删除或地址写错）"
                        in 500..599 -> "对方服务器出错（HTTP $code），稍后点重试"
                        else -> "下载被拒绝（HTTP $code）"
                    }
                    update(item.id) { it.copy(status = DlItem.FAIL, err = reason) }
                    save(appCtx)
                    return@launch
                }
                if (code == 200 && existing > 0) {
                    // 服务器不支持断点，老老实实从头下
                    part.delete()
                    existing = 0
                }
                val len = conn.contentLengthLong
                val total = if (len > 0) existing + len else -1L
                update(item.id) { it.copy(status = DlItem.RUN, total = total, done = existing) }
                var done = existing
                val buf = ByteArray(64 * 1024)
                val out = FileOutputStream(part, code == 206)
                conn.inputStream.use { input ->
                    out.use { o ->
                        var last = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            o.write(buf, 0, n)
                            done += n
                            val now = System.currentTimeMillis()
                            if (now - last > 250) {
                                last = now
                                update(item.id) { it.copy(done = done, total = total) }
                            }
                        }
                    }
                }
                if (total > 0 && done < total) {
                    update(item.id) { it.copy(status = DlItem.FAIL, done = done, total = total, err = "只下到 ${done}/${total} 字节就断了，点重试接着下") }
                    save(appCtx)
                    return@launch
                }
                val target = unique(dir, safeName)
                if (!part.renameTo(target)) {
                    part.copyTo(target, overwrite = true)
                    part.delete()
                }
                update(item.id) {
                    it.copy(status = DlItem.DONE, done = done, total = if (total > 0) total else done, path = target.absolutePath, err = null)
                }
                save(appCtx)
            } catch (e: Throwable) {
                val msg = e.message ?: e.javaClass.simpleName
                update(item.id) {
                    it.copy(
                        status = DlItem.FAIL,
                        err = "网络断了或对方中断：$msg（已下的部分留着，点重试接着下）"
                    )
                }
                save(appCtx)
            } finally {
                try { conn?.disconnect() } catch (_: Throwable) {}
                jobs.remove(item.id)
            }
        }
        jobs[item.id] = job
    }

    /** 网页 JS 现场生成的文件（blob:) 已经落盘，补一条“已完成”记录，面板里也能看到 */
    fun addLocalFile(ctx: Context, file: File, mime: String, fromUrl: String = "") {
        ensureLoaded(ctx)
        val id = System.currentTimeMillis() * 10 + (seq++ % 10)
        val item = DlItem(
            id = id, url = fromUrl, name = file.name, mime = mime,
            total = file.length(), done = file.length(),
            status = DlItem.DONE, path = file.absolutePath
        )
        main.post { list.add(0, item) }
        save(ctx)
    }

    fun remove(ctx: Context, id: Long, deleteFile: Boolean) {
        jobs.remove(id)?.cancel()
        val d = list.firstOrNull { it.id == id }
        if (deleteFile && d?.path != null) {
            try { File(d.path).delete() } catch (_: Throwable) {}
            try { File(d.path + ".part").delete() } catch (_: Throwable) {}
        }
        main.post { list.removeAll { it.id == id } }
        save(ctx)
    }

    fun rename(ctx: Context, id: Long, newName: String): String? {
        val d = list.firstOrNull { it.id == id } ?: return "记录不见了"
        val name = newName.trim()
        if (name.isEmpty()) return "名字不能是空的"
        val old = d.path?.let { File(it) }
        if (d.status == DlItem.DONE && old != null && old.exists()) {
            val target = File(old.parentFile, name)
            if (target.exists() && target.absolutePath != old.absolutePath) return "这个名字已经有一个文件了，换一个"
            if (!old.renameTo(target)) return "改名失败：系统不让改这个文件"
            update(id) { it.copy(name = name, path = target.absolutePath) }
        } else {
            update(id) { it.copy(name = name) }
        }
        save(ctx)
        return null
    }

    fun clearFinished(ctx: Context) {
        val gone = list.filter { it.finished }.map { it.id }
        gone.forEach { id -> main.post { list.removeAll { it.id == id } } }
        save(ctx)
    }
}
