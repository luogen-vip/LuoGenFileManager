package com.luogen.filehub.data

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * 批量卸载的“手”：在系统卸载弹窗里替用户点按钮。
 *
 * 不同厂商的弹窗文字完全不一样（卸载/删除/移除/确定/确认/OK/完成/下一步/继续…），
 * 所以这里不是“认死一个词”，而是三级判断：
 *   1) 先看整个页面的上下文（有没有“卸载/删除/移除/Uninstall…”这类字样），
 *      没有卸载语境的页面一律不碰——避免在权限、支付、安装这类弹窗上乱点；
 *   2) 再给页面里每个按钮打分：专有动词（卸载/删除/移除）最高分，
 *      通用动词（确定/确认/继续/OK）只有在页面确实是卸载语境时才给分；
 *   3) 分数相同就挑“更靠右下”的那个——中文系统的确认键基本都在右侧/下方。
 *
 * 另外还处理一种情况：有些 ROM 卸完一个会停在一个“完成/下一步”的结果页，
 * 不点它就不弹下一个。这种由 dismissMode 处理，只点“完成/下一步/关闭/确定”，
 * 绝不点“卸载”。
 */
class UninstallService : AccessibilityService() {

    companion object {
        @Volatile
        var alive = false

        @Volatile
        var instance: UninstallService? = null
    }

    /** 外部主动催一次（有些 ROM 的结果页不会再发事件，光等事件会漏点） */
    fun kick() {
        try { tryClick() } catch (_: Throwable) {}
    }

    private val main = Handler(Looper.getMainLooper())
    private var pending: Runnable? = null
    private var lastClickAt = 0L
    private var lastWindowId = -1
    /** 上一次点的是「哪一页的哪个按钮」：同一页同一个按钮 900ms 内不重复点，页面一变立刻能点 */
    private var lastSig = ""
    /** 系统卸载窗口现在在不在：它一消失就要有人告诉我们「这一单结束了」 */
    private var dialogUp = false
    private var goneTicks = 0

    // ---------------- 安装相关 ----------------
    private var installLoop: Runnable? = null
    private var installWin = -1
    private var installTyped = false
    private var installAt = 0L
    private var installBoxClicks = 0
    private var installStall = 0
    /** 被引导进「设置」页后的返回节流 */
    private var settingsBackAt = 0L
    private var settingsBacks = 0
    /** 上一次点完之后页面文字快照：一样说明这一击被系统吞了 */
    private var instPageSig = ""
    private var instSigTicks = 0
    /** 页面咬死不动时，所有点击改成坐标手势（能绕过部分 ROM 的保护策略） */
    private var gestureForced = false
    /** 上一次点的按钮文字 + 时间：同一按钮 900ms 内不重复点，避免页面来回跳 */
    private var lastBtnLabel = ""
    /** 这一页我们实际点了几下：没点过的页面不算「点不动」 */
    private var clickTries = 0
    /** 备案提示页：只有「纯提示层」才按一次返回；按完进入极速连招窗口 */
    private var complianceBackAt = 0L
    private var complianceBacks = 0
    /** 极速窗口：返回之后这段时间里，扫描和点击间隔压到最短，抢在系统把流程拆掉之前点完 */
    private var fastUntil = 0L
    /** 按返回是按「哪个包」记的：同一个包最多只按一次，绝不连按 */
    private var complianceJobLabel = ""
    /** 「知道了」按「包」只试一次：试过了就按返回，绝不无限重复点同一个点不动的按钮 */
    private var ackJobLabel = ""
    private var ackTried = false
    /** 这一页文字从什么时候开始一动不动：用来判断「它就是不肯走」 */
    private var installPageSince = 0L
    /** 本次安装页第一次出现的时间：不依赖文字有没有变，纯按时间算 */
    private var pageStartAt = 0L
    /** 页面文字段数上次变化的时间：页面还在变就说明系统还在推进，绝不能按返回 */
    private var lastSegAt = 0L
    private var lastSegCount = -1
    /** 观察期：按完返回后先安静看一会儿，等系统把下一页真正画出来再动手 */
    private var observeUntil = 0L
    /** 应用市场页面：里面的「安装」全是推荐应用，绝不点 */
    private var marketBackAt = 0L
    private var lastBtnAt = 0L

    /** 按返回键把卡死的页面退掉（拦截页按钮点不动时用这个） */
    fun backOut(times: Int) {
        val n = times.coerceIn(1, 3)
        for (i in 0 until n) {
            main.postDelayed({
                try { performGlobalAction(GLOBAL_ACTION_BACK) } catch (_: Throwable) {}
            }, i * 260L)
        }
    }

    /** 安装界面现在是不是还在屏幕上（Center 拉起下一个之前要等它退场） */
    fun installerVisible(): Boolean = try {
        val r = rootInActiveWindow
        r != null && isMaybeInstaller(r.packageName?.toString() ?: "")
    } catch (_: Throwable) {
        false
    }
    /** 上次点勾选的时间：点完等它刷新，1.2 秒内不再点，免得「勾上→又被点掉→再勾上」来回跳 */
    private var consentAt = 0L
    private var installDialogUp = false
    private var installGoneTicks = 0

    /**
     * 上一个安装器还赖在屏幕上（最常见是「已安装完成 / 取消安装」那种收尾页）。
     * 新安装会被它挡在后面，看起来就是「点了没反应 / 一直卡正在安装」。
     * 这里把它点掉：有「完成/确定/取消/关闭」就点，没有就返回一次。
     */
    fun dismissLeftover() {
        try {
            val root = rootInActiveWindow ?: return
            val pkg = root.packageName?.toString() ?: return
            if (!isInstaller(pkg) && !isMaybeInstaller(pkg)) return
            val texts = ArrayList<String>()
            walk(root) { n -> labelOf(n)?.let { texts.add(it) } }
            val all = texts.joinToString(" ")
            val closingPage = all.contains("安装完成") || all.contains("已安装") || all.contains("未安装") ||
                all.contains("取消安装") || all.contains("安装失败") || all.contains("已取消")
            if (!closingPage) return
            var t: AccessibilityNodeInfo? = null
            walk(root) { n ->
                if (t == null) {
                    val l = labelOf(n)
                    if (l == "完成" || l == "确定" || l == "取消" || l == "关闭" || l == "知道了") t = n
                }
            }
            if (t != null) {
                clickNode(t!!)
                InstallCenter.log("把上一个安装页留下的「完成」点掉了")
            } else if (InstallCenter.backAllowed()) {
                backOut(1)
                InstallCenter.log("把上一个安装页留下的窗口退掉了")
            }
        } catch (_: Throwable) {
        }
    }

    /** 外部主动催一次安装页（装完之后点「完成」用） */
    fun kickInstall() {
        ensureInstallLoop()
        try { tryInstall() } catch (_: Throwable) {}
    }
    private var failureNotified = false
    private var loop: Runnable? = null
    private var cacheLoop: Runnable? = null

