package com.luogen.filehub.data

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/**
 * 自动安装引擎（从 AutoApkInstaller 的 InstallerService 移植 + 按罗根这台荣耀的实测重写）
 *
 * 与旧逻辑最大的区别：
 * 1) 扫【所有窗口】，不是只看 rootInActiveWindow。安装器、安全中心浮层、风险确认、推荐页
 *    常常是不同 window，只看活动窗口就会出现「明明有字却认不到 / 混起第二个就不点了」。
 * 2) 勾选优先于拦截弹窗：荣耀风险页的文字同时含「存在风险」和「已了解」，先判拦截会先按返回，
 *    把页面关掉 = 看起来完全没反应。
 * 3) 勾选用 5 级策略（checkable → CheckBox/Switch → 文字左侧小方块 → 同行控件 → 文字左偏移），
 *    最后都走手势坐标点击（厂商自绘控件不吃 ACTION_CLICK，这就是「时点时不点」的根因）。
 * 4) 点击去重：同一个控件 1 秒内只点一次，同一坐标 1.5 秒内只点一次，绝不连点成「取消安装」。
 * 5) 「未检测到风险 → 继续安装」这种页：直接点继续安装，且允许按钮暂时置灰时继续等/回头补勾选。
 *
 * 引擎只负责「点」，结果永远交给 InstallCenter 用 PackageManager 去核对，避免页面文字骗人。
 */
object AutoInstallEngine {

    private const val TAG = "AIE"

    // ---------------- 状态 ----------------
    private var jobKey = ""
    private var winId = -1
    private var lastClickKey = ""
    private var lastClickAt = 0L
    private var lastTapX = -99999
    private var lastTapY = -99999
    private var lastTapAt = 0L
    private var pageSig = ""
    private var pageSigAt = 0L
    private var pageSigTicks = 0
    private var settingsBackAt = 0L
    private var settingsBacks = 0
    private var lastPositiveAt = 0L
    private var lastActionAt = 0L
    private var lastAction = ""
    private var doneClickedAt = 0L

    fun reset() {
        jobKey = ""
        winId = -1
        lastClickKey = ""
        lastClickAt = 0L
        lastTapX = -99999
        lastTapY = -99999
        lastTapAt = 0L
        pageSig = ""
        pageSigAt = 0L
        pageSigTicks = 0
        settingsBackAt = 0L
        settingsBacks = 0
        lastPositiveAt = 0L
        lastActionAt = 0L
        lastAction = ""
        doneClickedAt = 0L
    }

    // ---------------- 节点 ----------------
    private class N {
        var node: AccessibilityNodeInfo? = null
        var label: String = ""
        var cls: String = ""
        var clickable = false
        var checkable = false
        var checked = false
        var editable = false
        var enabled = true
        var bounds = Rect()
    }

