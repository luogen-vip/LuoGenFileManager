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

    fun tail(ctx: Context, lines: Int = 10): String? = try {
        val f = File(ctx.filesDir, "emu_last.log")
        if (f.exists() && f.length() > 0) {
            val all = f.readLines()
            all.takeLast(lines).joinToString("\n").ifEmpty { null }
        } else null
    } catch (_: Throwable) { null }
}