    override fun onServiceConnected() {
        alive = true
        instance = this
        super.onServiceConnected()
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        alive = false
        loop = null
        if (instance === this) instance = null
        pending?.let { main.removeCallbacks(it) }
        pending = null
        cacheLoop?.let { main.removeCallbacks(it) }
        cacheLoop = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 用户明确点了「自动清缓存」才进入这个分支；只点清除缓存，不点清除数据
        if (CacheClear.active) {
            if (event != null && event.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) return
            ensureCacheLoop()
            main.postDelayed({ tryCacheClear() }, 100)
            return
        }
        // 安装期间只跑安装逻辑，两个流程不打架
        if (InstallCenter.clickable) {
            if (event != null && event.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) return
            ensureInstallLoop()
            main.postDelayed({ try { tryInstall() } catch (_: Throwable) {} }, 90)
            return
        }
        if (!UninstallCenter.autoRunning && !UninstallCenter.canTidy) return
        // 有些 ROM 卸不掉系统应用时只弹一个 Toast（“系统应用无法卸载”），不弹任何页面：
        // 无障碍能收到 Toast 事件，这里把原因接住，立刻判定失败，不会干等到超时
        if (event != null && event.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            if (UninstallCenter.expectedPackage == null) return
            val t = try { event.text?.joinToString(" ") ?: "" } catch (_: Throwable) { "" }
            if (t.isNotBlank() && (failureCtx.any { t.contains(it) } || t.contains("失败") || t.contains("无法"))) {
                UninstallCenter.noteFailed(t.trim().take(60))
            }
            return
        }
        if (UninstallCenter.expectedPackage == null && !UninstallCenter.dismissMode) return
        val root = rootInActiveWindow ?: return
        val pkgName = root.packageName?.toString() ?: return
        if (pkgName == packageName) return
        if (!isInstaller(pkgName)) return
        dialogUp = true
        goneTicks = 0
        pending?.let { main.removeCallbacks(it) }
        val act = Runnable { tryClick() }
        pending = act
        // 弹窗动画/内容还没铺好时点是点空的，等它稳定
        main.postDelayed(act, 100)
        ensureLoop()
    }

    /** 系统页面不一定持续发事件：自己每 250ms 看一眼，别等事件 */
    fun kickCache() { ensureCacheLoop() }

    private fun ensureCacheLoop() {
        if (cacheLoop != null) return
        val h = main
        val r = object : Runnable {
            override fun run() {
                if (!CacheClear.active) { cacheLoop = null; return }
                try { tryCacheClear() } catch (_: Throwable) {}
                h.postDelayed(this, 250)
            }
        }
        cacheLoop = r
        h.postDelayed(r, 200)
    }

    /** 自动清缓存：进入系统应用详情，点「存储/存储和缓存」，再点「清除缓存」 */
    private fun tryCacheClear() {
        if (!CacheClear.active) return
        if (SystemClock.elapsedRealtime() - CacheClear.startedAt > 9000L) {
            CacheClear.cancel()
            return
        }
        val root = rootInActiveWindow ?: return
        if ((root.packageName?.toString() ?: "").startsWith(packageName)) return
        var cache: AccessibilityNodeInfo? = null
        var storage: AccessibilityNodeInfo? = null
        walk(root) { n ->
            val raw = labelOf(n) ?: return@walk
            val l = raw.trim().lowercase()
            val isCache = ((l.contains("缓存") && (l.contains("清除") || l.contains("清空") || l.contains("清理") || l.contains("clear"))) ||
                (l.contains("cache") && (l.contains("clear") || l.contains("clean") || l.contains("清"))))
            val isData = l.contains("数据") || l.contains("data") || l.contains("storage")
            if (isCache && !isData) cache = n
            if (CacheClear.phase == 0 && storage == null &&
                (l == "存储" || l == "存储和缓存" || l == "存储空间" || l == "storage" || l == "storage & cache")) {
                storage = n
            }
        }
        if (cache != null) {
            clickNode(cache!!)
            CacheClear.finish(true)
            InstallCenter.log("已自动点「清除缓存」：${CacheClear.packageName}")
            main.postDelayed({
                try { performGlobalAction(GLOBAL_ACTION_BACK) } catch (_: Throwable) {}
            }, 520L)
            return
        }
        if (CacheClear.phase == 0 && storage != null) {
            clickNode(storage!!)
            CacheClear.nextPhase()
        }
    }

    /** 光靠事件不可靠（有的页面不再发事件），这里 300ms 兜底看一眼，看到就点 */
    private fun ensureLoop() {
        if (loop != null) return
        val h = main
        val r = object : Runnable {
            override fun run() {
                if ((!UninstallCenter.autoRunning && !UninstallCenter.canTidy) ||
                    (UninstallCenter.autoRunning && UninstallCenter.expectedPackage == null && !UninstallCenter.dismissMode)
                ) {
                    loop = null
                    return
                }
                try { checkDialogGone() } catch (_: Throwable) {}
                try { tryClick() } catch (_: Throwable) {}
                h.postDelayed(this, 180)
            }
        }
        loop = r
        h.postDelayed(r, 300)
    }

    // ---------------- 安装 ----------------

    private fun ensureInstallLoop() {
        if (installLoop != null) return
        val h = main
        val r = object : Runnable {
            override fun run() {
                if (!InstallCenter.clickable) {
                    installLoop = null
                    return
                }
                try { checkInstallGone() } catch (_: Throwable) {}
                try { tryInstall() } catch (_: Throwable) {}
                h.postDelayed(this, 150)
            }
        }
        installLoop = r
        h.postDelayed(r, 150)
    }

    /** 安装窗口消失检测：用户点了取消，系统同样什么都不发 */
    private fun checkInstallGone() {
        if (!InstallCenter.running) {
            installDialogUp = false
            installGoneTicks = 0
            return
        }
        val root = rootInActiveWindow
        val up = root != null && isMaybeInstaller(root.packageName?.toString() ?: "")
        if (up) {
            installDialogUp = true
            installGoneTicks = 0
            try { InstallCenter.noteUiAlive() } catch (_: Throwable) {}
            return
        }
        // 这里只看「界面还在不在」，不再据此判定取消。
        // 判定统一由 InstallCenter 做（它能看到包到底装上没有），避免两处抢着下结论。
        if (!installDialogUp) return
        installGoneTicks++
    }

    /** 纯提示层上的「知道了 / 我已知晓 / 确定」：只认这些词，绝不碰取消 */
    private fun pickAckBtn(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val cands = ArrayList<Cand>()
        walk(root) { n ->
            if (!n.isEnabled) return@walk
            val t = labelOf(n) ?: return@walk
            if (t.length > 10) return@walk
            val low = t.lowercase()
            if (avoidWords.any { low == it || low.contains(it) }) return@walk
            if (inPromoArea(n)) return@walk
            var score = when {
                low.contains("我知道了") || low.contains("知道了") -> 120
                low.contains("我已知晓") || low.contains("已阅") || low.contains("我明白") -> 110
                low == "确定" || low == "确认" || low == "好的" || low == "好" -> 80
                low == "继续" -> 60
                else -> 0
            }
            if (score > 0) {
                if (n.isClickable) score += 6
                cands.add(Cand(n, score))
            }
        }
        return best(cands)
    }

    /** 「继续安装 / 我已知晓 / 继续」这类推进按钮：只有 enabled 的才算，灰的说明还得先勾选 */
    private fun pickInstallBtn(root: AccessibilityNodeInfo, all: String, strict: Boolean = false): AccessibilityNodeInfo? {
        val cands = ArrayList<Cand>()
        val noPromo = promoAreaWords.none { all.contains(it) }
        walk(root) { n ->
            if (!n.isEnabled) return@walk
            val t = labelOf(n) ?: return@walk
            if (t.length > 16) return@walk
            val low = t.lowercase()
            if (avoidWords.any { low == it || low.contains(it) }) return@walk
            if (inPromoArea(n)) return@walk
            var score = 0
            when {
                // 明确表示「我要装这个包」的动词，最可信
                low.contains("无视风险") || low.contains("继续安装") ||
                    low.contains("仍然安装") || low.contains("仍要安装") ||
                    low.contains("安装此应用") || low.contains("确认安装") ||
                    low.contains("仍安装") -> score = 140
                low.contains("已了解") || low.contains("我已知晓") ||
                    low.contains("我知道了") || low.contains("知道了") -> score = 100
                low.contains("继续") -> score = 85
                // 裸「安装」：安装页、应用市场页上到处都是，点错就装一堆别的东西。
                // 只有「标准安装器 + 页面没有推荐区 + 页面有明确的安装确认语」才敢用
                low == "安装" || low == "install" || low.contains("安装应用") ->
                    score = if (noPromo && strict) 60 else 0
                low.contains("同意") || low.contains("允许") -> 0
                low == "确定" || low == "确认" || low == "ok" || low == "okay" || low == "好" -> score = 30
                low.contains("下一步") || low.contains("下一个") -> score = 40
                low == "是" || low == "yes" -> score = 20
            }
            if (score > 0) {
                if (n.isClickable) score += 6
                cands.add(Cand(n, score))
            }
        }
        return best(cands)
    }

