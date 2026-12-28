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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xm.expense.domain.Bill
import com.xm.expense.domain.BillType
import com.xm.expense.domain.Capture
import com.xm.expense.domain.CaptureKind
import com.xm.expense.domain.Dates
import com.xm.expense.domain.FloorBudget
import com.xm.expense.domain.IntentStatus
import com.xm.expense.domain.Money
import com.xm.expense.domain.NeedType
import com.xm.expense.domain.Reports
import com.xm.expense.domain.Tags

// ======================= 顶栏与悬浮按钮 =======================

/**
 * 三段式顶栏：左 / 中 / 右。
 *
 * 四个页面共用同一个骨架，只有中间和右侧换内容——这样页面之间切换时
 * 顶栏不会跳，用户的手不需要重新找位置。
 */
@Composable
fun TopBar(
    leading: @Composable () -> Unit,
    center: @Composable () -> Unit,
    trailing: @Composable () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.width(88.dp)) { leading() }
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) { center() }
        Row(
            modifier = Modifier.width(88.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) { trailing() }
    }
}

/** 顶栏中间的年月选择器：点开弹窗选年月。 */
@Composable
fun YearMonthSelector(ym: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .background(Palette.Sunken, Radius.controlShape)
            .clickable { open = true }
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        Text("${ym.replace("-", " 年 ")} 月 ▾", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
    }
    if (open) {
        YearMonthPickerDialog(ym, onDismiss = { open = false }) {
            onPick(it)
            open = false
        }
    }
}

/** 年选择器（报表的「年」视图用）。 */
@Composable
fun YearSelector(year: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .background(Palette.Sunken, Radius.controlShape)
            .clickable { open = true }
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        Text("$year 年 ▾", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
    }
    if (open) {
        YearPickerDialog(year, onDismiss = { open = false }) {
            onPick(it)
            open = false
        }
    }
}

/** 蓝色圆形「+」：全应用最高频的操作，固定右下角。 */
@Composable
fun Fab(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(56.dp)
            .shadow(10.dp, CircleShape)
            .background(Palette.Accent, CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Icon(Icons.Outlined.Add, contentDescription = "记一笔", tint = Color.White, modifier = Modifier.size(28.dp))
    }
}

/** 「今」：翻到别的月份后一键回到今天。 */
@Composable
fun TodayButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(40.dp)
            .background(Palette.Card, CircleShape)
            .border(1.dp, Palette.Line, CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text("今", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
    }
}

// ======================= 首页 =======================

