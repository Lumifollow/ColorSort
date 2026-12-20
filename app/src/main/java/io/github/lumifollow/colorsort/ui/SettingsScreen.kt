package io.github.lumifollow.colorsort.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.CouiDialogPlacement
import com.itos.coui.dialog.Dialog
import com.itos.coui.icons.CouiIcons
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Group
import com.itos.coui.menu.rememberCouiWindowBackdrop
import com.itos.coui.scroll.couiVerticalScroll
import com.itos.coui.scroll.rememberCouiOverscrollEffect
import com.itos.coui.sheet.BottomSheet
import com.itos.coui.sheet.CouiSheetButton
import com.itos.coui.sheet.CouiSheetDefaults
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.CouiColor
import com.itos.coui.theme.CouiTheme
import io.github.lumifollow.colorsort.BuildConfig

/**
 * 设置页：持久化开关 + 配置备份/诊断入口。
 *
 * 视觉使用 COUI 的 Group + Item 结构：分组卡片、彩色图标、开关行、带箭头的操作行。
 * 「调试日志」与「备份配置」同一逻辑：点击后通过系统文档选择器保存到用户指定位置。
 * 「查看当前 JSON 配置」使用 COUI BottomSheet 面板展示。
 */
@Composable
fun SettingsScreen(
    vm: DrawerViewModel,
    state: DrawerViewModel.UiState,
    scrollState: ScrollState,
    contentPadding: PaddingValues
) {
    val dark = CouiTheme.isDark
    val colors = CouiPageDefaults.themeColors(dark)
    val overscroll = rememberCouiOverscrollEffect()
    val jsonSheetVisible = remember { mutableStateOf(false) }
    var orderDialogVisible by remember { mutableStateOf(false) }
    var resetDialogVisible by remember { mutableStateOf(false) }
    var pendingBackupJson by remember { mutableStateOf("") }
    val windowBackdrop = rememberCouiWindowBackdrop()
    val containerHeightDp = with(LocalDensity.current) {
        LocalWindowInfo.current.containerSize.height.toDp()
    }
    val sheetMaterial = remember(dark, windowBackdrop) {
        if (windowBackdrop != null && CouiDialogDefaults.isMaterialSupported()) {
            CouiSheetDefaults.material(dark)
        } else null
    }

    val blue = if (dark) CouiColor.Night.BLUE else CouiColor.Day.BLUE
    val green = if (dark) CouiColor.Night.GREEN else CouiColor.Day.GREEN
    val orange = if (dark) CouiColor.Night.ORANGE else CouiColor.Day.ORANGE
    val red = if (dark) CouiColor.Night.RED else CouiColor.Day.RED
    val cyan = if (dark) CouiColor.Night.CYAN_BLUE else CouiColor.Day.CYAN_BLUE

    val backupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            vm.writeBackupToUri(uri, pendingBackupJson)
        }
    }
    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            vm.restoreFromUri(uri)
        }
    }
    val debugLogLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            vm.writeDebugLogToUri(uri)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .consumeWindowInsets(contentPadding)
            .couiVerticalScroll(scrollState, overscrollEffect = overscroll)
            .padding(contentPadding)
            .padding(bottom = CouiPageDefaults.groupSpacing)
    ) {
        Group(title = "行为开关") {
            Column {
                DrawerSwitchRow(
                    title = "新安装应用默认进入「其他」",
                    summary = "开启时记录当前装机基线，之后新装的应用自动归到 other",
                    checked = state.autoNewAppsToOther,
                    onCheckedChange = { vm.setAutoNewAppsToOther(it) },
                    icon = { DrawerRowIcon(CouiIcons.Filled.AppUpdate, blue) }
                )
                DrawerItemDivider()
                DrawerSwitchRow(
                    title = "隐藏空分类",
                    summary = "隐藏没有应用的系统分类",
                    checked = state.hideEmptySystemCategories,
                    onCheckedChange = { vm.setHideEmptySystemCategories(it) },
                    icon = { DrawerRowIcon(CouiIcons.Filled.ListFilter, green) }
                )
            }
        }

        Group(title = "抽屉顺序") {
            Column {
                DrawerPreference(
                    title = "记忆当前抽屉顺序",
                    summary = if (state.categoryOrder.isNotEmpty()) {
                        "已记忆 ${state.categoryOrder.size} 个分类顺序（只保留最新 1 份），重启桌面后沿用"
                    } else {
                        "把当前桌面抽屉的分类顺序记入配置，重启桌面后直接沿用"
                    },
                    value = if (state.categoryOrder.isNotEmpty()) "已记忆" else "未记忆",
                    onClick = { orderDialogVisible = true },
                    icon = { DrawerRowIcon(CouiIcons.Outlined.LayoutSpliced, blue) }
                )
            }
        }

        Group(title = "配置") {
            Column {
                DrawerPreference(
                    title = "备份配置",
                    summary = "导出分类配置与已记忆的抽屉顺序为 JSON 文档",
                    onClick = {
                        pendingBackupJson = vm.buildBackupJson()
                        backupLauncher.launch("ColorSort-Config.json")
                    },
                    icon = { DrawerRowIcon(CouiIcons.Filled.CloudData, blue) }
                )
                DrawerItemDivider()
                DrawerPreference(
                    title = "恢复配置",
                    summary = "导入后自动保存并重启桌面",
                    onClick = {
                        restoreLauncher.launch(
                            arrayOf("application/json", "text/*", "*/*")
                        )
                    },
                    icon = { DrawerRowIcon(CouiIcons.Filled.Transfer, green) }
                )
                DrawerItemDivider()
                DrawerPreference(
                    title = "查看当前 JSON 配置",
                    summary = "弹出面板查看 config_json",
                    onClick = { jsonSheetVisible.value = true },
                    icon = { DrawerRowIcon(CouiIcons.Filled.BookOpen, cyan) }
                )
                DrawerItemDivider()
                DrawerPreference(
                    title = "清理 0 应用分类",
                    summary = "移除当前没有应用的空分类",
                    onClick = { vm.pruneEmptyCategoriesNow() },
                    icon = { DrawerRowIcon(CouiIcons.Filled.Delete, orange) }
                )
                DrawerItemDivider()
                DrawerPreference(
                    title = "调试日志",
                    summary = "保存 Hook 日志与诊断信息到所选位置",
                    onClick = { debugLogLauncher.launch("ColorSort-DebugLog.txt") },
                    icon = { DrawerRowIcon(CouiIcons.Filled.Lab, orange) }
                )
                DrawerItemDivider()
                DrawerPreference(
                    title = "恢复默认",
                    summary = "清空自定义分类与抽屉顺序记忆，保存并重启后生效",
                    onClick = { resetDialogVisible = true },
                    titleColor = red,
                    icon = { DrawerRowIcon(CouiIcons.Filled.SettingDetail, red) }
                )
            }
        }

        Group(
            title = "关于",
            footer = "作用域：$LAUNCHER_PACKAGE · 保存后自动请求重启桌面"
        ) {
            DrawerPreference(
                title = "ColorSort",
                summary = "v${BuildConfig.VERSION_NAME} · COUI-Kit 17.0.1",
                icon = { DrawerRowIcon(CouiIcons.Filled.Info, blue) },
                showChevron = false
            )
        }
    }

    // 「记忆当前抽屉顺序」：与 COUI 示例「三个操作」弹窗同结构（标题 + 说明 + 三个竖排操作）
    if (orderDialogVisible) {
        val (dialogBackdrop, dialogMaterial) = rememberDrawerDialogMaterial()
        val rememberedCount = state.categoryOrder.size
        Dialog(
            onDismissRequest = { orderDialogVisible = false },
            title = "记忆当前抽屉顺序",
            message = if (rememberedCount > 0) {
                "已记忆 $rememberedCount 个分类的顺序（只保留最新 1 份）。「记忆当前」会替换原有记忆为当前桌面顺序，「清除记忆」恢复使用桌面自身顺序。"
            } else {
                "记录当前桌面抽屉的分类顺序后，每次重启桌面都直接使用这份记录，不再重新刷新桌面顺序数据。再次记忆会替换原有记录。"
            },
            neutralAction = CouiDialogAction(
                text = "清除记忆",
                onClick = {
                    orderDialogVisible = false
                    vm.clearCategoryOrder()
                },
                enabled = rememberedCount > 0
            ),
            confirmAction = CouiDialogAction(
                text = "记忆当前",
                onClick = {
                    orderDialogVisible = false
                    vm.rememberCategoryOrder()
                }
            ),
            dismissAction = CouiDialogAction("取消", { orderDialogVisible = false }),
            placement = CouiDialogPlacement.Bottom,
            material = dialogMaterial,
            backdrop = dialogBackdrop
        )
    }

    // 「恢复默认」居中确认窗
    if (resetDialogVisible) {
        val (dialogBackdrop, dialogMaterial) = rememberDrawerDialogMaterial()
        Dialog(
            onDismissRequest = { resetDialogVisible = false },
            title = "恢复默认？",
            message = "将清空自定义分类和已记忆的抽屉顺序，回到官方默认分类；确认后需再保存并重启桌面才会生效。",
            placement = CouiDialogPlacement.Center,
            confirmAction = CouiDialogAction(
                text = "恢复默认",
                onClick = {
                    resetDialogVisible = false
                    vm.resetToDefault()
                },
                style = CouiButtonStyle.Primary
            ),
            dismissAction = CouiDialogAction("取消", { resetDialogVisible = false }),
            material = dialogMaterial,
            backdrop = dialogBackdrop
        )
    }

    // 半屏玻璃材质 BottomSheet，正文可滚动
    BottomSheet(
        visible = jsonSheetVisible,
        sheetHeight = containerHeightDp * 0.75f,
        dark = dark,
        colors = CouiSheetDefaults.colors(dark),
        backdrop = windowBackdrop,
        material = sheetMaterial,
        showDragHandle = true,
        leadingButton = CouiSheetButton(
            label = "关闭",
            onClick = { jsonSheetVisible.value = false }
        ),
        titleContent = {
            CouiText(text = "当前 JSON 配置", kind = CouiTextKind.SheetTitle)
        }
    ) {
        Group(footer = "config_json") {
            Text(
                text = state.configJson.ifBlank { "（空）" },
                fontSize = 12.sp,
                lineHeight = 17.sp,
                fontFamily = FontFamily.Monospace,
                color = colors.summary,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            )
        }
        Spacer(Modifier.height(16.dp))
    }
}
