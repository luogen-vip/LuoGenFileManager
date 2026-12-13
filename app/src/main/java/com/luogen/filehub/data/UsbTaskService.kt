package com.luogen.filehub.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.luogen.filehub.ui.MainActivity

/**
 * 写盘/格式化的前台服务：真正的 USB 写入在后台线程里做，
 * 通知栏显示真实进度；进程被杀或 U 盘拔出时不会把“失败”说成“成功”。
 */
class UsbTaskService : Service() {
    companion object {
        const val ACTION_WRITE = "com.luogen.filehub.USB_WRITE"
        const val ACTION_FORMAT = "com.luogen.filehub.USB_FORMAT"
        const val ACTION_CANCEL = "com.luogen.filehub.USB_CANCEL"
        const val EXTRA_DEVICE_ID = "device_id"
        const val EXTRA_URI = "uri"
        const val EXTRA_NAME = "name"
        const val EXTRA_SIZE = "size"
        const val EXTRA_VERIFY = "verify"
        const val EXTRA_LABEL = "label"
        const val EXTRA_CLUSTER = "cluster"
        const val EXTRA_FS = "fs"
        const val EXTRA_TABLE = "table"
        private const val CHANNEL = "luogen_usb_task"
        private const val NOTIF_ID = 8091
    }

    @Volatile private var cancelRequested = false
    @Volatile private var abortReason = ""
    @Volatile private var targetDeviceId = -1
    @Volatile private var worker: Thread? = null
    @Volatile private var finished = false

    private lateinit var nm: NotificationManager
    private var lastNotifAt = 0L
    private var startNs = 0L
    private var lastSpeed = 0L

