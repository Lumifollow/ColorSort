package io.github.lumifollow.colorsort

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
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

    private companion object {
        const val TAG = "ColorSort"
        const val MAX_SNAPSHOT_CHARS = 512_000
    }
}
