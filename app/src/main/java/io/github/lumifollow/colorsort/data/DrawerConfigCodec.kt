package io.github.lumifollow.colorsort.data

/**
 * config_json 编解码器。
 *
 * 解码规则：
 *  1. json 为 null/空白           -> EMPTY；
 *  2. 顶层不是对象 / 无 categories -> EMPTY；
 *  3. categories 中非对象元素      -> 跳过并计入 report；
 *  4. alias 或 title trim 后为空   -> 丢弃该分类；
 *  5. packages 元素 trim 后为空    -> 丢弃该包名；
 *  6. 解析异常                     -> EMPTY，错误计入 report。
 *
 * 编码：字段顺序固定 alias -> title -> packages，缩进 2 空格，UTF-8 原样输出。
 * 根节点可选 category_order（alias -> 分类顺序值），非空时才输出，用于记忆抽屉分类顺序。
 */
object DrawerConfigCodec {

    const val KEY_CATEGORIES = "categories"
    const val KEY_CATEGORY_ORDER = "category_order"
    const val KEY_ALIAS = "alias"
    const val KEY_TITLE = "title"
    const val KEY_PACKAGES = "packages"

    /** 空配置的占位 JSON。 */
    val EMPTY_JSON: String = encode(DrawerConfig.EMPTY, pretty = true)

    data class ParseReport(
        val inputLength: Int = 0,
        val error: String? = null,
        val droppedCategories: List<String> = emptyList(),
        val droppedPackages: Int = 0,
        val malformedPackages: Int = 0,
        val nonObjectCategories: Int = 0,
        val unknownRootKeys: List<String> = emptyList(),
        val unknownCategoryKeys: List<String> = emptyList()
    ) {
        /** true 表示本次解码没有丢弃任何数据，可用于导出前的自检。 */
        val lossless: Boolean
            get() = error == null &&
                droppedCategories.isEmpty() &&
                droppedPackages == 0 &&
                malformedPackages == 0 &&
                nonObjectCategories == 0
    }

    data class DecodeResult(
        val config: DrawerConfig,
        val report: ParseReport
    )

    fun decodeConfig(json: String?): DrawerConfig = decode(json).config

    fun decode(json: String?): DecodeResult {
        if (json.isNullOrBlank()) {
            return DecodeResult(DrawerConfig.EMPTY, ParseReport(inputLength = json?.length ?: 0))
        }

        val root = try {
            Json.parse(json)
        } catch (t: Throwable) {
            return DecodeResult(
                DrawerConfig.EMPTY,
                ParseReport(
                    inputLength = json.length,
                    error = "${t.javaClass.simpleName}: ${t.message}"
                )
            )
        }

        val rootMap = Json.obj(root) ?: return DecodeResult(
            DrawerConfig.EMPTY,
            ParseReport(inputLength = json.length, error = "root is not a JSON object")
        )

        val rawCategories = rootMap[KEY_CATEGORIES]
        val categoryList = Json.arr(rawCategories) ?: emptyList()

        val categories = ArrayList<ColorSortRule>(categoryList.size)
        val droppedCategories = ArrayList<String>()
        val unknownRootKeys = rootMap.keys.filter { it != KEY_CATEGORIES && it != KEY_CATEGORY_ORDER }
        val unknownCategoryKeys = LinkedHashSet<String>()
        val categoryOrder = LinkedHashMap<String, Int>()
        val rawOrder = Json.obj(rootMap[KEY_CATEGORY_ORDER])
        rawOrder?.forEach { (key, value) ->
            val alias = key.trim()
            val order = Json.long(value)
            if (alias.isNotEmpty() && order != null) {
                categoryOrder[alias] = order.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
            }
        }
        var droppedPackages = 0
        var malformedPackages = 0
        var nonObjectCategories = 0

        for ((index, item) in categoryList.withIndex()) {
            val categoryMap = Json.obj(item)
            if (categoryMap == null) {
                nonObjectCategories++
                continue
            }

            categoryMap.keys.forEach { key ->
                if (key != KEY_ALIAS && key != KEY_TITLE && key != KEY_PACKAGES) {
                    unknownCategoryKeys.add(key)
                }
            }

            val alias = (Json.str(categoryMap[KEY_ALIAS]) ?: "").trim()
            val title = (Json.str(categoryMap[KEY_TITLE]) ?: "").trim()

            val packages = ArrayList<String>()
            when (val rawPackages = categoryMap[KEY_PACKAGES]) {
                null -> Unit
                is List<*> -> rawPackages.forEach { element ->
                    // 字符串取值：null 视为空串，其余类型取 toString。
                    val text = when (element) {
                        null -> ""
                        is String -> element
                        else -> element.toString()
                    }.trim()
                    if (text.isEmpty()) droppedPackages++ else packages.add(text)
                }
                else -> malformedPackages++
            }

            if (alias.isEmpty() || title.isEmpty()) {
                droppedCategories.add("[$index] alias='$alias' title='$title'")
                continue
            }

            categories.add(ColorSortRule(alias = alias, title = title, packages = packages))
        }

        return DecodeResult(
            config = DrawerConfig(categories, categoryOrder),
            report = ParseReport(
                inputLength = json.length,
                droppedCategories = droppedCategories,
                droppedPackages = droppedPackages,
                malformedPackages = malformedPackages,
                nonObjectCategories = nonObjectCategories,
                unknownRootKeys = unknownRootKeys,
                unknownCategoryKeys = unknownCategoryKeys.toList()
            )
        )
    }

    /** 编码。pretty=true 时使用 2 空格缩进。 */
    fun encode(config: DrawerConfig, pretty: Boolean = true): String {
        val categoryList = ArrayList<Any?>(config.categories.size)
        config.categories.forEach { category ->
            val map = LinkedHashMap<String, Any?>()
            map[KEY_ALIAS] = category.alias
            map[KEY_TITLE] = category.title
            map[KEY_PACKAGES] = ArrayList<Any?>(category.packages)
            categoryList.add(map)
        }

        val root = LinkedHashMap<String, Any?>()
        root[KEY_CATEGORIES] = categoryList
        if (config.categoryOrder.isNotEmpty()) {
            val orderMap = LinkedHashMap<String, Any?>()
            config.categoryOrder.forEach { (alias, order) -> orderMap[alias] = order }
            root[KEY_CATEGORY_ORDER] = orderMap
        }
        return Json.write(root, pretty)
    }
}
