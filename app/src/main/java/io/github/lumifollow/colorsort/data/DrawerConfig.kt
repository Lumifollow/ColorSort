package io.github.lumifollow.colorsort.data

/**
 * 一条抽屉分类规则（alias / title / packages）。
 * alias 与 title 非空白，packages 为去除空白后的包名列表。
 */
data class ColorSortRule(
    val alias: String,
    val title: String,
    val packages: List<String> = emptyList()
) {
    fun isEmpty(): Boolean = alias.isBlank() || title.isBlank()
}

/**
 * config_json 的内存模型。
 *
 * 派生索引（重复键以后写为准，保持首次出现顺序）：
 *  - packageToCategory: 包名 -> alias
 *  - categoryTitles   : alias -> title
 *  - categoryPackages : alias -> packages
 *
 * categoryOrder 是「记忆当前抽屉顺序」保存下来的 alias -> 分类顺序值；
 * 非空时 hook 直接按它排序分类，不再每次重启桌面都读取桌面侧顺序数据。
 * 备份导出/恢复都随 config_json 一起走。
 */
data class DrawerConfig(
    val categories: List<ColorSortRule> = emptyList(),
    val categoryOrder: Map<String, Int> = emptyMap()
) {

    val packageToCategory: Map<String, String> = LinkedHashMap<String, String>().apply {
        categories.forEach { category ->
            category.packages.forEach { packageName -> put(packageName, category.alias) }
        }
    }

    val categoryTitles: Map<String, String> = LinkedHashMap<String, String>().apply {
        categories.forEach { put(it.alias, it.title) }
    }

    val categoryPackages: Map<String, List<String>> = LinkedHashMap<String, List<String>>().apply {
        categories.forEach { put(it.alias, it.packages) }
    }

    val isEmpty: Boolean get() = categories.isEmpty()

    /** 清洗规则：trim、去空包名、packages 去重、丢弃空 alias/title；顺序记忆保留有效 alias。 */
    fun normalized(): DrawerConfig {
        val cleanOrder = LinkedHashMap<String, Int>()
        categoryOrder.forEach { (alias, order) ->
            val trimmed = alias.trim()
            if (trimmed.isNotEmpty()) cleanOrder[trimmed] = order
        }
        return DrawerConfig(
            categories = categories.mapNotNull { category ->
                val alias = category.alias.trim()
                val title = category.title.trim()
                if (alias.isEmpty() || title.isEmpty()) {
                    null
                } else {
                    ColorSortRule(
                        alias = alias,
                        title = title,
                        packages = category.packages
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .distinct()
                    )
                }
            },
            categoryOrder = cleanOrder
        )
    }

    /** 先从所有分类移除该包名，再追加到目标分类末尾。 */
    fun assignPackage(packageName: String, targetAlias: String): DrawerConfig {
        val normalizedPackage = packageName.trim()
        if (normalizedPackage.isEmpty()) return this
        val updated = categories.map { category ->
            category.copy(packages = category.packages.filter { it != normalizedPackage })
        }.toMutableList()
        val targetIndex = updated.indexOfFirst { it.alias == targetAlias }
        if (targetIndex >= 0) {
            val target = updated[targetIndex]
            updated[targetIndex] = target.copy(
                packages = (target.packages + normalizedPackage).distinct()
            )
        }
        return copy(categories = updated)
    }

    companion object {
        val EMPTY = DrawerConfig(emptyList())
    }
}
