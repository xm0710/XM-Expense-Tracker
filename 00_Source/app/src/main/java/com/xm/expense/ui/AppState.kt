package com.xm.expense.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xm.expense.data.Export
import com.xm.expense.data.Prefs
import com.xm.expense.data.Repo
import com.xm.expense.domain.Alerts
import com.xm.expense.domain.Bill
import com.xm.expense.domain.BillType
import com.xm.expense.domain.Budget
import com.xm.expense.domain.Capture
import com.xm.expense.domain.CaptureStatus
import com.xm.expense.domain.Category
import com.xm.expense.domain.Dates
import com.xm.expense.domain.IntentItem
import com.xm.expense.domain.IntentStatus
import com.xm.expense.domain.Money
import com.xm.expense.domain.NeedType
import com.xm.expense.domain.Period
import com.xm.expense.domain.Pool
import com.xm.expense.domain.Reports
import com.xm.expense.util.NotificationAccess

/**
 * 界面状态持有者。
 *
 * v0.1 不引入 ViewModel：单 Activity + 纯本地数据，状态量小，
 * 用 Compose 的 mutableStateOf 足够，等真的出现跨页面复杂状态再上 ViewModel。
 */
class AppState(context: Context) {

    private val appContext = context.applicationContext
    val repo = Repo.get(appContext)
    val prefs = Prefs(appContext)

    var periods by mutableStateOf<List<Period>>(emptyList())
        private set
    var period by mutableStateOf<Period?>(null)
        private set
    var bills by mutableStateOf<List<Bill>>(emptyList())
        private set
    /** 跨账期的全部账单：流水/报表/日历按自然月看，必须用它而不是当前账期的账单。 */
    var allBills by mutableStateOf<List<Bill>>(emptyList())
        private set
    var intents by mutableStateOf<List<IntentItem>>(emptyList())
        private set
    var categories by mutableStateOf<List<Category>>(emptyList())
        private set
    var captures by mutableStateOf<List<Capture>>(emptyList())
        private set
    /** 通知使用权是否已授予；回到前台时刷新。 */
    var captureGranted by mutableStateOf(false)
        private set
    var snapshot by mutableStateOf<Budget.Snapshot?>(null)
        private set
    var overrunDays by mutableStateOf(0)
        private set
    var today by mutableStateOf(Dates.today())
        private set

    /**
     * 流水/报表/日历共用的「所选年月」。
     *
     * 与账期是两套维度：账期管预算（到下次发钱前），年月管事实（这个月花了多少）。
     * 三个页面共用同一个值，切换一次全部跟着变。
     */
    var selectedMonth by mutableStateOf(Dates.currentYearMonth())
        private set

    /** 待确认的捕获记录：首页角标和列表都用它。 */
    val pendingCaptures: List<Capture>
        get() = captures.filter { it.status == CaptureStatus.PENDING }

    /** 支出分类：记支出时可选。 */
    val expenseCategories: List<Category>
        get() = categories.filter { !it.isIncome }

    /** 收入分类：记收入时可选，不参与三池。 */
    val incomeCategories: List<Category>
        get() = categories.filter { it.isIncome }

    val alert: Alerts.Alert?
        get() = snapshot?.let { Alerts.evaluate(it, overrunDays) }

    /** 所选年月的账单。 */
    fun billsOfMonth(ym: String = selectedMonth): List<Bill> = Reports.inMonth(allBills, ym)

    fun selectMonth(ym: String) {
        selectedMonth = ym
    }

    /** 回到今天所在的年月（首页/日历的「今」按钮）。 */
    fun jumpToCurrentMonth() {
        selectedMonth = Dates.currentYearMonth()
    }

    init {
        categories = repo.categories()
        refresh()
    }

