package com.tgg.adskip.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

val BrandBlue = Color(0xFF3D6BFF)
val BrandBlueDim = Color(0xFF27335C)
val BgDark = Color(0xFF0E1015)
val CardDark = Color(0xFF181B22)
val CardDark2 = Color(0xFF1F232C)
val TextDim = Color(0xFF8B93A7)
val Success = Color(0xFF35C77B)
val Warn = Color(0xFFF0A03C)

private val scheme = darkColorScheme(
    primary = BrandBlue,
    onPrimary = Color.White,
    primaryContainer = BrandBlueDim,
    onPrimaryContainer = Color(0xFFD5DEFF),
    background = BgDark,
    onBackground = Color(0xFFE8EBF2),
    surface = CardDark,
    onSurface = Color(0xFFE8EBF2),
    surfaceVariant = CardDark2,
    onSurfaceVariant = TextDim,
    secondary = Success,
    tertiary = Warn
)

@Composable
fun TggTheme(content: @Composable () -> Unit) {
    // 没有 Surface 包裹时 LocalContentColor 是 Color.Black，
    // 深色背景上所有"未指定颜色"的文字都会黑到看不见——应用名/关键词就是这么消失的。
    MaterialTheme(colorScheme = scheme) {
        Surface(color = BgDark, contentColor = scheme.onBackground) {
            content()
        }
    }
}

@Composable
fun PageBackground(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(BgDark)) {
        content()
    }
}
