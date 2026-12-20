package io.github.lumifollow.colorsort.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.itos.coui.backdrop.CouiBackdrop
import com.itos.coui.backdrop.couiBackdrop
import com.itos.coui.backdrop.rememberCouiBackdrop
import com.itos.coui.button.Button
import com.itos.coui.button.CouiButtonColors
import com.itos.coui.button.CouiButtonDefaults
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.checkbox.Checkbox
import com.itos.coui.chip.ChipTabRow
import com.itos.coui.chip.CouiChipTabItem
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogMaterial
import com.itos.coui.dialog.InputDialog
import com.itos.coui.effect.couiButtonFeedback
import com.itos.coui.icons.CouiIcons
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider as CouiDivider
import com.itos.coui.search.SearchBar
import com.itos.coui.search.rememberCouiSearchBarState
import com.itos.coui.shape.CouiShape
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.text.rememberCouiTextStyle
import com.itos.coui.theme.CouiColor
import com.itos.coui.theme.CouiTheme
import io.github.lumifollow.colorsort.model.CATEGORY_LABEL_SEPARATOR
import io.github.lumifollow.colorsort.model.InstalledApp
import io.github.lumifollow.colorsort.model.UNCATEGORIZED_FILTER_LABEL
import io.github.lumifollow.colorsort.model.assignPackageToCategory
import io.github.lumifollow.colorsort.model.effectivePackages
import io.github.lumifollow.colorsort.model.explicitPackageToCategory

/**
 * 应用页：已安装应用列表 + 搜索 + 按分类筛选 + 勾选归属 + 手动添加包名。
 *
 * 勾选语义：
 *  - 勾上 → 从所有分类移除该包名后追加到当前目标分类；
 *  - 已保存到当前分类的应用锁定不可取消，
 *    新勾选但未保存的可取消。
 * 目标分类通过 chips 切换，默认第一个分类。
 *
 * 全屏 LazyColumn 从顶栏/底栏下穿过，搜索栏使用 COUI SearchBar，
 * 分类/筛选用 ChipTabRow，应用项为连续分组卡片（首尾 24dp 圆角、内部细分隔）。
 */
/** 应用页的筛选与搜索状态：由宿主持有，便于概览页跳转时预选分类与筛选。 */
@Stable
class AppsUiState {
    var selectedAlias by mutableStateOf<String?>(null)
    var selectedCategoryFilter by mutableStateOf<String?>(null)
    var query by mutableStateOf("")
    var searching by mutableStateOf(false)
    var showManualDialog by mutableStateOf(false)
    var openCategoryTick by mutableIntStateOf(0)

    /** 从概览页分类跳转：选中目标分类与归属筛选，并清空搜索。 */
    fun openCategory(alias: String, title: String) {
        selectedAlias = alias
        selectedCategoryFilter = title
        query = ""
        searching = false
        showManualDialog = false
        openCategoryTick++
    }
}

