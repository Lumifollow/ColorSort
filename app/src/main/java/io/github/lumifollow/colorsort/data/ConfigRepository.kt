package io.github.lumifollow.colorsort.data

/**
 * 数据层门面：唯一允许上层（UI / hook）触碰的入口。
 *
 * 缓存与写入规则：
 *  - config 以 `config_version`(Long) 为失效键；
 *  - 系统快照以 `system_category_version`(Long) 为失效键；
 *  - baseline 以原始 JSON 文本为失效键；
 *  - 写配置时同时写 config_json + config_version，commit 后回读校验；
 *  - 解析失败返回空配置，不抛异常。
 */
class ConfigRepository(
    private val prefs: PrefsSource,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {

    private val mutablePrefs: MutablePrefsSource? = prefs as? MutablePrefsSource
    private val lock = Any()

    private var cachedConfigVersion: Long = Long.MIN_VALUE
    private var cachedConfig: DrawerConfig = DrawerConfig.EMPTY

    private var cachedSnapshotVersion: Long = Long.MIN_VALUE
    private var cachedSnapshot: SystemCategorySnapshot = SystemCategorySnapshot.EMPTY

    private var cachedBaselineJson: String? = null
    private var cachedBaselinePackages: Set<String> = emptySet()

    private var lastWrittenVersion: Long = PrefsContract.VERSION_UNSET

    data class SaveResult(
        val committed: Boolean,
        val verified: Boolean,
        val version: Long
    ) {
        val ok: Boolean get() = committed && verified
    }

    val canWrite: Boolean get() = mutablePrefs != null

    fun configVersion(): Long =
        prefs.getLong(PrefsContract.KEY_CONFIG_VERSION, PrefsContract.VERSION_UNSET)

    fun systemCategoryVersion(): Long =
        prefs.getLong(PrefsContract.KEY_SYSTEM_CATEGORY_VERSION, PrefsContract.VERSION_UNSET)

    fun config(): DrawerConfig {
        synchronized(lock) {
            val version = configVersion()
            if (version == cachedConfigVersion && cachedConfig.categories.isNotEmpty()) {
                return cachedConfig
            }
            val parsed = DrawerConfigCodec.decodeConfig(prefs.getString(PrefsContract.KEY_CONFIG_JSON))
            cachedConfigVersion = version
            cachedConfig = parsed
            return parsed
        }
    }

    /** 诊断用：带丢弃明细的解码结果（debug_log_enabled 打开时写日志）。 */
    fun configDecodeResult(): DrawerConfigCodec.DecodeResult =
        DrawerConfigCodec.decode(prefs.getString(PrefsContract.KEY_CONFIG_JSON))

    fun systemCategorySnapshot(): SystemCategorySnapshot {
        synchronized(lock) {
            val version = systemCategoryVersion()
            if (version == cachedSnapshotVersion && cachedSnapshot.categories.isNotEmpty()) {
                return cachedSnapshot
            }
            val parsed = SystemCategorySnapshotCodec.decodeSnapshot(
                prefs.getString(PrefsContract.KEY_SYSTEM_CATEGORY_JSON)
            )
            cachedSnapshotVersion = version
            cachedSnapshot = parsed
            return parsed
        }
    }

    fun baselinePackages(): Set<String> {
        synchronized(lock) {
            val json = prefs.getString(PrefsContract.KEY_BASELINE_PACKAGES_JSON)
            if (json == cachedBaselineJson) return cachedBaselinePackages
            val parsed = BaselinePackagesCodec.decodePackages(json)
            cachedBaselineJson = json
            cachedBaselinePackages = parsed
            return parsed
        }
    }

    fun autoNewAppsToOther(): Boolean = prefs.getBoolean(
        PrefsContract.KEY_AUTO_NEW_APPS_TO_OTHER,
        PrefsContract.DEFAULT_AUTO_NEW_APPS_TO_OTHER
    )

    fun hideEmptySystemCategories(): Boolean = prefs.getBoolean(
        PrefsContract.KEY_HIDE_EMPTY_SYSTEM_CATEGORIES,
        PrefsContract.DEFAULT_HIDE_EMPTY_SYSTEM_CATEGORIES
    )

    fun debugLogEnabled(): Boolean = prefs.getBoolean(
        PrefsContract.KEY_DEBUG_LOG_ENABLED,
        PrefsContract.DEFAULT_DEBUG_LOG_ENABLED
    )

    /** 开关打开且包名不在 baseline 中才算新应用。 */
    fun shouldPutNewAppToOther(packageName: String): Boolean {
        if (!autoNewAppsToOther()) return false
        return packageName !in baselinePackages()
    }

    fun saveConfig(config: DrawerConfig): SaveResult {
        val writable = mutablePrefs
            ?: return SaveResult(committed = false, verified = false, version = configVersion())

        val normalized = config.normalized()
        val json = DrawerConfigCodec.encode(normalized, pretty = true)
        val version = nextVersion()

        val committed = writable.edit {
            putString(PrefsContract.KEY_CONFIG_JSON, json)
            putLong(PrefsContract.KEY_CONFIG_VERSION, version)
        }

        val readBackVersion = writable.getLong(PrefsContract.KEY_CONFIG_VERSION, PrefsContract.VERSION_UNSET)
        val readBackJson = writable.getString(PrefsContract.KEY_CONFIG_JSON)
        val verified = committed && readBackVersion == version && readBackJson == json

        synchronized(lock) {
            if (verified) {
                cachedConfigVersion = version
                cachedConfig = normalized
            } else {
                cachedConfigVersion = Long.MIN_VALUE
                cachedConfig = DrawerConfig.EMPTY
            }
        }

        return SaveResult(committed, verified, readBackVersion)
    }

    /** 仅更新「记忆抽屉顺序」，分类内容保持已落库配置不变（不保存未保存的编辑态）。 */
    fun saveCategoryOrder(order: Map<String, Int>): SaveResult {
        val current = config()
        return saveConfig(current.copy(categoryOrder = order))
    }

    /** 打开开关时若 baseline 为空，用当前已安装包名做一次快照。 */
    fun setAutoNewAppsToOther(
        enabled: Boolean,
        installedPackages: Collection<String>? = null
    ): SaveResult {
        val writable = mutablePrefs
            ?: return SaveResult(committed = false, verified = false, version = configVersion())

        val baselineJson = if (
            enabled &&
            prefs.getString(PrefsContract.KEY_BASELINE_PACKAGES_JSON).isNullOrBlank() &&
            installedPackages != null
        ) {
            BaselinePackagesCodec.encodePackages(installedPackages)
        } else {
            null
        }

        val committed = writable.edit {
            putBoolean(PrefsContract.KEY_AUTO_NEW_APPS_TO_OTHER, enabled)
            if (baselineJson != null) putString(PrefsContract.KEY_BASELINE_PACKAGES_JSON, baselineJson)
        }

        val readBack = writable.getBoolean(
            PrefsContract.KEY_AUTO_NEW_APPS_TO_OTHER,
            PrefsContract.DEFAULT_AUTO_NEW_APPS_TO_OTHER
        )
        val baselineReadBack = writable.getString(PrefsContract.KEY_BASELINE_PACKAGES_JSON)
        val verified = committed &&
            readBack == enabled &&
            (baselineJson == null || baselineReadBack == baselineJson)

        invalidateBaseline()

        return SaveResult(committed, verified, configVersion())
    }

    fun setHideEmptySystemCategories(enabled: Boolean): SaveResult =
        writeFlag(PrefsContract.KEY_HIDE_EMPTY_SYSTEM_CATEGORIES, enabled, PrefsContract.DEFAULT_HIDE_EMPTY_SYSTEM_CATEGORIES)

    fun setDebugLogEnabled(enabled: Boolean): SaveResult =
        writeFlag(PrefsContract.KEY_DEBUG_LOG_ENABLED, enabled, PrefsContract.DEFAULT_DEBUG_LOG_ENABLED)

    /** 系统快照落库：写入 json 与时间戳版本。 */
    fun saveSystemCategorySnapshot(json: String): SaveResult {
        val writable = mutablePrefs
            ?: return SaveResult(committed = false, verified = false, version = systemCategoryVersion())

        if (DrawerConfigCodec.decode(json).report.error != null) {
            return SaveResult(committed = false, verified = false, version = systemCategoryVersion())
        }

        val version = nextVersion()
        val committed = writable.edit {
            putString(PrefsContract.KEY_SYSTEM_CATEGORY_JSON, json)
            putLong(PrefsContract.KEY_SYSTEM_CATEGORY_VERSION, version)
        }

        val readBackVersion = writable.getLong(
            PrefsContract.KEY_SYSTEM_CATEGORY_VERSION,
            PrefsContract.VERSION_UNSET
        )
        val readBackJson = writable.getString(PrefsContract.KEY_SYSTEM_CATEGORY_JSON)
        val verified = committed && readBackVersion == version && readBackJson == json

        synchronized(lock) {
            cachedSnapshotVersion = Long.MIN_VALUE
            cachedSnapshot = SystemCategorySnapshot.EMPTY
        }

        return SaveResult(committed, verified, readBackVersion)
    }

    fun invalidate() {
        synchronized(lock) {
            cachedConfigVersion = Long.MIN_VALUE
            cachedConfig = DrawerConfig.EMPTY
            cachedSnapshotVersion = Long.MIN_VALUE
            cachedSnapshot = SystemCategorySnapshot.EMPTY
            cachedBaselineJson = null
            cachedBaselinePackages = emptySet()
        }
    }

    private fun invalidateBaseline() {
        synchronized(lock) {
            cachedBaselineJson = null
            cachedBaselinePackages = emptySet()
        }
    }

    private fun writeFlag(key: String, value: Boolean, defaultValue: Boolean): SaveResult {
        val writable = mutablePrefs
            ?: return SaveResult(committed = false, verified = false, version = configVersion())

        val committed = writable.edit { putBoolean(key, value) }
        val verified = committed && writable.getBoolean(key, defaultValue) == value
        return SaveResult(committed, verified, configVersion())
    }

    /** 版本号单调递增：同一毫秒内连续保存也不会让缓存失效失效。 */
    private fun nextVersion(): Long {
        val candidate = clock()
        val next = if (candidate > lastWrittenVersion) candidate else lastWrittenVersion + 1
        lastWrittenVersion = next
        return next
    }
}
