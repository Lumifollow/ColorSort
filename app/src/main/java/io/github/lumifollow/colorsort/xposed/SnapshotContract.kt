package io.github.lumifollow.colorsort.xposed

/**
 * 广播契约（hook 进程 ↔ 模块 App 进程）：
 *  - 桌面分类页构建完成后，hook 广播 ColorOS 原生分类归属快照，
 *    由 [io.github.lumifollow.colorsort.SystemCategorySnapshotReceiver] 落库；
 *  - 模块 App 发送注入状态探测，hook 收到后立即应答并携带版本信息。
 */
object SnapshotContract {
    const val MODULE_PACKAGE = "io.github.lumifollow.colorsort"

    const val ACTION_SYSTEM_CATEGORY_SNAPSHOT =
        "io.github.lumifollow.colorsort.action.SYSTEM_CATEGORY_SNAPSHOT"

    const val EXTRA_SYSTEM_CATEGORY_JSON = "system_category_json"

    /** 模块 App -> launcher hook 的注入状态探测（发送后 hook 立即回 ACTION_HOOK_PONG）。 */
    const val ACTION_HOOK_PING =
        "io.github.lumifollow.colorsort.action.HOOK_PING"

    /** launcher hook -> 模块 App 的探测应答，携带版本信息。 */
    const val ACTION_HOOK_PONG =
        "io.github.lumifollow.colorsort.action.HOOK_PONG"

    const val EXTRA_HOOK_VERSION = "hook_version"
    const val EXTRA_LAUNCHER_VERSION = "launcher_version"
    const val EXTRA_TIMESTAMP = "timestamp"
}
