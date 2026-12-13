package com.luogen.filehub.data

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * 长按图标里的「开启 FTP / 关闭 FTP」快捷方式落到这里：
 * 不打开主界面，只在后台把服务开/关，弹一句提示就自己关掉。
 * （快捷方式必须指向 Activity，之前指向广播接收器，系统才提示“未安装该应用”）
 */
class FtpQuickActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            Prefs.init(this)
            // 这个 Activity 为了桌面快捷方式必须 exported；用一次性口令挡住其他 App 随意开关 FTP。
            val token = intent?.getStringExtra("token")
            if (token == null || token != Prefs.ftpShortcutToken(this)) {
                Toast.makeText(this, "请从桌面「罗根文件管家」快捷方式操作", Toast.LENGTH_SHORT).show()
                finish()
                return
            }
            if (FtpManager.running) {
                FtpManager.stop(this)
                Toast.makeText(this, "FTP 已关闭", Toast.LENGTH_SHORT).show()
            } else {
                val err = FtpManager.start(this, Prefs.ftpSettings(this))
                Toast.makeText(
                    this,
                    err ?: "FTP 正在启动，地址见通知栏",
                    Toast.LENGTH_SHORT
                ).show()
            }
            QuickShortcuts.refresh(this)
            // 服务是异步起的，立刻刷一次可能还是旧状态；再补两次，确保标签跟真实状态一致
            val h = android.os.Handler(android.os.Looper.getMainLooper())
            h.postDelayed({ try { QuickShortcuts.refresh(this) } catch (_: Throwable) {} }, 600)
            h.postDelayed({ try { QuickShortcuts.refresh(this) } catch (_: Throwable) {} }, 1600)
        } catch (t: Throwable) {
            try { Toast.makeText(this, "操作失败：${t.message}", Toast.LENGTH_SHORT).show() } catch (_: Throwable) {}
        }
        finish()
        overridePendingTransition(0, 0)
    }
}
