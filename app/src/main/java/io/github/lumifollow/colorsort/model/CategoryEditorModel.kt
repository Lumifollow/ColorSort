package io.github.lumifollow.colorsort.model

import android.graphics.Bitmap
import io.github.lumifollow.colorsort.data.ColorSortRule
import io.github.lumifollow.colorsort.data.DrawerConfig
import java.util.Locale

/** 可编辑分类（alias / title / packages / 是否系统分类）。 */
data class EditableCategory(
    val alias: String,
    val title: String,
    val packages: List<String>,
    val nativePackages: List<String> = emptyList(),
    val isSystem: Boolean = false
)

/** 14 条系统分类模板。 */
val OFFICIAL_CATEGORIES: List<EditableCategory> = listOf(
    EditableCategory("communicate", "社交通讯", emptyList(), isSystem = true),
    EditableCategory("tools", "工具", emptyList(), isSystem = true),
    EditableCategory("photos", "拍摄美化", emptyList(), isSystem = true),
    EditableCategory("entertainment", "影音娱乐", emptyList(), isSystem = true),
    EditableCategory("shopping", "购物与美食", emptyList(), isSystem = true),
    EditableCategory("games", "游戏", emptyList(), isSystem = true),
    EditableCategory("travel", "旅游出行", emptyList(), isSystem = true),
    EditableCategory("health", "生活与健康", emptyList(), isSystem = true),
    EditableCategory("work", "办公", emptyList(), isSystem = true),
    EditableCategory("finance", "金融", emptyList(), isSystem = true),
    EditableCategory("education", "教育学习", emptyList(), isSystem = true),
    EditableCategory("read", "资讯阅读", emptyList(), isSystem = true),
    EditableCategory("carrier", "运营服务", emptyList(), isSystem = true),
    EditableCategory("other", "其他", emptyList(), isSystem = true)
)

/** 官方分类 alias 集合。 */
val OFFICIAL_CATEGORY_ALIASES: Set<String> = OFFICIAL_CATEGORIES
    .map { it.alias }
    .toSet()

/** 分类标签拼接分隔符。 */
const val CATEGORY_LABEL_SEPARATOR = "、"

/** 未分类筛选标签。 */
const val UNCATEGORIZED_FILTER_LABEL = "未分类"

/** 应用选择器中隐藏的 SIM 工具包包名。 */
val HIDDEN_DRAWER_PICKER_PACKAGES: Set<String> = setOf(
    "com.android.stk",
    "com.android.stk2",
    "com.coloros.stk",
    "com.coloros.stk2",
    "com.oplus.stk",
    "com.oplus.stk2"
)

/** 应用选择器条目。 */
data class InstalledApp(
    val label: String,
    val packageName: String,
    val componentName: String,
    /** 图标可延迟加载：首屏先展示列表与分类，图标在后台补齐。 */
    val icon: Bitmap? = null
)

/** 将配置按「自定义分类在前 + 官方分类在后」展开为可编辑列表。 */
fun DrawerConfig.toEditableCategories(
    systemCategoryPackages: Map<String, List<String>> = emptyMap()
): List<EditableCategory> {
    val officialByAlias = OFFICIAL_CATEGORIES.associateBy { it.alias }
    val configuredByAlias = categories.associateBy { it.alias }

    /*
     *  - 配置为空（首次使用 / 恢复默认）→ 展开全部 14 个系统预设分类；
     *  - 配置非空 → 只展开配置里实际存在的分类，已删除的预设分类不会补回。
     */
    val orderedAliases = if (categories.isEmpty()) {
        OFFICIAL_CATEGORIES.map { it.alias }
    } else {
        buildList {
            addAll(categories.map { it.alias }.filter { it !in OFFICIAL_CATEGORY_ALIASES })
            addAll(OFFICIAL_CATEGORIES.map { it.alias }.filter { it in configuredByAlias })
        }
    }.filter { it.isNotBlank() && it != "others" && it != "suggestion" }.distinct()

    return orderedAliases.mapNotNull { alias ->
        val configured = configuredByAlias[alias]
        val official = officialByAlias[alias]

        when {
            official != null -> official.copy(
                packages = configured?.packages.orEmpty(),
                nativePackages = systemCategoryPackages[alias].orEmpty()
            )

            configured != null -> EditableCategory(
                alias = configured.alias,
                title = configured.title,
                packages = configured.packages,
                nativePackages = systemCategoryPackages[alias].orEmpty()
            )

            else -> null
        }
    }
}

/** 显式包名 -> 分类 alias（后写覆盖前写）。 */
fun List<EditableCategory>.explicitPackageToCategory(): Map<String, String> =
    flatMap { category ->
        category.packages.map { packageName ->
            packageName to category.alias
        }
    }.toMap()

