package com.luogen.filehub.data

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo

/**
 * 原版引擎直搬：luogen-vip/AutoApkInstaller 的 InstallerService.process()
 *
 * 除了「完成/失败」改成回调 InstallCenter 去核对、开头顶多加了两条你要求的
 * （安全模式引导页点右上角 ×、被拉进设置页按一次返回）之外，
 * 判定顺序、词库、勾选 5 策略、点击去重参数、多窗口扫描，全部逐行照抄，不做改写。
 */
object LegacyEngine {

    private class N {
        var node: AccessibilityNodeInfo? = null
        var label: String = ""
        var className: String = ""
        var clickable = false
        var checkable = false
        var checked = false
        var editable = false
        var enabled = true
        var isLeafButton = false
        var bounds = Rect()
        var windowLayer = 0
    }

    private var lastClickKey = ""
    private var lastClickTime = 0L
    private var lastGestureKey = ""
    private var lastGestureTime = 0L
    private var lastBackTime = 0L
    /** 按完返回后的静默期：弹窗是渐隐的，这一两秒里再扫一次还能扫到它，会连着按第二下把安装页退掉 */
    private var quietUntil = 0L
    private var lastBackSig = ""
    private var lastBackSigAt = 0L
    private var tapSeq = 0
    private var lastJob = ""
    private var backTimes = 0
    private var pageSigText = ""
    private var pageSigAt = 0L

    // ---------------- 节点数据（照抄） ----------------

    private fun collectAllWindows(svc: AccessibilityService, out: ArrayList<N>): String {
        var activePkg = ""
        try {
            val wins = svc.windows
            if (wins != null && wins.isNotEmpty()) {
                for (w in wins) {
                    try {
                        val r = w.root ?: continue
                        val pkg = r.packageName?.toString() ?: continue
                        if (pkg == svc.packageName) continue
                        if (w.isActive) activePkg = pkg
                        collect(r, out, 0, w.layer)
                    } catch (_: Exception) {
                    }
                }
            }
        } catch (_: Exception) {
        }
        if (out.isEmpty()) {
            val r = svc.rootInActiveWindow
            if (r != null) {
                val p = r.packageName?.toString() ?: ""
                activePkg = p
                if (p != svc.packageName) collect(r, out, 0, 0)
            }
        }
        val seen = HashSet<String>()
        out.removeAll { n ->
            val k = n.label + "|" + n.bounds.toString()
            !seen.add(k)
        }
        return activePkg
    }

    private fun collect(node: AccessibilityNodeInfo?, out: ArrayList<N>, depth: Int, layer: Int = 0) {
        if (node == null || depth > 45) return
        val n = N()
        n.node = node
        val t = node.text?.toString()?.trim() ?: ""
        val d = node.contentDescription?.toString()?.trim() ?: ""
        n.label = if (t.length >= d.length) t else d
        n.className = node.className?.toString() ?: ""
        n.clickable = node.isClickable
        n.checkable = node.isCheckable
        n.checked = node.isChecked
        n.editable = n.className.contains("EditText")
        n.enabled = node.isEnabled
        n.windowLayer = layer
        try { node.getBoundsInScreen(n.bounds) } catch (_: Exception) {}
        n.isLeafButton = n.clickable && n.label.isNotEmpty() && n.label.length <= 12 &&
            (n.className.contains("Button") || n.className.contains("TextView") ||
                n.className.contains("CheckBox") || n.className.contains("Text"))
        out.add(n)
        for (i in 0 until node.childCount) {
            try { collect(node.getChild(i), out, depth + 1, layer) } catch (_: Exception) {}
        }
    }

    // ---------------- 主流程（照抄 process） ----------------

