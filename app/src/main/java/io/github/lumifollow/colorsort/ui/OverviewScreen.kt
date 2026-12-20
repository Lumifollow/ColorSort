package io.github.lumifollow.colorsort.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.button.Button
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogPlacement
import com.itos.coui.dialog.Dialog
import com.itos.coui.dialog.InputDialog
import com.itos.coui.icons.CouiIcons
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider as CouiDivider
import com.itos.coui.layout.Group
import com.itos.coui.scroll.couiVerticalScroll
import com.itos.coui.scroll.rememberCouiOverscrollEffect
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.textfield.TextField as CouiTextField
import com.itos.coui.theme.CouiColor
import com.itos.coui.theme.CouiTheme
import io.github.lumifollow.colorsort.model.EditableCategory
import io.github.lumifollow.colorsort.model.effectiveAppCount
import io.github.lumifollow.colorsort.model.explicitPackageToCategory
import io.github.lumifollow.colorsort.model.generateUniqueCategoryAlias

/**
 * 概览页的弹窗状态。由 AppShell 持有，供概览页正文与底栏两侧附件（新建/保存）共用；
 * 弹窗仍在 [OverviewScreen] 里渲染。
 */
@Stable
class OverviewUiState {
    var editIndex by mutableStateOf<Int?>(null)
    var showEditor by mutableStateOf(false)
    var showNewCategory by mutableStateOf(false)
    var pendingDelete by mutableStateOf<Int?>(null)
    var showSaveConfirm by mutableStateOf(false)
}

/**
 * 首页（概览）：状态摘要 + 分类管理。
 *
 * 布局：全屏滚动容器 + 悬浮顶栏/底栏，滚动内容在栏位下穿过；
 * 卡片使用 COUI Group（24dp 圆角 + 16dp 边距），行使用 COUI Item（24dp 彩色图标 + 16sp 标题 + 13sp 摘要）。
 */