@Composable
fun HomeScreen(
    state: AppState,
    onAddBill: () -> Unit,
    onNewPeriod: () -> Unit,
    onOpenDrawer: () -> Unit,
    onOpenCalendar: () -> Unit,
    onOpenReport: () -> Unit,
    onOpenCaptures: () -> Unit,
    onEditBill: (Bill) -> Unit,
    onEditMealFloor: () -> Unit = {},
    onOpenLedger: () -> Unit = {}
) {
    val period = state.period
    val snap = state.snapshot
    val monthBills = state.billsOfMonth()
    val totals = Reports.totals(monthBills)
    val isCurrentMonth = state.selectedMonth == Dates.currentYearMonth()

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            TopBar(
                leading = {
                    IconSquare(Icons.Outlined.Menu, "菜单", onOpenDrawer)
                },
                center = {
                    YearMonthSelector(state.selectedMonth) { state.selectMonth(it) }
                },
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        IconSquare(Icons.Outlined.CalendarMonth, "日历", onOpenCalendar)
                        IconSquare(Icons.Outlined.BarChart, "统计", onOpenReport)
                    }
                }
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 坏数据提示：v0.3 及更早版本可能写进了非法日期的账期，
                // 那种账期会让 App 启动即崩。这里给一个删掉它的出口。
                if (state.brokenPeriods.isNotEmpty()) {
                    BrutalCard(borderColor = Palette.Red) {
                        Text("发现 ${state.brokenPeriods.size} 个坏掉的账期", style = LabelStyle, color = Palette.Red)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "这些账期的日期不是 yyyy-MM-dd 格式（旧版本没拦住），" +
                                "会算不出日均。删掉后重新建一个即可，账单会一起删除。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Palette.Muted
                        )
                        Spacer(Modifier.height(8.dp))
                        state.brokenPeriods.forEach { p ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "${p.name}（${p.startDate} ~ ${p.endDate}）",
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    "删除",
                                    style = LabelStyle,
                                    color = Palette.Paper,
                                    modifier = Modifier
                                        .background(Palette.Red, RoundedCornerShape(2.dp))
                                        .clickable { state.deleteBrokenPeriod(p.id) }
                                        .padding(horizontal = 9.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }

                // 收支大字：首页看「这笔生活费还剩多少」，所以用账期口径；
                // 报表和日历仍按自然月看事实。两套口径分开，是有意的。
                val counted = Reports.countable(state.bills)
                val periodTotals = Reports.totals(counted)
                val elapsedDays = period?.let {
                    val cappedEnd = if (it.endDate < state.today) it.endDate else state.today
                    Dates.daysInclusiveOrNull(it.startDate, cappedEnd) ?: 0
                } ?: 0

                BrutalCard {
                    Text(
                        if (period != null) "本账期支出" else "${state.selectedMonth} 支出",
                        style = LabelStyle,
                        color = Palette.Muted
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        Money.formatYuan(if (period != null) periodTotals.expense else totals.expense),
                        style = MoneyStyle
                    )
                    Spacer(Modifier.height(10.dp))
                    if (period != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            // 收入账单与「到账」不是一回事：退款、卖掉的东西、红包、兼职
                            // 都会让收入大于到账。差多少要摆出来，别让人以为两个数打架。
                            val extraIncome = periodTotals.income - period.incomeCents
                            Metric(
                                "本账期收入",
                                Money.formatYuan(periodTotals.income),
                                emphasize = Palette.Income,
                                hint = when {
                                    period.incomeCents <= 0L -> ""
                                    extraIncome > 0L -> "其中到账 ${Money.formatYuan(period.incomeCents)}"
                                    extraIncome < 0L -> "账期到账 ${Money.formatYuan(period.incomeCents)} 已计入余额"
                                    else -> ""
                                }
                            )
                            Metric("本账期结余", Money.formatYuan(periodTotals.balance))
                            if (elapsedDays > 0) {
                                Metric(
                                    "本账期日均",
                                    Money.formatYuan(periodTotals.expense / elapsedDays),
                                    hint = "已过 $elapsedDays 天"
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "${period.name} · ${period.startDate} ~ ${period.endDate}",
                            style = LabelStyle,
                            color = Palette.Muted
                        )
                    } else {
                        TotalsRow(totals)
                    }
                }

                // 预算模块：没有账期时显示「未设置」，而不是空白
                if (period == null || snap == null) {
                    BrutalCard(borderColor = Palette.Muted) {
                        Text("预算", style = LabelStyle, color = Palette.Muted)
                        Spacer(Modifier.height(6.dp))
                        Text("未设置", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "生活费到账后建一个账期，填入到账总额和每日吃饭保底，" +
                                "安全底线和可自由支配额度就都有了。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Palette.Muted
                        )
                        Spacer(Modifier.height(12.dp))
                        PrimaryButton("设置预算", onNewPeriod, modifier = Modifier.fillMaxWidth())
                    }
                } else {
                    BudgetModule(state, snap, onEditMealFloor)
                }

                // 底线风险提示：余额已低于安全底线（吃饭消耗或确认过的支出）
                if (snap != null && snap.isBelowFloor) {
                    BrutalCard(borderColor = Palette.Red) {
                        Text("吃饭底线风险", style = LabelStyle, color = Palette.Red)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "余额已经低于安全底线，缺口 ${Money.formatYuan(snap.safeFloorCents - snap.balanceCents)}。" +
                                "非吃饭消费会继续要确认，先把吃饭钱留出来。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Palette.Ink
                        )
                    }
                }

                // 通知捕获只是一个入口卡片：明细集中在「待核对」页
                //
                // 为什么不在这里直接列：捕获多的时候首页会被一屏待确认撑满，
                // 预算被顶到看不见的位置——而预算才是首页的主角。
                // 这里只报数量和最新一条，要动就去专门的页面。
                val pending = state.pendingCaptures
                if (pending.isNotEmpty()) {
                    BrutalCard(borderColor = Palette.Flex) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "捕获 · 待核对",
                                style = LabelStyle,
                                color = Palette.Flex,
                                modifier = Modifier.weight(1f)
                            )
                            Tag("${pending.size} 笔", Palette.Flex)
                        }
                        Spacer(Modifier.height(6.dp))
                        val latest = pending.maxByOrNull { it.capturedAt }
                        if (latest != null) {
                            Text(
                                "${latest.source} · ${latest.merchant.ifBlank { "未识别商户" }} · " +
                                    Money.formatYuan(latest.amountCents),
                                style = MaterialTheme.typography.bodyLarge
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "捕获到的消费不会自动入账。去待核对里选分类、改金额、加标签，" +
                                "确认后才从对应的池里扣。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Palette.Muted
                        )
                        Spacer(Modifier.height(10.dp))
                        PrimaryButton("去核对 ${pending.size} 笔", onOpenCaptures, modifier = Modifier.fillMaxWidth())
                    }
                }

                // 花呗待还：挂账消费的钱还在账上，首页必须给一个固定入口。
                // 没欠款就不占位置——首页的主角永远是预算。
                val totalDebt = state.totalDebt()
                if (totalDebt > 0L) {
                    BrutalCard(borderColor = Palette.Flex) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "花呗待还",
                                style = LabelStyle,
                                color = Palette.Flex,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                Money.formatYuan(totalDebt),
                                style = MoneySmall,
                                color = Palette.Flex
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        val liabilities = state.liabilityAccounts
                        val unsettled = liabilities.count { state.debtOf(it) > 0L }
                        Text(
                            if (liabilities.size == 1 && unsettled == 1)
                                "${liabilities.first().name}有未结算的挂账消费，还款日一到就去结清。" +
                                    "挂账已经占过预算额度，还款不再扣一次。"
                            else
                                "$unsettled 个账户有未结算的挂账消费。" +
                                    "挂账已经占过预算额度，还款不再扣一次。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Palette.Muted
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "还款不会重复记支出，只会结清此前已经占用预算的挂账。",
                            style = LabelStyle,
                            color = Palette.Muted
                        )
                        Spacer(Modifier.height(10.dp))
                        PrimaryButton("去还款", onOpenLedger, modifier = Modifier.fillMaxWidth())
                    }
                }

                // 当日 / 近期流水
                RecentSection(state, monthBills, isCurrentMonth, onEditBill)

                Spacer(Modifier.height(84.dp))
            }
        }

        // 悬浮区：FAB 固定右下，「今」在它上方
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = 16.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (!isCurrentMonth) {
                TodayButton(onClick = { state.jumpToCurrentMonth() })
            }
            Fab(onAddBill)
        }
    }
}

