package com.tgg.adskip.ui

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tgg.adskip.data.LogStore
import com.tgg.adskip.data.Prefs
import com.tgg.adskip.service.AdSkipAccessibilityService
import com.tgg.adskip.util.AccessibilityUtil
import com.tgg.adskip.vision.ScreenCaptureService
import com.tgg.adskip.vpn.DnsRules
import com.tgg.adskip.vpn.DnsVpnService
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(onNavigate: (Screen) -> Unit) {
    val ctx = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1200)
            refresh++
        }
    }

    val serviceOn = remember(refresh) {
        AccessibilityUtil.isServiceEnabled(ctx, AdSkipAccessibilityService::class.java)
    }
    val logs by LogStore.logs.collectAsState()
    var enabled by remember { mutableStateOf(Prefs.enabled) }
    var whitelistOnly by remember { mutableStateOf(Prefs.whitelistOnly) }
    var regionFilter by remember { mutableStateOf(Prefs.regionFilter) }
    var cooldown by remember { mutableStateOf(Prefs.cooldownMs) }
    val clicks = remember(refresh) { Prefs.clickCount }
    val lastConnect = remember(refresh) { Prefs.lastServiceConnectAt }
    val kwList = remember(refresh) { Prefs.keywords }
    val blackCount = remember(refresh) { Prefs.blacklist.size }

    val visionReady = remember(refresh) { ScreenCaptureService.isReady() }
    val visionHit = remember(refresh) { Prefs.visionHitCount }

    val captureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val data = res.data
        if (res.resultCode == Activity.RESULT_OK && data != null) {
            ScreenCaptureService.start(ctx, res.resultCode, data)
            Prefs.visionEnabled = true
        } else {
            Prefs.visionEnabled = false
        }
    }

    val requestCapture: () -> Unit = {
        val mgr: MediaProjectionManager? = ctx.getSystemService(MediaProjectionManager::class.java)
        mgr?.let { captureLauncher.launch(it.createScreenCaptureIntent()) }
    }

    val vpnLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            runCatching {
                ctx.startService(
                    Intent(ctx, DnsVpnService::class.java).setAction(DnsVpnService.ACTION_START)
                )
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 28.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // ---------- Header ----------
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(46.dp)
                    .background(BrandBlue, RoundedCornerShape(13.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text("T", color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text("TGG 广告管家", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text("v0.4 demo · 三层全部本机处理", style = MaterialTheme.typography.bodySmall, color = TextDim)
            }
        }

        // ---------- 运行状态 ----------
        SectionCard(
            title = "运行状态",
            trailing = if (lastConnect > 0) "最近连接 ${formatTime(lastConnect)}" else null
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusPill("无障碍服务", serviceOn)
                StatusPill("自动跳过", serviceOn && enabled)
            }
            Spacer(Modifier.height(10.dp))
            Text(
                if (serviceOn) {
                    "已授权。打开 App 或弹出广告时会扫描控件并自动点击「跳过 / 关闭」。"
                } else {
                    "未授权。需要在系统设置里手动开启本应用的无障碍服务，系统不允许应用自己打开。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = TextDim
            )
            if (!serviceOn) {
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { AccessibilityUtil.openAccessibilitySettings(ctx) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("前往系统设置开启")
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatBlock("累计跳过", clicks.toString(), Modifier.weight(1f))
                StatBlock("视觉命中", visionHit.toString(), Modifier.weight(1f))
                StatBlock("黑名单", blackCount.toString(), Modifier.weight(1f))
            }
        }

        // ---------- 功能开关 ----------
        SectionCard(title = "功能开关") {
            ToggleRow(
                "自动跳过广告",
                "总开关。关闭后不再扫描、不再点击。",
                enabled
            ) { v -> enabled = v; Prefs.enabled = v }
            DimDivider()
            ToggleRow(
                "只处理我勾选的 App",
                "默认关闭 = 所有 App 都处理；打开后只有「应用策略」里勾选过的才处理。",
                whitelistOnly
            ) { v -> whitelistOnly = v; Prefs.whitelistOnly = v }
            DimDivider()
            ToggleRow(
                "右上 / 底部区域过滤",
                "只点右上角与屏幕底部的按钮，减少误点正文里的「关闭」。",
                regionFilter
            ) { v -> regionFilter = v; Prefs.regionFilter = v }
        }

        // ---------- 冷却 ----------
        SectionCard(title = "点击冷却", trailing = "${cooldown / 1000}s") {
            Text(
                "同一 App 两次自动点击的最小间隔，防止反复点同一个按钮。",
                style = MaterialTheme.typography.bodySmall,
                color = TextDim
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1000, 3000, 5000, 8000).forEach { ms ->
                    SmallChip("${ms / 1000}s", cooldown == ms) {
                        cooldown = ms
                        Prefs.cooldownMs = ms
                    }
                }
            }
        }

        // ---------- 视觉兜底 v0.2 ----------
        SectionCard(title = "视觉兜底 v0.2", trailing = "已命中 $visionHit 次") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusPill("录屏会话", visionReady)
                if (Prefs.visionEnabled && !visionReady) StatusPill("需重新授权", false)
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "控件树里找不到「跳过」的图片按钮（画布广告、部分 WebView），会在本机抓一帧做 OCR，再把坐标交回无障碍点击。",
                style = MaterialTheme.typography.bodySmall,
                color = TextDim
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "画面不上传、不落盘。常驻录屏会增加耗电，不用时直接停止。",
                style = MaterialTheme.typography.bodySmall,
                color = TextDim
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = requestCapture) {
                    Text(if (visionReady) "重新授权录屏" else "开启（系统授权）")
                }
                if (visionReady) {
                    OutlinedButton(onClick = {
                        ScreenCaptureService.stop(ctx)
                        Prefs.visionEnabled = false
                    }) {
                        Text("停止")
                    }
                }
            }
        }

        // ---------- DNS 拦截 v0.3 ----------
        val dnsRunning = remember(refresh) { DnsVpnService.running }
        val dnsBlocks = remember(refresh) { Prefs.dnsBlockCount }

        SectionCard(title = "广告域名拦截 v0.3", trailing = "已拦截 $dnsBlocks 次") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusPill("DNS 代理", dnsRunning)
                Text("规则 ${DnsRules.all().size} 条", style = MaterialTheme.typography.labelMedium, color = TextDim)
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "系统把 DNS 指向本机虚拟地址 10.111.222.2，命中广告域名直接返回「域名不存在」，广告 SDK 连 IP 都拿不到；" +
                    "没命中的原样转发给 ${Prefs.dnsUpstream}。只接管 DNS，其余流量不走 VPN。",
                style = MaterialTheme.typography.bodySmall,
                color = TextDim
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "系统「私人 DNS」开着时会绕过这里，需要关掉它；本机同时只能有一个 VPN 在跑。",
                style = MaterialTheme.typography.bodySmall,
                color = TextDim
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    if (dnsRunning) {
                        runCatching {
                            ctx.startService(
                                Intent(ctx, DnsVpnService::class.java).setAction(DnsVpnService.ACTION_STOP)
                            )
                        }
                    } else {
                        val prep = runCatching { VpnService.prepare(ctx) }.getOrNull()
                        if (prep != null) {
                            vpnLauncher.launch(prep)
                        } else {
                            runCatching {
                                ctx.startService(
                                    Intent(ctx, DnsVpnService::class.java).setAction(DnsVpnService.ACTION_START)
                                )
                            }
                        }
                    }
                }) {
                    Text(if (dnsRunning) "停止拦截" else "开启（系统授权）")
                }
                OutlinedButton(onClick = { onNavigate(Screen.DNS) }) {
                    Text("规则与记录")
                }
            }
        }

        // ---------- 配置入口 ----------
        SectionCard(title = "配置") {
            NavRow(
                "应用策略",
                "逐个 App 开启或关闭自动跳过",
                "${Prefs.whitelist.size} 白 / ${Prefs.blacklist.size} 黑"
            ) { onNavigate(Screen.APPS) }
            DimDivider()
            NavRow(
                "关键词（当前 ${kwList.size} 个）",
                kwList.take(8).joinToString("、") +
                    if (kwList.size > 8) "…" else "（控件层和 OCR 层共用这套词）",
                null
            ) { onNavigate(Screen.KEYWORDS) }
            DimDivider()
            NavRow(
                "运行日志",
                "看命中了什么、有没有点成功",
                "${logs.size} 条"
            ) { onNavigate(Screen.LOGS) }
            DimDivider()
            NavRow(
                "备份与恢复",
                "关键词、拦截域名、应用名单导出成 JSON",
                null
            ) { onNavigate(Screen.BACKUP) }
        }

        Text(
            "三层都在跑：无障碍控件匹配（主力）、按需 OCR 视觉兜底、本地 DNS 域名拦截。截图和界面数据不上传，DNS 层只向上游发查询。",
            style = MaterialTheme.typography.bodySmall,
            color = TextDim
        )
    }
}

@Composable
private fun StatBlock(label: String, value: String, modifier: Modifier) {
    Column(
        modifier = modifier
            .background(CardDark2, RoundedCornerShape(12.dp))
            .padding(vertical = 10.dp, horizontal = 12.dp)
    ) {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(2.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = TextDim)
    }
}

private fun formatTime(ts: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ts))