@Composable
fun AppsScreen(
    vm: DrawerViewModel,
    state: DrawerViewModel.UiState,
    ui: AppsUiState,
    listState: LazyListState,
    contentPadding: PaddingValues
) {
    val context = LocalContext.current
    LaunchedEffect(ui.openCategoryTick) {
        if (ui.openCategoryTick > 0) listState.scrollToItem(0)
    }
    val query = ui.query
    val searching = ui.searching
    val selectedAlias = ui.selectedAlias
    val selectedCategoryFilter = ui.selectedCategoryFilter
    val showManualDialog = ui.showManualDialog
    val dark = CouiTheme.isDark
    val colors = CouiPageDefaults.themeColors(dark)
    val categories = state.categories

    // 目标分类：优先用户选择，否则第一个分类
    val target = categories.firstOrNull { it.alias == selectedAlias } ?: categories.firstOrNull()

    val explicit = remember(categories) {
        categories.explicitPackageToCategory()
    }
    val autoOther = remember(
        state.autoNewAppsToOther,
        state.displayApps,
        state.baselinePackages,
        explicit
    ) {
        autoOtherPackages(
            state.autoNewAppsToOther,
            state.displayApps,
            state.baselinePackages,
            explicit
        )
    }
    val installedPackageNames = remember(state.displayApps) {
        state.displayApps.map { it.packageName }.toSet()
    }
    val labels = remember(
        categories,
        explicit,
        autoOther,
        installedPackageNames,
        state.displayApps
    ) {
        packageCategoryLabels(
            categories,
            explicit,
            autoOther,
            installedPackageNames,
            state.displayApps
        )
    }
    val selectedPackages = remember(
        target,
        explicit,
        autoOther,
        installedPackageNames
    ) {
        target?.effectivePackages(
            explicit,
            autoOther,
            installedPackageNames
        )?.toSet() ?: emptySet()
    }
    val categoryFilterOptions = remember(categories) {
        categories.map { it.title }.distinct()
    }
    val targetChipItems = remember(categories) {
        categories.map { CouiChipTabItem(it.alias, it.title) }
    }
    val filterChipItems = remember(categoryFilterOptions) {
        buildList {
            add(CouiChipTabItem(FILTER_KEY_ALL, "全部"))
            categoryFilterOptions.forEach { add(CouiChipTabItem(FILTER_KEY_CAT_PREFIX + it, it)) }
            add(CouiChipTabItem(FILTER_KEY_UNCATEGORIZED, UNCATEGORIZED_FILTER_LABEL))
        }
    }
    val filterSelectedKey: Any = when (val filter = selectedCategoryFilter) {
        null -> FILTER_KEY_ALL
        UNCATEGORIZED_FILTER_LABEL -> FILTER_KEY_UNCATEGORIZED
        else -> FILTER_KEY_CAT_PREFIX + filter
    }
    /** 「已保存归属」反查表：包名 -> 分类 alias。 */
    val savedOwnerByPackage = remember(state.savedCategories) {
        val map = HashMap<String, String>(64)
        state.savedCategories.forEach { cat ->
            cat.packages.forEach { pkg -> if (pkg !in map) map[pkg] = cat.alias }
        }
        map
    }

    // 装机变化（安装/卸载/更新）时自动重读装机列表与 displayApps
    DisposableEffect(context, vm) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                vm.refreshInstalledApps()
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        runCatching {
            ContextCompat.registerReceiver(
                context,
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        }
        onDispose {
            runCatching {
                context.unregisterReceiver(receiver)
            }
        }
    }

    val filtered = remember(
        query,
        state.displayApps,
        selectedPackages,
        labels,
        selectedCategoryFilter
    ) {
        val q = query.trim()
        val searched = if (q.isBlank()) {
            state.displayApps
        } else {
            state.displayApps.filter { app ->
                app.label.contains(q, ignoreCase = true) ||
                    app.packageName.contains(q, ignoreCase = true)
            }
        }

        val categoryFiltered = selectedCategoryFilter?.let { filterLabel ->
            searched.filter { app ->
                val label = labels[app.packageName]
                if (filterLabel == UNCATEGORIZED_FILTER_LABEL) {
                    label == null
                } else {
                    label?.split(CATEGORY_LABEL_SEPARATOR)?.contains(filterLabel) == true
                }
            }
        } ?: searched

        categoryFiltered.sortedByDescending { it.packageName in selectedPackages }
    }

    // COUI 官方搜索栏状态（受控：查询与展开由宿主持有）
    val searchState = rememberCouiSearchBarState(searching)
    val searchBackdrop = rememberCouiBackdrop()
    val (dialogBackdrop, dialogMaterial) = rememberDrawerDialogMaterial()

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        // 顶栏/底栏高度作为 LazyColumn 内部 contentPadding，列表在其下方穿过且可滚出最后一屏
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding(),
            bottom = contentPadding.calculateBottomPadding() + CouiPageDefaults.groupSpacing
        )
    ) {
        // 搜索栏 + 手动添加
        item(key = "search_bar") {
            Box(Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .couiBackdrop(searchBackdrop)
                        .background(colors.background)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SearchBar(
                        modifier = Modifier.weight(1f),
                        state = searchState,
                        query = query,
                        onQueryChange = { ui.query = it },
                        onExpandedChange = { expanded ->
                            ui.searching = expanded
                            if (!expanded) ui.query = ""
                        },
                        placeholder = "搜索应用名称或包名",
                        cancelText = "取消",
                        clearDescription = "清空搜索",
                        dark = dark,
                        backdrop = searchBackdrop
                    )
                    if (!searching) {
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = {
                                if (target == null) {
                                    vm.postMessage("请先新建分类")
                                } else {
                                    ui.showManualDialog = true
                                }
                            },
                            style = CouiButtonStyle.Secondary
                        ) { CouiButtonText("手动添加") }
                    }
                }
            }
        }

        // 目标分类选择
        if (categories.isNotEmpty()) {
            item(key = "target_label") {
                CouiText(
                    text = "目标分类：${target?.title ?: "（未选择）"}",
                    kind = CouiTextKind.GroupTitle,
                    color = colors.summary,
                    modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp)
                )
            }
            item(key = "target_chips") {
                key("target_chips") {
                    ChipTabStrip(
                        items = targetChipItems,
                        selectedKey = target?.alias,
                        onSelectedKeyChange = { alias -> ui.selectedAlias = alias as String }
                    )
                }
            }
        }

        // 归属筛选
        item(key = "filter_label") {
            CouiText(
                text = "筛选：${selectedCategoryFilter ?: "全部"}",
                kind = CouiTextKind.GroupTitle,
                color = colors.summary,
                modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp)
            )
        }
        item(key = "filter_chips") {
            key("filter_chips") {
                ChipTabStrip(
                    items = filterChipItems,
                    selectedKey = filterSelectedKey,
                    onSelectedKeyChange = { selected ->
                        ui.selectedCategoryFilter = when (selected) {
                            FILTER_KEY_ALL -> null
                            FILTER_KEY_UNCATEGORIZED -> UNCATEGORIZED_FILTER_LABEL
                            else -> selected.toString().removePrefix(FILTER_KEY_CAT_PREFIX)
                        }
                    }
                )
            }
        }

        item(key = "count") {
            CouiText(
                text = "共 ${filtered.size} 个应用",
                kind = CouiTextKind.GroupFooter,
                color = colors.summary,
                modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp)
            )
        }

        itemsIndexed(filtered, key = { _, app -> app.componentName }) { index, app ->
            // 锁定基线取「已落库」的 savedCategories，不能用编辑态 categories，
            // 否则刚勾选（未保存）的项会被当成已保存直接锁死，取消不了。
            val savedOwner = savedOwnerByPackage[app.packageName]
            val targetAlias = target?.alias
            val checked = targetAlias != null && app.packageName in selectedPackages
            val locked = checked && savedOwner == targetAlias
            AppRow(
                app = app,
                checked = checked,
                locked = locked,
                categoryLabel = labels[app.packageName] ?: UNCATEGORIZED_FILTER_LABEL,
                first = index == 0,
                last = index == filtered.lastIndex,
                showDivider = index != filtered.lastIndex,
                onToggle = { wantChecked ->
                    val alias = target?.alias
                    val catIndex = if (alias != null) {
                        vm.editing.indexOfFirst { it.alias == alias }
                    } else -1
                    if (alias != null && catIndex >= 0) {
                        if (wantChecked) {
                            vm.editing.assignPackageToCategory(catIndex, app.packageName)
                            vm.publishEditing()
                        } else if (savedOwner != alias) {
                            // 已保存到当前分类的项锁定不可取消；只允许撤销本次新勾选的项
                            val cat = vm.editing.getOrNull(catIndex)
                            if (cat != null) {
                                vm.editing[catIndex] = cat.copy(
                                    packages = cat.packages.filter { it != app.packageName }
                                )
                                vm.publishEditing()
                            }
                        }
                    }
                }
            )
        }
    }

    if (showManualDialog) {
        ManualPackageDialog(
            targetTitle = target?.title ?: "",
            material = dialogMaterial,
            backdrop = dialogBackdrop,
            onDismiss = { ui.showManualDialog = false },
            onConfirm = { pkg ->
                val alias = target?.alias
                val catIndex = if (alias != null) {
                    vm.editing.indexOfFirst { it.alias == alias }
                } else -1
                if (catIndex >= 0) {
                    vm.editing.assignPackageToCategory(catIndex, pkg)
                    vm.publishEditing()
                    vm.refreshInstalledApps()
                }
                ui.showManualDialog = false
            }
        )
    }
}

