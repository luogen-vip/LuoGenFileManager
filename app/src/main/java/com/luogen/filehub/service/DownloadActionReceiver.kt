package com.luogen.filehub.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.luogen.filehub.data.DownloadHub
import com.luogen.filehub.data.DownloadNotify

/** 通知栏上的「取消下载」「立即安装」按钮 */
class DownloadActionReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_CANCEL = "com.luogen.filehub.DL_CANCEL"
        const val ACTION_INSTALL = "com.luogen.filehub.DL_INSTALL"
    }

    override fun onReceive(ctx: Context, intent: Intent?) {
        when (intent?.action) {
            ACTION_CANCEL -> {
                val id = intent.getLongExtra("id", 0L)
                if (id != 0L) {
                    try { DownloadHub.cancel(ctx, id) } catch (_: Throwable) {}
                }
            }
            ACTION_INSTALL -> {
                val path = intent.getStringExtra("path") ?: return
                try { DownloadNotify.installFromNotification(ctx, path) } catch (_: Throwable) {}
            }
        }
    }
}