    /**
     * @return true 表示「这一屏是安装相关的，我处理过了（或决定等）」，调用方不要再跑旧逻辑
     */
    fun handle(svc: AccessibilityService): Boolean {
        if (!InstallCenter.autoRunning) return false
        if (InstallCenter.closing || InstallCenter.tidy) return false

        val key = InstallCenter.currentLabel
        if (key != jobKey) {
            reset()
            jobKey = key
        }

        val nodes = ArrayList<N>()
        var activePkg = ""
        var topWinId = -1
        try {
            val ws = svc.windows
            if (ws != null) {
                for (w in ws) {
                    if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue
                    val r = try { w.root } catch (_: Throwable) { null } ?: continue
                    val p = r.packageName?.toString() ?: continue
                    if (p == svc.packageName) continue
                    if (w.isFocused || w.isActive) {
                        activePkg = p
                        topWinId = w.id
                    }
                    collect(r, nodes, 0)
                }
            }
        } catch (_: Throwable) {
        }
        if (nodes.isEmpty()) {
            val r = svc.rootInActiveWindow ?: return false
            val p = r.packageName?.toString() ?: return false
            if (p == svc.packageName) return false
            activePkg = p
            topWinId = r.windowId
            collect(r, nodes, 0)
        }
        // 去重（同一节点可能在多窗口里出现两次）
        val seen = HashSet<String>()
        nodes.removeAll { n ->
            val k = n.label + "|" + n.bounds.toString() + "|" + n.cls
            !seen.add(k)
        }
        val texts = nodes.map { it.label }.filter { it.isNotBlank() }
        if (texts.isEmpty()) return false
        val all = texts.joinToString("\n")
        val low = all.lowercase()

        val hasCheck = containsAny(low, CHECK_CONTEXT_KEYS)
        val inInstaller = isInstallerPkg(activePkg) || installScore(low) >= 2 || hasCheck
        if (!inInstaller) return false

        if (topWinId != winId) {
            winId = topWinId
            lastClickKey = ""
            lastClickAt = 0L
            pageSig = ""
            pageSigTicks = 0
            settingsBackAt = 0L
            settingsBacks = 0
        }

        // 页面快照：连续 20 轮一模一样 = 这一页我们点不动了
        if (low == pageSig) {
            pageSigTicks++
        } else {
            pageSig = low
            pageSigAt = System.currentTimeMillis()
            pageSigTicks = 0
        }

        // ---------- 0) 荣耀「安全模式」全屏引导：只点右上角 ×，绝不点「开启安全模式」----------
        if ((low.contains("安全模式") && (low.contains("未开启") || low.contains("开启安全模式"))) ||
            (low.contains("防范安装恶意应用") && low.contains("安全模式"))
        ) {
            val x = findCloseIcon(nodes)
            if (x != null) {
                act("关掉安全模式引导页") { tapNode(svc, x) }
            } else if (System.currentTimeMillis() - settingsBackAt > 1000) {
                settingsBackAt = System.currentTimeMillis()
                act("安全模式页按返回") { back(svc) }
            }
            return true
        }

        // ---------- 0.5) 被引导进系统「设置」页：只按一次返回，退出即可，不动里面的开关 ----------
        if (activePkg.contains("settings") &&
            (low.contains("安全模式") || low.contains("删除安装包") || low.contains("关于") || low.contains("应用管理"))
        ) {
            val now = System.currentTimeMillis()
            if (settingsBacks < 6 && now - settingsBackAt > 1200) {
                settingsBacks++
                settingsBackAt = now
                act("从设置页返回安装界面（第 $settingsBacks 次）") { back(svc) }
            }
            return true
        }

        // ---------- 1) 进行中：任何按钮都别碰（正在检测/安装/校验/优化）----------
        val progressing = containsAny(low, WAIT_KEYS)
        if (progressing) {
            InstallCenter.noteInstalling()
            // 例外：正在检测时可以关掉挡在上面的纯提示弹窗
            if (!hasCheck) {
                val x = findCloseIcon(nodes)
                if (x != null && containsAny(low, POPUP_HINT_KEYS)) {
                    act("关掉检测页上的提示") { tapNode(svc, x) }
                }
            }
            return true
        }

        // ---------- 2) 完成 / 失败 ----------
        val doneHit = containsAny(low, DONE_KEYS)
        val failHit = containsAny(low, FAIL_KEYS)
        if (doneHit || failHit) {
            val doneBtn = findButton(nodes, listOf(listOf("完成", "打开", "done", "open")), exact = true)
                ?: findButton(nodes, listOf(listOf("完成", "打开")), allowFuzzy = true)
            if (doneHit || doneBtn != null) {
                val now = System.currentTimeMillis()
                if (now - doneClickedAt > 1500) {
                    doneClickedAt = now
                    if (doneBtn != null) {
                        act("点「完成」收尾") { tapNode(svc, doneBtn) }
                    } else {
                        act("完成页按返回收尾") { back(svc) }
                    }
                }
                // 结果交给 Center 用 PackageManager 核对（页面说成功不算数）
                InstallCenter.noteDoneFromUi()
                return true
            }
            if (failHit) {
                val reason = (texts.firstOrNull { t -> FAIL_KEYS.any { t.contains(it, true) } }
                    ?: texts.maxByOrNull { it.length } ?: "系统提示安装失败").take(50)
                InstallCenter.log("页面提示失败：$reason")
                InstallCenter.noteBlocked(reason)
                return true
            }
        }

        // ---------- 3) 勾选（必须早于拦截弹窗）----------
        if (hasCheck) {
            if (tapCheckbox(svc, nodes, texts, low)) return true
        }

        // ---------- 4) 拦截 / 风险弹窗：能点「仍要安装」就点，点不了才返回 ----------
        if (containsAny(low, BLOCKED_KEYS)) {
            val risky = findButton(nodes, RISKY_GROUPS)
            if (risky != null) {
                act("点「仍要安装/继续安装」") { tapNode(svc, risky) }
                return true
            }
            val ack = findButton(nodes, listOf(listOf("知道了", "我知道了", "我知道", "确定")), exact = true)
            if (ack != null) {
                act("点「知道了」") { tapNode(svc, ack) }
                return true
            }
            if (!hasCheck) {
                val x = findCloseIcon(nodes)
                if (x != null) {
                    act("点弹窗右上角 × 关闭") { tapNode(svc, x) }
                } else {
                    act("拦截弹窗按返回关闭") { back(svc) }
                }
                return true
            }
            // 要求勾选的页：绝不按返回（按了就变「取消安装」），继续往下补勾选/点安装
        }

        // ---------- 5) 普通提示弹窗（有提示文字 + 关闭按钮）----------
        if (containsAny(low, POPUP_HINT_KEYS)) {
            val close = findButton(nodes, CLOSE_GROUPS, exact = true)
            if (close != null) {
                act("关掉提示弹窗") { tapNode(svc, close) }
                return true
            }
            val x = findCloseIcon(nodes)
            if (x != null) {
                act("点提示弹窗右上角 ×") { tapNode(svc, x) }
                return true
            }
        }

        // ---------- 6) 捆绑包：输入应用名称 ----------
        if (containsAny(low, BUNDLE_KEYS)) {
            val edit = nodes.firstOrNull { it.editable }
            if (edit?.node != null) {
                act("填「疑似捆绑」的应用名称") {
                    val args = Bundle()
                    args.putCharSequence(
                        AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "罗根文件管家"
                    )
                    try { edit.node?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) } catch (_: Throwable) {}
                }
                return true
            }
        }

