package com.xm.expense.domain

/** 三个池子。账期一到账就按这个切分，互不挪用。 */
enum class Pool {
    /** 固定必扣池：确定要花的钱（房租、话费、还款），到账先预留，不参与日常日均。 */
    FIXED,

    /** 基础生存池：吃饭、通勤等刚需。唯一参与「日均」计算的池子，红线。 */
    BASE,

    /** 弹性快乐池：网购、聚餐、加餐。独立总额、不摊日均，花光即禁此类消费。 */
    FLEX
}

/**
 * 刚需 / 弹性标记。
 *
 * 这是整套规则的基石：红色拦截、强制走弹性池、破防打标签全都依赖它。
 * 注意 **分类 ≠ 刚需属性**：加餐、聚餐按分类是餐饮，但按定义属于弹性。
 * 所以分类只给默认值，每笔账单都能单独改。
 */
enum class NeedType { NEED, FLEX }

enum class BillType { EXPENSE, INCOME }

/**
 * 账期：一次生活费到账日 → 下次到账日。
 *
 * 不用自然月：生活费不一定 1 号到账。汇总、破防统计、日均全部按账期算，
 * 否则「到下次发钱前」和「月底汇总」两套周期会对不上。
 */
data class Period(
    val id: String,
    val name: String,
    /** yyyy-MM-dd，含 */
    val startDate: String,
    /** yyyy-MM-dd，含（即下次到账日的前一天或当天，由用户填） */
    val endDate: String,
    /** 到账总额（分） */
    val incomeCents: Long,
    /** 固定必扣池预留（分） */
    val fixedCents: Long,
    /** 基础生存池（分） */
    val baseCents: Long,
    /** 弹性快乐池（分） */
    val flexCents: Long,
    /** 保底吃饭线（分/天），可配置，默认 2500 = 25 元/天 */
    val floorDailyCents: Long = 2500L,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
) {
    /** 三池合计不得超过到账总额。 */
    val allocated: Long get() = fixedCents + baseCents + flexCents

    /** 未分配余额（到账 - 三池）。允许 > 0（留作机动），不允许 < 0。 */
    val unallocated: Long get() = incomeCents - allocated

    fun isValid(): Boolean =
        incomeCents > 0 && fixedCents >= 0 && baseCents >= 0 && flexCents >= 0 &&
            allocated <= incomeCents && floorDailyCents > 0 && endDate > startDate
}

/** 一笔账单。 */
data class Bill(
    val id: String,
    val periodId: String,
    /** 账单发生日 yyyy-MM-dd（统计按这个归因，不是录入时间） */
    val date: String,
    val amountCents: Long,
    val categoryId: String,
    val type: BillType = BillType.EXPENSE,
    /** 刚需 / 弹性，逐笔可改 */
    val needType: NeedType = NeedType.NEED,
    /** 实际从哪个池扣 */
    val pool: Pool = Pool.BASE,
    val note: String = "",
    /** 是否为「打破预算事件」：非刚需击穿预算时自动打标 */
    val isBreach: Boolean = false,
    val breachReason: String = "",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

/** 分类只提供刚需/弹性的默认值，不决定最终归属。 */
data class Category(
    val id: String,
    val name: String,
    val defaultNeed: NeedType,
    val sortOrder: Int = 0
)

enum class IntentStatus { PENDING, CONVERTED, DROPPED }

/** 通知捕获到的收支方向。 */
enum class CaptureKind { EXPENSE, INCOME, REFUND }

enum class CaptureStatus { PENDING, ACCEPTED, IGNORED }

/**
 * 从支付通知里捕获到的一条「待确认」消费。
 *
 * 关键设计：**捕获不等于记账**。
 * 三池模型要求每笔都明确「刚需 / 弹性」，而通知里只有金额和商户，判不出来。
 * 所以通知只落这张待确认表，由用户点确认、选分类和刚需/弹性之后才真正入账。
 *
 * 隐私：只存金额、商户、时间、来源和通知标题，**不存通知全文**，也不联网。
 */
data class Capture(
    val id: String,
    /** 去重指纹：来源包名 + 金额 + 方向 + 商户 */
    val fingerprint: String,
    /** 来源中文名：微信支付 / 支付宝 / 云闪付 */
    val source: String,
    val packageName: String,
    val amountCents: Long,
    val merchant: String = "",
    /** 消费发生日 yyyy-MM-dd（取通知时间） */
    val date: String,
    val capturedAt: Long,
    val kind: CaptureKind = CaptureKind.EXPENSE,
    val title: String = "",
    val status: CaptureStatus = CaptureStatus.PENDING
)

/**
 * 延迟支付缓冲：想买的东西先标记意向，延后到下一个账期扣款。
 *
 * 不占本期基础生活费——这是它存在的全部意义。
 * 约束：targetPeriodId 必须是未来的账期，否则等于本期提前扣款。
 */
data class IntentItem(
    val id: String,
    val title: String,
    val amountCents: Long,
    val categoryId: String = "",
    val createdPeriodId: String,
    /** 计划扣款的账期；空 = 尚未指定 */
    val targetPeriodId: String = "",
    val status: IntentStatus = IntentStatus.PENDING,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

/** 默认分类：id → (名称, 默认刚需/弹性)。 */
object DefaultCategories {
    val SEED: List<Category> = listOf(
        Category("c_meal", "三餐", NeedType.NEED, 0),
        Category("c_commute", "通勤", NeedType.NEED, 1),
        Category("c_daily", "日用", NeedType.NEED, 2),
        Category("c_study", "学习", NeedType.NEED, 3),
        Category("c_phone", "话费", NeedType.NEED, 4),
        Category("c_shop", "网购", NeedType.FLEX, 5),
        Category("c_dine", "聚餐", NeedType.FLEX, 6),
        Category("c_snack", "加餐", NeedType.FLEX, 7),
        Category("c_fun", "娱乐", NeedType.FLEX, 8),
        Category("c_cloth", "服饰", NeedType.FLEX, 9),
        Category("c_other", "其他", NeedType.FLEX, 10)
    )

    fun name(id: String): String = SEED.firstOrNull { it.id == id }?.name ?: "未分类"
}

/** 日期工具：全部基于 yyyy-MM-dd 字符串，零时区风险。 */
object Dates {
    private val FORMAT = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd")

    fun today(): String = java.time.LocalDate.now().format(FORMAT)

    fun parse(date: String): java.time.LocalDate = java.time.LocalDate.parse(date, FORMAT)

    fun format(date: java.time.LocalDate): String = date.format(FORMAT)

    /** 含首尾的天数。 */
    fun daysInclusive(start: String, end: String): Int =
        (java.time.temporal.ChronoUnit.DAYS.between(parse(start), parse(end)) + 1).toInt()

    fun plusDays(date: String, days: Int): String = format(parse(date).plusDays(days.toLong()))

    fun isBefore(a: String, b: String): Boolean = a < b

    /** 毫秒时间戳 → 本地时区的 yyyy-MM-dd。通知捕获按通知时间归因。 */
    fun fromEpochMillis(ms: Long): String =
        java.time.Instant.ofEpochMilli(ms)
            .atZone(java.time.ZoneId.systemDefault())
            .toLocalDate()
            .format(FORMAT)
}
