package com.luogen.filehub.data

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 极简运行日志：内核崩了/黑屏了，把上一局的过程留成几行字，方便从 ROM 页直接看到 */
object EmuLog {
    fun log(ctx: Context, msg: String) {
        try {
            val f = File(ctx.filesDir, "emu_last.log")
            if (f.exists() && f.length() > 200_000L) f.delete()
            val t = SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(Date())
            f.appendText("$t  $msg\n")
        } catch (_: Throwable) {
        }
    }

    fun clear(ctx: Context) {
        try { File(ctx.filesDir, "emu_last.log").delete() } catch (_: Throwable) { }
    }

    /** 某一次运行的结果：出没出画面、有没有跑到 run 线程 */
    data class Run(
        val found: Boolean,
        val started: Boolean,
        val frames: Long,
        val lines: String
    ) {
        /** 这一局明显没玩起来：根本没开始跑，或者一帧都没出 */
        val failed: Boolean get() = found && (!started || frames == 0L)
    }

    /** 只看“这个 rom 最后一次运行”的那几行，别的游戏的记录不掺进来 */
    fun lastRun(ctx: Context, romName: String): Run {
        val all = try {
            val f = File(ctx.filesDir, "emu_last.log")
            if (!f.exists()) return Run(false, false, -1, "") else f.readLines()
        } catch (_: Throwable) { return Run(false, false, -1, "") }
        val idx = all.indexOfLast { it.contains("start ") && it.contains("rom=$romName") }
        if (idx < 0) return Run(false, false, -1, "")
        var end = all.size
        for (i in idx + 1 until all.size) {
            if (all[i].contains("start ") && all[i].contains("rom=")) { end = i; break }
        }
        val seg = all.subList(idx, end)
        val started = seg.any { it.contains("run thread started") }
        var frames = -1L
        var failedStart = false
        for (l in seg) {
            Regex("frames=(\\d+)").find(l)?.groupValues?.get(1)?.toLongOrNull()?.let { frames = it }
            if (l.contains("fail:")) failedStart = true
        }
        return Run(true, started && !failedStart, frames, seg.joinToString("\n"))
    }

    fun tail(ctx: Context, lines: Int = 10): String? = try {
        val f = File(ctx.filesDir, "emu_last.log")
        if (f.exists() && f.length() > 0) {
            val all = f.readLines()
            all.takeLast(lines).joinToString("\n").ifEmpty { null }
        } else null
    } catch (_: Throwable) { null }
}
