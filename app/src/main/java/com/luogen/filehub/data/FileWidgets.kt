package com.luogen.filehub.data

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.StatFs
import android.widget.RemoteViews
import com.luogen.filehub.R
import com.luogen.filehub.model.Cat
import com.luogen.filehub.ui.MainActivity
import java.io.File

/** 文件空间卡（4×2）：实时存储占用 + 四个分类入口 */
class FileWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        FileWidgets.update(context)
        FileWidgets.schedule(context)
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        FileWidgets.schedule(context)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: android.os.Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, manager, appWidgetId, newOptions)
        FileWidgets.update(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        FileWidgets.update(context)
    }
}

object FileWidgets {

    const val ACTION_SYNC = "com.luogen.filehub.FILE_WIDGET_SYNC"

    /** 系统限制小组件最短 30 分钟自刷新，这里再排一个 15 分钟的闹钟，尽量贴住真实占用 */
    fun schedule(ctx: Context) {
        try {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager
            val i = Intent(ctx, FileWidgetProvider::class.java).setAction(ACTION_SYNC)
            val pi = PendingIntent.getBroadcast(
                ctx, 77, i,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            am.setInexactRepeating(
                android.app.AlarmManager.ELAPSED_REALTIME,
                android.os.SystemClock.elapsedRealtime() + 15 * 60 * 1000L,
                15 * 60 * 1000L,
                pi
            )
        } catch (_: Throwable) {
        }
    }

    /** 冷启动重试次数：进程刚起来时偶尔读不到容量，重试几次就正常，不会一直卡在 0 */
    private var retry = 0

    fun update(ctx: Context) {
        try {
            // 桌面直接添加卡片时进程是冷的，先把 Prefs 准备好，避免任何依赖没初始化
            try { Prefs.init(ctx) } catch (_: Throwable) {}
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, FileWidgetProvider::class.java))
            if (ids.isEmpty()) return
            val rv = RemoteViews(ctx.packageName, R.layout.widget_files)

            val (total, free) = readSpace(ctx)
            val usedPct = if (total > 0) (((total - free) * 100) / total).toInt() else 0
            rv.setProgressBar(R.id.files_bar, 100, usedPct.coerceIn(0, 100), false)
            rv.setTextViewText(
                R.id.files_space,
                if (total > 0) "已用 $usedPct% · 剩余 ${gb(free)} / 共 ${gb(total)}" else "正在读取存储…"
            )
            if (total > 0) retry = 0
            if (total <= 0 && retry < 5) {
                retry++
                retrySoon(ctx)
            }
            rv.setOnClickPendingIntent(R.id.files_doc, open(ctx, Cat.DOC, 61))
            rv.setOnClickPendingIntent(R.id.files_image, open(ctx, Cat.IMAGE, 62))
            rv.setOnClickPendingIntent(R.id.files_audio, open(ctx, Cat.AUDIO, 63))
            rv.setOnClickPendingIntent(R.id.files_zip, open(ctx, Cat.ARCHIVE, 64))
            rv.setOnClickPendingIntent(R.id.files_title, openApp(ctx, 65))
            mgr.updateAppWidget(ids, rv)
        } catch (_: Throwable) {
        }
    }

    /** 读手机真实容量：优先共享存储（就是系统设置里那个总容量），读不到再换同分区的其他路径 */
    private fun readSpace(ctx: Context): Pair<Long, Long> {
        val cands = ArrayList<String>()
        try { cands.add(android.os.Environment.getExternalStorageDirectory().absolutePath) } catch (_: Throwable) {}
        try { ctx.getExternalFilesDir(null)?.absolutePath?.let { cands.add(it) } } catch (_: Throwable) {}
        try { cands.add(android.os.Environment.getDataDirectory().absolutePath) } catch (_: Throwable) {}
        for (p in cands) {
            try {
                val st = StatFs(p)
                val total = st.totalBytes
                val free = st.availableBytes
                if (total > 0 && free >= 0) return total to free
            } catch (_: Throwable) {
            }
        }
        return 0L to 0L
    }

    /** 读不到就 3 秒后自己再来一次（一次性闹钟，不用等 15 分钟） */
    private fun retrySoon(ctx: Context) {
        try {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager
            val i = Intent(ctx, FileWidgetProvider::class.java).setAction(ACTION_SYNC)
            val pi = PendingIntent.getBroadcast(
                ctx, 79, i,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            am.set(android.app.AlarmManager.RTC, System.currentTimeMillis() + 3000L, pi)
        } catch (_: Throwable) {
        }
    }

    private fun gb(bytes: Long): String {
        val g = bytes / 1024.0 / 1024 / 1024
        return if (g >= 1) String.format("%.1f GB", g) else String.format("%.0f MB", bytes / 1024.0 / 1024)
    }

    private fun open(ctx: Context, cat: Cat, req: Int): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java)
            .putExtra("open_cat", cat.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(ctx, req, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun openApp(ctx: Context, req: Int): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(ctx, req, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}
