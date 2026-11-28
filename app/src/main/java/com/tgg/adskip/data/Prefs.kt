package com.tgg.adskip.data

import android.content.Context
import android.content.SharedPreferences

/**
 * demo 阶段的配置存储：SharedPreferences。
 * 正式版按技术方案替换为 DataStore + Room（规则、日志分开存）。
 */
object Prefs {

    private const val FILE = "tgg_prefs"
    private const val SEP = "\u0001"
    private var sp: SharedPreferences? = null

    val DEFAULT_KEYWORDS = listOf(
        "跳过", "跳过广告", "跳过此广告", "立即跳过", "跳过动画",
        "关闭", "关闭广告", "关闭弹窗", "关闭此广告",
        "我知道了", "知道了", "以后再说", "暂不", "残忍拒绝", "下次再说",
        "X", "×", "close"
    )

    fun init(context: Context) {
        if (sp == null) {
            sp = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            migrate()
        }
    }

    /**
     * 老版本升级：
     * v0.2 之前"仅白名单生效"默认是开的，而白名单是空的，导致默认一个 App 都不处理。
     * 升级后统一改成"默认全部 App 生效"，用户再自己关掉不想处理的。
     */
    private fun migrate() {
        val s = p()
        if (s.getInt("schema", 1) < 2) {
            s.edit().putInt("schema", 2).putBoolean("whitelist_only", false).apply()
        }
    }

    private fun p(): SharedPreferences =
        sp ?: throw IllegalStateException("Prefs 未初始化，请先调用 Prefs.init(context)")

    // ---------- 全局开关 ----------
    var enabled: Boolean
        get() = p().getBoolean("enabled", true)
        set(v) = p().edit().putBoolean("enabled", v).apply()

    /**
     * 只处理勾选过的 App（严格白名单）。
     * 默认关闭 = 全部 App 都处理，用户把不想要的关掉即可。
     */
    var whitelistOnly: Boolean
        get() = p().getBoolean("whitelist_only", false)
        set(v) = p().edit().putBoolean("whitelist_only", v).apply()

    /** 区域过滤：只接受右上角 / 底部区域的按钮，降低误触 */
    var regionFilter: Boolean
        get() = p().getBoolean("region_filter", false)
        set(v) = p().edit().putBoolean("region_filter", v).apply()

    /** 同一包名两次点击的最小间隔 */
    var cooldownMs: Int
        get() = p().getInt("cooldown_ms", 3000)
        set(v) = p().edit().putInt("cooldown_ms", v).apply()

    var clickCount: Int
        get() = p().getInt("click_count", 0)
        set(v) = p().edit().putInt("click_count", v).apply()

    fun bumpClickCount() = clickCount.let { clickCount = it + 1 }

    // ---------- v0.2 视觉兜底 ----------
    /** 视觉兜底总开关；开启需要用户授权录屏 */
    var visionEnabled: Boolean
        get() = p().getBoolean("vision_enabled", false)
        set(v) = p().edit().putBoolean("vision_enabled", v).apply()

    /** 同一 App 两次视觉触发的最小间隔（比控件点击更贵，所以默认拉长） */
    var visionCooldownMs: Int
        get() = p().getInt("vision_cooldown_ms", 8000)
        set(v) = p().edit().putInt("vision_cooldown_ms", v).apply()

    var visionHitCount: Int
        get() = p().getInt("vision_hit_count", 0)
        set(v) = p().edit().putInt("vision_hit_count", v).apply()

    fun bumpVisionHit() = visionHitCount.let { visionHitCount = it + 1 }

    var lastServiceConnectAt: Long
        get() = p().getLong("service_connect_at", 0L)
        set(v) = p().edit().putLong("service_connect_at", v).apply()

    // ---------- 应用策略 ----------
    var whitelist: Set<String>
        get() = p().getStringSet("whitelist", emptySet())?.toMutableSet() ?: mutableSetOf()
        set(v) = p().edit().putStringSet("whitelist", HashSet(v)).apply()

    var blacklist: Set<String>
        get() = p().getStringSet("blacklist", emptySet())?.toMutableSet() ?: mutableSetOf()
        set(v) = p().edit().putStringSet("blacklist", HashSet(v)).apply()

    fun isAppEnabled(pkg: String): Boolean = when {
        blacklist.contains(pkg) -> false
        whitelist.contains(pkg) -> true
        else -> !whitelistOnly
    }

    /**
     * 手动开启 = 进白名单；手动关闭 = 进黑名单。
     * 这样"默认值"不会因为切换过 whitelistOnly 而互相污染。
     */
    fun setAppEnabled(pkg: String, on: Boolean) {
        val w = whitelist.toMutableSet()
        val b = blacklist.toMutableSet()
        if (on) {
            w.add(pkg); b.remove(pkg)
        } else {
            b.add(pkg); w.remove(pkg)
        }
        whitelist = w
        blacklist = b
    }

    fun resetAppPolicy(pkg: String) {
        val w = whitelist.toMutableSet()
        val b = blacklist.toMutableSet()
        w.remove(pkg); b.remove(pkg)
        whitelist = w
        blacklist = b
    }

    /** 批量开关（应用列表里的「全部开启 / 全部关闭」） */
    fun setAllEnabled(pkgs: List<String>, on: Boolean) {
        val w = whitelist.toMutableSet()
        val b = blacklist.toMutableSet()
        for (pkg in pkgs) {
            if (on) {
                w.add(pkg); b.remove(pkg)
            } else {
                b.add(pkg); w.remove(pkg)
            }
        }
        whitelist = w
        blacklist = b
    }

