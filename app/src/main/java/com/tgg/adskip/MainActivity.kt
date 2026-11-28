package com.tgg.adskip

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.content.ContextCompat
import com.tgg.adskip.data.LogStore
import com.tgg.adskip.data.Prefs
import com.tgg.adskip.ui.AppRoot
import com.tgg.adskip.ui.TggTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        LogStore.init(this)

        // 视觉兜底是前台服务，Android 13+ 需要通知权限才能看到常驻通知
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001) }
        }

        setContent {
            TggTheme {
                AppRoot()
            }
        }
    }
}
