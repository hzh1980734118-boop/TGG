package com.tgg.adskip.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/**
 * 控件树扫描 + 关键词匹配。纯逻辑，方便单测替换。
 *
 * 匹配流程：
 * 1. 广度优先遍历整棵控件树（限制节点数，避免卡顿）
 * 2. 取 text / contentDescription 归一化
 * 3. 过滤负面词（隐私协议、下载、安装…… 误点风险高）
 * 4. 命中关键词后按"优先级 + 控件面积"排序，面积越小越像关闭按钮
 */
object NodeScanner {

    private const val MAX_NODES = 500

    /** 这些词一旦出现，无论包含什么关键词都不点：正文、播放器控件、广告内部元素都容易误触 */
    val NEGATIVE = listOf(
        "隐私", "协议", "权限", "设置", "登录", "注册", "下载", "安装", "更新", "允许",
        "更多", "查看", "详情", "反馈", "投诉", "举报", "广告详情", "领取", "立即购买",
        "去逛逛", "打开", "展开", "收起", "跳过片头", "片头",
        // 播放器 / 视频类 App 的控制条，误点风险最高
        "倍速", "变速", "倍速播放", "清晰度", "画质", "选集", "连播", "下一集", "上一集",
        "弹幕", "全屏", "音量", "亮度", "静音", "字幕", "音效", "投屏", "缓存",
        "点赞", "评论", "分享", "收藏", "关注", "搜索"
    )

    /**
     * 与本应用自身相关的文案，命中就放弃。
     * 系统无障碍列表里那一行叫「TGG 广告管家 · 自动跳过」，如果不挡，
     * 一进设置就会把自己点开，用户根本没法定开关。
     */
    val SELF_GUARD = listOf(
        "广告管家", "TGG", "无障碍", "辅助功能", "accessib"
    )

    data class Hit(
        val node: AccessibilityNodeInfo,
        val keyword: String,
        val label: String,
        val bounds: Rect,
        val score: Int
    )