/**
 * 首页的预算模块（v0.10）：余额 + 吃饭安全底线 + 可自由支配。
 *
 * 只回答三个问题：还剩多少钱、其中多少要留给吃饭、多少能随便花。
 * 多池时代的四张卡全部退场。
 */
@Composable
private fun BudgetModule(
    state: AppState,
    snap: FloorBudget.Snapshot,
    onEditMealFloor: () -> Unit
) {
    val period = snap.period

    BrutalCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("余额", style = LabelStyle, color = Palette.Muted)
                Spacer(Modifier.height(2.dp))
                Text(
                    "${period.name} · ${period.startDate} ~ ${period.endDate}",
                    style = LabelStyle,
                    color = Palette.Muted
                )
            }
            Text(
                "改保底",
                style = LabelStyle,
                color = Palette.Muted,
                modifier = Modifier
                    .background(Palette.Sunken, Radius.chipShape)
                    .clickable { onEditMealFloor() }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
            Spacer(Modifier.width(6.dp))
            // 天数也是可点的：以前它只读，用户想把「剩 20 天」改成「在学校吃 10 天」
            // 只能去编辑账期，藏得太深。点这里直接改，改完底线立刻跟着降。
            Text(
                if (snap.floorDaysManual) "吃 ${snap.floorDays}/${snap.daysRemaining} 天"
                else "剩 ${snap.daysRemaining} 天",
                style = LabelStyle,
                color = if (snap.floorDaysManual) Palette.Base else Palette.Ink,
                modifier = Modifier
                    .background(Palette.Sunken, Radius.chipShape)
                    .clickable { onEditMealFloor() }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(Money.formatYuan(snap.balanceCents), style = MoneyStyle)
        Spacer(Modifier.height(6.dp))
        Text(
            if (snap.extraIncomeCents > 0L) {
                "到账 ${Money.formatYuan(period.incomeCents)} + 到账外收入 " +
                    "${Money.formatYuan(snap.extraIncomeCents)} − 已计入支出 " +
                    Money.formatYuan(snap.spentCents)
            } else {
                "到账 ${Money.formatYuan(period.incomeCents)} − 已计入支出 " +
                    Money.formatYuan(snap.spentCents)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = Palette.Muted
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // 三格平分宽度：以前按内容自然测宽，轮到最后一格只剩几像素，
            // 「14/33 天」被拆成「14/3 / 3 天」两行——不是数据错，是排版没分宽度。
            Metric(
                "安全底线",
                Money.formatYuan(snap.safeFloorCents),
                emphasize = if (snap.isBelowFloor) Palette.Red else Palette.Base,
                hint = "保底 ${Money.formatYuan(snap.mealFloorDailyCents)}/天" +
                    (if (state.floorAuto) "（自动）" else "") +
                    " × ${snap.floorDays} 天" +
                    (if (snap.protectEnabled) " · 已开保护" else " · 未保护"),
                modifier = Modifier.weight(1f)
            )
            Metric(
                "可自由支配",
                Money.formatYuan(snap.freeCents),
                emphasize = if (snap.freeCents < 0) Palette.Red else Palette.Ink,
                modifier = Modifier.weight(1f)
            )
            Metric(
                "已过",
                "${snap.daysElapsed}/${snap.totalDays}",
                hint = "天 · 剩 ${snap.daysRemaining}",
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/** 首页的当日 / 近期流水。 */@Composable
private fun RecentSection(
    state: AppState,
    monthBills: List<Bill>,
    isCurrentMonth: Boolean,
    onEditBill: (Bill) -> Unit
) {
    val todayBills = if (isCurrentMonth) monthBills.filter { it.date == state.today } else emptyList()
    val recent = monthBills.filter { it.date != state.today }.take(8)

    if (todayBills.isEmpty() && recent.isEmpty()) {
        EmptyHint(
            title = "这个月还没有流水",
            body = "点右下角的「+」记一笔。"
        )
        return
    }

    if (todayBills.isNotEmpty()) {
        BrutalCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("当日", style = LabelStyle, color = Palette.Muted, modifier = Modifier.weight(1f))
                val t = Reports.totals(todayBills)
                Text(
                    "支 ${Money.formatYuan(t.expense)}",
                    style = LabelStyle,
                    color = Palette.Ink
                )
            }
            Spacer(Modifier.height(8.dp))
            todayBills.forEach { b -> BillRow(b, state, onDelete = null, onEdit = { onEditBill(b) }) }
        }
    }

    if (recent.isNotEmpty()) {
        BrutalCard {
            Text("近期", style = LabelStyle, color = Palette.Muted)
            Spacer(Modifier.height(8.dp))
            recent.forEach { b -> BillRow(b, state, onDelete = null, onEdit = { onEditBill(b) }) }
        }
    }
}

// ======================= 流水列表页 =======================

@Composable
fun FlowScreen(
    state: AppState,
    onOpenDrawer: () -> Unit,
    onEditBill: (Bill) -> Unit
) {
    val bills = state.billsOfMonth()

    // ---------- 多选模式 ----------
    var selecting by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showBulkEdit by remember { mutableStateOf(false) }
    var pendingBulk by remember { mutableStateOf(false) }
    val selectable = remember(bills) { bills.map { it.id }.toSet() }

    /** 退出多选时清干净：不然下次进来还挂着上次的选中，一按「批量改」改到旧账单。 */
    fun exitSelection() {
        selecting = false
        selectedIds = emptySet()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopBar(
            leading = {
                if (selecting) {
                    IconSquare(Icons.Outlined.Close, "取消多选", { exitSelection() })
                } else {
                    IconSquare(Icons.Outlined.Menu, "菜单", onOpenDrawer)
                }
            },
            center = {
                if (selecting) {
                    Text(
                        "已选 ${selectedIds.size} 笔",
                        style = MaterialTheme.typography.titleMedium
                    )
                } else {
                    YearMonthSelector(state.selectedMonth) { state.selectMonth(it) }
                }
            },
            trailing = {
                if (selecting) {
                    Text(
                        if (selectedIds.size == selectable.size) "全不选" else "全选",
                        style = LabelStyle,
                        color = Palette.Ink,
                        modifier = Modifier
                            .clickable {
                                selectedIds = if (selectedIds.size == selectable.size) {
                                    emptySet()
                                } else {
                                    selectable
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                } else if (bills.isNotEmpty()) {
                    Text(
                        "选择",
                        style = LabelStyle,
                        color = Palette.Muted,
                        modifier = Modifier
                            .clickable { selecting = true }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
            }
        )

        if (bills.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.Center
            ) {
                EmptyHint("这个月还没有流水", "回首页点右下角的「+」记一笔。")
            }
            return@Column
        }

        val grouped = bills.groupBy { it.date }.toSortedMap(reverseOrder())
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            grouped.forEach { (date, list) ->
                val t = Reports.totals(list)
                BrutalCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(date, style = MoneySmall, modifier = Modifier.weight(1f))
                        Text("收 ${Money.format(t.income)}", style = LabelStyle, color = Palette.Income)
                        Spacer(Modifier.width(8.dp))
                        Text("支 ${Money.format(t.expense)}", style = LabelStyle, color = Palette.Ink)
                    }
                    Spacer(Modifier.height(8.dp))
                    list.forEach { b ->
                        val isSelected = b.id in selectedIds
                        BillRow(
                            b,
                            state,
                            onDelete = if (selecting) null else ({ state.deleteBill(b.id) }),
                            onEdit = if (selecting) null else ({ onEditBill(b) }),
                            selected = if (selecting) isSelected else null,
                            onToggle = if (selecting) {
                                {
                                    selectedIds = if (isSelected) {
                                        selectedIds - b.id
                                    } else {
                                        selectedIds + b.id
                                    }
                                }
                            } else null
                        )
                    }
                }
            }
            Spacer(Modifier.height(if (selecting) 88.dp else 24.dp))
        }

        // 多选操作条：只在选择态出现，避免平时占地方
        if (selecting) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Palette.Card)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (selectedIds.isEmpty()) "点账单选中" else "已选 ${selectedIds.size} 笔",
                    style = LabelStyle,
                    color = Palette.Muted,
                    modifier = Modifier.weight(1f)
                )
                PrimaryButton(
                    "批量修改",
                    onClick = {
                        if (selectedIds.isEmpty()) {
                            return@PrimaryButton
                        }
                        pendingBulk = true
                    }
                )
            }
        }
    }

    if (pendingBulk) {
        BulkEditDialog(
            state = state,
            count = selectedIds.size,
            onDismiss = { pendingBulk = false },
            onApply = { edit ->
                val err = state.bulkUpdate(selectedIds, edit)
                if (err == null) {
                    pendingBulk = false
                    exitSelection()
                }
                err
            }
        )
    }
}

