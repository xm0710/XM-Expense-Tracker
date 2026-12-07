package com.xm.expense.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xm.expense.data.BillImporter
import com.xm.expense.data.Export
import com.xm.expense.data.Prefs
import com.xm.expense.data.Repo
import com.xm.expense.domain.Account
import com.xm.expense.domain.AccountKind
import com.xm.expense.domain.Alerts
import com.xm.expense.domain.Bill
import com.xm.expense.domain.BillType
import com.xm.expense.domain.Budget
import com.xm.expense.domain.Capture
import com.xm.expense.domain.CaptureStatus
import com.xm.expense.domain.Category
import com.xm.expense.domain.Dates
import com.xm.expense.domain.DocKind
import com.xm.expense.domain.DocPage
import com.xm.expense.domain.FixedItem
import com.xm.expense.domain.IntentItem
import com.xm.expense.domain.IntentStatus
import com.xm.expense.domain.Ledger
import com.xm.expense.domain.MealBudget
import com.xm.expense.domain.Money
import com.xm.expense.domain.NeedType
import com.xm.expense.domain.Period
import com.xm.expense.domain.PeriodNaming
import com.xm.expense.domain.Pool
import com.xm.expense.domain.Reports
import com.xm.expense.domain.Repayment
import com.xm.expense.domain.Tags
import com.xm.expense.ui.widget.DailyWidgetProvider
import com.xm.expense.util.A11yAccess
import com.xm.expense.util.CheckReminder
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

    /**
     * 日期坏掉、无法参与计算的账期。
     *
     * v0.3 允许把 `2026-1-5` 这类非法日期写进库，之后每次启动都在
     * `Budget.snapshot` 里抛异常——App 直接起不来。这里把它单独隔离出来：
     * 正常账期照常显示，坏账期列在首页的提示卡里让用户删掉或重建。
     * 「能打开」永远优先于「数据完整」。
     */
    var brokenPeriods by mutableStateOf<List<Period>>(emptyList())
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
    /** 当前账期的必扣池条目明细。 */
    var fixedItems by mutableStateOf<List<FixedItem>>(emptyList())
        private set
    var captures by mutableStateOf<List<Capture>>(emptyList())
        private set
    /** 通知使用权是否已授予；回到前台时刷新。 */
    var captureGranted by mutableStateOf(false)
        private set
    /** 无障碍服务是否已在系统里启用；回到前台时刷新。 */
    var a11yGranted by mutableStateOf(false)
        private set
    /** 每日核对提醒：开关与时刻。改完立刻重排闹钟。 */
    var remindEnabled by mutableStateOf(false)
        private set
    var remindHour by mutableStateOf(com.xm.expense.domain.ReminderPlan.DEFAULT_HOUR)
        private set
    var remindMinute by mutableStateOf(com.xm.expense.domain.ReminderPlan.DEFAULT_MINUTE)
        private set
    var snapshot by mutableStateOf<Budget.Snapshot?>(null)
        private set
    /**
     * 吃饭双档位状态（只做统计对照，不参与任何拦截）。
     * 账期没配吃好档时 `band = DISABLED`，界面就只显示吃饭日均。
     */
    var meals by mutableStateOf<MealBudget.Status?>(null)
        private set
    /** 导入时是否保留 0 元流水（导入弹窗的开关，跨次记住）。 */
    var keepZeroImports by mutableStateOf(false)
        private set
    /** 小米超级岛（焦点通知）适配开关。 */
    var islandEnabled by mutableStateOf(true)
        private set
    /** 本地 Markdown 长文：公告与帮助。离线存、离线渲染。 */
    var documents by mutableStateOf<List<DocPage>>(emptyList())
        private set
    /** 未读公告数：抽屉「设置·关于」上的小徽标用它。 */
    var unreadAnnouncements by mutableStateOf(0)
        private set
    /** 账户（现金/银行卡/花呗…）。花呗是负债账户，决定「待还」怎么算。 */
    var accounts by mutableStateOf<List<Account>>(emptyList())
        private set
    var repayments by mutableStateOf<List<Repayment>>(emptyList())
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
        categories = runCatching { repo.categories() }.getOrDefault(emptyList())
        refresh()
    }

    /**
     * 全量重读。
     *
     * 每一段都单独兜底：任何一处读库失败都退化成空列表，而不是让整个 App 崩掉。
     * 启动路径上的异常是「再也打不开」级别的，必须按零容忍处理。
     */
    fun refresh() {
        today = Dates.today()
        keepZeroImports = prefs.keepZeroImports
        islandEnabled = prefs.islandEnabled
        val all = runCatching { repo.periods() }.getOrDefault(emptyList())
        periods = all.filter { it.hasUsableDates() }
        brokenPeriods = all.filter { !it.hasUsableDates() }

        val cur = periods.firstOrNull { it.id == prefs.currentPeriodId } ?: periods.firstOrNull()
        if (cur != null && prefs.currentPeriodId != cur.id) prefs.currentPeriodId = cur.id
        period = cur
        bills = cur?.let { runCatching { repo.bills(it.id) }.getOrDefault(emptyList()) } ?: emptyList()
        allBills = runCatching { repo.allBills() }.getOrDefault(emptyList())
        intents = runCatching { repo.intents() }.getOrDefault(emptyList())
        captures = runCatching { repo.captures() }.getOrDefault(emptyList())
        documents = runCatching { repo.documents() }.getOrDefault(emptyList())
        unreadAnnouncements = runCatching { repo.unreadDocCount(DocKind.ANNOUNCEMENT) }.getOrDefault(0)
        accounts = runCatching { repo.accounts() }.getOrDefault(emptyList())
        repayments = runCatching { repo.repayments() }.getOrDefault(emptyList())
        fixedItems = cur?.let { runCatching { repo.fixedItems(it.id) }.getOrDefault(emptyList()) }
            ?: emptyList()
        captureGranted = NotificationAccess.isGranted(appContext)
        a11yGranted = A11yAccess.isGranted(appContext)
        remindEnabled = prefs.remindEnabled
        remindHour = prefs.remindHour
        remindMinute = prefs.remindMinute
        snapshot = cur?.let { runCatching { Budget.snapshot(it, bills, today) }.getOrNull() }
        meals = cur?.let { runCatching { MealBudget.status(it, bills, today) }.getOrNull() }
        overrunDays = cur?.let {
            runCatching { Budget.consecutiveOverrunDays(it, bills, today) }.getOrDefault(0)
        } ?: 0

        // 账本一变就把桌面小组件推一次：不等系统 onUpdate 周期，
        // 否则会出现「组件上还能花 80，点进去已经透支」的两套口径
        runCatching { DailyWidgetProvider.refreshAll(appContext) }
    }

    fun selectPeriod(id: String) {
        prefs.currentPeriodId = id
        refresh()
    }

    // ---------------- 账期 ----------------

    /** 最近一个账期（按结束日），新建账期时拿它做「沿用上期」的模板。没有则 null。 */
    fun latestPeriod(): Period? = periods.maxByOrNull { it.endDate }

    /** 某个账期的必扣池条目明细。 */
    fun fixedItemsOf(periodId: String): List<FixedItem> =
        runCatching { repo.fixedItems(periodId) }.getOrDefault(emptyList())

    /**
     * 新建账期。
     *
     * @param fixedItems 必扣池的条目明细（名称 → 金额分）；合计必须等于 fixedCents
     * @param inheritFromId 从哪个账期沿用了配置；空 = 完全手填。只做追溯与提示，不影响计算。
     * @return 失败原因；null = 成功
     */
    fun createPeriod(
        name: String,
        startDate: String,
        endDate: String,
        incomeCents: Long,
        fixedCents: Long,
        baseCents: Long,
        flexCents: Long,
        fixedItems: List<Pair<String, Long>> = emptyList(),
        /** 吃饭最低档（分/天）。留空取全局默认，账期内可单独改。 */
        floorDailyCents: Long = prefs.floorDailyCents,
        /** 吃饭吃好档（分/天）；0 = 本账期不启用双档位。 */
        mealTargetDailyCents: Long = 0L,
        warnFlexRatio: Int = 70,
        orangeStreakDays: Int = 2,
        noteTemplate: String = "",
        inheritFromId: String = ""
    ): String? {
        // ⚠️ 日期格式必须先校验。v0.3 只比字符串大小，坏日期能写进库，
        // 随后每次启动都崩——这是「创建完账期就打不开」的直接原因。
        if (!Dates.isValid(startDate)) return "起始日格式不对，应为 yyyy-MM-dd（例如 2026-12-06）"
        if (!Dates.isValid(endDate)) return "结束日格式不对，应为 yyyy-MM-dd（例如 2027-01-05）"
        if (endDate <= startDate) return "结束日必须晚于起始日"

        Budget.validateSplit(incomeCents, fixedCents, baseCents, flexCents)?.let { return it }
        MealBudget.validate(floorDailyCents, mealTargetDailyCents)?.let { return it }

        // 名字留空就按「天数最多的自然月」自动命名：11-30 到 12-31 叫「12月账期」，
        // 而不是「11月账期」——用户认的是钱花在哪个月。
        val autoName = PeriodNaming.suggest(startDate, endDate)
        val finalName = name.ifBlank {
            autoName.ifBlank { "$startDate 账期" }
        }

        val p = repo.insertPeriod(
            name = finalName,
            startDate = startDate,
            endDate = endDate,
            incomeCents = incomeCents,
            fixedCents = fixedCents,
            baseCents = baseCents,
            flexCents = flexCents,
            floorDailyCents = floorDailyCents.coerceAtLeast(1L),
            mealTargetDailyCents = mealTargetDailyCents.coerceAtLeast(0L),
            warnFlexRatio = warnFlexRatio.coerceIn(1, 100),
            orangeStreakDays = orangeStreakDays.coerceIn(1, 14),
            noteTemplate = noteTemplate,
            configFromPeriodId = inheritFromId
        )
        if (fixedItems.isNotEmpty()) repo.replaceFixedItems(p.id, fixedItems)
        prefs.currentPeriodId = p.id
        refresh()
        return null
    }

    /**
     * 改当前账期的吃饭双档位。
     *
     * 单独开这个入口而不是逼用户重建账期：重建会连账单一起删，
     * 为了改两个参照系的数字付这个代价太荒唐。
     */
    fun updateMealPlan(lowestDailyCents: Long, targetDailyCents: Long): String? {
        val p = period ?: return "先创建一个账期"
        if (lowestDailyCents <= 0L) return "最低档必须大于 0，否则算不出「按最低档该花多少」"
        MealBudget.validate(lowestDailyCents, targetDailyCents)?.let { return it }
        repo.updatePeriod(
            p.copy(
                floorDailyCents = lowestDailyCents,
                mealTargetDailyCents = targetDailyCents.coerceAtLeast(0L)
            )
        )
        prefs.floorDailyCents = lowestDailyCents
        refresh()
        return null
    }

    /** 删掉一个日期坏掉的账期（连同它的账单）。修数据的兜底出口。 */    fun deleteBrokenPeriod(id: String) {
        repo.deletePeriod(id)
        if (prefs.currentPeriodId == id) prefs.currentPeriodId = ""
        refresh()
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
        type: BillType = BillType.EXPENSE,
        tags: String = "",
        /**
         * 显式指定扣款池。null = 沿用「刚需进基础池、弹性进弹性池」的推导。
         *
         * v0.7 之前没有这个参数，于是「必扣池」在记账界面上根本不存在：
         * 房租、话费、还款只能记成弹性，把快乐预算挤掉，
         * 用户看到的现象就是「弹性池算错了」。
         */
        pool: Pool? = null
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
                tags = tags,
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

        val resolved = pool ?: when {
            needType == NeedType.NEED -> Pool.BASE
            forceFromBase -> Pool.BASE
            else -> Pool.FLEX
        }
        // 必扣池只装固定支出，语义上不存在「弹性 + 必扣」这种组合：
        // 用户若先选了弹性再切必扣，把它归成刚需，避免写出自相矛盾的数据。
        val effNeed = if (resolved == Pool.FIXED) NeedType.NEED else needType
        val draft = Bill(
            id = "", periodId = p.id, date = date, amountCents = amountCents,
            categoryId = categoryId, needType = effNeed, pool = resolved
        )
        val breach = Alerts.isBreach(draft, snap, flexBefore)
        repo.insertBill(
            periodId = p.id,
            date = date,
            amountCents = amountCents,
            categoryId = categoryId,
            needType = effNeed,
            pool = resolved,
            note = note,
            tags = tags,
            isBreach = breach,
            breachReason = if (breach) Alerts.breachReason(draft, flexBefore) else ""
        )
        refresh()
        return null
    }

    /**
     * 改一笔已经记下的账单。
     *
     * 为什么不能简单地 update 一下就完：金额、分类、刚需/弹性、日期都直接决定
     * **从哪个池扣多少**。改了金额不重算，预算快照就还是旧的；把「弹性」改成「刚需」
     * 不重算，这笔会一直挂在弹性池里，日均永远差一截。
     * 所以这里按和新增完全相同的规则重算 pool 与破防，再写库。
     *
     * 日期只允许在本账单所属账期内移动（跨账期等于换了一笔预算，
     * 应当删掉重记）；收入没有这个限制，因为它不参与三池。
     *
     * @return 失败原因；null = 成功
     */
    fun updateBill(
        id: String,
        amountCents: Long,
        categoryId: String,
        needType: NeedType,
        date: String,
        note: String,
        tags: String,
        forceFromBase: Boolean = false,
        /** 显式指定池；null 沿用推导。改账单时用来把一笔支出挪进必扣池。 */
        pool: Pool? = null
    ): String? {
        val old = allBills.firstOrNull { it.id == id } ?: return "这笔账单已经不在了"
        if (amountCents <= 0L) return "金额必须大于 0"
        if (!Dates.isValid(date)) return "日期格式不对，应为 yyyy-MM-dd"
        val isIncome = old.type == BillType.INCOME

        // 收入：跟着日期换账期，不涉及池
        if (isIncome) {
            val host = periodCovering(date) ?: period ?: return "先创建一个账期"
            repo.updateBill(
                old.copy(
                    periodId = host.id,
                    date = date,
                    amountCents = amountCents,
                    categoryId = categoryId,
                    needType = NeedType.NEED,
                    pool = Pool.BASE,
                    note = note,
                    tags = Tags.normalize(tags),
                    isBreach = false,
                    breachReason = "",
                    periodMismatch = false
                )
            )
            refresh()
            return null
        }

        val host = periods.firstOrNull { it.id == old.periodId } ?: return "找不到这笔账单所属的账期"
        if (date < host.startDate || date > host.endDate) {
            return "日期必须落在账期内（${host.startDate} ~ ${host.endDate}）"
        }

        // 重算必须把这笔自己先摘掉，否则「改小金额」也会被判成又一次破防
        val siblings = runCatching { repo.bills(host.id) }
            .getOrDefault(emptyList())
            .filter { it.id != id && !it.imported && !it.excludedFromPeriod }
        val snap = Budget.snapshot(host, siblings, today)
        val flexBefore = snap.flex.remaining

        val resolved = pool ?: when {
            needType == NeedType.NEED -> Pool.BASE
            forceFromBase -> Pool.BASE
            else -> Pool.FLEX
        }
        val effNeed = if (resolved == Pool.FIXED) NeedType.NEED else needType
        val draft = Bill(
            id = old.id,
            periodId = host.id,
            date = date,
            amountCents = amountCents,
            categoryId = categoryId,
            needType = effNeed,
            pool = resolved
        )
        // 导入的历史账单不参与预算，改了也不该凭空变成破防
        val breach = !old.imported && !old.excludedFromPeriod &&
            Alerts.isBreach(draft, snap, flexBefore)

        repo.updateBill(
            old.copy(
                date = date,
                amountCents = amountCents,
                categoryId = categoryId,
                needType = effNeed,
                pool = resolved,
                note = note,
                tags = Tags.normalize(tags),
                isBreach = breach,
                breachReason = if (breach) Alerts.breachReason(draft, flexBefore) else ""
            )
        )
        refresh()
        return null
    }

    /**
     * 批量修改的字段集合。**null = 这一项不动**，不要用空串表达「不改」——
     * 「把标签清空」和「别碰标签」是两件事，混在一起会让用户改一笔就把标签全抹掉。
     */
    data class BulkEdit(
        val categoryId: String? = null,
        val pool: Pool? = null,
        val tags: String? = null,
        val note: String? = null
    ) {
        val isEmpty: Boolean
            get() = categoryId == null && pool == null && tags == null && note == null
    }

    /**
     * 批量改账单。
     *
     * 与单条改走**同一套重算**：池归属变了就重算这一条的破防标记，
     * 否则用户把十笔「弹性」批量改成「必扣」之后，破防标记还挂着「挪用了伙食费」，
     * 月底汇总里就多出十条不存在的破防。
     *
     * 收入不参与池，只改分类/标签/备注——给它改池是无意义的字段。
     */
    fun bulkUpdate(ids: Collection<String>, edit: BulkEdit): String? {
        if (ids.isEmpty()) return "先选中要改的账单"
        if (edit.isEmpty) return "没有选中任何要改的字段"
        val targets = allBills.filter { it.id in ids }
        if (targets.isEmpty()) return "选中的账单已经不在了"

        var changed = 0
        for (old in targets) {
            val host = periods.firstOrNull { it.id == old.periodId } ?: continue
            val newCategory = edit.categoryId ?: old.categoryId
            val newTags = edit.tags?.let { Tags.normalize(it) } ?: old.tags
            val newNote = edit.note ?: old.note

            if (old.type == BillType.INCOME) {
                repo.updateBill(
                    old.copy(categoryId = newCategory, tags = newTags, note = newNote)
                )
                changed++
                continue
            }

            val newPool = edit.pool ?: old.pool
            val newNeed = when {
                edit.pool == null -> old.needType
                newPool == Pool.FLEX -> NeedType.FLEX
                else -> NeedType.NEED
            }
            // 重算要把自己摘掉：否则「把弹性改成刚需」会拿改之前的池子算一遍破防
            val siblings = runCatching { repo.bills(host.id) }
                .getOrDefault(emptyList())
                .filter { it.id != old.id && !it.imported && !it.excludedFromPeriod }
            val snap = Budget.snapshot(host, siblings, today)
            val flexBefore = snap.flex.remaining
            val draft = old.copy(categoryId = newCategory, needType = newNeed, pool = newPool)
            val breach = !old.imported && !old.excludedFromPeriod &&
                Alerts.isBreach(draft, snap, flexBefore)

            repo.updateBill(
                old.copy(
                    categoryId = newCategory,
                    needType = newNeed,
                    pool = newPool,
                    tags = newTags,
                    note = newNote,
                    isBreach = breach,
                    breachReason = if (breach) Alerts.breachReason(draft, flexBefore) else ""
                )
            )
            changed++
        }
        refresh()
        return if (changed == 0) "没有可改的账单" else null
    }

    /** 历史用过的标签，按出现次数排序——编辑弹窗的「常用」芯片就用它。 */
    fun allTags(): List<String> = allBills
        .flatMap { Tags.list(it.tags) }
        .groupingBy { it }
        .eachCount()
        .entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .map { it.key }
        .take(12)

    fun deleteBill(id: String) {
        repo.deleteBill(id)
        refresh()
    }

    // ---------------- 通知捕获 ----------------

    fun setCaptureEnabled(enabled: Boolean) {
        prefs.captureEnabled = enabled
        refresh()
    }

    fun setA11yEnabled(enabled: Boolean) {
        prefs.a11yEnabled = enabled
        refresh()
    }

    // ---------------- 每日核对提醒 ----------------

    /** 开关 + 立刻重排闹钟。关掉时连已弹出的提醒一起撤掉。 */
    fun setReminderEnabled(enabled: Boolean) {
        prefs.remindEnabled = enabled
        if (enabled) CheckReminder.schedule(appContext, prefs) else CheckReminder.cancel(appContext)
        refresh()
    }

    fun setReminderTime(hour: Int, minute: Int) {
        prefs.remindHour = hour
        prefs.remindMinute = minute
        if (prefs.remindEnabled) CheckReminder.schedule(appContext, prefs)
        refresh()
    }

    /** 设置页「现在提醒一次」：验证通知权限与渠道是否通。 */
    fun remindNow(): Boolean = CheckReminder.notifyNow(appContext, pendingCaptures.size)

    fun reminderLabel(): String =
        com.xm.expense.domain.ReminderPlan.label(remindHour, remindMinute)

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
        type: BillType = BillType.EXPENSE,
        tags: String = "",
        pool: Pool? = null
    ): String? {
        val err = addBill(amountCents, categoryId, needType, date, note, forceFromBase, type, tags, pool)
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

    // ---------------- 公告 / 帮助 ----------------

    /** 打开一篇公告/帮助时标记已读，抽屉上的未读徽标随之消失。 */
    fun markDocRead(id: String) {
        if (documents.firstOrNull { it.id == id }?.isRead == true) return
        runCatching { repo.markDocRead(id) }
        refresh()
    }

    fun announcement(): DocPage? = documents.firstOrNull { it.kind == DocKind.ANNOUNCEMENT }

    fun helps(): List<DocPage> = documents.filter { it.kind == DocKind.HELP }

    // ---------------- 账户与负债 ----------------

    /** 负债账户（花呗等），「待还」只统计这些。 */
    val liabilityAccounts: List<Account>
        get() = accounts.filter { it.kind == AccountKind.LIABILITY && !it.archived }

    /** 某负债账户当前欠款；允许为负（多还了），界面如实显示。 */
    fun debtOf(account: Account): Long = Ledger.debtOf(account, allBills, repayments)

    /** 全部负债合计。 */
    fun totalDebt(): Long = Ledger.totalDebt(accounts, allBills, repayments)

    fun money(cents: Long): String = Money.formatYuan(cents)

    // ---------------- 导入账单 ----------------

    /** 记住导入时「保留 0 元流水」的选择，下次打开弹窗还是它。 */
    fun rememberKeepZeroImports(value: Boolean) {
        prefs.keepZeroImports = value
        keepZeroImports = value
    }

    /** 小米超级岛开关：关掉只是不发焦点参数，普通通知照常。 */
    fun applyIslandEnabled(value: Boolean) {
        prefs.islandEnabled = value
        islandEnabled = value
    }

    /**
     * 解析导入文件。纯函数，不写库；失败抛 [BillImporter.ImportException]。
     * 密码为空时遇到加密包会抛异常，UI 据此提示用户填密码。
     */    fun parseImport(
        fileName: String,
        bytes: ByteArray,
        password: String,
        keepZeroAmount: Boolean = prefs.keepZeroImports
    ): BillImporter.Result =
        BillImporter.parse(fileName, bytes, password, keepZeroAmount)

    /**
     * 把解析好的账单写进账本。
     *
     * @param countInBudget 是否让这些账单参与三池预算。默认 false：
     *   导入的是历史事实，不该把本期基础池瞬间吃穿。
     * @return 失败原因；null = 成功
     */
    fun importBills(rows: List<BillImporter.Row>, countInBudget: Boolean): String? {
        if (rows.isEmpty()) return "没有可导入的账单"
        val cur = period ?: return "先创建一个账期，导入的账单需要挂在一个账期上"

        val bills = rows.map { r ->
            // 优先挂到覆盖该日期的账期；没有就挂当前账期（bills 表有外键，不能悬空）
            val host = periodCovering(r.date) ?: cur
            Bill(
                id = "b-${java.util.UUID.randomUUID()}",
                periodId = host.id,
                date = r.date,
                amountCents = r.amountCents,
                categoryId = r.categoryId,
                type = r.type,
                needType = r.needType,
                pool = if (r.type == BillType.INCOME) Pool.BASE
                else if (r.needType == NeedType.NEED) Pool.BASE else Pool.FLEX,
                note = r.note,
                isBreach = false,
                breachReason = "",
                imported = !countInBudget
            )
        }
        runCatching { repo.insertBills(bills) }
            .onFailure { return "写入失败：${it.message}" }
        refresh()
        return null
    }

    // ---------------- 故障报告 ----------------

    /** 结构健康度：只给数量，不给金额与明细。 */
    fun healthStats(): Map<String, String> = linkedMapOf(
        "账期数" to "${periods.size}",
        "异常账期数" to "${brokenPeriods.size}",
        "账单总数" to "${allBills.size}",
        "导入账单数" to "${allBills.count { it.imported }}",
        "意向数" to "${intents.size}",
        "待确认捕获" to "${pendingCaptures.size}",
        "必扣条目数" to "${fixedItems.size}",
        "当前账期" to (period?.let { "${it.startDate} ~ ${it.endDate}" } ?: "无")
    )
}
