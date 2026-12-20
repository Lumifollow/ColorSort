package io.github.lumifollow.colorsort.model

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.core.graphics.drawable.toBitmap

/** 命中 STK 包名或 SIM 工具包类标签时隐藏。 */
private fun isHiddenFromDrawerPicker(label: String, packageName: String): Boolean {
    val normalizedLabel = label
        .lowercase()
        .replace(" ", "")

    return packageName in HIDDEN_DRAWER_PICKER_PACKAGES ||
            normalizedLabel == "simtoolkit" ||
            normalizedLabel == "sim工具包" ||
            normalizedLabel.startsWith("sim卡") && normalizedLabel.endsWith("工具包")
}

/** 查询桌面 Launcher 入口，按标签排序返回可选应用；异常返回空列表。 */
fun loadInstalledApps(context: Context, loadIcons: Boolean = true): List<InstalledApp> {
    val packageManager = context.packageManager

    return runCatching {
        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }

        packageManager.queryIntentActivities(
            launcherIntent,
            PackageManager.MATCH_ALL
        )
            .mapNotNull { resolveInfo ->
                val activityInfo = resolveInfo.activityInfo ?: return@mapNotNull null
                val packageName = activityInfo.packageName ?: return@mapNotNull null
                val label = resolveInfo.loadLabel(packageManager).toString()

                if (isHiddenFromDrawerPicker(label, packageName)) {
                    return@mapNotNull null
                }

                InstalledApp(
                    label = label,
                    packageName = packageName,
                    componentName = "${activityInfo.packageName}/${activityInfo.name}",
                    icon = if (loadIcons) {
                        runCatching {
                            resolveInfo.loadIcon(packageManager).toBitmap(
                                width = 96,
                                height = 96
                            )
                        }.getOrNull()
                    } else {
                        null
                    }
                )
            }
            .distinctBy { it.componentName }
            .sortedWith(
                compareBy<InstalledApp> { it.label.lowercase() }
                    .thenBy { it.packageName }
            )
    }.getOrElse {
        emptyList()
    }
}

/** 按指定包名顺序构造条目；label 优先使用 titleOverrides，异常条目跳过。 */
fun loadAppsForPackages(
    context: Context,
    packageNames: Set<String>,
    titleOverrides: Map<String, String>,
    loadIcons: Boolean = true
): List<InstalledApp> {
    if (packageNames.isEmpty()) {
        return emptyList()
    }

    val packageManager = context.packageManager

    return packageNames.mapNotNull { packageName ->
        runCatching {
            val appInfo = packageManager.getApplicationInfo(
                packageName,
                PackageManager.MATCH_ALL
            )
            val label = titleOverrides[packageName]
                ?: appInfo.loadLabel(packageManager).toString()

            if (isHiddenFromDrawerPicker(label, packageName)) {
                return@mapNotNull null
            }

            InstalledApp(
                label = label,
                packageName = packageName,
                componentName = packageName,
                icon = if (loadIcons) {
                    runCatching {
                        appInfo.loadIcon(packageManager).toBitmap(
                            width = 96,
                            height = 96
                        )
                    }.getOrNull()
                } else {
                    null
                }
            )
        }.getOrNull()
    }.sortedWith(
        compareBy<InstalledApp> { it.label.lowercase() }
            .thenBy { it.packageName }
    )
}


/** 为缺少图标的条目补齐 96px 图标（在 IO 线程调用）。 */
fun loadMissingIcons(context: Context, apps: List<InstalledApp>): List<InstalledApp> {
    val packageManager = context.packageManager
    return apps.map { app ->
        if (app.icon != null) app else app.copy(icon = loadAppIcon(packageManager, app))
    }
}

private fun loadAppIcon(packageManager: PackageManager, app: InstalledApp): Bitmap? {
    val component = ComponentName.unflattenFromString(app.componentName)
    val drawable = runCatching {
        if (component != null) packageManager.getActivityIcon(component)
        else packageManager.getApplicationIcon(app.packageName)
    }.getOrNull() ?: runCatching {
        packageManager.getApplicationIcon(app.packageName)
    }.getOrNull()
    return runCatching { drawable?.toBitmap(width = 96, height = 96) }.getOrNull()
}