    /** 装完的「完成 / 确定 / OK / 关闭」，绝不点「打开」 */
    private fun pickFinishBtn(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val cands = ArrayList<Cand>()
        walk(root) { n ->
            val t = labelOf(n) ?: return@walk
            if (t.length > 6) return@walk
            val low = t.lowercase()
            if (low.contains("打开") || low.contains("open") || low.contains("运行") || low.contains("启动")) return@walk
            if (inPromoArea(n)) return@walk
            var score = when {
                low.contains("完成") || low.contains("done") -> 120
                low == "确定" || low == "确认" || low == "ok" || low == "okay" -> 100
                low == "关闭" || low == "close" -> 80
                low == "知道了" || low == "我知道了" -> 70
                else -> 0
            }
            if (score > 0) {
                if (n.isClickable) score += 6
                cands.add(Cand(n, score))
            }
        }
        return best(cands)
    }

    private fun findEdit(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var hit: AccessibilityNodeInfo? = null
        walk(root) { n ->
            if (hit == null) {
                val cls = n.className?.toString().orEmpty()
                if (cls.contains("EditText") || cls.contains("AutoCompleteTextView")) hit = n
            }
        }
        return hit
    }

    /** 只认「我已了解风险」那一行的勾选框：广告/推荐卡片上的勾选框绝不能碰 */
    private fun findUnchecked(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var hit: AccessibilityNodeInfo? = null
        walk(root) { n ->
            if (hit != null) return@walk
            val cls = n.className?.toString().orEmpty()
            val box = cls.contains("CheckBox") || cls.contains("Switch") || cls.contains("RadioButton")
            if (!((n.isCheckable && !n.isChecked) || (box && !n.isChecked))) return@walk
            if (inPromoArea(n)) return@walk
            // 往上找 4 层，必须能读到「风险 / 已了解 / 未经检测」这类字，才算同意勾选
            var x: AccessibilityNodeInfo? = n
            var g = 0
            var ctx = ""
            while (x != null && g < 4) {
                ctx += " " + (labelOf(x) ?: "")
                x = x.parent
                g++
            }
            if (consentKeys.any { ctx.contains(it) }) hit = n
        }
        return hit
    }

    /** 合规拦截页：未备案 / 境外应用 / 开发者验证。这类页在文件打开链路上必然出现，点也点不动 */
    private val complianceWords = listOf(
        "备案", "ICP", "境外", "未上架", "不在应用市场", "开发者验证",
        "无法验证开发者", "未完成上架", "未通过应用市场审核"
    )

    /** 系统正在干活的说法：这些页面上什么都不用点，等着就行 */
    private val progressingWords = listOf(
        "正在检测", "正在检查", "检测中", "检查中", "正在校验", "校验中", "正在验证", "验证中",
        "正在安装", "安装中", "正在解包", "解包中", "正在优化", "正在准备", "请稍候", "请稍等",
        "正在扫描", "扫描中", "正在处理", "处理中", "正在分析", "安全检测"
    )

    private val consentKeys = listOf("已了解", "我已阅读", "我已同意", "已知晓", "承担风险", "未经", "安全检测", "风险")

    /** 推荐 / 广告区域里的东西一律不点（安装页底部常挂着「推荐应用」，点错了会装上一堆东西） */
    private val promoAreaWords = listOf(
        "推荐", "热门", "精选", "猜你喜欢", "广告", "福利", "免费领", "更多应用", "为你推荐", "大家都在用"
    )

    private fun inPromoArea(n: AccessibilityNodeInfo): Boolean {
        var x: AccessibilityNodeInfo? = n
        var g = 0
        while (x != null && g < 4) {
            val t = labelOf(x) ?: ""
            if (promoAreaWords.any { t.contains(it) }) return true
            x = x.parent
            g++
        }
        return false
    }

    /** 必须勾的那行字（有些 ROM 不用 CheckBox，整行点了才打勾） */
    private fun findConsentText(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val keys = listOf("已了解", "我已阅读", "我已同意", "同意并", "已知晓", "承担风险", "未经", "安全检测")
        var clickableHit: AccessibilityNodeInfo? = null
        var textHit: AccessibilityNodeInfo? = null
        walk(root) { n ->
            if (clickableHit != null) return@walk
            val t = labelOf(n) ?: return@walk
            if (t.length in 4..60 && keys.any { t.contains(it) }) {
                var x: AccessibilityNodeInfo? = n
                var g = 0
                while (x != null && g < 4) {
                    if (x.isClickable) {
                        clickableHit = x
                        return@walk
                    }
                    x = x.parent
                    g++
                }
                // 整行不可点也不要紧：记下这段文字，实在不行就点它的中心（很多 ROM 点文字也能勾上）
                if (textHit == null) textHit = n
            }
        }
        return clickableHit ?: textHit
    }

    private fun setNodeText(n: AccessibilityNodeInfo, text: String): Boolean {
        return try {
            val args = android.os.Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        } catch (_: Throwable) {
            false
        }
    }