// ======================= 报表页 =======================

/** 报表口径：账期（生活费视角）/ 自然月 / 自然年（事实视角）。 */
private enum class ReportScope(val label: String) {
    PERIOD("账期"),
    MONTH("月"),
    YEAR("年")
}

@Composable
fun ReportScreen(state: AppState, onBack: () -> Unit, onAddBill: () -> Unit) {
    var scope by remember { mutableStateOf(ReportScope.MONTH) }
    var filter by remember { mutableStateOf(Reports.Filter()) }
    var showFilter by remember { mutableStateOf(false) }

    val period = state.period
    val year = state.selectedMonth.take(4)
    val scoped = when (scope) {
        ReportScope.PERIOD ->
            if (period != null) Reports.inPeriod(state.allBills, period) else emptyList()
        ReportScope.MONTH -> Reports.inMonth(state.allBills, state.selectedMonth)
        ReportScope.YEAR -> Reports.inYear(state.allBills, year)
    }
    val filtered = Reports.apply(scoped, filter)
    val totals = Reports.totals(filtered)
    val series = when (scope) {
        ReportScope.PERIOD ->
            if (period != null) Reports.dailySeries(filtered, period.startDate, period.endDate)
            else emptyList()
        ReportScope.MONTH -> Reports.dailySeries(filtered, state.selectedMonth)
        ReportScope.YEAR -> Reports.monthlySeries(filtered, year)
    }

    // 饼图跟着当前方向走：筛了收入就画收入，否则画支出
    val pieType = if (filter.types.size == 1 && filter.types.contains(BillType.INCOME)) {
        BillType.INCOME
    } else {
        BillType.EXPENSE
    }
    val pie = Reports.byCategory(filtered, pieType)

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            TopBar(
                leading = { IconSquare(Icons.Outlined.ArrowBack, "返回", onBack) },
                center = {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        // 口径切换（v0.9.1）：没有账期时不显示「账期」，别给死按钮
                        if (period != null) {
                            ChoiceChip(ReportScope.PERIOD.label, scope == ReportScope.PERIOD, Palette.Ink) {
                                scope = ReportScope.PERIOD
                            }
                        }
                        ChoiceChip(ReportScope.MONTH.label, scope == ReportScope.MONTH, Palette.Ink) {
                            scope = ReportScope.MONTH
                        }
                        ChoiceChip(ReportScope.YEAR.label, scope == ReportScope.YEAR, Palette.Ink) {
                            scope = ReportScope.YEAR
                        }
                    }
                },
                trailing = {
                    IconSquare(
                        Icons.Outlined.FilterList,
                        "筛选",
                        onClick = { showFilter = true },
                        badge = filter.activeCount
                    )
                }
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 区间选择：账期显示首尾日期；月视图选年月，年视图选年
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    when (scope) {
                        ReportScope.PERIOD -> Text(
                            period?.let { "${it.name}　${it.startDate} ~ ${it.endDate}" } ?: "账期已不存在",
                            style = LabelStyle,
                            color = Palette.Muted
                        )
                        ReportScope.MONTH -> YearMonthSelector(state.selectedMonth) { state.selectMonth(it) }
                        ReportScope.YEAR -> YearSelector(year) { state.selectMonth("$it-01") }
                    }
                }

                if (filter.activeCount > 0) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "已启用 ${filter.activeCount} 条筛选",
                            style = LabelStyle,
                            color = Palette.Flex,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "清除",
                            style = LabelStyle,
                            color = Palette.Muted,
                            modifier = Modifier.clickable { filter = Reports.Filter() }
                        )
                    }
                }

                // 收支总览
                BrutalCard {
                    Text(
                        when (scope) {
                            ReportScope.PERIOD -> period?.let { "${it.name} · 账期收支总览" } ?: "收支总览"
                            ReportScope.MONTH -> "${state.selectedMonth} 收支总览"
                            ReportScope.YEAR -> "$year 年收支总览"
                        },
                        style = LabelStyle,
                        color = Palette.Muted
                    )
                    Spacer(Modifier.height(10.dp))
                    TotalsRow(totals)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "共 ${filtered.size} 笔",
                        style = LabelStyle,
                        color = Palette.Muted
                    )
                }

                // 每日 / 每月统计折线图
                BrutalCard {
                    Text(
                        if (scope == ReportScope.YEAR) "每月支出趋势" else "每日支出趋势",
                        style = LabelStyle,
                        color = Palette.Muted
                    )
                    Spacer(Modifier.height(10.dp))
                    LineChart(series)
                }

                // 分类饼图
                BrutalCard {
                    Text(
                        if (pieType == BillType.INCOME) "收入构成" else "支出构成",
                        style = LabelStyle,
                        color = Palette.Muted
                    )
                    Spacer(Modifier.height(10.dp))
                    PieChart(pie)
                }

                Spacer(Modifier.height(24.dp))
            }
        }

        Fab(
            onClick = onAddBill,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = 16.dp)
        )
    }

    if (showFilter) {
        ReportFilterDialog(
            categories = state.categories,
            filter = filter,
            onDismiss = { showFilter = false },
            onApply = {
                filter = it
                showFilter = false
            }
        )
    }
}

