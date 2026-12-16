package com.luogen.filehub.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.MediaMetadataRetriever
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.util.LruCache
import android.widget.RemoteViews
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.luogen.filehub.ui.MainActivity
import com.luogen.filehub.R
import org.json.JSONArray
import java.io.File

/**
 * 全局唯一的音频播放器：Activity 重建 / 返回 / 切小窗 / 后台都不会重建播放器，
 * 并由前台服务 + 通知栏控制播放。
 */
object AudioHub {
    private var player: ExoPlayer? = null
    private var session: MediaSession? = null
    private var appCtx: Context? = null

    /** 封面内存缓存：返回播放页/迷你条时先拿这张，绝不先闪默认图再等解码。
     *  key 里带 coverTick，换封面会自然失效；按 Bitmap 字节数计，最多约 12MB。 */
    private val coverCache = object : LruCache<String, Bitmap>(12 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.byteCount / 1024).coerceAtLeast(1)
    }

    private fun coverKey(path: String, max: Int): String =
        coverIdentity(path) + "|" + max + "|" + coverTick

    /** 只读内存缓存，必须在主线程/组合期间同步调用；不读磁盘、不阻塞返回。 */
    fun peekCover(path: String, max: Int = 512): Bitmap? = try { coverCache.get(coverKey(path, max)) } catch (_: Throwable) { null }

    private val coverLoading = HashSet<String>()

    /** 后台解码封面，成功后再回主线程刷新通知/媒体会话；解码失败就不回调，避免反复重试 */
    fun preloadCover(path: String, max: Int = 512, onReady: () -> Unit = {}) {
        val c = appCtx ?: return
        val key = coverKey(path, max)
        if (peekCover(path, max) != null) { onReady(); return }
        synchronized(coverLoading) { if (!coverLoading.add(key)) return }
        Thread {
            val bmp = try { coverBitmap(c, path, max) } catch (_: Throwable) { null }
            synchronized(coverLoading) { coverLoading.remove(key) }
            if (bmp != null) {
                android.os.Handler(android.os.Looper.getMainLooper()).post { onReady() }
            }
        }.start()
    }

    private fun cacheCover(key: String, bmp: Bitmap?) {
        if (bmp == null) return
        try { coverCache.put(key, bmp) } catch (_: Throwable) {}
    }

    // 播放队列：会用 mutableState 暴露给界面，加入/删除歌曲后列表立刻刷新
    var playlist by mutableStateOf<List<String>>(emptyList())
        private set
    var index by mutableStateOf(0)
        private set
    var playing by mutableStateOf(false)
    /** 真正“暂停”的那首歌（按路径记，不按位置），删掉它就不会把暂停标记挪到别的歌上 */
    var pausedAt by mutableStateOf<String?>(null)
        private set
    var position by mutableStateOf(0L)
        private set
    var duration by mutableStateOf(0L)
        private set
    /** 封面变化计数，界面靠它立刻刷新 */
    var coverTick by mutableStateOf(0)
        private set
    var shuffleOn by mutableStateOf(false)
        private set
    var repeatMode by mutableStateOf(0)
        private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var startedService = false
    private var restored = false
    /** 小组件状态签名 + 心跳：切歌/换封面后，桌面卡片立刻跟着变 */
    private var widgetSig = ""
    private var widgetBeat: android.os.Handler? = null
    private var widgetRunning = false

    private fun audioSp(): android.content.SharedPreferences? =
        appCtx?.getSharedPreferences("lgfm_audio_state", Context.MODE_PRIVATE)

    /** 把队列/曲目/进度写盘：进程被系统杀掉后还能恢复 */
    private fun saveState() {
        val sp = audioSp() ?: return
        try {
            sp.edit()
                .putString("queue", JSONArray(playlist).toString())
                .putString("queuePlay", JSONArray(playPaths).toString())
                .putInt("index", index)
                .putLong("pos", player?.currentPosition ?: position)
                .putBoolean("playing", player?.isPlaying == true)
                .putInt("repeat", repeatMode)
                .putString("pausedPath", pausedAt ?: "")
                .apply()
        } catch (_: Throwable) {}
    }

    private fun clearSavedState() {
        try { audioSp()?.edit()?.clear()?.apply() } catch (_: Throwable) {}
    }

    /** 进程重建时把上次的队列接回来；被杀前正在播就自动续播 */
    private fun restoreState(p: ExoPlayer) {
        if (restored) return
        restored = true
        val sp = audioSp() ?: return
        val arr = try { JSONArray(sp.getString("queue", "[]") ?: "[]") } catch (_: Throwable) { JSONArray() }
        if (arr.length() == 0) return
        val q = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val path = arr.optString(i, "")
            if (path.isNotEmpty() && File(path).exists()) q.add(path)
        }
        if (q.isEmpty()) return
        // 队列里的 lgxa 要接回去，必须放它的解包副本；只有名字没有可播副本时现场解一次
        val qpArr = try { JSONArray(sp.getString("queuePlay", "[]") ?: "[]") } catch (_: Throwable) { JSONArray() }
        val qp = ArrayList<String>()
        for (i in 0 until qpArr.length()) {
            val path = qpArr.optString(i, "")
            if (path.isNotEmpty() && File(path).exists()) qp.add(path) else qp.add("")
        }
        playPaths = if (qp.size == q.size && qp.all { it.isNotEmpty() }) qp else q.map { path ->
            val f = File(path)
            try {
                if (Lgx.isLgx(f)) (appCtx?.let { Lgx.extract(it, f)?.absolutePath }) ?: "" else path
            } catch (_: Throwable) { path }
        }
        // 有一条解不开就整条剔除，保证 playlist 与播放器条目一一对应
        val keep = q.indices.filter { playPaths[it].isNotEmpty() }.toList()
        if (keep.isEmpty()) return
        val q2 = keep.map { q[it] }
        val qp2 = keep.map { playPaths[it] }
        playlist = q2
        playPaths = qp2
        index = sp.getInt("index", 0).coerceIn(0, q2.lastIndex)
        repeatMode = sp.getInt("repeat", 0).coerceIn(0, 2)
        shuffleOn = repeatMode == 2
        applyRepeat(p)
        // 必须在 prepare() 之前把 playWhenReady 关掉：ExoPlayer 默认是 true，
        // 先 prepare 再关会有一小段时间真的开始解码/出声，正是“重开 App 自动播”的根因。
        p.playWhenReady = false
        qp2.forEach { path -> p.addMediaItem(MediaItem.fromUri(Uri.fromFile(File(path)))) }
        p.seekTo(index, sp.getLong("pos", 0L).coerceAtLeast(0L))
        p.prepare()
        p.pause()
        playing = false
        val pp = sp.getString("pausedPath", "") ?: ""
        pausedAt = if (pp.isNotEmpty() && playlist.contains(pp)) pp else playlist.getOrNull(index)
        // 不在这里拉起前台服务：要等用户自己点播放/通知栏播放再拉起
        pushState()
    }

    fun currentPath(): String? = playlist.getOrNull(index)

    /** 版权加密 / 明显放不了的音频：队列里要跳过，别让播放器卡在 0:00 */
    private fun locked(p: String): Boolean = try {
        val f = File(p)
        f.length() > 0 && DrmAudio.probe(f.name, f)?.locked == true
    } catch (_: Throwable) { false }

    /** 同一次跳过可能同时触发“切换”和“解码错误”，提示只报一次 */
    private var lastSkipPath = ""
    private var lastSkipAt = 0L

    /** 同一个播放列表只提醒一次“队列里有 N 首打不开”；点了别的歌不再反复弹 */
    private var lastQueueWarnKey = ""
    /** 连续跳过的坏文件数：达到队列长度说明整队都坏了，必须停，不能在循环模式里无限重试 */
    private var skipFailStreak = 0

    private fun skipToast(path: String, msg: String) {
        val now = System.currentTimeMillis()
        if (path == lastSkipPath && now - lastSkipAt < 3500) return
        lastSkipPath = path
        lastSkipAt = now
        toastMain(msg)
    }

    private fun toastMain(msg: String) {
        val c = appCtx ?: return
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            try { android.widget.Toast.makeText(c, msg, android.widget.Toast.LENGTH_SHORT).show() } catch (_: Throwable) {}
        }
    }

    private fun titleOf(path: String): String = try { Lgx.displayName(File(path)) } catch (_: Throwable) { File(path).name }

    /** 遇到播放错误（加密壳/文件损坏）后，手动上一首下一首也要能出声 */
    private fun revive(p: ExoPlayer) {
        try {
            if (p.playerError != null) p.prepare()
            if (p.playbackState == Player.STATE_IDLE) p.prepare()
        } catch (_: Throwable) {}
    }

    /** 小组件进度条用：播放器活着就取播放器里的实时位置，别等界面 tick */
    fun livePosition(): Long = try { player?.currentPosition ?: position } catch (_: Throwable) { position }

    fun liveDuration(): Long = try { player?.duration?.coerceAtLeast(0L) ?: duration } catch (_: Throwable) { duration }

    /** 封面/标记的稳定身份：罗根容器一律归到“容器本体”，普通文件就是自己 */
    fun coverIdentity(path: String): String = try {
        Lgx.containerOf(path)
    } catch (_: Throwable) { path }

    /** 封面文件名后缀：用 SHA-256 前 8 字节，避免 hashCode 撞车 */
    fun coverFileTag(identity: String): String = try {
        java.security.MessageDigest.getInstance("SHA-256")
            .digest(identity.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
    } catch (_: Throwable) { Integer.toHexString(identity.hashCode()) }

    fun notifyCoverChanged() {
        coverTick++
        AudioWidgets.invalidate()
        pushState()
        refreshNotification()
    }

    /** 先取用户自定义封面，再退回歌曲内嵌封面；罗根容器要解开才能读内嵌封面 */
    fun coverBitmap(ctx: Context, path: String, max: Int = 512): Bitmap? {
        val key = coverKey(path, max)
        coverCache.get(key)?.let { return it }
        fun readCustom(p: String): Bitmap? {
            val custom = Prefs.coverFor(p) ?: return null
            if (!File(custom).exists()) return null
            return try {
                // 自定义封面可能是相机原图（8000×6000），不能只看 inSampleSize=2 就解：
                // 先量尺寸再算采样，封面最大 512 就够，绝不按原图申请两百多兆
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(custom, bounds)
                var sample = 1
                while ((bounds.outWidth / sample) > 1024 || (bounds.outHeight / sample) > 1024) sample *= 2
                BitmapFactory.decodeFile(custom, BitmapFactory.Options().apply { inSampleSize = sample })
            } catch (o: OutOfMemoryError) { null } catch (_: Throwable) { null }
        }
        readCustom(path)?.let { cacheCover(key, it); return it }
        // 容器解包副本的路径会变（缓存重建）：按稳定身份、容器本体各再找一次
        try {
            val identity = coverIdentity(path)
            if (identity != path) readCustom(identity)?.let { cacheCover(key, it); return it }
            val container = Lgx.containerOf(path)
            if (container != path && container != identity) readCustom(container)?.let { cacheCover(key, it); return it }
        } catch (_: Throwable) {}
        val lf = File(path)
        var real = path
        val isLgx = try { Lgx.isLgx(lf) } catch (_: Throwable) { false }
        if (isLgx) {
            Lgx.extract(ctx, lf)?.let { real = it.absolutePath }
            readCustom(real)?.let { cacheCover(key, it); return it }
        }
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(real)
            val art = mmr.embeddedPicture
            val bmp = if (art != null && art.isNotEmpty()) BitmapFactory.decodeByteArray(art, 0, art.size) else null
            cacheCover(key, bmp)
            bmp
        } catch (_: Throwable) { null } finally {
            try { mmr.release() } catch (_: Throwable) {}
        }
    }

    fun ensure(ctx: Context): ExoPlayer {
        appCtx = ctx.applicationContext
        player?.let { return it }
        val p = ExoPlayer.Builder(ctx.applicationContext).build()
        // 拔耳机/蓝牙断开时应自动暂停，而不是突然外放
        try { p.setHandleAudioBecomingNoisy(true) } catch (_: Throwable) {}
        // 正确处理音频焦点：别的应用抢声音时暂停，回来点播放能重新拿到焦点继续
        try {
            p.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true
            )
        } catch (_: Throwable) {}
        p.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                // 切歌 / seek 的一瞬间 ExoPlayer 会短暂 isPlaying=false，
                // 但只要 playWhenReady 还是 true、也没播完，就不是“暂停”，
                // 这里继续按播放中算，卡片不会闪一下“已暂停”。
                // 用户刚点播放时播放器可能还在 IDLE/BUFFERING，别让按钮先闪回“播放中”状态；
                // 只要 playWhenReady 还是 true 且没播完，就按播放中算。暂停时 playWhenReady=false，立刻变灰。
                playing = if (isPlaying) {
                    true
                } else {
                    p.playWhenReady && p.playbackState != Player.STATE_ENDED
                }
                saveState()
                pushState()
                refreshNotification()
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) {
                    // 有文件真正进入 READY，说明队列里还有能播的，连续失败计数归零
                    skipFailStreak = 0
                    val cur = currentPath()
                    val pd = p.duration.coerceAtLeast(0)
                    // AMR/部分短音频在 READY 这一刻 duration 还是 TIME_UNSET，几十毫秒后才会补上。
                    // 这里只做“补时长”，绝不再拿 duration=0 去判断文件坏了：
                    // 真的坏文件会走 onPlayerError 自动跳过，正常能播的文件不能误报成 0:00/损坏。
                    duration = if (pd > 0L) pd
                    else if (cur != null) com.luogen.filehub.data.AudioBridge.durationMs(File(cur))
                    else 0L
                }
                pushState()
                refreshNotification()
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                // 加密壳、坏文件、只有几字节的假音频：都别停在 0:00，能跳就跳到下一首
                val cur = currentPath() ?: return
                val isLocked = locked(cur)
                // 暂停/只恢复队列时预加载出错，不代表用户要播：安静停住，不跳不播。
                if (!p.playWhenReady) {
                    playing = false
                    pausedAt = cur
                    position = 0
                    duration = 0
                    pushState()
                    refreshNotification()
                    return
                }

                fun stopOnFailure() {
                    playing = false
                    pausedAt = cur
                    position = 0
                    duration = 0
                    pushState()
                    refreshNotification()
                    toastMain(if (isLocked) "《${titleOf(cur)}》是加密音频，播不了"
                    else "《${titleOf(cur)}》播放失败：文件可能损坏或不是真正的音频")
                }

                fun skipNow(): Boolean {
                    val n = try { p.mediaItemCount } catch (_: Throwable) { 0 }
                    val ci = try { p.currentMediaItemIndex } catch (_: Throwable) { 0 }
                    val repeatAll = try {
                        p.repeatMode == Player.REPEAT_MODE_ALL || repeatMode == 2
                    } catch (_: Throwable) { repeatMode == 2 }
                    // hasNextMediaItem 在单曲循环/列表循环时也会返回 true，可能又指回当前坏条目。
                    // 这里显式算目标索引，确保每次跳过都真的往前走。
                    val hasNext = n > 1 && (ci < n - 1 || repeatAll)
                    if (!hasNext) return false
                    skipFailStreak++
                    if (skipFailStreak >= n) return false
                    val target = if (ci < n - 1) ci + 1 else 0
                    skipToast(cur, if (isLocked) "《${titleOf(cur)}》是加密音频，已跳过"
                    else "《${titleOf(cur)}》播放失败，已跳过")
                    try {
                        p.seekTo(target, 0)
                        playing = true
                        revive(p)
                        p.play()
                    } catch (_: Throwable) {}
                    return true
                }

                fun trySkip(attempt: Int) {
                    // 先真的尝试前进；单曲循环/列表循环不会再原地重试同一个坏条目。
                    if (skipNow()) return
                    // 队列是“先出声、后台再补”的：第一首刚报错时，后面的条目可能还没 add 完。
                    // 等一下再判断，别因为这一瞬间只有 1 个 item 就停在坏文件上不动。
                    if (attempt < 2 && p.mediaItemCount <= 1 && playlist.size > 1) {
                        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                            if (!p.playWhenReady || currentPath() != cur) return@postDelayed
                            trySkip(attempt + 1)
                        }, 600L * (attempt + 1))
                        return
                    }
                    stopOnFailure()
                }
                trySkip(0)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                // 顺序播/自动续播刚好落到加密文件：立刻跳过并发一条提示（只提示这一首是谁）
                val nowPath = currentPath()
                if (p.playWhenReady && nowPath != null && locked(nowPath) && reason != Player.MEDIA_ITEM_TRANSITION_REASON_SEEK) {
                    val name = titleOf(nowPath)
                    val n = p.mediaItemCount
                    var target = (p.currentMediaItemIndex + 1) % n.coerceAtLeast(1)
                    var guard = 0
                    var found = false
                    while (guard++ < n) {
                        if (!locked(playlist.getOrNull(target).orEmpty())) { found = true; break }
                        target = (target + 1) % n
                    }
                    skipToast(nowPath, "《$name》是加密音频，已跳过")
                    // 别在播放器回调里直接 seek，丢到主线程下一拍处理更稳
                    val tt = target
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        if (found) {
                            try {
                                p.seekTo(tt, 0)
                                revive(p)
                                p.play()
                            } catch (_: Throwable) {}
                        }
                    }
                    return
                }
                index = p.currentMediaItemIndex.coerceAtLeast(0)
                val pd = p.duration.coerceAtLeast(0)
                duration = if (pd > 0L) pd else nowPath?.let { com.luogen.filehub.data.AudioBridge.durationMs(File(it)) } ?: 0L
                position = 0
                saveState()
                pushState()
                refreshNotification()
            }
        })
        applyRepeat(p)
        player = p
        if (session == null) {
            val s = MediaSession(ctx.applicationContext, "LuoGenFileManager")
            s.setCallback(object : MediaSession.Callback() {
                override fun onPlay() { player?.play() }
                override fun onPause() { player?.pause() }
                override fun onSkipToNext() { next() }
                override fun onSkipToPrevious() { prev() }
                override fun onSeekTo(pos: Long) { seekTo(pos) }
                override fun onStop() {
                    // 系统/其他应用抢走媒体控制时只暂停，绝不清空队列，回来还能接着播
                    pausedAt = currentPath()
                    player?.pause()
                    pushState()
                    refreshNotification()
                }
            })
            s.isActive = true
            session = s
        }
        restoreState(p)
        pushState()
        startWidgetBeat()
        return p
    }

    private var playGen = 0

    /**
     * 播放：解包、探测加密、读文件都存在 IO 线程里做，界面线程只负责最后换队列。
     * 以前这些事全在主线程，队列里多几个 .lgxa 就会“点了没反应 / 返回卡死”。
     */
    /** 与 playlist 一一对应的可播放路径：lgxa 放解包副本，普通文件放自己 */
    private var playPaths: List<String> = emptyList()

    private fun resolveOne(path: String, app: Context): String? = try {
        val f = File(path)
        val real = if (Lgx.isLgx(f)) Lgx.extract(app, f) else f
        when {
            real == null -> null
            // 几字节/几十 KB 的假音频先按容器/轨道/解码器验一遍；正常大文件不在这里读头，
            // 避免为了点一首歌反而多等一次 MediaExtractor。真坏的大文件由播放错误自动跳过。
            real.length() < 65536L && com.luogen.filehub.data.AudioBridge.reason(real) != null -> null
            com.luogen.filehub.data.AudioBridge.hardBlocked(real) -> null
            else -> com.luogen.filehub.data.AudioBridge.prepare(app, real).absolutePath
        }
    } catch (_: Throwable) { null }

    /**
     * 点哪首就播哪首：
     * 1) 队列（界面）立刻一次到位，点的那首置顶，完整列表马上出现；
     * 2) 只解「点的那一首」，解完立刻出声——绝不拿列表里别的歌顶替，也不按下标兜底；
     * 3) 其余条目后台解析后按顺序追加到播放器，不打断正在响的这一首。
     */
    fun play(rawList: List<String>, i: Int, ctx: Context) {
        skipFailStreak = 0
        if (rawList.isEmpty()) return
        val app = ctx.applicationContext
        val gen = ++playGen
        val idx = i.coerceIn(0, rawList.lastIndex)
        val clicked = rawList[idx]
        val display = listOf(clicked) + rawList.filterIndexed { k, _ -> k != idx }

        // 先把界面切到点的那首、完整队列一次显示（不是先一首、过会再补）
        playlist = display
        playPaths = emptyList()
        index = 0
        pausedAt = null
        pushState()

        scope.launch {
            // 队列提示按“用户点的这一整个列表”去重，而不是按过滤/重排后的 effective：
            // 同一列表点正常歌、点坏歌，都不能反复弹“队列里有 N 首打不开”。
            val queueKeyBase = display.map { com.luogen.filehub.data.Lgx.containerOf(it) }
                .toSortedSet().joinToString("\u0000")
            var first: String? = resolveOne(clicked, app)
            var effective = display
            if (gen != playGen) return@launch
            if (first?.let { File(it).isFile } != true) {
                // 点的这首放不了（0 字节 / 几字节假音频 / 没有音频轨）：自动找队列里下一首能播的
                val rest0 = display.drop(1)
                var altIdx = -1
                var altPath: String? = null
                for (k in rest0.indices) {
                    val r = resolveOne(rest0[k], app)
                    if (r != null && File(r).isFile) { altIdx = k; altPath = r; break }
                }
                if (altPath != null) {
                    effective = listOf(rest0[altIdx]) + rest0.filterIndexed { k, _ -> k != altIdx }
                    first = altPath
                    toastMain("《${Lgx.displayName(File(clicked))}》放不了，已跳到下一首")
                } else {
                    withContext(kotlinx.coroutines.Dispatchers.Main) {
                        if (gen != playGen) return@withContext
                        val old = player
                        try { old?.stop(); old?.clearMediaItems() } catch (_: Throwable) {}
                        playing = false
                        position = 0; duration = 0
                        pushState(); refreshNotification()
                        toastMain("《${Lgx.displayName(File(clicked))}》放不了：格式不支持或文件已损坏（可分享出去转码）")
                    }
                    return@launch
                }
            }
            val firstPath = first ?: return@launch
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                if (gen != playGen) return@withContext
                startPlayFirst(effective, firstPath, ctx)
            }
            if (effective.size <= 1) return@launch

            val rest = effective.drop(1)
            val resolvedRest = rest.map { resolveOne(it, app) }
            val keepRest = resolvedRest.indices.filter { resolvedRest[it]?.let { r -> File(r).isFile } == true }
            val newDisplay = listOf(effective.first()) + keepRest.map { rest[it] }
            val newPlay = listOf(firstPath) + keepRest.map { resolvedRest[it]!! }
            val broken = rest.size - keepRest.size
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                if (gen != playGen) return@withContext
                val p = player ?: return@withContext
                if (p.mediaItemCount != 1) return@withContext
                playlist = newDisplay
                playPaths = newPlay
                index = 0
                if (newPlay.size > 1) {
                    p.addMediaItems(newPlay.drop(1).map { MediaItem.fromUri(Uri.fromFile(File(it))) })
                }
                applyRepeat(p)
                if (broken > 0) {
                    // 同一个列表点来点去只提示一次；列表里加了新歌、换了列表才重新提示
                    if (queueKeyBase != lastQueueWarnKey) {
                        lastQueueWarnKey = queueKeyBase
                        toastMain("队列里有 $broken 首打不开（格式不支持或文件损坏），已跳过")
                    }
                }
                saveState(); pushState(); refreshNotification()
            }
        }
    }

    /** 只把「点的那一首」放进播放器、立刻出声；队列其余条目稍后按顺序追加 */
    private fun startPlayFirst(display: List<String>, first: String, ctx: Context) {
        val p = ensure(ctx)
        playlist = display
        playPaths = listOf(first)
        index = 0
        p.pause()
        p.clearMediaItems()
        p.addMediaItem(MediaItem.fromUri(Uri.fromFile(File(first))))
        applyRepeat(p)
        p.prepare()
        p.seekTo(0, 0)
        p.playWhenReady = true
        playing = true
        pausedAt = null
        saveState()
        pushState()
        startForegroundService()
        refreshNotification()
    }

    private fun resolvePaths(paths: List<String>, ctx: Context): List<String> = paths.map { p ->
        try {
            val f = File(p)
            if (Lgx.isLgx(f)) Lgx.extract(ctx, f)?.absolutePath ?: p else p
        } catch (_: Throwable) { p }
    }

    /** 从头重播当前这首：用户再点一次同一首歌就是想要“重新开始” */
    fun restart() {
        val p = player ?: return
        try {
            p.pause()
            p.seekTo(0L)
            if (p.playbackState == Player.STATE_IDLE) p.prepare()
            p.play()
        } catch (_: Throwable) {}
        position = 0
        playing = true
        pausedAt = null
        saveState()
        pushState()
        startForegroundService()
        refreshNotification()
    }

    /** 桌面小组件/通知栏在“还没选歌”时点播放：把音频分类里的歌全部排进队列直接开播 */
    fun playAllAudio(ctx: Context) {
        appCtx = ctx.applicationContext
        val target = appCtx ?: return
        Thread {
            try {
                val repo = FileRepo(target)
                val list = repo.audios()
                    .filter { it.path.isNotEmpty() && File(it.path).isFile }
                    .sortedBy { it.name.lowercase() }
                    .map { it.path }
                if (list.isEmpty()) return@Thread
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    play(list, 0, target)
                }
            } catch (_: Throwable) {
            }
        }.start()
    }

    fun toggle() {
        // 队列是空的：先自动装载全部音频，再按播放
        if (playlist.isEmpty()) {
            playAllAudio(appCtx ?: return)
            return
        }
        val p = ensure(appCtx ?: return)
        if (playing) {
            pausedAt = currentPath()
            playing = false
            p.pause()
        } else {
            // 队列被系统清掉/播放器进过 ENDED 时，按当前列表原地重建再播，不能点了没反应
            if (p.mediaItemCount == 0 && playlist.isNotEmpty()) {
                val src = if (playPaths.size == playlist.size) playPaths else playlist
                src.forEach { path -> p.addMediaItem(MediaItem.fromUri(Uri.fromFile(File(path)))) }
                p.seekTo(index.coerceIn(0, playlist.size - 1), 0)
                p.prepare()
            } else if (p.playbackState == Player.STATE_IDLE) {
                // 被系统回收/stop 过的播放器停在这里，直接 play() 不会出声
                try { p.prepare() } catch (_: Throwable) {}
            } else if (p.playbackState == Player.STATE_ENDED) {
                p.seekTo(p.currentMediaItemIndex.coerceAtLeast(0), 0)
                p.prepare()
            }
            pausedAt = null
            playing = true
            p.play()
            startForegroundService()
        }
        saveState()
        pushState()
        refreshNotification()
    }

    /**
     * 从列表点进播放页时用：同一首歌如果只是被暂停了，就接着放；
     * 播放器进过 IDLE（后台被清理）也先 prepare，保证“点一下就出声”。
     */
    fun ensurePlaying(ctx: Context) {
        val p = ensure(ctx)
        try {
            revive(p)
            if (p.playbackState == Player.STATE_IDLE) p.prepare()
            p.playWhenReady = true
            playing = true
            p.play()
            pausedAt = null
        } catch (_: Throwable) {}
        saveState()
        pushState()
        startForegroundService()
        refreshNotification()
    }

    /** 用户把 App 从最近任务里划掉：停掉后台播放，但保留队列和进度，重新打开不自动播 */
    fun pauseForTaskRemoval() {
        val cur = currentPath()
        try { if (player?.isPlaying == true) player?.pause() } catch (_: Throwable) {}
        playing = false
        if (cur != null) pausedAt = cur
        saveState()
        pushState()
        refreshNotification()
    }

    /**
     * 从桌面图标重新进入 App。
     *
     * 这里只能处理“看起来还在播、实际已经停住”的残留状态；用户按 Home 后音乐仍在正常播放，
     * 再点图标回来绝不能把正在响的歌按停。真正由用户手动暂停、或从最近任务划掉 App 时，
     * pauseForTaskRemoval() 已经会把播放停掉，本方法不再二次暂停。
     */
    fun pauseForLauncherOpen() {
        val p = player ?: return
        // 正在出声就是正在播：不能只看 playWhenReady，某些机型/音频焦点切换的瞬间
        // playWhenReady 会短暂为 false，误判成“上次残留的假播放”就会把音乐按停。
        val active = try {
            p.isPlaying || (p.playWhenReady && p.playbackState != Player.STATE_IDLE && p.playbackState != Player.STATE_ENDED)
        } catch (_: Throwable) { false }
        if (active) return
        val cur = currentPath() ?: return
        try { if (p.isPlaying) p.pause() } catch (_: Throwable) {}
        playing = false
        pausedAt = cur
        saveState()
        pushState()
        refreshNotification()
    }

    fun pauseForVideo() {
        pausedAt = currentPath()
        playing = false
        player?.pause()
        saveState()
        pushState()
        refreshNotification()
    }

    /** 手动下一曲：单曲循环时也要真的换到下一首，不能原地重播当前这首 */
    fun next() {
        val p = player ?: return
        val count = p.mediaItemCount
        if (count == 0) {
            playAllAudio(appCtx ?: return)
            return
        }
        val cur = p.currentMediaItemIndex.coerceIn(0, count - 1)
        if (count == 1) {
            // 只有一首时“下一曲”就从头再播这首，随机模式也一样
            p.seekTo(0, 0)
            index = 0
        } else if (shuffleOn) {
            p.seekToNextMediaItem()
            index = p.currentMediaItemIndex.coerceIn(0, count - 1)
            if (p.currentMediaItemIndex == cur) {
                var target = (0 until count).random()
                if (target == cur) target = (target + 1) % count
                p.seekTo(target, 0)
                index = target
            }
        } else {
            var target = if (cur + 1 < count) cur + 1 else 0
            // 跳过加密/坏文件，最多绕一圈；跳过的每一首都说清楚是哪一首
            var guard = 0
            var skippedName: String? = null
            while (guard++ < count && locked(playlist.getOrNull(target).orEmpty())) {
                if (skippedName == null) skippedName = titleOf(playlist[target])
                target = if (target + 1 < count) target + 1 else 0
                if (target == cur) break
            }
            if (skippedName != null) toastMain("《$skippedName》是加密音频，已跳过")
            p.seekTo(target, 0)
            // 先同步换 index：标题/封面不必等播放器 onMediaItemTransition 回调才刷新
            index = target.coerceIn(0, count - 1)
        }
        pausedAt = null
        playing = true
        revive(p)
        p.play()
        saveState()
        pushState()
        refreshNotification()
    }

    /** 手动上一曲：同样不受单曲循环影响 */
    fun prev() {
        val p = player ?: return
        val count = p.mediaItemCount
        if (count == 0) {
            playAllAudio(appCtx ?: return)
            return
        }
        val cur = p.currentMediaItemIndex.coerceIn(0, count - 1)
        if (count == 1) {
            p.seekTo(0, 0)
            index = 0
        } else if (shuffleOn) {
            p.seekToPreviousMediaItem()
            index = p.currentMediaItemIndex.coerceIn(0, count - 1)
            if (p.currentMediaItemIndex == cur) {
                var target = (0 until count).random()
                if (target == cur) target = (target + 1) % count
                p.seekTo(target, 0)
                index = target
            }
        } else {
            var target = if (cur - 1 >= 0) cur - 1 else count - 1
            var guard = 0
            var skippedName: String? = null
            while (guard++ < count && locked(playlist.getOrNull(target).orEmpty())) {
                if (skippedName == null) skippedName = titleOf(playlist[target])
                target = if (target - 1 >= 0) target - 1 else count - 1
                if (target == cur) break
            }
            if (skippedName != null) toastMain("《$skippedName》是加密音频，已跳过")
            p.seekTo(target, 0)
            index = target.coerceIn(0, count - 1)
        }
        pausedAt = null
        playing = true
        revive(p)
        p.play()
        saveState()
        pushState()
        refreshNotification()
    }

    /** 把一批音频追加到当前播放列表；队列为空时直接开始播第一首 */
    fun enqueue(rawPaths: List<String>, ctx: Context): Int {
        if (rawPaths.isEmpty()) return 0
        val p = ensure(ctx)
        if (playlist.isEmpty()) {
            play(rawPaths, 0, ctx)
            return rawPaths.size
        }
        // 身份按“容器路径”算：LGX 播放列表里存的是原容器，resolvePaths 出来的是缓存副本，
        // 直接比较路径会把同一首 LGX 每次都当成新歌；用 containerOf 归一到原容器再比。
        val existing = playlist.map { com.luogen.filehub.data.Lgx.containerOf(it) }.toSet()
        val incoming = rawPaths.filter { com.luogen.filehub.data.Lgx.containerOf(it) !in existing }
            .distinctBy { com.luogen.filehub.data.Lgx.containerOf(it) }
        if (incoming.isEmpty()) return 0
        val resolved = resolvePaths(incoming, ctx).filter { it.isNotBlank() }
        if (resolved.isEmpty()) return 0
        // 播放器队列被系统清过，先把原队列补回去再追加（补的是能直接播放的 resolved 路径）
        if (p.mediaItemCount == 0) {
            val rebuild = if (playPaths.size == playlist.size) playPaths else resolvePaths(playlist, ctx)
            rebuild.forEach { path -> p.addMediaItem(MediaItem.fromUri(Uri.fromFile(File(path)))) }
            p.seekTo(index.coerceIn(0, playlist.lastIndex), 0)
            p.prepare()
        }
        resolved.forEach { path -> p.addMediaItem(MediaItem.fromUri(Uri.fromFile(File(path)))) }
        val before = playlist.size
        playlist = playlist + incoming
        if (playPaths.size == before) playPaths = playPaths + resolved else playPaths = emptyList()
        applyRepeat()
        p.shuffleModeEnabled = shuffleOn
        saveState()
        pushState()
        refreshNotification()
        return incoming.size
    }

    /** 从播放列表删除一首；删的是当前曲目时播放器会自动切到下一首 */
    fun removeAt(pos: Int) {
        if (pos !in playlist.indices) return
        val p = player
        val removed = playlist[pos]
        playlist = playlist.toMutableList().also { it.removeAt(pos) }
        if (playPaths.size > pos) playPaths = playPaths.toMutableList().also { it.removeAt(pos) }
        if (playPaths.size != playlist.size) playPaths = emptyList()
        if (pausedAt == removed) pausedAt = null
        applyRepeat()
        if (playlist.isEmpty()) {
            p?.clearMediaItems()
            p?.stop()
            index = 0
            playing = false
            pausedAt = null
            clearSavedState()
            appCtx?.let { c ->
                NotificationManagerCompatSafe.cancel(c)
                try { c.stopService(Intent(c, AudioFgService::class.java)) } catch (_: Throwable) {}
            }
        } else {
            val cur = p?.currentMediaItemIndex ?: -1
            if (p != null) {
                if (pos == cur && !playing) {
                    // 删的就是那首“已暂停”的歌：把播放器彻底停掉，
                    // 否则它会顺势把下一首当成当前曲目，列表里就冒出一首根本没播过的“已暂停”
                    try { p.stop() } catch (_: Throwable) {}
                    try { p.clearMediaItems() } catch (_: Throwable) {}
                    index = pos.coerceIn(0, playlist.lastIndex)
                    position = 0
                    duration = 0
                } else if (pos < p.mediaItemCount) {
                    p.removeMediaItem(pos)
                    index = if (pos < cur) (cur - 1).coerceAtLeast(0) else cur
                    index = index.coerceIn(0, playlist.lastIndex)
                }
            } else {
                index = index.coerceIn(0, playlist.lastIndex)
            }
        }
        saveState()
        pushState()
        refreshNotification()
    }

    /** 从播放列表点某一首直接播放 */
    fun playQueueAt(pos: Int, ctx: Context) {
        if (pos !in playlist.indices) return
        play(playlist, pos, ctx)
    }

    fun seekTo(ms: Long) {
        player?.seekTo(ms.coerceAtLeast(0))
        position = ms.coerceAtLeast(0)
        saveState()
        pushState()
    }

    /**
     * 统一决定 ExoPlayer 的循环方式。
     * 关键点：顺序播放（0）且队列里只有一首时，一首播完不能停住，
     * 应该接着播这一首，所以这种情况下按“单曲循环”处理。
     */
    private fun applyRepeat(p: ExoPlayer? = player) {
        val pl = p ?: return
        pl.shuffleModeEnabled = repeatMode == 2
        pl.repeatMode = when {
            repeatMode == 1 -> Player.REPEAT_MODE_ONE
            repeatMode == 2 -> Player.REPEAT_MODE_ALL
            playlist.size <= 1 -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    /**
     * 顺序播放 -> 单曲循环 -> 随机播放 -> 顺序播放。
     * 不再单独放一个“列表循环”和“随机”按钮，避免用户分不清两者区别。
     */
    /** 通知栏/播放页的「随机播放」开关：开=随机，关=回到顺序 */
    fun cycleShuffle(): Boolean {
        shuffleOn = !shuffleOn
        repeatMode = if (shuffleOn) 2 else 0
        applyRepeat()
        saveState()
        pushState()
        refreshNotification()
        return shuffleOn
    }

    fun cycleRepeat(): Int {
        repeatMode = (repeatMode + 1) % 3
        shuffleOn = repeatMode == 2
        applyRepeat()
        saveState()
        pushState()
        refreshNotification()
        return repeatMode
    }

    fun tick() {
        val p = player ?: return
        // 只有真的走了 250ms 以上才写状态，避免每秒都触发整页重组（滑动时的“抽一下”）
        val np = p.currentPosition
        if (kotlin.math.abs(np - position) >= 250 || np == 0L) position = np
        val nd = p.duration.coerceAtLeast(0)
        if (nd != duration) duration = nd
    }

    fun stopAndClear() {
        player?.pause()
        // 保留播放列表与当前曲目：下次点播放还能原地续播，不会变成点了没反应
        player?.clearMediaItems()
        playing = false
        saveState()
        appCtx?.let { NotificationManagerCompatSafe.cancel(it) }
        appCtx?.let { c ->
            try { c.stopService(Intent(c, AudioFgService::class.java)) } catch (_: Throwable) {}
        }
        startedService = false
    }

    /** 把当前状态推到桌面小组件；签名没变就跳过，避免无意义的刷新 */
    private fun syncWidget(force: Boolean = false) {
        val ctx = appCtx ?: return
        val sig = "${currentPath()}|$playing|$shuffleOn|$repeatMode|$coverTick|${playlist.size}"
        if (!force && sig == widgetSig) return
        widgetSig = sig
        try { AudioWidgets.update(ctx) } catch (_: Throwable) {}
    }

    /** 心跳：状态变了才全量刷新，状态没变只推进度条（全量刷新很重，会拖慢按钮响应） */
    private fun startWidgetBeat() {
        if (widgetRunning) return
        widgetRunning = true
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        widgetBeat = h
        val tick = object : Runnable {
            override fun run() {
                if (!widgetRunning) return
                try {
                    val c = appCtx
                    if (c != null) {
                        syncWidget()
                        if (playing) AudioWidgets.updateProgress(c)
                    }
                } catch (_: Throwable) {}
                h.postDelayed(this, 1000)
            }
        }
        h.postDelayed(tick, 1000)
    }

    /** 小组件左边的音量键：点一下立刻静音，再点一下恢复出声 */
    fun toggleMute(): Int {
        val p = player ?: return 0
        if (p.volume > 0f) {
            lastVolume = p.volume
            p.volume = 0f
        } else {
            p.volume = if (lastVolume > 0f) lastVolume else 1f
        }
        widgetSig = ""
        pushState()
        refreshNotification()
        return volumeLevel()
    }

    private var lastVolume = 1f

    fun volumeLevel(): Int = when {
        player == null -> 0
        player!!.volume == 0f -> 3
        player!!.volume <= 0.3f -> 2
        player!!.volume <= 0.6f -> 1
        else -> 0
    }

    private fun pushState() {
        // 任何状态变化都顺手推一次小组件（签名相同会跳过）
        try { syncWidget() } catch (_: Throwable) {}
        val s = session ?: return
        val p = player ?: return
        try {
            val actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
                PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO or
                PlaybackState.ACTION_STOP
            val state = when {
                p.isPlaying -> PlaybackState.STATE_PLAYING
                p.playbackState == Player.STATE_BUFFERING -> PlaybackState.STATE_BUFFERING
                p.playbackState == Player.STATE_ENDED -> PlaybackState.STATE_STOPPED
                else -> PlaybackState.STATE_PAUSED
            }
            s.setPlaybackState(
                PlaybackState.Builder()
                    .setActions(actions)
                    .setState(state, p.currentPosition, if (p.isPlaying) 1f else 0f)
                    .build()
            )
            val path = currentPath()
            val b = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, path?.let { File(it).name } ?: "罗根文件管家")
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "罗根文件管家")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, duration)
            val art = path?.let { peekCover(it) }
            if (path != null && art == null) preloadCover(path) {
                if (path == currentPath()) pushState()
            }
            if (art != null) {
                b.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art)
                b.putBitmap(MediaMetadata.METADATA_KEY_ART, art)
            }
            s.setMetadata(b.build())
        } catch (_: Throwable) {}
    }

    private fun startForegroundService() {
        val c = appCtx ?: return
        // 不靠 startedService 一次性判断：服务被系统回收后，再次播放也要能重新拉起来
        startedService = true
        try {
            val i = Intent(c, AudioFgService::class.java)
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i)
        } catch (_: Throwable) {}
    }

    fun buildNotification(): Notification? {
        val ctx = appCtx ?: return null
        player ?: return null
        val path = currentPath() ?: return null
        return try {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            val channel = "luogen_audio"
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(NotificationChannel(channel, "音频播放", NotificationManager.IMPORTANCE_LOW))
            }
            val openIntent = Intent(ctx, MainActivity::class.java)
                .putExtra("open_audio", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val open = PendingIntent.getActivity(
                ctx, 10, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            fun act(code: String, icon: Int, title: String): Notification.Action {
                val i = Intent(ctx, AudioActionReceiver::class.java).setAction(code)
                val pi = PendingIntent.getBroadcast(
                    ctx, code.hashCode(), i,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                return Notification.Action.Builder(icon, title, pi).build()
            }
            val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, channel) else Notification.Builder(ctx)
            // 通知构建在主线程：只用内存缓存，首次封面在后台解好后再刷一次通知
            val art = peekCover(path)
            if (art != null) builder.setLargeIcon(art)
            else preloadCover(path) { refreshNotification() }
            builder
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(File(path).name)
                .setContentText(if (playing) "正在播放" else "已暂停")
                .setContentIntent(open)
                .setOngoing(playing)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(act("shuffle", android.R.drawable.ic_menu_sort_by_size, if (AudioHub.shuffleOn) "随机播放（开）" else "随机播放"))
                .addAction(act("prev", android.R.drawable.ic_media_previous, "上一曲"))
                .addAction(
                    act(
                        "toggle",
                        if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                        if (playing) "暂停" else "播放"
                    )
                )
                .addAction(act("next", android.R.drawable.ic_media_next, "下一曲"))
                .addAction(
                    act(
                        "repeat",
                        android.R.drawable.ic_menu_rotate,
                        when (AudioHub.repeatMode) { 1 -> "单曲循环"; 2 -> "随机播放"; else -> "顺序播放" }
                    )
                )
                .setStyle(
                    Notification.MediaStyle()
                        .setMediaSession(session?.sessionToken)
                        .setShowActionsInCompactView(1, 2, 3)
                )
            // 自绘一条：随机 / 上一曲 / 播放暂停 / 下一曲 / 循环，五个按钮平分整行，
            // 不再出现“右边一大片空白”
            try {
                val rv = RemoteViews(ctx.packageName, R.layout.notif_media)
                rv.setTextViewText(R.id.notif_title, File(path).name)
                rv.setTextViewText(
                    R.id.notif_sub,
                    if (playing) "正在播放 · 罗根文件管家" else "已暂停 · 罗根文件管家"
                )
                if (art != null) rv.setImageViewBitmap(R.id.notif_cover, art)
                else rv.setImageViewResource(R.id.notif_cover, R.drawable.ic_cover_placeholder)
                rv.setImageViewResource(
                    R.id.notif_toggle,
                    if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
                )
                rv.setImageViewResource(
                    R.id.notif_shuffle,
                    if (shuffleOn) android.R.drawable.ic_menu_compass else android.R.drawable.ic_menu_sort_by_size
                )
                rv.setImageViewResource(
                    R.id.notif_repeat,
                    when (repeatMode) {
                        1 -> android.R.drawable.ic_menu_revert
                        2 -> android.R.drawable.ic_menu_sort_by_size
                        else -> android.R.drawable.ic_menu_rotate
                    }
                )
                fun cv(code: String, req: Int) {
                    val i = Intent(ctx, AudioActionReceiver::class.java).setAction(code)
                    val pi = PendingIntent.getBroadcast(
                        ctx, 300 + req, i,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    val id = when (code) {
                        "shuffle" -> R.id.notif_shuffle
                        "prev" -> R.id.notif_prev
                        "toggle" -> R.id.notif_toggle
                        "next" -> R.id.notif_next
                        else -> R.id.notif_repeat
                    }
                    rv.setOnClickPendingIntent(id, pi)
                }
                cv("shuffle", 1); cv("prev", 2); cv("toggle", 3); cv("next", 4); cv("repeat", 5)
                builder.setCustomContentView(rv)
            } catch (_: Throwable) {}
            builder.build()
        } catch (_: Throwable) {
            null
        }
    }

    fun refreshNotification() {
        val ctx = appCtx ?: return
        // 桌面小组件和通知栏共用同一份状态，一起刷新
        try { AudioWidgets.update(ctx) } catch (_: Throwable) {}
        val n = buildNotification() ?: return
        try {
            ctx.getSystemService(NotificationManager::class.java).notify(1001, n)
        } catch (_: Throwable) {}
    }

    fun handleAction(action: String?) {
        when (action) {
            "prev" -> prev()
            "next" -> next()
            "toggle" -> toggle()
            "shuffle" -> cycleShuffle()
            "repeat" -> cycleRepeat()
            "mute" -> toggleMute()
            "volume" -> toggleMute()
            "stop" -> stopAndClear()
        }
        // 小组件点完立刻回写，图标/歌名/封面同一帧更新
        widgetSig = ""
        syncWidget(force = true)
    }
}

private object NotificationManagerCompatSafe {
    fun cancel(ctx: Context) {
        try { ctx.getSystemService(NotificationManager::class.java).cancel(1001) } catch (_: Throwable) {}
    }
}

class AudioActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        val c = context?.applicationContext ?: return
        // 进程可能已经被系统回收：先把播放器拉回来，再执行动作，
        // 否则会“点了没反应”（这是之前暂停后点小组件失效的根因）
        try { AudioHub.ensure(c) } catch (_: Throwable) {}
        AudioHub.handleAction(intent?.action)
        try { AudioWidgets.update(c) } catch (_: Throwable) {}
    }
}

