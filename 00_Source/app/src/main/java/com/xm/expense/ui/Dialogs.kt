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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.xm.expense.domain.Alerts
import com.xm.expense.data.BillImporter
import com.xm.expense.domain.Bill
import com.xm.expense.domain.BillType
import com.xm.expense.domain.Budget
import com.xm.expense.domain.Category
import com.xm.expense.domain.Dates
import com.xm.expense.domain.ExcludeReasons
import com.xm.expense.domain.DefaultCategories
import com.xm.expense.domain.Money
import com.xm.expense.domain.Pool
import com.xm.expense.domain.NeedType
import com.xm.expense.domain.Period
import com.xm.expense.domain.PeriodNaming
import com.xm.expense.domain.Reports
import com.xm.expense.domain.Tags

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
    editing: Bill? = null
) {
    val period = state.period ?: return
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
    /**
     * 这笔钱从哪个池扣。
     *
     * ⚠️ 这是 v0.7 新加的第三个维度：以前只有「刚需 / 弹性」两种口径，
     * 而池是根据它推出来的（刚需→基础、弹性→弹性），于是**必扣池在记账界面根本选不到**。
     * 房租、话费、还款只能记成弹性，把快乐预算吃掉一半，
     * 用户看到的就是「弹性池算错了」——其实是没有入口。
     *
     * 现在池是独立选项，[needType] 只表示「这笔是不是非刚需消费」，
     * 用于红色拦截和破防判定（必扣池两种都不触发）。
     */
    var pool by remember {
        mutableStateOf(
            editing?.pool ?: if (draft != null) Pool.DAILY else Pool.BASE
        )
    }
    // ---- v0.8 的三个新维度 ----
    /** 不计入本账期：不占任何池、不进统计，但流水留着。 */
    var excluded by remember { mutableStateOf(editing?.excludedFromPeriod ?: false) }
    var excludeReason by remember { mutableStateOf(editing?.excludeReason ?: "") }
    /** 付款账户：选到负债账户（花呗）就是挂账，占额度但现金没出去。 */
    var accountId by remember { mutableStateOf(editing?.accountId ?: "") }
    /** 退款指向的原消费账单 id；空 = 找不到原单，额度归享乐池。 */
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
    var confirm by remember { mutableStateOf<Alerts.Alert?>(null) }
    var needFallbackConfirm by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    val categoryList = if (isIncome) state.incomeCategories else state.expenseCategories
    val commonTags = remember(state.allBills.size, tags) { state.allTags() }

    fun pickCategory(c: Category) {
        categoryId = c.id
        // 分类只给默认值，用户可以逐笔改
        needType = c.defaultNeed
        pool = if (c.defaultNeed == NeedType.NEED) Pool.BASE else Pool.DAILY
    }

    /** 按 id 预选（学习规则命中时用）。分类不存在就忽略，绝不因预选报错。 */
    fun pickCategoryById(id: String) {
        val c = DefaultCategories.ALL.firstOrNull { it.id == id } ?: return
        pickCategory(c)
    }

    /** 四档池。选弹性两档时把 needType 归成「弹性」，选前两档归成「刚需」。 */
    fun choosePool(next: Pool) {
        pool = next
        needType = if (next == Pool.DAILY || next == Pool.PLEASURE) {
            NeedType.FLEX
        } else {
            NeedType.NEED
        }
        error = ""
        confirm = null
        needFallbackConfirm = false
    }

    /** 切方向：收入/支出/退款三套表单，分类集合和池规则都不一样。 */
    fun switchType(next: BillType) {
        type = next
        categoryId = when (next) {
            BillType.INCOME -> state.incomeCategories.firstOrNull()?.id ?: "i_other"
            else -> state.expenseCategories.firstOrNull()?.id ?: "c_meal"
        }
        // 切回支出时池也要归位：否则「收入 → 支出」会把上一次的必扣/弹性带过来，
        // 而分类已经回到三餐，池和分类对不上是最容易让人算错账的状态
        if (next == BillType.EXPENSE) {
            pool = Pool.BASE
            needType = NeedType.NEED
        }
        if (next == BillType.REFUND) {
            // 退款不选池：退到哪个池由原单决定，选不了才是对的
            needType = NeedType.FLEX
        }
        error = ""
        confirm = null
        needFallbackConfirm = false
    }

    /** 提交：改账单 / 捕获确认 / 手动记账，三条路各自走对口的入口。 */
    fun submit(cents: Long, forceFromBase: Boolean): String? {
        if (editing != null) {
            return state.updateBill(
                id = editing.id,
                amountCents = cents,
                categoryId = categoryId,
                needType = needType,
                date = date,
                note = note,
                tags = tags,
                forceFromBase = forceFromBase,
                // 退款不传池：它退到哪儿由原单决定，界面上也不给选
                pool = if (isRefund) null else pool,
                excludedFromPeriod = excluded,
                excludeReason = excludeReason,
                accountId = if (isRefund || isIncome) "" else accountId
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
                forceFromBase = forceFromBase,
                type = type,
                tags = tags,
                pool = if (isRefund) null else pool,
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
                forceFromBase = forceFromBase,
                type = type,
                tags = tags,
                pool = if (isRefund) null else pool,
                excludedFromPeriod = excluded,
                excludeReason = excludeReason,
                accountId = if (isRefund || isIncome) "" else accountId,
                refundOfBillId = if (isRefund) refundOf else ""
            )
        }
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
                // ---------- 退款：挂原单，额度原路退回 ----------
                Text("退的是哪一笔", style = LabelStyle, color = Palette.Muted)
                Text(
                    "挂到原消费上，额度就原路退回它当初扣的那个池。" +
                        "找不到原单（订单没了、账单删了）就退回弹性享乐池——不会退回伙食费。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted
                )
                ChoiceChip("找不到原单（退到享乐池）", refundOf.isBlank(), Palette.Pleasure) {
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
                Text("从哪个池扣", style = LabelStyle, color = Palette.Muted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ChoiceChip("必扣", pool == Pool.FIXED, Palette.Fixed) {
                        choosePool(Pool.FIXED)
                    }
                    ChoiceChip("基础", pool == Pool.BASE, Palette.Base) {
                        choosePool(Pool.BASE)
                    }
                    ChoiceChip("日常", pool == Pool.DAILY, Palette.Flex) {
                        choosePool(Pool.DAILY)
                    }
                    ChoiceChip("享乐", pool == Pool.PLEASURE, Palette.Pleasure) {
                        choosePool(Pool.PLEASURE)
                    }
                }
                Text(
                    when (pool) {
                        Pool.FIXED ->
                            "房租、话费、还款这类确定要花的钱。从固定必扣池扣，" +
                                "不占日均，也不影响弹性预算。"
                        Pool.BASE ->
                            "吃饭通勤这类刚需。从基础生存池扣，计入每日基准，是那条不能挪的红线。"
                        Pool.DAILY ->
                            "奶茶、零食、小额网购。从日常弹性池扣，不动吃饭的钱，花光就停。"
                        Pool.PLEASURE ->
                            "大额娱乐，留着给你真正想买的东西。日常额度花光了才该动这里。"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted
                )
                // 越档提示（v0.8 方案 B：说明一句，但不拦着不许记）
                if (pool == Pool.PLEASURE) {
                    state.snapshot?.let { snap -> Budget.pleasureHint(snap) }?.let { hint ->
                        Text(
                            "⚠️ $hint",
                            style = LabelStyle,
                            color = Palette.Yellow
                        )
                    }
                }
                // 必扣池余额：让用户在记账当下就知道「这一笔会不会把预留额度吃穿」
                val fixed = state.snapshot?.fixed
                if (pool == Pool.FIXED && fixed != null) {
                    Text(
                        if (fixed.remaining >= 0L)
                            "必扣池还剩 ${Money.formatYuan(fixed.remaining)}（预留 ${Money.formatYuan(fixed.total)}）"
                        else
                            "⚠️ 必扣池已超 ${Money.formatYuan(-fixed.remaining)}，这笔属于计划外支出",
                        style = LabelStyle,
                        color = if (fixed.remaining >= 0L) Palette.Fixed else Palette.Red
                    )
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
                    "收入不进三池、不影响日均，只出现在流水、报表和日历里。" +
                        "生活费到账已经在账期里拆分过，别重复记。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Income
                )
            }

            // ---------- 不计入本账期 ----------
            if (!isIncome) {
                FieldSwitch("不计入本账期", excluded) { excluded = it; error = "" }
                if (excluded) {
                    Text(
                        "流水照样留在账本里，但不占任何池额度、不进本账期统计。" +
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
                    // 先看是不是需要红色拦截（收入不会触发）
                    val red = state.previewBill(cents, needType, type)
                    if (red != null && confirm == null) {
                        confirm = red
                        return@PrimaryButton
                    }
                    // 弹性池不够：必须显式确认从基础池扣
                    val fallback = state.needsBaseFallback(cents, needType, type)
                    if (fallback && !needFallbackConfirm && confirm == null) {
                        needFallbackConfirm = true
                        return@PrimaryButton
                    }
                    val err = submit(cents, fallback)
                    if (err != null) error = err else onDismiss()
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
    // 红色拦截：强提醒二次确认
    confirm?.let { alert ->
        DialogShell("确认这笔支出", { confirm = null }) {
            AlertBanner(alert)
            Spacer(Modifier.height(12.dp))
            Text(
                "确认后这笔会从基础生存池扣，并被记为一次「破防」，账期汇总里能看到。",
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
            val flexLeft = snap?.flexRemaining?.coerceAtLeast(0L) ?: 0L
            Text(
                "弹性池只剩 ${Money.formatYuan(flexLeft)}，不够 ${Money.formatYuan(cents)}。",
                style = MaterialTheme.typography.bodyLarge
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "继续的话会从基础生存池扣 ${Money.formatYuan(cents - flexLeft)}，" +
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
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .background(bg, RoundedCornerShape(2.dp))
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

/** 必扣池里的一条草稿：名称 + 金额文本。 */
private data class FixedDraft(val name: String, val amount: String)

/**
 * 新建账期：到账即分流。
 *
 * 两个池子的填法和 v0.3 不同，都是按用户实际的心算方式来的：
 *  - **固定必扣池按项叠加**：话费 55 + 电费 200 + 开卡 199……
 *    用户脑子里就是一条条列出来的，让他填一个总数反而要自己先加一遍。
 *  - **基础生存池是「每天多少 × 多少天」**：天数默认取上面起止日算出的账期天数，
 *    回填在输入框里，用户可以改（比如只算在校日）。
 */
@Composable
fun NewPeriodDialog(state: AppState, onDismiss: () -> Unit) {
    // 上期：按结束日取最近一个账期。首次使用没有上期，全部走默认值，不报错。
    val source: Period? = remember { state.latestPeriod() }
    val sourceDays: Int = remember(source) {
        source?.let { Dates.daysInclusiveOrNull(it.startDate, it.endDate) } ?: 0
    }
    val sourceFixed = remember(source) {
        source?.let { state.fixedItemsOf(it.id) }.orEmpty()
    }

    // 起止日默认接着上期：上期结束的次日开始，默认 30 天。
    val initialStart = remember(source) {
        source?.let { Dates.plusDays(it.endDate, 1) } ?: Dates.today()
    }
    val initialEnd = remember(source) { Dates.plusDays(initialStart, 29) }
    val initialDays = Dates.daysInclusiveOrNull(initialStart, initialEnd) ?: 0

    // 基础池继承「每天多少」，而不是继承总额：账期长度变了，总额会跟着变，
    // 直接搬总额会让新账期的日基准莫名其妙地漂移。
    val initialDaily = if (source != null && sourceDays > 0) source.baseCents / sourceDays else 0L
    val initialBase = initialDaily * initialDays
    val initialFixedCents = sourceFixed.sumOf { it.amountCents }
    val initialIncome = source?.incomeCents ?: 0L
    // 上期弹性池可能比新账期剩余额度大（天数不同），预填时压到不超额，避免一进来就是红字。
    // v0.8 拆两档：先算日常，剩下的余量才是享乐——顺序反了会让日常被挤成 0。
    val initialDailyFlex = source?.let {
        it.dailyCents.coerceAtMost((initialIncome - initialFixedCents - initialBase).coerceAtLeast(0L))
    } ?: 0L
    val initialPleasure = source?.let {
        it.pleasureCents.coerceAtMost(
            (initialIncome - initialFixedCents - initialBase - initialDailyFlex).coerceAtLeast(0L)
        )
    } ?: 0L

    var name by remember { mutableStateOf("") }
    var start by remember { mutableStateOf(initialStart) }
    var end by remember { mutableStateOf(initialEnd) }
    var income by remember {
        mutableStateOf(if (initialIncome > 0L) Money.toPlain(initialIncome) else "")
    }
    var fixedItems by remember {
        mutableStateOf(
            sourceFixed.map { FixedDraft(it.name, Money.toPlain(it.amountCents)) }
                .ifEmpty { listOf(FixedDraft("", "")) }
        )
    }
    var baseDaily by remember {
        mutableStateOf(if (initialDaily > 0L) Money.toPlain(initialDaily) else "")
    }
    var baseDays by remember {
        mutableStateOf(if (source != null && initialDays > 0) initialDays.toString() else "")
    }
    /** 用户手动改过天数之后，就不再跟着起止日自动覆盖。 */
    var baseDaysTouched by remember { mutableStateOf(source != null) }
    // 吃饭双档位：最低档按天、吃好档按天。吃好档留空 = 本账期不启用。
    var mealLow by remember {
        mutableStateOf(Money.toPlain(source?.floorDailyCents ?: 2500L))
    }
    var mealTarget by remember {
        mutableStateOf(
            (source?.mealTargetDailyCents ?: 0L)
                .takeIf { it > 0L }?.let { Money.toPlain(it) } ?: ""
        )
    }
    var flexDaily by remember {
        mutableStateOf(if (initialDailyFlex > 0L) Money.toPlain(initialDailyFlex) else "")
    }
    var pleasure by remember {
        mutableStateOf(if (initialPleasure > 0L) Money.toPlain(initialPleasure) else "")
    }
    var warnRatio by remember { mutableStateOf((source?.warnFlexRatio ?: 70).toString()) }
    var orangeDays by remember { mutableStateOf((source?.orangeStreakDays ?: 2).toString()) }
    var noteTemplate by remember { mutableStateOf(source?.noteTemplate ?: "") }
    /** 是否还挂着「沿用上期」；点清空重填后置空，不再写继承来源。 */
    var inheritFromId by remember { mutableStateOf(source?.id ?: "") }
    var error by remember { mutableStateOf("") }

    val totalDays = Dates.daysInclusiveOrNull(start, end)?.takeIf { it > 0 } ?: 0

    // 天数默认跟着账期走；用户一旦自己改过就不再覆盖
    LaunchedEffect(totalDays) {
        if (!baseDaysTouched && totalDays > 0) baseDays = totalDays.toString()
    }

    val incomeCents = Money.parseYuan(income) ?: 0L
    val fixedCents = fixedItems.sumOf { Money.parseYuan(it.amount) ?: 0L }
    val dailyCents = Money.parseYuan(baseDaily) ?: 0L
    val days = baseDays.trim().toIntOrNull() ?: 0
    val baseCents = dailyCents * days.coerceAtLeast(0)
    val flexDailyCents = Money.parseYuan(flexDaily) ?: 0L
    val pleasureCents = Money.parseYuan(pleasure) ?: 0L
    val left = incomeCents - fixedCents - baseCents - flexDailyCents - pleasureCents
    val daily = if (totalDays > 0) Budget.baseDaily(baseCents, totalDays) else 0L

    DialogShell("建立账期 · 到账分流", onDismiss) {
        Column(
            modifier = Modifier
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                "生活费到账立刻分四块。固定必扣先预留、不参与日均；" +
                    "只有基础生存池用来算每日安全基准；日常弹性随手花，弹性享乐留到日用光。",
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
                        "到账 ${Money.formatYuan(source.incomeCents)}、必扣 ${sourceFixed.size} 项" +
                            "（${Money.formatYuan(initialFixedCents)}）、基础 ${Money.formatYuan(initialDaily)}/天、" +
                            "弹性 ${Money.formatYuan(source.dailyCents)}+${Money.formatYuan(source.pleasureCents)}、" +
                            "阈值 ${source.warnFlexRatio}% / " +
                            "连续 ${source.orangeStreakDays} 天。下面是预填值，每一项都能改。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Muted
                    )
                    Spacer(Modifier.height(8.dp))
                    GhostButton("全部清空重填", {
                        income = ""
                        fixedItems = listOf(FixedDraft("", ""))
                        baseDaily = ""
                        baseDays = totalDays.toString()
                        baseDaysTouched = false
                        flexDaily = ""
                        pleasure = ""
                        warnRatio = "70"
                        orangeDays = "2"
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

            // ---------- ① 固定必扣池：按项叠加 ----------
            Text("① 固定必扣池 · 逐项加起来", style = LabelStyle, color = Palette.Fixed)
            Text(
                "确定要花的钱：话费、电费、开卡费、还款。到账先扣出去，不进日均。",
                style = LabelStyle, color = Palette.Muted
            )
            fixedItems.forEachIndexed { i, item ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = item.name,
                        onValueChange = { v ->
                            fixedItems = fixedItems.toMutableList().also { it[i] = item.copy(name = v) }
                        },
                        label = { Text("项目") }, singleLine = true,
                        modifier = Modifier.weight(1.3f)
                    )
                    OutlinedTextField(
                        value = item.amount,
                        onValueChange = { v ->
                            fixedItems = fixedItems.toMutableList().also { it[i] = item.copy(amount = v) }
                            error = ""
                        },
                        label = { Text("金额") }, singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        "删",
                        style = LabelStyle,
                        color = Palette.Muted,
                        modifier = Modifier
                            .border(1.dp, Palette.Muted, RoundedCornerShape(2.dp))
                            .clickable {
                                fixedItems = fixedItems.toMutableList().also { it.removeAt(i) }
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostButton("+ 加一项", {
                    fixedItems = fixedItems + FixedDraft("", "")
                }, modifier = Modifier.weight(1f))
                BrutalCard(modifier = Modifier.weight(1f), borderColor = Palette.Fixed) {
                    Text("合计 ${Money.formatYuan(fixedCents)}", style = MoneySmall, color = Palette.Fixed)
                }
            }

            // ---------- ② 吃饭双档位 ----------
            // 从基础生存池里单独拎出来看两档价：最低档（能活）+ 吃好档（吃得好）。
            // 只影响统计口径，不参与任何拦截——所以放在基础池下面，而不是另起一段规则。
            Text("② 吃饭双档位（可留空）", style = LabelStyle, color = Palette.Base)
            Text(
                "给「吃饭」定两个价：最低档是能活的价钱，吃好档是正常吃好的目标。 " +
                    "只在统计里当参照，不拦你花钱。",
                style = LabelStyle, color = Palette.Muted
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = mealLow,
                    onValueChange = { mealLow = it; error = "" },
                    label = { Text("最低档 元/天") }, singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = mealTarget,
                    onValueChange = { mealTarget = it; error = "" },
                    label = { Text("吃好档 元/天") }, singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }
            run {
                val lowCents = Money.parseYuan(mealLow) ?: 0L
                val targetCents = Money.parseYuan(mealTarget) ?: 0L
                val mealDays = if (totalDays > 0) totalDays else days
                if (lowCents > 0L && mealDays > 0) {
                    val lowTotal = lowCents * mealDays
                    val targetTotal = targetCents * mealDays
                    Text(
                        if (targetCents > 0L)
                            "最低 ${Money.formatYuan(lowCents)}/天 × $mealDays = ${Money.formatYuan(lowTotal)}" +
                                " · 吃好 ${Money.formatYuan(targetCents)}/天 = ${Money.formatYuan(targetTotal)}" +
                                "\n两档相差 ${Money.formatYuan((targetTotal - lowTotal).coerceAtLeast(0L))}，就是这期「吃好」的空间。"
                        else "最低 ${Money.formatYuan(lowCents)}/天 × $mealDays = ${Money.formatYuan(lowTotal)}（没填吃好档，只显示最低档）",
                        style = LabelStyle,
                        color = Palette.Muted
                    )
                }
                val baseDailyCents = Money.parseYuan(baseDaily) ?: 0L
                if (lowCents > 0L && baseDailyCents > 0L && lowCents > baseDailyCents) {
                    Text(
                        "⚠️ 吃饭最低档比基础池日均可支配的 ${Money.formatYuan(baseDailyCents)} 还高，" +
                            "基础池会天天超支。先把基础池每天加一点。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Red
                    )
                }
            }

            // ---------- ③ 基础生存池：每天 × 天数 ----------            Text("② 基础生存池 · 每天 × 天数", style = LabelStyle, color = Palette.Base)
            Text(
                "吃饭、通勤。只有这一块算日均，是红线。",
                style = LabelStyle, color = Palette.Muted
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = baseDaily, onValueChange = { baseDaily = it; error = "" },
                    label = { Text("每天（元）") }, singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Text("×", style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.align(Alignment.CenterVertically))
                OutlinedTextField(
                    value = baseDays,
                    onValueChange = { baseDays = it; baseDaysTouched = true; error = "" },
                    label = { Text("天数") }, singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("= ${Money.formatYuan(baseCents)}", style = MoneySmall, color = Palette.Base)
                if (totalDays > 0 && days != totalDays) {
                    Text(
                        "改回 $totalDays 天",
                        style = LabelStyle,
                        color = Palette.Muted,
                        modifier = Modifier
                            .border(1.dp, Palette.Muted, RoundedCornerShape(2.dp))
                            .clickable { baseDays = totalDays.toString(); baseDaysTouched = false }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            // ---------- ④ 日常弹性池 ----------
            Text("④ 日常弹性池", style = LabelStyle, color = Palette.Flex)
            Text(
                "奶茶、零食、小额网购。独立总额、不摊进日均，花光就停。",
                style = LabelStyle, color = Palette.Muted
            )
            OutlinedTextField(
                value = flexDaily, onValueChange = { flexDaily = it; error = "" },
                label = { Text("日常弹性池（元）") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            if (left > 0L) {
                Text(
                    "把剩下的 ${Money.formatYuan(left)} 放进日常弹性池",
                    style = LabelStyle,
                    color = Palette.Flex,
                    modifier = Modifier
                        .border(1.dp, Palette.Flex, RoundedCornerShape(2.dp))
                        .clickable { flexDaily = Money.toPlain(left) }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }

            // ---------- ⑤ 弹性享乐池 ----------
            Text("⑤ 弹性享乐池", style = LabelStyle, color = Palette.Pleasure)
            Text(
                "大额娱乐，最后一档。日常额度没花完时用它只提示、不拦你记账。" +
                    "留空 = 这个账期不要这一档。",
                style = LabelStyle, color = Palette.Muted
            )
            OutlinedTextField(
                value = pleasure, onValueChange = { pleasure = it; error = "" },
                label = { Text("弹性享乐池（元，可空）") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            if (left > 0L) {
                Text(
                    "把剩下的 ${Money.formatYuan(left)} 放进享乐池",
                    style = LabelStyle,
                    color = Palette.Pleasure,
                    modifier = Modifier
                        .border(1.dp, Palette.Pleasure, RoundedCornerShape(2.dp))
                        .clickable { pleasure = Money.toPlain(left) }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }

            // ---------- 阈值与备注模板：跟着账期走，可继承可改 ----------
            Text("提醒阈值", style = LabelStyle, color = Palette.Muted)
            Text(
                "日常弹性用到多少提醒（黄色）；基础池连续超支几天提醒（橙色）。",
                style = LabelStyle, color = Palette.Muted
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = warnRatio,
                    onValueChange = { v -> warnRatio = v.filter { it.isDigit() }.take(3); error = "" },
                    label = { Text("日常弹性用到 %") }, singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = orangeDays,
                    onValueChange = { v -> orangeDays = v.filter { it.isDigit() }.take(2); error = "" },
                    label = { Text("连续超支 天") }, singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }
            OutlinedTextField(
                value = noteTemplate, onValueChange = { noteTemplate = it },
                label = { Text("备注模板（可空，记账时预填）") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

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
                    val items = fixedItems
                        .map { it.name.trim() to (Money.parseYuan(it.amount) ?: 0L) }
                        .filter { it.second > 0L }
                        .map { (n, c) -> (n.ifBlank { "必扣项" }) to c }
                    val err = state.createPeriod(
                        name = name, startDate = start, endDate = end,
                        incomeCents = incomeCents, fixedCents = fixedCents,
                        baseCents = baseCents,
                        dailyCents = flexDailyCents,
                        pleasureCents = pleasureCents,
                        fixedItems = items,
                        floorDailyCents = (Money.parseYuan(mealLow) ?: 0L).takeIf { it > 0L } ?: 2500L,
                        mealTargetDailyCents = Money.parseYuan(mealTarget) ?: 0L,
                        warnFlexRatio = warnRatio.toIntOrNull() ?: 70,
                        orangeStreakDays = orangeDays.toIntOrNull() ?: 2,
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
    var countInBudget by remember { mutableStateOf(false) }
    /** 0 元流水：默认丢（保持旧行为），想拿它对账的人可以打开。 */
    var keepZero by remember { mutableStateOf(state.keepZeroImports) }
    // 预览里的可编辑副本：逐笔改分类只改这里，重新解析（改 0 元开关）时整个重置
    var editRows by remember(result) { mutableStateOf(result?.rows ?: emptyList()) }
    var editingIndex by remember { mutableStateOf<Int?>(null) }

    fun run() {
        error = ""
        try {
            result = state.parseImport(fileName, bytes, password, keepZero)
            needPassword = false
        } catch (e: BillImporter.ImportException) {
            result = null
            error = e.message ?: "解析失败"
            if (error.contains("密码")) needPassword = true
        } catch (e: Exception) {
            result = null
            error = "解析失败：${e.message}"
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
                PrimaryButton("解密并解析", { run() }, modifier = Modifier.fillMaxWidth())
            }

            if (error.isNotBlank()) {
                Text(error, style = MaterialTheme.typography.bodyMedium, color = Palette.Red)
            }

            // 0 元流水开关：放在结果之前，改一下立刻重新解析，马上能看到差多少笔
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .border(1.dp, Palette.Ink, RoundedCornerShape(2.dp))
                        .background(
                            if (keepZero) Palette.Ink else Palette.Card,
                            RoundedCornerShape(2.dp)
                        )
                        .clickable {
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
                            .border(1.dp, Palette.Ink, RoundedCornerShape(2.dp))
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
                    "导入 ${editRows.size} 笔",
                    onClick = {
                        val err = state.importBills(editRows, countInBudget)
                        if (err != null) {
                            error = err
                        } else {
                            // 用户在预览里亲手改过的分类，就是教过一次的映射：记下来
                            editRows.filter { it.manuallySet }.forEach {
                                state.learnRule(it.note, it.categoryId)
                            }
                            onDone("已导入 ${editRows.size} 笔")
                        }
                    },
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
                                                    // 亲手改了分类就按新分类重新推导池，
                                                    // 别把静态映射给的必扣池带过去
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

/** 改当前账期的吃饭双档位。 */
@Composable
fun MealPlanDialog(state: AppState, onDismiss: () -> Unit) {
    val meal = state.meals ?: return
    var low by remember { mutableStateOf(Money.toPlain(meal.plan.lowestDaily)) }
    var target by remember {
        mutableStateOf(
            meal.plan.targetDaily.takeIf { it > 0L }?.let { Money.toPlain(it) } ?: ""
        )
    }
    var error by remember { mutableStateOf("") }

    DialogShell("吃饭双档位", onDismiss) {
        Column(
            modifier = Modifier
                .heightIn(max = 420.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                "给「吃饭」定两个价：最低档是能活的价钱，吃好档是正常吃好的目标。 " +
                    "两档只做统计对照：不参与日均、不触发任何拦截，" +
                    "设成多少都不会让你多花或少花一分钱。",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Muted
            )
            OutlinedTextField(
                value = low,
                onValueChange = { low = it; error = "" },
                label = { Text("最低档 元/天") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = target,
                onValueChange = { target = it; error = "" },
                label = { Text("吃好档 元/天（留空 = 不启用）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            run {
                val l = Money.parseYuan(low) ?: 0L
                val t = Money.parseYuan(target) ?: 0L
                val days = meal.plan.totalDays
                if (l > 0L && days > 0) {
                    Text(
                        if (t > 0L)
                            "${Money.formatYuan(l)}/天 × $days 天 = ${Money.formatYuan(l * days)}" +
                                "　→　${Money.formatYuan(t)}/天 = ${Money.formatYuan(t * days)}"
                        else "只按最低档 ${Money.formatYuan(l)}/天，共 ${Money.formatYuan(l * days)}",
                        style = MoneySmall,
                        color = Palette.Base
                    )
                }
            }
            Text(
                "改完立刻按新档位重新对照，已经记过的账单不受影响。",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Muted
            )
            if (error.isNotBlank()) {
                Text(error, style = MaterialTheme.typography.bodyMedium, color = Palette.Red)
            }
            PrimaryButton(
                "保存",
                onClick = {
                    val l = Money.parseYuan(low)
                    if (l == null || l <= 0L) {
                        error = "最低档要填一个大于 0 的数"
                        return@PrimaryButton
                    }
                    val t = if (target.isBlank()) 0L else {
                        Money.parseYuan(target) ?: run {
                            error = "吃好档格式不对，最多两位小数"
                            return@PrimaryButton
                        }
                    }
                    val err = state.updateMealPlan(l, t)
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
                                    .border(1.dp, Palette.Ink, RoundedCornerShape(2.dp))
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
                                .border(1.dp, Palette.Ink, RoundedCornerShape(2.dp))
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
                                    .border(1.dp, Palette.Ink, RoundedCornerShape(2.dp))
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

// ======================= 账期编辑（v0.9） =======================

/**
 * 编辑当期账期的全部配置。
 *
 * 只改配置、不碰流水：保存后预算剩余、日均、池进度按新值重算，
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
    var fixed by remember { mutableStateOf(Money.toPlain(p.fixedCents)) }
    var base by remember { mutableStateOf(Money.toPlain(p.baseCents)) }
    var daily by remember { mutableStateOf(Money.toPlain(p.dailyCents)) }
    var pleasure by remember { mutableStateOf(Money.toPlain(p.pleasureCents)) }
    var mealLow by remember { mutableStateOf(Money.toPlain(p.floorDailyCents)) }
    var mealTarget by remember {
        mutableStateOf(p.mealTargetDailyCents.takeIf { it > 0L }?.let { Money.toPlain(it) } ?: "")
    }
    var warnRatio by remember { mutableStateOf(p.warnFlexRatio.toString()) }
    var orangeDays by remember { mutableStateOf(p.orangeStreakDays.toString()) }
    var error by remember { mutableStateOf("") }
    var showLog by remember { mutableStateOf(false) }

    val incomeCents = Money.parseYuan(income) ?: 0L
    val fixedCents = Money.parseYuan(fixed) ?: 0L
    val baseCents = Money.parseYuan(base) ?: 0L
    val dailyCents = Money.parseYuan(daily) ?: 0L
    val pleasureCents = Money.parseYuan(pleasure) ?: 0L
    val left = incomeCents - fixedCents - baseCents - dailyCents - pleasureCents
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
                "只改预算配置，不改已记的流水。保存后剩余额度、日均、池进度立刻按新值重算。",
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = fixed, onValueChange = { fixed = it; error = "" },
                    label = { Text("固定必扣池") }, singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = base, onValueChange = { base = it; error = "" },
                    label = { Text("基础生存池") }, singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = daily, onValueChange = { daily = it; error = "" },
                    label = { Text("日常弹性池") }, singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = pleasure, onValueChange = { pleasure = it; error = "" },
                    label = { Text("弹性享乐池") }, singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }
            Text(
                when {
                    left > 0L -> "未分配 ${Money.formatYuan(left)}（可以留作机动）"
                    left == 0L -> "四池合计正好等于到账"
                    else -> "⚠️ 四池合计超过到账 ${Money.formatYuan(-left)}"
                },
                style = LabelStyle,
                color = if (left < 0L) Palette.Red else Palette.Muted
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = mealLow, onValueChange = { mealLow = it; error = "" },
                    label = { Text("吃饭最低档(元/天)") }, singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = mealTarget, onValueChange = { mealTarget = it; error = "" },
                    label = { Text("吃饭吃好档(可空)") }, singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = warnRatio,
                    onValueChange = { v -> warnRatio = v.filter { it.isDigit() }.take(3); error = "" },
                    label = { Text("弹性预警 %") }, singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = orangeDays,
                    onValueChange = { v -> orangeDays = v.filter { it.isDigit() }.take(2); error = "" },
                    label = { Text("连续超支天数") }, singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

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
                            fixedCents = fixedCents,
                            baseCents = baseCents,
                            dailyCents = dailyCents,
                            pleasureCents = pleasureCents,
                            floorDailyCents = Money.parseYuan(mealLow) ?: 0L,
                            mealTargetDailyCents = Money.parseYuan(mealTarget) ?: 0L,
                            warnFlexRatio = warnRatio.trim().toIntOrNull() ?: 70,
                            orangeStreakDays = orangeDays.trim().toIntOrNull() ?: 2,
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
