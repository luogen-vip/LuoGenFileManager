package com.luogen.filehub.data

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import java.io.File

/**
 * 第二条安装通道：走 PackageInstaller Session，不经过「用文件管理器打开 APK」那套界面。
 *
 * 荣耀 / 华为新系统的「应用未完成 ICP 备案」拦截页是挂在文件打开路径（ACTION_VIEW）上的，
 * 而且那个页面的按钮常常连手指都点不动。换这条通道有机会直接进标准安装确认页，绕开它。
 */
object SessionInstaller {

    /** 返回 null 表示已经交给系统了；非 null 是没建起来的原因 */
    fun install(ctx: Context, path: String, pkg: String?): String? {
        val f = File(path)
        if (!f.exists()) return "安装包已经不在了"
        if (!f.canRead()) return "安装包读不到（权限不够）"
        return try {
            val pi = ctx.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            if (pkg != null) {
                try { params.setAppPackageName(pkg) } catch (_: Throwable) {}
            }
            if (Build.VERSION.SDK_INT >= 31) {
                try {
                    params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
                } catch (_: Throwable) {}
            }
            // 标成「用户主动安装」：部分系统对用户发起的安装走不同的校验路径（API 26+）
            if (Build.VERSION.SDK_INT >= 26) {
                try {
                    params.setInstallReason(android.content.pm.PackageManager.INSTALL_REASON_USER)
                } catch (_: Throwable) {}
            }
            val id = pi.createSession(params)
            val session = pi.openSession(id)
            var committed = false
            try {
                f.inputStream().use { input ->
                    session.openWrite("base.apk", 0L, f.length()).use { out ->
                        input.copyTo(out, 128 * 1024)
                        session.fsync(out)
                    }
                }
                val cbIntent = Intent(ctx, InstallConfirmActivity::class.java).apply {
                    putExtra("pkg", pkg)
                    putExtra("path", path)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val cb = PendingIntent.getActivity(ctx, id, cbIntent, flags)
                session.commit(cb.intentSender)
                committed = true
            } finally {
                // 没提交成功的会话必须 abandon；只 close 会让远端会话继续 ACTIVE，
                // 失败包留在 vmdl*.tmp，反复重试会吃满内部存储。
                if (!committed) try { session.abandon() } catch (_: Throwable) {}
                try { session.close() } catch (_: Throwable) {}
            }
            null
        } catch (t: Throwable) {
            "换通道没成功：${t.message ?: t.javaClass.simpleName}"
        }
    }

    /**
     * 多 APK（split / XAPK / APKS / APKM）写进同一个安装会话：
     * base 排第一，其余分包各占一个 .apk 条目。PackageInstaller 会一次性校验包名/版本/签名。
     */
    fun installSplits(
        ctx: Context,
        files: List<File>,
        pkg: String,
        label: String,
        splitNames: List<String> = emptyList()
    ): String? {
        val list = files.filter { it.isFile && it.canRead() && it.length() > 0L }
        if (list.isEmpty()) return "没有可安装的分包文件"
        return try {
            val pi = ctx.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            try { params.setAppPackageName(pkg) } catch (_: Throwable) {}
            try { params.setSize(list.sumOf { it.length() }) } catch (_: Throwable) {}
            if (Build.VERSION.SDK_INT >= 26) {
                try { params.setInstallReason(android.content.pm.PackageManager.INSTALL_REASON_USER) } catch (_: Throwable) {}
            }
            if (Build.VERSION.SDK_INT >= 31) {
                try { params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED) } catch (_: Throwable) {}
            }
            val id = pi.createSession(params)
            val session = pi.openSession(id)
            var committed = false
            try {
                val used = HashSet<String>()
                list.forEachIndexed { i, f ->
                    // 分包的会话文件名尽量贴近它真正的 split 名（SAI 也是这样做的）；
                    // 如果只写 split_1.apk，部分 ROM 会把多分包当成分裂的未知文件而拒绝。
                    val raw = if (i == 0) {
                        "base.apk"
                    } else {
                        val n = splitNames.getOrNull(i).orEmpty()
                            .ifBlank { f.name.substringAfterLast('/').substringBeforeLast('.') }
                        val clean = n.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_', '.')
                        if (clean.isBlank()) "split_$i" else "$clean.apk"
                    }
                    var name = raw
                    var seq = 2
                    while (!used.add(name)) {
                        name = raw.substringBeforeLast('.') + "_$seq.apk"
                        seq++
                    }
                    f.inputStream().use { input ->
                        session.openWrite(name, 0L, f.length()).use { out ->
                            input.copyTo(out, 128 * 1024)
                            session.fsync(out)
                        }
                    }
                }
                val cbIntent = Intent(ctx, InstallConfirmActivity::class.java).apply {
                    putExtra("pkg", pkg)
                    putExtra("label", label)
                    putExtra("splits", list.size)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val cb = PendingIntent.getActivity(ctx, id, cbIntent, flags)
                session.commit(cb.intentSender)
                committed = true
            } finally {
                // 没提交成功的会话必须 abandon；只 close 会让远端会话继续 ACTIVE，
                // 失败包留在 vmdl*.tmp，反复重试会吃满内部存储。
                if (!committed) try { session.abandon() } catch (_: Throwable) {}
                try { session.close() } catch (_: Throwable) {}
            }
            null
        } catch (t: Throwable) {
            "分包安装通道没成功：${t.message ?: t.javaClass.simpleName}"
        }
    }

}
