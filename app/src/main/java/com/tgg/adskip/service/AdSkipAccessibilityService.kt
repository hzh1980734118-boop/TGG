package com.tgg.adskip.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.tgg.adskip.data.InstalledApps
import com.tgg.adskip.data.LogStore
import com.tgg.adskip.data.Prefs
import com.tgg.adskip.vision.VisionCoordinator

/**
 * 广告自动跳过服务。
 *
 * 链路：窗口变化事件 → 白/黑名单判定 → 控件树扫描 → 命中"跳过/关闭" → 点击
 * 不做截屏、不做 OCR、不做联网，全部在本机完成。
 */
class AdSkipAccessibilityService : AccessibilityService() {

    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private val lastActionAt = HashMap<String, Long>()
    private val lastRoundAt = HashMap<String, Long>()
    private val lastWindowAt = HashMap<String, Long>()
    private val lastIconAt = HashMap<String, Long>()
    private val labelCache = HashMap<String, String>()
    private var screenW = 1080
    private var screenH = 2340

    /** 点开过"不感兴趣 / 举报广告"面板的位置，进程内不再点（这次启动有效） */
    private val blockedSpots = HashMap<String, MutableList<Pair<Int, Int>>>()
    private var lastClickedPkg: String? = null
    private var lastClickedSpot: Pair<Int, Int>? = null

