package com.tgg.adskip.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.tgg.adskip.data.Backup
import com.tgg.adskip.data.Prefs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BackupScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var tip by remember { mutableStateOf<String?>(null) }
    var tipOk by remember { mutableStateOf(true) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            ctx.contentResolver.openOutputStream(uri)?.use { os ->
                os.write(Backup.exportJson().toByteArray())
                os.flush()
            } ?: error("无法写入")
        }.onSuccess { tip = "配置已导出"; tipOk = true }
            .onFailure { tip = "导出失败：${it.message}"; tipOk = false }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val text = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
                ?: error("读不到文件")
            Backup.importJson(text)
        }.onSuccess { tip = it; tipOk = true }
            .onFailure { tip = "恢复失败：${it.message}"; tipOk = false }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(BgDark)
            .verticalScroll(rememberScrollState())
    ) {
        PageHeader("备份与恢复", "换机、重装前先导出；只备份配置，不含日志", onBack)

        Column(Modifier.padding(horizontal = 16.dp)) {
            SectionCard("当前配置快照") {
                Text("关键词 ${Prefs.keywords.size} 个", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "自定义拦截域名 ${Prefs.dnsCustomRules.size} 条",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "白名单 ${Prefs.whitelist.size} 个 / 黑名单 ${Prefs.blacklist.size} 个",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "上游 DNS ${Prefs.dnsUpstream}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextDim
                )
            }

            Spacer(Modifier.height(14.dp))

            SectionCard("导出") {
                Text(
                    "生成一个 JSON 文件，含关键词、DNS 域名、应用名单和几个开关。",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextDim
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        val n = "tgg-config-" +
                            SimpleDateFormat("MMdd-HHmm", Locale.getDefault()).format(Date()) + ".json"
                        runCatching { exportLauncher.launch(n) }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("导出配置文件") }
            }

            Spacer(Modifier.height(14.dp))

            SectionCard("恢复") {
                Text(
                    "选择之前导出的 JSON，整份覆盖当前配置（会顶掉现在手改过的词）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextDim
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { runCatching { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) } },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("从文件恢复") }
            }

            Spacer(Modifier.height(14.dp))

            SectionCard("成功位置记忆") {
                val mem = Prefs.clickMemoryRaw.size
                Text(
                    "已记录 $mem 条「这个 App 在这个位置点成功过」的记录，用于给同位置候选加分。",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextDim
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = {
                        Prefs.clearClickMemory()
                        tip = "位置记忆已清空"; tipOk = true
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("清空位置记忆") }
            }

            tip?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, style = MaterialTheme.typography.bodySmall, color = if (tipOk) Success else Warn)
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}
