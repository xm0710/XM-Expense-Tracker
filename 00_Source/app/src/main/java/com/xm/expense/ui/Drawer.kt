package com.xm.expense.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Feedback
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 侧边抽屉：三组菜单。
 *
 * 为什么分三组而不是一长列：
 * 「我要看账」「我要规划」「我要改设置」是三种完全不同的意图，
 * 混在一起时用户每次都要从头扫一遍。分组标题不可点、颜色压到最弱，
 * 它就是一块路牌，不该被误认成按钮。
 *
 * v0.5 只搭骨架：**未实现的条目不隐藏，而是置灰不可点**——
 * 隐藏会让人以为功能不存在，置灰加一句「暂未开放」才是诚实的。
 * 文档 2.2 要求「无重复入口」，所以每个功能只出现一次。
 */
@Composable
fun SettingsDrawer(
    unreadAnnouncements: Int,
    onOpenLedger: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Palette.Paper)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 20.dp)
    ) {
        Text("XM记账", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(2.dp))
        Text("纯离线 · 账本只存在这台手机上", style = LabelStyle, color = Palette.Muted)
        Spacer(Modifier.height(22.dp))

        DrawerGroup("账本与数据") {
            DrawerItem(
                icon = Icons.Outlined.MenuBook,
                title = "我的账本",
                subtitle = "账期、账户与待还、账期汇总",
                onClick = onOpenLedger
            )
            DrawerItem(
                icon = Icons.Outlined.Search,
                title = "搜索账单",
                subtitle = "按备注、金额、分类找一笔",
                enabled = false
            )
            DrawerItem(
                icon = Icons.Outlined.ReceiptLong,
                title = "报销管理",
                subtitle = "待报销 / 已报销的追踪",
                enabled = false
            )
            DrawerItem(
                icon = Icons.Outlined.Repeat,
                title = "分期·周期",
                subtitle = "分期还款与固定周期支出",
                enabled = false,
                last = true
            )
        }

        DrawerGroup("规划") {
            DrawerItem(
                icon = Icons.Outlined.Savings,
                title = "存钱计划",
                subtitle = "先攒一笔，再谈花多少",
                enabled = false,
                last = true
            )
        }

        DrawerGroup("其他") {
            DrawerItem(
                icon = Icons.Outlined.Feedback,
                title = "意见反馈",
                subtitle = "离线记录，导出后发送",
                enabled = false
            )
            DrawerItem(
                icon = Icons.Outlined.Settings,
                title = "设置 · 关于",
                subtitle = "保底线、导入导出、公告、更新",
                badge = unreadAnnouncements,
                onClick = onOpenSettings,
                last = true
            )
        }

        Spacer(Modifier.height(28.dp))
    }
}

/** 分组：标题是纯文字，弱化色，不可点；组间留大空，组内靠分隔线切开。 */
@Composable
private fun DrawerGroup(title: String, content: @Composable () -> Unit) {
    Text(
        title,
        style = LabelStyle,
        color = Palette.Muted,
        fontWeight = FontWeight.Medium,
        // TalkBack 里这是一级路牌：单独可朗读，也能快速跳到下一组
        modifier = Modifier
            .padding(start = 4.dp, bottom = 2.dp)
            .semantics { heading() }
    )
    content()
    Spacer(Modifier.height(20.dp))
}

/**
 * 菜单条目：图标 + 主标题 + 次级说明 + 统一箭头。
 *
 * @param enabled false 时置灰、不可点、箭头也压暗；`contentDescription` 会念出「暂未开放」，
 *                TalkBack 用户不会以为自己点漏了。
 */
@Composable
private fun DrawerItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean = true,
    badge: Int = 0,
    last: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val contentColor = if (enabled) Palette.Ink else Palette.Muted.copy(alpha = 0.45f)
    val subColor = if (enabled) Palette.Muted else Palette.Muted.copy(alpha = 0.45f)

    // 朗读 = 标题 + 说明 + 状态，一次念全。TalkBack 用户不用先听标题
    // 再找说明文字——菜单项就是一个完整的「我能去哪」。
    val spokenText = if (enabled) {
        if (badge > 0) "$title，$subtitle，$badge 条未读" else "$title，$subtitle"
    } else {
        "$title，暂未开放"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .clickable(enabled = enabled && onClick != null) { onClick?.invoke() }
            .semantics { contentDescription = spokenText }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = contentColor
                )
                if (!enabled) {
                    Spacer(Modifier.width(6.dp))
                    Text("暂未开放", style = LabelStyle.copy(fontSize = 10.sp), color = subColor)
                }
                if (badge > 0) {
                    Spacer(Modifier.width(6.dp))
                    Tag(if (badge > 99) "99+" else "$badge", Palette.Red)
                }
            }
            Spacer(Modifier.height(1.dp))
            Text(subtitle, style = LabelStyle, color = subColor)
        }
        Icon(
            imageVector = Icons.Outlined.ChevronRight,
            // 朗读已由整行的 contentDescription 承担，箭头本身不发音
            contentDescription = null,
            tint = if (enabled) Palette.Muted else Palette.Muted.copy(alpha = 0.25f),
            modifier = Modifier.size(18.dp)
        )
    }

    if (!last) {
        HorizontalDivider(
            thickness = 1.dp,
            color = Palette.Line.copy(alpha = 0.12f),
            modifier = Modifier.padding(start = 32.dp)
        )
    }
}

/**
 * 页面路由：主界面之外只有几个目的地，不值得上 Navigation 组件。
 *
 * v0.6 起报表与日历不再是底部导航的一等公民——它们从首页顶栏直接进。
 * 这两个页面仍按自然月看事实（账期口径只属于首页与账期汇总），
 * 所以入口放在首页右上角，语义上「看这个月的账」而不是「换个工作区」。
 */
sealed interface AppPage {
    data object Main : AppPage
    data object Ledger : AppPage
    data object Settings : AppPage
    data object Report : AppPage
    data object Calendar : AppPage
    data class Doc(val id: String) : AppPage
}
