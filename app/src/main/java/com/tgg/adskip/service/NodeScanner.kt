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
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val node = queue.removeFirst()
            visited++
            collect(node, keywords, regionFilter, screenW, screenH, hits)
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                queue.add(child)
            }
        }
        if (hits.isEmpty()) return null
        return hits.sortedWith(
            compareByDescending<Hit> { it.score }
                .thenBy { it.bounds.width().toLong() * it.bounds.height() }
        ).first()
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
    fun findIconClose(root: AccessibilityNodeInfo?, screenW: Int, screenH: Int): IconHit? {
        if (root == null) return null
        val minSide = (screenW * 0.03f).toInt().coerceAtLeast(28)
        val maxSide = (screenW * 0.26f).toInt()
        val areaCap = screenW.toLong() * screenH / 16 // 最大 6.25% 屏面积，防点到广告容器

        var adScore = 0
        val cands = ArrayList<IconHit>(8)
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0

        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val node = queue.removeFirst()
            visited++

            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val txt = node.text?.toString()?.trim().orEmpty()
            val n = normalize(if (txt.isNotEmpty()) txt else desc)

            if (isAdBadge(n)) adScore += 3
            else if (n.isNotEmpty() && n.length <= 12 && AD_CTAS.any { n.contains(it) }) adScore += 1
            else if (COUNTDOWN.matches(n)) adScore += 1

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
                                cands.add(
                                    IconHit(
                                        target, Rect(rect),
                                        scoreIcon(rect, strong, screenW, screenH),
                                        if (strong) "描述「$desc」" else "无文字图标"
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

        cands.sortWith(
            compareByDescending<IconHit> { it.score }
                .thenBy { it.bounds.width().toLong() * it.bounds.height() }
        )
        val top = cands[0]
        val second = cands.getOrNull(1)
        // 多候选时必须明显领先（排除"更多 ⋮"），单候选放宽
        return when {
            top.score >= 70 && (second == null || top.score - second.score >= 6) -> top
            second == null && top.score >= 50 -> top
            else -> null
        }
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
