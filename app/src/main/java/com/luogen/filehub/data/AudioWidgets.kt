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
import android.widget.RemoteViews
import com.luogen.filehub.R
import com.luogen.filehub.ui.MainActivity
import java.io.File

/**
 * 桌面播放器小组件（大卡 / 胶囊 / 方形 / 圆盘）。
 * 内容全部取自 AudioHub；每次状态变化直接回写 + 700ms 心跳对账 + 广播兜底，
 * 点按钮走 AudioActionReceiver，三处（App / 通知栏 / 桌面）永远是同一份状态。
 */
class AudioWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        AudioWidgets.update(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        AudioWidgets.update(context)
    }
}

class AudioWidgetSmallProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        AudioWidgets.update(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        AudioWidgets.update(context)
    }
}

object AudioWidgets {

    const val ACTION_SYNC = "com.luogen.filehub.WIDGET_SYNC"

    private val coverCache = HashMap<String, Bitmap?>()

    fun update(ctx: Context) {
        try {
            val mgr = AppWidgetManager.getInstance(ctx)
            val jobs = listOf(
                Triple(AudioWidgetProvider::class.java, R.layout.widget_media, 0),
                Triple(AudioWidgetSmallProvider::class.java, R.layout.widget_media_small, 1)
            )
            val path = try { AudioHub.currentPath() } catch (_: Throwable) { null }
            val playing = try { AudioHub.playing } catch (_: Throwable) { false }
            val repeatMode = try { AudioHub.repeatMode } catch (_: Throwable) { 0 }
            val count = try { AudioHub.playlist.size } catch (_: Throwable) { 0 }
            val vol = try { AudioHub.volumeLevel() } catch (_: Throwable) { 0 }
            val pos = try { AudioHub.livePosition() } catch (_: Throwable) { 0L }
            val dur = try { AudioHub.liveDuration() } catch (_: Throwable) { 0L }

            val title = path?.let { File(it).name } ?: "罗根文件管家"
            val sub = when {
                path == null -> "点播放，放全部歌曲"
                playing -> "正在播放 · 共 $count 首"
                else -> "已暂停 · 共 $count 首"
            }

            jobs.forEach { job ->
                val cls = job.first
                val layout = job.second
                val kind = job.third
                val ids = try { mgr.getAppWidgetIds(ComponentName(ctx, cls)) } catch (_: Throwable) { IntArray(0) }
                if (ids.isEmpty()) return@forEach
                val art = cover(ctx, path, kind)
                try {
                    val rv = RemoteViews(ctx.packageName, layout)
                    bind(ctx, rv, kind, title, sub, art, playing, repeatMode, vol, pos, dur)
                    mgr.updateAppWidget(ids, rv)
                } catch (_: Throwable) {
                    // 万一某个桌面（ROM）不吃带封面的 RemoteViews，退回纯文字版本，至少歌名/状态是对的
                    try {
                        val plain = RemoteViews(ctx.packageName, layout)
                        bind(ctx, plain, kind, title, sub, null, playing, repeatMode, vol, pos, dur)
                        mgr.updateAppWidget(ids, plain)
                    } catch (_: Throwable) {
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun bind(
        ctx: Context,
        rv: RemoteViews,
        kind: Int,
        title: String,
        sub: String,
        art: Bitmap?,
        playing: Boolean,
        repeatMode: Int,
        vol: Int,
        pos: Long,
        dur: Long
    ) {
        rv.setTextViewText(R.id.widget_title, title)
        rv.setTextViewText(R.id.widget_sub, sub)
        if (art != null) rv.setImageViewBitmap(R.id.widget_cover, art)
        else rv.setImageViewResource(R.id.widget_cover, R.drawable.ic_cover_default)

        rv.setImageViewResource(R.id.widget_toggle, if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        rv.setOnClickPendingIntent(R.id.widget_toggle, action(ctx, "toggle", 1))

        rv.setOnClickPendingIntent(R.id.widget_prev, action(ctx, "prev", 2))
        rv.setOnClickPendingIntent(R.id.widget_next, action(ctx, "next", 3))

        val open = Intent(ctx, MainActivity::class.java)
            .putExtra("open_audio", true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val openPi = PendingIntent.getActivity(
            ctx, 21, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        rv.setOnClickPendingIntent(R.id.widget_cover, openPi)
        rv.setOnClickPendingIntent(R.id.widget_title, openPi)

        if (kind == 0) {
            // 进度条 + 时间（点进度条进 App 里拖，卡片本身安卓不允许拖动）
            val max = 1000
            val prog = if (dur > 0) ((pos * max) / dur).toInt().coerceIn(0, max) else 0
            rv.setProgressBar(R.id.widget_progress, max, prog, false)
            rv.setTextViewText(R.id.widget_time_now, mmss(pos))
            rv.setTextViewText(R.id.widget_time_all, mmss(dur))
            rv.setOnClickPendingIntent(R.id.widget_progress, openPi)
            rv.setOnClickPendingIntent(R.id.widget_time_now, openPi)
            rv.setOnClickPendingIntent(R.id.widget_time_all, openPi)

            rv.setOnClickPendingIntent(R.id.widget_volume, action(ctx, "mute", 6))
            rv.setImageViewResource(
                R.id.widget_volume,
                if (vol == 3) R.drawable.ic_volume_mute else R.drawable.ic_volume_high
            )
            rv.setOnClickPendingIntent(R.id.widget_repeat, action(ctx, "repeat", 5))
            rv.setImageViewResource(
                R.id.widget_repeat,
                when (repeatMode) {
                    1 -> R.drawable.ic_repeat_one
                    2 -> R.drawable.ic_shuffle_on
                    else -> R.drawable.ic_repeat_off
                }
            )
        }
    }

    private fun action(ctx: Context, code: String, req: Int): PendingIntent {
        val i = Intent(ctx, AudioActionReceiver::class.java).setAction(code)
        return PendingIntent.getBroadcast(
            ctx, 100 + req, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** 封面：优先 App 内自定义封面，再退回内嵌封面；一律裁成正圆，没有封面就用圆形占位图 */
    private fun cover(ctx: Context, path: String?, kind: Int): Bitmap? {
        val tick = try { AudioHub.coverTick } catch (_: Throwable) { 0 }
        val key = "${path ?: "none"}#$kind#$tick"
        if (coverCache.containsKey(key)) return coverCache[key]
        val raw = if (path == null) null else try { AudioHub.coverBitmap(ctx, path, 256) } catch (_: Throwable) { null }
        val out = if (raw != null) round(raw, 0.5f) else placeholder(ctx)
        coverCache[key] = out
        if (coverCache.size > 24) {
            coverCache.keys.take(8).forEach { coverCache.remove(it) }
        }
        return out
    }

    /** 没封面时的圆形占位：浅蓝圆 + 音符，和卡片圆角一致，不会出现方块 */
    private fun placeholder(ctx: Context): Bitmap? {
        val key = "placeholder"
        if (coverCache.containsKey(key)) return coverCache[key]
        val out = try {
            val size = 128
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val d = androidx.core.content.ContextCompat.getDrawable(ctx, R.drawable.ic_cover_default)?.mutate()
            d?.setBounds(0, 0, size, size)
            d?.draw(c)
            round(bmp, 0.5f)
        } catch (_: Throwable) {
            null
        }
        coverCache[key] = out
        return out
    }

    /** 只刷进度条和时间：不碰按钮的点击目标，播放中每秒推一次也不会打断点击 */
    fun updateProgress(ctx: Context) {
        try {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = try {
                mgr.getAppWidgetIds(ComponentName(ctx, AudioWidgetProvider::class.java))
            } catch (_: Throwable) { IntArray(0) }
            if (ids.isEmpty()) return
            val pos = try { AudioHub.livePosition() } catch (_: Throwable) { 0L }
            val dur = try { AudioHub.liveDuration() } catch (_: Throwable) { 0L }
            val prog = if (dur > 0) ((pos * 1000) / dur).toInt().coerceIn(0, 1000) else 0
            val rv = RemoteViews(ctx.packageName, R.layout.widget_media)
            rv.setProgressBar(R.id.widget_progress, 1000, prog, false)
            rv.setTextViewText(R.id.widget_time_now, mmss(pos))
            rv.setTextViewText(R.id.widget_time_all, mmss(dur))
            mgr.partiallyUpdateAppWidget(ids, rv)
        } catch (_: Throwable) {
        }
    }

    private fun mmss(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        return String.format("%02d:%02d", total / 60, total % 60)
    }

    private fun round(src: Bitmap, fraction: Float): Bitmap {
        return try {
            val size = minOf(src.width, src.height)
            val sq = if (src.width == src.height) src
            else Bitmap.createBitmap(src, (src.width - size) / 2, (src.height - size) / 2, size, size)
            val out = Bitmap.createBitmap(sq.width, sq.height, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.shader = BitmapShader(sq, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val r = sq.width * fraction
            c.drawRoundRect(RectF(0f, 0f, sq.width.toFloat(), sq.height.toFloat()), r, r, p)
            out
        } catch (_: Throwable) {
            src
        }
    }

    fun invalidate() {
        coverCache.clear()
    }

    /** 从后台/别的进程叫醒小组件刷新（前台服务里也能用） */
    fun requestSync(ctx: Context) {
        try {
            ctx.sendBroadcast(Intent(ctx, AudioWidgetProvider::class.java).setAction(ACTION_SYNC))
            ctx.sendBroadcast(Intent(ctx, AudioWidgetSmallProvider::class.java).setAction(ACTION_SYNC))
        } catch (_: Throwable) {
        }
    }
}