// ======================= 日历视图页 =======================

/** 日历下方标签栏的四种口径。 */
private enum class CalendarMode(val label: String) {
    BOTH("收&支"),
    BALANCE("结余"),
    INCOME("收入"),
    EXPENSE("支出")
}

/** 日历热力底色的方向：收入绿、支出红（与收支语义色一致）。 */
private enum class HeatTone { INCOME, EXPENSE }

@Composable
fun CalendarScreen(
    state: AppState,
    onBack: () -> Unit,
    onAddBill: () -> Unit,
    onEditBill: (Bill) -> Unit
) {
    var mode by remember { mutableStateOf(CalendarMode.BOTH) }
    var selectedDate by remember { mutableStateOf(state.today) }
    var showMore by remember { mutableStateOf(false) }
    // 口径切换（v0.9.1）：账期看「这期花了多少」，自然月看「这个月花了多少」。
    // 格子永远按自然月摆（日历本来就是月历），账期口径只是把界外日期灰掉 + 顶部换成账期合计。
    var periodMode by remember { mutableStateOf(false) }

    val period = state.period
    val dayBills = Reports.onDate(state.allBills, selectedDate)
    val dayTotals = Reports.totals(dayBills)
    val periodTotals = period?.let { Reports.totals(Reports.inPeriod(state.allBills, it)) }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            TopBar(
                leading = { IconSquare(Icons.Outlined.ArrowBack, "返回", onBack) },
                center = { YearMonthSelector(state.selectedMonth) { state.selectMonth(it) } },
                trailing = {
                    IconSquare(Icons.Outlined.MoreVert, "更多", onClick = { showMore = true })
                }
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // 口径切换：账期 / 自然月。没有账期时不给死按钮
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (period != null) {
                        ChoiceChip("账期", periodMode, Palette.Ink) {
                            periodMode = true
                            // 切到账期起点所在的自然月，别让用户对着空白页猜
                            state.selectMonth(period.startDate.take(7))
                        }
                        Spacer(Modifier.width(6.dp))
                    }
                    ChoiceChip("自然月", !periodMode, Palette.Ink) { periodMode = false }
                    if (periodMode) {
                        Spacer(Modifier.width(10.dp))
                        Text(
                            period?.let { "${it.name}　${it.startDate} ~ ${it.endDate}" } ?: "账期已不存在",
                            style = LabelStyle,
                            color = Palette.Muted,
                            maxLines = 1
                        )
                    }
                }

                // 账期合计：口径为账期时，顶上先回答「这期收了多少、花了多少」
                if (periodMode && period != null && periodTotals != null) {
                    BrutalCard {
                        Text("${period.name} · 账期收支", style = LabelStyle, color = Palette.Muted)
                        Spacer(Modifier.height(8.dp))
                        TotalsRow(periodTotals)
                    }
                }

                // 日历网格：
                //  - 自然月口径：一张月历（旧行为）。
                //  - 账期口径：账期跨过几个自然月就画几张，从上往下滚着看完整跨度
                //    （如 11-20 ~ 12-19 能看到 11 月和 12 月），格子按金额做热力着色。
                val visibleMonths = if (periodMode && period != null) {
                    Reports.monthsOfPeriod(period)
                } else {
                    listOf(state.selectedMonth)
                }
                // 热力标尺：取所有可见格子里当前口径金额的最大值，避免每个月深浅标准不一
                val allVisibleCells = visibleMonths.flatMap { ym ->
                    Reports.monthGrid(state.allBills, ym)
                }
                val heatMax = allVisibleCells.maxOf { c ->
                    when (mode) {
                        CalendarMode.INCOME -> c.totals.income
                        CalendarMode.BALANCE -> kotlin.math.abs(c.totals.balance)
                        else -> c.totals.expense
                    }
                }.coerceAtLeast(1L)

                visibleMonths.forEachIndexed { monthIdx, ym ->
                    if (monthIdx > 0) Spacer(Modifier.height(10.dp))
                    if (visibleMonths.size > 1) {
                        Text(
                            "${ym.take(4)} 年 ${ym.takeLast(2)} 月",
                            style = LabelStyle,
                            color = Palette.Ink
                        )
                        Spacer(Modifier.height(4.dp))
                    }
                    // 星期表头
                    Row(modifier = Modifier.fillMaxWidth()) {
                        listOf("一", "二", "三", "四", "五", "六", "日").forEach { d ->
                            Text(
                                d,
                                style = LabelStyle,
                                color = Palette.Muted,
                                modifier = Modifier.weight(1f),
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    val cells = Reports.monthGrid(state.allBills, ym)
                    cells.chunked(7).forEach { week ->
                        Row(modifier = Modifier.fillMaxWidth()) {
                            week.forEach { cell ->
                                val inScope = !periodMode || period == null ||
                                    (cell.date >= period.startDate && cell.date <= period.endDate)
                                val heat = when (mode) {
                                    CalendarMode.INCOME -> cell.totals.income
                                    CalendarMode.BALANCE -> kotlin.math.abs(cell.totals.balance)
                                    else -> cell.totals.expense
                                }
                                CalendarCellView(
                                    cell = cell,
                                    mode = mode,
                                    isToday = cell.date == state.today,
                                    isSelected = cell.date == selectedDate,
                                    inScope = inScope,
                                    heat = if (inScope) heat.toFloat() / heatMax else 0f,
                                    // 热力色按收支方向走：收入绿、支出/结余负红（与参考图一致）。
                                    // 收&支混合档看净额方向：收>支偏绿，否则偏红。
                                    tone = when (mode) {
                                        CalendarMode.INCOME -> HeatTone.INCOME
                                        CalendarMode.BALANCE -> if (cell.totals.balance >= 0L) HeatTone.INCOME else HeatTone.EXPENSE
                                        CalendarMode.EXPENSE -> HeatTone.EXPENSE
                                        CalendarMode.BOTH -> if (cell.totals.income > cell.totals.expense) HeatTone.INCOME else HeatTone.EXPENSE
                                    },
                                    modifier = Modifier.weight(1f),
                                    onClick = { selectedDate = cell.date }
                                )
                            }
                        }
                    }
                }

                // 标签栏：收&支 / 结余 / 收入 / 支出
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CalendarMode.values().forEach { m ->
                        Box(modifier = Modifier.weight(1f)) {
                            ChoiceChip(m.label, mode == m, Palette.Ink) { mode = m }
                        }
                    }
                }

                // 选中日期明细
                BrutalCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(selectedDate, style = MoneySmall, modifier = Modifier.weight(1f))
                        Text("收 ${Money.format(dayTotals.income)}", style = LabelStyle, color = Palette.Income)
                        Spacer(Modifier.width(8.dp))
                        Text("支 ${Money.format(dayTotals.expense)}", style = LabelStyle, color = Palette.Ink)
                    }
                    Spacer(Modifier.height(8.dp))
                    if (dayBills.isEmpty()) {
                        Text(
                            "这一天没有流水。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Palette.Muted
                        )
                    } else {
                        dayBills.forEach { b ->
                            BillRow(
                                b,
                                state,
                                onDelete = { state.deleteBill(b.id) },
                                onEdit = { onEditBill(b) }
                            )
                        }
                    }
                }

                Spacer(Modifier.height(84.dp))
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = 16.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            TodayButton(onClick = {
                state.jumpToCurrentMonth()
                selectedDate = state.today
            })
            Fab(onAddBill)
        }
    }

    if (showMore) {
        CalendarMoreDialog(
            onDismiss = { showMore = false },
            onJumpToday = {
                state.jumpToCurrentMonth()
                selectedDate = state.today
                showMore = false
            },
            onJumpHome = {
                showMore = false
                onBack()
            }
        )
    }
}

