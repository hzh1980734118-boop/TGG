package com.tgg.adskip.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class LogEntry(
    val time: Long,
    val packageName: String,
    val appLabel: String,
    val keyword: String,
    val action: String,
    val detail: String,
    val kind: Kind
) {
    enum class Kind { ACTION, INFO, WARN }
}

/**
 * demo 阶段用内存环形队列 + StateFlow，UI 直接订阅。
 * 正式版落 Room，并支持按 App / 按天筛选。
 */
object LogStore {

    private const val MAX = 300
    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    fun action(pkg: String, label: String, keyword: String, action: String, detail: String) =
        push(LogEntry(System.currentTimeMillis(), pkg, label, keyword, action, detail, LogEntry.Kind.ACTION))

    fun info(pkg: String, label: String, detail: String) =
        push(LogEntry(System.currentTimeMillis(), pkg, label, "", "", detail, LogEntry.Kind.INFO))

    fun warn(pkg: String, label: String, detail: String) =
        push(LogEntry(System.currentTimeMillis(), pkg, label, "", "", detail, LogEntry.Kind.WARN))

    private fun push(e: LogEntry) {
        _logs.value = (listOf(e) + _logs.value).take(MAX)
    }

    fun clear() {
        _logs.value = emptyList()
    }
}