    fun refresh() {
        today = Dates.today()
        periods = repo.periods()
        val cur = repo.period(prefs.currentPeriodId) ?: periods.firstOrNull()
        if (cur != null && prefs.currentPeriodId != cur.id) prefs.currentPeriodId = cur.id
        period = cur
        bills = cur?.let { repo.bills(it.id) } ?: emptyList()
        allBills = repo.allBills()
        intents = repo.intents()
        captures = repo.captures()
        captureGranted = NotificationAccess.isGranted(appContext)
        snapshot = cur?.let { Budget.snapshot(it, bills, today) }
        overrunDays = cur?.let { Budget.consecutiveOverrunDays(it, bills, today) } ?: 0
    }

    fun selectPeriod(id: String) {
        prefs.currentPeriodId = id
        refresh()
    }

    // ---------------- 账期 ----------------

    /** @return 失败原因；null = 成功 */
    fun createPeriod(
        name: String,
        startDate: String,
        endDate: String,
        incomeCents: Long,
        fixedCents: Long,
        baseCents: Long,
        flexCents: Long
    ): String? {
        Budget.validateSplit(incomeCents, fixedCents, baseCents, flexCents)?.let { return it }
        if (endDate <= startDate) return "结束日必须晚于起始日"
        val p = repo.insertPeriod(
            name = name.ifBlank { "$startDate 账期" },
            startDate = startDate,
            endDate = endDate,
            incomeCents = incomeCents,
            fixedCents = fixedCents,
            baseCents = baseCents,
            flexCents = flexCents,
            floorDailyCents = prefs.floorDailyCents
        )
        prefs.currentPeriodId = p.id
        refresh()
        return null
    }

    fun deletePeriod(id: String) {
        repo.deletePeriod(id)
        if (prefs.currentPeriodId == id) prefs.currentPeriodId = ""
        refresh()
    }

    fun setFloorDaily(cents: Long) {
        prefs.floorDailyCents = cents
        period?.let { repo.updatePeriod(it.copy(floorDailyCents = cents)) }
        refresh()
    }

    // ---------------- 记账 ----------------

    /**
     * 提交一笔账单前的评估：返回需要用户二次确认的提醒。
     *
     * 收入不参与预算，所以永远不需要确认。
     *
     * @return null = 可以直接记；非 null = 需要弹窗确认
     */
    fun previewBill(amountCents: Long, needType: NeedType, type: BillType = BillType.EXPENSE): Alerts.Alert? {
        if (type == BillType.INCOME) return null
        val snap = snapshot ?: return null
        return Alerts.redIntercept(snap, amountCents, needType)
    }

    /**
     * 这笔弹性消费是否必须从基础池扣（弹性池不够）。
     * 弹性池不够时不允许「让弹性池变负数」——那等于悄悄借了基础池的钱。
     */
    fun needsBaseFallback(amountCents: Long, needType: NeedType, type: BillType = BillType.EXPENSE): Boolean {
        if (type == BillType.INCOME) return false
        val snap = snapshot ?: return false
        if (needType != NeedType.FLEX) return false
        return snap.flex.remaining < amountCents
    }

    /** 覆盖该日期的账期；没有则返回 null。 */
    private fun periodCovering(date: String): Period? =
        periods.firstOrNull { date >= it.startDate && date <= it.endDate }

