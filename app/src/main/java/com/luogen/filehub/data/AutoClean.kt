package com.luogen.filehub.data

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import java.io.File

/**
 * 自动清理：只清「明确安全」的临时/日志/0 字节文件 + 本应用自己的缓存，
 * 绝不动照片、视频、文档、聊天记录。默认关闭，开启后：
 *  - 每天/每 3 天/每周由 AlarmManager 触发一次（系统可能合并延迟，不承诺精确到分钟）
 *  - 每次打开 App 也会检查一次，到期就清
 */
object AutoClean {
    private const val PREF = "auto_clean"
    private const val KEY_ON = "on"
    private const val KEY_INTERVAL = "interval_hours"
    private const val KEY_LAST = "last_run"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun enabled(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_ON, false)
    fun intervalHours(ctx: Context): Int = sp(ctx).getInt(KEY_INTERVAL, 24)

    fun set(ctx: Context, enabled: Boolean, hours: Int) {
        sp(ctx).edit().putBoolean(KEY_ON, enabled).putInt(KEY_INTERVAL, hours.coerceIn(1, 24 * 30)).apply()
        if (enabled) schedule(ctx) else cancel(ctx)
    }

    fun schedule(ctx: Context) {
        if (!enabled(ctx)) return
        try {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = pending(ctx)
            val interval = intervalHours(ctx).toLong() * 3600_000L
            // 用非精确重复，避免 Android 12+ 精确闹钟权限；被系统顺延是正常的
            am.cancel(pi)
            am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + interval, interval, pi)
        } catch (_: Throwable) {}
    }

    fun cancel(ctx: Context) {
        try {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.cancel(pending(ctx))
        } catch (_: Throwable) {}
    }

    private fun pending(ctx: Context): PendingIntent {
        val i = Intent(ctx, AutoCleanReceiver::class.java)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(ctx, 7788, i, flags)
    }

    /** App 启动时检查，到期就清；在线程里跑，不卡启动 */
    fun onAppStart(ctx: Context) {
        if (!enabled(ctx)) return
        schedule(ctx)
        val now = System.currentTimeMillis()
        val due = now - sp(ctx).getLong(KEY_LAST, 0L) >= intervalHours(ctx).toLong() * 3600_000L
        if (!due) return
        Thread {
            try { run(ctx) } catch (_: Throwable) {}
        }.start()
    }

    /** 真正执行安全清理，返回清掉的字节数 */
    fun run(ctx: Context): Long {
        var freed = 0L
        val roots = listOf("Download", "Downloads", "Documents", "Desktop", "Pictures", "DCIM", "Movies", "Music", "Bluetooth")
        val mediaRoots = setOf("Pictures", "DCIM", "Movies", "Music")
        val junkExt = setOf("tmp", "temp", "log", "crash", "dmp")
        fun safeDelete(f: File) {
            val len = try { f.length() } catch (_: Throwable) { 0L }
            val ok = try { f.delete() } catch (_: Throwable) { false }
            if (ok) freed += len
        }
        fun walk(d: File, depth: Int, mediaDir: Boolean) {
            val list = try { d.listFiles() } catch (_: Throwable) { null } ?: return
            for (f in list) {
                if (f.isDirectory) {
                    if (depth < 3 && !f.name.startsWith(".") && !f.name.equals("Android", true)) walk(f, depth + 1, mediaDir)
                } else {
                    if (f.name.startsWith(".")) continue
                    val ext = f.name.substringAfterLast('.', "").lowercase()
                    val len = try { f.length() } catch (_: Throwable) { 0L }
                    // 相册/视频目录里的 0 字节文件可能正在被相机/微信写入，不能当垃圾删；
                    // 其它目录的 0 字节文件也至少放 24 小时，避免误删刚创建的文件。
                    val age = System.currentTimeMillis() - f.lastModified()
                    val oldEnough = age > 24L * 3600_000L
                    // 用户自己的 .log 也可能是排查记录，自动清理只动 7 天以上的；
                    // 0 字节文件仍按 24 小时，避免误删刚创建的空文件。
                    val junkOld = ext in junkExt && age > 7L * 24 * 3600_000L
                    if (junkOld || (len == 0L && !mediaDir && oldEnough)) safeDelete(f)
                }
            }
        }
        val root = android.os.Environment.getExternalStorageDirectory()
        roots.map { File(root, it) }.filter { it.isDirectory }.forEach { walk(it, 0, it.name in mediaRoots) }
        // 本应用缓存
        try {
            ctx.cacheDir.listFiles()?.forEach { f ->
                val len = FileOps.sizeOf(f)
                if (FileOps.deleteRecursive(f)) freed += len
            }
        } catch (_: Throwable) {}
        sp(ctx).edit().putLong(KEY_LAST, System.currentTimeMillis()).apply()
        return freed
    }
}

class AutoCleanReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent?) {
        val pending = goAsync()
        Thread {
            try { AutoClean.run(ctx) } catch (_: Throwable) {}
            try { AutoClean.schedule(ctx) } catch (_: Throwable) {}
            pending.finish()
        }.start()
    }
}
