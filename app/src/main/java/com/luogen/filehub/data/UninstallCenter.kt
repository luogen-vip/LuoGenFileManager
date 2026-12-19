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
    data class Result(
        val label: String,
        val pkg: String,
        val ok: Boolean,
        val reason: String = "",
        /** 用户自己点了「取消」：既不算成功，也不算失败 */
        val cancelled: Boolean = false
    )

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

    /** 允许无障碍「顺手关掉」系统的结果页（哪怕已经跑完/是手动模式，也别让完成按钮挡在那） */
    var canTidy by mutableStateOf(false)
        private set

    private val main = Handler(Looper.getMainLooper())
    private var queue = ArrayList<Job>()
    private var appCtx: Context? = null
    private var receiver: BroadcastReceiver? = null
    private var currentPkg: String? = null
    private var autoGraceChecks = 0
    private var timeout: Runnable? = null

    /** 发起卸载的 Activity：从 Activity 发起才不会被系统的“后台启动限制”拦掉 */
    private var activityRef: java.lang.ref.WeakReference<android.app.Activity>? = null
    private var pendingLaunch: Job? = null
    private var retries = 0
    /** 这一次的系统卸载弹窗到底有没有真的弹出来（无障碍服务看到窗口就置真） */
    private var dialogSeen = false
    /** 这一次的系统窗口里出现过「已卸载 / 卸载失败」这类结果页 */
    private var resultSeen = false
    /** 每个包重试过几次：能卸的尽量别失败，失败自动再试一次 */
    private val retriesByPkg = HashMap<String, Int>()

    /** 当前这个是不是「第一次失败、正在重试」 */
    var retrying by mutableStateOf(false)
        private set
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

    /** 匹配「已卸载但保留了数据」的记录：这类包还在 PackageManager 里，但不能算装着 */
    private const val MATCH_UNINSTALLED = 0x00002000

    /**
     * 唯一真相：这个包现在还在不在系统里（不依赖任何弹窗/Toast/广播）。
     *
     * 不能只用 getPackageInfo 能不能查到——很多 ROM 卸载时会默认「保留应用数据」，
     * 包记录还留在 PackageManager 里，getPackageInfo 照样能拿到，于是被误判成
     * 「卸载了但应用仍在」。真正的标志是 ApplicationInfo.FLAG_INSTALLED：
     * 保留数据的已卸载包，这个位是 0。
     */
    fun isInstalled(ctx: Context, pkg: String): Boolean {
        return try {
            val ai = ctx.packageManager.getApplicationInfo(pkg, MATCH_UNINSTALLED)
            (ai.flags and android.content.pm.ApplicationInfo.FLAG_INSTALLED) != 0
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
        auto = autoMode
        running = true
        canTidy = true
        total = jobs.size
        doneCount = 0
        results = emptyList()
        message = null
        currentPkg = null
        expectedPackage = null
        dismissMode = false
        resultSeen = false
        retriesByPkg.clear()
        retrying = false
        // 系统自带应用（没被更新过的）系统根不允许删：自动模式弹了也是白弹，还会卡在「完成」页。
        // 这类直接秒判 + 给准确原因，不占用户时间；手动模式不拦，让用户自己去系统里试。
        val runList = ArrayList<Job>()
        if (autoMode) {
            for (j in jobs) {
                if (isSystemApp(ctx, j.pkg)) {
                    results = results + Result(
                        j.label, j.pkg, false,
                        "系统自带应用：系统只允许卸载更新（还原成出厂版本），本体删不掉，已跳过"
                    )
                    doneCount += 1
                } else runList.add(j)
            }
        } else {
            runList.addAll(jobs)
        }
        queue = runList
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
        canTidy = false
        if (reason != null) message = reason
    }

    /** 无障碍服务看到系统卸载窗口了：说明这次弹窗成功了，不需要重发 */
    fun noteDialogSeen() {
        dialogSeen = true
        // 手动模式没有「我点了卸载」这个信号，只能一看到弹窗就开始盯包：包没了就是成功
        if (!auto) currentPkg?.let { if (poller == null) startFastPoll(it) }
    }

    /** 无障碍服务在系统窗口里看到了「已卸载 / 卸载成功 / 卸载失败」这类结果页 */
    fun noteResultSeen() {
        resultSeen = true
    }

    /**
     * 系统那个卸载窗口没了（被关掉 / 用户点取消 / 被系统收走）。
     * 手动模式全靠这个判断「用户点了取消」：包还在、也没有结果页 → 就是取消。
     */
    fun noteDialogClosed() {
        if (!running) return
        val pkg = currentPkg ?: return
        val ctx = appCtx ?: return
        if (!isInstalled(ctx, pkg)) return   // 包真没了，广播/轮询会记成功
        if (resultSeen) {
            // 系统嘴上说卸载成功、包却还在：就是「只卸了更新」那一类
            noteFailed("系统提示已卸载，但应用仍在（只卸掉了更新、还原成出厂版本）")
            return
        }
        if (auto) return   // 自动模式弹窗消失交给点击看门狗判断，避免误判成取消
        noteCancelled("你在系统弹窗里点了「取消」，没有卸载")
    }

    /** 用户自己取消了：单独一类，既不算成功也不算失败 */
    fun noteCancelled(reason: String) {
        if (!running) return
        val pkg = currentPkg ?: return
        finishOne(Result(currentLabel, pkg, false, reason, cancelled = true))
        main.postDelayed({ try { UninstallService.instance?.kick() } catch (_: Throwable) {} }, 120)
        main.postDelayed({ if (running) next() }, 260)
    }

    /** 只清当前这一单的状态，不记账（重试时用） */
    private fun clearCurrent() {
        currentPkg = null
        expectedPackage = null
        pendingLaunch = null
        cancelClickDog()
        cancelTimeout()
        dismissMode = true
        resultSeen = false
    }

    /** 收尾一个：清状态、计数、切到「只点关闭」模式 */
    private fun finishOne(r: Result) {
        results = results + r
        clearCurrent()
        doneCount += 1
    }

    /** 失败但还有救：放回队头再试一次（每个包最多一次），不记结果也不占进度 */
    private fun maybeRetry(pkg: String, name: String): Boolean {
        val ctx = appCtx ?: return false
        if (isSystemApp(ctx, pkg)) return false
        val n = retriesByPkg[pkg] ?: 0
        if (n >= 1) return false
        retriesByPkg[pkg] = n + 1
        queue.add(0, Job(pkg, name))
        clearCurrent()
        return true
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
        // 点完就开高频轮询：这个包一消失（250ms 内）立刻算成功，不等广播、不等弹窗
        startFastPoll(pkg)
        val r = Runnable {
            if (!running || currentPkg != pkg) return@Runnable
            val ctx = appCtx
            // 删除正在进行时包还在：再等 1.2 秒，别在 PACKAGE_REMOVED 到达前就判失败，
            // 否则会先入重试队列，广播落在 0.9 秒空档里导致成功记录丢失。
            if (ctx != null && isInstalled(ctx, pkg)) {
                main.postDelayed({
                    if (running && currentPkg == pkg) {
                        noteFailed("点了卸载但系统没有完成（可能是系统应用被拒绝）")
                    }
                }, 1200L)
            } else {
                noteFailed("点了卸载但系统没有完成（可能是系统应用被拒绝）")
            }
        }
        clickDog = r
        main.postDelayed(r, 2200L)
    }

    private var poller: Runnable? = null

    /** 每 250ms 问一次系统「这个包还在不在」，最多问 6 秒；不在了就当场记成功 */
    private fun startFastPoll(pkg: String) {
        stopFastPoll()
        val ctx = appCtx ?: return
        var left = 24
        val r = object : Runnable {
            override fun run() {
                if (!running || currentPkg != pkg || left-- <= 0) { poller = null; return }
                if (!isInstalled(ctx, pkg)) {
                    poller = null
                    onRemoved(pkg)
                    return
                }
                main.postDelayed(this, 250)
            }
        }
        poller = r
        main.postDelayed(r, 250)
    }

    private fun stopFastPoll() {
        poller?.let { main.removeCallbacks(it) }
        poller = null
    }

    private fun cancelClickDog() {
        clickDog?.let { main.removeCallbacks(it) }
        clickDog = null
        stopFastPoll()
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
            // 先别急着记成功：等一会儿再问系统「这个包还在不在」。
            // 系统应用「卸载」常常只是卸掉更新、还原成出厂版本，包还在——那种不能算成功。
            // 复查完由 verifyRemoved 负责记账 + 进下一个（这里不能再抢着 next，否则会串到下一单上）
            currentPkg = null
            pendingLaunch = null
            cancelClickDog()
            cancelTimeout()
            resultSeen = false
            // 结果页（完成/下一步）顺手点掉：不挡路就更快，挡路时也能被清掉
            dismissMode = true
            main.postDelayed({ try { UninstallService.instance?.kick() } catch (_: Throwable) {} }, 120)
            main.postDelayed({ verifyRemoved(pkg, name, 2) }, 140)
            return
        }
        // 队列里已经卸掉的（包括“点了但广播晚到”的重试项）：按成功记账，不能静默剔除。
        // 否则应用确实卸掉了，结果列表和「已卸载 N 个」统计都会少一个。
        val idx = queue.indexOfFirst { it.pkg == pkg }
        if (idx >= 0) {
            val name = queue[idx].label
            queue.removeAt(idx)
            finishOne(Result(name, pkg, true))
            // 不在这里抢着 next：noteFailed 的重试流程已经排了 900ms 后的 next，
            // 两边同时调用会把队列里的下一个应用直接跳过。
            return
        }
    }

    /**
     * 复查「到底卸掉了没有」。PackageManager 有缓存，隔 400ms 再看一次更准；
     * 两次都说还在，才判失败（并且会触发一次自动重试）。
     */
    private fun verifyRemoved(pkg: String, name: String, left: Int) {
        if (!running) return
        val ctx = appCtx
        val still = ctx != null && isInstalled(ctx, pkg)
        if (still && left > 0) {
            main.postDelayed({ verifyRemoved(pkg, name, left - 1) }, 320)
            return
        }
        if (still) {
            if (maybeRetry(pkg, name)) {
                main.postDelayed({ try { UninstallService.instance?.kick() } catch (_: Throwable) {} }, 150)
                main.postDelayed({ if (running) next() }, 900)
                return
            }
            finishOne(
                Result(
                    name, pkg, false,
                    if (ctx != null && isSystemApp(ctx, pkg))
                        "系统提示已卸载，但应用仍在（系统应用只卸掉了更新、还原成出厂版本）"
                    else "系统提示已卸载，但应用仍在（重试一次仍未成功）"
                )
            )
        } else {
            finishOne(Result(name, pkg, true))
        }
        // 点掉结果页的同时就把下一个发出去，不等它动画演完
        main.postDelayed({ try { UninstallService.instance?.kick() } catch (_: Throwable) {} }, 40)
        main.postDelayed({ try { UninstallService.instance?.kick() } catch (_: Throwable) {} }, 180)
        main.postDelayed({
            if (running) next()
        }, 120)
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
        // 整批期间都允许点「完成/确定/关闭」这类收尾按钮：上个应用的结果页不点掉，下一个就弹不出来
        dismissMode = true
        currentPkg = job.pkg
        currentLabel = job.label
        retrying = (retriesByPkg[job.pkg] ?: 0) > 0
        expectedPackage = if (auto) job.pkg else null
        autoGraceChecks = 0
        dialogSeen = false
        retries = 0
        cancelClickDog()
        pendingLaunch = job
        tryLaunch()
        scheduleTimeout(if (auto) 30_000L else 90_000L)
    }

    /**
     * 以前这里要等「我们的界面重新拿到焦点」才敢发下一个，焦点被上一个结果页占着时
     * 每个应用都要白等 1.2 秒——这就是「下一个弹得慢」的主凶。
     *
     * 其实我们的界面一直在前台栈里（只是焦点被系统弹窗拿走），这种状态下 startActivity 是被允许的。
     * 所以现在直接发；万一这一次被系统吃掉，scheduleSeenCheck 会在 1.2 秒内补发，
     * 补发比干等快得多。
     */
    private fun tryLaunch() {
        val job = pendingLaunch ?: return
        if (!running || currentPkg != job.pkg) return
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
            if (retries >= 3) {
                // 连弹三次都没出来：基本就是系统拦了，别干等到超时
                noteFailed("系统没有弹出卸载界面（可能被后台启动限制拦住了）")
                return@postDelayed
            }
            retries++
            pendingLaunch = job
            forceLaunch(job)
        }, 1200L)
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
            // 几 GB 的大应用删 APK+data 可能超过 30 秒。包还在时先多等两轮，
            // 不能刚到 8 秒就记失败、又重新拉起一次卸载，最后把真正的成功记录冲掉。
            val still = if (auto && c != null && currentPkg != null) isInstalled(c, currentPkg!!) else false
            if (still && autoGraceChecks < 2) {
                autoGraceChecks++
                scheduleTimeout(20_000L)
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
            finishOne(Result(name, pkg, true))
            main.postDelayed({
                if (running) next()
            }, 160)
            return
        }
        // 确认这个包确实还在，再把原因说得更准确
        val stillThere = ctx != null && isInstalled(ctx, pkg)
        val finalReason = if (stillThere && (reason.startsWith("点了卸载") || reason.startsWith("等待超时"))) {
            "没有真正卸载：应用仍在（系统应用通常只能卸载更新、还原出厂版本）"
        } else {
            reason
        }
        if (maybeRetry(pkg, name)) {
            main.postDelayed({ try { UninstallService.instance?.kick() } catch (_: Throwable) {} }, 150)
            main.postDelayed({ if (running) next() }, 900)
            return
        }
        finishOne(Result(name, pkg, false, finalReason))
        // 失败大多停在「应用并未卸载/完成」的结果页上：多补几脚，别让那页挡着下一个
        main.postDelayed({ try { UninstallService.instance?.kick() } catch (_: Throwable) {} }, 120)
        main.postDelayed({ try { UninstallService.instance?.kick() } catch (_: Throwable) {} }, 480)
        main.postDelayed({ try { UninstallService.instance?.kick() } catch (_: Throwable) {} }, 820)
        main.postDelayed({
            if (running) next()
        }, 620)
    }

    private fun finish() {
        val ok = results.count { it.ok }
        val cancel = results.count { it.cancelled }
        val bad = results.count { !it.ok && !it.cancelled }
        stop(null)
        // 跑完也再收拾一下尾巴：系统那个「已卸载 · 完成」不点掉会一直挂在屏幕上
        canTidy = true
        // 最后这一页有时候比我们慢半拍才出来，所以盯 4.5 秒、隔一会儿补一脚，别只踢两次
        listOf(150L, 400L, 800L, 1300L, 1900L, 2600L, 3400L, 4200L).forEach { ms ->
            main.postDelayed({ try { UninstallService.instance?.kick() } catch (_: Throwable) {} }, ms)
        }
        main.postDelayed({ canTidy = false }, 4500)
        message = when {
            results.isEmpty() -> "没有应用被处理"
            cancel == 0 && bad == 0 -> "已卸载 $ok 个应用"
            ok == 0 && bad == 0 -> "全部取消：$cancel 个都没有卸载"
            ok == 0 -> buildString {
                append("没有一个卸载成功：失败 $bad 个")
                if (cancel > 0) append("，取消 $cancel 个")
                append("（原因见下面的列表）")
            }
            else -> buildString {
                append("成功 $ok 个")
                if (cancel > 0) append("，取消 $cancel 个")
                if (bad > 0) append("，失败 $bad 个")
                if (bad > 0) append("（原因见下面的列表）")
            }
        }
        currentLabel = ""
    }
}