    private val detachReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != UsbManager.ACTION_USB_DEVICE_DETACHED) return
            val d = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE) ?: return
            if (d.deviceId == targetDeviceId && worker != null) {
                abortReason = "U 盘已从手机拔出，任务已停止"
                cancelRequested = true
                UsbTaskHub.update(
                    UsbTaskHub.snapshot().copy(
                        running = true, stage = "中断", error = abortReason,
                        message = "U 盘已拔出，正在停止任务"
                    )
                )
                try { nm.notify(NOTIF_ID, notification("写入被中断", abortReason, null, true)) } catch (_: Throwable) {}
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createChannel()
        try {
            ContextCompat.registerReceiver(
                this, detachReceiver, IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        } catch (_: Throwable) {}
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) return START_NOT_STICKY
        if (intent.action == ACTION_CANCEL) {
            cancelRequested = true
            abortReason = "用户取消了任务"
            if (worker == null) stopSelf()
            return START_NOT_STICKY
        }
        if (intent.action != ACTION_WRITE && intent.action != ACTION_FORMAT) return START_NOT_STICKY
        if (worker != null) return START_NOT_STICKY

        cancelRequested = false
        abortReason = ""
        finished = false
        startNs = System.currentTimeMillis()
        lastSpeed = 0L
        targetDeviceId = intent.getIntExtra(EXTRA_DEVICE_ID, -1)
        startForegroundCompat(notification("准备任务", "正在连接 U 盘…", 0, true))
        worker = Thread({ runTask(intent) }, "luogen-usb-task").also { it.start() }
        return START_NOT_STICKY
    }

    private fun runTask(intent: Intent) {
        var transport: UsbTransport? = null
        try {
            if (targetDeviceId < 0) throw IllegalException("没有选择 U 盘")
            val mgr = getSystemService(Context.USB_SERVICE) as UsbManager
            val device = mgr.deviceList.values.firstOrNull { it.deviceId == targetDeviceId }
                ?: throw IllegalException("U 盘已不在连接状态，请重新插入")
            if (UsbStorageGuard.mountedForDevice(this, device).isNotEmpty()) {
                throw IllegalException("系统还挂着这个 U 盘。请先在系统设置里“安全移除/卸载”U 盘，再回来写入，不能在挂载状态下直写")
            }
            if (!mgr.hasPermission(device)) throw IllegalException("没有 USB 访问权限，请回到 App 重新授权")
            transport = UsbMassStorage.open(this, device)
            if (intent.action == ACTION_WRITE) {
                val uri = intent.getStringExtra(EXTRA_URI)?.let { Uri.parse(it) }
                    ?: throw IllegalException("没有选择镜像文件")
                val meta = UsbImageMeta.read(this, uri)
                val probe = UsbImageProbe.probe(this, uri, meta)
                if (!probe.valid) throw IllegalException(probe.message)
                val verify = intent.getBooleanExtra(EXTRA_VERIFY, true)
                updateState(
                    UsbTaskState(
                        running = true, kind = "写盘", title = "正在写入 U 盘",
                        fileName = meta.name, stage = "检查", total = meta.size,
                        message = probe.kind + if (probe.message.isNotBlank()) " · " + probe.message else ""
                    )
                )
                val result = UsbImageWriter.write(
                    this, transport, uri, meta, verify,
                    isCancelled = { cancelRequested },
                    onProgress = { p -> onProgress(p.stage, p.written, p.total, meta.name) }
                )
                if (!result.ok) throw IllegalException(result.message)
                finish(true, result.message, "写入完成")
            } else {
                val cap = transport.capacity()
                val label = intent.getStringExtra(EXTRA_LABEL).orEmpty().ifBlank { "LUOGEN" }
                val cluster = intent.getIntExtra(EXTRA_CLUSTER, 0)
                val fs = UsbFs.from(intent.getStringExtra(EXTRA_FS))
                val table = UsbPartTable.valueOf(intent.getStringExtra(EXTRA_TABLE) ?: "MBR")
                val display = "${fs.title} · ${table.title} · $label"
                updateState(
                    UsbTaskState(
                        running = true, kind = "格式化", title = "正在格式化 U 盘",
                        fileName = display, stage = "准备",
                        total = cap.bytes,
                        message = "容量 ${formatBytes(cap.bytes)}，卷标 $label，${table.title} 分区表"
                    )
                )
                val template = if (fs == UsbFs.NTFS) {
                    assets.open("ntfs_template.bin").use { it.readBytes() }
                } else ByteArray(0)
                val result = UsbFormatEngine.format(
                    transport = transport,
                    capacity = cap,
                    fs = fs,
                    table = table,
                    label = label,
                    clusterSectors = cluster,
                    ntfsTemplate = template,
                    isCancelled = { cancelRequested },
                    onProgress = { pct, stage ->
                        onProgress(stage, cap.bytes * pct.coerceIn(0, 100) / 100, cap.bytes, display)
                    }
                )
                finish(true, result, "格式化完成")
            }
        } catch (e: Throwable) {
            val msg = when {
                abortReason.isNotBlank() -> abortReason
                cancelRequested -> "任务已取消"
                else -> e.message ?: "未知错误"
            }
            finish(false, msg, "任务失败")
        } finally {
            try { transport?.close() } catch (_: Throwable) {}
            worker = null
        }
    }

    private fun onProgress(stage: String, done: Long, total: Long, name: String) {
        val now = System.currentTimeMillis()
        val elapsed = ((now - startNs) / 1000.0).coerceAtLeast(0.1)
        if (done > 0) lastSpeed = (done / elapsed).toLong()
        val s = UsbTaskHub.snapshot()
        val newState = s.copy(
            running = true, stage = stage, progress = done, total = total,
            speedBytesPerSec = lastSpeed, fileName = name,
            message = "${formatBytes(done)} / ${formatBytes(total)}"
        )
        UsbTaskHub.update(newState)
        if (now - lastNotifAt >= 350 || done >= total) {
            lastNotifAt = now
            val pct = if (total <= 0) 0 else ((done * 100L) / total).toInt().coerceIn(0, 100)
            val text = "$stage · $pct% · ${formatBytes(done)} / ${formatBytes(total)}" +
                if (lastSpeed > 0) " · ${formatBytes(lastSpeed)}/s" else ""
            try {
                nm.notify(NOTIF_ID, notification("正在$stage U 盘", text, pct, true))
            } catch (_: Throwable) {}
        }
    }

    private fun finish(ok: Boolean, message: String, title: String) {
        finished = true
        val s = UsbTaskHub.snapshot().copy(
            running = false, done = true, ok = ok, stage = if (ok) "完成" else "失败",
            message = message, error = if (ok) "" else message
        )
        UsbTaskHub.update(s)
        val text = if (ok) message else "失败：$message"
        try { nm.notify(NOTIF_ID, notification(title, text, null, false)) } catch (_: Throwable) {}
        try { stopForeground(false) } catch (_: Throwable) {}
        stopSelf()
    }

    private fun updateState(s: UsbTaskState) { UsbTaskHub.update(s) }

    private fun startForegroundCompat(n: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIF_ID, n)
            }
        } catch (_: Throwable) {
            try { startForeground(NOTIF_ID, n) } catch (_: Throwable) {}
        }
    }

    private fun notification(title: String, text: String, progress: Int?, ongoing: Boolean): Notification {
        val content = PendingIntent.getActivity(
            this, 1,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            pendingFlags()
        )
        val cancel = PendingIntent.getService(
            this, 2,
            Intent(this, UsbTaskService::class.java).setAction(ACTION_CANCEL),
            pendingFlags()
        )
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(content)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
        if (progress != null) {
            b.setProgress(100, progress.coerceIn(0, 100), false)
        } else {
            b.setProgress(0, 0, false)
        }
        if (ongoing) b.addAction(0, "取消", cancel)
        return b.build()
    }

    private fun pendingFlags(): Int =
        if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        else PendingIntent.FLAG_UPDATE_CURRENT

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL, "U 盘写盘 / 格式化", NotificationManager.IMPORTANCE_LOW)
            ch.setShowBadge(false)
            nm.createNotificationChannel(ch)
        }
    }

    private fun formatBytes(n: Long): String {
        if (n < 1024) return "$n B"
        val k = n / 1024.0
        if (k < 1024) return "%.1f KB".format(k)
        val m = k / 1024.0
        if (m < 1024) return "%.1f MB".format(m)
        return "%.2f GB".format(m / 1024.0)
    }

    private class IllegalException(msg: String) : Exception(msg)

    override fun onDestroy() {
        cancelRequested = true
        if (abortReason.isBlank()) abortReason = "任务服务已停止"
        if (!finished && worker != null) {
            UsbTaskHub.update(
                UsbTaskHub.snapshot().copy(
                    running = false, done = true, ok = false, stage = "失败",
                    error = "任务服务被系统停止，结果未确认",
                    message = "任务服务被系统停止，结果未确认"
                )
            )
        }
        try { unregisterReceiver(detachReceiver) } catch (_: Throwable) {}
        super.onDestroy()
    }
}