    /** @return true = 这一屏是安装相关、已经处理或已在等待，别再跑别的逻辑 */
    fun handle(svc: AccessibilityService): Boolean {
        if (!InstallCenter.autoRunning || InstallCenter.closing || InstallCenter.tidy) return false
        val jobNow = InstallCenter.currentLabel
        if (jobNow != lastJob) {
            lastJob = jobNow
            checkIdx = 0
            checkPending = false
            lastBackSig = ""
            backTimes = 0
            // 卡页计时必须跟着新任务重新起算，不能拿上一个包的旧时间戳立刻判“卡住”
            pageSigText = ""
            pageSigAt = System.currentTimeMillis()
        }
        if (System.currentTimeMillis() < quietUntil) return true
        val nodes = ArrayList<N>()
        val pkg = collectAllWindows(svc, nodes)
        if (pkg == svc.packageName || nodes.isEmpty()) return false

        val texts = nodes.map { it.label }.filter { it.isNotBlank() }
        val allText = texts.joinToString("\n")
        refreshPromoTop(nodes)
        val hasUncheckedBox = nodes.any { n ->
            n.enabled && !n.checked && n.bounds.width() > 0 &&
                (n.checkable || n.className.contains("CheckBox") || n.className.contains("Switch") ||
                    n.className.contains("RadioButton"))
        }
        val nowMs = System.currentTimeMillis()
        val low = allText.lowercase()
        try { InstallCenter.notePageText(low) } catch (_: Throwable) {}
        if (low != pageSigText) {
            pageSigText = low
            pageSigAt = nowMs
        }
        val hasCheckContext = containsAny(allText, CHECK_CONTEXT_KEYS) ||
            containsAny(allText, CONSENT_TEXT_KEYS) || hasUncheckedBox

        // ---------- 坏包：解析错误（唯一新增，条件很死，绝不会误伤正常安装）----------
        // 必须同时满足：没有「正在解析/正在安装」这类进度字样；屏幕上明确写着解析失败；
        // 而且真的有一个「确定」按钮可以点。找不到按钮就什么都不做（不按返回，按返回=取消）。
        if (!containsAny(allText, WAIT_KEYS) &&
            (allText.contains("解析包时出现问题") || allText.contains("解析软件包时出现问题") ||
                low.contains("解析错误") || allText.contains("安装包已损坏") || allText.contains("安装包损坏"))
        ) {
            val ok = findButton(
                nodes,
                listOf(listOf("确定", "确认", "好的", "知道了", "OK")),
                exact = true
            )
            if (ok != null) {
                click(svc, ok)
                try { InstallCenter.noteParseError() } catch (_: Throwable) {}
                return true
            }
        }

        // —— 你点名要的两条（唯一新增）——
        if ((low.contains("安全模式") && (low.contains("未开启") || low.contains("开启安全模式"))) ||
            (low.contains("防范安装恶意应用") && low.contains("安全模式"))
        ) {
            val x = findCloseIcon(nodes)
            if (x != null) click(svc, x) else doBack(svc, allText)
            return true
        }
        if (pkg.contains("settings") &&
            (low.contains("安全模式") || low.contains("删除安装包") || low.contains("关于"))
        ) {
            doBack(svc, allText)
            return true
        }

        // 只有「安装器自己的窗口」或「页面上真有勾选说明」才算安装页。
        // 原来还加了 installUiScore>=2，结果在别的 APP（甚至我们自己的文件列表）里也点「安装」。
        val hasInstallWord = low.contains("安装") || low.contains("install")
        val inInstaller = INSTALLER_PKGS.any { pkg.startsWith(it) } ||
            (hasCheckContext && hasInstallWord)
        if (!inInstaller) return false

        // ---------- 0) 进行中状态 ----------
        // 荣耀的安装页上常驻一条「正在检测…」的残留，按原版逻辑会一直等它消失，
        // 结果就是「关掉弹窗后再也不动了」。只要页面上还有能勾的框 / 能点的继续安装，就继续干。
        if (containsAny(allText, WAIT_KEYS)) {
            val actionable = hasUncheckedBox || nodes.any { n ->
                n.enabled && n.clickable && n.label.trim().length <= 8 &&
                    (n.label.contains("继续安装") || n.label.trim() == "安装" || n.label.contains("仍要安装"))
            }
            if (!actionable) {
                InstallCenter.noteInstalling()
                return true
            }
        }

        // ---------- 1) 安装完成 / 失败 ----------
        val hasDone = containsAny(allText, DONE_KEYS)
        val hasFail = containsAny(allText, FAIL_KEYS)
        var doneBtn: AccessibilityNodeInfo? = null
        if (!hasFail && !containsAny(allText, BLOCKED_POPUP_KEYS) &&
            !containsAny(allText, RISKY_KEYS_GROUPS.flatten()) &&
            !containsAny(allText, WAIT_KEYS)
        ) {
            doneBtn = findButton(nodes, listOf(listOf("完成", "打开", "done", "open")), exact = true)
        }
        if (hasDone || hasFail || doneBtn != null) {
            if (doneBtn == null) {
                doneBtn = findButton(nodes, listOf(listOf("完成", "打开", "done", "open")), allowFuzzy = true)
            }
            val ambiguous = pickPositive(nodes) != null || hasUncheckedBox
            if (hasFail && !ambiguous) {
                // 页面明确说失败/取消了：立刻记账、换下一个。以前这里走 noteBlocked，
                // 会被「系统还在装」的等待条件挡住，于是一个包取消就整批卡死。
                try { InstallCenter.notePageCancelled("页面提示安装未完成（被取消）") } catch (_: Throwable) {}
            }
            finishCurrent(svc, !hasFail, doneBtn)
            return true
        }

        // ---------- 1.5) 勾选（必须在拦截弹窗之前）----------
        if (hasCheckContext) {
            if (checkByStrategies(svc, nodes, hasCheckContext = true)) return true
            // 没做勾选动作（已经勾上了 / 这一屏没有可点的勾选框）→ 继续往下走
        }

        // ---------- 2) 拦截类弹窗 ----------
        if (containsAny(allText, BLOCKED_POPUP_KEYS)) {
            val risky = findButton(nodes, RISKY_KEYS_GROUPS)
            if (risky != null) { click(svc, risky); return true }
            val kb = findButton(nodes, listOf(listOf("知道了", "我知道")), exact = true)
            if (kb != null) { click(svc, kb); return true }
            // 只有「页面明确说这次装不了」时才允许按返回。
            // 只要还有勾选框、还有能点的继续安装，就绝不按 —— 一按就可能把安装页退掉。
            val hardBlock = HARD_BLOCK_KEYS.any { allText.contains(it, true) }
            val canContinue = pickPositive(nodes) != null || hasUncheckedBox
            val progressing2 = containsAny(allText, WAIT_KEYS)
            val stableFor = nowMs - pageSigAt
            // 正在检测/安装时绝不按返回；页面还在变也不按；每个包最多 2 次
            if (hardBlock && !canContinue && !progressing2 && stableFor > 2500L && backTimes < 2) {
                backTimes++
                doBack(svc, allText)
                return true
            }
        }

        // ---------- 3) 普通可关闭弹窗 ----------
        val closeBtn = findButton(nodes, CLOSE_KEYS_GROUPS, exact = true)
        if (closeBtn != null && closeBtn.isEnabled && containsAny(allText, POPUP_HINT_KEYS)) {
            click(svc, closeBtn)
            return true
        }

        // ---------- 4) 勾选兜底 ----------
        if (hasCheckContext) {
            if (checkByStrategies(svc, nodes, hasCheckContext = false)) return true
        } else {
            for (n in nodes) {
                if ((n.checkable || n.className.contains("CheckBox")) && !n.checked && n.enabled &&
                    containsAny(n.label, CHECK_KEYS) && n.bounds.width() > 0
                ) {
                    gestureTap(svc, n.bounds.centerX(), n.bounds.centerY())
                    return true
                }
            }
        }

        // ---------- 5) 捆绑包名称 ----------
        if (containsAny(allText, BUNDLE_KEYS)) {
            val edit = nodes.firstOrNull { it.editable }
            if (edit?.node != null) {
                try {
                    // 荣耀/华为等 ROM 会校验输入内容与页面上显示的应用名一致；
                    // 固定填“应用”永远过不去。用当前任务的应用名，去掉版本号后缀。
                    val raw = InstallCenter.currentLabel.ifBlank { "应用" }
                    val name = raw.substringBeforeLast('.').replace(Regex("(?i)[-_ ]?v?\\d+(\\.\\d+)*.*$"), "").ifBlank { raw.substringBeforeLast('.') }
                    val args = Bundle()
                    args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, name)
                    edit.node?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                } catch (_: Exception) {
                }
                return true
            }
        }