    companion object {
        /** 打开一个 App 或弹出广告后，按这几个时间点各扫一次，兼顾"按钮延迟出现" */
        private val SCAN_DELAYS = longArrayOf(100, 350, 800, 1500, 2600)
        private const val CONTENT_EVENT_GUARD_MS = 1200L

        /**
         * 只在窗口切换后的这段时间里扫描，之后静默等下一次窗口变化。
         * 播放页、列表页这种长驻界面不会再被反复扫，避免点中"变速""弹幕"这类控件。
         */
        private const val SCAN_WINDOW_MS = 8000L

        /**
         * 允许通过"可点击祖先"点击的最大面积（占屏幕比例）。
         * 超过就认为点的是广告容器或整页布局，改用文本坐标手势——这是打开美团的根因。
         */
        private const val MAX_ANCESTOR_AREA_RATIO = 0.12

        /** 同一个 App 的"图形关闭按钮"两次点击的最小间隔，防止反复乱点同一个图标 */
        private const val ICON_COOLDOWN_MS = 15000L
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Prefs.init(this)
        resources.displayMetrics.let {
            screenW = it.widthPixels
            screenH = it.heightPixels
        }
        Prefs.lastServiceConnectAt = System.currentTimeMillis()
        LogStore.info("system", "无障碍服务", "服务已连接，开始监听窗口变化")

        VisionCoordinator.handler = object : VisionCoordinator.TargetHandler {
            override fun onTarget(pkg: String, rect: Rect, keyword: String, text: String) {
                handler.post { clickVisionTarget(pkg, rect, keyword, text) }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString().orEmpty()
        if (pkg.isEmpty() || pkg == packageName) return
        if (pkg.contains("inputmethod", true) || pkg.contains("keyboard", true)) return
        if (!Prefs.enabled) return
        if (!shouldHandle(pkg)) return

        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                lastWindowAt[pkg] = System.currentTimeMillis()
                scheduleScan(pkg, true)
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> scheduleScan(pkg, false)
            else -> Unit
        }
    }

    override fun onInterrupt() {
        LogStore.info("system", "无障碍服务", "服务被中断")
    }

    private fun shouldHandle(pkg: String): Boolean {
        if (isSystemShell(pkg)) return false
        return runCatching { Prefs.isAppEnabled(pkg) }.getOrDefault(false)
    }

    /**
     * 系统设置、权限弹窗、桌面这类"系统外壳"一律不碰。
     *
     * 这是 v0.4.1 修"无障碍授权界面抽风"的关键：无障碍列表里我们那一行文案是
     * 「TGG 广告管家 · 自动跳过」，含"跳过"，一进设置就被当成广告按钮点了，
     * 用户根本没法定开关（日志里表现为「设置 · 已跳过」连点三次）。
     */
    private fun isSystemShell(pkg: String): Boolean {
        val p = pkg.lowercase()
        if (p.contains("settings") || p.contains("systemui") ||
            p.contains("permissioncontroller") || p.contains("packageinstaller") ||
            p.contains("securitycenter") || p.contains("launcher")
        ) return true
        val label = labelOf(pkg)
        return label == "设置" || label == "系统设置" || label.contains("设置")
    }

    /**
     * 排一轮扫描。窗口切换一定扫；内容变化事件非常频繁，用 1.2s 守卫合并。
     */
    private fun scheduleScan(pkg: String, windowChanged: Boolean) {
        val now = System.currentTimeMillis()
        if (now - (lastActionAt[pkg] ?: 0L) < Prefs.cooldownMs) return
        val lastRound = lastRoundAt[pkg] ?: 0L
        if (!windowChanged && now - lastRound < CONTENT_EVENT_GUARD_MS) return

        lastRoundAt[pkg] = now
        val token = pkg.intern()
        handler.removeCallbacksAndMessages(token)
        for (delay in SCAN_DELAYS) {
            handler.postDelayed(Runnable { scanAndClick(pkg) }, token, delay)
        }
    }

    private fun scanAndClick(pkg: String) {
        if (!Prefs.enabled) return
        val now = System.currentTimeMillis()
        if (now - (lastActionAt[pkg] ?: 0L) < Prefs.cooldownMs) return

        // 服务是在 App 已经打开之后才连上的情况，按"刚进入"处理，否则永远扫不到
        val winAt = lastWindowAt[pkg] ?: now
        val inWindow = now - winAt <= SCAN_WINDOW_MS

        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != pkg) return

        // 1) 窗口切换后的关键期：文字关键词匹配（跳过 / 关闭 / X）
        if (inWindow) {
            val hit = NodeScanner.scan(root, Prefs.keywords, Prefs.regionFilter, screenW, screenH)
            if (hit != null) {
                performHit(pkg, hit)
                return
            }

            // 1.5) 开屏广告只剩数字的"倒计时按钮"（5 / 5s），也算跳过
            if (now - (lastIconAt[pkg] ?: 0L) >= ICON_COOLDOWN_MS) {
                val cd = NodeScanner.findCountdown(root, screenW, screenH)
                if (cd != null) {
                    performHit(pkg, cd)
                    return
                }
            }
        }

        // 2) 整段时间都可用：广告页判定 + 纯图形关闭按钮（信息流广告卡片、插屏广告）
        //    这条路径自带"这一屏必须是广告"的硬门槛，所以窗口外跑也不会乱点
        if (now - (lastIconAt[pkg] ?: 0L) >= ICON_COOLDOWN_MS) {
            val icon = NodeScanner.findIconClose(
                root, screenW, screenH,
                hotSpots = Prefs.hotPositions(pkg),
                blocked = blockedSpots[pkg] ?: emptyList()
            )
            if (icon != null) {
                performIconHit(pkg, icon)
                return
            }
        }

        // 3) 视觉兜底只在关键期触发，避免长时间抓屏耗电
        if (inWindow) VisionCoordinator.onMiss(pkg, screenW, screenH)
    }

    /** 图形关闭按钮：不念文字，直接点图标本身 */
    private fun performIconHit(pkg: String, hit: NodeScanner.IconHit) {
        val label = labelOf(pkg)
        var ok = hit.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        var mode = "图标节点点击"
        if (!ok) {
            mode = "图标手势点击"
            ok = gestureTap(hit.bounds)
        }
        if (ok) {
            val t = System.currentTimeMillis()
            lastActionAt[pkg] = t
            lastIconAt[pkg] = t
            handler.removeCallbacksAndMessages(pkg.intern())
            Prefs.bumpClickCount()
            rememberPosition(pkg, hit.bounds)
            LogStore.action(
                pkg, label, "图形关闭", "已关闭(图形按钮)",
                "$mode「${hit.reason}」@(${hit.bounds.left},${hit.bounds.top}) score=${hit.score}"
            )
            verifyNoRedirect(pkg, label)
        } else {
            LogStore.warn(pkg, label, "找到疑似图形关闭按钮但点不动 @(${hit.bounds.left},${hit.bounds.top})")
        }
    }

