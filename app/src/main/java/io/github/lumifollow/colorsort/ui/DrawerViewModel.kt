package io.github.lumifollow.colorsort.ui

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewModelScope
import io.github.lumifollow.colorsort.BuildConfig
import io.github.lumifollow.colorsort.RemotePrefsExporter
import io.github.lumifollow.colorsort.data.ConfigRepository
import io.github.lumifollow.colorsort.data.DrawerConfigCodec
import io.github.lumifollow.colorsort.data.SharedPreferencesPrefsSource
import io.github.lumifollow.colorsort.data.SystemCategorySnapshot
import io.github.lumifollow.colorsort.model.EditableCategory
import io.github.lumifollow.colorsort.model.InstalledApp
import io.github.lumifollow.colorsort.model.explicitPackageToCategory
import io.github.lumifollow.colorsort.model.loadAppsForPackages
import io.github.lumifollow.colorsort.model.loadInstalledApps
import io.github.lumifollow.colorsort.model.loadMissingIcons
import io.github.lumifollow.colorsort.model.pruneEmptyCategories
import io.github.lumifollow.colorsort.model.toDrawerConfig
import io.github.lumifollow.colorsort.model.toEditableCategories
import io.github.lumifollow.colorsort.xposed.SnapshotContract
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 设置页状态宿主。
 *
 * 线程模型：
 *  - prefs / PackageManager 读写走 [Dispatchers.IO]，主线程只做状态更新；
 *  - ViewModel 通过 [ConfigRepository] 访问数据。
 */
class DrawerViewModel(app: Application) : AndroidViewModel(app) {

    private val repository: ConfigRepository by lazy {
        ConfigRepository(SharedPreferencesPrefsSource.open(app.applicationContext))
    }

