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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tgg.adskip.data.Prefs

@Composable
fun KeywordScreen(onBack: () -> Unit) {
    var keywords by remember { mutableStateOf(Prefs.keywords) }
    var input by remember { mutableStateOf("") }
    var hint by remember { mutableStateOf("") }

    Column(Modifier.fillMaxSize().background(BgDark)) {
        PageHeader(
            "关键词 · 当前 ${keywords.size} 个",
            "控件层按文字匹配、视觉层按 OCR 结果匹配，两层共用这套词。纯字母/符号（如 X、×）只做整串匹配，不会误伤「1.0X」这类倍速按钮。",
            onBack
        )

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it; hint = "" },
                modifier = Modifier.weight(1f),
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                placeholder = { Text("例如：跳过 6s") }
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = {
                if (input.isBlank()) {
                    hint = "不能为空"
                } else if (Prefs.addKeyword(input)) {
                    keywords = Prefs.keywords
                    input = ""
                    hint = ""
                } else {
                    hint = "已存在，或超过 12 个字符"
                }
            }, shape = RoundedCornerShape(12.dp)) {
                Text("添加")
            }
        }
        if (hint.isNotEmpty()) {
            Text(
                hint,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelSmall,
                color = Warn
            )
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("${keywords.size} 个关键词", style = MaterialTheme.typography.labelMedium, color = TextDim)
            OutlinedButton(onClick = {
                Prefs.resetKeywords()
                keywords = Prefs.keywords
            }, shape = RoundedCornerShape(12.dp)) {
                Text("恢复默认")
            }
        }

        LazyColumn(Modifier.weight(1f)) {
            items(keywords, key = { it }) { kw ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(kw, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    androidx.compose.material3.TextButton(onClick = {
                        Prefs.removeKeyword(kw)
                        keywords = Prefs.keywords
                    }) {
                        Text("移除", color = Warn)
                    }
                }
                HorizontalDivider(color = CardDark2, thickness = 0.5.dp)
            }
        }
    }
}
