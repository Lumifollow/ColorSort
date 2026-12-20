package io.github.lumifollow.colorsort.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.itos.coui.backdrop.CouiBackdrop
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.CouiDialogMaterial
import com.itos.coui.effect.couiButtonFeedback
import com.itos.coui.icons.CouiIcons
import com.itos.coui.input.CouiHapticFeedback
import com.itos.coui.input.performCouiHapticFeedback
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Item
import com.itos.coui.menu.rememberCouiWindowBackdrop
import com.itos.coui.switch.Switch
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.CouiTheme

/** 支持时给弹窗玻璃模糊材质。 */
@Composable
fun rememberDrawerDialogMaterial(): Pair<CouiBackdrop?, CouiDialogMaterial?> {
    val backdrop = rememberCouiWindowBackdrop()
    val dark = CouiTheme.isDark
    val material = remember(backdrop, dark) {
        if (backdrop != null && CouiDialogDefaults.isMaterialSupported()) {
            CouiDialogDefaults.material(dark)
        } else null
    }
    return backdrop to material
}

/** 列表项：标题/摘要/末端值/跳转箭头。 */
@Composable
fun DrawerPreference(
    title: String,
    modifier: Modifier = Modifier,
    summary: String? = null,
    value: String? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    titleColor: Color? = null,
    showChevron: Boolean = onClick != null,
    trailing: (@Composable () -> Unit)? = null
) {
    val colors = CouiPageDefaults.themeColors()
    val dark = CouiTheme.isDark
    Item(
        modifier = modifier,
        icon = icon,
        onClick = onClick,
        enabled = enabled,
        title = {
            CouiText(
                text = title,
                kind = CouiTextKind.ItemTitle,
                color = titleColor ?: if (enabled) colors.title else colors.disabled,
                textAlign = TextAlign.Start
            )
        },
        summary = summary?.takeIf { it.isNotEmpty() }?.let { text ->
            @Composable {
                CouiText(
                    text = text,
                    kind = CouiTextKind.ItemSummary,
                    color = if (enabled) colors.summary else colors.disabled,
                    textAlign = TextAlign.Start
                )
            }
        },
        trailing = {
            if (!value.isNullOrEmpty()) {
                CouiText(
                    modifier = Modifier.widthIn(max = 162.dp).padding(start = 16.dp),
                    text = value,
                    kind = CouiTextKind.ItemValue,
                    color = if (enabled) colors.summary else colors.disabled,
                    textAlign = TextAlign.End,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            trailing?.invoke()
            if (showChevron) {
                Icon(
                    imageVector = CouiIcons.Filled.Next,
                    contentDescription = null,
                    modifier = Modifier.padding(start = 4.dp).size(width = 12.dp, height = 24.dp),
                    tint = Color(if (dark) 0x4DFFFFFF else 0x42000000)
                )
            }
        }
    )
}

/** 开关行：整行负责切换与震动反馈，Switch 只绘制。 */
@Composable
fun DrawerSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    summary: String? = null,
    icon: (@Composable () -> Unit)? = null
) {
    val dark = CouiTheme.isDark
    val colors = CouiPageDefaults.themeColors()
    val view = LocalView.current
    val source = remember { MutableInteractionSource() }
    Item(
        modifier = Modifier
            .couiButtonFeedback(dark, source, true, list = true)
            .toggleable(
                value = checked,
                interactionSource = source,
                indication = null,
                enabled = true,
                role = Role.Switch
            ) { target ->
                view.performCouiHapticFeedback(CouiHapticFeedback.Switch, true)
                onCheckedChange(target)
            },
        icon = icon,
        title = {
            CouiText(
                text = title,
                kind = CouiTextKind.ItemTitle,
                color = colors.title,
                textAlign = TextAlign.Start
            )
        },
        summary = summary?.takeIf { it.isNotEmpty() }?.let { text ->
            @Composable {
                CouiText(
                    text = text,
                    kind = CouiTextKind.ItemSummary,
                    color = colors.summary,
                    textAlign = TextAlign.Start
                )
            }
        },
        trailing = {
            Switch(
                modifier = Modifier.padding(start = 16.dp),
                checked = checked,
                onCheckedChange = null,
                dark = dark,
                enabled = true,
                interactionSource = source,
                onDragCheckedChange = onCheckedChange,
                hapticFeedbackEnabled = true
            )
        }
    )
}

/** 分组卡片里的细分隔。 */
@Composable
fun DrawerItemDivider() {
    com.itos.coui.layout.Divider(
        startIndent = CouiPageDefaults.rowPadding + CouiPageDefaults.iconSize + CouiPageDefaults.iconSpacing
    )
}

/** 图标槽：24dp 彩色 COUI 图标。 */
@Composable
fun DrawerRowIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color) {
    Box(contentAlignment = androidx.compose.ui.Alignment.Center) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(CouiPageDefaults.iconSize),
            tint = tint
        )
    }
}

/** 空态占位：沿用 COUI 分组说明排版的居中版本。 */
@Composable
fun DrawerEmptyHint(text: String) {
    CouiText(
        text = text,
        kind = CouiTextKind.ItemSummary,
        color = CouiTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 32.dp)
    )
}

/** 紧凑行间距辅助。 */
@Composable
fun DrawerSpacer(height: androidx.compose.ui.unit.Dp) {
    Spacer(Modifier.height(height))
}

/** 行右侧小按钮文字样式的占位（保留给其它页面复用）。 */
@Composable
fun DrawerSectionGap() {
    Spacer(Modifier.width(0.dp))
}

/** 对话框内容里显式补一套与页面一致的动态主题（Dialog 独立窗口场景兜底）。 */
@Composable
fun DrawerDialogContent(content: @Composable () -> Unit) {
    DrawerTheme(dark = CouiTheme.isDark) { content() }
}

/** 常用内边距。 */
val DrawerGroupContentPadding = PaddingValues(horizontal = CouiPageDefaults.rowPadding, vertical = CouiPageDefaults.contentPadding)
