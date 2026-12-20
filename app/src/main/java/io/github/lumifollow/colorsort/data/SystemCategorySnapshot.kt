package io.github.lumifollow.colorsort.data

/**
 * system_category_json 的内存模型。每个分类结构为：
 *   {"alias": "...", "packages": [...], "apps": [{"package": "...", "title": "..."}]}
 * 读取规则：
 *  1. packages：alias 或 packages 为空时跳过；alias=="other" 时剔除其它分类已占用的包名；
 *  2. apps：仅收录 package 与 title 均非空的条目。
 */
data class SystemCategoryApp(
    val packageName: String,
    val title: String = ""
)

data class SystemCategoryEntry(
    val alias: String,
    val packages: List<String> = emptyList(),
    val apps: List<SystemCategoryApp> = emptyList()
)

data class SystemCategorySnapshot(
    val categories: List<SystemCategoryEntry> = emptyList()
) {

    /** alias -> 包名（去重，已归一化 "other"）。 */
    val packagesByAlias: Map<String, List<String>> = LinkedHashMap<String, List<String>>().apply {
        val specific = categories
            .filter { it.alias != PrefsContract.ALIAS_OTHER && it.alias != PrefsContract.ALIAS_SUGGESTION }
            .flatMap { it.packages }
            .toSet()

        categories.forEach { entry ->
            val distinct = entry.packages.distinct()
            put(
                entry.alias,
                if (entry.alias == PrefsContract.ALIAS_OTHER) distinct.filter { it !in specific } else distinct
            )
        }
    }

    /** package -> 系统应用名（后写覆盖前写）。 */
    val appTitles: Map<String, String> = LinkedHashMap<String, String>().apply {
        categories.forEach { entry ->
            entry.apps.forEach { app -> put(app.packageName, app.title) }
        }
    }

    val allPackages: Set<String> = categories.flatMap { it.packages }.toSet()

    val isEmpty: Boolean get() = categories.isEmpty()

    companion object {
        val EMPTY = SystemCategorySnapshot(emptyList())
    }
}

object SystemCategorySnapshotCodec {

    const val KEY_CATEGORIES = "categories"
    const val KEY_ALIAS = "alias"
    const val KEY_PACKAGES = "packages"
    const val KEY_APPS = "apps"
    const val KEY_APP_PACKAGE = "package"
    const val KEY_APP_TITLE = "title"

    data class DecodeResult(
        val snapshot: SystemCategorySnapshot,
        val error: String? = null,
        val skippedEntries: Int = 0,
        val skippedApps: Int = 0
    )

    fun decodeSnapshot(json: String?): SystemCategorySnapshot = decode(json).snapshot

    fun decode(json: String?): DecodeResult {
        if (json.isNullOrBlank()) return DecodeResult(SystemCategorySnapshot.EMPTY)

        val root = try {
            Json.parse(json)
        } catch (t: Throwable) {
            return DecodeResult(
                SystemCategorySnapshot.EMPTY,
                error = "${t.javaClass.simpleName}: ${t.message}"
            )
        }

        val rootMap = Json.obj(root) ?: return DecodeResult(
            SystemCategorySnapshot.EMPTY,
            error = "root is not a JSON object"
        )

        val rawCategories = Json.arr(rootMap[KEY_CATEGORIES]) ?: emptyList()
        val entries = ArrayList<SystemCategoryEntry>(rawCategories.size)
        var skippedEntries = 0
        var skippedApps = 0

        rawCategories.forEach categoryLoop@ { item ->
            val categoryMap = Json.obj(item)
            val alias = (Json.str(categoryMap?.get(KEY_ALIAS)) ?: "").trim()

            // alias 空白时跳过（快照中 packages 与 apps 均不可用）
            if (categoryMap == null || alias.isEmpty()) {
                skippedEntries++
                return@categoryLoop
            }

            val packages = ArrayList<String>()
            when (val rawPackages = categoryMap[KEY_PACKAGES]) {
                is List<*> -> rawPackages.forEach { element ->
                    val text = when (element) {
                        null -> ""
                        is String -> element
                        else -> element.toString()
                    }.trim()
                    if (text.isNotEmpty()) packages.add(text)
                }
                else -> Unit
            }

            val apps = ArrayList<SystemCategoryApp>()
            val rawApps = categoryMap[KEY_APPS]
            if (rawApps is List<*>) {
                rawApps.forEach appLoop@ { element ->
                    val appMap = Json.obj(element)
                    val packageName = (Json.str(appMap?.get(KEY_APP_PACKAGE)) ?: "").trim()
                    if (appMap == null || packageName.isEmpty()) {
                        skippedApps++
                        return@appLoop
                    }
                    apps.add(
                        SystemCategoryApp(
                            packageName = packageName,
                            title = (Json.str(appMap[KEY_APP_TITLE]) ?: "").trim()
                        )
                    )
                }
            }

            entries.add(SystemCategoryEntry(alias = alias, packages = packages, apps = apps))
        }

        return DecodeResult(
            snapshot = SystemCategorySnapshot(entries),
            skippedEntries = skippedEntries,
            skippedApps = skippedApps
        )
    }

    fun encode(snapshot: SystemCategorySnapshot, pretty: Boolean = true): String {
        val categoryList = ArrayList<Any?>(snapshot.categories.size)
        snapshot.categories.forEach { entry ->
            val packages = ArrayList<Any?>(entry.packages.size)
            entry.packages.forEach { packages.add(it) }

            val apps = ArrayList<Any?>(entry.apps.size)
            entry.apps.forEach { app ->
                val appMap = LinkedHashMap<String, Any?>()
                appMap[KEY_APP_PACKAGE] = app.packageName
                appMap[KEY_APP_TITLE] = app.title
                apps.add(appMap)
            }

            val map = LinkedHashMap<String, Any?>()
            map[KEY_ALIAS] = entry.alias
            map[KEY_PACKAGES] = packages
            map[KEY_APPS] = apps
            categoryList.add(map)
        }

        val root = LinkedHashMap<String, Any?>()
        root[KEY_CATEGORIES] = categoryList
        return Json.write(root, pretty)
    }
}
