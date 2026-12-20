package io.github.lumifollow.colorsort.data

/**
 * prefs 契约层。
 *
 * 定义 prefs 文件名与全部 key，类型固定：
 *   - config_version / system_category_version : Long（默认 -1L）
 *   - auto_new_apps_to_other / hide_empty_system_categories / debug_log_enabled : Boolean
 *   - config_json / system_category_json / baseline_packages_json : String（JSON 文本）
 */
object PrefsContract {

    /** prefs 文件名，落地为 shared_prefs/drawer_config.xml。 */
    const val FILE_NAME = "drawer_config"

    const val KEY_CONFIG_JSON = "config_json"
    const val KEY_CONFIG_VERSION = "config_version"
    const val KEY_SYSTEM_CATEGORY_JSON = "system_category_json"
    const val KEY_SYSTEM_CATEGORY_VERSION = "system_category_version"
    const val KEY_AUTO_NEW_APPS_TO_OTHER = "auto_new_apps_to_other"
    const val KEY_HIDE_EMPTY_SYSTEM_CATEGORIES = "hide_empty_system_categories"
    const val KEY_DEBUG_LOG_ENABLED = "debug_log_enabled"
    const val KEY_BASELINE_PACKAGES_JSON = "baseline_packages_json"

    /** 8 个 key 的唯一权威顺序（测试按此断言，导入/导出也按此顺序）。 */
    val ALL_KEYS: List<String> = listOf(
        KEY_CONFIG_JSON,
        KEY_CONFIG_VERSION,
        KEY_SYSTEM_CATEGORY_JSON,
        KEY_SYSTEM_CATEGORY_VERSION,
        KEY_AUTO_NEW_APPS_TO_OTHER,
        KEY_HIDE_EMPTY_SYSTEM_CATEGORIES,
        KEY_DEBUG_LOG_ENABLED,
        KEY_BASELINE_PACKAGES_JSON
    )

    val JSON_KEYS: List<String> = listOf(
        KEY_CONFIG_JSON,
        KEY_SYSTEM_CATEGORY_JSON,
        KEY_BASELINE_PACKAGES_JSON
    )

    val LONG_KEYS: List<String> = listOf(
        KEY_CONFIG_VERSION,
        KEY_SYSTEM_CATEGORY_VERSION
    )

    val BOOLEAN_KEYS: List<String> = listOf(
        KEY_AUTO_NEW_APPS_TO_OTHER,
        KEY_HIDE_EMPTY_SYSTEM_CATEGORIES,
        KEY_DEBUG_LOG_ENABLED
    )

    /** 版本字段未设置时的默认值。 */
    const val VERSION_UNSET = -1L

    /** 三个开关的默认值。 */
    const val DEFAULT_AUTO_NEW_APPS_TO_OTHER = false
    const val DEFAULT_HIDE_EMPTY_SYSTEM_CATEGORIES = false
    const val DEFAULT_DEBUG_LOG_ENABLED = false

    /** 系统分类快照里的特殊 alias。 */
    const val ALIAS_OTHER = "other"
    const val ALIAS_SUGGESTION = "suggestion"

    /** 兼容历史拼写，清洗时需要识别。 */
    const val ALIAS_OTHER_LEGACY = "others"
}
