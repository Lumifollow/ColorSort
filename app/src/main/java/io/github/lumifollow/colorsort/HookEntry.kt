package io.github.lumifollow.colorsort

import android.annotation.SuppressLint
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import io.github.lumifollow.colorsort.data.DrawerConfig
import io.github.lumifollow.colorsort.data.PrefsContract
import io.github.lumifollow.colorsort.xposed.SnapshotContract
import io.github.lumifollow.colorsort.xposed.ProviderPrefsSource
import io.github.lumifollow.colorsort.xposed.XposedConfigProvider
import io.github.lumifollow.colorsort.xposed.XposedLauncherRestart
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import org.json.JSONArray
import org.json.JSONObject
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.IdentityHashMap

/**
 * LSPosed 入口（libxposed API 102），运行在 com.android.launcher 进程，
 * 将模块配置应用到 ColorOS 桌面抽屉分类页。
 *
 * 主要 Hook：
 *  1) ItemInfo.getRealEnumCategoryType：覆盖应用所属分类，新应用可归入 other；
 *  2) AppCategoryType.getCategoryTitle(Context, String)：返回自定义分类标题；
 *  3) AlphabeticalAppsList.updateAdapterItems：按原生拖拽顺序与配置重排 mApps 副本，
 *     采集并广播原生分类快照；
 *  4) AppCategoryType.saveItemsOrder / restoreCategoryOrder：捕获 / 清除原生拖拽顺序；
 *  5) Application.attach：获取 launcher Context 并挂载 Hook。
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi")
class HookEntry : XposedModule() {

    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }

    private var launcherContext: Context? = null
    private var configProvider: XposedConfigProvider? = null
    private var prefsSource: ProviderPrefsSource? = null
    private var hasHookedLauncher = false
    private var restartReceiverRegistered = false
    private var hookPingReceiverRegistered = false
    private var configChangedReceiverRegistered = false

    /** 已安装的 Hook 数量（自检用）。 */
    @Volatile
    private var hookedCount: Int = 0

    /** 最近一次捕获的原生拖拽顺序（alias -> categoryFolderOrder）。 */
    @Volatile
    private var latestNativeOrderMap: Map<String, Int>? = null

    private val officialCategoryAliases = setOf(
        "suggestion",
        "communicate",
        "tools",
        "photos",
        "entertainment",
        "shopping",
        "games",
        "travel",
        "health",
        "work",
        "finance",
        "education",
        "read",
        "carrier",
        "other"
    )

    // 钩子进程内的原生分类快照
    private val nativeCategoryPackages = LinkedHashMap<String, MutableSet<String>>()
    private val nativeCategoryAppTitles = LinkedHashMap<String, MutableMap<String, String>>()
    private var pendingSystemSnapshotBroadcast: Runnable? = null
    private var lastSystemSnapshotJson: String? = null

    // ------------------------------------------------------------------
    // libxposed 生命周期
    // ------------------------------------------------------------------

    override fun onPackageLoaded(param: XposedModuleInterface.PackageLoadedParam) {
        runCatching {
            if (param.packageName != TARGET_PACKAGE) return
            logAlways("onPackageLoaded: pkg=${param.packageName}")
            log("onPackageLoaded: pkg=${param.packageName}")
            // 在 Application 创建前挂 attach，才能拿到 launcher Context
            hookApplicationAttach()
        }.onFailure { logError("onPackageLoaded failed", it) }
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        runCatching {
            if (param.packageName != TARGET_PACKAGE) return

            val classLoader = param.classLoader
            log("onPackageReady: pkg=${param.packageName}, cl=$classLoader")

            // launcher Context 只使用 Application.attach 传入的实例（包名 com.android.launcher）。
            val ctx = launcherContext
            if (ctx != null) {
                onLauncherContextReady(ctx)
            } else {
                logAlways("onPackageReady: launcherContext=null, wait Application.attach")
            }

            hookLauncher(classLoader)
        }.onFailure { logError("onPackageReady failed", it) }
    }

    // ------------------------------------------------------------------
    // Hook 装配
    // ------------------------------------------------------------------

    private fun hookLauncher(classLoader: ClassLoader) {
        if (hasHookedLauncher) return
        hasHookedLauncher = true
        log("hookLauncher called")

        runCatching { hookItemInfoCategory(classLoader) }
            .onFailure { logError("hookItemInfoCategory failed", it) }

        runCatching { hookGetCategoryTitle(classLoader) }
            .onFailure { logError("hookGetCategoryTitle failed", it) }

        runCatching { hookCategoryBuildByNativeOrder(classLoader) }
            .onFailure { logError("hookCategoryBuildByNativeOrder failed", it) }

        log("hookLauncher done, installed=$hookedCount")
    }

    /** Hook Application.attach(Context)：获取 launcher Context。 */
    private var attachHooked = false

    private fun hookApplicationAttach() {
        if (attachHooked) return
        runCatching {
            val attach = Application::class.java.getDeclaredMethod("attach", Context::class.java)
            hook(attach, object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val result = chain.proceed()
                    runCatching {
                        if (launcherContext == null) {
                            val baseContext = chain.args.getOrNull(0) as? Context
                            if (baseContext != null) {
                                // 使用包名为 com.android.launcher 的普通 Context。
                                val ctx = baseContext
                                launcherContext = ctx
                                logAlways(
                                    "Application.attach: launcher ctx pkg=${ctx.packageName}, uid=${android.os.Process.myUid()}"
                                )
                                onLauncherContextReady(ctx)
                            }
                        }
                    }.onFailure { logError("Application.attach after failed", it) }
                    return result
                }
            })
            attachHooked = true
            hookedCount++
            log("hook Application.attach success")
        }.onFailure { logError("hookApplicationAttach failed", it) }
    }

    // ------------------------------------------------------------------
    // Hook #1：ItemInfo.getRealEnumCategoryType —— 应用属于哪个分类
    // ------------------------------------------------------------------

    private fun hookItemInfoCategory(classLoader: ClassLoader) {
        runCatching {
            val clazz = findClass("com.android.launcher3.model.data.ItemInfo", classLoader)
            val methods = findMethodsByName(clazz, "getRealEnumCategoryType")
            if (methods.isEmpty()) {
                log("hookItemInfoCategory: getRealEnumCategoryType not found, skip")
                return
            }

            methods.forEach { method ->
                runCatching {
                    hook(method, object : XposedInterface.Hooker {
                        override fun intercept(chain: XposedInterface.Chain): Any? {
                            val original = chain.proceed()
                            return runCatching {
                                val itemInfo = chain.thisObject
                                val pkg = getPackageNameFromAppInfo(itemInfo)
                                    ?: return@runCatching original
                                val oldType = original as? String

                                val config = getConfig()
                                val newType = config.packageToCategory[pkg]

                                if (newType != null && newType != oldType) {
                                    newType
                                } else if (
                                    newType == null &&
                                    shouldPutNewAppToOther(pkg) &&
                                    oldType != "other"
                                ) {
                                    log("new app default to other: pkg=$pkg, oldType=$oldType")
                                    "other"
                                } else {
                                    original
                                }
                            }.getOrElse { original }
                        }
                    })
                }.onFailure { logError("hook getRealEnumCategoryType failed", it) }
            }

            hookedCount++
            log("hook ItemInfo.getRealEnumCategoryType success: ${methods.size} method(s)")
        }.onFailure { logError("hookItemInfoCategory failed", it) }
    }

    // ------------------------------------------------------------------
    // Hook #2：AppCategoryType.getCategoryTitle(Context, String) —— 自定义分类标题
    // ------------------------------------------------------------------

    private fun hookGetCategoryTitle(classLoader: ClassLoader) {
        runCatching {
            val clazz = findClass("com.android.launcher3.allapps.appcategory.AppCategoryType", classLoader)
            val method = findMethodsByName(clazz, "getCategoryTitle").firstOrNull {
                it.parameterCount == 2 &&
                    it.parameterTypes[0] == Context::class.java &&
                    it.parameterTypes[1] == String::class.java
            } ?: run {
                log("hookGetCategoryTitle: getCategoryTitle(Context, String) not found, skip")
                return
            }

            hook(method, object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val original = chain.proceed()
                    return runCatching {
                        val categoryType = chain.args.getOrNull(1) as? String
                            ?: return@runCatching original

                        val config = getConfig()
                        val customTitle = config.categoryTitles[categoryType]

                        if (customTitle != null && categoryType !in officialCategoryAliases) {
                            log("custom title: $categoryType -> $customTitle")
                            customTitle
                        } else {
                            original
                        }
                    }.getOrElse { original }
                }
            })

            hookedCount++
            log("hook getCategoryTitle success")
        }.onFailure { logError("hookGetCategoryTitle failed", it) }
    }

    // ------------------------------------------------------------------
    // Hook #3：AlphabeticalAppsList.updateAdapterItems —— 分类构建 + 原生顺序 + 快照
    // ------------------------------------------------------------------

    private fun hookCategoryBuildByNativeOrder(classLoader: ClassLoader) {
        runCatching {
            val appsListClass = findClass("com.android.launcher3.allapps.AlphabeticalAppsList", classLoader)
            val appsField = findFieldInHierarchy(appsListClass, "mApps")
            val categoryPageField = findFieldInHierarchy(appsListClass, "mIsCategoryPage")
            val categoryItemsField = findFieldInHierarchy(appsListClass, "mCategoryAdapterItems")

            if (appsField == null || categoryPageField == null) {
                log("hookCategoryBuildByNativeOrder: required fields not found, skip")
                return
            }

            val updateAdapterItemsMethods = findMethodsByName(appsListClass, "updateAdapterItems")
            if (updateAdapterItemsMethods.isEmpty()) {
                log("hookCategoryBuildByNativeOrder: updateAdapterItems not found, skip")
                return
            }

            /*
             * 分类项可能持有 mApps 的子列表。不能在构建后 clear/addAll 原列表，
             * 否则子列表会变为无效状态，点击分类时会导致桌面崩溃。
             * 因此始终在独立副本中排序和构建。
             */
            updateAdapterItemsMethods.forEach { method ->
                runCatching {
                    hook(method, object : XposedInterface.Hooker {
                        override fun intercept(chain: XposedInterface.Chain): Any? {
                            val thisObject = chain.thisObject
                            var originalApps: Any? = null

                            // ---- before 段：按原生顺序 + 配置重排 mApps 的独立副本 ----
                            runCatching {
                                val isCategoryPage = runCatching {
                                    categoryPageField.getBoolean(thisObject)
                                }.getOrDefault(false)
                                if (!isCategoryPage) return@runCatching

                                @Suppress("UNCHECKED_CAST")
                                val apps = runCatching {
                                    appsField.get(thisObject) as? MutableList<Any>
                                }.getOrNull() ?: return@runCatching

                                val categoryApps = ArrayList(apps)

                                val config = getConfig()
                                val orderMap = getCurrentNativeOrderMap()

                                sortAppsForCategoryBuild(
                                    apps = categoryApps,
                                    orderMap = orderMap,
                                    config = config
                                )
                                appsField.set(thisObject, categoryApps)
                                originalApps = apps

                                if (isDebugLogEnabled()) {
                                    val categorySequence = categoryApps
                                        .mapNotNull { getEffectiveCategoryAlias(it, config) }
                                        .distinct()
                                    log("category build sequence=$categorySequence, orderMap=$orderMap")
                                }
                            }.onFailure { logError("updateAdapterItems before failed", it) }

                            // ---- proceed：调用原方法 ----
                            var proceedResult: Any? = null
                            var thrown: Throwable? = null
                            try {
                                proceedResult = chain.proceed()
                            } catch (t: Throwable) {
                                thrown = t
                            }

                            // ---- after 段：采集原生分类快照，再还原 mApps ----
                            runCatching {
                                val categoryItems = runCatching {
                                    categoryItemsField?.get(thisObject) as? List<*>
                                }.getOrNull()
                                if (!categoryItems.isNullOrEmpty()) {
                                    @Suppress("UNCHECKED_CAST")
                                    updateNativeCategorySnapshotFromItems(categoryItems as List<Any>)
                                }
                            }.onFailure { logError("updateAdapterItems after failed", it) }

                            // ---- 还原 mApps 原引用，避免影响字母页 ----
                            runCatching {
                                val original = originalApps
                                if (original != null) {
                                    appsField.set(thisObject, original)
                                }
                            }.onFailure { logError("updateAdapterItems restore failed", it) }

                            if (thrown != null) throw thrown
                            return proceedResult
                        }
                    })
                }.onFailure { logError("hook updateAdapterItems(${method.name}) failed", it) }
            }

            /*
             * ColorOS 拖拽过程中会调用 saveItemsOrder。
             * 这里只捕获最新顺序，不修改、不保存任何内容。
             */
            val appCategoryTypeClass = findClass(
                "com.android.launcher3.allapps.appcategory.AppCategoryType",
                classLoader
            )

            findMethodsByName(appCategoryTypeClass, "saveItemsOrder").forEach { method ->
                runCatching {
                    hook(method, object : XposedInterface.Hooker {
                        override fun intercept(chain: XposedInterface.Chain): Any? {
                            val result = chain.proceed()
                            runCatching {
                                val items = chain.args.getOrNull(0) as? List<*>
                                    ?: return@runCatching
                                val captured = extractNativeOrderFromItems(items)
                                if (captured.isNotEmpty()) {
                                    latestNativeOrderMap = captured
                                    log("captured native drag order=$captured")
                                }
                            }.onFailure { logError("saveItemsOrder capture failed", it) }
                            return result
                        }
                    })
                }.onFailure { logError("hook saveItemsOrder failed", it) }
            }

            findMethodsByName(appCategoryTypeClass, "restoreCategoryOrder").forEach { method ->
                runCatching {
                    hook(method, object : XposedInterface.Hooker {
                        override fun intercept(chain: XposedInterface.Chain): Any? {
                            val result = chain.proceed()
                            runCatching { latestNativeOrderMap = null }
                            return result
                        }
                    })
                }.onFailure { logError("hook restoreCategoryOrder failed", it) }
            }

            hookedCount++
            log("hook category build by native order success")
        }.onFailure { logError("hookCategoryBuildByNativeOrder failed", it) }
    }

    /**
     * 按配置重排 apps 副本：每个 app 分到所属 alias 的序号，再按序号稳定排序。
     * 排序规则：原生拖拽序号优先 → 配置里自定义分类的序号 → 200。
     */
    private fun sortAppsForCategoryBuild(
        apps: MutableList<Any>,
        orderMap: Map<String, Int>,
        config: DrawerConfig
    ) {
        if (apps.size < 2) return

        val normalOrders = orderMap.values.filter { it in 0 until 200 }
        val maxNormalOrder = normalOrders.maxOrNull() ?: 0
        val configuredAliasOrder = config.categories
            .map { it.alias }
            .distinct()
            .withIndex()
            .associate { (index, alias) -> alias to index }
        val orderCache = IdentityHashMap<Any, Int>(apps.size)

        apps.forEach { appInfo ->
            val alias = getEffectiveCategoryAlias(appInfo, config)
            orderCache[appInfo] = resolveCategoryOrder(
                alias = alias,
                orderMap = orderMap,
                configuredAliasOrder = configuredAliasOrder,
                maxNormalOrder = maxNormalOrder
            )
        }

        // List.sortWith 在 Android/Java 中是稳定排序：同一分类的应用保持原始相对顺序。
        apps.sortWith { first, second ->
            val firstOrder = orderCache[first] ?: Int.MAX_VALUE
            val secondOrder = orderCache[second] ?: Int.MAX_VALUE
            firstOrder.compareTo(secondOrder)
        }
    }

    /** 模块配置优先；否则读取 ColorOS 原有类别（会经过本模块 hook 的 getRealEnumCategoryType）。 */
    private fun getEffectiveCategoryAlias(appInfo: Any, config: DrawerConfig): String? {
        val packageName = getPackageNameFromAppInfo(appInfo)
        if (packageName != null) {
            val customAlias = config.packageToCategory[packageName]
            if (customAlias != null) return customAlias
        }
        return runCatching {
            val method = appInfo.javaClass.methods.firstOrNull {
                it.name == "getRealEnumCategoryType" && it.parameterCount == 0
            }
            method?.invoke(appInfo) as? String
        }.getOrNull()
    }

    private fun resolveCategoryOrder(
        alias: String?,
        orderMap: Map<String, Int>,
        configuredAliasOrder: Map<String, Int>,
        maxNormalOrder: Int
    ): Int {
        if (alias == null) return Int.MAX_VALUE

        val savedOrder = orderMap[alias]
        if (savedOrder != null && savedOrder < 200) return savedOrder

        val customIndex = configuredAliasOrder[alias]
        if (customIndex != null) return maxNormalOrder + 1 + customIndex

        return savedOrder ?: 200
    }

    // ------------------------------------------------------------------
    // 原生拖拽顺序
    // ------------------------------------------------------------------

    private fun getCurrentNativeOrderMap(): Map<String, Int> {
        // 拖拽后的内存顺序优先，避免 SharedPreferences.apply() 尚未落盘。
        latestNativeOrderMap?.let { return it }

        val context = launcherContext ?: run {
            log("getCurrentNativeOrderMap: launcherContext=null")
            return emptyMap()
        }

        return runCatching {
            val prefs = context.getSharedPreferences(NATIVE_ORDER_PREF_NAME, Context.MODE_PRIVATE)
            val json = prefs.getString(NATIVE_ORDER_KEY, null)
            if (json.isNullOrBlank()) return@runCatching emptyMap<String, Int>()

            val result = LinkedHashMap<String, Int>()
            val jsonObject = JSONObject(json)
            val keys = jsonObject.keys()
            while (keys.hasNext()) {
                val alias = keys.next()
                result[alias] = jsonObject.getInt(alias)
            }
            result
        }.getOrElse {
            logError("read native order failed", it)
            emptyMap()
        }
    }

    /**
     * 从拖拽结果里提取「分类 alias -> 原生 categoryFolderOrder」。
     * 只取 viewType == 1 的分类项。
     */
    private fun extractNativeOrderFromItems(items: List<*>): Map<String, Int> {
        val result = LinkedHashMap<String, Int>()

        for (item in items) {
            if (item == null) continue

            val viewType = runCatching {
                val f = findFieldInHierarchy(item.javaClass, "viewType") ?: return@runCatching null
                f.getInt(item)
            }.getOrNull() ?: continue

            if (viewType != 1) continue

            val alias = runCatching {
                val f = findFieldInHierarchy(item.javaClass, "enumType") ?: return@runCatching null
                f.get(item) as? String
            }.getOrNull() ?: continue

            val order = runCatching {
                val f = findFieldInHierarchy(item.javaClass, "categoryFolderOrder") ?: return@runCatching null
                f.getInt(item)
            }.getOrNull() ?: continue

            result[alias] = order
        }

        return result
    }

    // ------------------------------------------------------------------
    // 原生分类快照：采集 + 500ms 防抖 + 广播给模块 App
    // ------------------------------------------------------------------

    private fun updateNativeCategorySnapshotFromItems(categoryItems: List<Any>) {
        val snapshot = LinkedHashMap<String, MutableSet<String>>()
        val titleSnapshot = LinkedHashMap<String, MutableMap<String, String>>()

        for (categoryItem in categoryItems) {
            val alias = getCategoryEnumType(categoryItem) ?: continue

            @Suppress("UNCHECKED_CAST")
            val itemInfoList = runCatching {
                findFieldInHierarchy(categoryItem.javaClass, "itemInfoList")
                    ?.get(categoryItem) as? List<Any>
            }.getOrNull() ?: continue

            val packages = snapshot.getOrPut(alias) { LinkedHashSet() }
            val titles = titleSnapshot.getOrPut(alias) { LinkedHashMap() }

            itemInfoList.forEach { appInfo ->
                getPackageNameFromAppInfo(appInfo)?.let { packageName ->
                    packages.add(packageName)
                    val title = getTitleFromAppInfo(appInfo)
                    if (!title.isNullOrBlank()) {
                        titles[packageName] = title
                    }
                }
            }
        }

        if (snapshot.isEmpty()) return

        if (snapshot == nativeCategoryPackages && titleSnapshot == nativeCategoryAppTitles) return

        nativeCategoryPackages.clear()
        nativeCategoryPackages.putAll(snapshot)
        nativeCategoryAppTitles.clear()
        nativeCategoryAppTitles.putAll(titleSnapshot)

        pendingSystemSnapshotBroadcast?.let { mainHandler.removeCallbacks(it) }

        val task = Runnable {
            pendingSystemSnapshotBroadcast = null
            broadcastSystemCategorySnapshot()
        }
        pendingSystemSnapshotBroadcast = task
        mainHandler.postDelayed(task, 500L)
    }

    private fun broadcastSystemCategorySnapshot() {
        val context = launcherContext ?: return

        val root = JSONObject()
        val categories = JSONArray()

        val packagesInSpecificCategories = nativeCategoryPackages
            .filterKeys { it != "other" && it != "suggestion" }
            .values
            .flatten()
            .toSet()

        nativeCategoryPackages.forEach { (alias, packages) ->
            val packagesJson = JSONArray()
            val appsJson = JSONArray()

            val normalizedPackages = if (alias == "other") {
                packages.filter { it !in packagesInSpecificCategories }
            } else {
                packages.toList()
            }

            normalizedPackages.sorted().forEach { packageName ->
                packagesJson.put(packageName)
                appsJson.put(
                    JSONObject()
                        .put("package", packageName)
                        .put("title", nativeCategoryAppTitles[alias]?.get(packageName).orEmpty())
                )
            }

            categories.put(
                JSONObject()
                    .put("alias", alias)
                    .put("packages", packagesJson)
                    .put("apps", appsJson)
            )
        }

        val json = root.put("categories", categories).toString()

        if (json == lastSystemSnapshotJson) return
        lastSystemSnapshotJson = json

        runCatching {
            context.sendBroadcast(
                Intent(SnapshotContract.ACTION_SYSTEM_CATEGORY_SNAPSHOT)
                    .setPackage(SnapshotContract.MODULE_PACKAGE)
                    .putExtra(SnapshotContract.EXTRA_SYSTEM_CATEGORY_JSON, json)
            )
            log("system category snapshot broadcasted, categories=${nativeCategoryPackages.size}")
        }.onFailure {
            logError("system category snapshot broadcast failed", it)
        }
    }

    // ------------------------------------------------------------------
    // 反射小工具
    // ------------------------------------------------------------------

    private fun getCategoryEnumType(item: Any): String? = runCatching {
        findFieldInHierarchy(item.javaClass, "enumType")?.get(item) as? String
    }.getOrNull()

    private fun getTitleFromAppInfo(appInfo: Any): String? = runCatching {
        findFieldInHierarchy(appInfo.javaClass, "title")?.get(appInfo)?.toString()
    }.getOrNull()

    /**
     * 取包名：优先从 componentName 取，取不到再退 packageName / 字符串 componentName。
     */
    private fun getPackageNameFromAppInfo(appInfo: Any?): String? {
        if (appInfo == null) return null
        return runCatching {
            val cn = findFieldInHierarchy(appInfo.javaClass, "componentName")?.get(appInfo)
            if (cn is ComponentName) return@runCatching cn.packageName

            val pn = findFieldInHierarchy(appInfo.javaClass, "packageName")?.get(appInfo) as? String
            if (!pn.isNullOrBlank()) return@runCatching pn

            val cnString = cn as? String
            if (!cnString.isNullOrBlank()) return@runCatching cnString.substringBefore('/')

            null
        }.getOrNull()
    }

    private fun findClass(name: String, classLoader: ClassLoader): Class<*> =
        Class.forName(name, false, classLoader)

    private fun findFieldInHierarchy(clazz: Class<*>, name: String): Field? {
        var c: Class<*>? = clazz
        while (c != null) {
            val f = runCatching { c.getDeclaredField(name) }.getOrNull()
            if (f != null) {
                runCatching { f.isAccessible = true }
                return f
            }
            c = c.superclass
        }
        return null
    }

    private fun findMethodsByName(clazz: Class<*>, name: String): List<Method> {
        val out = ArrayList<Method>()
        val seen = HashSet<String>()
        var c: Class<*>? = clazz
        while (c != null) {
            for (m in c.declaredMethods) {
                if (m.name == name) {
                    val key = m.name + "(" + m.parameterTypes.joinToString(",") { it.name } + ")"
                    if (seen.add(key)) out.add(m)
                }
            }
            c = c.superclass
        }
        return out
    }

    // ------------------------------------------------------------------
    // 基础设施
    // ------------------------------------------------------------------

    private fun hook(method: Method, hooker: XposedInterface.Hooker) {
        method.isAccessible = true
        hook(method).intercept(hooker)
    }

    private fun getConfig(): DrawerConfig = configProvider?.getConfig() ?: DrawerConfig.EMPTY

    private fun shouldPutNewAppToOther(packageName: String): Boolean =
        configProvider?.shouldPutNewAppToOther(packageName) ?: false

    private fun isDebugLogEnabled(): Boolean = configProvider?.isDebugLogEnabled() ?: false

    /** 兜底：onPackageReady 早于/晚于 Application.attach 时的两种时序都能拿到 Context。 */
    private fun resolveLauncherContextFromActivityThread(): Context? = runCatching {
        val activityThreadClass = Class.forName("android.app.ActivityThread")
        val current = activityThreadClass.getDeclaredMethod("currentActivityThread").invoke(null)
            ?: return@runCatching null
        val app = runCatching {
            activityThreadClass.getDeclaredMethod("getApplication").invoke(current) as? Application
        }.getOrNull()
        val ctx: Context? = app ?: runCatching {
            activityThreadClass.getDeclaredMethod("getSystemContext").invoke(current) as? Context
        }.getOrNull()
        ctx?.createDeviceProtectedStorageContext()
    }.getOrNull()

    /**
     * 注册「重启桌面」广播接收器。
     * 需要 launcher 自己的 Context；拿不到就安全跳过（不影响 Hook）。
     */
    private fun registerRestartReceiver(ctx: Context?) {
        if (restartReceiverRegistered) return
        if (ctx == null) {
            log("registerRestartReceiver: launcher context=null, skip")
            return
        }
        runCatching {
            val ok = XposedLauncherRestart.register(ctx, mainHandler, ::log)
            restartReceiverRegistered = ok
            log("registerRestartReceiver: ok=$ok")
            if (!hookPingReceiverRegistered) {
                hookPingReceiverRegistered = XposedLauncherRestart.registerHookPing(ctx, ::log)
            }
        }.onFailure { logError("registerRestartReceiver failed", it) }
    }

    /** 拿到真实 launcher Context 后：建 ContentProvider 配置源 + 注册重启接收器。幂等。 */
    private fun onLauncherContextReady(ctx: Context) {
        runCatching {
            registerRestartReceiver(ctx)

            if (configProvider == null) {
                val source = ProviderPrefsSource(
                    context = ctx,
                    onLog = ::logAlways,
                    remoteReader = ::readRemotePrefsText,
                    localCacheFile = runCatching {
                        java.io.File(ctx.filesDir, LOCAL_PREFS_CACHE_NAME)
                    }.getOrNull()
                )
                prefsSource = source
                source.refreshAsync()
                val provider = XposedConfigProvider(source, ::log)
                configProvider = provider
                provider.init()
                logAlways("onLauncherContextReady: provider initialized")
            }

            val source = prefsSource
            if (source != null) {
                if (!configChangedReceiverRegistered) {
                    configChangedReceiverRegistered = XposedLauncherRestart.registerConfigChanged(
                        ctx,
                        onChanged = { source.refreshAsync(force = true) },
                        log = ::log
                    )
                }
                // 后台预热：provider 进程冷启动可能赶不上首帧，1.2s 后再刷一次
                mainHandler.postDelayed({ source.refreshAsync() }, 1200L)
                mainHandler.postDelayed({
                    val c = getConfig()
                    logAlways(
                        "prefs check: categories=${c.categories.size}, " +
                            "debugLog=${configProvider?.isDebugLogEnabled()}"
                    )
                }, 2500L)
            }
        }.onFailure { logError("onLauncherContextReady failed", it) }
    }

    /**
     * LSPosed 远程文件通道：读取模块目录（/data/adb/lspd/modules/<user>/<pkg>/files/）
     * 下的文件文本。底层由 lspd（root）代读，绕开 SELinux 与 ColorOS 启动拦截。
     * 文件不存在 / 无权限 / 解析失败一律返回 null，不抛给调用方。
     */
    private fun readRemotePrefsText(name: String): String? = runCatching {
        val pfd = openRemoteFile(name)
        android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input ->
            String(input.readBytes(), Charsets.UTF_8)
        }
    }.getOrNull()

    /** 关键链路（模块加载 / prefs 是否读到）无条件输出，便于现场排查。 */
    private fun logAlways(message: String) {
        runCatching { Log.i(TAG, message) }
    }

    /** 仅在调试日志开关打开时输出（由 XposedConfigProvider 从 prefs 读取）。 */
    private fun log(message: String) {
        if (isDebugLogEnabled()) {
            runCatching { Log.i(TAG, message) }
        }
    }

    private fun logError(message: String, t: Throwable) {
        runCatching { Log.e(TAG, "$message: ${t.javaClass.name}: ${t.message}", t) }
    }

    companion object {
        const val TAG = "ColorSort"
        const val TARGET_PACKAGE = "com.android.launcher"

        const val NATIVE_ORDER_PREF_NAME = "category_order_prefs"
        const val NATIVE_ORDER_KEY = "item_order"

        /** launcher 私有目录下的 provider 快照缓存文件名（见 ProviderPrefsSource.localCacheFile）。 */
        const val LOCAL_PREFS_CACHE_NAME = "drawer_prefs_cache.json"
    }
}
