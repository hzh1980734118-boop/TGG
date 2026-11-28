package com.tgg.adskip.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.tgg.adskip.data.AppInfo
import com.tgg.adskip.data.InstalledApps
import com.tgg.adskip.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun AppListScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val apps by produceState(initialValue = emptyList<AppInfo>(), key1 = ctx) {
        value = withContext(Dispatchers.IO) { InstalledApps.load(ctx) }
    }
    var query by remember { mutableStateOf("") }
    var showSystem by remember { mutableStateOf(false) }
    val overrides = remember { mutableStateMapOf<String, Boolean>() }

    val filtered = remember(apps, query, showSystem) {
        apps.filter { app ->
            (showSystem || !app.isSystem) &&
                (query.isBlank() ||
                    app.label.contains(query, ignoreCase = true) ||
                    app.packageName.contains(query, ignoreCase = true))
        }
    }

    Column(Modifier.fillMaxSize().background(BgDark)) {
        PageHeader(
            "应用策略",
            if (Prefs.whitelistOnly) {
                "严格白名单：只处理你勾选的 App，没勾选的都不处理。"
            } else {
                "默认全部生效：关掉哪个，哪个就不处理。"
            },
            onBack
        )

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            placeholder = { Text("搜索应用名或包名") }
        )

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("系统应用", style = MaterialTheme.typography.labelSmall, color = TextDim)
            Switch(
                checked = showSystem,
                onCheckedChange = { showSystem = it },
                modifier = Modifier.padding(start = 6.dp)
            )
            Spacer(Modifier.weight(1f))
            TextButton(onClick = {
                val list = filtered.map { it.packageName }
                Prefs.setAllEnabled(list, true)
                list.forEach { overrides[it] = true }
            }) { Text("全部开启", color = BrandBlue) }
            TextButton(onClick = {
                val list = filtered.map { it.packageName }
                Prefs.setAllEnabled(list, false)
                list.forEach { overrides[it] = false }
            }) { Text("全部关闭", color = Warn) }
        }

        LazyColumn(Modifier.weight(1f)) {
            items(filtered, key = { it.packageName }) { app ->
                val checked = overrides[app.packageName] ?: Prefs.isAppEnabled(app.packageName)
                AppRow(app, checked) { v ->
                    overrides[app.packageName] = v
                    Prefs.setAppEnabled(app.packageName, v)
                }
                HorizontalDivider(color = CardDark2, thickness = 0.5.dp)
            }
            item {
                Text(
                    "共 ${filtered.size} 个应用",
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = TextDim
                )
            }
        }
    }
}

@Composable
private fun AppRow(app: AppInfo, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppIcon(label = app.label, pkg = app.packageName)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                app.label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(1.dp))
            Text(
                app.packageName,
                style = MaterialTheme.typography.labelSmall,
                color = TextDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun AppIcon(label: String, pkg: String) {
    val ctx = LocalContext.current
    val icon by produceState<ImageBitmap?>(initialValue = null, key1 = pkg) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                ctx.packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap()
            }.getOrNull()
        }
    }
    val bmp = icon
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = null,
            modifier = Modifier.size(38.dp).clip(RoundedCornerShape(10.dp))
        )
    } else {
        Box(
            Modifier.size(38.dp).background(CardDark2, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                label.take(1),
                color = BrandBlue,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
