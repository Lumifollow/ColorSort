package io.github.lumifollow.colorsort.xposed

import io.github.lumifollow.colorsort.data.ConfigRepository
import io.github.lumifollow.colorsort.data.DrawerConfig
import io.github.lumifollow.colorsort.data.PrefsSource

/**
 * Hook 侧配置读取（运行在 com.android.launcher 进程）。
 *
 * 读取链路：
 *  - HookEntry 传入 [ProviderPrefsSource]，由它通过 ContentProvider 从模块进程拉 prefs 快照；
 *  - 这里交给 [ConfigRepository] 做版本缓存 / 解码；
 *  - 任何异常都降级为「空配置 / 默认值」，绝不因配置损坏或不可读抛到桌面。
 */
internal class XposedConfigProvider(
    private val prefsSource: PrefsSource?,
    private val log: (String) -> Unit
) {

    private var repository: ConfigRepository? = null

    /** 上次打日志的配置版本：getConfig 在桌面构建期会被高频调用，只在版本变化时输出。 */
    @Volatile
    private var lastLoggedConfigVersion: Long = Long.MIN_VALUE

    fun init() {
        runCatching {
            val src = prefsSource
            if (src == null) {
                log("initConfigReader: prefs source is null, use default config")
                return
            }
            repository = ConfigRepository(src)
            log("initConfigReader done (provider prefs)")
        }.onFailure {
            log("initConfigReader failed: ${it.javaClass.name}: ${it.message}")
        }
    }

    fun getConfig(): DrawerConfig {
        val repo = repository ?: return DrawerConfig.EMPTY
        return runCatching {
            val parsed = repo.config()
            val version = repo.configVersion()
            if (version != lastLoggedConfigVersion) {
                lastLoggedConfigVersion = version
                if (debugLogEnabled()) {
                    log(
                        "config loaded: version=$version, " +
                            "categories=${parsed.categories.size}, " +
                            "packageRules=${parsed.packageToCategory.size}"
                    )
                }
            }
            parsed
        }.getOrElse {
            log("getConfig failed, fallback to EMPTY: ${it.javaClass.name}: ${it.message}")
            DrawerConfig.EMPTY
        }
    }

    /** 配置变更广播触发：强制刷新 prefs 快照。 */
    fun requestRefresh(force: Boolean = true) {
        (prefsSource as? io.github.lumifollow.colorsort.xposed.ProviderPrefsSource)?.refreshAsync(force)
    }

    /** 开关打开且包名不在 baseline 中才算新应用。 */
    fun shouldPutNewAppToOther(packageName: String): Boolean {
        val repo = repository ?: return false
        return runCatching {
            repo.shouldPutNewAppToOther(packageName)
        }.getOrElse {
            log("shouldPutNewAppToOther failed: ${it.javaClass.name}: ${it.message}")
            false
        }
    }

    fun isDebugLogEnabled(): Boolean = debugLogEnabled()

    private fun debugLogEnabled(): Boolean {
        val repo = repository ?: return false
        return runCatching { repo.debugLogEnabled() }.getOrDefault(false)
    }

    fun isHideEmptySystemCategories(): Boolean {
        val repo = repository ?: return false
        return runCatching { repo.hideEmptySystemCategories() }.getOrDefault(false)
    }
}