/** 合并原生包、other 自动包与显式包，去重并仅保留已安装包。 */
fun EditableCategory.effectivePackages(
    explicitPackageToCategory: Map<String, String>,
    autoOtherPackages: Set<String>,
    installedPackageNames: Set<String>
): List<String> {
    val nativePackagesForDisplay = if (alias == "suggestion") {
        emptyList()
    } else {
        nativePackages
    }

    val nativePackagesStillHere = nativePackagesForDisplay.filter { packageName ->
        explicitPackageToCategory[packageName] == null ||
                explicitPackageToCategory[packageName] == alias
    }

    val automaticPackages = if (alias == "other") {
        autoOtherPackages
    } else {
        emptySet()
    }

    return (nativePackagesStillHere + automaticPackages + packages)
        .distinct()
        .filter { it in installedPackageNames }
}

/** 统计已显示与未显示条目合计的有效应用数。 */
fun EditableCategory.effectiveAppCount(
    explicitPackageToCategory: Map<String, String>,
    autoOtherPackages: Set<String>,
    installedPackageNames: Set<String>,
    displayApps: List<InstalledApp>
): Int {
    val effectivePackageSet = effectivePackages(
        explicitPackageToCategory,
        autoOtherPackages,
        installedPackageNames
    ).toSet()

    val displayedCount = displayApps.count {
        it.packageName in effectivePackageSet
    }
    val displayedPackageNames = displayApps
        .map { it.packageName }
        .toSet()
    val undisplayedCount = effectivePackageSet.count {
        it !in displayedPackageNames
    }

    return displayedCount + undisplayedCount
}

/** 由标题生成未占用的唯一 alias（冲突时追加 _N）。 */
fun generateUniqueCategoryAlias(
    title: String,
    categories: List<EditableCategory>,
    editingIndex: Int?
): String {
    val usedAliases = categories
        .withIndex()
        .filter { (index, _) -> index != editingIndex }
        .map { (_, category) -> category.alias }
        .toSet()
    val base = title.toAliasBase()

    if (base !in usedAliases) {
        return base
    }

    var suffix = 2
    while ("${base}_$suffix" in usedAliases) {
        suffix += 1
    }

    return "${base}_$suffix"
}

/** 将小写化标题规整为 a-z0-9/下划线的 alias 基名。 */
fun String.toAliasBase(): String {
    val normalized = lowercase(Locale.ROOT)
        .map { char ->
            when {
                char in 'a'..'z' || char in '0'..'9' -> char
                else -> '_'
            }
        }
        .joinToString("")
        .replace(Regex("_+"), "_")
        .trim('_')

    return when {
        normalized.isBlank() -> "custom"
        normalized.first().isDigit() -> "c_$normalized"
        else -> normalized
    }
}

/**
 * 「0 应用分类」自动清理：把有效应用数为 0 的分类直接从列表里剔除。
 *
 * 判定与 UI 的 effectiveAppCount 同源（见 [effectivePackages]）：
 * 显式包名 ∪ 系统快照原生包名 ∪ other 自动归类包名，再按已安装包名过滤；结果为空即视为 0 应用。
 *
 * 防御点：
 *  - [installedPackageNames] 为空（装机列表尚未加载/读取失败）时**不清理**，避免把全部分类误删；
 *  - [alwaysKeepAliases] 默认保留 `other`：它承载「新应用默认进其他」的落点，删了会让新装应用无处可归；
 *  - 纯内存计算，不触碰 prefs / PackageManager，调用方负责决定是否落库。
 */
fun List<EditableCategory>.pruneEmptyCategories(
    installedPackageNames: Set<String>,
    autoOtherPackages: Set<String> = emptySet(),
    alwaysKeepAliases: Set<String> = setOf("other")
): List<EditableCategory> {
    if (installedPackageNames.isEmpty()) return this
    val explicitMap = explicitPackageToCategory()
    return filter { category ->
        category.alias in alwaysKeepAliases ||
            category.effectivePackages(explicitMap, autoOtherPackages, installedPackageNames).isNotEmpty()
    }
}

/** trim 并清洗包名后转回 DrawerConfig；categoryOrder 原样带入。 */
fun List<EditableCategory>.toDrawerConfig(
    categoryOrder: Map<String, Int> = emptyMap()
): DrawerConfig {
    return DrawerConfig(
        categories = map {
            ColorSortRule(
                alias = it.alias.trim(),
                title = it.title.trim(),
                packages = it.packages.map(String::trim).filter(String::isNotBlank).distinct()
            )
        },
        categoryOrder = categoryOrder
    )
}

/** 先从全部分类移除包名，再追加到目标分类。 */
fun MutableList<EditableCategory>.assignPackageToCategory(
    targetIndex: Int,
    packageName: String
) {
    val normalizedPackage = packageName.trim()
    if (normalizedPackage.isBlank()) return

    for (index in indices) {
        val category = this[index]
        val packages = category.packages.filter { it != normalizedPackage }
        this[index] = category.copy(packages = packages)
    }

    val target = this[targetIndex]
    this[targetIndex] = target.copy(
        packages = (target.packages + normalizedPackage).distinct()
    )
}
