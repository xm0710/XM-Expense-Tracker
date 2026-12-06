package com.xm.expense.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.xm.expense.domain.Alerts
import com.xm.expense.domain.Budget
import com.xm.expense.domain.Category
import com.xm.expense.domain.Dates
import com.xm.expense.domain.Money
import com.xm.expense.domain.NeedType
import com.xm.expense.domain.Period

/** 弹窗外壳：统一粗边框 + 纸底。 */
@Composable
fun DialogShell(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Palette.Card, RoundedCornerShape(4.dp))
                .border(2.dp, Palette.Line, RoundedCornerShape(4.dp))
                .padding(18.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(
                    "关闭",
                    style = LabelStyle,
                    color = Palette.Muted,
                    modifier = Modifier.clickable { onDismiss() }
                )
            }
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

/**
 * 记账弹窗的预填数据。
 *
 * 通知捕获的确认走同一个弹窗：金额、商户、日期已经填好，
 * 用户只需要选分类和刚需/弹性——也就是决定这笔从哪个池扣。
 */
data class BillDraft(
    val amountYuan: String,
    val note: String = "",
    val date: String = "",
    /** 非空 = 这笔来自通知捕获，确认后要把捕获记录标记为已接受 */
    val captureId: String = ""
)

/** 记一笔。 */
@Composable
fun AddBillDialog(
    state: AppState,
    onDismiss: () -> Unit,
    draft: BillDraft? = null
) {
    val period = state.period ?: return
    var amount by remember { mutableStateOf(draft?.amountYuan ?: "") }
    var categoryId by remember {
        mutableStateOf(
            // 捕获来的消费不知道是什么，默认落到「其他」而不是「三餐」：
            // 默认三餐会让它悄悄从基础生存池扣。
            if (draft != null) "c_other" else state.categories.firstOrNull()?.id ?: "c_meal"
        )
    }
    var needType by remember {
        mutableStateOf(if (draft != null) NeedType.FLEX else NeedType.NEED)
    }
    var date by remember {
        mutableStateOf(
            (draft?.date?.takeIf { it.isNotBlank() } ?: state.today)
                .coerceIn(period.startDate, period.endDate)
        )
    }
    var note by remember { mutableStateOf(draft?.note ?: "") }
    var error by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<Alerts.Alert?>(null) }
    var needFallbackConfirm by remember { mutableStateOf(false) }

    fun pickCategory(c: Category) {
        categoryId = c.id
        // 分类只给默认值，用户可以逐笔改
        needType = c.defaultNeed
    }

    /** 提交：捕获来的走 acceptCapture（成功后标记已接受），手动记的走 addBill。 */
    fun submit(cents: Long, forceFromBase: Boolean): String? {
        val captureId = draft?.captureId.orEmpty()
        return if (captureId.isBlank()) {
            state.addBill(
                amountCents = cents,
                categoryId = categoryId,
                needType = needType,
                date = date,
                note = note,
                forceFromBase = forceFromBase
            )
        } else {
            state.acceptCapture(
                captureId = captureId,
                amountCents = cents,
                categoryId = categoryId,
                needType = needType,
                date = date,
                note = note,
                forceFromBase = forceFromBase
            )
        }
    }

    DialogShell(if (draft != null) "确认这笔捕获" else "记一笔", onDismiss) {
        Column(
            modifier = Modifier
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedTextField(
                value = amount,
                onValueChange = { amount = it; error = "" },
                label = { Text("金额（元）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Text("分类", style = LabelStyle, color = Palette.Muted)
            CategoryGrid(state.categories, categoryId, ::pickCategory)

            Text("刚需 / 弹性", style = LabelStyle, color = Palette.Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceChip("刚需 · 吃饭通勤", needType == NeedType.NEED, Palette.Base) {
                    needType = NeedType.NEED
                }
                ChoiceChip("弹性 · 网购聚餐", needType == NeedType.FLEX, Palette.Flex) {
                    needType = NeedType.FLEX
                }
            }
            Text(
                if (needType == NeedType.NEED) "从基础生存池扣，计入日均。"
                else "从弹性快乐池扣，不动吃饭的钱。",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Muted
            )

            OutlinedTextField(
                value = date,
                onValueChange = { date = it; error = "" },
                label = { Text("日期（yyyy-MM-dd）") },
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

            if (error.isNotBlank()) {
                Text(error, style = MaterialTheme.typography.bodyMedium, color = Palette.Red)
            }

            PrimaryButton(
                "记下",
                onClick = {
                    val cents = Money.parseYuan(amount)
                    if (cents == null || cents <= 0L) {
                        error = "金额格式不对，最多两位小数"
                        return@PrimaryButton
                    }
                    // 先看是不是需要红色拦截
                    val red = state.previewBill(cents, needType)
                    if (red != null && confirm == null) {
                        confirm = red
                        return@PrimaryButton
                    }
                    // 弹性池不够：必须显式确认从基础池扣
                    if (state.needsBaseFallback(cents, needType) && !needFallbackConfirm && confirm == null) {
                        needFallbackConfirm = true
                        return@PrimaryButton
                    }
                    val err = submit(cents, state.needsBaseFallback(cents, needType))
                    if (err != null) error = err else onDismiss()
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    // 红色拦截：强提醒二次确认
    confirm?.let { alert ->
        DialogShell("确认这笔支出", { confirm = null }) {
            AlertBanner(alert)
            Spacer(Modifier.height(12.dp))
            Text(
                "确认后这笔会从基础生存池扣，并被记为一次「破防」，月底汇总里能看到。",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Muted
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostButton("算了，不买", { confirm = null }, modifier = Modifier.weight(1f))
                PrimaryButton("我确认", {
                    val cents = Money.parseYuan(amount) ?: 0L
                    val err = submit(cents, true)
                    confirm = null
                    if (err != null) error = err else onDismiss()
                }, modifier = Modifier.weight(1f))
            }
        }
    }

    // 弹性池不足（但基础池还够）：提醒会记为破防
    if (needFallbackConfirm && confirm == null) {
        DialogShell("弹性池不够了", { needFallbackConfirm = false }) {
            val snap = state.snapshot
            val cents = Money.parseYuan(amount) ?: 0L
            Text(
                "弹性池只剩 ${Money.formatYuan(snap?.flex?.remaining?.coerceAtLeast(0L) ?: 0L)}，" +
                    "不够 ${Money.formatYuan(cents)}。",
                style = MaterialTheme.typography.bodyLarge
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "继续的话会从基础生存池扣 ${Money.formatYuan(cents - (snap?.flex?.remaining?.coerceAtLeast(0L) ?: 0L))}，" +
                    "并记为一次破防。弹性池是独立开关，花光后不该挪吃饭的钱。",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Muted
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostButton("算了", { needFallbackConfirm = false }, modifier = Modifier.weight(1f))
                PrimaryButton("继续，从基础池扣", {
                    val err = submit(cents, true)
                    needFallbackConfirm = false
                    if (err != null) error = err else onDismiss()
                }, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** 分类选择网格。 */
@Composable
fun CategoryGrid(
    categories: List<Category>,
    selectedId: String,
    onPick: (Category) -> Unit
) {
    val rows = categories.chunked(3)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { c ->
                    val selected = c.id == selectedId
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .background(
                                if (selected) Palette.Ink else Palette.Card,
                                RoundedCornerShape(2.dp)
                            )
                            .border(1.dp, Palette.Ink, RoundedCornerShape(2.dp))
                            .clickable { onPick(c) }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            c.name,
                            color = if (selected) Palette.Paper else Palette.Ink,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** 单选片。 */
@Composable
fun ChoiceChip(label: String, selected: Boolean, color: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .background(if (selected) color else Palette.Card, RoundedCornerShape(2.dp))
            .border(1.dp, color, RoundedCornerShape(2.dp))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(
            label,
            color = if (selected) Palette.Paper else color,
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

/** 新建账期：到账即分流。 */
@Composable
fun NewPeriodDialog(state: AppState, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var start by remember { mutableStateOf(Dates.today()) }
    var end by remember { mutableStateOf(Dates.plusDays(Dates.today(), 29)) }
    var income by remember { mutableStateOf("") }
    var fixed by remember { mutableStateOf("") }
    var base by remember { mutableStateOf("") }
    var flex by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }

    val incomeCents = Money.parseYuan(income) ?: 0L
    val fixedCents = Money.parseYuan(fixed) ?: 0L
    val baseCents = Money.parseYuan(base) ?: 0L
    val flexCents = Money.parseYuan(flex) ?: 0L
    val left = incomeCents - fixedCents - baseCents - flexCents
    val totalDays = runCatching { Dates.daysInclusive(start, end) }.getOrDefault(0)
    val daily = if (totalDays > 0) Budget.baseDaily(baseCents, totalDays) else 0L

    DialogShell("建立账期 · 到账分流", onDismiss) {
        Column(
            modifier = Modifier
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                "生活费到账立刻分三块。固定必扣先预留、不参与日均；" +
                    "只有基础生存池用来算每日安全基准；弹性快乐池是独立开关。",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Muted
            )
            OutlinedTextField(
                value = name, onValueChange = { name = it },
                label = { Text("账期名（可空）") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = start, onValueChange = { start = it },
                    label = { Text("起始日") }, singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = end, onValueChange = { end = it },
                    label = { Text("结束日") }, singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }
            OutlinedTextField(
                value = income, onValueChange = { income = it; error = "" },
                label = { Text("到账总额（元）") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = fixed, onValueChange = { fixed = it; error = "" },
                label = { Text("① 固定必扣池（元）") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Text("确定要花的钱：房租、话费、还款。到账先扣出去，不进日均。",
                style = LabelStyle, color = Palette.Fixed)
            OutlinedTextField(
                value = base, onValueChange = { base = it; error = "" },
                label = { Text("② 基础生存池（元）") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Text("吃饭、通勤。只有这一块算日均，是红线。",
                style = LabelStyle, color = Palette.Base)
            OutlinedTextField(
                value = flex, onValueChange = { flex = it; error = "" },
                label = { Text("③ 弹性快乐池（元）") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Text("网购、聚餐、加餐。独立总额、不摊进日均，花光即停。",
                style = LabelStyle, color = Palette.Flex)

            // 实时预览：拆分结果一眼可见
            BrutalCard(borderColor = if (left < 0) Palette.Red else Palette.Line) {
                Row {
                    Metric("未分配", Money.formatYuan(left), emphasize = if (left < 0) Palette.Red else Palette.Ink)
                    Spacer(Modifier.width(16.dp))
                    Metric("每日基准", Money.formatYuan(daily), hint = "$totalDays 天")
                }
            }

            if (error.isNotBlank()) {
                Text(error, style = MaterialTheme.typography.bodyMedium, color = Palette.Red)
            }

            PrimaryButton(
                "建立账期",
                onClick = {
                    val err = state.createPeriod(
                        name = name, startDate = start, endDate = end,
                        incomeCents = incomeCents, fixedCents = fixedCents,
                        baseCents = baseCents, flexCents = flexCents
                    )
                    if (err != null) error = err else onDismiss()
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** 意向缓冲：先标记、延后扣款。 */
@Composable
fun AddIntentDialog(state: AppState, onDismiss: () -> Unit) {
    var title by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var categoryId by remember { mutableStateOf(state.categories.firstOrNull()?.id ?: "c_shop") }
    var error by remember { mutableStateOf("") }

    DialogShell("加一个意向", onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "想买的东西先记在这里，延后到下一个账期扣款，不占本期的基础生活费。",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Muted
            )
            OutlinedTextField(
                value = title, onValueChange = { title = it; error = "" },
                label = { Text("想买什么") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = amount, onValueChange = { amount = it; error = "" },
                label = { Text("金额（元）") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Text("分类", style = LabelStyle, color = Palette.Muted)
            CategoryGrid(state.categories, categoryId) { categoryId = it.id }
            if (error.isNotBlank()) {
                Text(error, style = MaterialTheme.typography.bodyMedium, color = Palette.Red)
            }
            PrimaryButton(
                "标记意向",
                onClick = {
                    val cents = Money.parseYuan(amount)
                    if (cents == null || cents <= 0L) {
                        error = "金额格式不对，最多两位小数"
                        return@PrimaryButton
                    }
                    val err = state.addIntent(title, cents, categoryId)
                    if (err != null) error = err else onDismiss()
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** 通用二次确认。 */
@Composable
fun ConfirmDialog(
    title: String,
    body: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    DialogShell(title, onDismiss) {
        Text(body, style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostButton("取消", onDismiss, modifier = Modifier.weight(1f))
            PrimaryButton(confirmLabel, {
                onConfirm()
                onDismiss()
            }, modifier = Modifier.weight(1f))
        }
    }
}

/** 更新提示弹窗。 */
@Composable
fun UpdatePromptDialog(
    tag: String,
    notes: String,
    onDownload: () -> Unit,
    onDismiss: () -> Unit
) {
    DialogShell("发现新版本 $tag", onDismiss) {
        Column(
            modifier = Modifier
                .heightIn(max = 320.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text(
                notes.ifBlank { "（这一版没有写更新说明）" },
                style = MaterialTheme.typography.bodyMedium
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostButton("以后再说", onDismiss, modifier = Modifier.weight(1f))
            PrimaryButton("下载更新", {
                onDownload()
                onDismiss()
            }, modifier = Modifier.weight(1f))
        }
    }
}

/** 账期选择器里用到的辅助：把 today 夹到账期内。 */
fun clampDate(date: String, period: Period): String =
    date.coerceIn(period.startDate, period.endDate)