    fun scan(
        root: AccessibilityNodeInfo?,
        keywords: List<String>,
        regionFilter: Boolean,
        screenW: Int,
        screenH: Int
    ): Hit? {
        if (root == null || keywords.isEmpty()) return null
        val hits = ArrayList<Hit>(24)
        val containers = ArrayList<Rect>(6)
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        var adScore = 0
        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val node = queue.removeFirst()
            visited++
            val ev = evidenceOf(node)
            if (ev > 0) {
                adScore += ev
                addContainer(node, containers, screenW, screenH)
            }
            collect(node, keywords, regionFilter, screenW, screenH, hits)
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                queue.add(child)
            }
        }
        if (hits.isEmpty()) return null

        // "关闭 / X / ×" 这种词到处都有（关闭评论区、关闭搜索、关闭弹幕），
        // 只有"确认这是广告"且"按钮就长在这块广告里"才允许点；
        // "跳过"类本身只出现在广告里，不受限制。
        val usable = hits.filter { h ->
            if (!needsAdEvidence(h.keyword)) return@filter true
            adScore >= 2 && insideAnyContainer(h.bounds, containers, screenW, screenH)
        }
        if (usable.isEmpty()) return null

        return usable.sortedWith(
            compareByDescending<Hit> { it.score }
                .thenBy { it.bounds.width().toLong() * it.bounds.height() }
        ).first()
    }

    /** 这个关键词是不是"随便哪都能出现、必须有广告上下文才敢点"的那种 */
    fun needsAdEvidence(keyword: String): Boolean {
        val k = normalize(keyword)
        if (k.contains("跳过")) return false      // 跳过类只在广告里出现
        if (k.contains("广告")) return false      // "关闭广告"自带上下文
        return true                               // 关闭 / X / × / close / 知道了 …
    }

    /** 单个节点的广告证据强度：角标 3 分，CTA / 倒计时 1 分 */
    private fun evidenceOf(node: AccessibilityNodeInfo): Int {
        if (node.isEditable || node.isCheckable) return 0
        val raw = node.text?.toString() ?: node.contentDescription?.toString() ?: return 0
        return evidenceScoreOfText(raw)
    }

    /** 文本层面的广告证据强度，OCR 层复用同一口径 */
    fun evidenceScoreOfText(raw: String): Int {
        val n = normalize(raw)
        if (n.isEmpty() || n.length > 14) return 0
        return when {
            isAdBadge(n) -> 3
            AD_CTAS.any { n.contains(it) } -> 1
            COUNTDOWN.matches(n) -> 1
            else -> 0
        }
    }

    private fun collect(
        node: AccessibilityNodeInfo,
        keywords: List<String>,
        regionFilter: Boolean,
        screenW: Int,
        screenH: Int,
        out: MutableList<Hit>
    ) {
        if (node.isEditable || node.isCheckable) return

        val raw = listOfNotNull(
            node.text?.toString(),
            node.contentDescription?.toString()
        )
        if (raw.isEmpty()) return

        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (rect.width() <= 2 || rect.height() <= 2) return
        // 整屏布局节点不参与匹配，避免点到"外层容器"
        if (rect.width() > screenW * 0.95 && rect.height() > screenH * 0.6) return
        if (regionFilter && !inAllowedRegion(rect, screenW, screenH)) return

        for (t in raw) {
            val text = normalize(t)
            if (text.isEmpty() || text.length > 12) continue
            if (NEGATIVE.any { text.contains(it) }) continue
            // 自我保护：无障碍设置页里那一行就是"TGG 广告管家 · 自动跳过"，
            // 读起来比任何广告都像"跳过按钮"，一命中就把用户从设置里弹走。
            if (SELF_GUARD.any { text.contains(it) }) continue
            val kw = keywords.firstOrNull { matchKeyword(text, it) } ?: continue
            out.add(Hit(node, kw, t.trim(), Rect(rect), scoreOf(text)))
        }
    }

    fun normalize(s: String): String = s
        .replace("\u00A0", "")
        .replace(Regex("[\\s\\u200B]+"), "")
        .trim()

    /**
     * 纯符号/字母类短词（比如 "X"、"×"、"close"）必须整串相等才算命中。
     * 否则 "1.0X" 的倍速按钮、正文里的字母都会被打中——这是红果误点变速的直接原因。
     */
    fun matchKeyword(text: String, option: String): Boolean {
        val k = normalize(option)
        if (k.isEmpty()) return false
        val hasCjk = k.any { it.code in 0x4E00..0x9FFF }
        return if (!hasCjk && k.length <= 4) text.equals(k, ignoreCase = true)
        else text.contains(k, ignoreCase = true)
    }

    fun scoreOf(text: String): Int {
        var score = 60
        if (text.contains("跳过")) score += 40
        else if (text.contains("关闭")) score += 30
        else if (text == "X" || text == "x" || text == "×") score += 20
        score -= text.length.coerceAtMost(6)
        return score
    }

    /** 右上角 或 屏幕底部：广告跳过/关闭按钮的高发区 */
    fun inAllowedRegion(rect: Rect, screenW: Int, screenH: Int): Boolean {
        val cx = rect.centerX()
        val cy = rect.centerY()
        val topRight = cx > screenW * 0.55f && cy < screenH * 0.45f
        val bottom = cy > screenH * 0.72f
        return topRight || bottom
    }

    // ---------------- 第二阶段：纯图形关闭按钮（无文字的 X） ----------------

    /** 广告角标必须整串相等，"广告合作""广告详情"不算 */
    private val AD_BADGES = setOf("广告", "赞助", "推广", "ad", "ads", "sponsored")

    /** 广告 CTA：出现这些说明这一屏大概率是广告 */
    private val AD_CTAS = listOf(
        "立即下载", "点击下载", "免费下载", "下载游戏", "立即安装", "立即领取",
        "点击解锁", "前往观看", "立即观看", "查看详情", "了解更多", "立即体验",
        "打开应用", "立即打开", "点击查看", "立即购买", "领取福利"
    )

    private val COUNTDOWN = Regex("^\\d{1,2}[sS秒]?$")

    /** 平台自己的"广告反馈面板"文案，点完弹出这个说明关闭入口是菜单，不是我们该点的 X */
    private val FEEDBACK_PANEL = listOf(
        "不感兴趣", "举报广告", "屏蔽广告", "无法关闭", "广告反馈",
        "为什么我会看到", "为什么看到", "优化广告展示", "不想看该品牌", "相似内容过多"
    )

    /** 菜单类图标，绝不能当关闭按钮 */
    private val MENU_LIKE = listOf(
        "更多", "更多选项", "菜单", "menu", "more", "分享", "share",
        "设置", "settings", "返回", "back", "搜索", "search",
        "收藏", "点赞", "评论", "举报"
    )

    data class IconHit(
        val node: AccessibilityNodeInfo,
        val bounds: Rect,
        val score: Int,
        val reason: String
    )

    /**
     * 找"纯图形的关闭按钮"：白圆底黑叉、灰圆环 X 这类 ImageView，读不到任何文字。
     *
     * 安全前提：只有**这一屏确认是广告**才允许动作——至少 1 个"广告"角标（3 分），
     * 或 2 个以上 CTA / 倒计时（各 1 分）。刷正常内容时这条路径永远不会触发。
     */
    fun findIconClose(
        root: AccessibilityNodeInfo?,
        screenW: Int,
        screenH: Int,
        hotSpots: List<Pair<Int, Int>> = emptyList(),
        blocked: List<Pair<Int, Int>> = emptyList()
    ): IconHit? {
        if (root == null) return null
        val minSide = (screenW * 0.03f).toInt().coerceAtLeast(28)
        val maxSide = (screenW * 0.26f).toInt()
        val areaCap = screenW.toLong() * screenH / 16 // 最大 6.25% 屏面积，防点到广告容器

        var adScore = 0
        val cands = ArrayList<IconHit>(8)
        // 证据所在的"广告容器"：候选图标必须长在这个容器里，
        // 否则就会像抖音评论区那样——列表里有条广告，却去点了评论区的关闭按钮。
        val containers = ArrayList<Rect>(6)
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0

        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val node = queue.removeFirst()
            visited++

            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val txt = node.text?.toString()?.trim().orEmpty()
            val n = normalize(if (txt.isNotEmpty()) txt else desc)

            when {
                isAdBadge(n) -> {
                    adScore += 3
                    addContainer(node, containers, screenW, screenH)
                }
                n.isNotEmpty() && n.length <= 12 && AD_CTAS.any { n.contains(it) } -> {
                    adScore += 1
                    addContainer(node, containers, screenW, screenH)
                }
                COUNTDOWN.matches(n) -> {
                    adScore += 1
                    addContainer(node, containers, screenW, screenH)
                }
            }

            if (txt.isEmpty() && !node.isEditable && !node.isCheckable) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                val w = rect.width()
                val h = rect.height()
                if (w in minSide..maxSide && h in minSide..maxSide) {
                    val aspect = w.toFloat() / h.coerceAtLeast(1)
                    if (aspect in 0.55f..1.85f && !isMenuLike(desc) && !isMenuLike(n)) {
                        val strong = desc.isNotEmpty() && (
                            desc.contains("关闭") || desc.contains("close", true) ||
                                desc.contains("跳过") || desc.contains("✕") ||
                                desc.contains("×") || desc.equals("x", true)
                            )
                        if (desc.isEmpty() || strong) {
                            val target = clickableIconTarget(node, areaCap)
                            if (target != null) {
                                val hot = isHotSpot(rect, hotSpots, screenW, screenH)
                                cands.add(
                                    IconHit(
                                        target, Rect(rect),
                                        scoreIcon(rect, strong, screenW, screenH) + if (hot) 15 else 0,
                                        (if (strong) "描述「$desc」" else "无文字图标") + if (hot) "·熟位置" else ""
                                    )
                                )
                            }
                        }
                    }
                }
            }

            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
        }

        if (adScore < 2 || cands.isEmpty()) return null

        // 只保留"长在广告容器内"的候选：评论区的关闭按钮、标题栏图标都会被这一条刷掉
        val filtered = cands
            .filter { cand ->
                if (isBlockedSpot(cand.bounds, blocked, screenW, screenH)) return@filter false
                val c = containerOf(cand.bounds, containers, screenW, screenH) ?: return@filter false
                val containerArea = c.width().toLong() * c.height()
                val screenArea = screenW.toLong() * screenH
                // 信息流卡片（只占屏幕一部分）：关闭按钮只会贴在卡片顶部的角上。
                // 卡片右侧中间那个「⋮」也满足"小方形 + 靠右"，不卡住它就会点出"屏蔽广告"面板。
                if (containerArea < screenArea * 60 / 100) {
                    inCardCorner(cand.bounds, c)
                } else {
                    true
                }
            }
            .sortedWith(
                compareByDescending<IconHit> { it.score }
                    .thenBy { it.bounds.width().toLong() * it.bounds.height() }
            )
        if (filtered.isEmpty()) return null

        val top = filtered[0]
        val second = filtered.getOrNull(1)
        // 多候选时必须明显领先（排除"更多 ⋮"），单候选放宽
        return when {
            top.score >= 70 && (second == null || top.score - second.score >= 6) -> top
            second == null && top.score >= 50 -> top
            else -> null
        }
    }

    /**
     * 从证据节点往上找**第一个足够大的祖先**，作为"这一块广告"的边界。
     * 取最小有效祖先而不是最大的，否则会一路爬到整页根布局，
     * 那样评论区里的关闭按钮也会被算作"在广告里"。
     */
    private fun addContainer(
        node: AccessibilityNodeInfo,
        out: MutableList<Rect>,
        screenW: Int,
        screenH: Int
    ) {
        if (out.size >= 6) return
        val minArea = screenW.toLong() * screenH * 15 / 100   // 至少占屏 15%
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth <= 5) {
            val r = Rect()
            cur.getBoundsInScreen(r)
            val area = r.width().toLong() * r.height()
            if (area >= minArea) {
                out.add(r)
                return
            }
            cur = cur.parent
            depth++
        }
    }

    /**
     * 候选中心落在哪个广告容器里。
     * 容差只往**下**放，不往上放：广告的关闭按钮要么在广告块内部、要么贴在它下方；
     * 而"评论区关闭按钮"恰恰在广告条目**上方**的标题栏里，这条能把它挡掉。
     */
    private fun containerOf(rect: Rect, containers: List<Rect>, screenW: Int, screenH: Int): Rect? {
        if (containers.isEmpty()) return null
        val padX = (screenW * 0.06f).toInt()
        val padY = (screenH * 0.16f).toInt()
        val cx = rect.centerX()
        val cy = rect.centerY()
        for (c in containers) {
            val inX = cx >= c.left - padX && cx <= c.right + padX
            if (inX && cy >= c.top && cy <= c.bottom + padY) return c
        }
        return null
    }

    private fun insideAnyContainer(rect: Rect, containers: List<Rect>, screenW: Int, screenH: Int): Boolean =
        containerOf(rect, containers, screenW, screenH) != null

    /**
     * 信息流卡片上的关闭按钮只贴在卡片的**顶部角**：
     * 真 X 在右上/左上顶点（纵向 0~25%），而卡片右侧中间那个「⋮」在 35% 左右。
     * 只认顶部 25% + 左右各 30% 宽，就能把「⋮」剔掉，同时不影响真 X。
     */
    private fun inCardCorner(rect: Rect, c: Rect): Boolean {
        if (c.width() <= 0 || c.height() <= 0) return false
        val cy = rect.centerY().toFloat()
        val cx = rect.centerX().toFloat()
        val topBand = cy <= c.top + c.height() * 0.25f
        if (!topBand) return false
        val rightBand = cx >= c.right - c.width() * 0.30f
        val leftBand = cx <= c.left + c.width() * 0.30f
        return rightBand || leftBand
    }

    /** 这个位置之前点开过"不感兴趣 / 举报广告"面板，就不要再点了 */
    private fun isBlockedSpot(rect: Rect, blocked: List<Pair<Int, Int>>, screenW: Int, screenH: Int): Boolean {
        if (blocked.isEmpty()) return false
        val cx = rect.centerX() * 1000f / screenW
        val cy = rect.centerY() * 1000f / screenH
        return blocked.any { (rx, ry) ->
            kotlin.math.abs(rx - cx) <= 45f && kotlin.math.abs(ry - cy) <= 70f
        }
    }

    /**
     * 点击之后有没有弹出平台的"广告反馈面板"。
     * 命中 ≥2 个不同词才算，避免正常内容里的"不感兴趣"误判。
     * 这类面板说明平台的关闭入口其实是"点开菜单"，我们再点也不会关掉广告，只会一直弹。
     */
    fun looksLikeFeedbackPanel(root: AccessibilityNodeInfo?): Boolean {
        if (root == null) return false
        val found = HashSet<String>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val node = queue.removeFirst()
            visited++
            val t = node.text?.toString() ?: node.contentDescription?.toString()
            if (t != null) {
                val n = normalize(t)
                if (n.isNotEmpty() && n.length <= 16) {
                    for (k in FEEDBACK_PANEL) if (n.contains(k)) found.add(k)
                }
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
        }
        return found.size >= 2
    }

    private fun scoreIcon(rect: Rect, strongDesc: Boolean, screenW: Int, screenH: Int): Int {
        var s = 20
        val cx = rect.centerX().toFloat() / screenW
        val cy = rect.centerY().toFloat() / screenH
        if (cx > 0.55f && cy < 0.5f) s += 30     // 右上角
        if (cy > 0.68f) s += 25                  // 屏幕下部
        if (cx > 0.85f) s += 20                  // 越靠右越像关闭（区分左上/中间图标）
        val side = (rect.width() + rect.height()) / 2
        val ideal = screenW * 0.075f
        if (side >= ideal * 0.5f && side <= ideal * 2.2f) s += 10
        if (strongDesc) s += 40                  // contentDescription 明说"关闭"
        return s
    }

    /** 候选中心是否落在"同一个 App 里反复点成功过"的位置（±4% 屏内） */
    private fun isHotSpot(
        rect: Rect,
        hotSpots: List<Pair<Int, Int>>,
        screenW: Int,
        screenH: Int
    ): Boolean {
        if (hotSpots.isEmpty()) return false
        val cx = rect.centerX() * 1000f / screenW
        val cy = rect.centerY() * 1000f / screenH
        return hotSpots.any { (rx, ry) ->
            kotlin.math.abs(rx - cx) <= 40f && kotlin.math.abs(ry - cy) <= 60f
        }
    }

    /**
     * 开屏广告常见形态：跳过按钮只剩一个数字（「5」「5s」），文字被拆走或压根没写。
     * 只认右上角、小尺寸的数字；并且这一屏必须另有广告证据（角标 / CTA），数字本身不算证据，
     * 否则就变成"随便点一个数字"——未读角标、播放计时都可能被打中。
     */
    fun findCountdown(root: AccessibilityNodeInfo?, screenW: Int, screenH: Int): Hit? {
        if (root == null) return null
        val areaCap = screenW.toLong() * screenH / 16
        val minSide = (screenW * 0.04f).toInt().coerceAtLeast(24)
        val maxSide = (screenW * 0.16f).toInt()

        var otherEvidence = 0
        val cands = ArrayList<Hit>(4)
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0

        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val node = queue.removeFirst()
            visited++
            val raw = node.text?.toString() ?: node.contentDescription?.toString()
            val n = raw?.let { normalize(it) }.orEmpty()

            val isDigit = COUNTDOWN.matches(n)
            if (!isDigit && n.isNotEmpty() && n.length <= 14) {
                when {
                    isAdBadge(n) -> otherEvidence += 3
                    AD_CTAS.any { n.contains(it) } -> otherEvidence += 1
                }
            }

            if (isDigit && !node.isEditable && !node.isCheckable) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                val w = rect.width()
                val h = rect.height()
                if (w in minSide..maxSide && h in minSide..maxSide) {
                    val cx = rect.centerX().toFloat() / screenW
                    val cy = rect.centerY().toFloat() / screenH
                    // 只认右上角那一条：开屏跳过按钮的固定位置
                    if (cx >= 0.70f && cy >= 0.03f && cy <= 0.32f) {
                        val target = clickableIconTarget(node, areaCap)
                        if (target != null) {
                            val s = 70 + if (cx > 0.85f) 20 else 0
                            cands.add(Hit(target, "倒计时", n, Rect(rect), s))
                        }
                    }
                }
            }

            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
        }

        if (otherEvidence < 1 || cands.isEmpty()) return null
        return cands.sortedWith(
            compareByDescending<Hit> { it.score }
                .thenBy { it.bounds.width().toLong() * it.bounds.height() }
        ).first()
    }

    private fun isAdBadge(n: String): Boolean {
        if (n.isEmpty() || n.length > 6) return false
        val t = n.lowercase()
            .replace(" ", "").replace("·", "").replace(".", "")
            .replace("-", "").replace("｜", "").replace("|", "")
        return t in AD_BADGES
    }

    private fun isMenuLike(text: String): Boolean {
        if (text.isEmpty()) return false
        return MENU_LIKE.any { text.contains(it, true) }
    }

    /** 可点击目标必须是小面积：往上找 clickable 祖先，超过面积上限直接放弃 */
    private fun clickableIconTarget(node: AccessibilityNodeInfo, areaCap: Long): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth <= 3) {
            if (cur.isClickable) {
                val r = Rect()
                cur.getBoundsInScreen(r)
                val area = r.width().toLong() * r.height()
                return if (area in 1..areaCap) cur else null
            }
            cur = cur.parent
            depth++
        }
        return null
    }
}
