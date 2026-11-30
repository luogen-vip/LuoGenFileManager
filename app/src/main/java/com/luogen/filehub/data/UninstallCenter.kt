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

    /** 发起卸载的 Activity：从 Activity 发起才不会被系统的“后台启动限制”拦掉 */
    private var activityRef: java.lang.ref.WeakReference<android.app.Activity>? = null
    private var pendingLaunch: Job? = null
    private var retries = 0
    /** 这一次的系统卸载弹窗到底有没有真的弹出来（无障碍服务看到窗口就置真） */
    private var dialogSeen = false
    private var clickDog: Runnable? = null

    /** 从 Dialog 里拿到的 Context 往往是被包了一层的，往上剥到 Activity */
    private fun findActivity(c: Context?): android.app.Activity? {
        var x = c
        var guard = 0
        while (x is android.content.ContextWrapper && guard < 10) {
            if (x is android.app.Activity) return x
            x = x.baseContext
            guard++
        }
        return null
    }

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

    /** 唯一真相：这个包现在还在不在系统里（不依赖任何弹窗/Toast/广播） */
    fun isInstalled(ctx: Context, pkg: String): Boolean {
        return try {
            ctx.packageManager.getPackageInfo(pkg, 0)
            true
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
        activityRef = findActivity(ctx)?.let { java.lang.ref.WeakReference(it) }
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
        pendingLaunch = null
        cancelClickDog()
        cancelTimeout()
        unregister()
        if (reason != null) message = reason
    }

    /** 无障碍服务看到系统卸载窗口了：说明这次弹窗成功了，不需要重发 */
    fun noteDialogSeen() {
        dialogSeen = true
    }

    /**
     * 无障碍服务点完一次「卸载」。
     * 有些 ROM 对系统应用只弹一个 Toast 说不能卸载，弹窗直接关掉：
     * 既不会有 PACKAGE_REMOVED，也抓不到失败页。这里点完就开始看门，
     * 5 秒内既没卸掉、也没收到失败，就直接判定失败并继续下一个，绝不干等。
     */
    fun noteClicked() {
        if (!running) return
        val pkg = currentPkg ?: return
        cancelClickDog()
        val r = Runnable {
            if (!running || currentPkg != pkg) return@Runnable
            noteFailed("点了卸载但系统没有完成（可能是系统应用被拒绝）")
        }
        clickDog = r
        main.postDelayed(r, 5000L)
    }

    private fun cancelClickDog() {
        clickDog?.let { main.removeCallbacks(it) }
        clickDog = null
    }

    /** 窗口焦点回来了（系统弹窗关掉、我们重新可见）：把被系统拦住的发起补上 */
    fun onFocus(has: Boolean) {
        if (!has) return
        if (running && pendingLaunch != null) tryLaunch()
    }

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
            val ctx = appCtx
            // 先别急着记成功：等 350ms 再问系统“这个包还在不在”。
            // 系统应用“卸载”常常只是卸掉更新、还原成出厂版本，包还在——那种不能算成功。
            main.postDelayed({
                val stillThere = ctx != null && isInstalled(ctx, pkg)
                if (stillThere) {
                    results = results + Result(
                        name, pkg, false,
                        "系统提示已卸载，但应用仍在（系统应用通常只能卸载更新，会还原成出厂版本）"
                    )
                } else {
                    results = results + Result(name, pkg, true)
                }
            }, 350)
            currentPkg = null
            pendingLaunch = null
            cancelClickDog()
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
        if (appCtx == null) {
            finish()
            return
        }
        dismissMode = false
        currentPkg = job.pkg
        currentLabel = job.label
        expectedPackage = if (auto) job.pkg else null
        dialogSeen = false
        retries = 0
        cancelClickDog()
        pendingLaunch = job
        tryLaunch()
        scheduleTimeout(if (auto) 12_000L else 90_000L)
    }

    /**
     * Android 10 以后，“看不见的界面”是没资格再拉起系统界面的：
     * 上一个卸载弹窗还盖在上面、我们的界面没焦点时直接 startActivity，会被系统默默吃掉，
     * 表现就是“这个应用压根没弹出来”。所以这里等焦点回来再发，最多等 1.2 秒兜底。
     */
    private fun tryLaunch() {
        val job = pendingLaunch ?: return
        if (!running || currentPkg != job.pkg) return
        val act = activityRef?.get()
        if (act != null && !act.hasWindowFocus()) {
            main.postDelayed({
                if (pendingLaunch === job && running) forceLaunch(job)
            }, 1200)
            return
        }
        forceLaunch(job)
    }

    private fun forceLaunch(job: Job) {
        if (pendingLaunch !== job) return
        pendingLaunch = null
        val ctx = activityRef?.get() ?: appCtx ?: return
        FileOps.uninstall(ctx, job.pkg)
        if (auto) scheduleSeenCheck(job)
    }

    /** 发了之后 2 秒还没看到弹窗：说明被系统拦了，重发，最多 2 次 */
    private fun scheduleSeenCheck(job: Job) {
        main.postDelayed({
            if (!running || currentPkg != job.pkg) return@postDelayed
            if (dialogSeen) return@postDelayed
            if (retries >= 2) return@postDelayed
            retries++
            pendingLaunch = job
            forceLaunch(job)
        }, 2000L)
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
        val ctx = appCtx
        // 反着也要核对：广播可能没来，但包其实已经没了，这种要按成功算
        if (ctx != null && !isInstalled(ctx, pkg)) {
            results = results + Result(name, pkg, true)
            currentPkg = null
            pendingLaunch = null
            cancelClickDog()
            doneCount += 1
            cancelTimeout()
            dismissMode = true
            main.postDelayed({
                dismissMode = false
                if (running) next()
            }, 500)
            return
        }
        // 确认这个包确实还在，再把原因说得更准确
        val stillThere = ctx != null && isInstalled(ctx, pkg)
        val finalReason = if (stillThere && (reason.startsWith("点了卸载") || reason.startsWith("等待超时"))) {
            "没有真正卸载：应用仍在（系统应用通常只能卸载更新、还原出厂版本）"
        } else {
            reason
        }
        results = results + Result(name, pkg, false, finalReason)
        currentPkg = null
        pendingLaunch = null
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
