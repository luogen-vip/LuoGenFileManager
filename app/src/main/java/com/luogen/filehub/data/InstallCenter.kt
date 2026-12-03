package com.luogen.filehub.data

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 批量安装的“总指挥”，和 UninstallCenter 是一对：
 * - 一个一个把安装包丢给系统安装器（ACTION_VIEW），装完一个再开下一个；
 * - 自动模式时让无障碍服务去点「继续安装 / 我已了解 / 完成」这些按钮；
 * - 成败不靠页面文字猜，靠 PackageManager 真问：包装上了（或 lastUpdateTime 变了）才算成功。
 */
object InstallCenter {

    data class Job(val path: String, val label: String) {
        /** 0=直接进系统安装器(ACTION_INSTALL_PACKAGE) 1=Session 通道 2=打开安装包(ACTION_VIEW) */
        var channel: Int = 0
        /** 已经自动重试过一次（同一个包最多重试一次，免得无限循环） */
        var retried: Boolean = false
        /** 「点不动」出现过几次（第一次只换通道，不当失败） */
        var stuckCount: Int = 0
        /** 「安装未知应用」权限还没开时，等了多少轮（每轮 1.5 秒） */
        var permTries: Int = 0
    }

    data class Result(
        val label: String,
        val path: String,
        val ok: Boolean,
        val reason: String = "",
        /** 用户自己在系统窗口里取消了 */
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
    var message by mutableStateOf<String?>(null)
        private set

    /** 诊断行：无障碍此刻到底看到了什么页面（给用户截图看，也方便定位问题） */
    var debugLine by mutableStateOf("")
        private set

    /** 安装过程记录：系统安装页在前台时用户看不到对话框，所以这些要留到结果页给用户看 */
    var logs by mutableStateOf<List<String>>(emptyList())
        private set

    private fun stamp(): String {
        val c = java.util.Calendar.getInstance()
        return "%02d:%02d:%02d".format(
            c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE), c.get(java.util.Calendar.SECOND)
        )
    }

    fun log(msg: String) {
        val line = stamp() + " " + msg.take(60)
        val old = logs
        if (old.isNotEmpty() && old.last().substringAfter(' ') == line.substringAfter(' ')) return
        val next = ArrayList(old)
        next.add(line)
        while (next.size > 24) next.removeAt(0)
        logs = next
    }

    fun setDebug(v: String) { debugLine = v; log(v) }
    /** 只更新诊断行，不写进过程记录（避免同一屏刷两遍） */
    fun setDebugQuiet(v: String) { debugLine = v }
    fun clearDebug() { debugLine = "" }
    fun clearLogs() { logs = emptyList() }

    /** 装完了，正在点「完成」收尾：这期间无障碍只点关闭类按钮 */
    var closing by mutableStateOf(false)
        private set

    /** 整批结束后的收尾（别让系统那个「完成」留在屏幕上） */
    var tidy by mutableStateOf(false)
        private set

    /** 无障碍服务可以动手吗（自动跑批 / 收尾 / 装完关窗） */
    val clickable: Boolean get() = running || tidy

    val autoRunning: Boolean get() = running && auto

    private val main = Handler(Looper.getMainLooper())
    private var queue = ArrayList<Job>()
    private var appCtx: Context? = null
    private var cur: Job? = null
    private var beforeInstalled = false
    private var beforeUpdate = 0L
    private var timeout: Runnable? = null
    private var poller: Runnable? = null
    private var ticker: Runnable? = null
    /** 当前这个包是什么时候拉起的 / 安装界面最后一次出现在什么时候 */
    private var launchedAt = 0L
    private var lastUiAt = 0L
    private var uiSeen = false
    private var seenAnyUi = false
    private var quicklyGoneLogged = false
    private var broughtFront = false
    /** 我们自己的界面现在是不是在前台（Android 10+ 从后台起界面会被系统拦掉，起来也会马上被收掉） */
    @Volatile
    var appFg: Boolean = false
        private set

    fun setAppFg(v: Boolean) {
        appFg = v
    }

    /** 还有没有下一个包（批量连装中） */
    val hasMore: Boolean get() = running && queue.isNotEmpty()
    /** 最近一次拉起系统安装器的时间（刚拉起那几秒绝不按返回） */
    var lastLaunchAt: Long = 0L
        private set
    fun backAllowed(): Boolean = System.currentTimeMillis() - lastLaunchAt > 3000L
    /** 收尾之后，到点才拉下一个（给「完成」页留退场时间） */
    private var nextAt = 0L
    /** 每次开新任务 +1：旧任务的延时回调看到代次不对就自己作废，绝不抢跑 */
    private var launchToken = 0
    /** 给界面看的实时状态：正在等确认页 / 正在安装 / 已装好 */
    var stage by mutableStateOf("")
        private set

    fun isInstalled(ctx: Context, pkg: String): Boolean = UninstallCenter.isInstalled(ctx, pkg)

    /** 从安装包里读出包名（读不到就算了，那种只能靠页面文字判断） */
    private fun pkgOf(ctx: Context, path: String): String? = try {
        ctx.packageManager.getPackageArchiveInfo(path, 0)?.packageName
    } catch (_: Throwable) {
        null
    }