    private fun tryInstall() {
        if (!InstallCenter.clickable) return
        // 自动安装：先让原版引擎处理。它自己会扫所有窗口、跳过我们自己的窗口，
        // 所以不能再让下面的 pn == packageName 提前 return —— 返回关弹窗的那一瞬间
        // 活动窗口可能正好是我们 APP，之前就是这样把引擎整段跳过了（该点不点）。
        if (InstallCenter.autoRunning && !InstallCenter.closing && !InstallCenter.tidy) {
            // 自动安装只由引擎一个人说了算：它不认这一屏就不动。
            // 绝不落到下面那套旧逻辑上（两套逻辑抢着点，正是「时灵时不灵 + 点到推荐位」的来源）
            try { LegacyEngine.handle(this) } catch (_: Throwable) {}
            return
        }
        val root = rootInActiveWindow ?: return
        val pn = root.packageName?.toString() ?: return
        if (pn == packageName) return
        val strict = isInstaller(pn)
        // 有的 ROM 把安装弹窗挂在别的进程里：自动安装进行中时，只要不是我们自己的界面就都处理
        if (!strict && !isMaybeInstaller(pn) && !InstallCenter.autoRunning) return
        try {
            InstallCenter.setDebugQuiet("窗口：" + pn.substringAfterLast('.') + "（进来了）")
        } catch (_: Throwable) {}
        if (InstallCenter.currentLabel != complianceJobLabel) {
            complianceJobLabel = InstallCenter.currentLabel
            complianceBacks = 0
            pageStartAt = 0L
            installPageSince = 0L
            lastSegAt = 0L
            lastSegCount = -1
            observeUntil = 0L
        }
        if (pageStartAt == 0L) pageStartAt = System.currentTimeMillis()
        if (InstallCenter.currentLabel != ackJobLabel) {
            ackJobLabel = InstallCenter.currentLabel
            ackTried = false
        }
        if (root.windowId != installWin) {
            installWin = root.windowId
            installTyped = false
            installBoxClicks = 0
            installStall = 0
            settingsBackAt = 0L
            settingsBacks = 0
        }
        val now = System.currentTimeMillis()
        val onlyFinish = !InstallCenter.autoRunning || InstallCenter.closing || InstallCenter.tidy
        if (onlyFinish) {
            val mk = (root.packageName?.toString() ?: "").let {
                it.contains("appmarket") || it.contains("appstore")
            }
            if (mk) return
            val t = pickFinishBtn(root) ?: return
            if (now - installAt < 240) return
            installAt = now
            clickNode(t)
            return
        }
        val throttle = if (now < fastUntil) 80L else 320L
        if (now - installAt < throttle) return

        try { InstallCenter.noteUiAlive() } catch (_: Throwable) {}

        val texts = ArrayList<String>()
        collectTexts(root, texts, 800)
        // 安装器之外的窗口（安全中心浮层、风险页、设置页）也把文字并进来，
        // 否则「明明屏上有字，判断说没有」→ 该点不点、该返回不返回
        try { AutoInstallEngine.otherWindowTexts(this).forEach { if (texts.size < 900) texts.add(it) } } catch (_: Throwable) {}
        val all = texts.joinToString(" ").lowercase()
        // 刚按完返回：这一秒半什么都不点，只看着。否则会把「还在渲染的安装页」当成可点页面乱点，
        // 系统就判成「没确认风险就装」，直接取消（奥里昂商店就是这么被取消的）
        if (now < observeUntil) return

        // ⓪ 荣耀的「安全模式」全屏引导：只点右上角 ×，绝不点「开启安全模式 / 了解详情」
        val safetyGuide = (all.contains("安全模式") && (all.contains("未开启") || all.contains("开启安全模式"))) ||
            (all.contains("防范安装恶意应用") && all.contains("安全模式"))
        if (safetyGuide) {
            val close = findCloseIcon(root)
            if (close != null) {
                installAt = now
                clickNode(close)
                InstallCenter.log("关掉「安全模式」引导页（点右上角 ×）")
            } else {
                if (now - settingsBackAt > 1000) {
                    settingsBackAt = now
                    backOut(1)
                    InstallCenter.log("「安全模式」页没有 ×，按返回退出")
                }
            }
            return
        }

        // ⓪ 被引导进了系统「设置」页：只按返回，回到安装界面，不乱点里面的开关
        val inSettings = pn.contains("settings") &&
            (all.contains("安全模式") || all.contains("删除安装包") || all.contains("关于") || all.contains("应用管理"))
        if (inSettings && InstallCenter.autoRunning && !progressingNow(all)) {
            if (settingsBacks < 6 && now - settingsBackAt > 1200) {
                settingsBacks++
                settingsBackAt = now
                installAt = now
                backOut(1)
                InstallCenter.log("从设置页返回安装界面（第 $settingsBacks 次）")
                main.postDelayed({ try { tryInstall() } catch (_: Throwable) {} }, 900)
            }
            return
        }

        // 系统正在干活（检测/安装/校验/解包）时页面本来就不会变，这时候绝不能按返回键
        val progressing = progressingWords.any { all.contains(it) }
        if (progressing) {
            try { InstallCenter.noteInstalling() } catch (_: Throwable) {}
        }
        if (texts.size != lastSegCount) { lastSegCount = texts.size; lastSegAt = System.currentTimeMillis() }
        try {
            val short = pn.substringAfterLast('.')
            InstallCenter.setDebug(
                "pi返$complianceBacks 知$ackTried " +
                    ((now - pageStartAt) / 1000) + "s " +
                    (if (texts.isEmpty()) "无字" else texts.size.toString() + "段") +
                    (if (progressing) "忙" else "") +
                    (if (lastSegAt > 0) "静" + ((now - lastSegAt) / 1000) + "s" else "")
            )
        } catch (_: Throwable) {}
        // 页面是否还在动：连续几轮文字一模一样 = 我们点不动（有的 ROM 返回 true 却没反应）
        if (all == instPageSig) {
            instSigTicks++
            if (instSigTicks == 1) installPageSince = now
            if (instSigTicks >= 3) gestureForced = true
            if (!progressing) {
                // 备案 / 安全审核这类拦截页：确实点过几次还没反应，才换通道
                val hardBlock = blockWords.any { all.contains(it) }
                if (hardBlock && instSigTicks >= 20 && clickTries >= 2) {
                    instSigTicks = 0
                    InstallCenter.noteStuck(texts.maxByOrNull { it.length }?.trim()?.take(40) ?: "未备案提示")
                    return
                }
            }
            if (!progressing && instSigTicks >= 40 && clickTries >= 4) {
                instSigTicks = 0
                InstallCenter.noteStuck(texts.maxByOrNull { it.length }?.trim()?.take(40) ?: "这个页面")
                return
            }
        } else {
            instPageSig = all
            instSigTicks = 0
            installPageSince = 0L
            clickTries = 0
            gestureForced = false
        }

        // 不是标准安装器的包（比如荣耀系统管家）：页面里必须真有「安装」，否则不碰
        // 例外：合规拦截页（未备案/境外应用）文字里常常只有「知道了 / 取消」，也必须处理
        if (!strict && !all.contains("安装") && !complianceWords.any { all.contains(it) }) return

        // ⓪-1 应用市场页面：这里的「安装」全是推荐应用，点一下就会给你装一堆东西
        val byMarket = pn.contains("appmarket") || pn.contains("appstore") || pn.contains("market")
        if (byMarket) {
            val confirm = all.contains("继续安装") || all.contains("仍要安装") || all.contains("安装此应用") ||
                all.contains("已了解") || all.contains("我已知晓")
            if (!confirm) {
                if (now - marketBackAt > 2500) {
                    marketBackAt = now
                    backOut(1)
                }
                return
            }
        }

        // ⓪ 合规拦截页（ICP 核准 / 未备案 / 境外应用）
        //    「未查询到此应用的 ICP 核准信息」是叠在安装页上的模态弹窗：
        //    背后的安装页里还留着「继续安装」的按钮，按老逻辑会被当成安装页，于是永远不按返回。
        //    所以这里用「核准」这种只有拦截弹窗才有的字眼做硬判据，命中就直接当提示层处理。
        val icpBlock = all.contains("核准信息") || all.contains("核准政策") || all.contains("核准申诉") ||
            all.contains("境外应用") || all.contains("单机应用") || all.contains("icp核准") ||
            all.contains("icp 核准")
        val complianceHit = complianceWords.any { all.contains(it) }
        if (complianceHit || icpBlock) {
            val hasMainConfirm = all.contains("继续安装") || all.contains("仍要安装") ||
                all.contains("仍安装") || all.contains("安装此应用") || all.contains("已了解") ||
                all.contains("我已知晓") || all.contains("确认安装")
            val ackBtn = pickAckBtn(root)
            // 纯提示层：ICP 拦截弹窗一律算；其它合规页要求没有主确认按钮
            val promptOnly = icpBlock || (!hasMainConfirm && ackBtn != null) ||
                (!hasMainConfirm && complianceHit && !all.contains("安装"))
            if (promptOnly && (icpBlock || !progressing)) {
                // ① 每个包只试一次「知道了」，并且 350ms 后马上回来看——没反应就立刻按返回
                if (!ackTried) {
                    ackTried = true
                    installAt = now
                    if (ackBtn != null) {
                        clickNode(ackBtn)
                        main.postDelayed({ try { tryInstall() } catch (_: Throwable) {} }, 200)
                        return
                    }
                }
                // ② 按一次返回（每个包最多两次、间隔 1.4 秒；连按才会真取消）
                if (complianceBacks < 1 && now - complianceBackAt > 600) {
                    complianceBacks++
                    complianceBackAt = now
                    installAt = now
                    fastUntil = 0L
                    observeUntil = now + 900
                    InstallCenter.log("按了第 $complianceBacks 次返回，先等页面画完")
                    backOut(1)
                    main.postDelayed({ try { tryInstall() } catch (_: Throwable) {} }, 950)
                    main.postDelayed({ try { tryInstall() } catch (_: Throwable) {} }, 1250)
                    return
                }
                // ③ 按过了还赖在这页：换安装方式
                if (now - complianceBackAt > 1800) {
                    complianceBackAt = now
                    InstallCenter.noteStuck(texts.maxByOrNull { it.length }?.trim()?.take(30) ?: "未备案提示")
                }
                return
            }
        } else if (!progressing && complianceBacks < 2 && now - installAt > 5000 &&
            now - complianceBackAt > 1400 &&
            !all.contains("继续安装") && !all.contains("仍要安装") && !all.contains("安装此应用")
        ) {
            // 兜底：页面上明明只有「知道了」，五秒一动不动，就是不认字也得按一次返回（用户实测这是唯一出路）
            InstallCenter.log("卡住5秒，按第 ${complianceBacks + 1} 次返回")
            complianceBacks++
            complianceBackAt = now
            fastUntil = now + 3200
            backOut(1)
            main.postDelayed({ try { tryInstall() } catch (_: Throwable) {} }, 80)
            main.postDelayed({ try { tryInstall() } catch (_: Throwable) {} }, 220)
            main.postDelayed({ try { tryInstall() } catch (_: Throwable) {} }, 420)
            return
        }

        // ⓪-2 硬兜底：这一页三秒完全没动过（点了也没反应），就当它是拦路的弹窗，按一次返回。
        //      以前全靠文字判断"是不是安装页"，一旦背后页面留着「继续安装」就会被误判成安装页，永远不按。
        //      现在不看文字：只要页面一动不动就按，每个包最多两次、间隔 1.4 秒。
        // 不再看任何文字，也不再看它是不是在「正在检测」：
        // 这台机器上未备案弹窗是叠在「正在检测」页上的，那页永远显示在检测，
        // 于是「进度正常就不许按」这条规则把自己锁死了，25 秒都在等，一次都没按。
        // 真检测两三秒就过去了，超过 5.5 秒还在检测 = 实际上被弹窗挡住走不动了。
        // 关键：页面还在变（段数在跳）说明系统还在推进，这时候按返回就是替用户点取消。
        // 奥里昂商店那次就是：11段 → 25段 正在变，我们 5 秒一到照按，直接把它按成「取消安装」。
        val quietFor = if (lastSegAt > 0) now - lastSegAt else now - pageStartAt
        // 用户实测：这一页只要挡住不动，1 秒多就该按返回；等 4~5 秒纯属干耗。
        val idleEnough = now - pageStartAt > 1200
        val busyTooLong = now - pageStartAt > 1500 && quietFor > 1200
        // 用户实测：有的包压根不弹备案，直接就是「勾选 + 继续安装」；这时候按返回=替他取消。
        // 所以只要页面上真的有安装操作，就交给下面的勾选/点按钮走，绝不按返回。
        val hasInstallUi = all.contains("继续安装") || all.contains("仍要安装") || all.contains("仍安装") ||
            all.contains("安装此应用") || all.contains("已了解") || all.contains("我已知晓") ||
            all.contains("确认安装") || all.contains("继续")
        if (!hasInstallUi && !InstallCenter.closing && now - complianceBackAt > 1200 && complianceBacks < 1 &&
            quietFor > 1100 &&
            (busyTooLong || (!progressing && idleEnough))
        ) {
            complianceBacks++
            complianceBackAt = now
            installAt = now
            fastUntil = 0L
            observeUntil = now + 1500
            InstallCenter.log(
                "卡住${(now - pageStartAt) / 1000}秒${if (progressing) "（它还说在检测）" else ""}，按第 $complianceBacks 次返回"
            )
            backOut(1)
            main.postDelayed({ try { tryInstall() } catch (_: Throwable) {} }, 1550)
            main.postDelayed({ try { tryInstall() } catch (_: Throwable) {} }, 1900)
            return
        }

        // ⓪-3 「疑似捆绑 / 未通过开发者验证」那类页面会要求输入应用名称，
        //      不填就点「继续安装」，系统会直接判成取消。所以先填名字，再往下点。
        if (typeWords.any { all.contains(it) } || all.contains("名称")) {
            val e = findEdit(root)
            if (e != null) {
                val cur = try { e.text?.toString() ?: "" } catch (_: Throwable) { "" }
                if (cur.isNotEmpty()) {
                    installTyped = true
                } else if (!installTyped) {
                    installTyped = true
                    installAt = now
                    val raw = InstallCenter.currentLabel.ifBlank { "应用" }
                    val name = raw.substringBeforeLast('.').replace(Regex("(?i)[-_ ]?v?\\d+(\\.\\d+)*.*$"), "").ifBlank { raw.substringBeforeLast('.') }
                    val okSet = setNodeText(e, name)
                    InstallCenter.log(if (okSet) "填了应用名称「$name」" else "填应用名称失败")
                    main.postDelayed({ try { tryInstall() } catch (_: Throwable) {} }, 400)
                    return
                }
            }
        }

        // 已经按过一次返回、页面还是不往前 → 绝不按第二下（第二下就是把整个安装退掉），
        // 直接换安装通道，让新界面把它顶掉
        if (complianceBacks >= 1 && !InstallCenter.closing &&
            now - complianceBackAt > 3000 && now - pageStartAt > 6000
        ) {
            complianceBackAt = now
            InstallCenter.noteStuck("未备案页按过返回仍不前进")
            return
        }

        // ① 先勾「我已了解风险 / 未经安全检测」——不勾，下面的「继续安装」是灰的，点了也没用。
        //    点完必须等页面刷新：以前 150ms 一轮，勾上又被自己点掉，来回跳。
        val consentCool = if (now < fastUntil) 250L else 800L
        if (now - consentAt > consentCool) {
            val box = findUnchecked(root)
            if (box != null) {
                installBoxClicks++
                consentAt = now
                installAt = now
                clickNode(box)
                return
            }
            val consent = findConsentText(root)
            if (consent != null) {
                installBoxClicks++
                consentAt = now
                installAt = now
                clickNode(consent)
                return
            }
        }

        // ①.5 「要不要开启安全模式 / 纯净模式」这类插播弹窗：能关就关，弹几次关几次
        if (!progressing && promoWords.any { all.contains(it) }) {
            val d = pickPromoDismiss(root)
            if (d != null) {
                installAt = now
                clickNode(d)
                return
            }
        }


        // ②.5 系统已经在取消这次安装（多半是备案校验拦下后自动取消）：别再点，立刻记掉
        val cancelPage = all.contains("正在取消") || all.contains("安装已取消") ||
            all.contains("已取消安装") || all.contains("取消安装中")
        if (cancelPage && !hasInstallUi) {
            InstallCenter.noteCancelledBySystem()
            return
        }

        // ③ 失败页：只有「没有可继续操作」时才算真失败。
        //    「未经安全审核 / 疑似捆绑」这类只是提醒，勾选一下还能继续装，绝不能报失败。
        val failKey = failWords.firstOrNull { all.contains(it) }
        if (failKey != null && !hasInstallUi) {
            val t = pickFinishBtn(root) ?: pickInstallBtn(root, all)
            if (t != null) {
                installAt = now
                clickNode(t)
            }
            // 先把「完成/确定/知道了」点掉再交差，别让下一个安装被这张失败页挡住
            InstallCenter.noteBlocked(reasonOf(texts, failKey))
            return
        }

        // ④ 装完（有「已安装 / 安装完成」，但还看得到「继续安装」就不算）
        val strongInstall = all.contains("继续安装") || all.contains("仍然安装") ||
            all.contains("仍要安装") || all.contains("安装此应用") || all.contains("是否安装")
        if (!byMarket && doneWords.any { all.contains(it) } && !strongInstall) {
            InstallCenter.noteDoneFromUi()
            val t = pickFinishBtn(root)
            if (t != null) {
                installAt = now
                clickNode(t)
            }
            return
        }

        // ⑤ 普通推进按钮
        val t = pickInstallBtn(root, all, strict)
        if (t == null) {
            val blockKey = blockWords.firstOrNull { all.contains(it) }
            if (blockKey != null && ++installStall >= 8) {
                installStall = 0
                InstallCenter.noteBlocked(reasonOf(texts, blockKey))
            }
            return
        }
        installStall = 0
        val lbl = labelOf(t) ?: ""
        // 同一个按钮在页面还没变化前不重复猛点（会把 ROM 的勾选/确认点乱）
        if (lbl.isNotEmpty() && lbl == lastBtnLabel && now - lastBtnAt < 700) return
        lastBtnLabel = lbl
        lastBtnAt = now
        installAt = now
        clickTries++
        // 点完「继续安装」先安静一会儿：系统这时候正在弹「输入应用名称」，
        // 我们再补点就等于是「风险没确认就硬装」，会直接被判取消
        observeUntil = now + 1000
        clickNode(t)
        main.postDelayed({ try { tryInstall() } catch (_: Throwable) {} }, 1100)
    }