/**
 * 日历里的一个格子：日期数字 + 热力底色 + 按当前口径显示的金额。
 *
 * 热力：底色按收支方向着色——收入绿、支出红，金额越大越深（GitHub 贡献图那种观感）。
 * 选中态用实心墨色盖过热力；界外日期灰显、不着色。
 */
@Composable
private fun CalendarCellView(
    cell: Reports.DayCell,
    mode: CalendarMode,
    isToday: Boolean,
    isSelected: Boolean,
    modifier: Modifier = Modifier,
    /** 账期口径下界外的日期：金额一律灰显，日期数字保持可读。 */
    inScope: Boolean = true,
    /** 当前金额相对可见区间最大值的比例 0..1，驱动热力底色。 */
    heat: Float = 0f,
    /** 热力方向：收入绿、支出红。 */
    tone: HeatTone = HeatTone.EXPENSE,
    onClick: () -> Unit
) {
    val t = cell.totals
    val (text, rawColor) = when (mode) {
        CalendarMode.BOTH -> when {
            t.expense > 0L && t.income > 0L -> "收${Money.format(t.income)}" to Palette.Income
            t.expense > 0L -> "-${Money.format(t.expense)}" to Palette.Red
            t.income > 0L -> "+${Money.format(t.income)}" to Palette.Income
            else -> "" to Palette.Muted
        }
        CalendarMode.BALANCE -> when {
            t.income == 0L && t.expense == 0L -> "" to Palette.Muted
            t.balance >= 0L -> "+${Money.format(t.balance)}" to Palette.Income
            else -> Money.format(t.balance) to Palette.Red
        }
        CalendarMode.INCOME -> if (t.income > 0L) "+${Money.format(t.income)}" to Palette.Income else "" to Palette.Muted
        CalendarMode.EXPENSE -> if (t.expense > 0L) "-${Money.format(t.expense)}" to Palette.Red else "" to Palette.Muted
    }
    // 界外日期：金额收进灰色，跟「不计入本账期」的灰显同一个语义
    val color = if (inScope) rawColor else Palette.Muted

    // 热力底色：收入=绿、支出=红，金额越大颜色越深（参考收支语义色 Palette.Income / Red）。
    // 用浅纸色起步而不是纯白，保证小额也看得出一点点色；无量则不着色。
    val heatSafe = heat.coerceIn(0f, 1f)
    val (heatStart, heatEnd) = when (tone) {
        HeatTone.INCOME -> Color(0xFFDCEDE3) to Palette.Income   // 浅绿 → 深绿
        HeatTone.EXPENSE -> Color(0xFFF4DED9) to Palette.Red     // 浅红 → 深红
    }
    val heatBg = if (inScope && cell.inMonth && heatSafe > 0f) {
        lerp(heatStart, heatEnd, (0.10f + 0.82f * heatSafe).coerceIn(0f, 1f))
    } else {
        Color.Transparent
    }
    // 深色热力底上文字改浅，保证可读（reduced-transparency 由系统主题兜底）
    val onHeat = heatSafe > 0.52f
    val inkColor = if (isSelected) Palette.Paper
        else if (onHeat && inScope) Palette.Card
        else if (cell.inMonth) Palette.Ink
        else Palette.Muted

    Column(
        modifier = modifier
            .height(52.dp)
            .padding(1.dp)
            .background(
                when {
                    isSelected -> Palette.Ink
                    else -> heatBg
                },
                RoundedCornerShape(3.dp)
            )
            .border(
                width = if (isToday || isSelected) 2.dp else 1.dp,
                color = if (isToday || isSelected) Palette.Line else Color(0xFFDCD8D0),
                shape = RoundedCornerShape(3.dp)
            )
            .clickable { onClick() }
            .padding(3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            if (cell.inMonth) "${cell.day}" else "",
            style = LabelStyle,
            color = inkColor
        )
        if (text.isNotBlank()) {
            Text(
                text,
                style = androidx.compose.ui.text.TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Medium
                ),
                color = if (isSelected) Palette.Paper else if (onHeat && inScope) Palette.Card else color,
                maxLines = 1
            )
        }
    }
}

