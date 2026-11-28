package com.tgg.adskip.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class DnsBlockEntry(
    val time: Long,
    val host: String,
    val rule: String
)

/** 被拦截的域名记录，内存环形队列，最多 120 条 */
object DnsStore {

    private const val MAX = 120
    private val _log = MutableStateFlow<List<DnsBlockEntry>>(emptyList())
    val log: StateFlow<List<DnsBlockEntry>> = _log.asStateFlow()

    fun add(host: String, rule: String) {
        val cur = _log.value
        // 同一个域名连续命中时不重复刷屏，只更新时间
        if (cur.firstOrNull()?.host == host) {
            _log.value = listOf(DnsBlockEntry(System.currentTimeMillis(), host, rule)) + cur.drop(1)
            return
        }
        _log.value = (listOf(DnsBlockEntry(System.currentTimeMillis(), host, rule)) + cur).take(MAX)
    }

    fun clear() {
        _log.value = emptyList()
    }
}
