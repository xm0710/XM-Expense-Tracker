package com.xm.expense.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xm.expense.domain.Alerts
import com.xm.expense.domain.Bill
import com.xm.expense.domain.Capture
import com.xm.expense.domain.CaptureKind
import com.xm.expense.domain.DefaultCategories
import com.xm.expense.domain.IntentStatus
import com.xm.expense.domain.Money
import com.xm.expense.domain.NeedType
import com.xm.expense.domain.Pool

// ======================= 首页 =======================

@Composable
fun HomeScreen(
    state: AppState,
    onAddBill: () -> Unit,
    onNewPeriod: () -> Unit,
    onConfirmCapture: (Capture) -> Unit
) {
    val period = state.period
    val snap = state.snapshot
    if (period == null || snap == null) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.Center
        ) {
            EmptyHint(
                title = "还没有账期",
                body = "生活费到账后先建一个账期：把要花的钱分成固定必扣、基础生存、弹性快乐三块，" +
                    "之后每天能花多少就清楚了。",
                actionLabel = "建立账期",
                onAction = onNewPeriod
            )
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 账期头
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(period.name, style = MaterialTheme.typography.titleLarge)
                Text(
                    "${period.startDate} ~ ${period.endDate}",
                    style = LabelStyle,
                    color = Palette.Muted
                )
            }
            Tag("剩 ${snap.daysRemaining} 天")
        }

        // 通知捕获的待确认记录：捕获 ≠ 记账，必须用户点头
        val pending = state.pendingCaptures
        if (pending.isNotEmpty()) {
            BrutalCard(borderColor = Palette.Flex) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "通知捕获 · 待确认",
                        style = LabelStyle,
                        color = Palette.Flex,
                        modifier = Modifier.weight(1f)
                    )
                    Tag("${pending.size} 笔", Palette.Flex)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "捕获到的消费不会自动入账。确认时要选分类和刚需/弹性——" +
                        "这一步决定了它从哪个池扣，只有你自己知道。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted
                )
                Spacer(Modifier.height(8.dp))
                pending.forEach { c ->
                    CaptureRow(
                        c = c,
                        onConfirm = { onConfirmCapture(c) },
                        onIgnore = { state.ignoreCapture(c.id) }
                    )
                }
            }
        }

        // 今日可用：整个应用最该被先看到的东西
        val over = snap.todayAvailable < 0
        BrutalCard(borderColor = if (over) Palette.Red else Palette.Line) {
            Text("今日可用（滚动预算）", style = LabelStyle, color = Palette.Muted)
            Spacer(Modifier.height(6.dp))
            Text(
                Money.formatYuan(snap.todayAvailable),
                style = MoneyStyle,
                color = if (over) Palette.Red else Palette.Ink
            )
            Spacer(Modifier.height(6.dp))
            Text(
                if (over) "已透支 ${Money.formatYuan(-snap.todayAvailable)}，后面几天要省"
                else "累计应得 ${Money.formatYuan(snap.cumulativeAllowance)} − " +
                    "累计已花 ${Money.formatYuan(snap.cumulativeSpent)}",
                style = MaterialTheme.typography.bodyMedium,
                color = if (over) Palette.Red else Palette.Muted
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Metric("每日基准", Money.formatYuan(snap.baseDaily))
                Metric(
                    "剩余日均",
                    Money.formatYuan(snap.remainingDaily),
                    emphasize = if (snap.remainingDaily < period.floorDailyCents) Palette.Red else Palette.Ink,
                    hint = "保底 ${Money.formatYuan(period.floorDailyCents)}"
                )
                Metric("已过", "${snap.daysElapsed}/${snap.totalDays} 天")
            }
        }

        // 三级提醒
        state.alert?.let { AlertBanner(it) }

        // 三池
        PoolRow(snap)

        // 未分配
        if (period.unallocated > 0) {
            BrutalCard(borderColor = Palette.Muted) {
                Text("未分配 ${Money.formatYuan(period.unallocated)}", style = MoneySmall)
                Spacer(Modifier.height(4.dp))
                Text(
                    "到账 ${Money.formatYuan(period.incomeCents)} − 三池 ${Money.formatYuan(period.allocated)}。" +
                        "这部分没进任何池子，花掉不会影响日均。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted
                )
            }
        }

        Spacer(Modifier.height(4.dp))
        PrimaryButton("记一笔", onAddBill, modifier = Modifier.fillMaxWidth())

        // 最近几笔
        if (state.bills.isNotEmpty()) {
            BrutalCard {
                Text("最近", style = LabelStyle, color = Palette.Muted)
                Spacer(Modifier.height(8.dp))
                state.bills.take(5).forEach { b ->
                    BillRow(b, state, onDelete = null)
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ======================= 账单 =======================

@Composable
fun BillsScreen(state: AppState) {
    val bills = state.bills
    if (state.period == null) {
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.Center
        ) {
            EmptyHint("还没有账期", "先在首页建立账期，再记账。")
        }
        return
    }
    if (bills.isEmpty()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.Center
        ) {
            EmptyHint("本账期还没有账单", "回首页点「记一笔」。")
        }
        return
    }

    val grouped = bills.groupBy { it.date }.toSortedMap(reverseOrder())
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        grouped.forEach { (date, list) ->
            val dayTotal = list.filter { it.pool == Pool.BASE }.sumOf { it.amountCents }
            BrutalCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(date, style = MoneySmall, modifier = Modifier.weight(1f))
                    Text(
                        "基础池 ${Money.formatYuan(dayTotal)}",
                        style = LabelStyle,
                        color = Palette.Base
                    )
                }
                Spacer(Modifier.height(8.dp))
                list.forEach { b -> BillRow(b, state, onDelete = { state.deleteBill(b.id) }) }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun BillRow(b: Bill, state: AppState, onDelete: (() -> Unit)?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    state.categoryName(b.categoryId),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.width(6.dp))
                Tag(
                    if (b.needType == NeedType.NEED) "刚需" else "弹性",
                    if (b.needType == NeedType.NEED) Palette.Base else Palette.Flex
                )
                Spacer(Modifier.width(4.dp))
                Tag(poolLabel(b.pool), poolColor(b.pool))
                if (b.isBreach) {
                    Spacer(Modifier.width(4.dp))
                    Tag("破防", Palette.Red)
                }
            }
            if (b.note.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(b.note, style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
            }
            if (b.isBreach && b.breachReason.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(b.breachReason, style = LabelStyle, color = Palette.Red)
            }
        }
        Text(Money.formatYuan(b.amountCents), style = MoneySmall)
        if (onDelete != null) {
            Spacer(Modifier.width(8.dp))
            Text(
                "删",
                style = LabelStyle,
                color = Palette.Muted,
                modifier = Modifier
                    .border(1.dp, Palette.Muted, RoundedCornerShape(2.dp))
                    .clickable { onDelete() }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

// ======================= 汇总 =======================

@Composable
fun SummaryScreen(state: AppState, onAddIntent: () -> Unit) {
    val snap = state.snapshot
    val period = state.period
    if (period == null || snap == null) {
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.Center
        ) {
            EmptyHint("还没有账期", "建立账期后这里会显示三池消耗与破防汇总。")
        }
        return
    }

    val breaches = state.bills.filter { it.isBreach }
    val byCategory = breaches.groupBy { it.categoryId }
        .map { (id, list) -> Triple(id, list.size, list.sumOf { it.amountCents }) }
        .sortedByDescending { it.third }

    val byCat = state.bills.groupBy { it.categoryId }
        .map { (id, list) -> Triple(id, list.size, list.sumOf { it.amountCents }) }
        .sortedByDescending { it.third }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("${period.name} · 汇总", style = MaterialTheme.typography.titleLarge)

        // 三池消耗
        BrutalCard {
            Text("三池消耗", style = LabelStyle, color = Palette.Muted)
            Spacer(Modifier.height(10.dp))
            listOf(Pool.FIXED, Pool.BASE, Pool.FLEX).forEach { p ->
                val s = snap.pool(p)
                Column(Modifier.padding(vertical = 6.dp)) {
                    Row {
                        Text(poolLabel(p), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Text("${(s.usedRatio * 100).toInt()}%", style = MoneySmall, color = poolColor(p))
                    }
                    Spacer(Modifier.height(4.dp))
                    Bar(s.usedRatio, poolColor(p))
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "剩 ${Money.formatYuan(s.remaining)} / 共 ${Money.formatYuan(s.total)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Muted
                    )
                }
            }
        }

        // 破防事件
        BrutalCard(borderColor = if (breaches.isEmpty()) Palette.Line else Palette.Red) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("打破预算事件", style = LabelStyle, color = Palette.Red, modifier = Modifier.weight(1f))
                Tag("${breaches.size} 次", if (breaches.isEmpty()) Palette.Muted else Palette.Red)
            }
            Spacer(Modifier.height(8.dp))
            if (breaches.isEmpty()) {
                Text("本账期还没有破防。弹性消费没有动到吃饭的钱。", style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
            } else {
                Text(
                    "反复击穿的是这些类别——给它们单独设个月度上限，比调总预算有用。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted
                )
                Spacer(Modifier.height(8.dp))
                byCategory.forEach { (id, count, sum) ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(DefaultCategories.name(id), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Tag("$count 次", Palette.Red)
                        Spacer(Modifier.width(8.dp))
                        Text(Money.formatYuan(sum), style = MoneySmall)
                    }
                }
            }
        }

        // 分类排行
        BrutalCard {
            Text("分类支出", style = LabelStyle, color = Palette.Muted)
            Spacer(Modifier.height(8.dp))
            if (byCat.isEmpty()) {
                Text("本账期还没有账单。", style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
            } else {
                byCat.forEach { (id, count, sum) ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(DefaultCategories.name(id), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Text("$count 笔", style = LabelStyle, color = Palette.Muted)
                        Spacer(Modifier.width(10.dp))
                        Text(Money.formatYuan(sum), style = MoneySmall)
                    }
                }
            }
        }

        // 意向缓冲
        BrutalCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("意向缓冲", style = LabelStyle, color = Palette.Muted, modifier = Modifier.weight(1f))
                Text(
                    "加一个",
                    style = LabelStyle,
                    color = Palette.Ink,
                    modifier = Modifier
                        .border(1.dp, Palette.Ink, RoundedCornerShape(2.dp))
                        .clickable { onAddIntent() }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "想买的东西先标记意向，延后到下一个账期扣款，不占本期基础生活费。",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Muted
            )
            Spacer(Modifier.height(8.dp))
            val pending = state.intents.filter { it.status == IntentStatus.PENDING }
            if (pending.isEmpty()) {
                Text("还没有待定的意向。", style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
            } else {
                pending.forEach { item ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(item.title, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                DefaultCategories.name(item.categoryId),
                                style = LabelStyle,
                                color = Palette.Muted
                            )
                        }
                        Text(Money.formatYuan(item.amountCents), style = MoneySmall)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "放弃",
                            style = LabelStyle,
                            color = Palette.Muted,
                            modifier = Modifier
                                .border(1.dp, Palette.Muted, RoundedCornerShape(2.dp))
                                .clickable { state.dropIntent(item.id) }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ======================= 设置 =======================

@Composable
fun SettingsScreen(
    state: AppState,
    onExportJson: () -> Unit,
    onExportCsv: () -> Unit,
    onNewPeriod: () -> Unit,
    onClearAll: () -> Unit,
    capturePanel: @Composable () -> Unit,
    updatePanel: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("设置", style = MaterialTheme.typography.titleLarge)

        // 账期
        BrutalCard {
            Text("账期", style = LabelStyle, color = Palette.Muted)
            Spacer(Modifier.height(8.dp))
            if (state.periods.isEmpty()) {
                Text("还没有账期。", style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
            } else {
                state.periods.forEach { p ->
                    val selected = p.id == state.period?.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { state.selectPeriod(p.id) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                p.name,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                            )
                            Text("${p.startDate} ~ ${p.endDate}", style = LabelStyle, color = Palette.Muted)
                        }
                        if (selected) Tag("当前")
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            GhostButton("新建账期", onNewPeriod, modifier = Modifier.fillMaxWidth())
        }

        // 保底线
        BrutalCard {
            Text("保底吃饭线", style = LabelStyle, color = Palette.Muted)
            Spacer(Modifier.height(6.dp))
            Text(
                Money.formatYuan(state.prefs.floorDailyCents) + " / 天",
                style = MoneySmall
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "基础池折算日均低于这条线时，再记非刚需支出会触发红色拦截。换城市、涨价都能调。",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Muted
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1500L, 2000L, 2500L, 3000L, 4000L).forEach { v ->
                    GhostButton(
                        Money.format(v),
                        onClick = { state.setFloorDaily(v) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // 通知记账
        capturePanel()

        // 导出
        BrutalCard {
            Text("离线导出", style = LabelStyle, color = Palette.Muted)
            Spacer(Modifier.height(6.dp))
            Text(
                "本应用没有云同步，导出是唯一的数据携带方式。JSON 可用于备份，CSV 方便用表格看。",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Muted
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostButton("导出 JSON", onExportJson, modifier = Modifier.weight(1f))
                GhostButton("导出 CSV", onExportCsv, modifier = Modifier.weight(1f))
            }
        }

        // 更新
        updatePanel()

        // 危险操作
        BrutalCard(borderColor = Palette.Red) {
            Text("清空全部数据", style = LabelStyle, color = Palette.Red)
            Spacer(Modifier.height(6.dp))
            Text(
                "删掉所有账期与账单，且无法恢复。导出备份后再做这一步。",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Muted
            )
            Spacer(Modifier.height(10.dp))
            GhostButton("清空", onClearAll, modifier = Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** 底部导航项。 */
data class NavItem(
    val label: String,
    val icon: ImageVector,
    val badge: Int = 0
)

/**
 * 底部导航栏。
 *
 * 记账应用单手操作居多：四个页面都是拇指够得到的位置，
 * 所以导航放底部，并且自己处理系统导航栏的安全区。
 */
@Composable
fun BottomNav(
    items: List<NavItem>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Palette.Paper)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(Palette.Line)
        )
        Row(modifier = Modifier.fillMaxWidth()) {
            items.forEachIndexed { i, item ->
                val active = i == selected
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .background(if (active) Palette.Ink else Palette.Paper)
                        .clickable { onSelect(i) }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box {
                            Icon(
                                imageVector = item.icon,
                                contentDescription = item.label,
                                tint = if (active) Palette.Paper else Palette.Ink,
                                modifier = Modifier.size(20.dp)
                            )
                            if (item.badge > 0) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 10.dp, y = (-7).dp)
                                        .background(Palette.Red, RoundedCornerShape(2.dp))
                                        .padding(horizontal = 4.dp, vertical = 1.dp)
                                ) {
                                    Text(
                                        if (item.badge > 99) "99+" else "${item.badge}",
                                        color = Palette.Paper,
                                        style = LabelStyle
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            item.label,
                            color = if (active) Palette.Paper else Palette.Ink,
                            style = LabelStyle,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}

/** 捕获方向的中文标签与颜色。 */
fun captureKindLabel(kind: CaptureKind): String = when (kind) {
    CaptureKind.EXPENSE -> "支出"
    CaptureKind.INCOME -> "收入"
    CaptureKind.REFUND -> "退款"
}

fun captureKindColor(kind: CaptureKind): Color = when (kind) {
    CaptureKind.EXPENSE -> Palette.Ink
    CaptureKind.INCOME -> Palette.Base
    CaptureKind.REFUND -> Palette.Muted
}

private fun hhmm(millis: Long): String =
    java.text.SimpleDateFormat("HH:mm", java.util.Locale.CHINA).format(java.util.Date(millis))

/** 一条待确认的捕获记录。 */
@Composable
fun CaptureRow(c: Capture, onConfirm: () -> Unit, onIgnore: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(c.source, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(6.dp))
                Tag(captureKindLabel(c.kind), captureKindColor(c.kind))
            }
            Spacer(Modifier.height(2.dp))
            Text(
                listOf(
                    c.merchant.ifBlank { "未识别商户" },
                    c.date,
                    hhmm(c.capturedAt)
                ).joinToString(" · "),
                style = LabelStyle,
                color = Palette.Muted
            )
        }
        Text(Money.formatYuan(c.amountCents), style = MoneySmall)
        Spacer(Modifier.width(8.dp))
        Text(
            "确认",
            style = LabelStyle,
            color = Palette.Paper,
            modifier = Modifier
                .background(Palette.Ink, RoundedCornerShape(2.dp))
                .clickable { onConfirm() }
                .padding(horizontal = 9.dp, vertical = 5.dp)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            "忽略",
            style = LabelStyle,
            color = Palette.Muted,
            modifier = Modifier
                .border(1.dp, Palette.Muted, RoundedCornerShape(2.dp))
                .clickable { onIgnore() }
                .padding(horizontal = 9.dp, vertical = 5.dp)
        )
    }
}
