package io.github.lumifollow.colorsort.xposed

import android.content.Context
import android.os.SystemClock
import io.github.lumifollow.colorsort.ConfigProvider
import io.github.lumifollow.colorsort.data.PrefsCoercion
import io.github.lumifollow.colorsort.data.PrefsContract
import io.github.lumifollow.colorsort.data.PrefsSource
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hook 侧配置读取（运行在 com.android.launcher 进程）。
 *
 * 双通道，按优先级降级：
 *  1) ContentProvider（[ConfigProvider]，跨 uid 正规 IPC）：模块 App 进程存活时最快拿到最新快照；
 *  2) LSPosed 远程文件（[XposedInterface.openRemoteFile]，文件名 [REMOTE_PREFS_NAME]）：
 *     App 每次保存后由 [RemotePrefsExporter] 落盘到 lspd 模块目录的持久化 JSON 快照。
 *     ColorOS 的 OplusAppStartupManager 会拦截 launcher 去拉起模块 App 的 provider
 *     （「prevent start ... ConfigProvider by contentprovider com.android.launcher」），
 *     App 进程不在时通道 1 必然失败，此时用通道 2 保证桌面仍能读到用户配置。
 *
 * 读取全部在后台单线程执行器里做：get* 直接返回最近一次快照，绝不在 launcher 主线程
 * 做 binder / 文件 IO。节流：成功间隔 [REFRESH_INTERVAL_MS]；失败指数退避。
 * 拉取失败保留上一次快照；没有任何快照时返回缺省值。
 */
