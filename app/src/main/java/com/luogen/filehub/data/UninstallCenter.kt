package com.luogen.filehub.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat

/**
 * 批量卸载的“总指挥”：
 * - 一个一个丢系统卸载弹窗（ACTION_DELETE），卸掉一个再弹下一个；
 * - 自动模式时告诉无障碍服务“现在该点哪个包”，让服务去点弹窗里的「卸载」；
 * - 状态全部是 Compose 状态，界面直接显示进度。
 */
object UninstallCenter {

    data class Job(val pkg: String, val label: String)

    /** 每个应用的结果：成功的没有原因，失败的写清楚为什么 */
    data class Result(val label: String, val pkg: String, val ok: Boolean, val reason: String = "")

    var results by mutableStateOf<List<Result>>(emptyList())
        private set

    var running by mutableStateOf(false)
        private set
    var auto by mutableStateOf(false)
        private set
    var total by mutableStateOf(0)
        private set
    var doneCount by mutableStateOf(0)
        private set
    var currentLabel by mutableStateOf("")
        private set
    /** 结束后给用户的一句话，比如「已卸载 5 个应用」 */
    var message by mutableStateOf<String?>(null)
        private set

    /** 无障碍服务用：只对这一个包名弹出来的系统卸载弹窗动手 */
    var expectedPackage: String? = null
        private set

    /** 卸完一个、有些 ROM 会停在“完成/下一步”结果页：这段时间只点关闭类按钮，绝不再点卸载 */
    var dismissMode by mutableStateOf(false)
        private set

    val autoRunning: Boolean get() = running && auto

    private val main = Handler(Looper.getMainLooper())
    private var queue = ArrayList<Job>()
    private var appCtx: Context? = null
    private var receiver: BroadcastReceiver? = null
    private var currentPkg: String? = null
    private var timeout: Runnable? = null

    /** 无障碍权限实时状态（界面直接用这个，开关一动就变） */
    var accEnabled by mutableStateOf(false)
        private set

    private var am: android.view.accessibility.AccessibilityManager? = null
    private var watched = false
    private val accListener =
        android.view.accessibility.AccessibilityManager.AccessibilityStateChangeListener { refreshAcc() }

    /** App 一起来就挂监听：无障碍开了/关了都是秒级感知，不靠用户去点刷新 */
    fun watch(ctx: Context) {
        appCtx = ctx.applicationContext
        refreshAcc()
        if (watched) return
        try {
            val c = ctx.applicationContext
            val m = c.getSystemService(Context.ACCESSIBILITY_SERVICE)
                as android.view.accessibility.AccessibilityManager
            am = m
            m.addAccessibilityStateChangeListener(accListener)
            watched = true
        } catch (_: Throwable) {
        }
    }

    /** 重新读一次真实状态；返回当前是否开启 */
    fun refreshAcc(): Boolean {
        val c = appCtx ?: return accEnabled
        val on = isAccessibilityEnabled(c)
        if (on != accEnabled) accEnabled = on
        if (!on && running && auto) stop("无障碍权限已关闭，已停止自动卸载")
        return on
    }

