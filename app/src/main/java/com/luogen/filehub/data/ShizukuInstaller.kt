package com.luogen.filehub.data

import android.content.pm.PackageManager
import java.io.File

/**
 * 用 Shizuku 拿 shell 权限，直接 `pm install` 静默安装。
 * 走这条路完全不经过系统安装界面：不弹未备案、不用勾风险、不用点继续安装，
 * 包没坏就一定装上——这才是稳定的做法。
 */
object ShizukuInstaller {

    const val REQ_CODE = 0x5A17

    fun binderAlive(): Boolean = try {
        rikka.shizuku.Shizuku.pingBinder()
    } catch (_: Throwable) {
        false
    }

    fun hasPermission(): Boolean = try {
        binderAlive() && rikka.shizuku.Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    /** Shizuku 在跑、但还没给权限：这在启动时请求一次 */
    fun requestPermission() {
        try {
            if (binderAlive() && !hasPermission()) rikka.shizuku.Shizuku.requestPermission(REQ_CODE)
        } catch (_: Throwable) {
        }
    }

    fun canInstall(): Boolean = hasPermission()

    /** 13.x 把这个方法收成了 private，用反射调；拿到的是带 shell 权限的进程 */
    @Suppress("UNCHECKED_CAST")
    private fun newProcess(cmd: Array<String>): Process? = try {
        val m = rikka.shizuku.Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java
        )
        m.isAccessible = true
        m.invoke(null, cmd, null, null) as? Process
    } catch (_: Throwable) {
        null
    }

    /** 阻塞调用：必须放在后台线程 */
    fun install(path: String): Pair<Boolean, String> = try {
        val f = File(path)
        if (!f.exists()) {
            false to "安装包不存在：$path"
        } else {
            // -S 指定大小，从 stdin 喂 APK，避免 shell 读不到应用私有目录
            val cmd = arrayOf("pm", "install", "-r", "-d", "-S", f.length().toString())
            val p = newProcess(cmd) ?: return false to "Shizuku 无法创建进程（版本不兼容）"
            Thread {
                try {
                    p.outputStream.use { out -> f.inputStream().use { input -> input.copyTo(out, 64 * 1024) } }
                } catch (_: Throwable) {
                }
            }.start()
            val out = try { p.inputStream.bufferedReader().readText() } catch (_: Throwable) { "" }
            val err = try { p.errorStream.bufferedReader().readText() } catch (_: Throwable) { "" }
            val code = try { p.waitFor() } catch (_: Throwable) { -1 }
            val all = (out + " " + err).trim()
            val success = code == 0 && !all.contains("Failure") && !all.contains("Error")
            success to (if (all.isBlank()) "退出码 $code" else all)
        }
    } catch (e: Throwable) {
        false to (e.message ?: "Shizuku 调用失败")
    }
}