    /**
     * 记下这次成功点击的位置（0..1000 归一化），下次同 App 同位置的候选会加分。
     * 只做加权，不凭记忆盲点。
     */
    private fun rememberPosition(pkg: String, bounds: Rect) {
        if (screenW <= 0 || screenH <= 0) return
        if (bounds.width() <= 0 || bounds.height() <= 0) return
        val rx = (bounds.centerX() * 1000 / screenW).coerceIn(0, 1000)
        val ry = (bounds.centerY() * 1000 / screenH).coerceIn(0, 1000)
        lastClickedPkg = pkg
        lastClickedSpot = rx to ry
        runCatching { Prefs.rememberClick(pkg, rx, ry) }
    }

    private fun labelOf(pkg: String): String = labelCache.getOrPut(pkg) {
        runCatching { InstalledApps.labelOf(this, pkg) }.getOrDefault(pkg)
    }

    private fun performHit(pkg: String, hit: NodeScanner.Hit) {
        val label = labelCache.getOrPut(pkg) {
            runCatching { InstalledApps.labelOf(this, pkg) }.getOrDefault(pkg)
        }
        val areaLimit = (screenW.toLong() * screenH * MAX_ANCESTOR_AREA_RATIO)

        // 只接受"小面积"的可点击祖先：广告容器、整页布局一律不点
        var target: AccessibilityNodeInfo? = if (hit.node.isClickable) hit.node else null
        var cur: AccessibilityNodeInfo? = hit.node
        var depth = 0
        while (target == null && cur != null && depth < 3) {
            cur = cur.parent
            depth++
            if (cur != null && cur.isClickable) {
                val pr = Rect()
                cur.getBoundsInScreen(pr)
                val area = pr.width().toLong() * pr.height()
                if (area <= areaLimit) {
                    target = cur
                } else {
                    break
                }
            }
        }

        var ok = false
        var mode = "节点点击"
        if (target != null) {
            ok = target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        if (!ok) {
            // 祖先太大或不可点击 → 直接点"跳过/关闭"这几个字的中心，比点容器安全
            mode = "手势点击"
            ok = gestureTap(hit.bounds)
        }

        if (ok) {
            lastActionAt[pkg] = System.currentTimeMillis()
            handler.removeCallbacksAndMessages(pkg.intern())
            Prefs.bumpClickCount()
            rememberPosition(pkg, hit.bounds)
            LogStore.action(
                pkg, label, hit.keyword, "已跳过",
                "$mode「${hit.label}」@(${hit.bounds.left},${hit.bounds.top})"
            )
            verifyNoRedirect(pkg, label)
        } else {
            LogStore.warn(pkg, label, "命中「${hit.label}」但点击失败：节点不可点击，手势也被系统拒绝")
        }
    }

    /**
     * 点击 1.5 秒后看一眼前台：如果跳到别的 App，说明误触了广告跳转。
     * 这里只记录日志（系统不允许我们强行把用户拉回来），方便定位问题并加入黑名单。
     */
    private fun verifyNoRedirect(pkg: String, label: String) {
        handler.postDelayed({
            val current = rootInActiveWindow?.packageName?.toString()
            val redirected = current != null && current != pkg && current != packageName &&
                !current.contains("launcher", true) && !current.contains("systemui", true)
            if (redirected && current != null) {
                val targetLabel = runCatching { InstalledApps.labelOf(this, current) }.getOrDefault(current)
                LogStore.warn(pkg, label, "点击后前台变成了「$targetLabel」，疑似误触广告跳转")
                return@postDelayed
            }

            // 同一 App 内弹出了平台的"广告反馈面板"：说明这个位置是菜单入口，不是关闭按钮。
            // 记下来，本次启动内不再点它，否则会一直弹。
            if (NodeScanner.looksLikeFeedbackPanel(rootInActiveWindow)) {
                val spot = lastClickedSpot
                if (spot != null && lastClickedPkg == pkg) {
                    val list = blockedSpots.getOrPut(pkg) { mutableListOf() }
                    list.add(spot)
                    if (list.size > 12) list.removeAt(0)
                    LogStore.warn(
                        pkg, label,
                        "点开的是「不感兴趣 / 举报广告」面板而不是关闭，这个位置先不再点" +
                            "（相对位置 ${spot.first},${spot.second}‰）"
                    )
                }
            }
        }, 1500)
    }

    /**
     * 视觉层给出坐标后，仍然优先走"控件点击"：
     * 在目标矩形附近找面积最小的可点击控件，找不到才退化成按坐标的手势点击。
     */
    private fun clickVisionTarget(pkg: String, target: Rect, keyword: String, text: String) {
        if (!Prefs.enabled || !Prefs.visionEnabled) return
        if (System.currentTimeMillis() - (lastActionAt[pkg] ?: 0L) < Prefs.cooldownMs) return

        val label = labelCache.getOrPut(pkg) {
            runCatching { InstalledApps.labelOf(this, pkg) }.getOrDefault(pkg)
        }

        val node = findClickableNear(rootInActiveWindow, target)
        var ok = false
        var mode = "视觉 + 节点点击"
        if (node != null) {
            ok = node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        if (!ok) {
            mode = "视觉 + 手势点击"
            ok = gestureTap(target)
        }

        if (ok) {
            lastActionAt[pkg] = System.currentTimeMillis()
            handler.removeCallbacksAndMessages(pkg.intern())
            Prefs.bumpClickCount()
            Prefs.bumpVisionHit()
            rememberPosition(pkg, target)
            LogStore.action(pkg, label, keyword, "视觉跳过", "$mode「$text」@(${target.left},${target.top})")
            verifyNoRedirect(pkg, label)
        } else {
            LogStore.warn(pkg, label, "视觉命中「$text」但点不中：附近没有可点击控件，手势也被系统拒绝")
        }
    }

    private fun findClickableNear(root: AccessibilityNodeInfo?, target: Rect): AccessibilityNodeInfo? {
        if (root == null) return null
        var best: AccessibilityNodeInfo? = null
        var bestArea = Int.MAX_VALUE
        val areaLimit = (screenW.toLong() * screenH * MAX_ANCESTOR_AREA_RATIO).toInt()

        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 500) {
            val node = queue.removeFirst()
            visited++

            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.width() > 2 && r.height() > 2 && Rect.intersects(r, target)) {
                var clickNode: AccessibilityNodeInfo? = if (node.isClickable) node else null
                var cur: AccessibilityNodeInfo? = node
                var depth = 0
                while (clickNode == null && cur != null && depth < 3) {
                    cur = cur.parent
                    if (cur != null && cur.isClickable) clickNode = cur
                    depth++
                }
                if (clickNode != null) {
                    val cr = Rect()
                    clickNode.getBoundsInScreen(cr)
                    val area = cr.width() * cr.height()
                    if (area in 1..areaLimit && area < bestArea) {
                        bestArea = area
                        best = clickNode
                    }
                }
            }

            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return best
    }

    private fun gestureTap(bounds: Rect): Boolean {
        if (bounds.width() <= 0 || bounds.height() <= 0) return false
        return try {
            val path = Path().apply { moveTo(bounds.centerX().toFloat(), bounds.centerY().toFloat()) }
            val stroke = GestureDescription.StrokeDescription(path, 0, 60)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            dispatchGesture(gesture, null, null)
        } catch (t: Throwable) {
            false
        }
    }
}