/** 归属筛选 chips 的 key（带前缀，避免和分类标题撞 key 触发 ChipTabRow 的唯一性校验）。 */
private const val FILTER_KEY_ALL = "filter:all"
private const val FILTER_KEY_UNCATEGORIZED = "filter:uncategorized"
private const val FILTER_KEY_CAT_PREFIX = "filter:cat:"

/**
 * 分类胶囊栏。
 *
 * API 34+ 直接用 COUI 官方 [ChipTabRow]（原生玻璃材质、自带弹簧滚动与两侧渐隐遮罩）；
 * API < 34 时回退到自绘胶囊 Row（ChipTab 依赖 RuntimeShader，34 以下不可用）。
 */
@Composable
private fun ChipTabStrip(
    items: List<CouiChipTabItem>,
    selectedKey: Any?,
    onSelectedKeyChange: (Any) -> Unit
) {
    if (items.isEmpty() || selectedKey == null) return
    if (Build.VERSION.SDK_INT >= 34) {
        val backdrop = rememberCouiBackdrop()
        val background = CouiTheme.colorScheme.background
        Box(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .couiBackdrop(backdrop)
                    .background(background)
            )
            ChipTabRow(
                modifier = Modifier.fillMaxWidth(),
                items = items,
                selectedKey = selectedKey,
                onSelectedKeyChange = onSelectedKeyChange,
                backdrop = backdrop,
                dark = CouiTheme.isDark,
                itemSpacing = 8.dp
            )
        }
    } else {
        val dark = CouiTheme.isDark
        val activeColors = CouiButtonDefaults.primaryColors(dark)
        val idleColors = CouiButtonDefaults.secondaryColors(dark)
        val textStyle = rememberCouiTextStyle(CouiTextKind.Button)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEach { item ->
                key(item.key) {
                    val active = item.key == selectedKey
                    ButtonChip(
                        label = item.label,
                        active = active,
                        colors = if (active) activeColors else idleColors,
                        textStyle = textStyle,
                        onClick = { onSelectedKeyChange(item.key) }
                    )
                }
            }
        }
    }
}

