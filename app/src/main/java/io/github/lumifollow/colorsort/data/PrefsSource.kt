package io.github.lumifollow.colorsort.data

/**
 * 存储抽象，[SharedPreferencesPrefsSource] 用于应用进程，[InMemoryPrefsSource] 用于单元测试。
 * 读取兼容 Long/Int/String 类型混写，写入类型严格对齐 [PrefsContract]。
 */
interface PrefsSource {
    fun getString(key: String): String?
    fun getLong(key: String, defaultValue: Long): Long
    fun getBoolean(key: String, defaultValue: Boolean): Boolean
    fun contains(key: String): Boolean
}

interface PrefsEditor {
    fun putString(key: String, value: String?): PrefsEditor
    fun putLong(key: String, value: Long): PrefsEditor
    fun putBoolean(key: String, value: Boolean): PrefsEditor
    fun remove(key: String): PrefsEditor
}

interface MutablePrefsSource : PrefsSource {
    /** 同步提交并返回是否成功。 */
    fun edit(block: PrefsEditor.() -> Unit): Boolean
}

object PrefsCoercion {

    fun asString(value: Any?): String? = when (value) {
        null -> null
        is String -> value
        else -> value.toString()
    }

    fun asLong(value: Any?): Long? = when (value) {
        is Long -> value
        is Int -> value.toLong()
        is Short -> value.toLong()
        is Byte -> value.toLong()
        is Number -> value.toLong()
        is String -> value.trim().toLongOrNull()
        else -> null
    }

    fun asBoolean(value: Any?): Boolean? = when (value) {
        is Boolean -> value
        is Number -> value.toInt() != 0
        is String -> when (value.trim().lowercase()) {
            "true", "1", "yes", "on" -> true
            "false", "0", "no", "off" -> false
            else -> null
        }
        else -> null
    }
}

/** 纯内存实现，用于单元测试与导出预览。 */
class InMemoryPrefsSource(initial: Map<String, Any?> = emptyMap()) : MutablePrefsSource {

    private val values = LinkedHashMap<String, Any?>(initial)

    @Synchronized
    override fun getString(key: String): String? = values[key] as? String

    @Synchronized
    override fun getLong(key: String, defaultValue: Long): Long =
        PrefsCoercion.asLong(values[key]) ?: defaultValue

    @Synchronized
    override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
        PrefsCoercion.asBoolean(values[key]) ?: defaultValue

    @Synchronized
    override fun contains(key: String): Boolean = values.containsKey(key)

    @Synchronized
    override fun edit(block: PrefsEditor.() -> Unit): Boolean {
        val editor = InMemoryEditor()
        editor.block()
        editor.commitTo(values)
        return true
    }

    @Synchronized
    fun snapshot(): Map<String, Any?> = LinkedHashMap(values)

    @Synchronized
    fun rawValue(key: String): Any? = values[key]

    private class InMemoryEditor : PrefsEditor {

        private val operations = ArrayList<(MutableMap<String, Any?>) -> Unit>()

        override fun putString(key: String, value: String?): PrefsEditor {
            operations.add { target -> if (value == null) target.remove(key) else target[key] = value }
            return this
        }

        override fun putLong(key: String, value: Long): PrefsEditor {
            operations.add { target -> target[key] = value }
            return this
        }

        override fun putBoolean(key: String, value: Boolean): PrefsEditor {
            operations.add { target -> target[key] = value }
            return this
        }

        override fun remove(key: String): PrefsEditor {
            operations.add { target -> target.remove(key) }
            return this
        }

        fun commitTo(target: MutableMap<String, Any?>) {
            operations.forEach { operation -> operation(target) }
            operations.clear()
        }
    }
}
