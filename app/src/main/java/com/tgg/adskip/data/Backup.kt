package com.tgg.adskip.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * 配置备份：把「关键词 + DNS 自定义域名 + 应用黑白名单 + 几个开关」整体导出成一个 JSON，
 * 换手机或重装后一键恢复，不用重新一条条敲。
 *
 * 不含运行日志（那是排查用的，单独在日志页导出）。
 */
object Backup {

    private const val VERSION = 4

    fun exportJson(): String {
        val o = JSONObject()
        o.put("app", "TGG 广告管家")
        o.put("version", VERSION)
        o.put("exported_at", System.currentTimeMillis())
        o.put("keywords", JSONArray(Prefs.keywords))
        o.put("dns_rules", JSONArray(Prefs.dnsCustomRules))
        o.put("whitelist", JSONArray(Prefs.whitelist.toList()))
        o.put("blacklist", JSONArray(Prefs.blacklist.toList()))
        o.put("dns_upstream", Prefs.dnsUpstream)
        o.put("whitelist_only", Prefs.whitelistOnly)
        o.put("region_filter", Prefs.regionFilter)
        o.put("cooldown_ms", Prefs.cooldownMs)
        o.put("vision_enabled", Prefs.visionEnabled)
        return o.toString(2)
    }

    /** 导入：整份覆盖，返回一句话结果给 UI 提示 */
    fun importJson(text: String): String {
        val o = JSONObject(text)
        var changed = 0

        readList(o, "keywords").takeIf { it.isNotEmpty() }?.let {
            Prefs.keywords = it.filter { k -> k.isNotBlank() && k.length <= 12 }
            changed += it.size
        }
        readList(o, "dns_rules").takeIf { it.isNotEmpty() }?.let {
            val ok = it.mapNotNull { r -> normalizeDomain(r) }
            Prefs.dnsCustomRules = ok.distinct()
            changed += ok.size
        }

        readList(o, "whitelist").takeIf { o.has("whitelist") }?.let {
            Prefs.whitelist = it.toSet()
        }
        readList(o, "blacklist").takeIf { o.has("blacklist") }?.let {
            Prefs.blacklist = it.toSet()
        }

        o.optString("dns_upstream", "").takeIf { it.isNotBlank() }?.let {
            if (it.matches(Regex("^\\d{1,3}(\\.\\d{1,3}){3}$"))) Prefs.dnsUpstream = it
        }
        if (o.has("whitelist_only")) Prefs.whitelistOnly = o.optBoolean("whitelist_only")
        if (o.has("region_filter")) Prefs.regionFilter = o.optBoolean("region_filter")
        if (o.has("cooldown_ms")) Prefs.cooldownMs = o.optInt("cooldown_ms", 3000).coerceIn(500, 10000)
        if (o.has("vision_enabled")) Prefs.visionEnabled = o.optBoolean("vision_enabled")

        return "已恢复：关键词 ${Prefs.keywords.size} 个、自定义域名 ${Prefs.dnsCustomRules.size} 条" +
            "、名单 ${Prefs.whitelist.size}/${Prefs.blacklist.size}" +
            if (changed == 0) "（文件里没有可识别内容）" else ""
    }

    private fun readList(o: JSONObject, key: String): List<String> {
        val arr = o.optJSONArray(key) ?: return emptyList()
        val out = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val s = arr.optString(i, "").trim()
            if (s.isNotEmpty()) out.add(s)
        }
        return out
    }

    private fun normalizeDomain(raw: String): String? {
        val r = raw.trim().removePrefix(".").trimEnd('.').lowercase()
        if (r.length !in 3..64 || !r.contains('.')) return null
        if (r.any { it == ' ' || it == '/' }) return null
        if (!r.all { it.isLetterOrDigit() || it == '.' || it == '-' || it == '_' }) return null
        return r
    }
}
