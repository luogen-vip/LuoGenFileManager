package com.luogen.filehub.data

import android.view.Surface
import java.io.File

/**
 * 内置 libretro 模拟器前端的 Kotlin 门面。
 * 原生层（librgplayer.so）负责：dlopen 内核 .so、跑 retro_run、GLES2 上屏、音频环形缓冲、即时存档。
 */
object RetroPlayer {

    init {
        System.loadLibrary("rgplayer")
    }

    /** 加载内核 .so（传绝对路径，内核放在 APK 的 lib 目录里） */
    external fun loadCore(path: String): Boolean

    /** 绑定 ROM 与 system/save 目录，并 retro_load_game */
    external fun setup(romPath: String, systemDir: String, saveDir: String): Boolean

    external fun setSurface(surface: Surface?)

    external fun start()

    external fun stop()

    /** 0=B 1=Y 2=Select 3=Start 4=Up 5=Down 6=Left 7=Right 8=A 9=X 10=L 11=R 12=L2 13=R2 */
    external fun setButton(id: Int, down: Boolean)

    external fun setFastForward(on: Boolean)

    external fun setScanlines(on: Boolean)

    /** 从环形缓冲取 16bit 立体声样本，返回实际取到的 short 个数 */
    external fun readAudio(buf: ShortArray): Int

    external fun sampleRate(): Int

    external fun fps(): Float

    external fun stateSize(): Int

    external fun saveState(path: String): Boolean

    external fun loadState(path: String): Boolean

    external fun reset()

    external fun lastError(): String

    /** 崩溃现场文件路径：内核 SIGSEGV 时会把信号和回溯写进去 */
    external fun setCrashPath(path: String)

    /** 该内核是否需要 GL（真 GPU 内核）。软件内核走 Surface 直写，完全不碰 EGL */
    external fun setGpuCore(gpu: Boolean)

    /** 运行诊断：frames= audio= 分辨率 fps 像素格式 hw 内核名 */
    external fun diag(): String

    /** GPU 内核要的 GL 上下文到底建起来没有（建不起来 PPSSPP 这类就跑不了） */
    external fun glReady(): Boolean

    /** 内核自己的日志（FBNeo 会在这里说 romset 名 / 缺哪个文件） */
    external fun setCoreLogPath(path: String)

    fun coreLibPath(ctx: android.content.Context, lib: String): String =
        File(ctx.applicationInfo.nativeLibraryDir, lib).absolutePath

    val isArm64: Boolean
        get() = android.os.Build.SUPPORTED_64_BIT_ABIS.any { it.contains("arm64") }
}