    /** 安装包里写的 versionCode */
    private fun archiveVersion(ctx: Context, path: String): Long = try {
        val ai = ctx.packageManager.getPackageArchiveInfo(
            path, android.content.pm.PackageManager.GET_ACTIVITIES
        )
        if (ai == null) 0L else {
            if (android.os.Build.VERSION.SDK_INT >= 28) ai.longVersionCode
            else @Suppress("DEPRECATION") ai.versionCode.toLong()
        }
    } catch (_: Throwable) {
        0L
    }

    /** 安装包里写的 versionName（提示里给人看的） */
    private fun archiveVersionName(ctx: Context, path: String): String? = try {
        ctx.packageManager.getPackageArchiveInfo(path, 0)?.versionName
    } catch (_: Throwable) {
        null
    }

    /** 手机上已装的 versionName */
    private fun installedVersionName(ctx: Context, pkg: String): String? = try {
        @Suppress("DEPRECATION")
        ctx.packageManager.getPackageInfo(pkg, 0)?.versionName
    } catch (_: Throwable) {
        null
    }

    /** 手机上已装的 versionCode */
    private fun installedVersion(ctx: Context, pkg: String): Long = try {
        val pi = ctx.packageManager.getPackageInfo(pkg, 0)
        if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode
        else @Suppress("DEPRECATION") pi.versionCode.toLong()
    } catch (_: Throwable) {
        0L
    }

    /** 最近一次看到系统在「正在安装 / 正在优化」的时间 */
    var installingAt = 0L
        private set

    fun noteInstalling() {
        installingAt = System.currentTimeMillis()
    }

    private fun updateTimeOf(ctx: Context, pkg: String): Long = try {
        val pi = if (android.os.Build.VERSION.SDK_INT >= 33)
            ctx.packageManager.getPackageInfo(pkg, android.content.pm.PackageManager.PackageInfoFlags.of(0))
        else
            @Suppress("DEPRECATION") ctx.packageManager.getPackageInfo(pkg, 0)
        pi.lastUpdateTime
    } catch (_: Throwable) {
        -1L
    }

    fun start(ctx: Context, jobs: List<Job>, autoMode: Boolean) {
        if (jobs.isEmpty()) return
        // 上一轮还没收尾（最常见是反复点同一个包）：先把它彻底停掉，
        // 否则旧的定时器/轮询还在跑，会一直报「正在安装」，界面也停在上一个包的结果上
        if (running) {
            try { stop(null) } catch (_: Throwable) {}
            System.gc()
        }
        appCtx = ctx.applicationContext
        queue = ArrayList(jobs)
        auto = autoMode
        running = true
        total = jobs.size
        doneCount = 0
        results = emptyList()
        logs = emptyList()
        debugLine = ""
        message = null
        currentLabel = ""
        stage = ""
        closing = false
        tidy = false
        lastUiAt = 0L
        uiSeen = false
        seenAnyUi = false
        // 上一批留下的「系统正在安装」时间戳必须清掉：
        // 不清的话，新一批一进去就被当成「上一次还在装」，既不拉起界面，界面也一直卡在
        // 「系统正在安装，继续等…」，只有杀掉进程才会恢复。
        installingAt = 0L
        lastLaunchAt = 0L
        quicklyGoneLogged = false
        try { AutoInstallEngine.reset() } catch (_: Throwable) {}
        next()
        startTicker()
    }

    fun stop(reason: String? = null) {
        if (!running) {
            if (reason != null) message = reason
            return
        }
        running = false
        closing = false
        currentLabel = ""
        cur = null
        launchToken++
        stage = ""
        cancelTimeout()
        stopPoll()
        stopTicker()
        try { AutoInstallEngine.reset() } catch (_: Throwable) {}
        clearProgress()
        clearPending()
        // 用户手动停下时把还赖在屏幕上的安装页也收掉，别留着让下一次点安装又撞上它
        try { UninstallService.instance?.dismissLeftover() } catch (_: Throwable) {}
        if (reason != null) message = reason
    }

