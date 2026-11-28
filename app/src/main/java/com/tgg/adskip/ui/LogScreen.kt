package com.tgg.adskip.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.tgg.adskip.data.LogEntry
import com.tgg.adskip.data.LogStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LogScreen(onBack: () -> Unit) {
    val logs by LogStore.logs.collectAsState()
    val ctx = LocalContext.current
    var filterPkg by remember { mutableStateOf<String?>(null) }
    var tip by remember { mutableStateOf<String?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            ctx.contentResolver.openOutputStream(uri)?.use { os ->
                os.write(LogStore.exportText().toByteArray())
                os.flush()
            } ?: error("无法写入")
        }.onSuccess { tip = "已导出到所选位置" }.onFailure { tip = "导出失败：${it.message}" }
    }

    val shown = remember(logs, filterPkg) {
        if (filterPkg == null) logs else logs.filter { it.packageName == filterPkg }
    }
    val filterLabel = logs.firstOrNull { it.packageName == filterPkg }?.appLabel ?: filterPkg

    Column(Modifier.fillMaxSize().background(BgDark)) {
        PageHeader(
            "运行日志",
            "已落盘，重启不丢 · 共 ${logs.size} 条" + if (filterPkg != null) "，当前筛出 ${shown.size} 条" else "",
            onBack
        )

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "已跳过 ${shown.count { it.action == "已跳过" || it.action == "视觉跳过" || it.action == "已关闭(图形按钮)" }} 次",
                style = MaterialTheme.typography.labelMedium,
                color = TextDim
            )
            Spacer(Modifier.weight(1f))
            OutlinedButton(
                onClick = {
                    val name = "tgg-log-" +
                        SimpleDateFormat("MMdd-HHmm", Locale.getDefault()).format(Date()) + ".txt"
                    runCatching { exportLauncher.launch(name) }
                },
                enabled = shown.isNotEmpty()
            ) { Text("导出") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = {
                LogStore.clear()
                tip = "已清空"
            }) { Text("清空") }
        }

        if (filterPkg != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "只看「$filterLabel」",
                    style = MaterialTheme.typography.labelMedium,
                    color = Success
                )
                Spacer(Modifier.weight(1f))
                Text(
                    "清除筛选",
                    style = MaterialTheme.typography.labelMedium,
                    color = TextDim,
                    modifier = Modifier.clickable { filterPkg = null }
                )
            }
        }

        tip?.let {
            Text(
                it,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelSmall,
                color = Success
            )
        }

        LazyColumn(Modifier.weight(1f)) {
            if (shown.isEmpty()) {
                item {
                    Text(
                        if (logs.isEmpty()) "还没有记录。先去打开一个带开屏广告的 App 试试。"
                        else "这个 App 还没有记录。",
                        modifier = Modifier.padding(20.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = TextDim
                    )
                }
            }
            items(shown) { entry ->
                LogRow(entry, onPick = { filterPkg = entry.packageName })
                HorizontalDivider(color = CardDark2, thickness = 0.5.dp)
            }
        }
    }
}

@Composable
private fun LogRow(entry: LogEntry, onPick: () -> Unit) {
    val color = when (entry.kind) {
        LogEntry.Kind.ACTION -> Success
        LogEntry.Kind.WARN -> Warn
        LogEntry.Kind.INFO -> TextDim
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onPick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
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
        Box(Modifier.size(7.dp).background(color, CircleShape))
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