    /** 关掉「开启安全模式 / 纯净模式」这类插播弹窗：文字按钮优先，没有文字就点右上角的 × */
    private fun pickPromoDismiss(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val cands = ArrayList<Cand>()
        walk(root) { n ->
            val t = labelOf(n) ?: return@walk
            val low = t.lowercase()
            if (t.length > 12) return@walk
            var score = when {
                low.contains("暂不") || low.contains("不开启") || low.contains("先不用") ||
                    low.contains("以后再说") || low.contains("跳过") || low.contains("不了") ||
                    low.contains("残忍拒绝") || low.contains("下次再说") -> 130
                low == "关闭" || low == "close" -> 110
                low == "×" || low == "x" || low == "✕" -> 120
                else -> 0
            }
            if (score > 0) {
                if (n.isClickable) score += 8
                cands.add(Cand(n, score))
            }
        }
        val byText = best(cands)
        if (byText != null) return byText
        // 纯图标的 ×：找右上角可点的那个
        var corner: AccessibilityNodeInfo? = null
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        walk(root) { n ->
            if (corner != null || !n.isClickable) return@walk
            val cls = n.className?.toString().orEmpty()
            if (!cls.contains("Image") && !cls.contains("Button") && !cls.contains("View")) return@walk
            val r = Rect()
            n.getBoundsInScreen(r)
            if (r.width() in 1..200 && r.height() in 1..200 &&
                r.centerY() < screenH * 0.3f && r.centerX() > screenW * 0.72f
            ) corner = n
        }
        return corner
    }