/** 低版本回退胶囊。 */
@Composable
private fun ButtonChip(
    label: String,
    active: Boolean,
    colors: CouiButtonColors,
    textStyle: TextStyle,
    onClick: () -> Unit
) {
    val source = remember { MutableInteractionSource() }
    val resolved = remember(textStyle, colors.content, active) {
        textStyle.copy(color = colors.content, textAlign = TextAlign.Center)
    }
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
            .background(colors.surface, com.itos.coui.shape.CouiCapsuleShape)
            .clickable(
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        BasicText(
            text = label,
            style = resolved,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ManualPackageDialog(
    targetTitle: String,
    material: CouiDialogMaterial?,
    backdrop: CouiBackdrop?,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val dark = CouiTheme.isDark
    val draft = rememberTextFieldState()
    val packageName = draft.text.toString().trim()

    InputDialog(
        state = draft,
        onDismissRequest = onDismiss,
        confirmAction = CouiDialogAction(
            text = "加入",
            onClick = { if (packageName.isNotEmpty()) onConfirm(packageName) },
            enabled = packageName.isNotEmpty(),
            style = CouiButtonStyle.Primary
        ),
        dismissAction = CouiDialogAction("取消", onDismiss),
        dark = dark,
        accent = CouiTheme.colorSchemeFor(dark).accent,
        title = "手动添加包名",
        message = "加入目标分类：$targetTitle",
        placeholder = "例如：com.example.app",
        material = material,
        backdrop = backdrop
    )
}

@Composable
private fun AppRow(
    app: InstalledApp,
    checked: Boolean,
    locked: Boolean,
    categoryLabel: String,
    first: Boolean,
    last: Boolean,
    showDivider: Boolean,
    onToggle: (Boolean) -> Unit
) {
    val dark = CouiTheme.isDark
    val colors = CouiPageDefaults.themeColors(dark)
    val rowSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(
        topStart = if (first) 24.dp else 0.dp,
        topEnd = if (first) 24.dp else 0.dp,
        bottomStart = if (last) 24.dp else 0.dp,
        bottomEnd = if (last) 24.dp else 0.dp
    )
    val rowInteraction = if (locked) Modifier else {
        Modifier
            .couiButtonFeedback(dark, rowSource, true, list = true)
            .toggleable(
                value = checked,
                interactionSource = rowSource,
                indication = null,
                role = Role.Checkbox,
                onValueChange = onToggle
            )
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.card)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(rowInteraction)
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .semantics { contentDescription = "${app.label}，${app.packageName}" },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(
                    bitmap = remember(app.componentName) { app.icon.asImageBitmap() },
                    contentDescription = null,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CouiShape(12.dp, 2f))
                )
                Column(modifier = Modifier.weight(1f).padding(start = 14.dp)) {
                    CouiText(
                        text = app.label,
                        kind = CouiTextKind.ItemTitle,
                        color = colors.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(CouiPageDefaults.summarySpacing))
                    CouiText(
                        text = "$categoryLabel · ${app.packageName}",
                        kind = CouiTextKind.ItemSummary,
                        color = if (categoryLabel == UNCATEGORIZED_FILTER_LABEL) colors.summary else colors.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Checkbox(
                    modifier = Modifier.padding(start = 16.dp).size(24.dp),
                    checked = checked,
                    enabled = true
                )
            }
            if (showDivider) {
                CouiDivider(startIndent = 16.dp + 40.dp + 14.dp, endIndent = 16.dp)
            }
        }
    }
}
