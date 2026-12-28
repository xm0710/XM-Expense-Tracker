package com.xm.expense.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * 设置页的通用控件。
 *
 * v0.17 的取舍：**分组靠标题和留白，不靠外框**。
 *
 * 上一版每组是一张 2dp 黑框卡，卡里的按钮又各描一圈黑框，一屏看下去是十几条同粗细的线，
 * 视线没有落点——这就是「一股无名火」的来源。现在：
 *  - 分组标题升到 13sp 加粗墨色（它是层级的第一层，不该是灰色小字）；
 *  - 组内条目之间用 1dp 近白分割线，条目不描边；
 *  - 组与组之间留 20dp，比组内间距大一档，眼睛能自动分块。
 */

/** 分组：标题在外、白卡在内。`borderColor` 只在需要特殊提示时传（默认不描边）。 */
@Composable
fun SettingsGroup(
    title: String,
    modifier: Modifier = Modifier,
    borderColor: Color = Color.Transparent,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            title,
            style = SectionStyle,
            color = Palette.Ink,
            modifier = Modifier.padding(start = 2.dp, bottom = 8.dp)
        )
        BrutalCard(borderColor = borderColor) { content() }
    }
}

/** 组内条目之间的浅分割线：比卡片轮廓还淡，只是「换了一条」的提示。 */
@Composable
fun DividerLine() {
    HorizontalDivider(
        thickness = 1.dp,
        color = Palette.Line,
        modifier = Modifier.padding(vertical = 14.dp)
    )
}

/**
 * 开关。
 *
 * 不用 Material 的 Switch：它的胶囊比例和这套卡片不搭，
 * 而且默认带一圈 48dp 的触摸涟漪，视觉上比标题还抢眼。
 * 这里做成 44×24 的窄胶囊，按下去立刻换色、圆点弹过去——
 * 开关本身就是状态源，不再额外标「已开启」。
 *
 * 关闭态用 `Palette.Sunken` 的深一档而不是淡灰带边：不带边的槽在小屏上更干净。
 */
@Composable
fun SettingSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = Palette.Ink
) {
    val knobOffset by animateDpAsState(
        targetValue = if (checked) 22.dp else 2.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "switchKnob"
    )
    val track by animateColorAsState(
        targetValue = if (checked) accent else Color(0xFFD8D2C4),
        label = "switchTrack"
    )
    Box(
        modifier = modifier
            .size(width = 44.dp, height = 24.dp)
            .background(track, RoundedCornerShape(12.dp))
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange
            ),
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset(x = knobOffset)
                .size(18.dp)
                .background(Palette.Card, CircleShape)
        )
    }
}

/** 标题 + 开关一行，说明在下一行。说明只留一句，长的进折叠面板。 */
@Composable
fun SettingToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    desc: String = "",
    accent: Color = Palette.Ink
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
            if (desc.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(desc, style = HintStyle, color = Palette.Muted)
            }
        }
        Spacer(Modifier.size(12.dp))
        SettingSwitch(checked = checked, onCheckedChange = onCheckedChange, accent = accent)
    }
}

/**
 * 折叠面板：默认收起。
 *
 * 用途只有两个——「不常用但确实存在」（无障碍捕获）和「内容很长」（更新公告）。
 * 它们留在页面上会稀释高频项，藏起来又怕用户找不到，所以给一个明确的标题行：
 * 收起时也知道下面是什么。
 */
@Composable
fun FoldSection(
    title: String,
    hint: String = "",
    startOpen: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    var open by remember { mutableStateOf(startOpen) }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { open = !open }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            if (hint.isNotBlank()) {
                Text(hint, style = LabelStyle, color = Palette.Muted)
                Spacer(Modifier.size(8.dp))
            }
            Text(if (open) "收起" else "展开", style = LabelStyle, color = Palette.Muted)
        }
        AnimatedVisibility(visible = open) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) { content() }
        }
    }
}