    /** 失败原因：优先照抄页面上真正写的那句，别自己编 */
    private fun reasonOf(texts: List<String>, key: String): String {
        val raw = (texts.filter { t -> t.contains(key) }.maxByOrNull { it.length }
            ?: texts.filter { t -> failWords.any { t.contains(it) } }.maxByOrNull { it.length }
            ?: texts.maxByOrNull { it.length } ?: "").trim()
        val low = raw.lowercase()
        return when {
            key.contains("纯净") || key.contains("仅允许") || key.contains("安全策略") ->
                "手机开了纯净模式（只允许装应用市场里的应用），需要你先去设置里关掉"
            low.contains("签名") ->
                "签名不一致：和手机上已装的同名应用冲突了，得先卸载旧版再装"
            (low.contains("版本") && (low.contains("低") || low.contains("old"))) || low.contains("降级") ->
                "手机上已经装了更高的版本，系统不允许装低的（要降级得先卸载新版）"
            low.contains("损坏") || low.contains("解析") || low.contains("无效") ->
                "安装包损坏，或者它根本不是有效的 APK"
            low.contains("空间") || low.contains("存储") ->
                "手机存储空间不足，装不下"
            raw.isNotEmpty() -> raw.take(80)
            else -> "系统没有给出原因，安装被拒绝了"
        }
    }

    private fun clickNode(n: AccessibilityNodeInfo) {
        // 手快的用户可能已经把页面点走了；节点过期就绝不能再按旧坐标点，否则会点到新页面的别的东西
        val alive = try { n.refresh() && n.isVisibleToUser } catch (_: Throwable) { false }
        if (!alive) return
        var x: AccessibilityNodeInfo? = n
        var guard = 0
        while (x != null && guard < 6) {
            if (x.isClickable) break
            x = x.parent
            guard++
        }
        val ok = try {
            (x ?: n).performAction(AccessibilityNodeInfo.ACTION_CLICK)
        } catch (_: Throwable) {
            false
        }
        // ok==true 也可能被安全策略吞掉（未备案/风险页最常见），这种情况必须补坐标手势
        if (!ok || gestureForced) tapCenter(n)
    }

    private val avoidWords = listOf("取消", "关闭", "返回", "放弃", "不允许", "拒绝", "稍后", "以后再说", "退出", "cancel", "close", "back")

    /** 真正的硬阻断：只有页面明确这么说、而且确实没有可点按钮时才算 */
    private val blockWords = listOf(
        "纯净模式", "仅允许安装应用市场", "仅支持应用市场安装", "安全策略禁止",
        "未备案", "没有备案", "未完成备案", "工信部", "开发者验证", "未通过开发者验证",
        "未经安全审核", "无法验证开发者", "未上架应用市场"
    )

    /** 失败/被拒的提示语：认得越多，给出的原因越准 */
    private val failWords = listOf(
        "安装失败", "安装未完成", "未安装", "无法安装", "不能安装", "禁止安装", "已阻止安装",
        "安装被阻止", "不允许安装", "解析错误", "解析失败", "安装包损坏", "文件损坏", "无效的安装包",
        "签名不一致", "签名冲突", "版本低于", "版本过低", "低于当前版本", "降级", "空间不足", "存储空间不足",
        "INSTALL_FAILED"
    )
    /** 「叫你去开安全模式/纯净模式」的插播弹窗 */
    private val promoWords = listOf(
        "安全中心", "安全检测", "发现风险", "风险应用", "存在风险", "威胁", "病毒", "恶意",
        "开启安全模式", "开启纯净模式", "启用安全模式", "启用纯净模式", "开启安全防护",
        "启动安全模式", "开启应用安全", "开启保护模式", "纯净模式更安全", "安全模式可",
        "暂不开启", "不开启安全"
    )
    private val typeWords = listOf(
        "输入应用名称", "请输入应用名称", "确认应用名称", "应用名称后继续", "输入应用名",
        "应用名称", "输入名称", "确认名称", "请输入该应用", "核对应用名称"
    )
    private val doneWords = listOf("安装完成", "应用已安装", "已安装", "安装成功", "installed")

