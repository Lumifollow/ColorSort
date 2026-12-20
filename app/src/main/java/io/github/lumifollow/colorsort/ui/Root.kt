package io.github.lumifollow.colorsort.ui

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogMaterial
import com.itos.coui.dialog.CouiDialogPlacement
import com.itos.coui.dialog.Dialog
import com.itos.coui.effect.CouiFloatingRenderer
import com.itos.coui.floatingactionbutton.CouiFabColor
import com.itos.coui.floatingactionbutton.CouiFabDefaults
import com.itos.coui.icons.CouiIcons
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Group
import com.itos.coui.layout.Scaffold
import com.itos.coui.navigation.CouiNavigationBarAction
import com.itos.coui.navigation.CouiNavigationBarDefaults
import com.itos.coui.navigation.CouiNavigationItem
import com.itos.coui.navigation.NavigationBar
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.CouiTheme
import com.itos.coui.topappbar.CouiTopAppBarDefaults
import com.itos.coui.topappbar.CouiTopAppBarScrollBehavior
import com.itos.coui.topappbar.LargeTopAppBar

/**
 * 根界面：
 *  - 动态取色 MaterialTheme（DrawerTheme）+ CouiMaterial3Style（DrawerApplication）；
 *  - 每页独立 scrollState + 大标题折叠顶栏 LargeTopAppBar（滚动模糊由顶栏玻璃材质承担）；
 *  - 正文滚动容器保持全屏，把 Scaffold 的 contentPadding 放在滚动内容内部，
 *    让列表从顶栏和底栏下面穿过，底栏与悬浮按钮保持悬浮；
 *  - 底部 NavigationBar 的左右附件放两个 56dp 彩色圆形按钮（与底栏等高同径）：
 *    左：蓝色 ✓ 保存并重启桌面；右：黄色 ＋ 新建分类，仅概览页显示。
 */
@Composable
fun DrawerApp(vm: DrawerViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    AppShell(vm = vm, state = state)
}

private enum class Tab(val label: String) {
    Overview("概览"),
    Apps("应用"),
    Settings("设置")
}