    data class UiState(
        val loading: Boolean = true,
        val installedApps: List<InstalledApp> = emptyList(),
        /** 已安装 launcher 列表 + 配置/自动归类引用但不在 launcher 列表里的包。 */
        val displayApps: List<InstalledApp> = emptyList(),
        /** 开启「新应用默认进其他」时记录的装机基线包名。 */
        val baselinePackages: Set<String> = emptySet(),
        /** 编辑态（含未保存的改动），列表页展示用。 */
        val categories: List<EditableCategory> = emptyList(),
        /** 已落库的基线（prefs 里的那份），用于「已保存项锁定」判定，不随编辑态变化。 */
        val savedCategories: List<EditableCategory> = emptyList(),
        val snapshot: SystemCategorySnapshot = SystemCategorySnapshot.EMPTY,
        val autoNewAppsToOther: Boolean = false,
        val hideEmptySystemCategories: Boolean = false,
        val debugLogEnabled: Boolean = false,
        /** 已记忆的抽屉分类顺序（alias -> order）；空表示未记忆，沿用桌面自身顺序。 */
        val categoryOrder: Map<String, Int> = emptyMap(),
        val configJson: String = "",
        /** null = 正在检测，true = 桌面进程已响应探测，false = 未响应。 */
        val hookInjected: Boolean? = null,
        val hookCount: Int = 0,
        /** 当前桌面（com.android.launcher）版本名，来自 hook 应答。 */
        val desktopVersion: String = "",
        /** 运行在桌面进程里的 hook 模块版本名，来自 hook 应答。 */
        val hookVersion: String = "",
        val message: String? = null
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    /** 编辑态：UI 直接修改，保存后才写入配置。 */
    val editing: MutableList<EditableCategory> = mutableListOf()

    init {
        refresh()
    }

    /** 重新读配置 + 系统快照 + 装机列表（IO 线程）。 */
    fun refresh() {
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true)
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val app = getApplication<Application>()
                    val apps = loadInstalledApps(app, loadIcons = false)
                    val config = repository.config()
                    val snapshot = repository.systemCategorySnapshot()
                    val baseline = repository.baselinePackages()
                    val autoOther = repository.autoNewAppsToOther()
                    val editable = config.toEditableCategories(snapshot.packagesByAlias)
                    val display = buildDisplayApps(
                        context = app,
                        apps = apps,
                        categories = editable,
                        titles = snapshot.appTitles,
                        loadIcons = false
                    )
                    Loaded(
                        apps = apps,
                        displayApps = display,
                        baseline = baseline,
                        editable = editable,
                        snapshot = snapshot,
                        autoOther = autoOther,
                        hideEmpty = repository.hideEmptySystemCategories(),
                        debugLog = repository.debugLogEnabled(),
                        categoryOrder = config.categoryOrder,
                        json = DrawerConfigCodec.encode(config, pretty = true),
                        hookCount = 0
                    ).also {
                        // 同步导出 LSPosed 远程文件快照（IO 线程，失败不影响 UI）
                        RemotePrefsExporter.exportBlocking(app)
                    }
                }
            }
            loaded.onSuccess { l ->
                editing.clear()
                editing.addAll(l.editable)
                // 先展示配置与列表，再异步探测 Hook 状态，避免探测超时拖慢首屏
                _state.value = _state.value.copy(
                    loading = false,
                    installedApps = l.apps,
                    displayApps = l.displayApps,
                    baselinePackages = l.baseline,
                    categories = l.editable,
                    savedCategories = l.editable,
                    snapshot = l.snapshot,
                    autoNewAppsToOther = l.autoOther,
                    hideEmptySystemCategories = l.hideEmpty,
                    debugLogEnabled = l.debugLog,
                    categoryOrder = l.categoryOrder,
                    configJson = l.json,
                    hookCount = 0,
                    hookInjected = null,
                    desktopVersion = "",
                    hookVersion = ""
                )
                launch {
                    val probe = probeHookStatus()
                    _state.value = _state.value.copy(
                        hookCount = if (probe.injected) 1 else 0,
                        hookInjected = probe.injected,
                        desktopVersion = probe.launcherVersion,
                        hookVersion = probe.hookVersion
                    )
                }
                fillIconsAsync(getApplication(), l.displayApps)
            }.onFailure { t ->
                _state.value = _state.value.copy(
                    loading = false,
                    message = "读取配置失败：${t.javaClass.simpleName}"
                )
            }
        }
    }

    /** 包安装/卸载/变更广播回调：仅重读装机列表与 displayApps（IO 线程）。 */
    fun refreshInstalledApps() {
        viewModelScope.launch {
            val categoriesSnapshot = editing.toList()
            val snapshot = _state.value.snapshot
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val app = getApplication<Application>()
                    val apps = loadInstalledApps(app, loadIcons = false)
                    val baseline = repository.baselinePackages()
                    val display = buildDisplayApps(
                        context = app,
                        apps = apps,
                        categories = categoriesSnapshot,
                        titles = snapshot.appTitles,
                        loadIcons = false
                    )
                    InstalledAppsSnapshot(apps, display, baseline)
                }
            }
            result.onSuccess { p ->
                _state.value = _state.value.copy(
                    installedApps = p.apps,
                    displayApps = p.displayApps,
                    baselinePackages = p.baselinePackages
                )
                fillIconsAsync(getApplication(), p.displayApps)
            }
        }
    }

    /** 后台补齐应用图标，完成后仅替换仍缺图标的条目，避免首屏等待图标加载。 */
    private fun fillIconsAsync(app: Application, apps: List<InstalledApp>) {
        if (apps.isEmpty() || apps.all { it.icon != null }) return
        viewModelScope.launch {
            val withIcons = withContext(Dispatchers.IO) {
                runCatching { loadMissingIcons(app, apps) }.getOrNull()
            } ?: return@launch
            val iconByComponent = withIcons.associate { it.componentName to it.icon }
            val cur = _state.value
            val installed = cur.installedApps.map { item ->
                if (item.icon != null) item else item.copy(icon = iconByComponent[item.componentName])
            }
            val display = cur.displayApps.map { item ->
                if (item.icon != null) item else item.copy(icon = iconByComponent[item.componentName])
            }
            _state.value = cur.copy(installedApps = installed, displayApps = display)
        }
    }

    /**
     * 显示列表：已安装 launcher 应用 + 配置/系统快照引用但不在 launcher 列表里的包。
     * autoOther 只会从已显示的包里选，不会引入新的缺失包，因此这里引用集合取
     * explicit packages + nativePackages 即可得到完整结果。
     */
    private fun buildDisplayApps(
        context: android.content.Context,
        apps: List<InstalledApp>,
        categories: List<EditableCategory>,
        titles: Map<String, String>,
        loadIcons: Boolean = true
    ): List<InstalledApp> {
        val installedPackageNames = apps.map { it.packageName }.toSet()
        val referencedPackageNames = categories
            .flatMap { it.packages + it.nativePackages }
            .toSet()
        val missingPackages = referencedPackageNames - installedPackageNames

        return (apps + loadAppsForPackages(context, missingPackages, titles, loadIcons))
            .distinctBy { it.componentName }
            .sortedWith(
                compareBy<InstalledApp> { it.label.lowercase() }
                    .thenBy { it.packageName }
            )
    }

    /**
     * hook 注入状态探测：
     * 向 com.android.launcher 进程发 ACTION_HOOK_PING 广播，注册在 hook 侧的接收器
     * 立即回 ACTION_HOOK_PONG（带模块版本与桌面版本）。有应答 = 已注入生效，
     * 超时无应答 = 未生效（模块未启用 / 未勾选作用域 / 桌面进程未重启加载新 hook）。
     */
    private suspend fun probeHookStatus(): HookProbe {
        val app = getApplication<Application>()
        val reply = CompletableDeferred<HookProbe>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != SnapshotContract.ACTION_HOOK_PONG) return
                if (!reply.isCompleted) {
                    reply.complete(
                        HookProbe(
                            injected = true,
                            launcherVersion = intent.getStringExtra(SnapshotContract.EXTRA_LAUNCHER_VERSION).orEmpty(),
                            hookVersion = intent.getStringExtra(SnapshotContract.EXTRA_HOOK_VERSION).orEmpty()
                        )
                    )
                }
            }
        }
        val filter = IntentFilter(SnapshotContract.ACTION_HOOK_PONG)
        val registered = runCatching {
            ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
            true
        }.getOrDefault(false)
        if (!registered) return HookProbe(injected = false, launcherVersion = "", hookVersion = "")
        return withContext(Dispatchers.IO) {
            try {
                runCatching {
                    app.sendBroadcast(
                        Intent(SnapshotContract.ACTION_HOOK_PING).setPackage(LAUNCHER_PACKAGE)
                    )
                }
                withTimeoutOrNull(HOOK_PROBE_TIMEOUT_MS) { reply.await() }
                    ?: HookProbe(injected = false, launcherVersion = "", hookVersion = "")
            } finally {
                runCatching { app.unregisterReceiver(receiver) }
            }
        }
    }

    /** 「重新检测」：先把状态置回检测中，再重新发探测广播。 */
    fun recheckHook() {
        viewModelScope.launch {
            _state.value = _state.value.copy(hookInjected = null)
            val probe = probeHookStatus()
            _state.value = _state.value.copy(
                hookInjected = probe.injected,
                hookCount = if (probe.injected) 1 else 0,
                desktopVersion = probe.launcherVersion,
                hookVersion = probe.hookVersion
            )
        }
    }

    private data class HookProbe(
        val injected: Boolean,
        val launcherVersion: String,
        val hookVersion: String
    )

    private companion object {
        const val HOOK_PROBE_TIMEOUT_MS = 1500L
        const val CATEGORY_ORDER_QUERY_TIMEOUT_MS = 1500L
        const val MAX_IMPORT_CHARS = 2_000_000
    }

    /** 最近一次导入时被自动清理掉的 0 应用分类数量（供导入后的提示文案复用）。 */
    private var lastImportRemoved: Int = 0

    /** 将当前编辑态写入配置，成功后请求重启桌面。 */
    fun saveAndRestart(restart: Boolean = true, successNote: String? = null) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    repository.saveEditable(editing.toList(), _state.value.categoryOrder)
                }
            }
            result.onSuccess { outcome ->
                when (outcome) {
                    is SaveOutcome.Invalid ->
                        _state.value = _state.value.copy(message = outcome.message)
                    is SaveOutcome.Written -> {
                        if (!outcome.ok) {
                            _state.value = _state.value.copy(message = "配置写入验证失败")
                            return@onSuccess
                        }
                        val prefix = if (successNote.isNullOrBlank()) "" else "$successNote，"
                        if (restart) {
                            notifyConfigChanged(getApplication())
                            val sent = requestLauncherRestart(getApplication())
                            _state.value = _state.value.copy(
                                message = if (sent) "${prefix}保存成功，已请求重启桌面" else "${prefix}保存成功，但发送重启桌面请求失败"
                            )
                        } else {
                            _state.value = _state.value.copy(message = "${prefix}保存成功")
                        }
                        // 落库成功：把已保存基线推进到当前编辑态，新勾选的项此时才转为锁定
                        _state.value = _state.value.copy(savedCategories = editing.toList())
                        RemotePrefsExporter.exportAsync(getApplication())
                        refreshConfigJson()
                    }
                }
            }.onFailure { t ->
                _state.value = _state.value.copy(message = "保存失败：${t.javaClass.simpleName}")
            }
        }
    }

    private suspend fun refreshConfigJson() {
        val json = withContext(Dispatchers.IO) {
            runCatching {
                DrawerConfigCodec.encode(repository.config(), pretty = true)
            }.getOrDefault("")
        }
        _state.value = _state.value.copy(configJson = json)
    }

    /** 开关：新应用默认进「其他」。开启时用当前装机包名初始化 baseline。 */
    fun setAutoNewAppsToOther(enabled: Boolean) {
        viewModelScope.launch {
            val packages = _state.value.installedApps.map { it.packageName }
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val res = repository.setAutoNewAppsToOther(enabled, packages)
                    res to repository.baselinePackages()
                }
            }
            r.onSuccess { (res, baseline) ->
                if (res.ok) {
                    notifyConfigChanged(getApplication())
                    RemotePrefsExporter.exportAsync(getApplication())
                }
                _state.value = _state.value.copy(
                    autoNewAppsToOther = enabled,
                    baselinePackages = baseline,
                    message = if (res.ok) null else "开关写入验证失败"
                )
            }.onFailure {
                _state.value = _state.value.copy(message = "开关保存失败：${it.javaClass.simpleName}")
            }
        }
    }

    fun setHideEmptySystemCategories(enabled: Boolean) {
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching { repository.setHideEmptySystemCategories(enabled) }
            }
            r.onSuccess { res ->
                if (res.ok) {
                    notifyConfigChanged(getApplication())
                    RemotePrefsExporter.exportAsync(getApplication())
                }
                _state.value = _state.value.copy(
                    hideEmptySystemCategories = enabled,
                    message = if (res.ok) null else "开关写入验证失败"
                )
            }.onFailure {
                _state.value = _state.value.copy(message = "开关保存失败：${it.javaClass.simpleName}")
            }
        }
    }

    fun setDebugLogEnabled(enabled: Boolean) {
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching { repository.setDebugLogEnabled(enabled) }
            }
            r.onSuccess { res ->
                if (res.ok) {
                    notifyConfigChanged(getApplication())
                    RemotePrefsExporter.exportAsync(getApplication())
                }
                _state.value = _state.value.copy(
                    debugLogEnabled = enabled,
                    message = if (res.ok) null else "开关写入验证失败"
                )
            }.onFailure {
                _state.value = _state.value.copy(message = "开关保存失败：${it.javaClass.simpleName}")
            }
        }
    }

    /** 把诊断信息 + config_json + Hook logcat 写入用户选择的文档 URI（IO 线程）。 */
    fun writeDebugLogToUri(uri: Uri) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val out = getApplication<Application>().contentResolver.openOutputStream(uri)
                        ?: error("open output stream failed")
                    out.bufferedWriter(Charsets.UTF_8).use { writer -> writer.write(buildDebugLogText()) }
                }.isSuccess
            }
            postMessage(if (ok) "调试日志已导出" else "导出调试日志失败")
        }
    }

    private fun buildDebugLogText(): String {
        val s = _state.value
        val sb = StringBuilder()
        sb.appendLine("ColorSort 调试日志")
        sb.appendLine("导出时间: " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date()))
        sb.appendLine("模块版本: v${BuildConfig.VERSION_NAME}")
        sb.appendLine("设备: ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        sb.appendLine("作用域: $LAUNCHER_PACKAGE")
        sb.appendLine(
            "LSPosed 注入状态: " + when {
                s.loading -> "正在读取配置"
                s.hookInjected == true -> buildString {
                    append("已注入（${LAUNCHER_PACKAGE}")
                    if (s.desktopVersion.isNotBlank()) append("，桌面 v${s.desktopVersion}")
                    if (s.hookVersion.isNotBlank()) append("，Hook v${s.hookVersion}")
                    append("）")
                }
                s.hookInjected == false -> "未生效（桌面进程未响应探测）"
                else -> "检测中"
            }
        )
        sb.appendLine("分类数: ${s.categories.size}（已保存 ${s.savedCategories.size}）")
        sb.appendLine("应用数: ${s.displayApps.size}")
        sb.appendLine("已记忆抽屉顺序: ${s.categoryOrder.size} 个分类")
        sb.appendLine(
            "开关: autoNewAppsToOther=${s.autoNewAppsToOther}, " +
                "hideEmptySystemCategories=${s.hideEmptySystemCategories}, " +
                "debugLogEnabled=${s.debugLogEnabled}"
        )
        sb.appendLine()
        sb.appendLine("==== config_json ====")
        val json = runCatching {
            DrawerConfigCodec.encode(
                editing.toList().toDrawerConfig(categoryOrder = s.categoryOrder),
                pretty = true
            )
        }.getOrElse { s.configJson }
        sb.appendLine(json.ifBlank { "（空）" })
        sb.appendLine()
        sb.appendLine("==== logcat (tag: ColorSort) ====")
        val logcat = collectDrawerLogcat()
        sb.appendLine(logcat.ifBlank { "（暂无 tag=ColorSort 的 logcat 记录；复现问题后再导出）" })
        return sb.toString()
    }

    /** 读取 tag=ColorSort 的 logcat：优先 root（launcher 进程日志），失败再退回本进程可读日志。 */
    private fun collectDrawerLogcat(): String {
        fun runCapture(vararg cmd: String): String = runCatching {
            val process = ProcessBuilder(*cmd).redirectErrorStream(true).start()
            val buffer = StringBuilder()
            val reader = Thread {
                runCatching {
                    process.inputStream.bufferedReader().use { r -> buffer.append(r.readText()) }
                }
            }.apply { isDaemon = true; start() }
            val finished = process.waitFor(4, TimeUnit.SECONDS)
            if (!finished) runCatching { process.destroyForcibly() }
            runCatching { reader.join(500) }
            buffer.toString()
        }.getOrDefault("")

        val root = runCapture("su", "-c", "logcat -d -t 3000 -s ColorSort:V")
        if (root.isNotBlank() && !root.contains("Permission Denial") && !root.contains("not found")) {
            return root.trim()
        }
        return runCapture("logcat", "-d", "-t", "3000", "-s", "ColorSort:V").trim()
    }

    /**
     * 从 JSON 文本恢复配置（导入）。解析失败返回 false，不覆盖当前编辑态。
     *
     * 导入时自动清理「0 应用分类」（判定见 [pruneEmptyCategories]）：
     * 装机列表为空（refresh 尚未完成）时跳过清理，绝不把全部清空。
     */
    fun applyImportedJson(json: String): Boolean {
        val cfg = DrawerConfigCodec.decodeConfig(json)
        if (cfg.categories.isEmpty()) return false
        val state = _state.value
        val restoredAll = cfg.toEditableCategories(state.snapshot.packagesByAlias)
        val installedNames = state.installedApps.map { it.packageName }.toSet()
        val restored = if (installedNames.isEmpty()) {
            lastImportRemoved = 0
            restoredAll
        } else {
            val autoOther = autoOtherPackages(
                autoNewAppsToOther = state.autoNewAppsToOther,
                displayApps = state.displayApps,
                baselinePackages = state.baselinePackages,
                explicitPackageToCategory = restoredAll.explicitPackageToCategory()
            )
            val pruned = restoredAll.pruneEmptyCategories(installedNames, autoOther)
            lastImportRemoved = restoredAll.size - pruned.size
            pruned
        }
        editing.clear()
        editing.addAll(restored)
        _state.value = state.copy(
            categories = restored,
            savedCategories = restored,
            categoryOrder = cfg.categoryOrder,
            message = if (lastImportRemoved > 0) {
                "已恢复备份并自动清理 $lastImportRemoved 个 0 应用分类，保存并重启后生效"
            } else {
                "已恢复备份，保存并重启后生效"
            }
        )
        refreshInstalledApps()
        return true
    }

    /** 手动清理当前编辑态里的 0 应用分类（不直接落库，提示用户保存并重启）。 */
    fun pruneEmptyCategoriesNow() {
        val state = _state.value
        val installedNames = state.installedApps.map { it.packageName }.toSet()
        if (installedNames.isEmpty()) {
            postMessage("应用列表尚未加载完成，请稍后再试")
            return
        }
        val current = editing.toList()
        val autoOther = autoOtherPackages(
            autoNewAppsToOther = state.autoNewAppsToOther,
            displayApps = state.displayApps,
            baselinePackages = state.baselinePackages,
            explicitPackageToCategory = current.explicitPackageToCategory()
        )
        val pruned = current.pruneEmptyCategories(installedNames, autoOther)
        val removed = current.size - pruned.size
        if (removed == 0) {
            postMessage("没有 0 应用的分类需要清理")
            return
        }
        editing.clear()
        editing.addAll(pruned)
        _state.value = state.copy(
            categories = pruned,
            message = "已清理 $removed 个 0 应用分类，保存并重启后生效"
        )
    }

    /** UI 主动投递提示（如备份/恢复结果）。 */
    fun postMessage(text: String) {
        _state.value = _state.value.copy(message = text)
    }

    /** 把当前编辑态导出成 JSON 写入用户选择的文档 URI（IO 线程）。 */
    fun writeBackupToUri(uri: Uri, json: String) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val out = getApplication<Application>().contentResolver.openOutputStream(uri)
                        ?: error("open output stream failed")
                    out.bufferedWriter(Charsets.UTF_8).use { writer -> writer.write(json) }
                }.isSuccess
            }
            postMessage(if (ok) "配置已备份" else "备份失败")
        }
    }

    /**
     * 从用户选择的文档 URI 读取 JSON 并恢复配置（IO 线程）。
     *
     * 导入即生效：解析成功后立刻落库 + 通知 hook + 请求重启桌面，
     * 导入后自动保存并请求重启桌面。
     */
    fun restoreFromUri(uri: Uri) {
        viewModelScope.launch {
            val json = withContext(Dispatchers.IO) {
                runCatching {
                    val input = getApplication<Application>().contentResolver.openInputStream(uri)
                        ?: error("open input stream failed")
                    input.bufferedReader(Charsets.UTF_8).use { reader ->
                        val out = StringBuilder()
                        val buffer = CharArray(8192)
                        while (true) {
                            val read = reader.read(buffer)
                            if (read < 0) break
                            if (out.length + read > MAX_IMPORT_CHARS) return@use null
                            out.append(buffer, 0, read)
                        }
                        out.toString()
                    }
                }.getOrNull()
            }
            if (json == null || !applyImportedJson(json)) {
                consumeMessage()
                postMessage("恢复失败，请检查备份文件")
                return@launch
            }
            val note = if (lastImportRemoved > 0) "已自动清理 $lastImportRemoved 个 0 应用分类" else null
            saveAndRestart(restart = true, successNote = note)
        }
    }

    fun consumeMessage() {
        if (_state.value.message != null) {
            _state.value = _state.value.copy(message = null)
        }
    }

    /** 编辑态变化后同步给 UI 的轻量刷新（只更新列表引用，不落库）。 */
    fun publishEditing() {
        _state.value = _state.value.copy(categories = editing.toList())
    }

    /**
     * 恢复默认：清空自定义分类与全部分类归属，回到官方 14 个空分类。
     * 同时清空 savedCategories，使锁定基线归零。
     * 只改内存编辑态，需用户再点「保存并重启」才落库。
     */
    fun resetToDefault() {
        editing.clear()
        editing.addAll(io.github.lumifollow.colorsort.model.OFFICIAL_CATEGORIES)
        _state.value = _state.value.copy(
            categories = editing.toList(),
            savedCategories = emptyList(),
            categoryOrder = emptyMap(),
            message = "已恢复默认，保存并重启后生效"
        )
    }

    /** 当前编辑态 + 已记忆顺序的备份 JSON（备份配置入口使用）。 */
    fun buildBackupJson(): String = DrawerConfigCodec.encode(
        editing.toList().toDrawerConfig(categoryOrder = _state.value.categoryOrder),
        pretty = true
    )

    /**
     * 记忆当前抽屉分类顺序：向 launcher hook 请求当前显示顺序，写入 config_json 的 category_order。
     * hook 不可用时退回系统分类快照中的分类顺序。
     */
    fun rememberCategoryOrder() {
        viewModelScope.launch {
            val order = withContext(Dispatchers.IO) {
                val fromHook = runCatching { queryHookCategoryOrder() }.getOrNull()
                fromHook?.takeIf { it.isNotEmpty() } ?: snapshotCategoryOrder()
            }
            if (order.isEmpty()) {
                postMessage("未获取到当前抽屉顺序，请先打开一次抽屉并重启桌面后重试")
                return@launch
            }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val save = repository.saveCategoryOrder(order)
                    if (save.ok) {
                        // 先把最新 prefs 快照推到 lspd 远程文件，保证下次桌面重启能读到
                        RemotePrefsExporter.exportBlocking(getApplication())
                    }
                    save
                }
            }
            result.onSuccess { save ->
                if (!save.ok) {
                    postMessage("抽屉顺序写入验证失败")
                    return@onSuccess
                }
                notifyConfigChanged(getApplication())
                RemotePrefsExporter.exportAsync(getApplication())
                _state.value = _state.value.copy(
                    categoryOrder = order,
                    message = "已记忆当前抽屉顺序（${order.size} 个分类），重启桌面后沿用此顺序"
                )
                refreshConfigJson()
            }.onFailure { t ->
                postMessage("记忆抽屉顺序失败：${t.javaClass.simpleName}")
            }
        }
    }

    /** 清除已记忆的抽屉顺序，回到使用桌面自身顺序。 */
    fun clearCategoryOrder() {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val save = repository.saveCategoryOrder(emptyMap())
                    if (save.ok) {
                        RemotePrefsExporter.exportBlocking(getApplication())
                    }
                    save
                }
            }
            result.onSuccess { save ->
                if (!save.ok) {
                    postMessage("清除抽屉顺序失败")
                    return@onSuccess
                }
                notifyConfigChanged(getApplication())
                RemotePrefsExporter.exportAsync(getApplication())
                _state.value = _state.value.copy(
                    categoryOrder = emptyMap(),
                    message = "已清除抽屉顺序记忆，重启桌面后使用桌面自身顺序"
                )
                refreshConfigJson()
            }.onFailure { t ->
                postMessage("清除抽屉顺序失败：${t.javaClass.simpleName}")
            }
        }
    }

    /** 向 launcher hook 请求当前抽屉分类顺序（alias -> order），超时返回 null。 */
    private suspend fun queryHookCategoryOrder(): Map<String, Int>? {
        val app = getApplication<Application>()
        val reply = CompletableDeferred<Map<String, Int>>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != SnapshotContract.ACTION_CATEGORY_ORDER_REPLY) return
                val json = intent.getStringExtra(SnapshotContract.EXTRA_CATEGORY_ORDER_JSON) ?: return
                val parsed = parseCategoryOrderJson(json) ?: return
                if (parsed.isNotEmpty() && !reply.isCompleted) reply.complete(parsed)
            }
        }
        val filter = IntentFilter(SnapshotContract.ACTION_CATEGORY_ORDER_REPLY)
        val registered = runCatching {
            ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
            true
        }.getOrDefault(false)
        if (!registered) return null
        return try {
            runCatching {
                app.sendBroadcast(
                    Intent(SnapshotContract.ACTION_REQUEST_CATEGORY_ORDER).setPackage(LAUNCHER_PACKAGE)
                )
            }
            withTimeoutOrNull(CATEGORY_ORDER_QUERY_TIMEOUT_MS) { reply.await() }
        } finally {
            runCatching { app.unregisterReceiver(receiver) }
        }
    }

    private fun parseCategoryOrderJson(json: String): Map<String, Int>? = runCatching {
        val obj = org.json.JSONObject(json)
        val map = LinkedHashMap<String, Int>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val alias = keys.next().trim()
            if (alias.isNotEmpty()) {
                map[alias] = obj.getInt(alias)
            }
        }
        map
    }.getOrNull()

    /** hook 无应答时的兜底：按最近一次系统分类快照中的分类先后顺序生成顺序表。 */
    private fun snapshotCategoryOrder(): Map<String, Int> {
        val aliases = _state.value.snapshot.categories
            .map { it.alias.trim() }
            .filter { it.isNotEmpty() && it != "suggestion" }
            .distinct()
        if (aliases.isEmpty()) return emptyMap()
        return LinkedHashMap<String, Int>().apply {
            aliases.forEachIndexed { index, alias -> put(alias, index) }
        }
    }

    private data class Loaded(
        val apps: List<InstalledApp>,
        val displayApps: List<InstalledApp>,
        val baseline: Set<String>,
        val editable: List<EditableCategory>,
        val snapshot: SystemCategorySnapshot,
        val autoOther: Boolean,
        val hideEmpty: Boolean,
        val debugLog: Boolean,
        val categoryOrder: Map<String, Int>,
        val json: String,
        val hookCount: Int
    )

    private data class InstalledAppsSnapshot(
        val apps: List<InstalledApp>,
        val displayApps: List<InstalledApp>,
        val baselinePackages: Set<String>
    )
}