    // ---------- 关键词 ----------
    var keywords: List<String>
        get() {
            val raw = p().getString("keywords", null) ?: return DEFAULT_KEYWORDS
            return raw.split(SEP).filter { it.isNotBlank() }
                .ifEmpty { DEFAULT_KEYWORDS }
        }
        set(v) = p().edit().putString("keywords", v.joinToString(SEP)).apply()

    fun addKeyword(kw: String): Boolean {
        val t = kw.trim()
        if (t.isEmpty() || t.length > 12) return false
        val cur = keywords
        if (cur.any { it.equals(t, ignoreCase = true) }) return false
        keywords = cur + t
        return true
    }

    fun removeKeyword(kw: String) {
        keywords = keywords.filterNot { it == kw }
    }

    fun resetKeywords() {
        keywords = DEFAULT_KEYWORDS
    }

    // ---------- v0.3 DNS 拦截 ----------
    /** VPN 是否在跑；以服务内部状态为准，这里只做持久化标记 */
    var dnsEnabled: Boolean
        get() = p().getBoolean("dns_enabled", false)
        set(v) = p().edit().putBoolean("dns_enabled", v).apply()

    /** 上游 DNS，默认阿里 223.5.5.5 */
    var dnsUpstream: String
        get() = p().getString("dns_upstream", "223.5.5.5")?.takeIf { it.isNotBlank() } ?: "223.5.5.5"
        set(v) = p().edit().putString("dns_upstream", v).apply()

    var dnsBlockCount: Int
        get() = p().getInt("dns_block_count", 0)
        set(v) = p().edit().putInt("dns_block_count", v).apply()

    fun bumpDnsBlockCount() = dnsBlockCount.let { dnsBlockCount = it + 1 }

    /** 用户自己加的域名规则 */
    var dnsCustomRules: List<String>
        get() {
            val raw = p().getString("dns_rules", null) ?: return emptyList()
            return raw.split(SEP).filter { it.isNotBlank() }
        }
        set(v) = p().edit().putString("dns_rules", v.joinToString(SEP)).apply()

    fun addDnsRule(raw: String): Boolean {
        var r = raw.trim().removePrefix(".").trimEnd('.').lowercase()
        if (r.length !in 3..64 || !r.contains('.') || r.any { it == ' ' || it == '/' }) return false
        if (!r.all { it.isLetterOrDigit() || it == '.' || it == '-' || it == '_' }) return false
        if (dnsCustomRules.any { it.equals(r, true) }) return false
        dnsCustomRules = dnsCustomRules + r
        return true
    }

    fun removeDnsRule(rule: String) {
        dnsCustomRules = dnsCustomRules.filterNot { it == rule }
    }

    fun resetDnsRules() {
        dnsCustomRules = emptyList()
    }

    // ---------- v0.4 成功位置记忆 ----------
    /**
     * 同一个 App 里反复点成功的位置，下次给同位置的候选加权。
     * 注意：只做"加分"，不凭记忆盲点 —— 位置仍需通过广告证据门槛。
     * 格式：pkg|rx|ry|count，rx/ry 为 0..1000 归一化中心坐标。
     */
    var clickMemoryRaw: List<String>
        get() {
            val raw = p().getString("click_memory", null) ?: return emptyList()
            return raw.split(SEP).filter { it.isNotBlank() }
        }
        set(v) = p().edit().putString("click_memory", v.takeLast(MEMORY_MAX).joinToString(SEP)).apply()

    /** 记录一次成功点击；同包同位置（±40/1000）累加次数 */
    fun rememberClick(pkg: String, rx: Int, ry: Int) {
        if (pkg.isBlank()) return
        val cur = clickMemoryRaw.toMutableList()
        val hit = cur.indexOfFirst { line ->
            val parts = line.split('|')
            if (parts.size < 4 || parts[0] != pkg) return@indexOfFirst false
            val x = parts[1].toIntOrNull() ?: return@indexOfFirst false
            val y = parts[2].toIntOrNull() ?: return@indexOfFirst false
            kotlin.math.abs(x - rx) <= 40 && kotlin.math.abs(y - ry) <= 40
        }
        if (hit >= 0) {
            val parts = cur[hit].split('|')
            val c = (parts[3].toIntOrNull() ?: 1) + 1
            cur[hit] = "$pkg|$rx|$ry|$c"
        } else {
            cur.add("$pkg|$rx|$ry|1")
        }
        clickMemoryRaw = cur
    }

    /** 该包已"点熟"的位置（count>=2），返回 (rx, ry) */
    fun hotPositions(pkg: String): List<Pair<Int, Int>> {
        if (pkg.isBlank()) return emptyList()
        return clickMemoryRaw.mapNotNull { line ->
            val parts = line.split('|')
            if (parts.size < 4 || parts[0] != pkg) return@mapNotNull null
            val c = parts[3].toIntOrNull() ?: 0
            val x = parts[1].toIntOrNull() ?: return@mapNotNull null
            val y = parts[2].toIntOrNull() ?: return@mapNotNull null
            if (c >= 2) x to y else null
        }
    }

    fun clearClickMemory() {
        p().edit().remove("click_memory").apply()
    }

    private const val MEMORY_MAX = 40
}