@Composable
private fun AppShell(vm: DrawerViewModel, state: DrawerViewModel.UiState) {
    var tab by rememberSaveable { mutableStateOf(Tab.Overview) }
    val dark = CouiTheme.isDark
    val pageColors = CouiPageDefaults.themeColors(dark)
    // 三页各自维护滚动状态与大标题折叠行为
    val overviewScroll = rememberScrollState()
    val appsListState = rememberLazyListState()
    val settingsScroll = rememberScrollState()
    val overviewBehavior = CouiTopAppBarDefaults.exitUntilCollapsedScrollBehavior(overviewScroll)
    val appsBehavior = CouiTopAppBarDefaults.exitUntilCollapsedScrollBehavior(appsListState)
    val settingsBehavior = CouiTopAppBarDefaults.exitUntilCollapsedScrollBehavior(settingsScroll)
    val behavior: CouiTopAppBarScrollBehavior = when (tab) {
        Tab.Overview -> overviewBehavior
        Tab.Apps -> appsBehavior
        Tab.Settings -> settingsBehavior
    }
    val overviewUi = remember { OverviewUiState() }
    val appsUi = remember { AppsUiState() }
    val density = LocalDensity.current

    val navItems = listOf(
        CouiNavigationItem(
            title = Tab.Overview.label,
            icon = CouiIcons.Filled.Grid,
            selectedIcon = CouiIcons.Filled.Grid
        ),
        CouiNavigationItem(
            title = Tab.Apps.label,
            icon = CouiIcons.Outlined.Search,
            selectedIcon = CouiIcons.Outlined.Search
        ),
        CouiNavigationItem(
            title = Tab.Settings.label,
            icon = CouiIcons.Filled.SettingDetail,
            selectedIcon = CouiIcons.Filled.SettingDetail
        )
    )
    // API 34+ 的 COUI 胶囊底栏渲染器；Shader 编译失败由 runCatching 兜底
    val renderer = remember {
        if (Build.VERSION.SDK_INT >= 34) runCatching { CouiFloatingRenderer() }.getOrNull() else null
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(behavior.nestedScrollConnection),
        containerColor = pageColors.background,
        topBar = {
            LargeTopAppBar(
                title = {
                    // 标题做先出后进的小淡入淡出，避免与内容同步交叉淡化时出现重影
                    AnimatedContent(
                        targetState = tab,
                        transitionSpec = {
                            fadeIn(tween(160, delayMillis = 100, easing = FastOutSlowInEasing)) togetherWith
                                fadeOut(tween(90, easing = FastOutSlowInEasing))
                        },
                        label = "title_transition"
                    ) { targetTab ->
                        Text(targetTab.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                scrollBehavior = behavior,
                dark = dark,
                colors = CouiTopAppBarDefaults.colors(
                    titleColor = pageColors.title,
                    dark = dark
                )
            )
        },
        bottomBar = {
            val r = renderer
            if (Build.VERSION.SDK_INT >= 34 && r != null) {
                // Box(fillMaxWidth) + NavigationBar 贴底居中
                Box(Modifier.fillMaxWidth()) {
                    NavigationBar(
                        modifier = Modifier.align(Alignment.BottomCenter),
                        renderer = r,
                        items = navItems,
                        selectedIndex = tab.ordinal,
                        dark = dark,
                        // 两侧附件与中间胶囊同为 56dp 高，圆形按钮直径 = 底栏高度
                        leftAction = CouiNavigationBarAction(
                            icon = Icons.Filled.Check,
                            contentDescription = "保存并重启桌面",
                            onClick = { overviewUi.showSaveConfirm = true },
                            // 概览页与应用页都显示保存入口
                            visible = tab == Tab.Overview || tab == Tab.Apps,
                            style = CouiNavigationBarDefaults.coloredActionStyle(
                                containerColor = CouiFabDefaults.containerColor(
                                    CouiFabColor.InfraredRemote, dark
                                ),
                                dark = dark
                            )
                        ),
                        rightAction = CouiNavigationBarAction(
                            icon = CouiIcons.Filled.Add,
                            contentDescription = "新建分类",
                            onClick = { overviewUi.showNewCategory = true },
                            // 应用页也保留新建按钮，与左侧保存按钮平衡；设置页收起
                            visible = tab == Tab.Overview || tab == Tab.Apps,
                            style = CouiNavigationBarDefaults.coloredActionStyle(
                                containerColor = CouiFabDefaults.containerColor(
                                    CouiFabColor.Notes, dark
                                ),
                                dark = dark
                            )
                        ),
                        onSelection = { tab = Tab.entries[it] }
                    )
                }
            } else {
                LowApiNav(tab, onSelect = { tab = it })
            }
        }
    ) { innerPadding ->
        // 三页预先组合并常驻，切页只改 graphicsLayer 的 alpha/translationX，
        // 不重建页面、不重复组合，参考 ColorOS 桌面翻页的卡片视差 + 淡入淡出。
        val pageTransition = updateTransition(targetState = tab, label = "tab_strip")
        var pagesReady by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            // 首帧之后再预组合另外两页，避免拖慢启动首帧
            withFrameNanos { }
            pagesReady = true
        }
        val parallaxPx = with(density) { 48.dp.toPx() }

        Box(modifier = Modifier.fillMaxSize()) {
            Tab.entries.forEach { page ->
                val shouldCompose = pagesReady || page == Tab.Overview || page == tab
                if (shouldCompose) {
                    val alpha by pageTransition.animateFloat(
                        transitionSpec = {
                            tween(durationMillis = 260, easing = FastOutSlowInEasing)
                        },
                        label = "page_alpha_${page.name}"
                    ) { target -> if (target == page) 1f else 0f }
                    val shift by pageTransition.animateFloat(
                        transitionSpec = {
                            tween(durationMillis = 260, easing = FastOutSlowInEasing)
                        },
                        label = "page_shift_${page.name}"
                    ) { target ->
                        when {
                            target == page -> 0f
                            page.ordinal < target.ordinal -> -1f
                            else -> 1f
                        }
                    }
                    val pageBehavior: CouiTopAppBarScrollBehavior = when (page) {
                        Tab.Overview -> overviewBehavior
                        Tab.Apps -> appsBehavior
                        Tab.Settings -> settingsBehavior
                    }
                    val pagePadding: PaddingValues = remember(pageBehavior, innerPadding, density) {
                        pageBehavior.state.contentPadding(innerPadding, density)
                    }
                    val active = page == tab
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .zIndex(if (active) 1f else 0f)
                            .graphicsLayer {
                                this.alpha = alpha
                                translationX = shift * parallaxPx
                            }
                            .then(if (active) Modifier else Modifier.clearAndSetSemantics {})
                            // 占满整页的指针节点：上层页面拦截穿透，避免点击落到透明页面
                            .pointerInput(page) {
                                awaitPointerEventScope {
                                    while (true) {
                                        awaitPointerEvent()
                                    }
                                }
                            }
                    ) {
                        when (page) {
                            Tab.Overview -> OverviewScreen(
                                vm = vm,
                                state = state,
                                ui = overviewUi,
                                scrollState = overviewScroll,
                                contentPadding = pagePadding,
                                onOpenCategory = { cat ->
                                    appsUi.openCategory(cat.alias, cat.title)
                                    tab = Tab.Apps
                                }
                            )
                            Tab.Apps -> AppsScreen(
                                vm = vm,
                                state = state,
                                ui = appsUi,
                                listState = appsListState,
                                contentPadding = pagePadding
                            )
                            Tab.Settings -> SettingsScreen(
                                vm = vm,
                                state = state,
                                scrollState = settingsScroll,
                                contentPadding = pagePadding
                            )
                        }
                    }
                }
            }
        }
    }

    // 保存并重启桌面确认窗：概览页与应用页的蓝色保存按钮共用
    if (overviewUi.showSaveConfirm) {
        val (backdrop, material) = rememberDrawerDialogMaterial()
        Dialog(
            onDismissRequest = { overviewUi.showSaveConfirm = false },
            title = "保存并重启桌面？",
            message = "保存后将自动重启 ColorOS 桌面，使分类配置立即生效。",
            placement = CouiDialogPlacement.Center,
            confirmAction = CouiDialogAction(
                "保存并重启",
                onClick = {
                    overviewUi.showSaveConfirm = false
                    vm.saveAndRestart(restart = true)
                },
                style = CouiButtonStyle.Primary
            ),
            dismissAction = CouiDialogAction("取消", { overviewUi.showSaveConfirm = false }),
            material = material,
            backdrop = backdrop
        )
    }

    // 全局提示弹窗：与页面同一套玻璃材质与居中布局
    state.message?.let { msg ->
        val (backdrop, material) = rememberDrawerDialogMaterial()
        Dialog(
            onDismissRequest = { vm.consumeMessage() },
            title = "提示",
            message = msg,
            placement = CouiDialogPlacement.Center,
            confirmAction = CouiDialogAction(
                "知道了",
                { vm.consumeMessage() },
                style = CouiButtonStyle.Primary
            ),
            material = material,
            backdrop = backdrop
        )
    }
}

/** API < 34 的降级底栏（纯文本），保证低版本不依赖 RuntimeShader。 */
@Composable
private fun LowApiNav(tab: Tab, onSelect: (Tab) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Tab.entries.forEach { t ->
            val selected = t == tab
            CouiText(
                text = t.label,
                kind = CouiTextKind.ItemTitle,
                color = if (selected) CouiTheme.colorScheme.accent else CouiTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
            )
        }
    }
}

/**
 * 通用分节容器：直接复用 COUI 的 Group（24dp 卡角 + 16dp 边距 + 分组标题/说明）。
 */
@Composable
fun SectionCard(
    title: String? = null,
    footer: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Group(title = title, footer = footer, content = content)
}

/** 按钮文字：COUI Button/Tab 内部使用 COUI Text(kind=Button) 继承 LocalCouiContentColor。 */
@Composable
fun CouiButtonText(text: String) {
    CouiText(text = text, kind = CouiTextKind.Button)
}