// ======================= 汇总（底线 + 意向缓冲） =======================

/**
 * 账期汇总：底线消耗与意向缓冲。
 *
 * 报表页按自然月回答「花了多少」，而底线必须按账期回答「留够没」。
 * 两套口径混在一起会互相污染，所以单独放一页，从首页抽屉进。
 */
@Composable
fun PeriodSummaryScreen(state: AppState, onAddIntent: () -> Unit) {
    val snap = state.snapshot
    val period = state.period
    if (period == null || snap == null) {
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.Center
        ) {
            EmptyHint("还没有账期", "建立账期后这里会显示余额、安全底线与意向缓冲。")
        }
        return
    }

    // 历史破防标记只作展示（v0.10 起不再产生新标记）
    val breaches = state.bills.filter { it.isBreach }
    val byCategory = breaches.groupBy { it.categoryId }
        .map { (id, list) -> Triple(id, list.size, list.sumOf { it.amountCents }) }
        .sortedByDescending { it.third }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("${period.name} · 账期汇总", style = MaterialTheme.typography.titleLarge)

        BrutalCard {
            Text("吃饭安全底线", style = LabelStyle, color = Palette.Muted)
            Spacer(Modifier.height(10.dp))
            Row {
                Text("安全底线", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text(Money.formatYuan(snap.safeFloorCents), style = MoneySmall, color = Palette.Base)
            }
            Spacer(Modifier.height(4.dp))
            Row {
                Text("可自由支配", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text(
                    Money.formatYuan(snap.freeCents),
                    style = MoneySmall,
                    color = if (snap.freeCents < 0) Palette.Red else Palette.Ink
                )
            }
            Spacer(Modifier.height(4.dp))
            Row {
                Text("吃饭已花（本账期）", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text(Money.formatYuan(snap.mealSpentCents), style = MoneySmall)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "底线 = ${if (snap.floorDaysManual) "还要吃" else "剩余"} ${snap.floorDays} 天 × " +
                    "保底 ${Money.formatYuan(snap.mealFloorDailyCents)}/天；" +
                    "保护开关${if (snap.protectEnabled) "已开启" else "已关闭"}。",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Muted
            )
        }

        if (breaches.isNotEmpty()) {
            BrutalCard(borderColor = Palette.Muted) {
                Text("历史破防标记（旧版）", style = LabelStyle, color = Palette.Muted)
                Spacer(Modifier.height(8.dp))
                Text(
                    "旧版本的破防统计已废弃，以下只是历史标记，不再新增。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted
                )
                Spacer(Modifier.height(8.dp))
                byCategory.forEach { (id, count, sum) ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(state.categoryName(id), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Tag("$count 次", Palette.Muted)
                        Spacer(Modifier.width(8.dp))
                        Text(Money.formatYuan(sum), style = MoneySmall)
                    }
                }
            }
        }

        BrutalCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("意向缓冲", style = LabelStyle, color = Palette.Muted, modifier = Modifier.weight(1f))
                Text(
                    "加一个",
                    style = LabelStyle,
                    color = Palette.Ink,
                    modifier = Modifier
                        .border(1.dp, Palette.Line, Radius.chipShape)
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
                                state.categoryName(item.categoryId),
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
                                .border(1.dp, Palette.Line, Radius.chipShape)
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

// ======================= 账单条目 =======================

@Composable
fun BillRow(
    b: Bill,
    state: AppState,
    onDelete: (() -> Unit)?,
    onEdit: (() -> Unit)? = null,
    /** 非 null = 多选模式：这一行显示勾选态，且不再显示「改 / 删」。 */
    selected: Boolean? = null,
    onToggle: (() -> Unit)? = null
) {
    val isIncome = b.type == BillType.INCOME
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onToggle != null) Modifier.clickable { onToggle() } else Modifier)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selected != null) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .border(1.dp, if (selected) Palette.Ink else Palette.Line, RoundedCornerShape(2.dp))
                    .background(
                        if (selected) Palette.Ink else Color.Transparent,
                        RoundedCornerShape(2.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (selected) Text("✓", style = LabelStyle, color = Palette.Paper)
            }
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    state.categoryName(b.categoryId),
                    style = MaterialTheme.typography.bodyLarge,
                    // 不计入本账期的条目整行灰显：钱出去了、流水留着，但一眼就能
                    // 看出「这笔不在预算里」。用 alpha 而不是换灰色文字——
                    // 换色会和 Muted 备注混在一起，灰显是要整行都退后一步。
                    fontWeight = FontWeight.Medium,
                    color = if (b.excludedFromPeriod) Palette.Muted else Color.Unspecified
                )
                Spacer(Modifier.width(6.dp))
                if (b.excludedFromPeriod) {
                    Tag("不计入本账期", Palette.Muted)
                    Spacer(Modifier.width(4.dp))
                }
                if (isIncome) {
                    Tag("收入", Palette.Income)
                } else {
                    Tag(
                        if (b.needType == NeedType.NEED) "刚需" else "弹性",
                        if (b.needType == NeedType.NEED) Palette.Base else Palette.Flex
                    )
                }
            }
            // 不计入的原因（报销、跨账期）跟在条目下面，和备注同级展示
            if (b.excludedFromPeriod && b.excludeReason.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text("原因：${b.excludeReason}", style = LabelStyle, color = Palette.Muted)
            }
            if (b.note.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(b.note, style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
            }
            // 标签单独一行：它是用户的第二套线索，不该被备注淹没
            if (b.tags.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    Tags.display(b.tags),
                    style = LabelStyle,
                    color = Palette.Base
                )
            }
        }
        Text(
            if (isIncome) "+${Money.formatYuan(b.amountCents)}" else Money.formatYuan(b.amountCents),
            style = MoneySmall,
            color = when {
                // 不计入本账期：金额也要跟着退灰，不能只有名字灰、金额还黑着
                b.excludedFromPeriod -> Palette.Muted
                isIncome -> Palette.Income
                else -> Palette.Ink
            }
        )
        // 多选模式下隐藏「改 / 删」：这时候点行是选中，出现小按钮会误触
        if (selected == null && onEdit != null) {
            Spacer(Modifier.width(8.dp))
            Text(
                "改",
                style = LabelStyle,
                color = Palette.Ink,
                modifier = Modifier
                    .border(1.dp, Palette.Line, Radius.chipShape)
                    .clickable { onEdit() }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
        if (selected == null && onDelete != null) {
            Spacer(Modifier.width(8.dp))
            Text(
                "删",
                style = LabelStyle,
                color = Palette.Muted,
                modifier = Modifier
                    .border(1.dp, Palette.Line, Radius.chipShape)
                    .clickable { onDelete() }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

// ======================= 底部导航 =======================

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

// ======================= 通知捕获条目 =======================

/** 捕获方向的中文标签与颜色。 */
fun captureKindLabel(kind: CaptureKind): String = when (kind) {
    CaptureKind.EXPENSE -> "支出"
    CaptureKind.INCOME -> "收入"
    CaptureKind.REFUND -> "退款"
}

fun captureKindColor(kind: CaptureKind): Color = when (kind) {
    CaptureKind.EXPENSE -> Palette.Ink
    CaptureKind.INCOME -> Palette.Income
    CaptureKind.REFUND -> Palette.Muted
}

private fun hhmm(millis: Long): String =
    java.text.SimpleDateFormat("HH:mm", java.util.Locale.CHINA).format(java.util.Date(millis))

/** 一条待确认的捕获记录。 */
@Composable
fun CaptureRow(
    c: Capture,
    onConfirm: () -> Unit,
    onIgnore: () -> Unit,
    confirmLabel: String = "确认"
) {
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
            confirmLabel,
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
                .border(1.dp, Palette.Line, Radius.chipShape)
                .clickable { onIgnore() }
                .padding(horizontal = 9.dp, vertical = 5.dp)
        )
    }
}