    /**
     * 卸载窗口消失检测：手动卸载时用户点「取消」，系统不会给任何广播，只能靠这个
     */
    private fun checkDialogGone() {
        if (!UninstallCenter.running) {
            dialogUp = false
            goneTicks = 0
            return
        }
        val root = rootInActiveWindow
        val up = root != null && isInstaller(root.packageName?.toString() ?: "")
        if (up) {
            dialogUp = true
            goneTicks = 0
            return
        }
        if (!dialogUp) return
        if (++goneTicks >= 2) {
            dialogUp = false
            goneTicks = 0
            try { UninstallCenter.noteDialogClosed() } catch (_: Throwable) {}
        }
    }

    /**
     * 安装界面不一定在 packageinstaller 里：荣耀/华为常放在「系统管家」，
     * 有的 ROM 在应用市场里。这种宽松判定只给「安装」流程用，并且要求页面确实有「安装」字样，
     * 免得在系统管家别的页面上乱点。
     */
    private fun isMaybeInstaller(p: String): Boolean =
        isInstaller(p) || p.contains("systemmanager") || p.contains("appmarket") ||
            p.contains("security") || p.contains("hihonor") || p.contains("huawei") ||
            p.contains("packageinstall")

    private fun isInstaller(p: String): Boolean =
        p.contains("packageinstaller") ||
            p.contains("package.installer") ||
            p.contains("package_installer") ||
            p.contains("permissioncontroller") ||
            p.contains("pkginstall") ||
            p.contains("installer")

    private fun tryClick() {
        val auto = UninstallCenter.autoRunning
        // 非自动模式（手动点、或者已经跑完在收尾）只允许关结果页，绝不替你点「卸载」
        if (!auto && !UninstallCenter.canTidy) return
        if (auto && UninstallCenter.expectedPackage == null && !UninstallCenter.dismissMode) return
        val root = rootInActiveWindow ?: return
        val pkgName = root.packageName?.toString() ?: return
        if (pkgName == packageName || !isInstaller(pkgName)) return

        if (root.windowId != lastWindowId) {
            lastWindowId = root.windowId
            failureNotified = false
        }
        if (root.windowId != installWin) {
            installWin = root.windowId
            installTyped = false
        }
        UninstallCenter.noteDialogSeen()
        val now = System.currentTimeMillis()
        if (now - lastClickAt < 220) return

        val texts = ArrayList<String>()
        collectTexts(root, texts, 600)
        val all = texts.joinToString(" ").lowercase()
        val label = UninstallCenter.currentLabel

        // 一页一页地判断类型：失败页 / 结果页 / 确认页
        val isFailure = failureCtx.any { all.contains(it) }
        val isResult = doneCtx.any { all.contains(it) }
        if (isFailure || isResult) UninstallCenter.noteResultSeen()

        // 自动模式必须确认眼前的「卸载确认页」就是 expectedPackage 的那一个。
        // 结果页/失败页只点关闭，无需包名校验；真正会删数据的确认页才做归属核对。
        // 系统卸载框一般显示应用名；拿不到包名/应用名时不点“卸载/确定”，
        // 宁可不卸也不能卸错应用。dismissMode 只控制是否允许点收尾按钮，不能拿来跳过校验。
        val target = when {
            isFailure || isResult -> pickDismiss(root, all)
            auto -> {
                val expected = UninstallCenter.expectedPackage ?: return
                val exp = expected.lowercase()
                // 包名按“完整词”匹配，不能再用子串：com.a.b 会误命中 com.a.b.c 的确认框。
                val pkgHit = texts.any { packageTokenHit(it, exp) }
                // 应用名：整段相等，或作为带引号的独立名称出现（「微信」/“微信”）。
                // 不再用宽松 contains，避免“微信”误命中“微信分身”。
                val labelHit = label.isNotBlank() && texts.any {
                    val t = it.trim()
                    t.equals(label, true) || t.contains("「$label」") || t.contains("“$label”") || t.contains("\"$label\"")
                }
                val matches = pkgHit || labelHit
                if (!matches) return
                pickConfirm(root, all, label)
            }
            else -> null
        } ?: return

        // 同一个窗口里「卸载」和「完成」常常是同一页刷新出来的：
        // 以前按窗口计数，点满 2 次就永久放弃这一页 → 结果页的「完成」永远没人点，只能手点。
        // 现在改成按「页面签名 + 按钮文字」判重，页面一变就能再点，同一页也能隔 900ms 重试。
        val sig = root.windowId.toString() + "/" + (labelOf(target) ?: "") + "/" + all.hashCode()
        if (sig == lastSig && now - lastClickAt < 900) return
        lastSig = sig
        lastClickAt = now
        var node: AccessibilityNodeInfo? = target
        var guard = 0
        while (node != null && guard < 6) {
            if (node.isClickable) break
            node = node.parent
            guard++
        }
        val ok = try {
            (node ?: target).performAction(AccessibilityNodeInfo.ACTION_CLICK)
        } catch (_: Throwable) {
            false
        }
        if (!ok) tapCenter(target)
        UninstallCenter.noteClicked()
        // 结果页/后续弹窗常常紧接着就来，再补一脚，不等下一次事件
        main.postDelayed({ try { tryClick() } catch (_: Throwable) {} }, 220)
        if (isFailure && !failureNotified) {
            failureNotified = true
            UninstallCenter.noteFailed(failureReason(texts))
        }
    }

    // ---------------- 判断 ----------------

    private val uninstallCtx = listOf("卸载", "删除", "移除", "uninstall", "delete", "remove")
    private val installCtx = listOf("正在安装", "安装应用", "安装包", "更新应用", "升级", "install", "update")
    private val doneCtx = listOf(
        "已卸载", "卸载完成", "卸载成功", "删除成功", "删除完成", "已删除", "已移除", "uninstalled"
    )
    private val failureCtx = listOf(
        "卸载失败", "无法卸载", "不能卸载", "无法删除", "不能删除", "删除失败", "操作失败",
        "系统应用", "系统程序", "未卸载", "failed", "cannot uninstall"
    )
    private val cancelWords = listOf("取消", "保留", "保留数据", "稍后", "cancel", "keep")

    /** 专用动词：基本只出现在卸载流程里，权重最高 */
    private val strongWords = listOf(
        "卸载", "删除", "移除", "卸载应用", "确认卸载", "确定卸载", "立即卸载", "马上卸载",
        "删除应用", "移除应用", "继续卸载", "卸载并删除", "uninstall", "delete", "remove"
    )

    /** 通用动词：只有页面确实处在卸载语境里才认可 */
    private val weakWords = listOf(
        "确定", "确认", "继续", "下一步", "下一个", "好的", "好", "是", "ok", "okay", "yes", "next"
    )

    /** 包名整词命中：前后不能紧贴字母/数字/下划线/点，避免前缀包含误命中 */
    private fun packageTokenHit(text: String, pkg: String): Boolean {
        val t = text.lowercase()
        var from = 0
        while (true) {
            val i = t.indexOf(pkg, from)
            if (i < 0) return false
            val before = if (i == 0) ' ' else t[i - 1]
            val afterIdx = i + pkg.length
            val after = if (afterIdx >= t.length) ' ' else t[afterIdx]
            val okBefore = !(before.isLetterOrDigit() || before == '_' || before == '.')
            val okAfter = !(after.isLetterOrDigit() || after == '_' || after == '.')
            if (okBefore && okAfter) return true
            from = i + 1
        }
    }

