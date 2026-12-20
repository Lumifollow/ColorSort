package io.github.lumifollow.colorsort.xposed

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Process
import androidx.core.content.ContextCompat

/**
 * 桌面重启接收器。UI 侧发出 ACTION_RESTART_LAUNCHER 广播后，
 * Hook 进程收到并延迟 500ms 杀掉自身进程，由系统重新拉起桌面以重读配置。
 *
 * 注意：杀自己进程是唯一的「重启桌面」手段，不要尝试 kill 别的包。
 * 在 kill 之前给主线程留 500ms，确保广播回调与日志都已落盘。
 */
internal object XposedLauncherRestart {

    const val ACTION_RESTART_LAUNCHER = "io.github.lumifollow.colorsort.action.RESTART_LAUNCHER"

    /**
     * 校验广播发送方是否为本模块 App（Android 14+ 提供 sentFromUid）。
     * 低版本无法获取发送方 UID，保持兼容直接放行。
     */
    private fun isTrustedModuleSender(context: Context, receiver: BroadcastReceiver): Boolean {
        if (Build.VERSION.SDK_INT < 34) return true
        val uid = receiver.sentFromUid
        if (uid <= 0) return false
        val packages = runCatching { context.packageManager.getPackagesForUid(uid) }.getOrNull()
        return packages?.contains(SnapshotContract.MODULE_PACKAGE) == true
    }

    /**
     * 注册注入状态探测器：收到模块 App 的 HOOK_PING 广播后立刻回 HOOK_PONG，
     * 附带模块版本与当前桌面版本，让 UI 能真实判断 hook 是否在 launcher 进程生效。
     */
    fun registerHookPing(
        context: Context,
        log: (String) -> Unit
    ): Boolean {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action != SnapshotContract.ACTION_HOOK_PING) return
                if (!isTrustedModuleSender(ctx, this)) return
                runCatching {
                    val launcherVersion = runCatching {
                        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
                    }.getOrNull().orEmpty()
                    ctx.sendBroadcast(
                        Intent(SnapshotContract.ACTION_HOOK_PONG)
                            .setPackage(SnapshotContract.MODULE_PACKAGE)
                            .putExtra(SnapshotContract.EXTRA_HOOK_VERSION, io.github.lumifollow.colorsort.BuildConfig.VERSION_NAME)
                            .putExtra(SnapshotContract.EXTRA_LAUNCHER_VERSION, launcherVersion)
                            .putExtra(SnapshotContract.EXTRA_TIMESTAMP, System.currentTimeMillis())
                    )
                    log("hook ping answered: module=${io.github.lumifollow.colorsort.BuildConfig.VERSION_NAME}, launcher=$launcherVersion")
                }.onFailure { log("hook ping reply failed: ${it.javaClass.name}: ${it.message}") }
            }
        }
        return runCatching {
            val filter = IntentFilter(SnapshotContract.ACTION_HOOK_PING)
            ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
            log("hook ping receiver registered")
            true
        }.getOrElse {
            log("register hook ping receiver failed: ${it.javaClass.name}: ${it.message}")
            false
        }
    }

    /** 模块 App 保存配置后发出：hook 侧立即强制刷新 prefs 快照，无需等轮询周期。 */
    const val ACTION_CONFIG_CHANGED = "io.github.lumifollow.colorsort.action.CONFIG_CHANGED"

    /**
     * 注册「读取当前抽屉分类顺序」请求接收器。
     * 模块 App 点击「记忆当前抽屉顺序」时发广播，hook 用 [orderProvider] 读取当前实际显示顺序，
     * 以 alias -> 顺序值 的 JSON 对象回传给模块 App。
     */
    fun registerCategoryOrderRequest(
        context: Context,
        log: (String) -> Unit,
        orderProvider: () -> Map<String, Int>
    ): Boolean {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action != SnapshotContract.ACTION_REQUEST_CATEGORY_ORDER) return
                if (!isTrustedModuleSender(ctx, this)) return
                runCatching {
                    val order = orderProvider()
                    val json = org.json.JSONObject()
                    order.forEach { (alias, value) -> json.put(alias, value) }
                    ctx.sendBroadcast(
                        Intent(SnapshotContract.ACTION_CATEGORY_ORDER_REPLY)
                            .setPackage(SnapshotContract.MODULE_PACKAGE)
                            .putExtra(SnapshotContract.EXTRA_CATEGORY_ORDER_JSON, json.toString())
                            .putExtra(SnapshotContract.EXTRA_TIMESTAMP, System.currentTimeMillis())
                    )
                    log("category order answered: entries=${order.size}")
                }.onFailure { log("category order reply failed: ${it.javaClass.name}: ${it.message}") }
            }
        }
        return runCatching {
            val filter = IntentFilter(SnapshotContract.ACTION_REQUEST_CATEGORY_ORDER)
            ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
            log("category order receiver registered")
            true
        }.getOrElse {
            log("register category order receiver failed: ${it.javaClass.name}: ${it.message}")
            false
        }
    }

    /** 注册配置变更广播（幂等由调用方保证）。只做刷新，不杀进程。 */
    fun registerConfigChanged(
        context: Context,
        onChanged: () -> Unit,
        log: (String) -> Unit
    ): Boolean {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action != ACTION_CONFIG_CHANGED) return
                if (!isTrustedModuleSender(ctx, this)) return
                runCatching {
                    log("config changed broadcast received")
                    onChanged()
                }.onFailure { log("onConfigChanged failed: ${it.javaClass.name}: ${it.message}") }
            }
        }
        return runCatching {
            val filter = IntentFilter(ACTION_CONFIG_CHANGED)
            ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
            log("config changed receiver registered")
            true
        }.getOrElse {
            log("register config changed receiver failed: ${it.javaClass.name}: ${it.message}")
            false
        }
    }

    fun register(
        context: Context,
        mainHandler: Handler,
        log: (String) -> Unit
    ): Boolean {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != ACTION_RESTART_LAUNCHER) return
                if (!isTrustedModuleSender(context, this)) return
                log("restart launcher requested by module")
                mainHandler.postDelayed(
                    {
                        log("killing launcher process to reload drawer config")
                        Process.killProcess(Process.myPid())
                    },
                    500L
                )
            }
        }

        return runCatching {
            val filter = IntentFilter(ACTION_RESTART_LAUNCHER)
            ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
            log("restart launcher receiver registered")
            true
        }.getOrElse {
            log("register restart launcher receiver failed: ${it.javaClass.name}: ${it.message}")
            false
        }
    }
}
