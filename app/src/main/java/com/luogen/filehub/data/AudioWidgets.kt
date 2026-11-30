package com.luogen.filehub.data

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.View
import android.widget.RemoteViews
import com.luogen.filehub.ui.MainActivity
import com.luogen.filehub.R
import java.io.File

/**
 * 桌面播放器小组件：上一曲 / 播放暂停 / 下一曲 / 随机 / 循环。
 * 状态全部取自 AudioHub，点击走同一个 AudioActionReceiver，
 * 所以小组件、系统通知、App 内播放器三处永远同步。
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
            if (big.isEmpty() && small.isEmpty()) return
            val path = try { AudioHub.currentPath() } catch (_: Throwable) { null }
            val title = path?.let { File(it).name } ?: "罗根文件管家"
            val sub = when {
                path == null -> "还没有播放"
                AudioHub.playing -> "正在播放 · 罗根文件管家"
                else -> "已暂停 · 罗根文件管家"
            }
            val art = path?.let { cover(ctx, it) }
            val shuffleOn = try { AudioHub.shuffleOn } catch (_: Throwable) { false }
            val repeatMode = try { AudioHub.repeatMode } catch (_: Throwable) { 0 }

            if (big.isNotEmpty()) {
                val rv = RemoteViews(ctx.packageName, R.layout.widget_media)
                bind(ctx, rv, title, sub, art, shuffleOn, repeatMode, small = false)
                mgr.updateAppWidget(big, rv)
            }
            if (small.isNotEmpty()) {
                val rv = RemoteViews(ctx.packageName, R.layout.widget_media_small)
                bind(ctx, rv, title, sub, art, shuffleOn, repeatMode, small = true)
                mgr.updateAppWidget(small, rv)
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
        shuffleOn: Boolean,
        repeatMode: Int,
        small: Boolean
    ) {
        rv.setTextViewText(R.id.widget_title, title)
        if (!small) rv.setTextViewText(R.id.widget_sub, sub)
        if (art != null) rv.setImageViewBitmap(R.id.widget_cover, art)
        else rv.setImageViewResource(R.id.widget_cover, R.drawable.ic_cover_placeholder)

        rv.setImageViewResource(
            R.id.widget_toggle,
            if (try { AudioHub.playing } catch (_: Throwable) { false })
                android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        )

        rv.setOnClickPendingIntent(R.id.widget_toggle, action(ctx, "toggle", 1))
        rv.setOnClickPendingIntent(R.id.widget_prev, action(ctx, "prev", 2))
        rv.setOnClickPendingIntent(R.id.widget_next, action(ctx, "next", 3))

        // 点封面/标题直接进 App 的播放页
        val open = Intent(ctx, MainActivity::class.java)
            .putExtra("open_audio", true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        rv.setOnClickPendingIntent(
            R.id.widget_cover,
            PendingIntent.getActivity(ctx, 21, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        )
        rv.setOnClickPendingIntent(
            R.id.widget_title,
            PendingIntent.getActivity(ctx, 22, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        )

        if (!small) {
            rv.setOnClickPendingIntent(R.id.widget_shuffle, action(ctx, "shuffle", 4))
            rv.setOnClickPendingIntent(R.id.widget_repeat, action(ctx, "repeat", 5))
            rv.setViewVisibility(
                R.id.widget_shuffle,
                if (shuffleOn) View.VISIBLE else View.VISIBLE
            )
            // 开了的状态换成实心一点的图标，一眼能看出来
            rv.setImageViewResource(
                R.id.widget_shuffle,
                if (shuffleOn) android.R.drawable.ic_menu_compass else android.R.drawable.ic_menu_sort_by_size
            )
            rv.setImageViewResource(
                R.id.widget_repeat,
                when (repeatMode) {
                    1 -> android.R.drawable.ic_menu_revert      // 单曲循环
                    2 -> android.R.drawable.ic_menu_sort_by_size // 随机
                    else -> android.R.drawable.ic_menu_rotate    // 顺序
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

    /** 封面：从音频文件里取内嵌封面，取不到返回 null（界面显示默认封面） */
    private fun cover(ctx: Context, path: String): Bitmap? {
        coverCache[path]?.let { return it }
        if (coverCache.containsKey(path)) return null
        var bmp: Bitmap? = null
        try {
            val mmr = android.media.MediaMetadataRetriever()
            mmr.setDataSource(path)
            bmp = mmr.embeddedPicture?.let { bytes ->
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
            mmr.release()
        } catch (_: Throwable) {
        }
        val scaled = try {
            bmp?.let { b ->
                val max = 320
                if (b.width > max || b.height > max) {
                    val r = max.toFloat() / maxOf(b.width, b.height)
                    Bitmap.createScaledBitmap(b, (b.width * r).toInt(), (b.height * r).toInt(), true)
                } else b
            }
        } catch (_: Throwable) { bmp }
        coverCache[path] = scaled
        if (coverCache.size > 12) {
            coverCache.keys.take(4).forEach { coverCache.remove(it) }
        }
        return scaled
    }
}