    private data class Cand(val node: AccessibilityNodeInfo, val score: Int)

    private fun pickConfirm(
        root: AccessibilityNodeInfo,
        all: String,
        label: String
    ): AccessibilityNodeInfo? {
        val hasUninstall = uninstallCtx.any { all.contains(it) }
        val hasDone = doneCtx.any { all.contains(it) }
        val looksInstall = installCtx.any { all.contains(it) }
        // 完全没有卸载语境，又像安装/更新页面：一律不点
        if (!hasUninstall && !hasDone) return null
        if (!hasUninstall && looksInstall) return null
        val labelHit = label.isNotBlank() && all.contains(label.lowercase())

        val cands = ArrayList<Cand>()
        walk(root) { n ->
            val t = labelOf(n)
            if (t != null && t.length <= 12) {
                val low = t.lowercase()
                if (cancelWords.none { low == it || low.contains(it) }) {
                    var score = 0
                    if (strongWords.any { low == it }) score = 100
                    else if (strongWords.any { low.contains(it) }) score = 70
                    else if (weakWords.any { low == it }) score = if (hasUninstall) 45 else 0
                    else if (weakWords.any { low.contains(it) }) score = if (hasUninstall) 30 else 0
                    if (score > 0) {
                        if (n.isClickable) score += 8
                        if (labelHit) score += 10
                        cands.add(Cand(n, score))
                    }
                }
            }
        }
        return best(cands)
    }

    private fun pickDismiss(root: AccessibilityNodeInfo, all: String): AccessibilityNodeInfo? {
        val hasDone = doneCtx.any { all.contains(it) }
        val hasFail = failureCtx.any { all.contains(it) }
        // 只在真正的「结果页 / 失败页」上点：一定要有「已卸载 / 卸载失败」这类结论文字。
        // 光看到「完成 / 成功」不算数——有的确认页文案里就带这几个字，点了等于替你点了确定。
        if (!hasDone && !hasFail) return null
        val dismissWords = listOf(
            "完成", "完成卸载", "好的", "我知道了", "知道了", "关闭", "确定", "确认",
            "下一步", "下一个", "继续", "ok", "done", "next", "continue", "close"
        )
        val cands = ArrayList<Cand>()
        walk(root) { n ->
            val t = labelOf(n)
            if (t != null && t.length <= 8) {
                val low = t.lowercase()
                if (cancelWords.none { low == it } &&
                    !"卸载".equals(low) && !"删除".equals(low)
                ) {
                    var score = 0
                    if (dismissWords.any { low == it }) score = 80
                    else if (dismissWords.any { low.contains(it) }) score = 40
                    if (score > 0) {
                        if (n.isClickable) score += 6
                        cands.add(Cand(n, score))
                    }
                }
            }
        }
        return best(cands)
    }

    /** 分数优先；同分取更靠右下（中文系统确认键在右/下） */
    private fun best(cands: List<Cand>): AccessibilityNodeInfo? {
        if (cands.isEmpty()) return null
        val r = Rect()
        return cands.sortedWith(
            compareByDescending<Cand> { it.score }
                .thenByDescending { c -> runCatching { c.node.getBoundsInScreen(r); r.centerY() }.getOrDefault(0) }
                .thenByDescending { c -> runCatching { c.node.getBoundsInScreen(r); r.centerX() }.getOrDefault(0) }
        ).firstOrNull()?.node
    }

    /** 从失败页里挑一句最能说明原因的话，给用户看 */
    private fun failureReason(texts: List<String>): String {
        val keys = listOf("无法卸载", "不能卸载", "卸载失败", "无法删除", "删除失败", "系统应用", "系统程序", "操作失败", "未卸载")
        // 优先找“长的、带原因的”那句，而不是标题
        val hit = texts
            .filter { t -> keys.any { t.contains(it) } }
            .maxByOrNull { it.length }
        val raw = (hit ?: texts.maxByOrNull { it.length } ?: "").trim()
        return if (raw.isEmpty()) "系统拒绝卸载（可能是系统应用）" else raw.take(60)
    }

    private fun labelOf(n: AccessibilityNodeInfo): String? {
        val t = n.text?.toString()?.trim().orEmpty()
        if (t.isNotEmpty()) return t
        val d = n.contentDescription?.toString()?.trim().orEmpty()
        return if (d.isNotEmpty()) d else null
    }

    private fun collectTexts(root: AccessibilityNodeInfo, out: MutableList<String>, limit: Int) {
        walk(root) { n ->
            if (out.size >= limit) return@walk
            val t = n.text?.toString()?.trim()
            if (!t.isNullOrEmpty()) out.add(t)
            val d = n.contentDescription?.toString()?.trim()
            if (!d.isNullOrEmpty()) out.add(d)
        }
    }

    private fun progressingNow(all: String): Boolean =
        progressingWords.any { all.contains(it) }

    /** 找「关闭 / ×」：先看文字与无障碍描述，再退到右上角那颗圆形图标 */
    private fun findCloseIcon(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var byLabel: AccessibilityNodeInfo? = null
        walk(root) { n ->
            if (byLabel == null) {
                val t = (labelOf(n) ?: "").trim()
                val d = (n.contentDescription?.toString() ?: "").trim()
                val both = "$t $d"
                if (both.length <= 16 && (both.contains("关闭") || both.equals("close", true) ||
                        both == "×" || both == "✕" || both == "X" || both == "x")
                ) byLabel = n
            }
        }
        if (byLabel != null) return byLabel
        var corner: AccessibilityNodeInfo? = null
        val w = resources.displayMetrics.widthPixels
        val h = resources.displayMetrics.heightPixels
        walk(root) { n ->
            if (corner == null && (n.isClickable || n.parent != null)) {
                val r = Rect()
                try { n.getBoundsInScreen(r) } catch (_: Throwable) { return@walk }
                if (r.width() in 40..220 && r.height() in 40..220 &&
                    r.centerY() < h * 0.25f && r.centerX() > w * 0.75f
                ) corner = n
            }
        }
        return corner
    }

    private fun walk(root: AccessibilityNodeInfo, visit: (AccessibilityNodeInfo) -> Unit) {
        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.add(root)
        var visited = 0
        while (q.isNotEmpty() && visited < 800) {
            val n = q.removeFirst()
            visited++
            try { visit(n) } catch (_: Throwable) {}
            for (i in 0 until n.childCount) {
                try { n.getChild(i)?.let { q.add(it) } } catch (_: Throwable) {}
            }
        }
    }

    /** 无障碍点击失败时，按坐标补一击（部分 ROM 的弹窗按钮不吃 ACTION_CLICK） */
    /** 这个坐标是不是正落在「取消/关闭/返回」按钮上：是就绝不下手 */
    private fun onDangerButton(x: Float, y: Float): Boolean {
        val root = rootInActiveWindow ?: return false
        var hit = false
        walk(root) { n ->
            if (hit) return@walk
            val t = labelOf(n) ?: return@walk
            val low = t.lowercase()
            if (avoidWords.any { low == it || low.contains(it) }) {
                val rr = Rect()
                n.getBoundsInScreen(rr)
                if (x >= rr.left && x <= rr.right && y >= rr.top && y <= rr.bottom) hit = true
            }
        }
        return hit
    }

    private fun tapCenter(node: AccessibilityNodeInfo) {
        try {
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.width() <= 0 || r.height() <= 0) return
            if (onDangerButton(r.exactCenterX(), r.exactCenterY())) return
            val path = Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }
            val g = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0L, 60L))
                .build()
            dispatchGesture(g, null, null)
        } catch (_: Throwable) {
        }
    }
}
