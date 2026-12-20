package io.github.lumifollow.colorsort.data

import org.junit.Assert.assertEquals
import org.junit.Test

class PrefsContractTest {

    @Test
    fun 文件名与八个key逐字锁定() {
        assertEquals("drawer_config", PrefsContract.FILE_NAME)

        assertEquals(
            listOf(
                "config_json",
                "config_version",
                "system_category_json",
                "system_category_version",
                "auto_new_apps_to_other",
                "hide_empty_system_categories",
                "debug_log_enabled",
                "baseline_packages_json"
            ),
            PrefsContract.ALL_KEYS
        )
    }

    @Test
    fun key数量与唯一性() {
        assertEquals(8, PrefsContract.ALL_KEYS.size)
        assertEquals(8, PrefsContract.ALL_KEYS.toSet().size)
        assertEquals(PrefsContract.ALL_KEYS.size, PrefsContract.JSON_KEYS.size + PrefsContract.LONG_KEYS.size + PrefsContract.BOOLEAN_KEYS.size)
    }

    @Test
    fun 版本哨兵与开关默认值() {
        assertEquals(-1L, PrefsContract.VERSION_UNSET)
        assertEquals(false, PrefsContract.DEFAULT_AUTO_NEW_APPS_TO_OTHER)
        assertEquals(false, PrefsContract.DEFAULT_HIDE_EMPTY_SYSTEM_CATEGORIES)
        assertEquals(false, PrefsContract.DEFAULT_DEBUG_LOG_ENABLED)
    }
}
