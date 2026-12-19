package com.luogen.filehub.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import com.luogen.filehub.ui.MainActivity
import com.luogen.filehub.R
import com.luogen.filehub.service.DownloadActionReceiver
import java.io.File

/** 下载通知：系统通知栏里的真实进度条 + 取消 + 下完立即安装 */
object DownloadNotify {

    const val CH_RUN = "dl_run"
    const val CH_DONE = "dl_done"
    const val SVC_ID = 9001

    fun ensureChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CH_RUN) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CH_RUN, "下载进度", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "正在下载时的进度条"
                    setShowBadge(false)
                }
            )
        }
        if (nm.getNotificationChannel(CH_DONE) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CH_DONE, "下载完成", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "下载完成、可以安装/打开"
                }
            )
        }
    }

    private fun openApp(ctx: Context): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(
            ctx, 1, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun human(n: Long): String = when {
        n < 0 -> "?"
        n < 1024 -> "$n B"
        n < 1024 * 1024 -> String.format("%.1f KB", n / 1024.0)
        n < 1024L * 1024 * 1024 -> String.format("%.2f MB", n / 1024.0 / 1024.0)
        else -> String.format("%.2f GB", n / 1024.0 / 1024.0 / 1024.0)
    }

    /** 服务常驻的那条通知：显示当前在下的那个文件的真实进度 */
    fun progress(ctx: Context): Notification {
        ensureChannels(ctx)
        val active = DownloadHub.list.filter { it.status == DlItem.RUN || it.status == DlItem.WAIT }
        val cur = active.firstOrNull { it.status == DlItem.RUN } ?: active.firstOrNull()
        val b = NotificationCompat.Builder(ctx, CH_RUN)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(if (cur != null) "正在下载：${cur.name}" else "下载中")
            .setContentIntent(openApp(ctx))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
        if (cur != null) {
            val pct = (cur.percent * 100).toInt()
            val text = if (cur.total > 0) {
                "$pct% · ${human(cur.done)} / ${human(cur.total)}"
            } else {
                "已下 ${human(cur.done)}"
            }
            val sub = buildString {
                if (cur.threads > 1) append("${cur.threads} 线程 · ")
                if (cur.viaMirror != null) append("镜像加速 · ")
                if (active.size > 1) append("还有 ${active.size - 1} 个在排队/下载")
                if (isEmpty()) append(text) else append(text)
            }
            b.setContentText(sub)
            if (cur.total > 0) b.setProgress(100, pct, false) else b.setProgress(0, 0, true)
            val cancel = Intent(ctx, DownloadActionReceiver::class.java).apply {
                action = DownloadActionReceiver.ACTION_CANCEL
                putExtra("id", cur.id)
            }
            b.addAction(
                0, "取消下载",
                PendingIntent.getBroadcast(
                    ctx, cur.id.toInt(), cancel,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
        } else {
            b.setProgress(0, 0, true)
        }
        return b.build()
    }

    private fun installPending(ctx: Context, item: DlItem): PendingIntent? {
        val path = item.path ?: return null
        val f = File(path)
        if (!f.exists()) return null
        val uri = try {
            FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
        } catch (_: Throwable) {
            return null
        }
        // 必须用 getActivity 直接拉起系统安装器。
        // 原来用广播转一手再 startActivity，在 Android 10+ 可能被“后台启动 Activity”限制拦掉，
        // 表现就是点通知里的“立即安装”没反应。
        val ins = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return PendingIntent.getActivity(
            ctx, item.id.toInt(), ins,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** 单个文件下完：APK 直接给「立即安装」，点通知正文也能直接装，不用再进下载管理 */
    fun done(ctx: Context, item: DlItem) {
        ensureChannels(ctx)
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val isApk = item.name.endsWith(".apk", true) ||
            item.mime.contains("android.package-archive")
        val install = if (isApk) installPending(ctx, item) else null
        val b = NotificationCompat.Builder(ctx, CH_DONE)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(if (isApk) "下载完成，点此立即安装" else "下载完成")
            .setContentText(item.name)
            .setAutoCancel(true)
            // APK：点正文 = 立即安装；其它文件：点正文 = 打开下载管理
            .setContentIntent(install ?: openApp(ctx))
            .setStyle(NotificationCompat.BigTextStyle().bigText(item.name))
        if (install != null) {
            b.addAction(0, "立即安装", install)
        }
        try {
            nm.notify((item.id % 100000).toInt() + 1000, b.build())
        } catch (_: Throwable) {
        }
    }

    /** 文件被删除/改名：下载完成通知里的安装 PendingIntent 已失效，必须撤回，避免点了报“解析包错误” */
    fun cancelItem(ctx: Context, id: Long) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        try { nm.cancel((id % 100000).toInt() + 1000) } catch (_: Throwable) {}
    }

    /** 用户取消：进度条那条马上收起，同时留一条“已取消下载”，反馈是实时的 */
    fun cancelled(ctx: Context, id: Long, name: String? = null) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val notifyId = (id % 100000).toInt() + 1000
        try { nm.cancel(notifyId) } catch (_: Throwable) {}
        if (name.isNullOrBlank()) return
        ensureChannels(ctx)
        val b = NotificationCompat.Builder(ctx, CH_DONE)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle("已取消下载")
            .setContentText(name)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(ctx))
        try { nm.notify(notifyId, b.build()) } catch (_: Throwable) {}
    }

    /** 通知里点“安装”用：把文件交给系统安装器 */
    fun installFromNotification(ctx: Context, path: String) {
        val f = File(path)
        if (!f.exists()) return
        val uri = try {
            FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
        } catch (_: Throwable) {
            return
        }
        val i = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try { ctx.startActivity(i) } catch (_: Throwable) {}
    }
}