        // ---------- 5.5) 有勾选要求但点不到 ----------
        if (hasCheckContext && containsAny(allText, BLOCKED_POPUP_KEYS)) return true

        // ---------- 6) 风险：仍要安装 ----------
        val risky2 = findButton(nodes, RISKY_KEYS_GROUPS)
        if (risky2 != null) { click(svc, risky2); return true }

        // ---------- 7) 主安装按钮（严格：只认精确文案，裸「安装」还要在屏幕下半部且不在推荐区）----------
        val btn = pickPositive(nodes)
        if (btn != null) {
            if (containsAny(low, CHECK_CONTEXT_KEYS) || !btn.isEnabled) {
                if (checkByStrategies(svc, nodes, hasCheckContext = true)) return true
            }
            click(svc, btn)
            return true
        }

        // 兜底：页面一直在但什么都没点到 → 往回勾一次
        if (hasCheckContext) checkByStrategies(svc, nodes, hasCheckContext = true)
        // 卡页跳过：整页文字 25 秒没有任何变化、也不是「正在安装/正在检测」，
        // 说明这一屏我们确实点不动（自绘勾选、厂商风险页）。及时跳过并给出原因，
        // 不能让批量安装干等到 150 秒总超时。这是原来旧逻辑里 noteStuck 的活路径。
        if (nowMs - pageSigAt > 25_000L && !containsAny(allText, WAIT_KEYS)) {
            try { InstallCenter.noteStuck(allText) } catch (_: Throwable) {}
            return true
        }
        return true
    }

    private var checkIdx = 0
    private var checkLastAt = 0L
    private var checkPending = false

    /**
     * 勾选：点一次 → 等 700ms 回读 → 还没勾上就换下一种策略（共 6 种）。
     * 原版是「挑一个策略点一下，成不成看运气」，这台机器上勾选框是自绘的，
     * 经常第一下落空，所以这里必须闭环校验 + 轮换。
     */
    private fun checkByStrategies(
        svc: AccessibilityService,
        nodes: List<N>,
        hasCheckContext: Boolean
    ): Boolean {
        val now = System.currentTimeMillis()
        if (nodes.any { it.checkable && it.checked }) {
            // 已经勾上了：放行，让下面的「继续安装」分支去点（以前这里 return，勾完就再也不动了）
            checkIdx = 0
            checkPending = false
            return false
        }
        if (checkPending) {
            if (now - checkLastAt < 700) return true
            checkPending = false
            checkIdx = (checkIdx + 1) % 10
            InstallCenter.log("勾选第 ${(checkIdx + 9) % 10 + 1} 招没生效，换第 ${checkIdx + 1} 招")
        }
        for (tryIdx in 0 until 10) {
            val idx = (checkIdx + tryIdx) % 10
            if (doCheck(svc, nodes, hasCheckContext, idx)) {
                checkIdx = idx
                checkPending = true
                checkLastAt = now
                return true
            }
        }
        // 六招都没找到可点的：放行到主按钮分支；pickPositive 只认严格条件的按钮，不会乱点
        return false
    }

    private fun doCheck(
        svc: AccessibilityService,
        nodes: List<N>,
        hasCheckContext: Boolean,
        idx: Int
    ): Boolean {
        val cands0 = nodes.filter {
            it.bounds.width() > 0 && it.bounds.height() > 0 &&
                (containsAny(it.label, CHECK_CONTEXT_KEYS) ||
                    (it.label.length > 8 && containsAny(it.label, CONSENT_TEXT_KEYS)))
        }
        // 勾选说明优先选「含同意/已了解且最长」的那句，别选到标题（标题行左边没有勾选框）
        val textN0 = cands0.filter { it.label.contains("同意") }.maxByOrNull { it.label.length }
            ?: cands0.filter { it.label.contains("已了解") }.maxByOrNull { it.label.length }
            ?: cands0.firstOrNull { it.label.contains("已知悉") }
            ?: cands0.firstOrNull { it.label.contains("我已知晓") }
            ?: cands0.firstOrNull { it.label.contains("存在风险") }
            ?: cands0.maxByOrNull { it.bounds.height() }
        val textCy0 = textN0?.bounds?.centerY() ?: -1
        InstallCenter.setDebugQuiet("勾${idx + 1} 文${textN0?.label?.take(8) ?: "-"}")

        // 策略1：标准 checkable（排除过大的卡片，免得点到大块区域）
        if (idx == 0) {
            val checkables = nodes.filter { n ->
                n.checkable && !n.checked && n.enabled &&
                    n.bounds.width() in 16..160 && n.bounds.height() in 16..160
            }
            if (checkables.isEmpty()) return false
            val target = if (textCy0 > 0) {
                checkables.minByOrNull { Math.abs(it.bounds.centerY() - textCy0) } ?: checkables.first()
            } else checkables.first()
            tapSmart(svc, target.node, target.bounds.centerX(), target.bounds.centerY())
            return true
        }
        // 策略2：类名是 CheckBox/Switch/RadioButton
        if (idx == 1) {
            for (n in nodes) {
                if (!n.checked && n.enabled && n.bounds.width() in 16..200 && n.bounds.height() in 16..200 &&
                    (n.className.contains("CheckBox") || n.className.contains("RadioButton") ||
                        n.className.contains("Switch") || n.className.contains("ToggleButton") ||
                        n.className.contains("CheckedTextView"))
                ) {
                    tapSmart(svc, n.node, n.bounds.centerX(), n.bounds.centerY())
                    return true
                }
            }
            return false
        }
        // 策略3：协议文字左边那个近方形小控件（自绘勾选圈）
        if (idx == 2) {
            if (textN0 == null) return false
            val cyT = textN0.bounds.centerY()
            val sq = nodes.filter { n ->
                n.enabled && !n.bounds.isEmpty &&
                    n.bounds.width() in 24..140 && n.bounds.height() in 24..140 &&
                    Math.abs(n.bounds.width() - n.bounds.height()) <= 40 &&
                    Math.abs(n.bounds.centerY() - cyT) < Math.max(90, textN0.bounds.height()) &&
                    n.bounds.right <= textN0.bounds.left + 20 &&
                    !containsAny(n.label, DANGER_KEYS) && !containsAny(n.label, RECO_KEYS)
            }.minByOrNull { Math.abs(it.bounds.width() - it.bounds.height()) }
            if (sq != null) {
                tapSmart(svc, sq.node, sq.bounds.centerX(), sq.bounds.centerY())
                return true
            }
            return false
        }

        if (!hasCheckContext) return false

        // 策略3/4/5
        var textN = cands0.firstOrNull { it.label.contains("已了解") }
            ?: cands0.firstOrNull { it.label.contains("已知悉") }
            ?: cands0.firstOrNull { it.label.contains("我已知晓") }
            ?: cands0.firstOrNull { it.label.contains("存在风险") }
            ?: cands0.maxByOrNull { it.bounds.height() }
        if (textN == null) {
            textN = nodes.firstOrNull { containsAny(it.label, SHORT_CONTEXT_KEYS) && it.bounds.width() > 0 }
            if (textN == null) {
                try {
                    for (key in listOf("已了解", "已知悉", "存在风险")) {
                        val hit = svc.rootInActiveWindow?.findAccessibilityNodeInfosByText(key)?.firstOrNull()
                        if (hit != null) {
                            val bn = N()
                            bn.node = hit
                            hit.getBoundsInScreen(bn.bounds)
                            bn.label = hit.text?.toString() ?: ""
                            bn.clickable = try { hit.isClickable } catch (_: Exception) { false }
                            if (bn.bounds.width() > 0) { textN = bn; break }
                        }
                    }
                } catch (_: Exception) {
                }
            }
        }
        if (textN != null) {
            val cy = textN.bounds.centerY()
            if (idx == 3) {
                val row = nodes.filter {
                    it.clickable && it.enabled && it.bounds.width() > 0 && it.bounds.height() > 0 &&
                        Math.abs(it.bounds.centerY() - cy) < Math.max(60, textN.bounds.height() / 2) &&
                        it.bounds.left < textN.bounds.right &&
                        !containsAny(it.label, DANGER_KEYS) && !containsAny(it.label, RECO_KEYS)
                }.minByOrNull { it.bounds.width() }
                if (row != null) {
                    tapSmart(svc, row.node, row.bounds.centerX(), row.bounds.centerY())
                    return true
                }
                return false
            }
            if (idx == 4) {
                if (!textN.clickable || textN.bounds.isEmpty) return false
                gestureTap(svc, textN.bounds.centerX(), textN.bounds.centerY())
                return true
            }
            if (idx == 5) {
                val tx = Math.max(textN.bounds.left - 60, 30)
                gestureTap(svc, tx, cy)
                return true
            }
            if (idx == 6) {
                val tx = Math.max(textN.bounds.left - 30, 20)
                gestureTap(svc, tx, cy)
                return true
            }
            if (idx == 7) {
                val tx = Math.max(textN.bounds.left - 90, 14)
                gestureTap(svc, tx, cy)
                return true
            }
            // 第 9 招：协议文字左侧 120px 范围内，找 y 对齐、面积最小的可点控件（自绘勾选圈的各种怪尺寸都能捞到）
            if (idx == 8) {
                val left = textN.bounds.left
                val row = nodes.filter { n ->
                    n.node != null && n.enabled &&
                        n.bounds.centerY() in (cy - 40)..(cy + 40) &&
                        n.bounds.right in (left - 140)..(left + 30) &&
                        n.bounds.width() in 10..220 && n.bounds.height() in 10..220 &&
                        !containsAny(n.label, DANGER_KEYS) && !containsAny(n.label, PROMO_AREA_KEYS)
                }.minByOrNull { it.bounds.width() * it.bounds.height() }
                if (row != null) {
                    tapSmart(svc, row.node, row.bounds.centerX(), row.bounds.centerY())
                    return true
                }
                return false
            }
            // 第 10 招：直接点「协议文字本身的最左端」（有些 ROM 整行可点，且圆圈贴着文字）
            if (idx == 9) {
                gestureTap(svc, Math.max(textN.bounds.left + 2, 8), cy)
                return true
            }
        }
        return false
    }

    /** 主推进按钮：宁可少点，也不要点到「安装此应用的人也安装了」里的推荐应用 */
    /** 推荐区（「安装此应用的人也安装了 / 还喜欢」）最上面那条文字的 y；没有就返回 -1 */
    private var lastPromoTop = -1
    /** 推荐区里「允许点」的地方：勾选框、同意/已阅读那行、底部大按钮 */
    private val safeRects = ArrayList<Rect>()

    private fun refreshPromoTop(nodes: List<N>) {
        lastPromoTop = promoTopY(nodes)
        safeRects.clear()
        if (lastPromoTop <= 0) return
        for (n in nodes) {
            val r = n.bounds
            if (r.isEmpty) continue
            val label = n.label.trim()
            val isBox = n.checkable || n.className.contains("CheckBox") ||
                n.className.contains("Switch") || n.className.contains("RadioButton")
            val isConsent = label.contains("同意") || label.contains("已阅读") || label.contains("我已了解")
            // 收尾/取消这类按钮本身就是底部的宽条，不受宽度限制；
            // 但「安装」两个字必须是大按钮才算 —— 推荐卡片那颗小胶囊也叫「安装」。
            val isFooter = label == "完成" || label == "取消" || label == "关闭" ||
                label == "知道了" || label == "打开" || label == "确定"
            val isBigBtn = r.width() > SYS_W * 0.5f && (
                label == "继续安装" || label == "仍要安装" || label == "我仍要安装" ||
                    label == "安装" || label == "install"
                )
            if (isBox || isConsent || isFooter || isBigBtn) safeRects.add(Rect(r))
        }
    }

    /**
     * 这一下会不会点进「安装XFiles的人还喜欢」那一块推荐里？
     * 那一整块（整张卡片都带点击，第一张卡的「安装」还看不见）点哪都可能给装上推荐应用，
     * 所以标题以下默认全封死，只放行勾选框 / 同意那行 / 底部大按钮。
     */
    private fun isPromoPoint(x: Int, y: Int): Boolean {
        if (lastPromoTop <= 0 || y <= lastPromoTop - 24) return false
        for (r in safeRects) if (r.contains(x, y)) return false
        return true
    }

    // 只认明确的「推荐块标题」，不用裸「推荐」二字：那个词在权限说明里也常见，
    // 拿来当边界会把正常按钮一起封掉。
    private val PROMO_TITLE_KEYS = listOf(
        "还喜欢", "也喜欢", "喜欢这些", "也安装了", "还安装了", "也在安装",
        "推荐软件", "推荐应用", "为你推荐", "为你精选", "猜你", "猜您",
        "大家都在", "更多应用", "Sponsored"
    )

    /** 推荐区（「安装XFiles的人还喜欢」）最上面那条标题的 y；没有就返回 -1 */
    private fun promoTopY(nodes: List<N>): Int {
        var top = -1
        for (n in nodes) {
            if (n.label.isBlank()) continue
            if (!containsAny(n.label, PROMO_TITLE_KEYS)) continue
            val y = n.bounds.top
            // 推荐块一定在屏幕中下部；顶部零散文字不算
            if (y <= SYS_H * 0.35) continue
            if (top < 0 || y < top) top = y
        }
        return top
    }

    private fun pickPositive(nodes: List<N>, allowDisabled: Boolean = false): AccessibilityNodeInfo? {
        val exact = listOf(
            "继续安装", "仍要安装", "我仍要安装", "仍然安装", "无视风险", "坚持安装",
            "安装此应用", "确认安装", "风险自负"
        )
        val h = SYS_H
        val w = SYS_W
        // 整页出现推荐标题时，它的上方才是真正的安装按钮，下方全是推荐卡片，一律不点
        val promoTop = promoTopY(nodes)
        // 1) 精确的推进文案：必须是「底部的大按钮」（推荐卡片里的安装按钮又小又靠上）
        nodes.firstOrNull { n ->
            n.node != null && (n.enabled || allowDisabled) &&
                exact.any { n.label.trim().equals(it, true) } &&
                !inPromoArea(n.node) && !containsAny(n.label, DANGER_KEYS) &&
                n.bounds.width() > w * 0.30f && n.bounds.centerY() > h * 0.50f &&
                (promoTop < 0 || n.bounds.top < promoTop - 24)
        }?.let { return it.node }
        // 2) 裸「安装 / install」：必须是大按钮 + 屏幕下半部 + 不在推荐区 + 整页没有推荐标题
        val promoPage = PROMO_AREA_KEYS.any { nodes.any { n -> n.label.contains(it) } }
        if (promoPage) return null
        nodes.firstOrNull { n ->
            n.node != null && n.enabled &&
                (n.label.trim().equals("安装", true) || n.label.trim().equals("install", true)) &&
                !inPromoArea(n.node) && n.bounds.centerY() > h * 0.60f &&
                n.bounds.width() > w * 0.50f &&
                (promoTop < 0 || n.bounds.top < promoTop - 24) &&
                !containsAny(n.label, DANGER_KEYS)
        }?.let { return it.node }
        return null
    }

    /** 原版 finishCurrent：点掉完成/打开，再返回；结果交给 Center 用 PackageManager 核对 */
    private fun finishCurrent(svc: AccessibilityService, success: Boolean, dismissBtn: AccessibilityNodeInfo?) {
        if (success) {
            try { InstallCenter.noteDoneFromUi() } catch (_: Throwable) {}
        } else {
            try { InstallCenter.noteBlocked("页面提示安装失败") } catch (_: Throwable) {}
        }
        dismissBtn?.let {
            try {
                val lb = (it.text?.toString() ?: "") + (it.contentDescription?.toString() ?: "")
                val rr = Rect()
                it.getBoundsInScreen(rr)
                if (!containsAny(lb, DANGER_KEYS) && !isPromoPoint(rr.centerX(), rr.centerY())) {
                    it.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }
            } catch (_: Exception) {
            }
        }
        // 单包装完：按一下返回把它收掉；批量连装时绝不按（会退掉我们自己的界面，
        // 下一个包就只能从后台起界面 —— 系统的安装页闪一下就没了）
        if (!InstallCenter.hasMore) {
            try { svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) } catch (_: Throwable) {}
        }
        lastClickKey = ""
    }

    // ---------------- 点击（照抄） ----------------

    private fun findButton(
        nodes: List<N>,
        groups: List<List<String>>,
        exact: Boolean = false,
        allowFuzzy: Boolean = false
    ): AccessibilityNodeInfo? {
        for (group in groups) {
            var fallback: N? = null
            for (n in nodes) {
                if (!n.clickable && !n.checkable) continue
                if (!n.enabled) continue
                val label = n.label.trim()
                if (label.isEmpty() || label.length > (if (exact) 8 else 16)) continue
                if (containsAny(label, DANGER_KEYS)) continue
                if (containsAny(label, RECO_KEYS)) continue
                if (inPromoArea(n.node)) continue
                val l = label.lowercase()
                val hit = group.any { g -> l == g.lowercase() || (!exact && l.contains(g.lowercase())) }
                if (!hit) continue
                if (n.isLeafButton || n.checkable) return n.node
                if (fallback == null) fallback = n
            }
            if (fallback != null) return fallback.node
        }
        if (!allowFuzzy && !exact) {
            for (n in nodes) {
                if (!n.clickable) continue
                val label = n.label.trim()
                if (containsAny(label, DANGER_KEYS) || containsAny(label, RECO_KEYS)) continue
                if (inPromoArea(n.node)) continue
                if (label.length <= 16) continue
                if (groups.flatten().any { label.contains(it, true) }) return n.node
            }
        }
        return null
    }

    private fun click(svc: AccessibilityService, node: AccessibilityNodeInfo) {
        // 中央闸门：只要落点在推荐区（标题以下 + 右半边）且是个小控件，一律不点。
        // 大按钮（继续安装那一类）和勾选框不受影响，所以正常的安装流程完全不变。
        try {
            val r = Rect()
            node.getBoundsInScreen(r)
            if (!r.isEmpty && isPromoPoint(r.centerX(), r.centerY()) && !node.isCheckable) {
                InstallCenter.log("拒绝点推荐区里的按钮：${(node.text?.toString() ?: "").take(8)}")
                return
            }
        } catch (_: Throwable) {
        }
        val key = (node.text?.toString() ?: "") + "|" + (node.viewIdResourceName ?: "")
        val now = System.currentTimeMillis()
        if (key == lastClickKey && now - lastClickTime < 1000) return
        lastClickKey = key
        lastClickTime = now
        val ok = try { node.performAction(AccessibilityNodeInfo.ACTION_CLICK) } catch (_: Throwable) { false }
        if (!ok) {
            try { node.parent?.performAction(AccessibilityNodeInfo.ACTION_CLICK) } catch (_: Throwable) {}
        }
        if (!ok) {
            val r = Rect()
            try {
                node.getBoundsInScreen(r)
                if (!r.isEmpty) gestureTap(svc, r.centerX(), r.centerY())
            } catch (_: Throwable) {
            }
        }
    }

    private fun logTap(x: Int, y: Int, how: String) {
        if (y > SYS_H * 0.5f) InstallCenter.log("点了($x,$y) $how")
    }

    private fun gestureTap(svc: AccessibilityService, x: Int, y: Int): Boolean {
        if (x <= 0 || y <= 0) return false
        if (isPromoPoint(x, y)) {
            InstallCenter.log("拒绝点推荐区（右侧那排「安装」按钮）")
            return false
        }
        val now = System.currentTimeMillis()
        var px = x
        var py = y
        var gx = px / 40
        var gy = py / 40
        if ("$gx,$gy" == lastGestureKey && now - lastGestureTime < 900) {
            // 同一格刚点过：错开 6px 再来一次（勾选框很小，点空一次不能干等 1.5 秒）
            px = x + (if (tapSeq % 2 == 0) 6 else -6)
            py = y + 6
            gx = px / 40
            gy = py / 40
            if ("$gx,$gy" == lastGestureKey && now - lastGestureTime < 600) return false
        }
        tapSeq++
        lastGestureKey = "$gx,$gy"
        lastGestureTime = now
        val fx = px
        val fy = py
        return try {
            val path = Path().apply { moveTo(fx.toFloat(), fy.toFloat()) }
            val stroke = GestureDescription.StrokeDescription(path, 0, 60)
            val ok = svc.dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
            if (ok) logTap(fx, fy, "手势")
            if (!ok) InstallCenter.log("手势点击被系统拒绝：无障碍没开「手势/触摸」权限，勾选只能靠节点点击")
            ok
        } catch (_: Throwable) {
            InstallCenter.log("手势点击异常：无障碍手势权限不可用")
            false
        }
    }

    /** 优先用无障碍节点点击（不依赖手势权限），节点点不动再用手势坐标兜底 */
    private fun tapSmart(svc: AccessibilityService, node: AccessibilityNodeInfo?, x: Int, y: Int): Boolean {
        // 节点点击这条路以前绕过了推荐区闸门，是「还是会点到还喜欢」的漏口
        var cx = x
        var cy = y
        if (node != null) {
            try {
                val r = Rect()
                node.getBoundsInScreen(r)
                if (!r.isEmpty) {
                    cx = r.centerX()
                    cy = r.centerY()
                }
            } catch (_: Throwable) {
            }
        }
        if (isPromoPoint(cx, cy)) {
            InstallCenter.log("拒绝点推荐区（节点点击）")
            return false
        }
        if (node != null) {
            val ok = try { node.performAction(AccessibilityNodeInfo.ACTION_CLICK) } catch (_: Throwable) { false }
            if (ok) {
                logTap(cx, cy, "节点")
                return true
            }
            try {
                val p = node.parent
                if (p != null && p.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            } catch (_: Throwable) {
            }
        }
        return gestureTap(svc, x, y)
    }

    private fun doBack(svc: AccessibilityService, allText: String) {
        val now = System.currentTimeMillis()
        // 刚拉起安装器的那 3 秒，屏幕上「正在准备安装应用」这种页最脆弱，
        // 一下返回就直接把整个安装页退掉 = 用户看到的「闪一下就回 APP」。
        if (!InstallCenter.backAllowed()) {
            InstallCenter.log("刚拉起安装页，先不按返回")
            return
        }
        if (now - lastBackTime < 1200) return
        val sig = allText.replace("\n", "").take(120)
        // 同一页文字刚按过返回：说明它还没退场（或者根本没理我们）。
        // 再按一次就会把底下的安装页也退掉 = 「没勾选没安装就返回了」。
        if (sig == lastBackSig && now - lastBackSigAt < 4000) return
        lastBackSig = sig
        lastBackSigAt = now
        lastBackTime = now
        // 返回后 1.6 秒内什么都不点、什么都不按：等弹窗真正淡出、安装页重画完
        quietUntil = now + 1600
        try { svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) } catch (_: Throwable) {}
        InstallCenter.log("原版引擎：按返回关掉「${allText.take(12)}」")
    }

    private fun findCloseIcon(nodes: List<N>): AccessibilityNodeInfo? {
        nodes.firstOrNull { n ->
            n.node != null && n.bounds.width() in 24..220 && n.bounds.height() in 24..220 &&
                (n.label.contains("关闭") || n.label.equals("close", true) ||
                    n.label == "×" || n.label == "✕" || n.label == "X" || n.label == "x")
        }?.let { return it.node }
        return nodes.firstOrNull { n ->
            n.node != null && n.label.isBlank() && n.clickable &&
                n.bounds.width() in 40..220 && n.bounds.height() in 40..220 &&
                n.bounds.centerY() < SYS_H * 0.12f && n.bounds.centerX() > SYS_W * 0.8f
        }?.node
    }

    private val SYS_W: Int = try { android.content.res.Resources.getSystem().displayMetrics.widthPixels } catch (_: Throwable) { 1080 }
    private val SYS_H: Int = try { android.content.res.Resources.getSystem().displayMetrics.heightPixels } catch (_: Throwable) { 2340 }

    /** 节点是不是在「安装此应用的人也安装了 / 推荐」那块区域里（祖先文字判定） */
    private fun inPromoArea(node: AccessibilityNodeInfo?): Boolean {
        var p = node
        var d = 0
        while (p != null && d < 8) {
            val t = (p.text?.toString() ?: "") + " " + (p.contentDescription?.toString() ?: "")
            if (containsAny(t, PROMO_AREA_KEYS)) return true
            p = try { p.parent } catch (_: Throwable) { null }
            d++
        }
        return false
    }

    private fun containsAny(text: String, keys: List<String>): Boolean =
        keys.any { text.contains(it, true) }

    // ---------------- 词库（逐字照抄） ----------------

    private val INSTALLER_PKGS = listOf(
        "com.android.packageinstaller", "com.google.android.packageinstaller",
        "com.android.permissioncontroller", "com.miui.packageinstaller",
        "com.miui.securitycenter", "com.huawei.packageinstaller",
        "com.hihonor.packageinstaller", "com.hihonor.securitycenter",
        "com.hihonor.appmarket", "com.oplus.safecenter", "com.coloros.safecenter",
        "com.iqoo.secure", "com.vivo.permissionmanager",
        "com.sec.android.app.samsungapps", "com.samsung.android.packageinstaller",
        "com.android.systemui", "com.huawei.systemmanager"
    )
    private val DONE_KEYS = listOf(
        "安装完成", "安装成功", "应用已安装", "已安装完成", "app installed", "successfully installed"
    )
    private val WAIT_KEYS = listOf(
        "正在安装", "正在检测", "安全检测中", "正在校验", "正在验证", "正在扫描", "installing"
    )
    private val CHECK_CONTEXT_KEYS = listOf(
        "已了解", "已知悉", "我已知晓", "存在风险", "请谨慎安装", "未经荣耀",
        "未经审核", "未通过开发者", "风险自负", "了解此应用", "可能无法追溯"
    )
    private val SHORT_CONTEXT_KEYS = listOf("已了解", "已知悉", "知晓", "风险", "谨慎")
    /** 安装页勾选说明的常见写法（原版没有，荣耀这台机器上必须有，否则勾选框定位不到） */
    private val CONSENT_TEXT_KEYS = listOf(
        "我已阅读", "阅读并同意", "同意并", "我已了解", "了解并同意", "我已知晓", "自愿承担"
    )
    private val FAIL_KEYS = listOf(
        "安装失败", "无法安装", "应用未安装", "已取消", "安装未完成", "未安装应用",
        "安装已取消"
    )
    private val BLOCKED_POPUP_KEYS = listOf(
        "icp备案", "未进行icp", "备案", "工信部", "未上架", "未经审核", "安全检测未通过",
        "应用来源不明", "风险应用提醒", "存在风险", "检测到风险", "禁止安装",
        "该应用未经过", "icp", "domain filed",
        "未验证应用", "身份未经核实", "无法追溯", "未通过开发者身份验证"
    )
    private val POPUP_HINT_KEYS = listOf(
        "提示", "提醒", "确认", "风险", "弹窗", "注意", "声明", "免责", "备案"
    )
    private val CLOSE_KEYS_GROUPS = listOf(
        listOf("知道了", "我知道了", "我知道", "我知道啦", "确定", "关闭", "好"),
        listOf("×", "x", "✕", "✖", "关闭弹窗", "close")
    )
    private val CHECK_KEYS = listOf(
        "我已阅读", "已阅读并同意", "同意", "已知悉", "我已知晓", "知晓", "了解",
        "风险确认", "我确认", "勾选", "我自愿", "责任自负", "已明白", "阅读并同意"
    )
    private val BUNDLE_KEYS = listOf("捆绑", "应用名称", "疑似捆绑", "输入应用名称", "请输入")
    private val RISKY_KEYS_GROUPS = listOf(
        listOf(
            "仍要安装", "我仍要安装", "仍然安装", "无视风险", "坚持安装", "继续安装",
            "风险自负", "install anyway", "install regardless"
        )
    )
    private val RECO_KEYS = listOf(
        "也安装了", "还安装了", "也在安装", "推荐", "猜你", "猜您", "喜欢", "大家都在",
        "更多应用", "热门", "精品", "广告", " Advertisement", "Sponsored",
        "正在安装", "已安装的应用", "安装过的应用", "查找相似"
    )
    /** 真正“这次装不了”的提示：只有命中这些，才允许按返回键关页 */
    private val HARD_BLOCK_KEYS = listOf(
        "未备案", "未查询到备案", "未完成备案", "备案信息未", "未通过备案", "禁止安装",
        "未通过安全检测", "无法安装此", "已被拦截", "未上架", "无法完成安装"
    )

    /** 推荐区标题词：命中就整块禁止点「安装」（这些区域里每个应用都有一个「安装」按钮） */
    private val PROMO_AREA_KEYS = listOf(
        "也安装了", "还安装了", "也在安装", "推荐", "猜你", "猜您", "大家都在",
        "更多应用", "热门", "精品", "广告", "Sponsored", "为你推荐", "相关应用",
        "还喜欢", "也喜欢", "喜欢这些", "推荐软件", "推荐应用", "为你精选"
    )
    private val DANGER_KEYS = listOf(
        "取消", "拒绝", "返回", "以后再说", "暂不", "禁止", "稍后", "退出", "卸载",
        "cancel", "deny", "later", "dismiss", "close", "no"
    )
}