    /**
     * 记一笔。
     *
     * 支出走三池规则（池归属、破防判定、红色拦截）；
     * 收入只是事实记录：不进任何池、不影响日均、不触发提醒，
     * 归属到覆盖该日期的账期（没有就挂到当前账期，因为 bills 表有外键）。
     *
     * @param forceFromBase 用户已确认「从基础池扣」；仅在弹性池不足时有效
     * @return 失败原因；null = 成功
     */
    fun addBill(
        amountCents: Long,
        categoryId: String,
        needType: NeedType,
        date: String,
        note: String,
        forceFromBase: Boolean,
        type: BillType = BillType.EXPENSE
    ): String? {
        if (amountCents <= 0L) return "金额必须大于 0"
        if (!runCatching { Dates.parse(date) }.isSuccess) return "日期格式不对，应为 yyyy-MM-dd"

        if (type == BillType.INCOME) {
            val host = periodCovering(date) ?: period ?: return "先创建一个账期"
            repo.insertBill(
                periodId = host.id,
                date = date,
                amountCents = amountCents,
                categoryId = categoryId,
                needType = NeedType.NEED,
                pool = Pool.BASE,
                note = note,
                isBreach = false,
                breachReason = "",
                type = BillType.INCOME
            )
            refresh()
            return null
        }

        val p = period ?: return "先创建一个账期"
        if (date < p.startDate || date > p.endDate) {
            return "日期必须落在账期内（${p.startDate} ~ ${p.endDate}）"
        }
        val snap = Budget.snapshot(p, bills, today)
        val flexBefore = snap.flex.remaining

        val pool = when {
            needType == NeedType.NEED -> Pool.BASE
            forceFromBase -> Pool.BASE
            else -> Pool.FLEX
        }
        val draft = Bill(
            id = "", periodId = p.id, date = date, amountCents = amountCents,
            categoryId = categoryId, needType = needType, pool = pool
        )
        val breach = Alerts.isBreach(draft, snap, flexBefore)
        repo.insertBill(
            periodId = p.id,
            date = date,
            amountCents = amountCents,
            categoryId = categoryId,
            needType = needType,
            pool = pool,
            note = note,
            isBreach = breach,
            breachReason = if (breach) Alerts.breachReason(draft, flexBefore) else ""
        )
        refresh()
        return null
    }

    fun deleteBill(id: String) {
        repo.deleteBill(id)
        refresh()
    }

    // ---------------- 通知捕获 ----------------

    fun setCaptureEnabled(enabled: Boolean) {
        prefs.captureEnabled = enabled
        refresh()
    }

    /**
     * 确认一条捕获记录 → 转成账单。
     *
     * 走的是和手动记账完全相同的路径（红色拦截、弹性池不足、破防打标一个不少），
     * 捕获只是替用户省了「抄金额」这一步。
     */
    fun acceptCapture(
        captureId: String,
        amountCents: Long,
        categoryId: String,
        needType: NeedType,
        date: String,
        note: String,
        forceFromBase: Boolean,
        type: BillType = BillType.EXPENSE
    ): String? {
        val err = addBill(amountCents, categoryId, needType, date, note, forceFromBase, type)
        if (err != null) return err
        repo.updateCaptureStatus(captureId, CaptureStatus.ACCEPTED)
        refresh()
        return null
    }

    fun ignoreCapture(id: String) {
        repo.updateCaptureStatus(id, CaptureStatus.IGNORED)
        refresh()
    }

    fun deleteCapture(id: String) {
        repo.deleteCapture(id)
        refresh()
    }

    fun clearCaptures() {
        repo.clearCaptures()
        refresh()
    }

    // ---------------- 意向缓冲 ----------------

    fun addIntent(title: String, amountCents: Long, categoryId: String): String? {
        val p = period ?: return "先创建一个账期"
        if (title.isBlank()) return "填一下想买什么"
        if (amountCents <= 0L) return "金额必须大于 0"
        repo.insertIntent(title.trim(), amountCents, categoryId, p.id, "")
        refresh()
        return null
    }

    fun dropIntent(id: String) {
        repo.intents().firstOrNull { it.id == id }?.let {
            repo.updateIntent(it.copy(status = IntentStatus.DROPPED))
        }
        refresh()
    }

    fun deleteIntent(id: String) {
        repo.deleteIntent(id)
        refresh()
    }

    // ---------------- 导出 / 清空 ----------------

    fun exportJson(): String = Export.toJson(periods, repo.allBills(), intents)

    fun exportCsv(): String = Export.toCsv(periods, repo.allBills())

    fun clearAll() {
        repo.clearAll()
        prefs.currentPeriodId = ""
        refresh()
    }

    fun categoryName(id: String): String =
        categories.firstOrNull { it.id == id }?.name ?: "未分类"

    fun money(cents: Long): String = Money.formatYuan(cents)
}
