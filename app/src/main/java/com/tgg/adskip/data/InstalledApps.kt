package com.tgg.adskip.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

object InstalledApps {

    fun load(context: Context): List<AppInfo> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val result = ArrayList<AppInfo>()
        val list = try {
            pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        } catch (t: Throwable) {
            emptyList()
        }
        for (r in list) {
            val ai = r.activityInfo?.applicationInfo ?: continue
            val pkg = ai.packageName
            if (pkg == context.packageName) continue
            val label = runCatching { ai.loadLabel(pm).toString() }.getOrNull()
                ?.takeIf { it.isNotBlank() } ?: pkg
            result.add(AppInfo(label, pkg, ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0))
        }
        return result.distinctBy { it.packageName }.sortedBy { it.label.lowercase() }
    }

    fun labelOf(context: Context, pkg: String): String {
        val pm = context.packageManager
        return runCatching {
            pm.getApplicationInfo(pkg, 0).let { pm.getApplicationLabel(it).toString() }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: pkg
    }
}
