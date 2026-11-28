package com.tgg.adskip.vpn

import com.tgg.adskip.data.Prefs

/**
 * DNS 拦截规则：按域名后缀匹配。
 *
 * 内置清单刻意"宁少不误"——只放纯广告平台 / 广告 SDK 的裸域名，
 * 不放 CDN、图床、登录、支付、推送这类被拦了会直接影响 App 能用的域名。
 */
object DnsRules {

    val BUILTIN: List<String> = listOf(
        // 字节 / 穿山甲（Pangle）
        "pangolin-sdk-toutiao.com",
        "pangle.io",
        "api.pangle.io",
        "csp.pangle.io",
        "ads.pangle.io",
        "gromore.pangle.io",

        // 腾讯广告 / 优量汇
        "gdt.qq.com",
        "e.qq.com",
        "pgdt.gtimg.cn",
        "adsmind.gdtimg.com",

        // 百度联盟
        "mobads.baidu.com",
        "cpro.baidu.com",
        "pos.baidu.com",
        "cbjs.baidu.com",

        // 阿里妈妈
        "tanx.com",
        "alimama.com",
        "atanx.alibaba.com",

        // Google AdMob / 展示广告
        "googleads.g.doubleclick.net",
        "pagead2.googlesyndication.com",
        "pubads.g.doubleclick.net",
        "securepubads.g.doubleclick.net",
        "ad.doubleclick.net",

        // 海外广告 SDK
        "applovin.com",
        "api.applovin.com",
        "unityads.unity3d.com",
        "ironsrc.com",
        "vungle.com",
        "mintegral.com",
        "inmobi.com",
        "chartboost.com",
        "tapjoy.com",
        "adcolony.com",
        "mopub.com",

        // 广告交易 / DSP
        "adnxs.com",
        "adsrvr.org",
        "rubiconproject.com",
        "pubmatic.com",
        "openx.net",
        "criteo.com",
        "casalemedia.com",
        "33across.com",

        // 归因与统计（不影响 App 功能，只减少上报）
        "appsflyer.com",
        "adjust.com",
        "umeng.com",
        "umengcloud.com",
        "talkingdata.com"
    )

    fun all(): List<String> = BUILTIN + Prefs.dnsCustomRules

    /**
     * 命中返回命中的那条规则（用于日志展示），没命中返回 null。
     * 支持 `example.com` 与 `.example.com` 两种写法。
     */
    fun match(host: String, rules: List<String> = all()): String? {
        val h = host.lowercase().trim().trimEnd('.')
        if (h.isEmpty()) return null
        for (raw in rules) {
            val rule = raw.lowercase().trim().removePrefix(".").trimEnd('.')
            if (rule.isEmpty()) continue
            if (h == rule || h.endsWith(".$rule")) return rule
        }
        return null
    }

    /** 合法域名，用于用户手动添加时的校验 */
    fun isValidRule(raw: String): Boolean {
        val r = raw.trim().removePrefix(".").trimEnd('.').lowercase()
        if (r.length !in 3..64) return false
        if (!r.contains('.')) return false
        if (r.contains(' ') || r.contains('/')) return false
        return r.all { it.isLetterOrDigit() || it == '.' || it == '-' || it == '_' }
    }
}
