package io.github.lumifollow.colorsort.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigRepositoryTest {

    private val legacyJson = """
        {
          "categories": [
            {
              "alias": "tools",
              "title": "工具",
              "packages": [
                "com.a.b"
              ]
            }
          ]
        }
    """.trimIndent()

    private fun repo(
        prefs: PrefsSource,
        clock: () -> Long = { 1_000L }
    ): ConfigRepository = ConfigRepository(prefs, clock)

    @Test
    fun 空prefs返回空配置与默认值() {
        val repository = repo(InMemoryPrefsSource())

        assertTrue(repository.config().isEmpty)
        assertEquals(-1L, repository.configVersion())
        assertEquals(-1L, repository.systemCategoryVersion())
        assertFalse(repository.autoNewAppsToOther())
        assertFalse(repository.hideEmptySystemCategories())
        assertFalse(repository.debugLogEnabled())
        assertTrue(repository.systemCategorySnapshot().isEmpty)
        assertTrue(repository.baselinePackages().isEmpty())
    }

    @Test
    fun 读取既有配置与开关() {
        val prefs = InMemoryPrefsSource(
            mapOf(
                PrefsContract.KEY_CONFIG_JSON to legacyJson,
                PrefsContract.KEY_CONFIG_VERSION to 5L,
                PrefsContract.KEY_AUTO_NEW_APPS_TO_OTHER to true,
                PrefsContract.KEY_DEBUG_LOG_ENABLED to true
            )
        )
        val repository = repo(prefs)

        assertEquals(1, repository.config().categories.size)
        assertTrue(repository.autoNewAppsToOther())
        assertTrue(repository.debugLogEnabled())
        assertFalse(repository.hideEmptySystemCategories())
    }

    @Test
    fun 保存配置写入json与版本并回读校验() {
        val prefs = InMemoryPrefsSource()
        val repository = repo(prefs, clock = { 100L })

        val result = repository.saveConfig(
            DrawerConfig(listOf(ColorSortRule("tools", " 工具 ", listOf(" com.a.b ", "com.a.b"))))
        )

        assertTrue(result.committed)
        assertTrue(result.verified)
        assertTrue(result.ok)
        assertEquals(100L, result.version)
        assertEquals(100L, prefs.getLong(PrefsContract.KEY_CONFIG_VERSION, -1L))

        val stored = DrawerConfigCodec.decodeConfig(prefs.getString(PrefsContract.KEY_CONFIG_JSON))
        assertEquals("tools", stored.categories[0].alias)
        assertEquals("工具", stored.categories[0].title)
        assertEquals(listOf("com.a.b"), stored.categories[0].packages)
    }

    @Test
    fun 版本号单调递增避免同毫秒缓存穿透() {
        val prefs = InMemoryPrefsSource()
        val repository = repo(prefs, clock = { 100L })

        val first = repository.saveConfig(DrawerConfig(listOf(ColorSortRule("a", "A"))))
        val second = repository.saveConfig(DrawerConfig(listOf(ColorSortRule("b", "B"))))

        assertEquals(100L, first.version)
        assertEquals(101L, second.version)
        // 同一毫秒内两次保存，缓存必须跟着版本号失效，读到的应是第二次的内容
        assertEquals(listOf("b"), repository.config().categories.map { it.alias })
    }

    @Test
    fun 缓存以版本号为失效键() {
        val prefs = InMemoryPrefsSource(
            mapOf(
                PrefsContract.KEY_CONFIG_JSON to legacyJson,
                PrefsContract.KEY_CONFIG_VERSION to 1L
            )
        )
        val repository = repo(prefs)
        assertEquals(1, repository.config().categories.size)

        // 外部改了 json 但没改版本号：继续使用缓存
        prefs.edit {
            putString(
                PrefsContract.KEY_CONFIG_JSON,
                """{"categories":[{"alias":"a","title":"A","packages":[]},{"alias":"b","title":"B","packages":[]}]}"""
            )
        }
        assertEquals(1, repository.config().categories.size)

        // 版本号变了：重新解析
        prefs.edit { putLong(PrefsContract.KEY_CONFIG_VERSION, 2L) }
        assertEquals(2, repository.config().categories.size)
    }

    @Test
    fun 写侧与读侧共享同一存储时读侧能感知更新() {
        // 模拟 UI 进程写、hook 进程读：两个 repository 共享同一份 prefs 快照语义
        val prefs = InMemoryPrefsSource()
        val writer = repo(prefs, clock = { 200L })
        val reader = repo(prefs, clock = { 200L })

        assertTrue(reader.config().isEmpty)
        writer.saveConfig(DrawerConfig(listOf(ColorSortRule("tools", "工具", listOf("com.a.b")))))

        assertEquals(1, reader.config().categories.size)
        assertEquals("tools", reader.config().packageToCategory["com.a.b"])
    }

    @Test
    fun 只读prefs写入返回失败而不崩溃() {
        val readOnly = object : PrefsSource {
            override fun getString(key: String): String? = null
            override fun getLong(key: String, defaultValue: Long): Long = defaultValue
            override fun getBoolean(key: String, defaultValue: Boolean): Boolean = defaultValue
            override fun contains(key: String): Boolean = false
        }
        val repository = repo(readOnly)

        assertFalse(repository.canWrite)
        val result = repository.saveConfig(DrawerConfig(listOf(ColorSortRule("a", "A"))))
        assertFalse(result.ok)
        assertFalse(result.committed)
    }

    @Test
    fun baseline为空时打开开关会用当前安装列表初始化() {
        val prefs = InMemoryPrefsSource()
        val repository = repo(prefs)

        val result = repository.setAutoNewAppsToOther(
            enabled = true,
            installedPackages = listOf("com.z", "com.a", "com.a", " ")
        )

        assertTrue(result.ok)
        assertTrue(repository.autoNewAppsToOther())
        assertEquals(setOf("com.a", "com.z"), repository.baselinePackages())
        assertEquals("""["com.a","com.z"]""", prefs.getString(PrefsContract.KEY_BASELINE_PACKAGES_JSON))
    }

    @Test
    fun baseline已存在时开关不清空它() {
        val prefs = InMemoryPrefsSource(
            mapOf(PrefsContract.KEY_BASELINE_PACKAGES_JSON to """["com.a"]""")
        )
        val repository = repo(prefs)

        repository.setAutoNewAppsToOther(enabled = true, installedPackages = listOf("com.z"))

        assertEquals(setOf("com.a"), repository.baselinePackages())
    }

    @Test
    fun 新应用判定() {
        val prefs = InMemoryPrefsSource(
            mapOf(
                PrefsContract.KEY_AUTO_NEW_APPS_TO_OTHER to true,
                PrefsContract.KEY_BASELINE_PACKAGES_JSON to """["com.a"]"""
            )
        )
        val repository = repo(prefs)

        assertFalse(repository.shouldPutNewAppToOther("com.a"))
        assertTrue(repository.shouldPutNewAppToOther("com.new"))

        repository.setAutoNewAppsToOther(enabled = false)
        assertFalse(repository.shouldPutNewAppToOther("com.new"))
    }

    @Test
    fun 系统快照按版本号缓存并在落库后失效() {
        val prefs = InMemoryPrefsSource(
            mapOf(
                PrefsContract.KEY_SYSTEM_CATEGORY_JSON to """{"categories":[{"alias":"tools","packages":["com.a"],"apps":[]}]}""",
                PrefsContract.KEY_SYSTEM_CATEGORY_VERSION to 10L
            )
        )
        val repository = repo(prefs, clock = { 500L })

        assertEquals(listOf("com.a"), repository.systemCategorySnapshot().packagesByAlias["tools"])

        val saved = repository.saveSystemCategorySnapshot(
            """{"categories":[{"alias":"tools","packages":["com.b"],"apps":[]}]}"""
        )
        assertTrue(saved.ok)
        assertEquals(500L, saved.version)
        assertEquals(listOf("com.b"), repository.systemCategorySnapshot().packagesByAlias["tools"])
    }

    @Test
    fun 非法快照JSON拒绝落库() {
        val prefs = InMemoryPrefsSource()
        val repository = repo(prefs)

        val result = repository.saveSystemCategorySnapshot("{不是JSON")
        assertFalse(result.committed)
        assertFalse(prefs.contains(PrefsContract.KEY_SYSTEM_CATEGORY_JSON))
    }

    @Test
    fun 三个开关独立写入且互不影响() {
        val prefs = InMemoryPrefsSource()
        val repository = repo(prefs)

        assertTrue(repository.setDebugLogEnabled(true).ok)
        assertTrue(repository.setHideEmptySystemCategories(true).ok)

        assertTrue(repository.debugLogEnabled())
        assertTrue(repository.hideEmptySystemCategories())
        assertFalse(repository.autoNewAppsToOther())
    }

    @Test
    fun invalidate清空所有缓存() {
        val prefs = InMemoryPrefsSource(
            mapOf(
                PrefsContract.KEY_CONFIG_JSON to legacyJson,
                PrefsContract.KEY_CONFIG_VERSION to 1L
            )
        )
        val repository = repo(prefs)
        repository.config()

        prefs.edit {
            putString(PrefsContract.KEY_CONFIG_JSON, DrawerConfigCodec.EMPTY_JSON)
        }
        repository.invalidate()

        assertTrue(repository.config().isEmpty)
    }

    @Test
    fun 保存抽屉顺序只更新顺序并保留分类() {
        val prefs = InMemoryPrefsSource(
            mapOf(
                PrefsContract.KEY_CONFIG_JSON to legacyJson,
                PrefsContract.KEY_CONFIG_VERSION to 1L
            )
        )
        val repository = repo(prefs, clock = { 300L })
        val order = linkedMapOf("tools" to 0, "games" to 1)

        val result = repository.saveCategoryOrder(order)

        assertTrue(result.ok)
        assertEquals(order, repository.config().categoryOrder)
        assertEquals(listOf("tools"), repository.config().categories.map { it.alias })
        assertEquals(order, DrawerConfigCodec.decodeConfig(prefs.getString(PrefsContract.KEY_CONFIG_JSON)).categoryOrder)

        val cleared = repository.saveCategoryOrder(emptyMap())
        assertTrue(cleared.ok)
        assertTrue(repository.config().categoryOrder.isEmpty())
        assertEquals(listOf("tools"), repository.config().categories.map { it.alias })
    }

    @Test
    fun 再次记忆会整体替换旧顺序只保留一份() {
        val prefs = InMemoryPrefsSource(
            mapOf(
                PrefsContract.KEY_CONFIG_JSON to legacyJson,
                PrefsContract.KEY_CONFIG_VERSION to 1L
            )
        )
        val repository = repo(prefs, clock = { 400L })

        assertTrue(repository.saveCategoryOrder(linkedMapOf("tools" to 0, "games" to 1, "old_alias" to 2)).ok)
        val replacement = linkedMapOf("games" to 0, "tools" to 1)
        assertTrue(repository.saveCategoryOrder(replacement).ok)

        assertEquals(replacement, repository.config().categoryOrder)
        assertEquals(replacement, DrawerConfigCodec.decodeConfig(prefs.getString(PrefsContract.KEY_CONFIG_JSON)).categoryOrder)
    }
}
