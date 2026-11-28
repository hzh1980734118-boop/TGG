package com.tgg.adskip.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tgg.adskip.data.DnsStore
import com.tgg.adskip.data.Prefs
import com.tgg.adskip.vpn.DnsRules
import com.tgg.adskip.vpn.DnsVpnService
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DnsScreen(onBack: () -> Unit) {
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            refresh++
        }
    }

    val running = remember(refresh) { DnsVpnService.running }
    val blocks = remember(refresh) { Prefs.dnsBlockCount }
    val entries by DnsStore.log.collectAsState()
    val custom = remember(refresh) { Prefs.dnsCustomRules }
    var input by remember { mutableStateOf("") }
    var hint by remember { mutableStateOf("") }

    Column(Modifier.fillMaxSize().background(BgDark)) {
        PageHeader(
            "广告域名拦截",
            "本地 DNS 代理：命中规则直接回「域名不存在」，其余正常转发上游 ${Prefs.dnsUpstream}。" +
                "只接管 DNS，业务流量不走 VPN。",
            onBack
        )

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StatusPill("DNS 代理", running)
            Text("已拦截 $blocks 次",
                style = MaterialTheme.typography.labelMedium, color = TextDim)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { DnsStore.clear() }) { Text("清空记录", color = TextDim) }
        }

        // v0.4：上游 DNS 可换。有些网络对某个公共 DNS 不友好，换一个往往就好了。
        var upstream by remember(refresh) { mutableStateOf(Prefs.dnsUpstream) }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("上游", style = MaterialTheme.typography.labelMedium, color = TextDim)
            Spacer(Modifier.width(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    "223.5.5.5" to "阿里",
                    "119.29.29.29" to "腾讯",
                    "8.8.8.8" to "谷歌"
                ).forEach { (ip, name) ->
                    SmallChip(name, upstream == ip) {
                        upstream = ip
                        Prefs.dnsUpstream = ip
                        hint = "上游已切换为 $ip，新查询立即生效"
                    }
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it; hint = "" },
                modifier = Modifier.weight(1f),
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                placeholder = { Text("加域名，如 ad.example.com") }
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = {
                if (Prefs.addDnsRule(input)) {
                    input = ""
                    hint = "已添加，列表每秒刷新"
                } else {
                    hint = "格式不对，或和已有规则重复"
                }
            }, shape = RoundedCornerShape(12.dp)) {
                Text("添加")
            }
        }
        if (hint.isNotEmpty()) {
            Text(
                hint,
                modifier = Modifier.padding(horizontal = 20.dp),
                style = MaterialTheme.typography.labelSmall,
                color = Warn
            )
        }

        LazyColumn(Modifier.weight(1f).padding(top = 6.dp)) {
            item {
                SectionTitle("内置规则 ${DnsRules.BUILTIN.size} 条 · 删不掉，只做加法")
            }
            items(DnsRules.BUILTIN, key = { "b_$it" }) { rule ->
                RuleRow(rule, removable = false) {}
            }

            if (custom.isNotEmpty()) {
                item { SectionTitle("自定义 ${custom.size} 条") }
                items(custom, key = { "c_$it" }) { rule ->
                    RuleRow(rule, removable = true) {
                        Prefs.removeDnsRule(rule)
                    }
                }
            }

            item { SectionTitle("最近拦截 ${entries.size} 条") }
            if (entries.isEmpty()) {
                item {
                    Text(
                        "还没有拦截记录。开启拦截后，广告域名会出现在这里。",
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = TextDim
                    )
                }
            }
            items(entries, key = { "e_${it.time}_${it.host}" }) { e ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            e.host,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            "命中「${e.rule}」",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextDim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(e.time)),
                        style = MaterialTheme.typography.labelSmall,
                        color = TextDim
                    )
                }
                HorizontalDivider(color = CardDark2, thickness = 0.5.dp)
            }
            item { Spacer(Modifier.fillMaxWidth().padding(bottom = 20.dp)) }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 6.dp),
        style = MaterialTheme.typography.labelMedium,
        color = TextDim,
        fontWeight = FontWeight.Medium
    )
}

@Composable
private fun RuleRow(rule: String, removable: Boolean, onRemove: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(rule, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        Spacer(Modifier.weight(1f))
        if (removable) {
            TextButton(onClick = onRemove) { Text("移除", color = Warn) }
        } else {
            Text("内置", style = MaterialTheme.typography.labelSmall, color = TextDim)
        }
    }
    HorizontalDivider(color = CardDark2, thickness = 0.5.dp)
}