@Composable
fun OverviewScreen(
    vm: DrawerViewModel,
    state: DrawerViewModel.UiState,
    ui: OverviewUiState,
    scrollState: ScrollState,
    contentPadding: PaddingValues,
    onOpenCategory: (EditableCategory) -> Unit
) {
    val dark = CouiTheme.isDark
    val colors = CouiPageDefaults.themeColors(dark)
    val overscroll = rememberCouiOverscrollEffect()

    val categories = state.categories
    val explicit = remember(categories) { categories.explicitPackageToCategory() }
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
    val total = categories.size
    val installed = state.displayApps.size
    val classified = state.displayApps.count { it.packageName in labels }
    val unclassified = (installed - classified).coerceAtLeast(0)

    val visibleCategoryItems = remember(
        categories,
        explicit,
        autoOther,
        installedPackageNames,
        state.displayApps,
        state.hideEmptySystemCategories
    ) {
        categories.mapIndexed { index, category ->
            index to category.effectiveAppCount(
                explicit,
                autoOther,
                installedPackageNames,
                state.displayApps
            )
        }.filter { (_, appCount) ->
            !state.hideEmptySystemCategories || appCount > 0
        }
    }

    val (dialogBackdrop, dialogMaterial) = rememberDrawerDialogMaterial()
    val destructive = if (dark) CouiColor.Night.RED else CouiColor.Day.RED

    Column(
        modifier = Modifier
            .fillMaxSize()
            .consumeWindowInsets(contentPadding)
            .couiVerticalScroll(scrollState, overscrollEffect = overscroll)
            .padding(contentPadding)
            .padding(bottom = CouiPageDefaults.groupSpacing)
    ) {
        // 状态卡：LSPosed 注入状态（真实探测结果 + 彩色状态徽标）+ 分类统计
        val blue = if (dark) CouiColor.Night.BLUE else CouiColor.Day.BLUE
        val green = if (dark) CouiColor.Night.GREEN else CouiColor.Day.GREEN
        val orange = if (dark) CouiColor.Night.ORANGE else CouiColor.Day.ORANGE
        val red = if (dark) CouiColor.Night.RED else CouiColor.Day.RED
        val hookState = state.hookInjected
        val statusColor = when (hookState) {
            true -> green
            false -> red
            null -> orange
        }
        val statusLabel = when (hookState) {
            true -> "已生效"
            false -> "未生效"
            null -> "检测中"
        }
        val statusIcon = when (hookState) {
            true -> CouiIcons.Filled.ShieldCheck
            false -> CouiIcons.Filled.Info
            null -> CouiIcons.Filled.Radar
        }
        val statusDetail = when (hookState) {
            true -> buildString {
                append("已注入 ").append(LAUNCHER_PACKAGE)
                val extras = buildList {
                    if (state.desktopVersion.isNotBlank()) add("桌面 v${state.desktopVersion}")
                    if (state.hookVersion.isNotBlank()) add("Hook v${state.hookVersion}")
                }
                if (extras.isNotEmpty()) append("\n").append(extras.joinToString(" · "))
            }
            false -> "桌面进程未响应探测\n请启用模块并勾选桌面作用域后重启桌面"
            null -> if (state.loading) "正在读取配置…" else "正在探测桌面进程 $LAUNCHER_PACKAGE…"
        }

        Group {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(statusColor.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = statusIcon,
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                        tint = statusColor
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CouiText(text = "LSPosed 状态", kind = CouiTextKind.ItemTitle, color = colors.title)
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(statusColor.copy(alpha = 0.14f))
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            CouiText(text = statusLabel, kind = CouiTextKind.ItemSummary, color = statusColor)
                        }
                    }
                    Spacer(Modifier.height(CouiPageDefaults.summarySpacing))
                    CouiText(text = statusDetail, kind = CouiTextKind.ItemSummary, color = colors.summary)
                }
                if (hookState != null) {
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { vm.recheckHook() },
                        style = CouiButtonStyle.Transparent,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) { CouiButtonText("重检") }
                }
            }
            CouiDivider(startIndent = 16.dp, endIndent = 16.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(28.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatItem("分类", total.toString(), blue)
                StatItem("已分类", classified.toString(), green)
                StatItem("未分类", unclassified.toString(), orange)
            }
        }

        // 分类列表：分组卡片 + 52dp 行 + 彩色图标 + 细分隔
        Group(title = "分类（${visibleCategoryItems.size}）") {
            Column {
                if (categories.isEmpty()) {
                    DrawerEmptyHint("还没有分类，点底栏右侧 + 新建")
                } else if (visibleCategoryItems.isEmpty()) {
                    DrawerEmptyHint("空分类已隐藏，可在设置中关闭「隐藏空分类」")
                }
                visibleCategoryItems.forEachIndexed { position, (index, appCount) ->
                    val cat = vm.editing.getOrNull(index) ?: return@forEachIndexed
                    // 点击整行跳转到应用页并预选目标分类与筛选；右侧提供编辑、删除按钮
                    DrawerPreference(
                        modifier = Modifier.heightIn(min = 52.dp),
                        title = cat.title,
                        summary = "${cat.alias} · $appCount 个应用",
                        value = if (cat.isSystem) "系统" else null,
                        showChevron = false,
                        onClick = { onOpenCategory(cat) },
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Button(
                                    modifier = Modifier.size(44.dp),
                                    onClick = {
                                        ui.editIndex = index
                                        ui.showEditor = true
                                    },
                                    style = CouiButtonStyle.Transparent,
                                    contentPadding = PaddingValues(0.dp)
                                ) {
                                    Icon(
                                        imageVector = CouiIcons.Filled.Pen,
                                        contentDescription = "编辑 ${cat.title}",
                                        modifier = Modifier.size(22.dp),
                                        tint = colors.accent
                                    )
                                }
                                Button(
                                    modifier = Modifier.size(44.dp),
                                    onClick = { ui.pendingDelete = index },
                                    style = CouiButtonStyle.Transparent,
                                    contentPadding = PaddingValues(0.dp)
                                ) {
                                    Icon(
                                        imageVector = CouiIcons.Filled.Delete,
                                        contentDescription = "删除 ${cat.title}",
                                        modifier = Modifier.size(22.dp),
                                        tint = destructive
                                    )
                                }
                            }
                        }
                    )
                    if (position != visibleCategoryItems.lastIndex) {
                        CouiDivider(
                            startIndent = CouiPageDefaults.rowPadding,
                            endIndent = CouiPageDefaults.rowPadding
                        )
                    }
                }
            }
        }

        if (ui.showEditor) {
            CategoryEditorDialog(
                initial = ui.editIndex?.let { vm.editing.getOrNull(it) },
                categories = vm.editing,
                editingIndex = ui.editIndex,
                material = dialogMaterial,
                backdrop = dialogBackdrop,
                onDismiss = { ui.showEditor = false },
                onConfirm = { title, alias ->
                    val idx = ui.editIndex
                    if (idx == null) {
                        // 新建的自定义分类插到第一个系统分类之前（列表顶部）
                        val insertAt = vm.editing.indexOfFirst { it.isSystem }
                            .let { if (it >= 0) it else vm.editing.size }
                        vm.editing.add(
                            insertAt,
                            EditableCategory(
                                alias = alias,
                                title = title,
                                packages = emptyList(),
                                isSystem = false
                            )
                        )
                    } else {
                        val old = vm.editing.getOrNull(idx)
                        if (old == null) {
                            ui.showEditor = false
                            return@CategoryEditorDialog
                        }
                        vm.editing[idx] = old.copy(title = title, alias = alias)
                    }
                    vm.publishEditing()
                    ui.showEditor = false
                }
            )
        }

        if (ui.showNewCategory) {
            // 单输入框弹窗，内部标识自动生成
            NewCategoryInputDialog(
                material = dialogMaterial,
                backdrop = dialogBackdrop,
                onDismiss = { ui.showNewCategory = false },
                onConfirm = { title ->
                    val alias = generateUniqueCategoryAlias(title, vm.editing, null)
                    val insertAt = vm.editing.indexOfFirst { it.isSystem }
                        .let { if (it >= 0) it else vm.editing.size }
                    vm.editing.add(
                        insertAt,
                        EditableCategory(
                            alias = alias,
                            title = title,
                            packages = emptyList(),
                            isSystem = false
                        )
                    )
                    vm.publishEditing()
                    ui.showNewCategory = false
                }
            )
        }

        ui.pendingDelete?.let { idx ->
            Dialog(
                onDismissRequest = { ui.pendingDelete = null },
                title = "删除分类？",
                message = vm.editing.getOrNull(idx)?.let { "「${it.title}」下的应用会回到未分类状态。" } ?: "",
                placement = CouiDialogPlacement.Center,
                confirmAction = CouiDialogAction(
                    "删除",
                    onClick = {
                        if (vm.editing.size <= 1) {
                            vm.postMessage("至少保留一个分类")
                        } else if (idx in vm.editing.indices) {
                            vm.editing.removeAt(idx)
                            vm.publishEditing()
                        }
                        ui.pendingDelete = null
                    },
                    style = CouiButtonStyle.Primary
                ),
                dismissAction = CouiDialogAction("取消", { ui.pendingDelete = null }),
                material = dialogMaterial,
                backdrop = dialogBackdrop
            )
        }
    }
}

