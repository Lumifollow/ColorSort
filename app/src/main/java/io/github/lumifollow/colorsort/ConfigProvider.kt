package io.github.lumifollow.colorsort

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import androidx.core.net.toUri
import io.github.lumifollow.colorsort.data.PrefsContract

/**
 * 模块到 launcher 进程的只读配置通道（ContentProvider）。
 *
 * 调用方：HookEntry → ProviderPrefsSource，method = "getPrefs"。
 * 返回 PrefsContract.ALL_KEYS 对应的 string / long / boolean。
 * 仅响应本应用与桌面进程（com.android.launcher），其他应用返回 null。
 */
class ConfigProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String? = null

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    private fun isTrustedCaller(context: Context): Boolean {
        val callerUid = Binder.getCallingUid()
        if (callerUid == Process.myUid()) return true
        val packages = runCatching { context.packageManager.getPackagesForUid(callerUid) }.getOrNull()
        return packages?.contains(LAUNCHER_PACKAGE) == true
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != METHOD_GET_PREFS) return null
        return runCatching {
            val ctx = context ?: return@runCatching null
            if (!isTrustedCaller(ctx)) return@runCatching null
            val prefs = ctx.getSharedPreferences(PrefsContract.FILE_NAME, Context.MODE_PRIVATE)
            val all = prefs.all
            val out = Bundle()
            for (key in PrefsContract.ALL_KEYS) {
                when (val v = all[key]) {
                    is String -> out.putString(key, v)
                    is Long -> out.putLong(key, v)
                    is Boolean -> out.putBoolean(key, v)
                    is Int -> out.putLong(key, v.toLong())
                    else -> Unit
                }
            }
            out
        }.getOrNull()
    }

    companion object {
        const val AUTHORITY = "io.github.lumifollow.colorsort.config"
        const val METHOD_GET_PREFS = "getPrefs"
        private const val LAUNCHER_PACKAGE = "com.android.launcher"
        val URI: Uri = "content://$AUTHORITY".toUri()
    }
}
