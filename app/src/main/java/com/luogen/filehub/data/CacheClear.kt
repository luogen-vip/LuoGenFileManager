package com.luogen.filehub.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings

/**
 * 其它应用的 /data/data 和 Android/data 在 Android 11+ 普通应用读不到、也删不掉。
 * 这不是接口没写，而是系统限制；想真正清缓存，最稳的办法是打开系统应用详情页，
 * 由无障碍服务替用户点「存储和缓存 → 清除缓存」。
 *
 * 只点「清除缓存」，绝不点「清除数据」。
 */
object CacheClear {
    @Volatile var active = false
        private set
    @Volatile var packageName = ""
        private set
    @Volatile var phase = 0
        private set
    @Volatile var startedAt = 0L
        private set
    @Volatile var doneAt = 0L
        private set

    fun start(ctx: Context, pkg: String) {
        packageName = pkg
        phase = 0
        startedAt = SystemClock.elapsedRealtime()
        active = true
        try {
            ctx.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Throwable) {
            active = false
        }
    }

    fun nextPhase() { phase = 1 }

    fun finish(ok: Boolean) {
        if (active && ok) doneAt = System.currentTimeMillis()
        active = false
    }

    fun cancel() { active = false }
}