@Composable
private fun StatItem(label: String, value: String, color: androidx.compose.ui.graphics.Color) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(
            text = value,
            fontSize = 24.sp,
            lineHeight = 28.sp,
            fontWeight = FontWeight.SemiBold,
            color = color
        )
        CouiText(
            text = label,
            kind = CouiTextKind.ItemSummary,
            color = CouiTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 输入弹窗：标题 + 单输入框 + 取消/确定。 */
@Composable
private fun NewCategoryInputDialog(
    material: com.itos.coui.dialog.CouiDialogMaterial?,
    backdrop: com.itos.coui.backdrop.CouiBackdrop?,
    onDismiss: () -> Unit,
    onConfirm: (title: String) -> Unit
) {
    val dark = CouiTheme.isDark
    val draft = rememberTextFieldState()
    val name = draft.text.toString().trim()

    InputDialog(
        state = draft,
        onDismissRequest = onDismiss,
        confirmAction = CouiDialogAction(
            text = "确定",
            onClick = { if (name.isNotEmpty()) onConfirm(name) },
            enabled = name.isNotEmpty(),
            style = CouiButtonStyle.Primary
        ),
        dismissAction = CouiDialogAction("取消", onDismiss),
        dark = dark,
        accent = CouiTheme.colorSchemeFor(dark).accent,
        title = "新建分类",
        message = "内部标识会根据名称自动生成",
        placeholder = "例如：效率套件",
        material = material,
        backdrop = backdrop
    )
}

@Composable
private fun CategoryEditorDialog(
    initial: EditableCategory?,
    categories: List<EditableCategory>,
    editingIndex: Int?,
    material: com.itos.coui.dialog.CouiDialogMaterial?,
    backdrop: com.itos.coui.backdrop.CouiBackdrop?,
    onDismiss: () -> Unit,
    onConfirm: (title: String, alias: String) -> Unit
) {
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var alias by remember { mutableStateOf(initial?.alias ?: "") }
    var error by remember { mutableStateOf<String?>(null) }
    val colors = CouiPageDefaults.themeColors()

    Dialog(
        onDismissRequest = onDismiss,
        title = if (initial == null) "新建分类" else "编辑分类",
        message = error,
        placement = CouiDialogPlacement.Center,
        confirmAction = CouiDialogAction(
            "确定",
            onClick = {
                val t = title.trim()
                if (t.isEmpty()) {
                    error = "分类名称不能为空"
                    return@CouiDialogAction
                }
                val a = alias.trim().ifEmpty {
                    generateUniqueCategoryAlias(t, categories, editingIndex)
                }
                val dup = categories.withIndex().any { (i, c) -> i != editingIndex && c.alias == a }
                if (dup) {
                    error = "内部标识已存在：$a"
                    return@CouiDialogAction
                }
                onConfirm(t, a)
            },
            style = CouiButtonStyle.Primary
        ),
        dismissAction = CouiDialogAction("取消", onDismiss),
        material = material,
        backdrop = backdrop
    ) {
        DrawerDialogContent {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                CouiText(
                    text = "分类名称",
                    kind = CouiTextKind.ItemSummary,
                    color = colors.summary
                )
                Spacer(Modifier.height(6.dp))
                CouiTextField(
                    value = title,
                    onValueChange = { title = it; error = null },
                    placeholder = "例如：效率套件",
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                CouiText(
                    text = "内部标识（留空自动生成）",
                    kind = CouiTextKind.ItemSummary,
                    color = colors.summary
                )
                Spacer(Modifier.height(6.dp))
                CouiTextField(
                    value = alias,
                    onValueChange = { alias = it; error = null },
                    placeholder = "例如：tools",
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