internal class ProviderPrefsSource(
    private val context: Context,
    private val onLog: (String) -> Unit = {},
    /** 传入 LSPosed 的远程文件读取器（name -> 文本内容）；为 null 表示该通道不可用。 */
    private val remoteReader: ((String) -> String?)? = null,
    /**
     * launcher 进程自己的私有缓存文件（filesDir 下）。
     * 每次通道 1（ContentProvider）成功就落一份快照；provider 被 ColorOS 拦起时，
     * 与远程文件按 config_version 取较新的一份，避免远程文件陈旧导致配置回退。
     */
    private val localCacheFile: java.io.File? = null
) : PrefsSource {

    @Volatile
    private var snapshot: Map<String, Any?> = emptyMap()

    /** 上次尝试（成功或失败）的时间戳，用于节流。 */
    @Volatile
    private var lastAttemptElapsed: Long = Long.MIN_VALUE

    /** 连续失败次数，仅用于指数退避与日志。 */
    @Volatile
    private var failCount: Int = 0

    /** 上次快照内容签名，只在内容变化时打日志，避免刷屏。 */
    @Volatile
    private var lastSignature: Int = 0

    /** 上一次成功的通道名，用于日志去重。 */
    @Volatile
    private var lastSource: String = ""

    private val inFlight = AtomicBoolean(false)
    private val lock = Any()

    /** 单线程 daemon 执行器：跨调用复用，避免高频 new Thread 造成 churn。 */
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "DrawerPrefsRefresh").apply { isDaemon = true }
    }

    /** 后台刷新（非阻塞；受节流与 in-flight 保护）。force=true 跳过节流，供广播触发。 */
    fun refreshAsync(force: Boolean = false) {
        runCatching {
            val now = SystemClock.elapsedRealtime()
            if (!force && !shouldRefresh(now)) return
            if (!inFlight.compareAndSet(false, true)) return
            runCatching {
                executor.execute {
                    try {
                        refreshBlocking(force)
                    } finally {
                        inFlight.set(false)
                    }
                }
            }.onFailure {
                // 执行器已关闭等极端情况：释放 in-flight，保持快照不变
                inFlight.set(false)
            }
        }
    }

    /** 同步刷新；只在后台线程调用。 */
    @Synchronized
    fun refreshBlocking(force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (!force && !shouldRefresh(now)) return
        lastAttemptElapsed = now

        // 通道 1：ContentProvider（模块 App 进程存活时最新）
        val provider = runCatching { readFromProvider() }
        val providerMap = provider.getOrNull()
        if (providerMap != null) {
            failCount = 0
            publish(providerMap, "provider")
            return
        }

        // 通道 2/3：LSPosed 远程文件 + launcher 本地缓存，按 config_version 取较新的一份
        val remoteMap = runCatching { readFromRemoteFile() }.getOrNull()
        val cacheMap = runCatching { readFromLocalCache() }.getOrNull()
        val fallback = pickFresher(remoteMap, cacheMap)
        if (fallback != null) {
            failCount = 0
            publish(fallback, if (fallback === remoteMap) "remoteFile" else "localCache")
            return
        }

        failCount = (failCount + 1).coerceAtMost(8)
        val msg = provider.exceptionOrNull()?.let { it.javaClass.name + ": " + it.message }
        onLog("provider call failed (n=$failCount), remote file unavailable: $msg")
    }

    private fun readFromProvider(): Map<String, Any?>? {
        val bundle = context.contentResolver.call(
            ConfigProvider.URI,
            ConfigProvider.METHOD_GET_PREFS,
            null,
            null
        ) ?: return null
        val map = HashMap<String, Any?>(PrefsContract.ALL_KEYS.size)
        for (key in PrefsContract.ALL_KEYS) {
            if (bundle.containsKey(key)) map[key] = bundle.get(key)
        }
        return map.takeIf { it.isNotEmpty() }
    }

    private fun readFromRemoteFile(): Map<String, Any?>? {
        val reader = remoteReader ?: return null
        val text = reader(REMOTE_PREFS_NAME) ?: return null
        if (text.isBlank()) return null
        return parsePrefsMap(text)
    }

    private fun readFromLocalCache(): Map<String, Any?>? {
        val file = localCacheFile ?: return null
        if (!file.isFile) return null
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return null
        if (text.isBlank()) return null
        return parsePrefsMap(text)
    }

    private fun parsePrefsMap(text: String): Map<String, Any?>? {
        val obj = JSONObject(text)
        val map = HashMap<String, Any?>(PrefsContract.ALL_KEYS.size)
        for (key in PrefsContract.ALL_KEYS) {
            if (obj.has(key) && !obj.isNull(key)) map[key] = obj.get(key)
        }
        return map.takeIf { it.isNotEmpty() }
    }

    private fun versionOf(map: Map<String, Any?>?): Long =
        PrefsCoercion.asLong(map?.get(PrefsContract.KEY_CONFIG_VERSION)) ?: -1L

    /** 两份兜底快照按 config_version 取较新的一份；相等时优先远程文件（lspd 写入，更权威）。 */
    private fun pickFresher(
        remoteMap: Map<String, Any?>?,
        cacheMap: Map<String, Any?>?
    ): Map<String, Any?>? {
        if (remoteMap == null) return cacheMap
        if (cacheMap == null) return remoteMap
        return if (versionOf(cacheMap) > versionOf(remoteMap)) cacheMap else remoteMap
    }

    private fun publish(map: Map<String, Any?>, source: String) {
        snapshot = map
        if (source == "provider") writeLocalCache(map)
        val signature = map.hashCode()
        if (signature != lastSignature || source != lastSource) {
            lastSignature = signature
            lastSource = source
            onLog("$source snapshot keys=${map.size}")
        }
    }

    /** 把 provider 快照落到 launcher 私有目录；任何异常都吞掉，失败只是少一层兜底。 */
    private fun writeLocalCache(map: Map<String, Any?>) {
        runCatching {
            val file = localCacheFile ?: return
            val obj = JSONObject()
            for ((key, value) in map) obj.put(key, value)
            file.writeText(obj.toString(), Charsets.UTF_8)
        }
    }

    private fun shouldRefresh(now: Long): Boolean {
        if (lastAttemptElapsed == Long.MIN_VALUE) return true
        val interval = if (failCount == 0) {
            REFRESH_INTERVAL_MS
        } else {
            // 3s → 6s → 12s → 24s → 48s 封顶 60s
            (REFRESH_INTERVAL_MS shl failCount.coerceAtMost(4)).coerceAtMost(MAX_BACKOFF_MS)
        }
        return now - lastAttemptElapsed >= interval
    }

    override fun getString(key: String): String? {
        refreshAsync()
        return PrefsCoercion.asString(snapshot[key])
    }

    override fun getLong(key: String, defaultValue: Long): Long {
        refreshAsync()
        return PrefsCoercion.asLong(snapshot[key]) ?: defaultValue
    }

    override fun getBoolean(key: String, defaultValue: Boolean): Boolean {
        refreshAsync()
        return PrefsCoercion.asBoolean(snapshot[key]) ?: defaultValue
    }

    override fun contains(key: String): Boolean {
        refreshAsync()
        return snapshot.containsKey(key)
    }

    companion object {
        /** LSPosed 远程目录（/data/adb/lspd/modules/<user>/<pkg>/files/）下的快照文件名。 */
        const val REMOTE_PREFS_NAME = "prefs.json"

        private const val REFRESH_INTERVAL_MS = 3000L
        private const val MAX_BACKOFF_MS = 60_000L
    }
}