    /**
     * 光靠无障碍事件不可靠：有的 ROM 的安装界面不发事件，或者我们启动时事件已经错过。
     * 这里每 300ms 主动催一次，保证一定有人去看那一页。
     */
    private fun startTicker() {
        stopTicker()
        val r = object : Runnable {
            override fun run() {
                if (!running) {
                    ticker = null
                    return
                }
                val now = System.currentTimeMillis()
                val job = cur
                // 每轮都主动看一眼安装界面还在不在（有些 ROM 压根不发无障碍事件）
                if (job != null) {
                    val visible = try { UninstallService.instance?.installerVisible() ?: false } catch (_: Throwable) { false }
                    if (visible) {
                        if (!uiSeen) log("看到安装界面：${job.label}")
                        lastUiAt = now
                        uiSeen = true
                        seenAnyUi = true
                    }
                }
                // 刚拉起 2~8 秒内安装页就没了、包又没装上：说明系统把安装页收回去了（不是我们按返回）
                if (job != null && lastLaunchAt > 0 && !quicklyGoneLogged) {
                    val d = now - lastLaunchAt
                    if (d in 1200..8000) {
                        val vis = try { UninstallService.instance?.installerVisible() ?: false } catch (_: Throwable) { false }
                        val ctx2 = appCtx
                        val pkg2 = if (ctx2 != null) try { pkgOf(ctx2, job.path) } catch (_: Throwable) { null } else null
                        val ins2 = ctx2 != null && pkg2 != null &&
                            isInstalled(ctx2, pkg2) && (!beforeInstalled || updateTimeOf(ctx2, pkg2) > beforeUpdate)
                        if (!vis && !ins2) {
                            quicklyGoneLogged = true
                            if (!job.retried) {
                                // 安装页闪一下就退回我们 APP（最后一个包最常这样）：同一个包最多重拉一次
                                job.retried = true
                                log("「${job.label}」的安装页刚拉起 ${(d / 1000)} 秒就退回我们 APP 了，重新拉起一次")
                                cur = null
                                queue.add(0, job)
                                uiSeen = false
                                seenAnyUi = false
                                installingAt = 0L
                                lastLaunchAt = 0L
                                stage = "安装页被系统收回了，正在重新拉起…"
                                message = "重新拉起 ${job.label} 的安装界面"
                                nextAt = now + 900
                            } else {
                                log("「${job.label}」的安装页又被收回了（已经重拉过一次），不再重试")
                                fail("安装页两次都在 2 秒内退回我们 APP：系统没让它起来（多半被备案/安全校验拦下），换下一个", cancelled = true, force = true)
                            }
                        }
                    }
                }
                // 界面已经消失 12 秒、包还没装上：不管是用户点的取消还是系统取消，
                // 都不能再干等，立刻记掉换下一个（以前这里会被「系统还在装」挡住，一直卡着）
                if (auto && job != null && !closing && seenAnyUi && lastUiAt > 0) {
                    val vis2 = try { UninstallService.instance?.installerVisible() ?: false } catch (_: Throwable) { false }
                    val ctxW = appCtx
                    val pkgW = if (ctxW != null) try { pkgOf(ctxW, job.path) } catch (_: Throwable) { null } else null
                    val insW = ctxW != null && pkgW != null &&
                        isInstalled(ctxW, pkgW) &&
                        (!beforeInstalled || updateTimeOf(ctxW, pkgW) > beforeUpdate)
                    // 上一屏还在「正在检测/正在安装」就绝不当成取消（检测页本来就可能停很久）
                    val waiting = lastPageText.contains("正在检测") || lastPageText.contains("正在安装") ||
                        lastPageText.contains("正在校验") || lastPageText.contains("正在验证") ||
                        lastPageText.contains("正在准备")
                    if (!vis2 && !insW && !waiting && now - lastUiAt > 25_000) {
                        fail("安装界面已经关掉了，这个包没装上（被取消或系统拦下），换下一个", cancelled = true, force = true)
                    }
                }
                if (job != null && !closing && job.channel != 1) {
                    val el = now - launchedAt
                    val ctx = appCtx
                    val pkg = if (ctx != null) try { pkgOf(ctx, job.path) } catch (_: Throwable) { null } else null
                    val already = ctx != null && pkg != null && isInstalled(ctx, pkg) &&
                        (!beforeInstalled || updateTimeOf(ctx, pkg) > beforeUpdate)
                    // 8 秒连安装界面影子都没见着：说明系统没接住这次请求。
                    // 以前会换通道再拉一次，结果和可能在进行的安装叠在一起——现在直接判这一个没起来，跳过。
                    // 只有这一个包自己真的见过安装界面，才采信「系统在装」，
                    // 不然上一批残留的时间戳会让这一批永远不判失败、也不动
                    val inInstall = uiSeen && installingAt > 0 && now - installingAt < 150_000
                    if (!already && !uiSeen && !seenAnyUi && el > 20_000 && !inInstall) {
                        fail("20 秒都没出现系统安装界面：系统没接住这次安装请求，跳过这一个")
                    }
                    // 只要能拿到任何系统窗口（检测页、转圈页、确认页）就不算它没了。
                    // 不再因为「界面看着没了」判取消——「正在检测」那种页包名千奇百怪，误杀太狠。
                    if (cur === job && !already && el > 40_000) {
                        if (uiSeen && now - installingAt < 150_000) {
                            stage = "系统正在安装，继续等…"
                        } else {
                            fail("等了 40 秒系统还没装完（一直停在检测/转圈页）")
                        }
                    }
                }
                try { UninstallService.instance?.kickInstall() } catch (_: Throwable) {}
                if (cur == null && now >= nextAt) {
                    if (queue.isEmpty()) {
                        // 只有这一个包：装完就该收尾，不能等「下一个」等成死等
                        try { finish() } catch (_: Throwable) {}
                    } else {
                        try { next() } catch (_: Throwable) {}
                    }
                }
                main.postDelayed(this, 300)
            }
        }
        ticker = r
        main.postDelayed(r, 300)
    }

    private fun isInstallerVisibleNow(): Boolean =
        try { UninstallService.instance?.installerVisible() ?: false } catch (_: Throwable) { false }

