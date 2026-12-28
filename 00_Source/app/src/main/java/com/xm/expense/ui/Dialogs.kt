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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.xm.expense.data.BillImporter
import com.xm.expense.domain.Bill
import com.xm.expense.domain.BillType
import com.xm.expense.domain.Category
import com.xm.expense.domain.Dates
import com.xm.expense.domain.ExcludeReasons
import com.xm.expense.domain.DefaultCategories
import com.xm.expense.domain.FloorBudget
import com.xm.expense.domain.Money
import com.xm.expense.domain.NeedType
import com.xm.expense.domain.Period
import com.xm.expense.domain.PeriodNaming
import com.xm.expense.domain.Reports
import com.xm.expense.domain.Tags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 弹窗外壳：统一粗边框 + 纸底。 */
@Composable
fun DialogShell(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Palette.Card, Radius.cardShape)
                .border(1.dp, Palette.Line, Radius.cardShape)
                .padding(20.dp)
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
    val captureId: String = "",
    /** 捕获方向是收入/退款时，弹窗直接预选「收入」 */
    val type: BillType = BillType.EXPENSE,
    /** 捕获来源（微信支付…）在确认前先当默认标签，入账后还能改 */
    val tags: String = ""
)

/**
 * 记一笔 / 改一笔 / 确认一笔捕获——同一个弹窗。
 *
 * 三种入口共用一套字段，是因为它们要填的东西完全一样：
 * 金额、分类、刚需弹性、日期、备注、标签。分成三个弹窗只会让三处的校验
 * 慢慢长歪（比如改一笔忘了重算破防）。
 *
 * @param draft 捕获预填（金额、商户、日期已就位）
 * @param editing 非空 = 修改已有账单，提交走 [AppState.updateBill]
 */