/** 前台服务：只为让播放不被系统回收，真正的播放器在 AudioHub 里 */
class AudioFgService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    /** 服务活着就一直把播放状态同步到桌面小组件，界面退到后台也不会停在旧歌上 */
    private var loop: android.os.Handler? = null
    private fun startWidgetLoop() {
        if (loop != null) return
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        loop = h
        val r = object : Runnable {
            override fun run() {
                try { AudioWidgets.updateProgress(applicationContext) } catch (_: Throwable) {}
                h.postDelayed(this, 2000)
            }
        }
        h.postDelayed(r, 2000)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            val ctx = applicationContext
            AudioHub.ensure(ctx)
            startWidgetLoop()
            // 直接复用同一个媒体通知（带上一曲/播放暂停/下一曲），不再额外弹一条“音频播放中”
            val n = AudioHub.buildNotification()
            if (n != null) {
                startForeground(1001, n)
            } else {
                val channel = "luogen_audio"
                val nm = ctx.getSystemService(NotificationManager::class.java)
                if (Build.VERSION.SDK_INT >= 26) {
                    nm.createNotificationChannel(NotificationChannel(channel, "音频播放", NotificationManager.IMPORTANCE_LOW))
                }
                val fb = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, channel) else Notification.Builder(ctx)
                fb.setSmallIcon(android.R.drawable.ic_media_play)
                    .setContentTitle("罗根文件管家")
                    .setContentText("音频播放中")
                    .setOngoing(true)
                startForeground(1001, fb.build())
            }
        } catch (_: Throwable) {
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        try { AudioHub.pauseForTaskRemoval() } catch (_: Throwable) {}
        try {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
            else @Suppress("DEPRECATION") stopForeground(true)
        } catch (_: Throwable) {}
        try { stopSelf() } catch (_: Throwable) {}
        super.onTaskRemoved(rootIntent)
    }
}