    private fun stopTicker() {
        ticker?.let { main.removeCallbacks(it) }
        ticker = null
    }

    private fun next() {
        val job = queue.removeFirstOrNull()
        if (job != null) log("开始装 ${job.label}")
        if (job == null) {
            finish()
            return
        }
        val ctx = appCtx ?: run { finish(); return }
        cur = job
        launchToken++
        currentLabel = job.label
        closing = false
        stage = when (job.channel) {
            1 -> "换通道重试（Session）：正在交给系统安装器…"
            2 -> "换通道重试（打开安装包）：正在拉起安装界面…"
            else -> "正在拉起系统安装界面…"
        }
        val pkg = pkgOf(ctx, job.path)
        beforeInstalled = pkg != null && isInstalled(ctx, pkg)
        beforeUpdate = if (beforeInstalled && pkg != null) updateTimeOf(ctx, pkg) else 0L

        // 手机上已经装了同版本或更高版本：系统必定拒绝，还会甩你一脸「取消安装」。
        // 这种在本地就说清楚，别去招惹系统页面。
        if (beforeInstalled && pkg != null) {
            val arch = archiveVersion(ctx, job.path)
            val have = installedVersion(ctx, pkg)
            val archName = archiveVersionName(ctx, job.path)
            val haveName = installedVersionName(ctx, pkg)
            fun vn(name: String?, code: Long): String =
                if (!name.isNullOrBlank()) "$name（$code）" else "版本号 $code"
            // 只有「这个包的 versionCode 真的比已装的低」才一定装不上。
            // 同一个版本号是允许覆盖重装的，不要拦；更高版本更不能拦
            // （以前拿不准就一律报「已经装过同一个版本」，把升级包也挡住了）。
            if (arch > 0 && have > 0 && arch < have) {
                job.retried = true
                fail("手机上已经装了更高版本 ${vn(haveName, have)}，这个包是 ${vn(archName, arch)}，系统会拒绝降级安装；要装旧版请先卸载现有的", force = true)
                return
            }
            if (arch > 0 && have > 0 && arch == have) {
                log("同版本覆盖安装：已装 ${vn(haveName, have)}，这个包 ${vn(archName, arch)}，交给系统重装")
            }
        }

        // 允许「安装未知应用」是硬门槛：没开的话先跳设置，别一个接一个全失败
        if (android.os.Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            job.permTries++
            // 只跳一次设置页，然后原地等——用户从设置里回来、把权限一开，这里自动接着装，
            // 不会再把这一个判失败、也不会把整批弄停（以前直接 fail，用户就得重新选一遍）。
            if (job.permTries == 1) {
                try {
                    ctx.startActivity(
                        android.content.Intent(
                            android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            android.net.Uri.parse("package:" + ctx.packageName)
                        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (_: Throwable) {
                }
            }
            if (job.permTries > 240) {   // 约 6 分钟还没开，就别耗着了
                fail("还没允许「安装未知应用」，这一个先跳过", force = true)
                return
            }
            cur = null
            queue.add(0, job)
            message = "在设置里打开「允许安装未知应用」，返回就自动接着装"
            stage = "等「安装未知应用」权限…（打开后自动继续）"
            nextAt = System.currentTimeMillis() + 1500
            return
        }

        // 有 Shizuku 授权就静默装：不弹窗、不用勾选、不用点继续安装，成功率最高
        if (ShizukuInstaller.canInstall()) {
            stage = "用 Shizuku 静默安装…"
            message = "正在静默安装 ${job.label}"
            log("用 Shizuku 静默安装 ${job.label}")
            Thread {
                val (ok, msg) = ShizukuInstaller.install(job.path)
                main.post {
                    if (!running || cur !== job) return@post
                    if (ok) {
                        succeed(job)
                    } else {
                        log("Shizuku 失败：${msg.take(80)}")
                        job.channel = 2
                        fail("Shizuku 静默安装失败（${msg.take(60)}），已跳过；可到设置里关掉备案校验后重试", force = true)
                    }
                }
            }.start()
            return
        }
        launchedAt = System.currentTimeMillis()
        quicklyGoneLogged = false
        lastUiAt = 0L
        uiSeen = false
        seenAnyUi = false
        installingAt = 0L
        broughtFront = false
        markPending(job, pkg)
        saveProgress()
        val token = launchToken
        // 上一张「完成/失败」页还挂在屏幕上时，新的安装 intent 会被系统塞到它后面（看起来像没弹）
        // 所以先等窗口退场，最多等 2.4 秒
        launchWhenClear(ctx, job, pkg, 0, token)
    }

    private fun bringAppFront(ctx: Context) {
        try {
            ctx.startActivity(
                android.content.Intent(ctx, com.luogen.filehub.ui.MainActivity::class.java)
                    .addFlags(
                        android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                            android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                            android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                    )
            )
        } catch (_: Throwable) {
        }
    }

    private fun launchWhenClear(ctx: Context, job: Job, pkg: String?, attempt: Int, token: Int) {
        if (!running || cur !== job || token != launchToken) return
        val visible = try { UninstallService.instance?.installerVisible() ?: false } catch (_: Throwable) { false }
        if (visible && attempt < 40) {
            // 只等，不去点里面的东西：正在装的那个安装器碰一下就变成「取消安装」。
            // 如果是上一个包留下的「完成/取消」收尾页赖着，就把它点掉，让窗口真正退场。
            if (attempt % 8 == 4) {
                try { UninstallService.instance?.dismissLeftover() } catch (_: Throwable) {}
            }
            main.postDelayed({ launchWhenClear(ctx, job, pkg, attempt + 1, token) }, 300)
            return
        }
        if (visible) {
            // 12 秒还没退场：不再清队列（那样第二个包就彻底不装了），
            // 直接拉起新的；系统的安装器窗口会自己替换旧的，不至于叠层。
            log("上一个安装页 12 秒没退场，仍然拉起下一个")
        }
        // 三条路依次兜底：直接进系统安装器 → Session → 打开安装包
        var launched = false
        when (job.channel) {
            0 -> launched = try { FileOps.installApkViaInstaller(ctx, job.path) } catch (_: Throwable) { false }
            1 -> {
                val why = SessionInstaller.install(ctx, job.path, pkg)
                launched = why == null
                if (!launched) message = why
            }
            else -> launched = try { FileOps.installApk(ctx, job.path) } catch (_: Throwable) { false }
        }
        if (!launched && job.channel == 0) {
            // 这个 ROM 不认 ACTION_INSTALL_PACKAGE，直接上打开安装包那条经典路
            launched = try { FileOps.installApk(ctx, job.path) } catch (_: Throwable) { false }
        }
        if (!launched) {
            fail("没能拉起系统安装器（安装包可能被移走了、或者位置读不到）", force = true)
            return
        }
        launchedAt = System.currentTimeMillis()
        lastLaunchAt = launchedAt
        quicklyGoneLogged = false
        log("已拉起系统安装器：${job.label}")
        if (pkg != null) startPoll(pkg, job)
        scheduleTimeout(if (job.channel == 1) 70_000L else if (auto) 45_000L else 180_000L)
        stage = "正在安装，请稍等…"
    }

    /** 引擎每处理一屏就把这一屏的文字报过来（判断「是不是还在检测/安装」用） */
    @Volatile
    private var lastPageText = ""

    fun notePageText(t: String) {
        if (t.isNotBlank()) lastPageText = t
    }

    /** 无障碍服务每次看到安装界面就报一声：界面还活着 */
    fun noteUiAlive() {
        if (!running) return
        lastUiAt = System.currentTimeMillis()
        uiSeen = true
    }

    /** 页面咬死点不动（系统保护，点了没反应）：别耗着，记原因往下走 */
    fun noteStuck(text: String) {
        if (!running || closing) return
        log("卡在「${text.take(12)}」，跳过这一个")
        val job = cur ?: return
        val brief = text.take(20)
        job.stuckCount++
        // 用户要求：不要换通道反复拉起。反复拉起正是「一个还没完、新的又混起来」的根源。
        fail("卡在「$brief」：这一页我们点不动，已跳过。需要的话到 设置 → 安全 → 应用安装 关掉「外部来源应用检查 / 应用备案校验」再装")
    }

    /** 跳到系统的「应用安装 / 安全」设置页，让用户关掉备案校验 */
    fun openInstallCheckSettings(ctx: Context) {
        val tries = listOf(
            "com.hihonor.systemmanager.action.SECURITY_SETTINGS",
            "com.huawei.systemmanager.action.SECURITY_SETTINGS",
            android.provider.Settings.ACTION_SECURITY_SETTINGS,
            "com.hihonor.systemmanager.SECURITY_SETTINGS",
            android.provider.Settings.ACTION_SETTINGS
        )
        for (a in tries) {
            try {
                ctx.startActivity(android.content.Intent(a).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: Throwable) {
            }
        }
    }

    /** 用户自己点「跳过这个」：立刻记取消并下一个，不用等超时 */
    fun skipCurrent() {
        if (!running) return
        if (cur == null) return
        try { UninstallService.instance?.backOut(1) } catch (_: Throwable) {}
        fail("你跳过了这一个", cancelled = true)
    }

    /** Session 通道把确认页交出来了：界面马上要出现，重置计时 */
    fun noteSessionLaunched() {
        launchedAt = System.currentTimeMillis()
        uiSeen = false
        lastUiAt = 0L
    }

    fun noteSessionOk() {
        if (!running || closing) return
        val job = cur ?: return
        succeed(job)
    }

    fun noteSessionFail(reason: String, cancelled: Boolean = false) {
        if (!running || closing) return
        fail(reason, cancelled)
    }

    /** 回到我们 App 时如果队列还在跑但停住了，立刻接着弹下一个 */
    fun onAppResume() {
        if (!running) return
        if (cur == null && queue.isNotEmpty()) {
            // 别在「完成页刚关、我们刚回前台」这一瞬间抢着弹下一个：
            // 上一个安装会话还没彻底结束就发新 intent，系统的安装页会闪一下就自己退出
            if (nextAt == 0L) nextAt = System.currentTimeMillis() + 800
        } else {
            try { UninstallService.instance?.kickInstall() } catch (_: Throwable) {}
        }
    }

    /** 每 300ms 问系统一次：包装上了没 / 更新了没。装上了立刻算成功，不等页面文字 */
    private fun startPoll(pkg: String, job: Job) {
        stopPoll()
        val ctx = appCtx ?: return
        var left = 300
        val r = object : Runnable {
            override fun run() {
                if (!running || cur !== job) {
                    poller = null
                    return
                }
                if (left-- <= 0) {
                    poller = null
                    return
                }
                val ins = isInstalled(ctx, pkg)
                if (ins) {
                    val up = updateTimeOf(ctx, pkg)
                    if (!beforeInstalled || up > beforeUpdate) {
                        poller = null
                        succeed(job)
                        return
                    }
                }
                main.postDelayed(this, 300)
            }
        }
        poller = r
        main.postDelayed(r, 300)
    }

    private fun stopPoll() {
        poller?.let { main.removeCallbacks(it) }
        poller = null
    }

    /** 无障碍服务看到「安装完成 / 已安装」页面（读不到包名时靠这个兜底） */
    fun noteDoneFromUi() {
        val job = cur ?: return
        if (closing) return
        // 页面上写着「已安装」不算数：可能还是上一个包的完成页没退场。
        // 必须问系统：这个包真的在手机里吗？
        val ctx = appCtx ?: return
        val pkg = try { pkgOf(ctx, job.path) } catch (_: Throwable) { null }
        if (pkg == null) return
        val ok = try {
            isInstalled(ctx, pkg) && (!beforeInstalled || updateTimeOf(ctx, pkg) > beforeUpdate)
        } catch (_: Throwable) { false }
        if (!ok) {
            log("页面说装好了，但系统里查不到 ${job.label}，先不算成功")
            return
        }
        succeed(job)
    }

    /** 系统自己把这次安装取消掉了（备案校验拦下后常见）：不重试，直接下一个 */
    fun noteCancelledBySystem() {
        if (!running || closing) return
        log("系统自己取消了这次安装")
        val job = cur ?: return
        job.retried = true
        fail("系统把这次安装取消掉了（多半是被备案/安全校验拦下后自动取消）", cancelled = true)
    }

    /** 页面自己写了「安装失败 / 取消安装 / 已取消」：不许再等，立刻记掉并换下一个 */
    /** 包本身坏了（解析错误）：点掉确定后记原因、直接换下一个 */
    fun noteParseError() {
        if (!running || closing) return
        fail("安装包解析失败（系统提示「解析包时出现问题」）：这个包坏了或不是有效的安装包，换下一个", force = true)
    }

    fun notePageCancelled(reason: String) {
        if (!running || closing) return
        fail(reason, cancelled = true, force = true)
    }

    /** 无障碍服务遇到纯净模式 / 安全模式这类根本不让装的页面 */
    fun noteBlocked(reason: String) {
        if (!running || closing) return
        fail(reason)
    }

    /** 系统安装窗口没了。装完了由轮询接管；没装上就是用户自己取消了 */
    fun noteDialogClosed() {
        if (!running) return
        val job = cur
        // 已经在收尾（等下一个）或者没有当前任务：窗口退了就赶紧拉下一个
        if (job == null || closing) {
            nextAt = System.currentTimeMillis()
            return
        }
        // 本次任务压根没见过安装界面（可能出现的是上一个任务的残留窗口），不许判取消
        if (!uiSeen) return
        val ctx = appCtx ?: return
        val pkg = try { pkgOf(ctx, job.path) } catch (_: Throwable) { null }
        // 窗口关了不代表没在装：有些 ROM 把界面收掉后后台还在装。等 1.2 秒再看一眼
        main.postDelayed({
            if (!running || closing || cur !== job) return@postDelayed
            if (pkg != null && isInstalled(ctx, pkg) &&
                (!beforeInstalled || updateTimeOf(ctx, pkg) > beforeUpdate)) {
                succeed(job)
                return@postDelayed
            }
            // 窗口刚消失可能只是系统退到后台继续装（大包常见），再多等 4 秒复核一次
            main.postDelayed({
                if (!running || closing || cur !== job) return@postDelayed
                if (pkg != null && isInstalled(ctx, pkg) &&
                    (!beforeInstalled || updateTimeOf(ctx, pkg) > beforeUpdate)) {
                    succeed(job)
                    return@postDelayed
                }
                if (installingAt > 0 && System.currentTimeMillis() - installingAt < 90_000) {
                    stage = "系统还在装，继续等…"
                    scheduleTimeout(20_000)
                    return@postDelayed
                }
                fail("系统安装窗口已关闭，这个包没有装上", cancelled = true)
            }, 4000)
        }, 1200)
    }

    private fun succeed(job: Job) {
        if (!running) return
        clearPending()
        log("装好了 ${job.label}")
        message = "✓ 已安装 ${job.label}"
        stage = "已安装成功，准备下一个"
        results = results + Result(job.label, job.path, true)
        doneCount += 1
        closing = true
        cur = null
        cancelTimeout()
        stopPoll()
        // 把「完成」点掉，紧接着开下一个
        main.postDelayed({ try { UninstallService.instance?.kickInstall() } catch (_: Throwable) {} }, 60)
        main.postDelayed({ try { UninstallService.instance?.kickInstall() } catch (_: Throwable) {} }, 220)
        main.postDelayed({ try { UninstallService.instance?.kickInstall() } catch (_: Throwable) {} }, 520)
        main.postDelayed({ try { UninstallService.instance?.kickInstall() } catch (_: Throwable) {} }, 900)
        // 给「完成」页 2.2 秒退场（1.5 秒太急，第二个包会被塞在旧页面后面闪一下）
        nextAt = System.currentTimeMillis() + 2600
    }

    private fun fail(reason: String, cancelled: Boolean = false, force: Boolean = false) {
        if (!running) return
        val job = cur
        // 页面明确显示「正在安装 / 正在优化」时，绝不提前记失败：
        // 大包安装慢，这时候记失败就会出现「一个成功一个失败，其实两个都装上了」。
        if (!force && !cancelled && uiSeen && installingAt > 0 && System.currentTimeMillis() - installingAt < 120_000) {
            log("系统还在装，「$reason」先不判失败，继续等")
            stage = "系统正在安装，继续等…"
            scheduleTimeout(20_000)
            return
        }
        // 收尾之前最后问一次系统：这个包其实已经装上了？
        // 页面上写着「取消/失败/卡住」都不算数，PackageManager 说装上了就是装上了。
        if (job != null) {
            val c0 = appCtx
            if (c0 != null) {
                val p0 = try { pkgOf(c0, job.path) } catch (_: Throwable) { null }
                if (p0 != null) {
                    val ins = try { isInstalled(c0, p0) } catch (_: Throwable) { false }
                    val up = try { updateTimeOf(c0, p0) } catch (_: Throwable) { 0L }
                    if (ins && (!beforeInstalled || up > beforeUpdate)) {
                        log("界面说要失败/取消，但系统里已经装上了 ${job.label}")
                        succeed(job)
                        return
                    }
                }
            }
        }
        // 用户明确要求：只点了一个包，失败就记失败，绝不自动重试——
        // 重试会把同一个包再拉起一次，跟正在进行的安装叠在一起，越点越乱。
        clearPending()
        message = if (cancelled) "— 已取消 ${job?.label ?: ""}" else "✕ ${job?.label ?: ""}：$reason"
        stage = if (cancelled) "已取消，准备下一个" else "安装失败，准备下一个"
        if (job != null) {
            results = results + Result(job.label, job.path, false, reason, cancelled)
            doneCount += 1
        }
        closing = true
        cur = null
        cancelTimeout()
        stopPoll()
        main.postDelayed({ try { UninstallService.instance?.kickInstall() } catch (_: Throwable) {} }, 140)
        main.postDelayed({ try { UninstallService.instance?.kickInstall() } catch (_: Throwable) {} }, 600)
        main.postDelayed({ try { UninstallService.instance?.kickInstall() } catch (_: Throwable) {} }, 1100)
        nextAt = System.currentTimeMillis() + 2600
    }

    /**
     * 安装器点「完成」在荣耀上会直接退回桌面——用户就以为我们 APP 挂了，还得自己找回来。
     * 最后一个包收尾后，主动把 APP 拉回前台。
     */
    private fun returnToAppIfLast(attempt: Int = 0) {
        if (queue.isNotEmpty()) return
        val c = appCtx ?: return
        main.postDelayed({
            try {
                val visible = try { UninstallService.instance?.installerVisible() ?: false } catch (_: Throwable) { false }
                // 安装器还在（完成页 / 正在安装）：不抢前台，否则用户连「安装成功」四个字都看不到
                if (visible && attempt < 20) {
                    returnToAppIfLast(attempt + 1)
                    return@postDelayed
                }
                val i = Intent(c, Class.forName("com.luogen.filehub.ui.MainActivity"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                c.startActivity(i)
            } catch (_: Throwable) {}
        }, if (attempt == 0) 3000 else 500)
    }

    /**
     * 这一轮装到哪个包、装之前是什么状态，落到磁盘上。
     * 系统把 APP 杀掉、或者安装器点「完成」退回桌面之后，下次打开才能拿真实安装状态核对，
     * 而不是一句含糊的「上次被中断」。
     */
    private fun markPending(job: Job, pkg: String?) {
        try {
            val c = appCtx ?: return
            c.getSharedPreferences("install_progress", Context.MODE_PRIVATE).edit()
                .putString("pend_label", job.label)
                .putString("pend_path", job.path)
                .putString("pend_pkg", pkg ?: "")
                .putBoolean("pend_before", beforeInstalled)
                .putLong("pend_update", beforeUpdate)
                .putLong("pend_at", System.currentTimeMillis())
                .apply()
        } catch (_: Throwable) {
        }
    }

    private fun clearPending() {
        try {
            val c = appCtx ?: return
            c.getSharedPreferences("install_progress", Context.MODE_PRIVATE).edit()
                .remove("pend_label").remove("pend_path").remove("pend_pkg")
                .remove("pend_before").remove("pend_update").remove("pend_at")
                .apply()
        } catch (_: Throwable) {
        }
    }

    /**
     * APP 重新打开时核对：上次那个包到底装上没有。以系统 PackageManager 为准，
     * 不靠界面文字、也不靠「被中断」这种糊话。
     * @return 给用户看的一句话；没有待核对的事就返回 null
     */
    fun reconcilePending(ctx: Context): String? {
        val sp = ctx.getSharedPreferences("install_progress", Context.MODE_PRIVATE)
        val label = sp.getString("pend_label", null) ?: return null
        val pkg = sp.getString("pend_pkg", "") ?: ""
        val before = sp.getBoolean("pend_before", false)
        val upd = sp.getLong("pend_update", 0L)
        val at = sp.getLong("pend_at", 0L)
        clearPending()
        if (pkg.isBlank()) return null
        // 只认最近一天的记录，免得翻出很久以前的旧账
        if (at > 0 && System.currentTimeMillis() - at > 24L * 3600 * 1000) return null
        val ins = try { isInstalled(ctx, pkg) } catch (_: Throwable) { false }
        val nowUpd = try { updateTimeOf(ctx, pkg) } catch (_: Throwable) { 0L }
        clearInterrupted(ctx)
        return when {
            ins && (!before || nowUpd > upd) ->
                "✓ $label 其实已经装好了：安装器退回桌面时被打断，但系统里确实装上了"
            ins && before && nowUpd <= upd ->
                "手机上本来就装着 $label，这次没有装成新的"
            else ->
                "✕ $label 没有装成功：安装流程被系统打断了，重新点一次即可"
        }
    }

    private fun scheduleTimeout(ms: Long) {
        cancelTimeout()
        val r = Runnable {
            if (!running) return@Runnable
            val c = appCtx
            if (auto && c != null && !UninstallCenter.isAccessibilityEnabled(c)) {
                stop("无障碍权限被关闭，已停止自动安装")
                return@Runnable
            }
            fail("等超时了：系统一直没装完（可能停在某个需要你确认的页面上）")
        }
        timeout = r
        main.postDelayed(r, ms)
    }

    private fun cancelTimeout() {
        timeout?.let { main.removeCallbacks(it) }
        timeout = null
    }

    /** 把「还没处理完的」记到本地：万一进程被系统杀掉，下次打开能告诉用户 */
    private fun saveProgress() {
        try {
            val c = appCtx ?: return
            val sp = c.getSharedPreferences("install_progress", Context.MODE_PRIVATE)
            val left = ArrayList<String>()
            cur?.let { left.add(it.path) }
            queue.forEach { left.add(it.path) }
            if (left.isEmpty()) sp.edit().remove("left").apply()
            else sp.edit().putString("left", left.joinToString("\n")).apply()
        } catch (_: Throwable) {
        }
    }

    private fun clearProgress() {
        try {
            val c = appCtx ?: return
            c.getSharedPreferences("install_progress", Context.MODE_PRIVATE).edit().remove("left").apply()
        } catch (_: Throwable) {
        }
    }

    /** 上次有没有没跑完的批量安装（进程被杀 / 被中断） */
    fun interruptedCount(ctx: Context): Int = try {
        val s = ctx.getSharedPreferences("install_progress", Context.MODE_PRIVATE)
            .getString("left", "") ?: ""
        s.split("\n").count { it.isNotBlank() }
    } catch (_: Throwable) {
        0
    }

    fun clearInterrupted(ctx: Context) {
        try {
            ctx.getSharedPreferences("install_progress", Context.MODE_PRIVATE).edit().remove("left").apply()
        } catch (_: Throwable) {
        }
    }

    private fun finish() {
        launchToken++
        stage = ""
        val ok = results.count { it.ok }
        val cancel = results.count { it.cancelled }
        val bad = results.count { !it.ok && !it.cancelled }
        running = false
        closing = true
        cur = null
        currentLabel = ""
        cancelTimeout()
        stopPoll()
        stopTicker()
        clearProgress()
        // 最后一个「完成」也帮你点掉
        tidy = true
        listOf(80L, 300L, 650L, 1100L, 1700L, 2500L).forEach { ms ->
            main.postDelayed({ try { UninstallService.instance?.kickInstall() } catch (_: Throwable) {} }, ms)
        }
        main.postDelayed({ tidy = false }, 3000)
        message = when {
            results.isEmpty() -> "没有安装任何应用"
            cancel == 0 && bad == 0 -> "已安装 $ok 个应用"
            ok == 0 && bad == 0 -> "全部取消：$cancel 个都没有安装"
            ok == 0 -> buildString {
                append("没有一个安装成功：失败 $bad 个")
                if (cancel > 0) append("，取消 $cancel 个")
                append("（原因见下面的列表）")
            }
            else -> buildString {
                append("成功 $ok 个")
                if (cancel > 0) append("，取消 $cancel 个")
                if (bad > 0) append("，失败 $bad 个（原因见下面的列表）")
            }
        }
        // 单点安装没有对话框，用 Toast 报一声结果
        try {
            appCtx?.let { android.widget.Toast.makeText(it, message ?: "安装结束", android.widget.Toast.LENGTH_LONG).show() }
        } catch (_: Throwable) {}
    }
}
