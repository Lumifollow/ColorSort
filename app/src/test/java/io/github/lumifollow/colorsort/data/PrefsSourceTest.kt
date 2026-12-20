package io.github.lumifollow.colorsort.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrefsSourceTest {

    @Test
    fun 内存实现读写与类型兼容() {
        val prefs = InMemoryPrefsSource(
            mapOf(
                "config_version" to "1730000000000",
                "auto_new_apps_to_other" to 1,
                "debug_log_enabled" to "true"
            )
        )

        assertEquals(1730000000000L, prefs.getLong("config_version", -1L))
        assertEquals(-1L, prefs.getLong("missing", -1L))
        assertTrue(prefs.getBoolean("auto_new_apps_to_other", false))
        assertTrue(prefs.getBoolean("debug_log_enabled", false))
        assertFalse(prefs.getBoolean("hide_empty_system_categories", false))
        assertNull(prefs.getString("config_json"))
    }

    @Test
    fun 内存实现批量提交是原子的() {
        val prefs = InMemoryPrefsSource()
        val ok = prefs.edit {
            putString(PrefsContract.KEY_CONFIG_JSON, """{"categories":[]}""")
            putLong(PrefsContract.KEY_CONFIG_VERSION, 42L)
        }

        assertTrue(ok)
        assertEquals(42L, prefs.getLong(PrefsContract.KEY_CONFIG_VERSION, -1L))
        assertEquals("""{"categories":[]}""", prefs.getString(PrefsContract.KEY_CONFIG_JSON))
    }

    @Test
    fun 内存实现remove生效() {
        val prefs = InMemoryPrefsSource(mapOf("a" to "1"))
        prefs.edit { remove("a") }
        assertFalse(prefs.contains("a"))
    }
}