    /** 无障碍权限有没有真的开（用户随时可能去设置里关掉） */
    fun isAccessibilityEnabled(ctx: Context): Boolean {
        // 1) 直接读系统设置里的已启用列表：比 AccessibilityManager 的缓存更即时
        try {
            val flat = android.content.ComponentName(ctx, UninstallService::class.java)
                .flattenToString()
            val short = android.content.ComponentName(ctx, UninstallService::class.java)
                .flattenToShortString()
            val s = android.provider.Settings.Secure.getString(
                ctx.contentResolver,
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: ""
            if (s.isNotEmpty()) {
                val hit = s.split(':').any { it.equals(flat, true) || it.equals(short, true) }
                if (hit) return true
                // 有些 ROM 存的是简写（包名/类名），再做一次包含判断
                if (s.contains(UninstallService::class.java.name)) return true
            }
        } catch (_: Throwable) {
        }
        // 2) 再用 AccessibilityManager 兜底
        return try {
            val m = ctx.getSystemService(Context.ACCESSIBILITY_SERVICE)
                as android.view.accessibility.AccessibilityManager
            m.getEnabledAccessibilityServiceList(
                android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK
            ).any { info ->
                val si = info.resolveInfo?.serviceInfo ?: return@any false
                si.packageName == ctx.packageName && si.name == UninstallService::class.java.name
            }
        } catch (_: Throwable) {
            false
        }
    }

    /** 系统应用（没有更新过的内置应用）基本卸不掉，提前告诉用户，别等失败才知道 */
    fun isSystemApp(ctx: Context, pkg: String): Boolean {
        return try {
            val ai = ctx.packageManager.getApplicationInfo(pkg, 0)
            val sys = (ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
            val updated = (ai.flags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            sys && !updated
        } catch (_: Throwable) {
            false
        }
    }

    fun openAccessibilitySettings(ctx: Context) {
        try {
            val i = Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
        } catch (_: Throwable) {
        }
    }

    fun start(ctx: Context, jobs: List<Job>, autoMode: Boolean) {
        if (jobs.isEmpty() || running) return
        appCtx = ctx.applicationContext
        queue = ArrayList(jobs)
        auto = autoMode
        running = true
        total = jobs.size
        doneCount = 0
        results = emptyList()
        message = null
        currentPkg = null
        expectedPackage = null
        dismissMode = false
        register(appCtx ?: return)
        next()
    }

    fun stop(reason: String? = null) {
        if (!running) {
            if (reason != null) message = reason
            return
        }
        running = false
        expectedPackage = null
        dismissMode = false
        currentPkg = null
        currentLabel = ""
        cancelTimeout()
        unregister()
        if (reason != null) message = reason
    }

    /** 无障碍服务点完一次，通知一下（目前只用来避免点了没反应时干等） */
    fun noteClicked() {}

    private fun register(c: Context) {
        if (receiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val action = intent?.action ?: return
                if (action != Intent.ACTION_PACKAGE_REMOVED && action != Intent.ACTION_PACKAGE_FULLY_REMOVED) return
                val pkg = intent.data?.schemeSpecificPart ?: return
                if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
                onRemoved(pkg)
            }
        }
        receiver = r
        try {
            val f = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_FULLY_REMOVED)
                addDataScheme("package")
            }
            if (Build.VERSION.SDK_INT >= 33) {
                c.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED)
            } else {
                ContextCompat.registerReceiver(c, r, f, ContextCompat.RECEIVER_NOT_EXPORTED)
            }
        } catch (_: Throwable) {
            receiver = null
        }
    }

    private fun unregister() {
        val r = receiver ?: return
        receiver = null
        try { appCtx?.unregisterReceiver(r) } catch (_: Throwable) {}
    }

    private fun onRemoved(pkg: String) {
        if (!running) return
        if (pkg == currentPkg) {
            val name = currentLabel
            results = results + Result(name, pkg, true)
            currentPkg = null
            doneCount += 1
            cancelTimeout()
            // 结果页（完成/下一步）顺手点掉：不挡路就更快，挡路时也能被清掉
            dismissMode = true
            main.postDelayed({ try { UninstallService.instance?.kick() } catch (_: Throwable) {} }, 320)
            // 不等结果页点完，立刻进入下一个：能自动弹的 ROM 走最快那条路
            main.postDelayed({
                dismissMode = false
                if (running) next()
            }, 420)
            return
        }
        // 用户自己顺手在别处卸掉了其中一个，从队列里剔掉就行
        val idx = queue.indexOfFirst { it.pkg == pkg }
        if (idx >= 0) {
            queue.removeAt(idx)
            total = (total - 1).coerceAtLeast(doneCount)
        }
    }

    private fun next() {
        val job = queue.removeFirstOrNull()
        if (job == null) {
            finish()
            return
        }
        val c = appCtx ?: run { finish(); return }
        dismissMode = false
        currentPkg = job.pkg
        currentLabel = job.label
        expectedPackage = if (auto) job.pkg else null
        FileOps.uninstall(c, job.pkg)
        scheduleTimeout(if (auto) 25_000L else 90_000L)
    }

    private fun scheduleTimeout(ms: Long) {
        cancelTimeout()
        val r = Runnable {
            if (!running) return@Runnable
            // 自动模式中途被关掉无障碍，这种是全局问题，直接停
            val c = appCtx
            if (auto && c != null && !isAccessibilityEnabled(c)) {
                stop("无障碍权限被关闭，已停止自动卸载")
                return@Runnable
            }
            // 单个应用卡住（比如系统应用卸不掉、弹窗没弹出来）：记失败，继续下一个，不卡整批
            noteFailed("等待超时：系统没有完成卸载（可能是系统应用或弹窗被拦截）")
        }
        timeout = r
        main.postDelayed(r, ms)
    }

    private fun cancelTimeout() {
        timeout?.let { main.removeCallbacks(it) }
        timeout = null
    }

    /** 无障碍服务在失败页上告诉我们“这个卸不掉”，记下来并继续下一个 */
    fun noteFailed(reason: String) {
        if (!running) return
        val pkg = currentPkg ?: return
        val name = currentLabel
        results = results + Result(name, pkg, false, reason)
        currentPkg = null
        expectedPackage = null
        doneCount += 1
        cancelTimeout()
        dismissMode = true
        main.postDelayed({ try { UninstallService.instance?.kick() } catch (_: Throwable) {} }, 260)
        main.postDelayed({
            dismissMode = false
            if (running) next()
        }, 700)
    }

    private fun finish() {
        val ok = results.count { it.ok }
        val bad = results.count { !it.ok }
        stop(null)
        message = when {
            results.isEmpty() -> "没有应用被处理"
            bad == 0 -> "已卸载 $ok 个应用"
            ok == 0 -> "全部失败：$bad 个都没卸掉，原因见下面的列表"
            else -> "成功 $ok 个，失败 $bad 个（原因见下面的列表）"
        }
        currentLabel = ""
    }
}
