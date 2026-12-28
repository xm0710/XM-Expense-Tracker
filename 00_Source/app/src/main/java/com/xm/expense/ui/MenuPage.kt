package com.xm.expense.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xm.expense.domain.Account
import com.xm.expense.domain.Dates
import com.xm.expense.domain.Money
import com.xm.expense.domain.Period

/**
 * 「我的账本」：账期 + 账户与待还 + 账期汇总入口。
 *
 * 这一页回答的是「我现在有几个账本、欠着多少钱」，
 * 和首页「还剩多少钱」是两个问题，所以单独放一页，不往首页堆。
 *
 * 资产账户余额**故意不算**：没有转账 UI 就没有「钱从哪来」，
 * 算出来一定是错的。宁可只显示欠款，也不显示一个编出来的余额。
 */
@Composable
fun LedgerPage(
    state: AppState,
    onBack: () -> Unit,
    onNewPeriod: () -> Unit,
    onEditPeriod: () -> Unit = {},
    onOpenPeriodSummary: () -> Unit,
    onMessage: (String) -> Unit = {}
) {
    var repaymentAccount by remember { mutableStateOf<Account?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        TopBar(
            leading = { IconSquare(Icons.Outlined.ArrowBack, "返回", onBack) },
            center = { Text("我的账本", style = MaterialTheme.typography.titleMedium) },
            trailing = { }
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // ---------- 当前账期 ----------
            val current = state.period
            if (current == null) {
                BrutalCard(borderColor = Palette.Muted) {
                    Text("还没有账期", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "生活费到账后建一个账期，安全底线才有地方算。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Muted
                    )
                    Spacer(Modifier.height(10.dp))
                    PrimaryButton("建立账期", onNewPeriod, modifier = Modifier.fillMaxWidth())
                }
            } else {
                BrutalCard {
                    Text("当前账期", style = LabelStyle, color = Palette.Muted)
                    Spacer(Modifier.height(4.dp))
                    Text(current.name, style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "${current.startDate} ~ ${current.endDate}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Muted
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Metric("到账", Money.formatYuan(current.incomeCents))
                        Metric(
                            "吃饭保底",
                            "${Money.formatYuan(current.floorDailyCents)}/天",
                            emphasize = Palette.Base
                        )
                    }
                    if (current.configFromPeriodId.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        val from = state.periods.firstOrNull { it.id == current.configFromPeriodId }
                        Text(
                            "配置沿用自 ${from?.name ?: "上一个账期"}",
                            style = LabelStyle,
                            color = Palette.Muted
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GhostButton("账期汇总", onOpenPeriodSummary, modifier = Modifier.weight(1f))
                        GhostButton("编辑账期", onEditPeriod, modifier = Modifier.weight(1f))
                        GhostButton("新建账期", onNewPeriod, modifier = Modifier.weight(1f))
                    }
                }
            }

            // ---------- 账户与待还 ----------
            BrutalCard(borderColor = if (state.totalDebt() > 0) Palette.Flex else Palette.Line) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("账户与待还", style = LabelStyle, color = Palette.Muted, modifier = Modifier.weight(1f))
                    Tag("合计待还 ${Money.formatYuan(state.totalDebt())}", Palette.Flex)
                }
                Spacer(Modifier.height(8.dp))

                val liabilities = state.liabilityAccounts
                if (liabilities.isEmpty()) {
                    Text(
                        "没有负债账户。花呗这类「先花后还」的账户会在这里累计待还。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Muted
                    )
                } else {
                    liabilities.forEachIndexed { i, a ->
                        val debt = state.debtOf(a)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = debt > 0L) { repaymentAccount = a }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(a.name, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    when {
                                        debt < 0 -> "多还了 ${Money.formatYuan(-debt)}"
                                        debt > 0 -> "未结算消费挂在账上，点这里记还款"
                                        else -> "当前没有待还"
                                    },
                                    style = LabelStyle,
                                    color = Palette.Muted
                                )
                            }
                            Text(
                                Money.formatYuan(debt),
                                style = MoneySmall,
                                color = if (debt != 0L) Palette.Flex else Palette.Muted
                            )
                            if (debt > 0L) {
                                Spacer(Modifier.padding(start = 8.dp))
                                Text(
                                    "还款",
                                    style = LabelStyle,
                                    color = Palette.Paper,
                                    modifier = Modifier
                                        .clickable { repaymentAccount = a }
                                        .background(Palette.Ink, Radius.chipShape)
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                        if (i != liabilities.lastIndex) {
                            HorizontalDivider(
                                thickness = 1.dp,
                                color = Palette.Line.copy(alpha = 0.12f)
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "还款不记支出：它只是把已经花掉的钱结清，记支出会重复计算。",
                        style = LabelStyle,
                        color = Palette.Muted
                    )
                }
            }

            // ---------- 全部账期 ----------
            BrutalCard {
                Text("全部账期", style = LabelStyle, color = Palette.Muted)
                Spacer(Modifier.height(6.dp))
                Column {
                    state.periods.forEachIndexed { i, p ->
                        PeriodRow(
                            period = p,
                            selected = p.id == state.period?.id,
                            onClick = { state.selectPeriod(p.id) }
                        )
                        if (i != state.periods.lastIndex) {
                            HorizontalDivider(
                                thickness = 1.dp,
                                color = Palette.Line.copy(alpha = 0.12f)
                            )
                        }
                    }
                }
                if (state.brokenPeriods.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    state.brokenPeriods.forEach { p ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "${p.name}（日期坏了）",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Palette.Red,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                "删除",
                                style = LabelStyle,
                                color = Palette.Red,
                                modifier = Modifier
                                    .clickable { state.deleteBrokenPeriod(p.id) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    repaymentAccount?.let { account ->
        RepaymentDialog(
            state = state,
            account = account,
            onDismiss = { repaymentAccount = null },
            onDone = { message ->
                repaymentAccount = null
                onMessage(message)
            }
        )
    }
}

/** 账期列表行：点一下切过去，当前那个用粗体 + 标签标出来。 */
@Composable
private fun PeriodRow(period: Period, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                period.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
            )
            Text(
                "${period.startDate} ~ ${period.endDate}",
                style = LabelStyle,
                color = Palette.Muted
            )
        }
        if (selected) Tag("当前")
    }
}

@Composable
private fun RepaymentDialog(
    state: AppState,
    account: Account,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit
) {
    val debt = state.debtOf(account)
    var amount by remember {
        mutableStateOf(if (debt > 0L) Money.toPlain(debt) else "")
    }
    var date by remember { mutableStateOf(Dates.today()) }
    var note by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }

    val pendingCount = state.pendingBillsOf(account.id).size
    val validDate = Dates.isValid(date)
    val preview = if (validDate) state.willSettleOf(account.id, date) else null

    DialogShell(title = "记一笔${account.name}还款", onDismiss = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "当前待还 ${Money.formatYuan(debt)}；未结算消费 $pendingCount 笔。" +
                    "还款只结清挂账，不会再记一次支出。",
                style = LabelStyle,
                color = Palette.Muted
            )

            OutlinedTextField(
                value = amount,
                onValueChange = { amount = it; error = "" },
                label = { Text("还款金额（元）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = date,
                onValueChange = { date = it; error = "" },
                label = { Text("还款日期 yyyy-MM-dd") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("备注（可选）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            if (preview != null && preview.first > 0) {
                Text(
                    "按还款日期的结清顺序，预计勾销 ${preview.first} 笔、" +
                        Money.formatYuan(preview.second) + " 挂账消费。",
                    style = LabelStyle,
                    color = Palette.Base
                )
            }
            if (error.isNotBlank()) {
                Text(error, style = MaterialTheme.typography.bodyMedium, color = Palette.Red)
            }

            PrimaryButton(
                "确认还款",
                onClick = {
                    val cents = Money.parseYuan(amount)
                    if (cents == null || cents <= 0L) {
                        error = "金额格式不对，最多两位小数且必须大于 0"
                        return@PrimaryButton
                    }
                    val err = state.recordRepayment(
                        accountId = account.id,
                        date = date,
                        amountCents = cents,
                        note = note.trim()
                    )
                    if (err != null) {
                        error = err
                    } else {
                        onDone("已记录 ${account.name} 还款 ${Money.formatYuan(cents)}")
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
