package io.github.lumifollow.colorsort

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import io.github.lumifollow.colorsort.data.ConfigRepository
import io.github.lumifollow.colorsort.data.SharedPreferencesPrefsSource
import io.github.lumifollow.colorsort.xposed.SnapshotContract

/**
 * 接收 hook 侧广播的系统分类快照，并通过 [ConfigRepository.saveSystemCategorySnapshot] 落库。
 * 异常只记录日志，不影响接收器运行。
 */
class SystemCategorySnapshotReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != SnapshotContract.ACTION_SYSTEM_CATEGORY_SNAPSHOT) return
        if (!isFromLauncher(context)) return

        val json = intent.getStringExtra(SnapshotContract.EXTRA_SYSTEM_CATEGORY_JSON) ?: return
        if (json.length > MAX_SNAPSHOT_CHARS) {
            Log.w(TAG, "system category snapshot ignored: too large (${json.length})")
            return
        }

        runCatching {
            val appContext = context.applicationContext ?: context
            val prefs = SharedPreferencesPrefsSource.open(appContext)
            val result = ConfigRepository(prefs).saveSystemCategorySnapshot(json)
            if (result.ok) {
                Log.i(TAG, "system category snapshot saved, length=${json.length}")
                // 同步导出 LSPosed 远程文件快照（后台线程），让 launcher 侧能拿到最新系统快照
                RemotePrefsExporter.exportAsync(appContext)
            } else {
                Log.w(TAG, "system category snapshot save not verified: committed=${result.committed}, verified=${result.verified}")
            }
        }.onFailure {
            Log.e(TAG, "save system category snapshot failed", it)
        }
    }

    /** 仅接受系统桌面进程发来的快照；Android 14+ 可校验发送方 UID。 */
    private fun isFromLauncher(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 34) return true
        val uid = sentFromUid
        if (uid <= 0) return false
        val packages = runCatching { context.packageManager.getPackagesForUid(uid) }.getOrNull()
        return packages?.contains(LAUNCHER_PACKAGE) == true
    }

    private companion object {
        const val TAG = "ColorSort"
        const val LAUNCHER_PACKAGE = "com.android.launcher"
        const val MAX_SNAPSHOT_CHARS = 512_000
    }
}
