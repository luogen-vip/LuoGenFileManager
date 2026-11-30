package com.luogen.filehub.data

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * 只干一件事的无障碍服务：批量卸载时，帮你在系统卸载弹窗里点「卸载 / 确定」。
 *
 * 几条硬规矩（都是用户明确要求的）：
 * 1. 只在“我们正在批量卸载、且当前这个包正处于弹窗等待中”时动手，平时完全不碰屏幕；
 * 2. 弹窗出来之后等 600ms 再点，避免弹窗还没出现就点空；
 * 3. 只认安装器（packageinstaller）窗口，绝不点我们自己 App 的对话框；
 * 4. 同一个窗口只点一次，避免连点误触；
 * 5. 只点「卸载 / 确定 / 删除 / OK / 继续」，绝不点「取消 / 保留」。
 */
class UninstallService : AccessibilityService() {

    companion object {
        @Volatile
        var alive = false
    }

    private val main = Handler(Looper.getMainLooper())
    private var pending: Runnable? = null
    private var clickedWindowId = -1
    private var lastClickAt = 0L

    override fun onServiceConnected() {
        alive = true
        super.onServiceConnected()
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        alive = false
        pending?.let { main.removeCallbacks(it) }
        pending = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!UninstallCenter.autoRunning) return
        val expected = UninstallCenter.expectedPackage ?: return
        val root = rootInActiveWindow ?: return
        val pkgName = root.packageName?.toString() ?: return
        if (pkgName == packageName) return
        if (!isInstaller(pkgName)) return
        // 这个窗口已经点过了，等它消失/换下一个
        if (root.windowId == clickedWindowId) return
        pending?.let { main.removeCallbacks(it) }
        val act = Runnable { clickConfirm(expected) }
        pending = act
        // 弹窗动画/内容还没铺好时点是点空的，等它稳定
        main.postDelayed(act, 600)
    }

    private fun isInstaller(p: String): Boolean =
        p.contains("packageinstaller") ||
            p.contains("package.installer") ||
            p.contains("package_installer")

    private fun clickConfirm(expected: String) {
        if (!UninstallCenter.autoRunning) return
        if (UninstallCenter.expectedPackage != expected) return
        val root = rootInActiveWindow ?: return
        val pkgName = root.packageName?.toString() ?: return
        if (pkgName == packageName || !isInstaller(pkgName)) return
        if (root.windowId == clickedWindowId) return
        val target = findConfirm(root) ?: return
        val now = System.currentTimeMillis()
        if (now - lastClickAt < 800) return
        lastClickAt = now
        clickedWindowId = root.windowId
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
    }

    /** 无障碍点击失败时，按坐标补一击（部分 ROM 的弹窗按钮不吃 ACTION_CLICK） */
    private fun tapCenter(node: AccessibilityNodeInfo) {
        try {
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.width() <= 0 || r.height() <= 0) return
            val path = Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }
            val g = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0L, 60L))
                .build()
            dispatchGesture(g, null, null)
        } catch (_: Throwable) {
        }
    }

    private fun findConfirm(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val confirm = listOf("卸载", "确定", "删除", "继续", "OK", "Uninstall")
        val cancel = listOf("取消", "保留", "Cancel", "Keep")
        val exact = ArrayList<AccessibilityNodeInfo>()
        val loose = ArrayList<AccessibilityNodeInfo>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 500) {
            val n = queue.removeFirst()
            visited++
            val t = n.text?.toString()?.trim().orEmpty()
            val d = n.contentDescription?.toString()?.trim().orEmpty()
            val label = if (t.isNotEmpty()) t else d
            if (label.isNotEmpty() && label.length <= 8) {
                val bad = cancel.any { label == it }
                if (!bad) {
                    if (confirm.any { label == it }) exact.add(n)
                    else if (confirm.any { label.contains(it) }) loose.add(n)
                }
            }
            for (i in 0 until n.childCount) {
                try { n.getChild(i)?.let { queue.add(it) } } catch (_: Throwable) {}
            }
        }
        // 先找能直接点的「卸载 / 确定」，其次找文字完全一致的，最后才退到包含匹配
        exact.firstOrNull { it.isClickable }?.let { return it }
        exact.firstOrNull()?.let { return it }
        loose.firstOrNull { it.isClickable }?.let { return it }
        return loose.firstOrNull()
    }
}
