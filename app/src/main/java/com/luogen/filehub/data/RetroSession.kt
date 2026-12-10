package com.luogen.filehub.data

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.io.File

/** 一次游戏会话：加载内核 -> load_game -> 音频线程 -> 原生推帧 */
class RetroSession(private val ctx: Context, val romPath: String, val core: RetroCore) {

    var error: String? = null
        private set

    private var track: AudioTrack? = null
    /** 内核是否真的跑起来过：没起来就存档/读档会得到误导性的“不支持即时存档” */
    @Volatile
    private var running = false
    private var audioThread: Thread? = null

    @Volatile
    private var audioRun = false

    private val stateDir: File by lazy { File(ctx.filesDir, "states").apply { mkdirs() } }

    fun start(): Boolean = try {
        doStart()
    } catch (t: Throwable) {
        EmuLog.log(ctx, "exception: ${t.javaClass.simpleName}: ${t.message}")
        error = "启动异常：" + (t.message ?: t.javaClass.simpleName)
        false
    }

    private fun doStart(): Boolean {
        EmuLog.log(ctx, "start ${core.id} rom=${romPath.substringAfterLast('/')}")
        // 不再在启动时清空崩溃记录：只有正常退出（stop）才清，崩溃了要留给用户看
        val crash = File(ctx.filesDir, "crash_last.txt")
        try { RetroPlayer.setCrashPath(crash.absolutePath) } catch (_: Throwable) { }
        if (!RetroPlayer.isArm64) {
            error = "这台设备是 32 位，内置内核只提供 arm64 版本"
            return false
        }
        val lib = resolveCore(ctx, core.lib)
        if (lib == null) {
            error = "内核 ${core.lib} 不在安装包里"
            EmuLog.log(ctx, "fail: core missing ${core.lib}")
            return false
        }
        EmuLog.log(ctx, "lib=$lib gpu=${core.gpu} gl=" + runCatching { RetroPlayer.glReady() }.getOrDefault(false))
        val coreLog = File(ctx.filesDir, "core_last.log")
        runCatching { coreLog.delete() }
        try { RetroPlayer.setCoreLogPath(coreLog.absolutePath) } catch (_: Throwable) { }
        try { RetroPlayer.setGpuCore(core.gpu) } catch (_: Throwable) { }
        if (!RetroPlayer.loadCore(lib)) {
            error = RetroPlayer.lastError()
            EmuLog.log(ctx, "fail: loadCore ${RetroPlayer.lastError()}")
            return false
        }
        EmuLog.log(ctx, "core loaded ok")
        val sys = File(ctx.filesDir, "system").apply { mkdirs() }
        val sav = File(ctx.filesDir, "saves").apply { mkdirs() }
        // 街机：把游戏包和父 romset/BIOS 拉到同一个工作目录，FBNeo 才找得到
        val loadPath = if (core.id == "fbneo" || core.id == "mame") {
            ArcadePrep.prepare(ctx, File(romPath)).absolutePath
        } else DiscHelper.resolve(ctx, romPath)
        EmuLog.log(ctx, "load path=${loadPath.substringAfterLast('/')}")
        if (!RetroPlayer.setup(loadPath, sys.absolutePath, sav.absolutePath)) {
            error = RetroPlayer.lastError()
            EmuLog.log(ctx, "fail: setup ${RetroPlayer.lastError()}")
            // 内核已经 dlopen 过但 load_game 失败：必须收尾卸载，否则下一次换内核
            // loadCore 会复用旧 handle，dlsym 出来的还是上一个内核的函数
            runCatching { RetroPlayer.stop() }
            return false
        }
        EmuLog.log(ctx, "load_game ok")
        // 新一局从“不快进、不开扫描线”开始，避免上局状态带过来
        try { RetroPlayer.setFastForward(false) } catch (_: Throwable) { }
        try { RetroPlayer.setScanlines(false) } catch (_: Throwable) { }
        startAudio()
        RetroPlayer.start()
        running = true
        EmuLog.log(ctx, "run thread started")
        return true
    }

    /**
     * 内核 .so 的位置：优先解压出来的 lib 目录；
     * 若系统没解压（extractNativeLibs=false），退回 APK 里的 zip 路径（bionic 支持 "apk!/lib/.../x.so"）。
     */
    private fun resolveCore(ctx: Context, name: String): String? {
        val dir = ctx.applicationInfo.nativeLibraryDir
        if (dir != null) {
            val f = File(dir, name)
            if (f.exists() && f.length() > 0) return f.absolutePath
        }
        val abis = android.os.Build.SUPPORTED_ABIS
        val abi = abis.firstOrNull { it == "arm64-v8a" } ?: abis.firstOrNull() ?: return null
        return ctx.applicationInfo.sourceDir + "!/lib/" + abi + "/" + name
    }

    private fun startAudio() {
        val sr = RetroPlayer.sampleRate().let { if (it in 22050..48000) it else 48000 }
        val minBuf = AudioTrack.getMinBufferSize(
            sr, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT
        )
        val bytes = maxOf(minBuf, sr / 2 * 4)
        val t = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sr)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build()
                )
                .setBufferSizeInBytes(bytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (_: Throwable) {
            null
        } ?: return
        track = t
        try { t.play() } catch (_: Throwable) { return }
        audioRun = true
        audioThread = Thread {
            val buf = ShortArray(2048)
            while (audioRun) {
                val n = try { RetroPlayer.readAudio(buf) } catch (_: Throwable) { 0 }
                if (n > 0) {
                    try { t.write(buf, 0, n) } catch (_: Throwable) { }
                } else {
                    try { Thread.sleep(4) } catch (_: InterruptedException) { break }
                }
            }
        }.also { it.isDaemon = true; it.start() }
    }

    fun stop() {
        running = false
        audioRun = false
        try { audioThread?.join(600) } catch (_: Throwable) { }
        try { track?.pause() } catch (_: Throwable) { }
        try { track?.flush() } catch (_: Throwable) { }
        try { track?.release() } catch (_: Throwable) { }
        track = null
        try { RetroPlayer.stop() } catch (_: Throwable) { }
        // 正常退出才算这一局没崩，把上一次的崩溃记录清掉
        try { File(ctx.filesDir, "crash_last.txt").delete() } catch (_: Throwable) { }
    }

    fun stateFile(slot: Int): File {
        // 以前只用 ROM 文件名：同名的两个 ROM（不同目录 / 不同内核）会共用同一份存档，
        // 读档时被内核判“不匹配”。这里带上内核 id 和路径哈希，互不干扰。
        val name = File(romPath).name
        val tag = core.id + "-" + Integer.toHexString(romPath.hashCode())
        return File(stateDir, "$tag-$name.$slot.st")
    }

    fun save(slot: Int): String {
        if (!running) return "游戏还没启动，等画面出来再存档"
        val f = stateFile(slot)
        return if (RetroPlayer.saveState(f.absolutePath)) "已存档到槽位 $slot（${f.length() / 1024} KB）"
        else RetroPlayer.lastError()
    }

    fun load(slot: Int): String {
        if (!running) return "游戏还没启动，等画面出来再读档"
        val f = stateFile(slot)
        if (!f.exists()) return "槽位 $slot 还没有存档"
        return if (RetroPlayer.loadState(f.absolutePath)) "已读取槽位 $slot" else RetroPlayer.lastError()
    }
}
