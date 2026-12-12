package com.luogen.filehub

import android.app.Application
import android.os.Build
import android.os.Environment
import com.luogen.filehub.data.Prefs
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 全局崩溃兜底：任何未捕获异常都落一份日志到
 * - /sdcard/Download/罗根文件管家-崩溃日志.txt
 * - 应用外部私有目录/last_crash.txt
 * - 内部 files/last_crash.txt
 * 方便用户把文件发回来定位问题。
 */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        try { com.luogen.filehub.data.AutoClean.onAppStart(this) } catch (_: Throwable) {}
        try { com.luogen.filehub.data.RemoteStore.init(this) } catch (_: Throwable) {}
        // 上次进程被杀留下的解密预览明文，启动时一律清掉
        try { File(cacheDir, "vault_preview").deleteRecursively() } catch (_: Throwable) {}
        try { File(cacheDir, "decrypted").deleteRecursively() } catch (_: Throwable) {}
        // 外部应用送来的临时副本，进程重启后已没有对应的 content:// 映射，过一天就清
        try {
            File(cacheDir, "opened").listFiles()?.forEach { f ->
                if (System.currentTimeMillis() - f.lastModified() > 24L * 60 * 60 * 1000) f.deleteRecursively()
            }
        } catch (_: Throwable) {}
        // 权威 MIME 扩展表（1716 条）预加载，冷门后缀也能分类+中文说明
        try { com.luogen.filehub.data.ExtMime.ensure(this) } catch (_: Throwable) {}
        // 记住本应用自己的目录：路径输入时这些地方永远算可读，不能一律当 /data 私有目录拒掉
        try { com.luogen.filehub.ui.PathGuard.registerSelf(this) } catch (_: Throwable) {}
        // 改名成功后立刻让列表里的那一条换成新名字，不用等媒体库重建索引
        com.luogen.filehub.data.FileOps.onRenamed = { oldPath, newPath ->
            try { com.luogen.filehub.ui.AppState.renameInCache(oldPath, newPath) } catch (_: Throwable) {}
        }

        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            try {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                val body = buildString {
                    append("时间: ")
                    append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date()))
                    append('\n')
                    append("机型: ")
                    append(Build.MANUFACTURER)
                    append(' ')
                    append(Build.MODEL)
                    append('\n')
                    append("系统: Android ")
                    append(Build.VERSION.RELEASE)
                    append(" (SDK ")
                    append(Build.VERSION.SDK_INT)
                    append(")\n")
                    append("应用: 罗根文件管家 ")
                    append(runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "")
                    append('\n')
                    append("线程: ")
                    append(thread.name)
                    append("\n\n")
                    append(sw.toString())
                }
                runCatching { File(filesDir, "last_crash.txt").writeText(body) }
                runCatching {
                    val ext = getExternalFilesDir(null)
                    if (ext != null) File(ext, "last_crash.txt").writeText(body)
                }
                runCatching {
                    val dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    if (dl != null) {
                        dl.mkdirs()
                        File(dl, "罗根文件管家-崩溃日志.txt").writeText(body)
                    }
                }
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, e)
        }
    }

    /** 系统说内存紧了：先把缩略图缓存丢掉，别等到被系统直接干掉 */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW) {
            try { com.luogen.filehub.ui.Thumbs.dropAll() } catch (_: Throwable) {}
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        try { com.luogen.filehub.ui.Thumbs.dropAll() } catch (_: Throwable) {}
    }
}