@Composable
fun AddBillDialog(
    state: AppState,
    onDismiss: () -> Unit,
    draft: BillDraft? = null,
    editing: Bill? = null,
    onSaved: (String) -> Unit = {},
    onCreatePeriod: (() -> Unit)? = null
) {
    val period = state.period
    if (period == null) {
        DialogShell(title = "先建一个账期", onDismiss = onDismiss) {
            Text(
                "账期是账单、预算和统计的容器。建好账期后再记这笔，日期和余额才有归属。",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Muted
            )
            Spacer(Modifier.height(14.dp))
            PrimaryButton(
                "去建账期",
                onClick = {
                    onDismiss()
                    onCreatePeriod?.invoke()
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
        return
    }
    // 改老账单时，日期范围要按它自己所属的账期算，而不是当前账期——
    // 跨账期的历史账单（比如导进去的上月账单）否则一定改不动。
    val scope: Period = remember(editing?.id) {
        editing?.let { b -> state.periods.firstOrNull { it.id == b.periodId } } ?: period
    }
    var type by remember { mutableStateOf(editing?.type ?: draft?.type ?: BillType.EXPENSE) }
    val isIncome = type == BillType.INCOME
    val isRefund = type == BillType.REFUND

    var amount by remember {
        mutableStateOf(
            editing?.let { Money.toPlain(it.amountCents) } ?: draft?.amountYuan ?: ""
        )
    }
    var categoryId by remember {
        mutableStateOf(
            editing?.categoryId ?: when {
                // 捕获来的消费不知道是什么，默认落到「其他」而不是「三餐」：
                // 默认三餐会让它悄悄从基础生存池扣。
                draft?.type == BillType.INCOME -> state.incomeCategories.firstOrNull()?.id ?: "i_other"
                draft != null -> "c_other"
                else -> state.expenseCategories.firstOrNull()?.id ?: "c_meal"
            }
        )
    }
    var needType by remember {
        mutableStateOf(
            editing?.needType ?: if (draft != null) NeedType.FLEX else NeedType.NEED
        )
    }
    // ---- 记账口径（v0.10）----
    /** 不计入本账期：不扣余额、不进统计，但流水留着。 */
    var excluded by remember { mutableStateOf(editing?.excludedFromPeriod ?: false) }
    var excludeReason by remember { mutableStateOf(editing?.excludeReason ?: "") }
    /** 付款账户：选到负债账户（花呗）就是挂账，占余额但现金没出去。 */
    var accountId by remember { mutableStateOf(editing?.accountId ?: "") }
    /** 退款指向的原消费账单 id；仅作溯源展示，退款一律冲减余额。 */
    var refundOf by remember { mutableStateOf(editing?.refundOfBillId ?: "") }
    var date by remember {
        mutableStateOf(
            (editing?.date?.takeIf { it.isNotBlank() }
                ?: draft?.date?.takeIf { it.isNotBlank() }
                ?: state.today)
                .let { if (isIncome) it else it.coerceIn(scope.startDate, scope.endDate) }
        )
    }
    var note by remember { mutableStateOf(editing?.note ?: draft?.note ?: "") }
    var tags by remember { mutableStateOf(editing?.tags ?: draft?.tags.orEmpty()) }
    var error by remember { mutableStateOf("") }
    /** 底线风险确认：非 null = 需要用户确认后才能提交。 */
    var floorRisk by remember { mutableStateOf<FloorBudget.Risk?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    val categoryList = if (isIncome) state.incomeCategories else state.expenseCategories
    val commonTags = remember(state.allBills.size, tags) { state.allTags() }

    fun pickCategory(c: Category) {
        categoryId = c.id
        // 分类只给默认值，用户可以逐笔改
        needType = c.defaultNeed
    }

    /** 按 id 预选（学习规则命中时用）。分类不存在就忽略，绝不因预选报错。 */
    fun pickCategoryById(id: String) {
        val c = DefaultCategories.ALL.firstOrNull { it.id == id } ?: return
        pickCategory(c)
    }

    /** 切方向：收入/支出/退款三套表单，分类集合不一样。 */
    fun switchType(next: BillType) {
        type = next
        categoryId = when (next) {
            BillType.INCOME -> state.incomeCategories.firstOrNull()?.id ?: "i_other"
            else -> state.expenseCategories.firstOrNull()?.id ?: "c_meal"
        }
        if (next == BillType.REFUND) {
            needType = NeedType.FLEX
        }
        error = ""
        floorRisk = null
    }

    /** 提交：改账单 / 捕获确认 / 手动记账，三条路各自走对口的入口。 */
    fun submit(cents: Long): String? {
        if (editing != null) {
            return state.updateBill(
                id = editing.id,
                amountCents = cents,
                categoryId = categoryId,
                needType = needType,
                date = date,
                note = note,
                tags = tags,
                excludedFromPeriod = excluded,
                excludeReason = excludeReason,
                accountId = if (isRefund || isIncome) "" else accountId,
                type = type,
                refundOfBillId = if (isRefund) refundOf else ""
            )
        }
        val captureId = draft?.captureId.orEmpty()
        return if (captureId.isBlank()) {
            state.addBill(
                amountCents = cents,
                categoryId = categoryId,
                needType = needType,
                date = date,
                note = note,
                type = type,
                tags = tags,
                excludedFromPeriod = excluded,
                excludeReason = excludeReason,
                accountId = if (isRefund || isIncome) "" else accountId,
                refundOfBillId = if (isRefund) refundOf else ""
            )
        } else {
            state.acceptCapture(
                captureId = captureId,
                amountCents = cents,
                categoryId = categoryId,
                needType = needType,
                date = date,
                note = note,
                type = type,
                tags = tags,
                excludedFromPeriod = excluded,
                excludeReason = excludeReason,
                accountId = if (isRefund || isIncome) "" else accountId,
                refundOfBillId = if (isRefund) refundOf else ""
            )
        }
    }

    fun savedMessage(): String = when {
        editing != null -> "已保存改动"
        !draft?.captureId.isNullOrBlank() -> "已确认入账"
        type == BillType.INCOME -> "已记收入"
        type == BillType.REFUND -> "已记退款"
        else -> "已记支出"
    }

    fun submitAndClose(cents: Long) {
        val err = submit(cents)
        if (err != null) {
            error = err
            return
        }
        if (state.notifyTransaction) onSaved(savedMessage())
        onDismiss()
    }

    val title = when {
        editing != null -> "改这笔"
        draft != null -> "确认这笔捕获"
        else -> "记一笔"
    }
    DialogShell(title, onDismiss) {
        Column(
            modifier = Modifier
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 支出 / 收入 / 退款
            // 退款单独一格而不是塞进收入：它要退回原来的池，进收入就变成「凭空多一笔进账」。
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceChip("支出", type == BillType.EXPENSE, Palette.Ink) {
                    switchType(BillType.EXPENSE)
                }
                ChoiceChip("收入", isIncome, Palette.Income) { switchType(BillType.INCOME) }
                ChoiceChip("退款", isRefund, Palette.Pleasure) { switchType(BillType.REFUND) }
            }

            OutlinedTextField(
                value = amount,
                onValueChange = { amount = it; error = "" },
                label = { Text("金额（元）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Text("分类", style = LabelStyle, color = Palette.Muted)
            CategoryGrid(categoryList, categoryId, ::pickCategory)

            if (isRefund) {
                // ---------- 退款：冲减余额，原单仅作溯源 ----------
                Text("退的是哪一笔", style = LabelStyle, color = Palette.Muted)
                Text(
                    "退款一律冲减余额（钱退回来了，余额就回去）。" +
                        "挂原单只是为了日后翻账时知道这笔退的是哪次消费。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted
                )
                ChoiceChip("找不到原单", refundOf.isBlank(), Palette.Pleasure) {
                    refundOf = ""
                }
                val candidates = state.allBills
                    .filter { it.type == BillType.EXPENSE && !it.imported }
                    .sortedByDescending { it.date }
                    .take(12)
                if (candidates.isEmpty()) {
                    Text("还没有可关联的支出账单。", style = LabelStyle, color = Palette.Muted)
                }
                for (b in candidates) {
                    val catName = state.categories.firstOrNull { it.id == b.categoryId }?.name
                        ?: "未分类"
                    ChoiceChip(
                        "${b.date} · $catName · ${Money.formatYuan(b.amountCents)}",
                        refundOf == b.id,
                        Palette.Pleasure
                    ) { refundOf = b.id }
                }
            } else if (!isIncome) {
                // ---------- 底线现状 ----------
                state.snapshot?.let { snap ->
                    Text(
                        "余额 ${Money.formatYuan(snap.balanceCents)} · 安全底线 " +
                            Money.formatYuan(snap.safeFloorCents) + " · 可自由支配 " +
                            Money.formatYuan(snap.freeCents),
                        style = LabelStyle,
                        color = if (snap.freeCents < 0) Palette.Red else Palette.Muted
                    )
                    if (FloorBudget.isMeal(categoryId)) {
                        Text(
                            "吃饭支出不受底线限制，可以消耗底线内的资金。",
                            style = LabelStyle,
                            color = Palette.Base
                        )
                    }
                }

                // ---------- 付款方式：花呗挂账 ----------
                Text("付款方式", style = LabelStyle, color = Palette.Muted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ChoiceChip("现金 / 银行卡", accountId.isBlank(), Palette.Ink) {
                        accountId = ""
                    }
                    for (a in state.liabilityAccounts) {
                        ChoiceChip(a.name, accountId == a.id, Palette.Orange) {
                            accountId = a.id
                        }
                    }
                }
                if (accountId.isNotBlank()) {
                    Text(
                        "挂账：这笔照样占预算额度，但现金其实还没出去。" +
                            "还款那天再记一次「还款」，不会再算一遍支出。",
                        style = LabelStyle,
                        color = Palette.Orange
                    )
                }
            } else {
                Text(
                    "其他收入（兼职、奖学金、礼金等）会直接加到余额；" +
                        "生活费已包含在账期的「到账」里，记了不会重复加。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Income
                )
            }

            // ---------- 不计入本账期 ----------
            if (!isIncome) {
                FieldSwitch("不计入本账期", excluded) { excluded = it; error = "" }
                if (excluded) {
                    Text(
                        "流水照样留在账本里，但不扣余额、不进本账期统计。" +
                            "报销、垫付、别人代付都该勾这个。",
                        style = LabelStyle,
                        color = Palette.Muted
                    )
                    ReasonChips(ExcludeReasons.ALL, excludeReason) { excludeReason = it }
                }
            }

            OutlinedTextField(
                value = date,
                onValueChange = { date = it; error = "" },
                label = {
                    Text(
                        if (isIncome) "日期（yyyy-MM-dd）"
                        else "日期（${scope.startDate} ~ ${scope.endDate}）"
                    )
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = note,
                onValueChange = { note = it; error = "" },
                label = { Text("备注（可选）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            // 学习预选：备注里认出教过的商户/关键词，自动预选分类。
            // 只是预选——用户随时可以改，改了也会被记住（v0.9 学习闭环）。
            if (!isIncome && editing == null && note.isNotBlank()) {
                state.suggestCategory(note)?.let { suggested ->
                    if (suggested != categoryId) {
                        Text(
                            "根据备注猜这是「${DefaultCategories.name(suggested)}」，点分类芯片可改",
                            style = LabelStyle,
                            color = Palette.Muted
                        )
                        LaunchedEffect(suggested) { pickCategoryById(suggested) }
                    }
                }
            }

            // ---------- 标签 ----------
            // 用逗号/空格/顿号都能分隔，落库前统一归一化（见 Tags）。
            OutlinedTextField(
                value = tags,
                onValueChange = {
                    tags = it
                    error = ""
                },
                label = { Text("标签（可选，空格或逗号分隔）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            val picked = Tags.list(tags)
            if (commonTags.isNotEmpty()) {
                Text("常用标签", style = LabelStyle, color = Palette.Muted)
                commonTags.chunked(4).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { t ->
                            ChoiceChip("#$t", picked.contains(t), Palette.Base) {
                                tags = Tags.toggle(tags, t)
                            }
                        }
                        repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            Text(
                if (picked.isEmpty()) "标签是给你自己看的「另一条线索」：请客、可报销、囤货……搜的时候能对上。"
                else "已选 ${picked.size} 个 · ${Tags.display(tags)}",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Muted
            )

            if (editing?.imported == true) {
                Text(
                    "这笔是导入的历史账单，不参与本账期预算；改动只影响流水与报表。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted
                )
            }

            if (error.isNotBlank()) {
                Text(error, style = MaterialTheme.typography.bodyMedium, color = Palette.Red)
            }

            PrimaryButton(
                when {
                    editing != null -> "保存改动"
                    isIncome -> "记下这笔收入"
                    else -> "记下"
                },
                onClick = {
                    val cents = Money.parseYuan(amount)
                    if (cents == null || cents <= 0L) {
                        error = "金额格式不对，最多两位小数"
                        return@PrimaryButton
                    }
                    // 先看会不会触线（收入与吃饭消费不会触发）。
                    // 弹风险确认，由人决定记不记；确认后照记。
                    val risk = state.previewBill(cents, categoryId, type)
                    if (risk != null && floorRisk == null) {
                        floorRisk = risk
                        return@PrimaryButton
                    }
                    submitAndClose(cents)
                },
                modifier = Modifier.fillMaxWidth()
            )

            if (editing != null) {
                Spacer(Modifier.height(2.dp))
                GhostButton(
                    "删掉这笔",
                    onClick = { confirmDelete = true },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "删掉后流水、报表、日历经度和预算都会一起回退，无法撤销。",
                    style = LabelStyle,
                    color = Palette.Muted
                )
            }
        }
    }

    // 删除是破坏性操作，必须二次确认——编辑弹窗里误触「删掉」的概率比列表里高
    if (confirmDelete && editing != null) {
        ConfirmDialog(
            title = "删掉这笔账单？",
            body = "${state.categoryName(editing.categoryId)} ${Money.formatYuan(editing.amountCents)}，" +
                "删掉后无法恢复。",
            confirmLabel = "确认删除",
            onConfirm = {
                state.deleteBill(editing.id)
                confirmDelete = false
                onDismiss()
            },
            onDismiss = { confirmDelete = false }
        )
    }
    // 底线风险确认：非吃饭消费会把余额压到安全底线以下时，由人决定记不记
    floorRisk?.let { risk ->
        DialogShell("这笔会动到吃饭的钱", { floorRisk = null }) {
            val floor = Money.formatYuan(risk.safeFloorCents)
            val after = Money.formatYuan(risk.balanceAfterCents)
            Text(
                if (risk.alreadyBelow) {
                    "余额已经在安全底线（$floor）以下了，这笔非吃饭消费会继续加深缺口。"
                } else {
                    "记下这笔后余额只剩 $after，会低于安全底线 $floor。"
                },
                style = MaterialTheme.typography.bodyLarge
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "缺口 ${Money.formatYuan(risk.shortfallCents)}。底线是留给你接下来吃饭的钱：" +
                    "确认后这笔照记，缺口由你认账；取消则不入账。",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Muted
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostButton("算了，不买", { floorRisk = null }, modifier = Modifier.weight(1f))
                PrimaryButton("确认，照记", {
                    val cents = Money.parseYuan(amount) ?: 0L
                    floorRisk = null
                    submitAndClose(cents)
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
                            .border(1.dp, Palette.Line, Radius.chipShape)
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
fun ChoiceChip(
    label: String,
    selected: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    // 选中不是瞬间换色：150ms 过渡让眼睛能跟上「我刚点的是这个」，
    // 快速切换档位时也不会闪成一片
    val bg by animateColorAsState(
        targetValue = if (selected) color else Palette.Card,
        animationSpec = tween(150),
        label = "chipBg"
    )
    val scale by animateFloatAsState(
        targetValue = if (selected) 1f else 0.98f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "chipScale"
    )
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .background(bg, Radius.chipShape)
            .border(if (selected) 0.dp else 1.dp, color.copy(alpha = if (selected) 1f else 0.45f), Radius.chipShape)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        Text(
            label,
            color = if (selected) Palette.Card else Palette.Ink,
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

/** 必扣池里的一条草稿：名称 + 金额文本。 */
private data class FixedDraft(val name: String, val amount: String)

/**
 * 新建账期（v0.10）：只填到账总额、起止日期、每日吃饭保底。
 *
 * 预算模型只有两个数：余额（= 到账总额）与吃饭安全底线（= 剩余天数 × 保底）。
 * 不再拆池，所以这里只有三个输入框。
 */
@Composable
fun NewPeriodDialog(state: AppState, onDismiss: () -> Unit) {
    // 上期：按结束日取最近一个账期。首次使用没有上期，全部走默认值，不报错。
    val source: Period? = remember { state.latestPeriod() }

    // 起止日默认接着上期：上期结束的次日开始，默认 30 天。
    val initialStart = remember(source) {
        source?.let { Dates.plusDays(it.endDate, 1) } ?: Dates.today()
    }
    val initialEnd = remember(source) { Dates.plusDays(initialStart, 29) }

    var name by remember { mutableStateOf("") }
    var start by remember { mutableStateOf(initialStart) }
    var end by remember { mutableStateOf(initialEnd) }
    var income by remember {
        mutableStateOf(source?.takeIf { it.incomeCents > 0L }?.let { Money.toPlain(it.incomeCents) } ?: "")
    }
    var mealFloor by remember {
        mutableStateOf(Money.toPlain(source?.floorDailyCents ?: 2500L))
    }
    var noteTemplate by remember { mutableStateOf(source?.noteTemplate ?: "") }
    /** 是否还挂着「沿用上期」；点清空重填后置空，不再写继承来源。 */
    var inheritFromId by remember { mutableStateOf(source?.id ?: "") }
    var error by remember { mutableStateOf("") }

    val totalDays = Dates.daysInclusiveOrNull(start, end)?.takeIf { it > 0 } ?: 0
    val incomeCents = Money.parseYuan(income) ?: 0L
    val floorCents = Money.parseYuan(mealFloor) ?: 0L
    // 整期底线参照：保底 × 总天数（实际的底线随剩余天数每天重算）
    val floorTotal = floorCents * totalDays

    DialogShell("建立账期", onDismiss) {
        Column(
            modifier = Modifier
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                "只填三样：到账总额、起止日期、每日吃饭保底。" +
                    "所有支出都从同一个余额扣；安全底线 = 剩余天数 × 保底，随日子自动重算。",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Muted
            )

            // 沿用上期：只搬「配置」，绝不搬上期的流水
            if (source == null) {
                Text("这是第一个账期，下面全部手填。", style = LabelStyle, color = Palette.Muted)
            } else if (inheritFromId == source.id) {
                BrutalCard(borderColor = Palette.Base) {
                    Text("沿用 ${source.name} 的配置", style = LabelStyle, color = Palette.Base)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "到账 ${Money.formatYuan(source.incomeCents)}、" +
                            "吃饭保底 ${Money.formatYuan(source.floorDailyCents)}/天。下面是预填值，每一项都能改。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Muted
                    )
                    Spacer(Modifier.height(8.dp))
                    GhostButton("全部清空重填", {
                        income = ""
                        mealFloor = Money.toPlain(2500L)
                        noteTemplate = ""
                        inheritFromId = ""
                        error = ""
                    }, modifier = Modifier.fillMaxWidth())
                }
            }

            OutlinedTextField(
                value = name, onValueChange = { name = it },
                label = { Text("账期名（可空，自动按月份命名）") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = start, onValueChange = { start = it; error = "" },
                    label = { Text("起始日 yyyy-MM-dd") }, singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = end, onValueChange = { end = it; error = "" },
                    label = { Text("结束日 yyyy-MM-dd") }, singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }
            Text(
                if (totalDays > 0) "这个账期共 $totalDays 天"
                else "日期格式应为 yyyy-MM-dd，例如 2026-12-06",
                style = LabelStyle,
                color = if (totalDays > 0) Palette.Muted else Palette.Red
            )

            OutlinedTextField(
                value = income, onValueChange = { income = it; error = "" },
                label = { Text("到账总额（元）") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            // ---------- 每日吃饭保底 ----------
            Text("每日吃饭保底", style = LabelStyle, color = Palette.Base)
            Text(
                "每天至少要留出多少吃饭钱。安全底线 = 剩余天数（含今天）× 本值，" +
                    "每过完一天自动降一档；当天吃多吃少不影响底线。",
                style = LabelStyle, color = Palette.Muted
            )
            OutlinedTextField(
                value = mealFloor, onValueChange = { mealFloor = it; error = "" },
                label = { Text("保底（元/天）") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            if (floorCents > 0L && totalDays > 0) {
                Text(
                    "整期参照：${Money.formatYuan(floorCents)}/天 × $totalDays 天 = ${Money.formatYuan(floorTotal)}。" +
                        "底线里的钱只有吃饭消费能花。",
                    style = LabelStyle,
                    color = Palette.Muted
                )
            }
            OutlinedTextField(
                value = noteTemplate, onValueChange = { noteTemplate = it },
                label = { Text("备注模板（可空，记账时预填）") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            // 实时预览：期初的两个数一眼可见
            BrutalCard {
                Row {
                    Metric("期初余额", Money.formatYuan(incomeCents))
                    Spacer(Modifier.width(16.dp))
                    Metric(
                        "期初安全底线",
                        Money.formatYuan(floorTotal),
                        emphasize = Palette.Base,
                        hint = if (totalDays > 0) "$totalDays 天" else ""
                    )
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
                        incomeCents = incomeCents,
                        mealFloorDailyCents = if (floorCents > 0L) floorCents else 2500L,
                        noteTemplate = noteTemplate.trim(),
                        inheritFromId = inheritFromId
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
                "想买的东西先记在这里，延后到下一个账期扣款，不占本期余额。",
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

/**
 * 导入账单：解析 → 预览 → 确认。
 *
 * 密码框默认折叠：只有解析时抛出「压缩包有密码」才展开，
 * 免得用户每次导入都要面对一个用不上的输入框。
 */
@Composable
fun ImportDialog(
    state: AppState,
    fileName: String,
    bytes: ByteArray,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit
) {
    var password by remember { mutableStateOf("") }
    var needPassword by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<BillImporter.Result?>(null) }
    var error by remember { mutableStateOf("") }
    var parsing by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var countInBudget by remember { mutableStateOf(false) }
    /** 0 元流水：默认丢（保持旧行为），想拿它对账的人可以打开。 */
    var keepZero by remember { mutableStateOf(state.keepZeroImports) }
    // 预览里的可编辑副本：逐笔改分类只改这里，重新解析（改 0 元开关）时整个重置
    var editRows by remember(result) { mutableStateOf(result?.rows ?: emptyList()) }
    var editingIndex by remember { mutableStateOf<Int?>(null) }
    val importScope = rememberCoroutineScope()

    fun run() {
        if (parsing || importing) return
        parsing = true
        error = ""
        importScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching { state.parseImport(fileName, bytes, password, keepZero) }
            }
            parsing = false
            outcome.onSuccess {
                result = it
                needPassword = false
            }.onFailure { e ->
                result = null
                error = when (e) {
                    is BillImporter.ImportException -> e.message ?: "解析失败"
                    else -> "解析失败：${e.message}"
                }
                if (error.contains("密码")) needPassword = true
            }
        }
    }

    LaunchedEffect(Unit) { run() }

    DialogShell("导入账单", onDismiss) {
        Column(
            modifier = Modifier
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(fileName, style = LabelStyle, color = Palette.Muted)

            if (parsing) {
                Text("正在解析账单，请稍候…", style = MaterialTheme.typography.bodyMedium, color = Palette.Base)
            }

            if (needPassword || password.isNotBlank()) {
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; error = "" },
                    label = { Text("压缩包密码") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "微信 / 支付宝导出的账单压缩包一般用身份证或手机号后 6 位。",
                    style = LabelStyle, color = Palette.Muted
                )
                PrimaryButton(
                    if (parsing) "解析中…" else "解密并解析",
                    { run() },
                    enabled = !parsing,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (error.isNotBlank()) {
                Text(error, style = MaterialTheme.typography.bodyMedium, color = Palette.Red)
            }

            // 0 元流水开关：放在结果之前，改一下立刻重新解析，马上能看到差多少笔
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .border(1.dp, Palette.Line, Radius.chipShape)
                        .background(
                            if (keepZero) Palette.Ink else Palette.Card,
                            RoundedCornerShape(2.dp)
                        )
                        .clickable(enabled = !parsing) {
                            keepZero = !keepZero
                            state.rememberKeepZeroImports(keepZero)
                            run()
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        if (keepZero) "☑" else "☐",
                        color = if (keepZero) Palette.Paper else Palette.Ink
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    "保留 0 元交易记录",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
            }
            Text(
                "0 元行大多是「笔笔攒」「0 元试用」「优惠券抵扣」这类噪音，默认跳过。" +
                    "要拿它们对账就打开——改了会立刻重新解析。",
                style = LabelStyle, color = Palette.Muted
            )

            result?.let { r ->
                BrutalCard(borderColor = Palette.Base) {
                    Text("识别为：${r.source}", style = LabelStyle, color = Palette.Muted)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "${editRows.size} 笔 · 支出 ${Money.formatYuan(editRows.filter { it.type == BillType.EXPENSE }.sumOf { it.amountCents })} · " +
                            "收入 ${Money.formatYuan(editRows.filter { it.type == BillType.INCOME }.sumOf { it.amountCents })}",
                        style = MoneySmall
                    )
                    if (r.skipped > 0) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "跳过 ${r.skipped} 行（金额为 0 或日期认不出）",
                            style = LabelStyle, color = Palette.Muted
                        )
                    }
                }

                Text("逐笔核对（点一笔可改分类）", style = LabelStyle, color = Palette.Muted)
                editRows.forEachIndexed { i, row ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { editingIndex = i }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                row.note.ifBlank { "（无备注）" },
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${row.date} · ${DefaultCategories.name(row.categoryId)}",
                                    style = LabelStyle, color = Palette.Muted
                                )
                                if (row.manuallySet) {
                                    Spacer(Modifier.width(4.dp))
                                    Tag("已改", Palette.Base)
                                } else if (row.confidence == BillImporter.Confidence.LOW) {
                                    Spacer(Modifier.width(4.dp))
                                    Tag("待核对", Palette.Orange)
                                }
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(Money.formatYuan(row.amountCents), style = MoneySmall)
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .border(1.dp, Palette.Line, Radius.chipShape)
                            .background(
                                if (countInBudget) Palette.Ink else Palette.Card,
                                RoundedCornerShape(2.dp)
                            )
                            .clickable { countInBudget = !countInBudget }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            if (countInBudget) "☑" else "☐",
                            color = if (countInBudget) Palette.Paper else Palette.Ink
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "让这些账单参与预算（会占用本期额度）",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                }
                Text(
                    "默认不参与：导入的是历史事实，不该把本期吃饭的钱瞬间吃掉。" +
                        "它们照样出现在流水、报表和日历里。",
                    style = LabelStyle, color = Palette.Muted
                )

                if (r.warnings.isNotEmpty()) {
                    r.warnings.forEach {
                        Text("· $it", style = LabelStyle, color = Palette.Orange)
                    }
                }

                PrimaryButton(
                    when {
                        importing -> "导入中…"
                        parsing -> "正在解析…"
                        else -> "导入 ${editRows.size} 笔"
                    },
                    onClick = {
                        if (importing || parsing) return@PrimaryButton
                        importing = true
                        error = ""
                        val rows = editRows
                        importScope.launch {
                            val err = withContext(Dispatchers.IO) {
                                val importError = state.importBills(rows, countInBudget)
                                if (importError == null) {
                                    // 用户在预览里亲手改过的分类，就是教过一次的映射：记下来
                                    rows.filter { it.manuallySet }.forEach {
                                        state.learnRule(it.note, it.categoryId)
                                    }
                                }
                                importError
                            }
                            importing = false
                            if (err != null) {
                                error = err
                            } else {
                                onDone("已导入 ${rows.size} 笔")
                            }
                        }
                    },
                    enabled = !importing && !parsing && editRows.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    // ---------- 分类选择器 ----------
    editingIndex?.let { idx ->
        val row = editRows.getOrNull(idx)
        if (row != null) {
            val choices = if (row.type == BillType.INCOME) {
                DefaultCategories.INCOME_SEED.map { it.id to it.name }
            } else {
                DefaultCategories.SEED.map { it.id to it.name }
            }
            DialogShell("改成哪个分类", onDismiss = { editingIndex = null }) {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    choices.forEach { (id, label) ->
                        Text(
                            label,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (id == row.categoryId) Palette.Base else Palette.Ink,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val cat = DefaultCategories.ALL.firstOrNull { it.id == id }
                                    if (cat != null) {
                                        editRows = editRows.toMutableList().apply {
                                            set(
                                                idx,
                                                row.copy(
                                                    categoryId = id,
                                                    needType = cat.defaultNeed,
                                                    confidence = BillImporter.Confidence.HIGH,
                                                    // 亲手改了分类就按新分类落库，
                                                    // 历史静态映射的池标记清空（v0.10 池已废弃）
                                                    pool = null,
                                                    manuallySet = true
                                                )
                                            )
                                        }
                                    }
                                    editingIndex = null
                                }
                                .padding(vertical = 8.dp)
                        )
                    }
                }
            }
        }
    }
}

/** 改当前账期的每日吃饭保底（安全底线的单价）。 */
@Composable
fun MealFloorDialog(state: AppState, onDismiss: () -> Unit) {
    val p = state.period ?: return
    val snap = state.snapshot
    val remaining = snap?.daysRemaining ?: 0
    // v0.29.5：单价有两种来源，必须把「现在用的是哪一种」摆在台面上。
    // 以前这里只显示手填值，而自动模式开着时真正生效的是「到账 ÷ 账期天数」，
    // 于是同一个窗口里 26 元和 57.57 元各说各话（用户截图里的 805.98 就是这么来的）。
    var autoMode by remember { mutableStateOf(state.floorAuto) }
    val autoRate = snap?.let {
        if (it.totalDays > 0) FloorBudget.autoFloorRate(it.period, it.totalDays) else it.mealFloorDailyCents
    } ?: 0L
    var floor by remember { mutableStateOf(Money.toPlain(if (state.floorAuto) autoRate else p.floorDailyCents)) }
    // 空 = 自动（等于剩余天数）。默认就把剩余天数填进去，用户想少几天直接改这个数。
    // v0.31：手填的天数每天自动减 1（见 Period.floorDaysSetOn），所以这里回显的是
    // **今天还剩几天**，不是当初填的那个数——不然改个单价一保存，倒数又被打回第一天。
    val manualDaysNow = if (snap?.floorDaysManual == true) snap.floorDays else 0
    var daysText by remember {
        mutableStateOf(if (snap?.floorDaysManual == true) snap.floorDays.toString() else "")
    }
    var error by remember { mutableStateOf("") }

    val floorCents = if (autoMode) autoRate else (Money.parseYuan(floor) ?: 0L)
    // 空串按「自动」算；填了但解析不出来则按 0 处理并在保存时报错
    val typedDays = daysText.trim().toIntOrNull()
    val planDays = if (daysText.isBlank()) remaining else (typedDays ?: 0)

    DialogShell("吃饭保底", onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // 单价来源先选，再谈数字——顺序反了就是「填了不算」
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceChip("按账期自动", autoMode, Palette.Accent) {
                    autoMode = true
                    floor = Money.toPlain(autoRate)
                    error = ""
                }
                ChoiceChip("手填单价", !autoMode, Palette.Accent) {
                    autoMode = false
                    floor = Money.toPlain(p.floorDailyCents)
                    error = ""
                }
            }
            if (autoMode) {
                Text(
                    "自动：到账 ${Money.formatYuan(p.incomeCents)} ÷ 账期 ${snap?.totalDays ?: 0} 天 = " +
                        "${Money.formatYuan(autoRate)}/天。想自己定就点「手填单价」。",
                    style = LabelStyle,
                    color = Palette.Muted
                )
            } else {
                OutlinedTextField(
                    value = floor,
                    onValueChange = { floor = it; error = "" },
                    label = { Text("保底（元/天）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = daysText,
                    onValueChange = { daysText = it.filter { ch -> ch.isDigit() }.take(4); error = "" },
                    label = { Text("本期还要吃几天") },
                    placeholder = { Text(if (remaining > 0) "默认 $remaining 天" else "默认") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                GhostButton("默认", {
                    daysText = ""
                    error = ""
                })
            }
            if (remaining > 0) {
                // 常见档位点一下就好，不用在手机键盘上敲「10」再删错。
                // 分两行摆（每行最多 3 个）：一行塞 5 个 chip 会溢出到边框外，
                // 最后一个 chip 被压成一条竖线。
                val quick = listOf(3, 5, 10, 15).filter { it < remaining }
                if (quick.isNotEmpty()) {
                    val all = listOf<Pair<String, Int?>>("默认 $remaining 天" to null) +
                        quick.map { "$it 天" to it }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        all.chunked(3).forEach { rowChips ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                rowChips.forEach { (label, d) ->
                                    val selected = if (d == null) daysText.isBlank()
                                    else daysText.isNotBlank() && typedDays == d
                                    ChoiceChip(label, selected, Palette.Accent) {
                                        daysText = d?.toString() ?: ""
                                        error = ""
                                    }
                                }
                            }
                        }
                    }
                }
                Text(
                    "本账期还剩 $remaining 天（含今天）",
                    style = LabelStyle, color = Palette.Muted
                )
            }
            if (manualDaysNow > 0) {
                Text(
                    "手填的天数每天自动减 1：今天还剩 $manualDaysNow 天，" +
                        "明天 ${manualDaysNow - 1} 天。",
                    style = LabelStyle, color = Palette.Muted
                )
            } else if (snap?.floorDaysManual == true) {
                Text(
                    "手填的天数已经倒数到 0 天：底线按 0 算，不再预留饭钱。" +
                        "重新填天数就从今天重新开始倒数。",
                    style = LabelStyle, color = Palette.Muted
                )
            }
            if (floorCents > 0L && planDays > 0) {
                Text(
                    "当前底线：${Money.formatYuan(floorCents)}/天 × $planDays 天 = " +
                        Money.formatYuan(floorCents * planDays),
                    style = MoneySmall,
                    color = Palette.Base
                )
            }
            if (error.isNotBlank()) {
                Text(error, style = MaterialTheme.typography.bodyMedium, color = Palette.Red)
            }
            PrimaryButton(
                "保存",
                onClick = {
                    val f = if (autoMode) autoRate else Money.parseYuan(floor)
                    if (f == null || f <= 0L) {
                        error = "保底要填一个大于 0 的数"
                        return@PrimaryButton
                    }
                    val d = when {
                        daysText.isBlank() -> 0
                        typedDays == null -> {
                            error = "天数要填整数，或者清空＝用剩余天数"
                            return@PrimaryButton
                        }
                        // v0.31：0 在存储里是「自动（= 剩余天数）」的意思，不能拿 0 当「吃 0 天」。
                        // 要 0 天就让倒数自然走完（填 1，第二天就是 0）。
                        typedDays == 0 -> {
                            error = "手填天数至少要 1 天；清空天数框＝按剩余天数算"
                            return@PrimaryButton
                        }
                        else -> typedDays
                    }
                    val err = state.updateMealPlan(f, d, autoMode)
                    if (err != null) error = err else onDismiss()
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** 通用二次确认。 */
@Composable
fun ConfirmDialog(    title: String,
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
            // 发布说明是 Markdown（GitHub Release 正文），必须走排版器。
            // 直接丢进 Text 的话，用户会看到「## / ** / - 」这些源码符号——
            // v0.16.6 及以前就是这样，被用户点了出来。
            MarkdownText(notes.ifBlank { "（这一版没有写更新说明）" })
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

// ======================= 年月 / 年 选择器 =======================

/**
 * 年月选择：左右切年 + 12 宫格选月。
 *
 * 没有做成滚轮：滚轮在小屏上要滑很久才能跨年，而生活费按月到账，
 * 「翻到上个月看看」是高频动作，12 宫格一次点击到位。
 */
@Composable
fun YearMonthPickerDialog(ym: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var year by remember { mutableStateOf(ym.take(4).toInt()) }
    val currentMonth = ym.takeLast(2).toInt()

    DialogShell("选择年月", onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GhostButton("‹", { year -= 1 }, modifier = Modifier.width(52.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    "$year 年",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                Spacer(Modifier.width(10.dp))
                GhostButton("›", { year += 1 }, modifier = Modifier.width(52.dp))
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                (1..12).chunked(4).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { m ->
                            val selected = year == ym.take(4).toInt() && m == currentMonth
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .background(
                                        if (selected) Palette.Ink else Palette.Card,
                                        RoundedCornerShape(2.dp)
                                    )
                                    .border(1.dp, Palette.Line, Radius.chipShape)
                                    .clickable { onPick("%04d-%02d".format(year, m)) }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "$m 月",
                                    color = if (selected) Palette.Paper else Palette.Ink,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                    }
                }
            }

            GhostButton("回到本账期", {
                onPick(Dates.currentYearMonth())
            }, modifier = Modifier.fillMaxWidth())
        }
    }
}

/** 年选择（报表的「年」视图用）。 */
@Composable
fun YearPickerDialog(year: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val base = year.toInt()
    val years = (base - 4..base + 2).toList()

    DialogShell("选择年份", onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            years.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { y ->
                        val selected = y.toString() == year
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .background(
                                    if (selected) Palette.Ink else Palette.Card,
                                    RoundedCornerShape(2.dp)
                                )
                                .border(1.dp, Palette.Line, Radius.chipShape)
                                .clickable { onPick(y.toString()) }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "$y",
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
}

// ======================= 报表筛选 =======================

/**
 * 报表筛选面板。
 *
 * 筛选是**多选并集**：选了「刚需」和「弹性」就是全部支出，不会互相抵消成空集。
 * 空集合表示「不筛」，所以清除就是把三个集合都清空。
 */
@Composable
fun ReportFilterDialog(
    categories: List<Category>,
    filter: Reports.Filter,
    onDismiss: () -> Unit,
    onApply: (Reports.Filter) -> Unit
) {
    var types by remember { mutableStateOf(filter.types) }
    var needTypes by remember { mutableStateOf(filter.needTypes) }
    var categoryIds by remember { mutableStateOf(filter.categoryIds) }

    fun <T> toggle(set: Set<T>, value: T): Set<T> =
        if (set.contains(value)) set - value else set + value

    DialogShell("筛选", onDismiss) {
        Column(
            modifier = Modifier
                .heightIn(max = 480.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("收支方向", style = LabelStyle, color = Palette.Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceChip("支出", types.contains(BillType.EXPENSE), Palette.Ink) {
                    types = toggle(types, BillType.EXPENSE)
                }
                ChoiceChip("收入", types.contains(BillType.INCOME), Palette.Income) {
                    types = toggle(types, BillType.INCOME)
                }
            }

            Text("刚需 / 弹性", style = LabelStyle, color = Palette.Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceChip("刚需", needTypes.contains(NeedType.NEED), Palette.Base) {
                    needTypes = toggle(needTypes, NeedType.NEED)
                }
                ChoiceChip("弹性", needTypes.contains(NeedType.FLEX), Palette.Flex) {
                    needTypes = toggle(needTypes, NeedType.FLEX)
                }
            }

            Text("分类", style = LabelStyle, color = Palette.Muted)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                categories.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { c ->
                            val selected = categoryIds.contains(c.id)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .background(
                                        if (selected) Palette.Ink else Palette.Card,
                                        RoundedCornerShape(2.dp)
                                    )
                                    .border(1.dp, Palette.Line, Radius.chipShape)
                                    .clickable { categoryIds = toggle(categoryIds, c.id) }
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

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostButton("清除全部", {
                    types = emptySet()
                    needTypes = emptySet()
                    categoryIds = emptySet()
                }, modifier = Modifier.weight(1f))
                PrimaryButton("应用", {
                    onApply(Reports.Filter(types, needTypes, categoryIds))
                }, modifier = Modifier.weight(1f))
            }
        }
    }
}

// ======================= 日历「更多」菜单 =======================

@Composable
fun CalendarMoreDialog(
    onDismiss: () -> Unit,
    onJumpToday: () -> Unit,
    onJumpHome: () -> Unit
) {
    DialogShell("更多", onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostButton("回到今天", onJumpToday, modifier = Modifier.fillMaxWidth())
            GhostButton("回到首页", onJumpHome, modifier = Modifier.fillMaxWidth())
        }
    }
}

// ======================= 账期编辑（v0.10） =======================

/**
 * 编辑当期账期（v0.10）：账期名、起止日、到账总额、每日吃饭保底。
 *
 * 只改配置、不碰流水：保存后余额、安全底线、可自由支配立刻按新值重算，
 * 已入账账单金额与分类一律不回溯。起止日改小后落在外面的账单会标「错期」，
 * 在流水里看得到、改得回，绝不静默删。
 *
 * 每个变化的字段都写留痕（改前 → 改后 → 时间），弹窗底部可以直接翻记录。
 */
@Composable
fun EditPeriodDialog(state: AppState, onDismiss: () -> Unit) {
    val p = state.period
    if (p == null) {
        DialogShell("编辑账期", onDismiss) {
            Text("还没有账期。先建一个账期再谈编辑。", style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
        }
        return
    }

    var name by remember { mutableStateOf(p.name) }
    var nameTouched by remember { mutableStateOf(false) }
    var start by remember { mutableStateOf(p.startDate) }
    var end by remember { mutableStateOf(p.endDate) }
    var income by remember { mutableStateOf(Money.toPlain(p.incomeCents)) }
    var mealFloor by remember { mutableStateOf(Money.toPlain(p.floorDailyCents)) }
    var error by remember { mutableStateOf("") }
    var showLog by remember { mutableStateOf(false) }

    val incomeCents = Money.parseYuan(income) ?: 0L
    val floorCents = Money.parseYuan(mealFloor) ?: 0L
    // 自动命名只是新建时算一次；这里一旦用户动过名字就不再自动同步，
    // 名字永远是用户说了算。
    val autoName = remember(start, end) { PeriodNaming.suggest(start, end).ifBlank { "账期" } }

    DialogShell("编辑账期 · ${p.name}", onDismiss) {
        Column(
            modifier = Modifier
                .heightIn(max = 540.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                "只改预算配置，不改已记的流水。保存后余额、安全底线立刻按新值重算。",
                style = LabelStyle, color = Palette.Muted
            )

            OutlinedTextField(
                value = name,
                onValueChange = { name = it; nameTouched = true; error = "" },
                label = { Text("账期名") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            if (!nameTouched && name == p.name && autoName != p.name) {
                Text(
                    "按新日期范围自动命名是「$autoName」，点进名字栏改即可。",
                    style = LabelStyle, color = Palette.Muted
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = start, onValueChange = { start = it; error = "" },
                    label = { Text("起始日") }, singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = end, onValueChange = { end = it; error = "" },
                    label = { Text("结束日") }, singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }
            Text(
                "改小范围后落在外面的账单会标「错期」，不会被删，也不会被搬走。",
                style = LabelStyle, color = Palette.Muted
            )

            OutlinedTextField(
                value = income, onValueChange = { income = it; error = "" },
                label = { Text("到账总额（元）") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = mealFloor, onValueChange = { mealFloor = it; error = "" },
                label = { Text("每日吃饭保底（元/天）") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                "安全底线 = 还要吃几天 × ${if (floorCents > 0L) Money.formatYuan(floorCents) else "保底"}/天。" +
                    "天数默认是剩余天数，可在首页「剩 N 天」或「改保底」里手动改小。",
                style = LabelStyle, color = Palette.Muted
            )

            if (error.isNotBlank()) {
                Text(error, style = LabelStyle, color = Palette.Red)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostButton("取消", onDismiss, modifier = Modifier.weight(1f))
                PrimaryButton(
                    label = "保存并重算",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val err = state.updatePeriodConfig(
                            periodId = p.id,
                            name = name,
                            startDate = start.trim(),
                            endDate = end.trim(),
                            incomeCents = incomeCents,
                            floorDailyCents = floorCents,
                            nameEdited = nameTouched
                        )
                        if (err == null) onDismiss() else error = err
                    }
                )
            }

            // ---------- 修改留痕 ----------
            Text(
                "修改记录",
                style = LabelStyle, color = Palette.Muted,
                modifier = Modifier
                    .clickable { showLog = !showLog }
                    .padding(vertical = 4.dp)
            )
            if (showLog) {
                val log = state.periodConfigLog(p.id)
                if (log.isEmpty()) {
                    Text("这个账期还没改过配置。", style = LabelStyle, color = Palette.Muted)
                } else {
                    log.take(20).forEach { e ->
                        Text(
                            "${e.field}：${e.oldValue} → ${e.newValue}",
                            style = LabelStyle, color = Palette.Muted
                        )
                    }
                    if (log.size > 20) Text("……只显示最近 20 条", style = LabelStyle, color = Palette.Muted)
                }
            }
        }
    }
}
