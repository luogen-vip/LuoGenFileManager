package com.luogen.filehub

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import com.luogen.filehub.data.SelfTest
import java.io.File

/**
 * 格式自检跑在独立进程（:selftest）里。
 * 有的格式解析会直接触发原生崩溃（不是 Java 异常，catch 不住），
 * 放在主进程里跑，一崩整个 App 就回桌面、还会被"上次页面"恢复再崩一次。
 * 隔一个进程之后，最坏也只是自检进程死掉，主界面照常显示已经跑完的结果。
 */
class SelfTestService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val out = resultFile(this)
        try { out.writeText("") } catch (_: Throwable) {}
        Thread {
            try {
                append(out, "@start")
                SelfTest.run(applicationContext, { step -> append(out, "@step\t" + esc(step)) }) { item ->
                    append(out, esc(item.name) + "\t" + (item.ok?.toString() ?: "null") + "\t" + esc(item.detail))
                }
                append(out, "@done")
            } catch (t: Throwable) {
                append(out, "@error\t" + esc(describe(t)))
                append(out, "@done")
            } finally {
                stopSelf()
            }
        }.start()
        return START_NOT_STICKY
    }

    companion object {
        fun resultFile(ctx: Context): File = File(ctx.cacheDir, "selftest_result.txt")

        fun start(ctx: Context) {
            try {
                ctx.startService(Intent(ctx, SelfTestService::class.java))
            } catch (_: Throwable) {}
        }

        /** 把异常链和头几行堆栈写出来，不然只看到 "ExceptionInInitializerError" 根本没法查 */
        private fun describe(t: Throwable): String {
            val sb = StringBuilder()
            var e: Throwable? = t
            var depth = 0
            while (e != null && depth < 4) {
                if (depth > 0) sb.append(" ← ")
                sb.append(e.javaClass.simpleName)
                e.message?.let { sb.append(": ").append(it) }
                e = e.cause
                depth++
            }
            val frames = (t.cause ?: t).stackTrace.take(6)
            if (frames.isNotEmpty()) {
                sb.append(" | ")
                frames.forEach { sb.append(it.className.substringAfterLast('.')).append('.').append(it.methodName).append(':').append(it.lineNumber).append("  ") }
            }
            return sb.toString()
        }

        private fun esc(s: String): String =
            s.replace("\t", " ").replace("\n", " ").replace("\r", " ")

        @Synchronized
        private fun append(f: File, line: String) {
            try { f.appendText(line + "\n") } catch (_: Throwable) {}
        }
    }
}
