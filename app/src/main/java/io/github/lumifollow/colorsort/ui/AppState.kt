package io.github.lumifollow.colorsort.ui

import android.content.Context
import android.content.Intent
import io.github.lumifollow.colorsort.data.ConfigRepository
import io.github.lumifollow.colorsort.data.DrawerConfig
import io.github.lumifollow.colorsort.data.DrawerConfigCodec
import io.github.lumifollow.colorsort.data.SystemCategorySnapshot
import io.github.lumifollow.colorsort.model.CATEGORY_LABEL_SEPARATOR
import io.github.lumifollow.colorsort.model.EditableCategory
import io.github.lumifollow.colorsort.model.InstalledApp
import io.github.lumifollow.colorsort.model.effectivePackages
import io.github.lumifollow.colorsort.model.toDrawerConfig
import io.github.lumifollow.colorsort.model.toEditableCategories

/**
 * 桌面重启广播 action。
 *
 * 与 hook 侧 [io.github.lumifollow.colorsort.xposed.XposedLauncherRestart.ACTION_RESTART_LAUNCHER] 字面量一致，
 * 但那边是 internal，UI 侧不复用该常量以免可见性耦合，直接持有同一字面量并在此注释锚定。
 */
const val ACTION_RESTART_LAUNCHER = "io.github.lumifollow.colorsort.action.RESTART_LAUNCHER"

/** 目标桌面包名（LSPosed 作用域）。 */
const val LAUNCHER_PACKAGE = "com.android.launcher"

/**
 * 保存前校验：检查 alias 重复、空 alias/title 与空分类。
 *
 * @return null 表示通过；否则返回给用户看的错误文案。
 */
fun validateConfig(config: DrawerConfig): String? {
    val duplicateAliases = config.categories
        .groupingBy { it.alias }
        .eachCount()
        .filterValues { it > 1 }
        .keys
    if (duplicateAliases.isNotEmpty()) {
        return "分类内部标识重复：${duplicateAliases.joinToString()}"
    }
    if (config.categories.any { it.alias.isBlank() || it.title.isBlank() }) {
        return "分类名称和内部标识不能为空"
    }
    val json = DrawerConfigCodec.encode(config, pretty = true)
    val parsed = DrawerConfigCodec.decodeConfig(json)
    if (parsed.categories.isEmpty()) {
        return "配置解析失败或分类为空"
    }
    return null
}

/** 保存结果：把「校验失败」和「写库失败」在类型上分开，避免用 version=-1L 当哨兵。 */
sealed interface SaveOutcome {
    /** 校验通过并落库；[ok] 为回读校验结果。 */
    data class Written(val ok: Boolean, val version: Long) : SaveOutcome
    /** 校验未通过，未触达 prefs；[message] 直接可展示。 */
    data class Invalid(val message: String) : SaveOutcome
}

/**
 * 把编辑态（[EditableCategory] 列表）折叠回 [DrawerConfig] 并落库。
 *
 * 校验失败不写盘，返回 [SaveOutcome.Invalid]；写盘结果由 [SaveOutcome.Written.ok] 判定。
 */
fun ConfigRepository.saveEditable(categories: List<EditableCategory>): SaveOutcome {
    val config = categories.toDrawerConfig()
    validateConfig(config)?.let { return SaveOutcome.Invalid(it) }
    val r = saveConfig(config)
    return SaveOutcome.Written(ok = r.ok, version = r.version)
}

/**
 * 读取当前分类配置，转成可编辑模型。
 *
 * 系统快照里的 nativePackages 会一并带入，这样「未在配置里显式归类、
 * 但系统分类里已有归属」的应用也能在分类详情页看到。
 */
fun ConfigRepository.loadEditableCategories(): List<EditableCategory> {
    val config = config()
    val snapshot = systemCategorySnapshot()
    return config.toEditableCategories(snapshot.packagesByAlias)
}

/**
 * 发送「重启桌面」广播。
 *
 * 只发给 com.android.launcher，不 kill 其它进程；hook 侧收到后延迟 500ms 自杀进程由系统拉起。
 * 任何异常都被吞掉，返回 false 给 UI 提示，不允许影响模块自身进程。
 */
fun requestLauncherRestart(context: Context): Boolean = runCatching {
    context.sendBroadcast(
        Intent(ACTION_RESTART_LAUNCHER).setPackage(LAUNCHER_PACKAGE)
    )
    true
}.getOrDefault(false)

/** 与 hook 侧 [io.github.lumifollow.colorsort.xposed.XposedLauncherRestart.ACTION_CONFIG_CHANGED] 字面量一致。 */
const val ACTION_CONFIG_CHANGED = "io.github.lumifollow.colorsort.action.CONFIG_CHANGED"

/**
 * 通知 hook 侧立即刷新 prefs 快照（不杀桌面）。
 * 与 [requestLauncherRestart] 配合：先刷新让热读取立即生效，再按需重启桌面重建分类页。
 */
fun notifyConfigChanged(context: Context): Boolean = runCatching {
    context.sendBroadcast(
        Intent(ACTION_CONFIG_CHANGED).setPackage(LAUNCHER_PACKAGE)
    )
    true
}.getOrDefault(false)

/** 系统快照为空时的兜底展示。 */
fun SystemCategorySnapshot.summaryOrNull(): String? =
    if (isEmpty) null else "系统快照：${categories.size} 个分类"

/**
 * 自动归入 other 的新应用集合：开关关闭为空；开启时为 displayApps 中
 * 既不在装机基线、也没有被任何分类显式引用的包名。
 */
fun autoOtherPackages(
    autoNewAppsToOther: Boolean,
    displayApps: List<InstalledApp>,
    baselinePackages: Set<String>,
    explicitPackageToCategory: Map<String, String>
): Set<String> {
    if (!autoNewAppsToOther) return emptySet()
    return displayApps
        .map { it.packageName }
        .filter { packageName ->
            packageName !in baselinePackages &&
                packageName !in explicitPackageToCategory
        }
        .toSet()
}

/**
 * 包名 -> 所属分类标题串（多分类用 [CATEGORY_LABEL_SEPARATOR] 连接），
 * 为每个应用生成当前归属分类的标签。
 */
@Suppress("UNUSED_PARAMETER")
fun packageCategoryLabels(
    categories: List<EditableCategory>,
    explicitPackageToCategory: Map<String, String>,
    autoOtherPackages: Set<String>,
    installedPackageNames: Set<String>,
    displayApps: List<InstalledApp>
): Map<String, String> {
    val result = linkedMapOf<String, MutableList<String>>()

    categories.forEach { category ->
        category.effectivePackages(
            explicitPackageToCategory,
            autoOtherPackages,
            installedPackageNames
        ).forEach { packageName ->
            result.getOrPut(packageName) { mutableListOf() }
                .add(category.title)
        }
    }

    return result.mapValues { (_, titles) ->
        titles.distinct().joinToString(CATEGORY_LABEL_SEPARATOR)
    }
}
