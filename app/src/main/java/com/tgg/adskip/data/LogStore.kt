package com.tgg.adskip.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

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
 * 日志：内存环形队列 + 落盘（filesDir/logs.jsonl）。
 *
 * v0.3 之前只存内存，App 一重启全没了，排查"到底点了什么"时等于瞎猜。
 * 现在每次写入追加一行 JSON，启动时回读最近 300 条；文件超过 512KB 就整体重写一次。
 */
object LogStore {

    private const val MAX = 300
    private const val FILE_NAME = "logs.jsonl"
    private const val MAX_FILE_BYTES = 512L * 1024

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    private var file: File? = null
    private val io = Executors.newSingleThreadExecutor()

    fun init(context: Context) {
        if (file != null) return
        val f = File(context.applicationContext.filesDir, FILE_NAME)
        file = f
        io.execute {
            runCatching {
                if (f.exists()) {
                    val loaded = f.readLines().takeLast(MAX).mapNotNull { fromJson(it) }
                    // 文件里老的在前，UI 用"新的在前"
                    _logs.value = loaded.reversed()
                }
            }
        }
    }

    fun action(pkg: String, label: String, keyword: String, action: String, detail: String) =
        push(LogEntry(System.currentTimeMillis(), pkg, label, keyword, action, detail, LogEntry.Kind.ACTION))

    fun info(pkg: String, label: String, detail: String) =
        push(LogEntry(System.currentTimeMillis(), pkg, label, "", "", detail, LogEntry.Kind.INFO))

    fun warn(pkg: String, label: String, detail: String) =
        push(LogEntry(System.currentTimeMillis(), pkg, label, "", "", detail, LogEntry.Kind.WARN))

    private fun push(e: LogEntry) {
        _logs.value = (listOf(e) + _logs.value).take(MAX)
        val f = file ?: return
        io.execute {
            runCatching {
                if (f.length() > MAX_FILE_BYTES) {
                    f.writeText(_logs.value.reversed().joinToString("\n") { toJson(it) })
                } else {
                    f.appendText(toJson(e) + "\n")
                }
            }
        }
    }

    fun clear() {
        _logs.value = emptyList()
        val f = file ?: return
        io.execute { runCatching { if (f.exists()) f.delete() } }
    }

    /** 导出成人类可读的纯文本，便于丢给开发者排查 */
    fun exportText(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        val sb = StringBuilder()
        sb.append("TGG 广告管家 运行日志\n")
        sb.append("导出时间：").append(fmt.format(Date())).append("\n\n")
        for (e in _logs.value.reversed()) {
            sb.append(fmt.format(Date(e.time))).append("  ")
            sb.append(e.kind.name).append("  ")
            sb.append(e.appLabel).append(" (").append(e.packageName).append(")  ")
            if (e.keyword.isNotEmpty()) sb.append("词「").append(e.keyword).append("」  ")
            if (e.action.isNotEmpty()) sb.append(e.action).append("  ")
            sb.append(e.detail).append("\n")
        }
        return sb.toString()
    }

    private fun toJson(e: LogEntry): String = runCatching {
        JSONObject()
            .put("t", e.time)
            .put("p", e.packageName)
            .put("l", e.appLabel)
            .put("k", e.keyword)
            .put("a", e.action)
            .put("d", e.detail)
            .put("n", e.kind.name)
            .toString()
    }.getOrDefault("")

    private fun fromJson(s: String): LogEntry? = runCatching {
        if (s.isBlank()) return@runCatching null
        val o = JSONObject(s)
        LogEntry(
            o.optLong("t"),
            o.optString("p"),
            o.optString("l"),
            o.optString("k"),
            o.optString("a"),
            o.optString("d"),
            runCatching { LogEntry.Kind.valueOf(o.optString("n")) }.getOrDefault(LogEntry.Kind.INFO)
        )
    }.getOrNull()
}
