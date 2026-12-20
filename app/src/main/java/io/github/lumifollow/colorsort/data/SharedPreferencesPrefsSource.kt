package io.github.lumifollow.colorsort.data

import android.content.Context
import android.content.SharedPreferences

/** 基于应用私有 SharedPreferences 的读写实现。 */
class SharedPreferencesPrefsSource(
    private val prefs: SharedPreferences
) : MutablePrefsSource {

    override fun getString(key: String): String? =
        runCatching { prefs.getString(key, null) }.getOrNull()

    override fun getLong(key: String, defaultValue: Long): Long {
        val raw = runCatching { prefs.all[key] }.getOrNull() ?: return defaultValue
        return PrefsCoercion.asLong(raw) ?: defaultValue
    }

    override fun getBoolean(key: String, defaultValue: Boolean): Boolean {
        val raw = runCatching { prefs.all[key] }.getOrNull() ?: return defaultValue
        return PrefsCoercion.asBoolean(raw) ?: defaultValue
    }

    override fun contains(key: String): Boolean =
        runCatching { prefs.contains(key) }.getOrDefault(false)

    override fun edit(block: PrefsEditor.() -> Unit): Boolean = runCatching {
        val editor = prefs.edit()
        EditorWrapper(editor).block()
        editor.commit()
    }.getOrDefault(false)

    private class EditorWrapper(
        private val editor: SharedPreferences.Editor
    ) : PrefsEditor {

        override fun putString(key: String, value: String?): PrefsEditor {
            if (value == null) editor.remove(key) else editor.putString(key, value)
            return this
        }

        override fun putLong(key: String, value: Long): PrefsEditor {
            editor.putLong(key, value)
            return this
        }

        override fun putBoolean(key: String, value: Boolean): PrefsEditor {
            editor.putBoolean(key, value)
            return this
        }

        override fun remove(key: String): PrefsEditor {
            editor.remove(key)
            return this
        }
    }

    companion object {

        fun open(context: Context): SharedPreferencesPrefsSource =
            SharedPreferencesPrefsSource(
                context.getSharedPreferences(PrefsContract.FILE_NAME, Context.MODE_PRIVATE)
            )

    }
}
