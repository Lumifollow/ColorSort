package io.github.lumifollow.colorsort.data

/**
 * baseline_packages_json 编解码器：紧凑 JSON 数组，保存开启自动归类时的已安装包名。
 * 包名不在 baseline 集合内的应用视为新装应用，自动归入 other。
 */
object BaselinePackagesCodec {

    fun decodePackages(json: String?): Set<String> {
        if (json.isNullOrBlank()) return emptySet()
        val root = try {
            Json.parse(json)
        } catch (t: Throwable) {
            return emptySet()
        }
        val array = Json.arr(root) ?: return emptySet()
        val result = LinkedHashSet<String>(array.size)
        array.forEach { element ->
            val text = when (element) {
                null -> ""
                is String -> element
                else -> element.toString()
            }.trim()
            if (text.isNotEmpty()) result.add(text)
        }
        return result
    }

    /** 去重并排序后紧凑输出。 */
    fun encodePackages(packages: Collection<String>): String {
        val list = ArrayList<Any?>(packages.size)
        packages.map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
            .forEach { list.add(it) }
        return Json.write(list, pretty = false)
    }
}
