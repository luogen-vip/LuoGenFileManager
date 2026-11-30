package com.luogen.filehub.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.luogen.filehub.R

/**
 * 长按桌面图标出来的快捷方式：
 * - 静态：音频 / 图片 / 文档 / 压缩包 / 下载（直接进对应分类）
 * - 动态：开启 FTP / 关闭 FTP，会跟着服务真实状态变
 */
object QuickShortcuts {

    private const val ID_FTP = "ftp_toggle"

    fun refresh(ctx: Context) {
        try {
            val running = FtpManager.running
            val label = if (running) "关闭 FTP" else "开启 FTP"
            val long = if (running) "关闭 FTP 服务（电脑端会断开）" else "开启 FTP，电脑可直接访问手机文件"
            val i = Intent(ctx, FtpQuickActivity::class.java)
                .setAction("android.intent.action.VIEW")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            val sc = ShortcutInfoCompat.Builder(ctx, ID_FTP)
                .setShortLabel(label)
                .setLongLabel(long)
                .setIcon(IconCompat.createWithResource(ctx, R.drawable.ic_shortcut_ftp))
                .setIntent(i)
                .build()
            ShortcutManagerCompat.pushDynamicShortcut(ctx, sc)
        } catch (_: Throwable) {
        }
    }
}

class FtpQuickReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        val ctx = context?.applicationContext ?: return
        if (intent?.action != ACTION_TOGGLE) return
        try {
            Prefs.init(ctx)
            if (FtpManager.running) {
                FtpManager.stop(ctx)
                Toast.makeText(ctx, "FTP 已关闭", Toast.LENGTH_SHORT).show()
            } else {
                val cfg = Prefs.ftpSettings(ctx)
                val err = FtpManager.start(ctx, cfg)
                Toast.makeText(
                    ctx,
                    err ?: "FTP 正在启动，地址见通知栏",
                    Toast.LENGTH_SHORT
                ).show()
            }
        } catch (t: Throwable) {
            try { Toast.makeText(ctx, "操作失败：${t.message}", Toast.LENGTH_SHORT).show() } catch (_: Throwable) {}
        }
        QuickShortcuts.refresh(ctx)
    }

    companion object {
        const val ACTION_TOGGLE = "com.luogen.filehub.FTP_TOGGLE"
    }
}
