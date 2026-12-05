package com.luogen.filehub.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import java.io.File

/**
 * 内置内核播放器跑在独立进程 :emu 里。
 * 内核自己崩（SIGSEGV/SIGABRT）只死这个进程，主界面原样回到 ROM 页，不会掉回桌面。
 */
class EmuActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra("rom")
        if (path == null || !File(path).exists()) {
            finish()
            return
        }
        setContent {
            MaterialTheme {
                RetroScreen(path) { finish() }
            }
        }
    }
}
