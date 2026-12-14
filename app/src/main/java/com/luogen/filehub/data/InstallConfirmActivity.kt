package com.luogen.filehub.data

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast

/**
 * PackageInstaller 的确认入口。
 *
 * 多分包会走 PackageInstaller Session；系统在需要用户确认时通过 PendingIntent 回调。
 * 以前回调的是广播接收器，接收器在后台直接 startActivity 会被 Android 10+ 的后台启动限制
 * 静默拦掉，用户看到“已交给系统安装器”却没有任何安装页。改成 Activity 接收回调，
 * 由系统把本页拉到前台，再由本页拉起系统安装确认页，就不会被后台限制吞掉。
 */
class InstallConfirmActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val status = intent.getIntExtra(android.content.pm.PackageInstaller.EXTRA_STATUS, Int.MIN_VALUE)
        when (status) {
            android.content.pm.PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                try {
                    if (confirm != null) {
                        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(confirm)
                        InstallCenter.noteSessionLaunched()
                    } else {
                        Toast.makeText(this, "系统没有返回安装确认页，请重试", Toast.LENGTH_LONG).show()
                    }
                } catch (t: Throwable) {
                    Toast.makeText(this, "拉起系统安装页失败：${t.message ?: "未知错误"}", Toast.LENGTH_LONG).show()
                }
            }
            android.content.pm.PackageInstaller.STATUS_SUCCESS -> {
                InstallCenter.noteSessionOk()
                try { com.luogen.filehub.ui.AppState.markDataChanged() } catch (_: Throwable) {}
                Toast.makeText(this, "安装完成", Toast.LENGTH_SHORT).show()
            }
            android.content.pm.PackageInstaller.STATUS_FAILURE_ABORTED -> {
                InstallCenter.noteSessionFail("你在系统安装界面取消了", cancelled = true)
                toast("已取消安装")
            }
            android.content.pm.PackageInstaller.STATUS_FAILURE_BLOCKED -> {
                InstallCenter.noteSessionFail("系统安全策略把这次安装拦住了")
                toast("系统拦截了安装，请关闭外部来源应用检查/备案校验后再试")
            }
            android.content.pm.PackageInstaller.STATUS_FAILURE_CONFLICT -> {
                InstallCenter.noteSessionFail("签名或版本冲突")
                toast("签名或版本冲突，无法覆盖安装")
            }
            android.content.pm.PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> {
                val m = intent.getStringExtra(android.content.pm.PackageInstaller.EXTRA_STATUS_MESSAGE)
                val why = InstallMessages.zh(m)
                InstallCenter.noteSessionFail("这个包和这台手机不兼容：$why")
                toast("不兼容：$why")
            }
            android.content.pm.PackageInstaller.STATUS_FAILURE_INVALID -> {
                InstallCenter.noteSessionFail("安装包无效或已损坏")
                toast("安装包无效或已损坏")
            }
            android.content.pm.PackageInstaller.STATUS_FAILURE_STORAGE -> {
                InstallCenter.noteSessionFail("存储空间不足")
                toast("存储空间不足")
            }
            android.content.pm.PackageInstaller.STATUS_FAILURE -> {
                val m = intent.getStringExtra(android.content.pm.PackageInstaller.EXTRA_STATUS_MESSAGE)
                val why = InstallMessages.zh(m)
                InstallCenter.noteSessionFail(why)
                toast("安装失败：$why")
            }
        }
        finish()
        overridePendingTransition(0, 0)
    }

    private fun toast(s: String) {
        try { Toast.makeText(this, s, Toast.LENGTH_LONG).show() } catch (_: Throwable) {}
    }
}
