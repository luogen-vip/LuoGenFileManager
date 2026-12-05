package com.luogen.filehub.ui

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import com.luogen.filehub.data.EmuLog
import java.io.File

/**
 * 内置内核播放器跑在独立进程 :emu 里。
 * 内核自己崩（SIGSEGV/SIGABRT）只死这个进程，主界面原样回到 ROM 页，不会掉回桌面。
 */
class EmuActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        EmuLog.log(this, "emu onCreate")
        // :emu 进程里的 Java 异常也要留证据，否则用户只看到“点一下又回来了”
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                EmuLog.log(this, "uncaught ${e.javaClass.simpleName}: ${e.message}\n" + e.stackTraceToString().take(1200))
            } catch (_: Throwable) { }
            try {
                File(filesDir, "crash_last.txt").writeText(
                    "phase=java exception\n" + e.javaClass.name + ": " + e.message + "\n" + e.stackTraceToString().take(1500)
                )
            } catch (_: Throwable) { }
            try { prevHandler?.uncaughtException(t, e) } catch (_: Throwable) { }
            android.os.Process.killProcess(android.os.Process.myPid())
        }
        val path = intent.getStringExtra("rom")
        if (path == null || !File(path).exists()) {
            EmuLog.log(this, "emu: rom missing path=$path")
            Toast.makeText(this, "ROM 路径丢了（" + (path ?: "空") + "）", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        EmuLog.log(this, "emu rom=${File(path).name}")
        setContent {
            MaterialTheme {
                RetroScreen(path) { finish() }
            }
        }
    }
}
