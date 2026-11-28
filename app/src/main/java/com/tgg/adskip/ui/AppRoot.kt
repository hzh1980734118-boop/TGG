package com.tgg.adskip.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

enum class Screen {
    HOME, APPS, KEYWORDS, LOGS, DNS, BACKUP
}

@Composable
fun AppRoot() {
    var screen by remember { mutableStateOf(Screen.HOME) }

    BackHandler(enabled = screen != Screen.HOME) { screen = Screen.HOME }

    when (screen) {
        Screen.HOME -> HomeScreen(onNavigate = { screen = it })
        Screen.APPS -> AppListScreen(onBack = { screen = Screen.HOME })
        Screen.KEYWORDS -> KeywordScreen(onBack = { screen = Screen.HOME })
        Screen.LOGS -> LogScreen(onBack = { screen = Screen.HOME })
        Screen.DNS -> DnsScreen(onBack = { screen = Screen.HOME })
        Screen.BACKUP -> BackupScreen(onBack = { screen = Screen.HOME })
    }
}
