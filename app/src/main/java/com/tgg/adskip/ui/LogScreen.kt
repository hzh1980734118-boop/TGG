package com.tgg.adskip.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.tgg.adskip.data.LogEntry
import com.tgg.adskip.data.LogStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LogScreen(onBack: () -> Unit) {
    val logs by LogStore.logs.collectAsState()

    Column(Modifier.fillMaxSize().background(BgDark)) {
        PageHeader("运行日志", "最近 ${logs.size} 条（只在内存里，退出即清空）", onBack)

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "已跳过 ${logs.count { it.action == "已跳过" }} 次",
                style = MaterialTheme.typography.labelMedium,
                color = TextDim
            )
            Spacer(Modifier.weight(1f))
            OutlinedButton(onClick = { LogStore.clear() }) { Text("清空") }
        }

        LazyColumn(Modifier.weight(1f)) {
            if (logs.isEmpty()) {
                item {
                    Text(
                        "还没有记录。先去打开一个带开屏广告的 App 试试。",
                        modifier = Modifier.padding(20.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = TextDim
                    )
                }
            }
            items(logs) { entry ->
                LogRow(entry)
                HorizontalDivider(color = CardDark2, thickness = 0.5.dp)
            }
        }
    }
}

@Composable
private fun LogRow(entry: LogEntry) {
    val color = when (entry.kind) {
        LogEntry.Kind.ACTION -> Success
        LogEntry.Kind.WARN -> Warn
        LogEntry.Kind.INFO -> TextDim
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Column(Modifier.width(56.dp)) {
            Text(
                SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(entry.time)),
                style = MaterialTheme.typography.labelSmall,
                color = TextDim
            )
        }
        Spacer(Modifier.width(8.dp))
        androidx.compose.foundation.layout.Box(
            Modifier.size(7.dp).background(color, CircleShape).padding(top = 0.dp)
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "${entry.appLabel}  ·  ${entry.action}",
                style = MaterialTheme.typography.bodySmall,
                color = if (entry.kind == LogEntry.Kind.ACTION) Color(0xFFE8EBF2) else TextDim
            )
            Spacer(Modifier.height(2.dp))
            Text(entry.detail, style = MaterialTheme.typography.labelSmall, color = TextDim)
        }
    }
}
