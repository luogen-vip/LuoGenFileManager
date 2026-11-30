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
import com.luogen.filehub.ui.MainActivity
import com.luogen.filehub.R
import java.io.File

/**
 * 桌面播放器小组件：随机 / 上一曲 / 播放暂停 / 下一曲 / 循环。
 * 状态全部来自 AudioHub，点击统一走 AudioActionReceiver，
 * 所以桌面小组件、通知栏、App 内播放器三处状态永远一致。
 * 没在播歌时点播放，会自动把音频分类里的歌全部排进队列开播。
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

/** 小尺寸（3×1）版本 */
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

    private val coverCache = HashMap<String, Bitmap?>()

    fun update(ctx: Context) {
        try {
            val mgr = AppWidgetManager.getInstance(ctx)
            val big = mgr.getAppWidgetIds(ComponentName(ctx, AudioWidgetProvider::class.java))
            val small = mgr.getAppWidgetIds(ComponentName(ctx, AudioWidgetSmallProvider::class.java))
            val square = mgr.getAppWidgetIds(ComponentName(ctx, AudioWidgetSquareProvider::class.java))
            if (big.isEmpty() && small.isEmpty() && square.isEmpty()) return

            val path = try { AudioHub.currentPath() } catch (_: Throwable) { null }
            val playing = try { AudioHub.playing } catch (_: Throwable) { false }
            val shuffleOn = try { AudioHub.shuffleOn } catch (_: Throwable) { false }
            val repeatMode = try { AudioHub.repeatMode } catch (_: Throwable) { 0 }
            val count = try { AudioHub.playlist.size } catch (_: Throwable) { 0 }

            val title = path?.let { File(it).name } ?: "罗根文件管家"
            val sub = when {
                path == null -> "点播放，放全部歌曲"
                playing -> "正在播放 · 共 $count 首"
                else -> "已暂停 · 共 $count 首"
            }
            val art = path?.let { cover(ctx, it) }

            if (big.isNotEmpty()) {
                val rv = RemoteViews(ctx.packageName, R.layout.widget_media)
                bind(ctx, rv, title, sub, art, playing, shuffleOn, repeatMode, kind = 0)
                mgr.updateAppWidget(big, rv)
            }
            if (small.isNotEmpty()) {
                val rv = RemoteViews(ctx.packageName, R.layout.widget_media_small)
                bind(ctx, rv, title, sub, art, playing, shuffleOn, repeatMode, kind = 1)
                mgr.updateAppWidget(small, rv)
            }
            if (square.isNotEmpty()) {
                val rv = RemoteViews(ctx.packageName, R.layout.widget_media_square)
                bind(ctx, rv, title, sub, art, playing, shuffleOn, repeatMode, kind = 2)
                mgr.updateAppWidget(square, rv)
            }
        } catch (_: Throwable) {
        }
    }

    private fun bind(
        ctx: Context,
        rv: RemoteViews,
        title: String,
        sub: String,
        art: Bitmap?,
        playing: Boolean,
        shuffleOn: Boolean,
        repeatMode: Int,
        kind: Int
    ) {
        val small = kind == 1
        rv.setTextViewText(R.id.widget_title, title)
        if (kind == 0) rv.setTextViewText(R.id.widget_sub, sub)
        if (art != null) rv.setImageViewBitmap(R.id.widget_cover, art)
        else rv.setImageViewResource(R.id.widget_cover, R.drawable.ic_cover_default)

        rv.setImageViewResource(
            R.id.widget_toggle,
            if (playing) R.drawable.ic_pause else R.drawable.ic_play
        )
        rv.setOnClickPendingIntent(R.id.widget_toggle, action(ctx, "toggle", 1))
        rv.setOnClickPendingIntent(R.id.widget_prev, action(ctx, "prev", 2))
        rv.setOnClickPendingIntent(R.id.widget_next, action(ctx, "next", 3))

        // 点封面 / 歌名：直接进 App 的播放页看封面和进度
        val open = Intent(ctx, MainActivity::class.java)
            .putExtra("open_audio", true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val openPi = PendingIntent.getActivity(
            ctx, 21, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        rv.setOnClickPendingIntent(R.id.widget_cover, openPi)
        rv.setOnClickPendingIntent(R.id.widget_title, openPi)

        if (kind == 0) {
            rv.setOnClickPendingIntent(R.id.widget_volume, action(ctx, "volume", 6))
            rv.setImageViewResource(
                R.id.widget_volume,
                when (try { AudioHub.volumeLevel() } catch (_: Throwable) { 0 }) {
                    1 -> R.drawable.ic_volume_mid
                    2 -> R.drawable.ic_volume_low
                    3 -> R.drawable.ic_volume_mute
                    else -> R.drawable.ic_volume_high
                }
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

    /** 封面：优先 App 里设置的自定义封面，再退回音频内嵌封面；圆角裁一下 */
    private fun cover(ctx: Context, path: String): Bitmap? {
        if (coverCache.containsKey(path)) return coverCache[path]
        val raw = try { AudioHub.coverBitmap(ctx, path, 320) } catch (_: Throwable) { null }
        val out = raw?.let { round(it, 26f) }
        coverCache[path] = out
        if (coverCache.size > 10) {
            coverCache.keys.take(3).forEach { coverCache.remove(it) }
        }
        return out
    }

    private fun round(src: Bitmap, radius: Float): Bitmap {
        return try {
            val size = minOf(src.width, src.height)
            val sq = if (src.width == src.height) src
            else Bitmap.createBitmap(src, (src.width - size) / 2, (src.height - size) / 2, size, size)
            val out = Bitmap.createBitmap(sq.width, sq.height, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.shader = BitmapShader(sq, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            c.drawRoundRect(RectF(0f, 0f, sq.width.toFloat(), sq.height.toFloat()), radius, radius, p)
            out
        } catch (_: Throwable) {
            src
        }
    }

    /** 换封面后清缓存，让下一次刷新用新图 */
    fun invalidate() {
        coverCache.clear()
    }
}