        // ---------- 7) 主按钮：继续安装 / 安装 / 确定 ----------
        val pos = findButton(nodes, POSITIVE_GROUPS)
        if (pos != null) {
            lastPositiveAt = System.currentTimeMillis()
            act("点「${labelOf(pos).ifBlank { "安装" }}」") { tapNode(svc, pos) }
            return true
        }
        // 按钮在但置灰：多半是勾选没生效 → 回头再勾一次（不按返回，按返回就取消安装了）
        if (hasCheck) {
            val grey = findButtonAny(nodes, POSITIVE_GROUPS)
            if (grey != null) {
                if (tapCheckbox(svc, nodes, texts, low, force = true)) return true
            }
        }

        // ---------- 8) 兜底 ----------
        if (hasCheck && pageSigTicks >= 20) {
            InstallCenter.noteBlocked(
                "这一页（${texts.maxByOrNull { it.length }?.take(30) ?: "安装确认"}）勾了也点不动，已跳过"
            )
            return true
        }
        return true
    }

    /** 扫所有窗口的节点；返回 (活动窗口包名, 节点) */
    private fun scan(svc: AccessibilityService): Pair<String, ArrayList<N>> {
        val out = ArrayList<N>()
        var activePkg = ""
        try {
            val ws = svc.windows
            if (ws != null) {
                for (w in ws) {
                    if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue
                    val r = try { w.root } catch (_: Throwable) { null } ?: continue
                    val p = r.packageName?.toString() ?: continue
                    if (p == svc.packageName) continue
                    if (activePkg.isEmpty() && (w.isFocused || w.isActive)) activePkg = p
                    collect(r, out, 0)
                }
            }
        } catch (_: Throwable) {
        }
        if (out.isEmpty()) {
            val r = svc.rootInActiveWindow ?: return Pair("", out)
            val p = r.packageName?.toString() ?: return Pair("", out)
            if (p != svc.packageName) {
                activePkg = p
                collect(r, out, 0)
            }
        }
        return Pair(activePkg, out)
    }

    /**
     * 安装器之外那些窗口的文字（安全中心浮层、风险页、设置页）。
     * 主逻辑只看活动窗口，浮层里的字它读不到，就会「该点不点」。
     */
    fun otherWindowTexts(svc: AccessibilityService): List<String> {
        val out = ArrayList<String>()
        try {
            val activeRootPkg = svc.rootInActiveWindow?.packageName?.toString()
            val ws = svc.windows ?: return out
            for (w in ws) {
                if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue
                val r = try { w.root } catch (_: Throwable) { null } ?: continue
                val p = r.packageName?.toString() ?: continue
                if (p == svc.packageName) continue
                if (w.isFocused || w.isActive) continue
                if (p == activeRootPkg && out.isEmpty()) {
                    // 同一包的另一层窗口，照样收
                }
                val tmp = ArrayList<N>()
                collect(r, tmp, 0)
                for (n in tmp) if (n.label.isNotBlank()) out.add(n.label)
                if (out.size > 200) break
            }
        } catch (_: Throwable) {
        }
        return out
    }

    /**
     * 兜底补刀：主逻辑两秒动不了的时候，只做「勾选」和「点继续安装/安装」两件事。
     * 绝不按返回 —— 返回在安装页上等于取消安装。
     */
    fun assist(svc: AccessibilityService) {
        if (!InstallCenter.autoRunning || InstallCenter.closing || InstallCenter.tidy) return
        val (pkg, nodes) = scan(svc)
        if (nodes.isEmpty()) return
        val texts = nodes.map { it.label }.filter { it.isNotBlank() }
        if (texts.isEmpty()) return
        val low = texts.joinToString("\n").lowercase()
        val hasCheck = containsAny(low, CHECK_CONTEXT_KEYS)
        if (!isInstallerPkg(pkg) && installScore(low) < 2 && !hasCheck) return
        if (containsAny(low, WAIT_KEYS)) return
        if (containsAny(low, DONE_KEYS) || containsAny(low, FAIL_KEYS)) return

        if (hasCheck && tapCheckbox(svc, nodes, texts, low)) return

        val pos = findButton(nodes, listOf(listOf("继续安装")))
            ?: findButton(nodes, listOf(listOf("安装", "install")))
        if (pos != null) {
            lastPositiveAt = System.currentTimeMillis()
            act("兜底点「${labelOf(pos).ifBlank { "安装" }}」") { tapNode(svc, pos) }
        }
    }

    // ---------------- 勾选 ----------------

    private fun tapCheckbox(
        svc: AccessibilityService,
        nodes: List<N>,
        texts: List<String>,
        low: String,
        force: Boolean = false
    ): Boolean {
        // 已经勾上了就别再点（再点会取消）
        if (!force && nodes.any { it.checkable && it.checked }) return false

        val textN = nodes.filter { it.bounds.width() > 0 && containsAny(it.label.lowercase(), CHECK_CONTEXT_KEYS) }
            .let { c ->
                c.firstOrNull { it.label.contains("已了解") }
                    ?: c.firstOrNull { it.label.contains("已知悉") }
                    ?: c.firstOrNull { it.label.contains("我已知晓") }
                    ?: c.firstOrNull { it.label.contains("存在风险") }
                    ?: c.maxByOrNull { it.bounds.height() }
            }

        // 策略1：标准 checkable 且未勾选，优先与协议文字同一行
        val checkables = nodes.filter {
            it.checkable && !it.checked && it.enabled && it.bounds.width() > 0 && it.bounds.height() > 0 &&
                it.bounds.width() <= 200 && it.bounds.height() <= 200
        }
        if (checkables.isNotEmpty()) {
            val cy = textN?.bounds?.centerY() ?: -1
            val target = if (cy >= 0) checkables.minByOrNull { Math.abs(it.bounds.centerY() - cy) } ?: checkables[0]
            else checkables[0]
            act("勾选（标准控件）") { tapPoint(svc, target.bounds.centerX(), target.bounds.centerY()) }
            return true
        }
        // 策略2：class 是 CheckBox/Switch 但系统没标 checkable
        nodes.firstOrNull {
            !it.checked && it.enabled && it.bounds.width() in 24..200 && it.bounds.height() in 24..200 &&
                (it.cls.contains("CheckBox") || it.cls.contains("RadioButton") ||
                    it.cls.contains("Switch") || it.cls.contains("ToggleButton") ||
                    it.cls.contains("CheckedTextView"))
        }?.let {
            act("勾选（类名识别）") { tapPoint(svc, it.bounds.centerX(), it.bounds.centerY()) }
            return true
        }
        // 策略2.5：厂商自绘的小方框（协议文字左侧 140px 内的近方形控件）
        if (textN != null) {
            val cy = textN.bounds.centerY()
            val sq = nodes.filter { n ->
                n.enabled && !n.bounds.isEmpty &&
                    n.bounds.width() in 24..140 && n.bounds.height() in 24..140 &&
                    Math.abs(n.bounds.width() - n.bounds.height()) <= 40 &&
                    Math.abs(n.bounds.centerY() - cy) < Math.max(90, textN.bounds.height()) &&
                    n.bounds.right <= textN.bounds.left + 20 &&
                    !containsAny(n.label.lowercase(), DANGER_KEYS) &&
                    !containsAny(n.label, RECO_KEYS)
            }.minByOrNull { Math.abs(it.bounds.width() - it.bounds.height()) }
            if (sq != null) {
                act("勾选（自绘方框）") { tapPoint(svc, sq.bounds.centerX(), sq.bounds.centerY()) }
                return true
            }
            // 策略3：协议同一行里最小的可点控件
            val row = nodes.filter {
                it.clickable && it.enabled && it.bounds.width() > 0 &&
                    Math.abs(it.bounds.centerY() - cy) < Math.max(60, textN.bounds.height() / 2) &&
                    it.bounds.left < textN.bounds.right &&
                    !containsAny(it.label.lowercase(), DANGER_KEYS) &&
                    !containsAny(it.label, RECO_KEYS)
            }.minByOrNull { it.bounds.width() }
            if (row != null && row.bounds.width() < textN.bounds.width()) {
                act("勾选（同行控件）") { tapPoint(svc, row.bounds.centerX(), row.bounds.centerY()) }
                return true
            }
            // 策略4：协议整行可点 → 点文字
            if (textN.clickable) {
                act("勾选（点协议行）") { tapPoint(svc, textN.bounds.centerX(), textN.bounds.centerY()) }
                return true
            }
            // 策略5：点文字左边（勾选圆圈的位置）
            val tx = Math.max(textN.bounds.left - 55, 24)
            act("勾选（点文字左侧）") { tapPoint(svc, tx, cy) }
            return true
        }
        // 文字都没匹配上：退到「关键词勾选框」
        nodes.firstOrNull {
            (it.checkable || it.cls.contains("CheckBox")) && !it.checked && it.enabled &&
                containsAny(it.label.lowercase(), CHECK_KEYS)
        }?.let {
            act("勾选（关键词）") { tapPoint(svc, it.bounds.centerX(), it.bounds.centerY()) }
            return true
        }
        return false
    }

    // ---------------- 工具 ----------------

    private fun collect(node: AccessibilityNodeInfo?, out: ArrayList<N>, depth: Int) {
        if (node == null || depth > 45) return
        try {
            val n = N()
            n.node = node
            val t = node.text?.toString()?.trim() ?: ""
            val d = node.contentDescription?.toString()?.trim() ?: ""
            n.label = if (t.length >= d.length) t else d
            n.cls = node.className?.toString() ?: ""
            n.clickable = node.isClickable
            n.checkable = node.isCheckable
            n.checked = node.isChecked
            n.editable = n.cls.contains("EditText")
            n.enabled = node.isEnabled
            node.getBoundsInScreen(n.bounds)
            out.add(n)
            for (i in 0 until node.childCount) {
                collect(node.getChild(i), out, depth + 1)
            }
        } catch (_: Throwable) {
        }
    }

    private fun labelOf(n: AccessibilityNodeInfo): String = try {
        (n.text?.toString() ?: n.contentDescription?.toString() ?: "").trim()
    } catch (_: Throwable) {
        ""
    }

    private fun findButton(
        nodes: List<N>,
        groups: List<List<String>>,
        exact: Boolean = false,
        allowFuzzy: Boolean = false
    ): AccessibilityNodeInfo? {
        for (g in groups) {
            for (n in nodes) {
                if (n.node == null) continue
                if (!n.clickable && !n.checkable) continue
                if (!n.enabled) continue
                val l = n.label.trim()
                if (l.isEmpty() || l.length > (if (exact) 8 else 16)) continue
                if (containsAny(l.lowercase(), DANGER_KEYS)) continue
                if (containsAny(l, RECO_KEYS)) continue
                if (g.any { l.equals(it, true) || (!exact && l.contains(it, true)) }) return n.node
            }
        }
        if (!exact) {
            for (n in nodes) {
                if (n.node == null || !n.clickable || !n.enabled) continue
                val l = n.label.trim()
                if (l.length <= 16) continue
                if (containsAny(l.lowercase(), DANGER_KEYS) || containsAny(l, RECO_KEYS)) continue
                if (groups.flatten().any { l.contains(it, true) }) return n.node
            }
        }
        return null
    }

    /** 找「按钮存在但置灰」的情况 */
    private fun findButtonAny(nodes: List<N>, groups: List<List<String>>): AccessibilityNodeInfo? =
        nodes.firstOrNull { n ->
            n.node != null && n.label.trim().length <= 8 && n.label.isNotBlank() &&
                groups.flatten().any { n.label.trim().equals(it, true) } &&
                !containsAny(n.label.lowercase(), DANGER_KEYS)
        }?.node

    private fun findCloseIcon(nodes: List<N>): AccessibilityNodeInfo? {
        nodes.firstOrNull { n ->
            n.node != null && n.bounds.width() in 24..200 && n.bounds.height() in 24..200 &&
                (n.label.contains("关闭") || n.label.equals("close", true) ||
                    n.label == "×" || n.label == "✕" || n.label == "X" || n.label == "x")
        }?.let { return it.node }
        // 右上角那颗圆按钮
        val w = try { android.content.res.Resources.getSystem().displayMetrics.widthPixels } catch (_: Throwable) { 1080 }
        val h = try { android.content.res.Resources.getSystem().displayMetrics.heightPixels } catch (_: Throwable) { 2340 }
        return nodes.firstOrNull { n ->
            n.node != null && n.clickable && n.label.isBlank() &&
                n.bounds.width() in 40..200 && n.bounds.height() in 40..200 &&
                n.bounds.centerY() < h * 0.12f && n.bounds.centerX() > w * 0.8f
        }?.node
    }

    private fun tapNode(svc: AccessibilityService, node: AccessibilityNodeInfo) {
        val ok = try { node.performAction(AccessibilityNodeInfo.ACTION_CLICK) } catch (_: Throwable) { false }
        if (!ok) {
            try { node.parent?.performAction(AccessibilityNodeInfo.ACTION_CLICK) } catch (_: Throwable) {}
        }
        if (!ok) {
            val r = Rect()
            try {
                node.getBoundsInScreen(r)
                if (!r.isEmpty) tapPoint(svc, r.centerX(), r.centerY())
            } catch (_: Throwable) {
            }
        }
    }

    private fun tapPoint(svc: AccessibilityService, x: Int, y: Int) {
        if (x <= 0 || y <= 0) return
        val now = System.currentTimeMillis()
        val gx = x / 40
        val gy = y / 40
        if (gx == lastTapX && gy == lastTapY && now - lastTapAt < 1200) return
        lastTapX = gx
        lastTapY = gy
        lastTapAt = now
        try {
            val p = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
            val stroke = GestureDescription.StrokeDescription(p, 0, 60)
            svc.dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
        } catch (_: Throwable) {
            try {
                val p = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
                svc.dispatchGesture(
                    GestureDescription.Builder()
                        .addStroke(GestureDescription.StrokeDescription(p, 0, 50)).build(), null, null
                )
            } catch (_: Throwable) {
            }
        }
    }

    private fun back(svc: AccessibilityService) {
        try { svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) } catch (_: Throwable) {}
    }

    /** 统一节流：同一动作 700ms 内只做一次，避免连点 */
    private fun act(name: String, block: () -> Unit) {
        val now = System.currentTimeMillis()
        if (name == lastAction && now - lastActionAt < 700) return
        lastAction = name
        lastActionAt = now
        try { block() } catch (_: Throwable) {}
        InstallCenter.setDebugQuiet(name)
    }

    private fun containsAny(text: String, keys: List<String>): Boolean =
        keys.any { text.contains(it, true) }

    private fun installScore(low: String): Int {
        var s = 0
        for (k in listOf("安装", "install", "应用来源", "未知来源", "继续安装", "已了解", "风险")) {
            if (low.contains(k.lowercase())) s++
        }
        return s
    }

    private fun isInstallerPkg(p: String): Boolean =
        p.contains("packageinstaller") || p.contains("package.installer") ||
            p.contains("package_installer") || p.contains("permissioncontroller") ||
            p.contains("pkginstall") || p.contains("installer") ||
            p.contains("hihonor.systemmanager") || p.contains("securitycenter") ||
            p.contains("systemmanager") || p.contains("appmarket") || p.contains("appstore")

    // ---------------- 词库 ----------------

    private val WAIT_KEYS = listOf(
        "正在安装", "正在检测", "安全检测中", "正在校验", "正在验证", "正在扫描", "正在优化",
        "正在解包", "正在准备", "安装中", "installing"
    )
    private val DONE_KEYS = listOf(
        "安装完成", "安装成功", "应用已安装", "已安装完成", "app installed", "successfully installed"
    )
    private val FAIL_KEYS = listOf(
        "安装失败", "无法安装", "应用未安装", "安装未完成", "未安装应用", "与已安装应用"
    )
    private val CHECK_CONTEXT_KEYS = listOf(
        "已了解", "已知悉", "我已知晓", "我已知道", "存在风险", "请谨慎安装", "未经荣耀",
        "未经审核", "未通过开发者", "风险自负", "了解此应用", "可能无法追溯", "我自愿", "愿意承担"
    )
    private val CHECK_KEYS = listOf(
        "我已阅读", "已阅读并同意", "同意", "已知悉", "我已知晓", "知晓", "了解",
        "风险确认", "我确认", "勾选", "我自愿", "责任自负", "阅读并同意"
    )
    private val BLOCKED_KEYS = listOf(
        "icp备案", "未备案", "备案信息", "工信部", "未上架", "未经审核", "未通过安全",
        "未经安全", "安全审核", "应用来源不明", "风险应用提醒", "存在风险", "检测到风险",
        "禁止安装", "开发者验证", "身份未经核实", "无法追溯", "未经荣耀安全审核"
    )
    private val POPUP_HINT_KEYS = listOf(
        "提示", "提醒", "确认", "风险", "注意", "声明", "免责", "备案", "了解详情"
    )
    private val CLOSE_GROUPS = listOf(
        listOf("知道了", "我知道了", "我知道", "关闭", "关闭弹窗", "暂不开启", "下次再说", "跳过"),
        listOf("×", "x", "✕", "✖", "close")
    )
    private val BUNDLE_KEYS = listOf("捆绑", "应用名称", "疑似捆绑", "输入应用名称")
    private val RISKY_GROUPS = listOf(
        listOf("仍要安装", "我仍要安装", "仍然安装", "无视风险", "坚持安装", "继续安装", "风险自负")
    )
    private val POSITIVE_GROUPS = listOf(
        listOf("继续安装"),
        listOf("安装", "install"),
        listOf("继续", "下一步", "continue", "next"),
        listOf("确定", "允许", "同意", "开启")
    )
    private val RECO_KEYS = listOf(
        "也安装了", "还安装了", "也在安装", "推荐", "猜你", "猜您", "喜欢", "大家都在",
        "更多应用", "热门", "精品", "广告", "Sponsored", "已安装的应用", "安装过的应用", "查找相似"
    )
    private val DANGER_KEYS = listOf(
        "取消", "拒绝", "以后再说", "暂不", "禁止", "稍后", "退出", "卸载",
        "cancel", "deny", "later", "dismiss"
    )
}
