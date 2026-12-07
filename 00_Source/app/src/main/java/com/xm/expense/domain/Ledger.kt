package com.xm.expense.domain

/**
 * 账户与欠款的纯计算层。
 *
 * 为什么单拎出来：花呗这类负债账户是整个账本里最容易算错的一块——
 * 「本期花了 456，为什么显示欠了 165.83」这种问题一旦出现，用户就不再信这个 App 了。
 * 所以这层不碰数据库、不碰界面，只做算术，能被单元测试钉死。
 *
 * 本版边界（诚实写在这）：
 *  - 只算**负债账户欠款**，不算资产账户余额。资产余额需要「还款来源账户」才闭合，
 *    而这轮没有转账 UI，先不做，免得显示一个错的数。
 *  - 还款只冲减负债，不影响任何收入/支出统计。
 */
object Ledger {

    /** 某账户的未结算消费合计（欠款的本期新增部分）。 */
    fun pendingOf(bills: List<Bill>, accountId: String): Long {
        if (accountId.isBlank()) return 0L
        return bills.asSequence()
            .filter { it.accountId == accountId }
            .filter { it.type == BillType.EXPENSE }
            .filter { it.settleStatus == SettleStatus.PENDING }
            // 注意：**不过滤 excluded**。报销的是账，欠的钱照样要还。
            .sumOf { it.amountCents }
    }

    /** 某账户已还合计。 */
    fun repaidOf(repayments: List<Repayment>, accountId: String): Long =
        repayments.filter { it.accountId == accountId }.sumOf { it.amountCents }

    /**
     * 负债账户当前欠款 = 期初欠款 + 未结算消费 − 已还。
     *
     * 允许为负：多还了就是负的，界面要如实显示「多还 ¥x」，不能悄悄抹成 0。
     */
    fun debtOf(account: Account, bills: List<Bill>, repayments: List<Repayment>): Long =
        account.initialCents + pendingOf(bills, account.id) - repaidOf(repayments, account.id)

    /** 全部负债账户欠款合计（首页/账本页的「待还」）。 */
    fun totalDebt(accounts: List<Account>, bills: List<Bill>, repayments: List<Repayment>): Long =
        accounts.filter { it.kind == AccountKind.LIABILITY && !it.archived }
            .sumOf { debtOf(it, bills, repayments) }

    /**
     * 一次还款会冲掉多少：还款日（含）之前、该账户所有 PENDING 支出。
     *
     * 与 `Repository.insertRepayment` 里的 SQL 保持**同一口径**——
     * 预览里显示的「将结算 4 笔 ¥165.83」必须和落库结果一模一样。
     */
    fun willSettleOn(bills: List<Bill>, accountId: String, onDate: String): List<Bill> =
        bills.filter {
            it.accountId == accountId &&
                it.type == BillType.EXPENSE &&
                it.settleStatus == SettleStatus.PENDING &&
                it.date <= onDate
        }

    /**
     * 还款差额说明。
     *
     * 差额不为 0 是常态，不该报错：只还最低、含分期手续费、补上期尾款都会差。
     * 但**绝不能摊回消费**——摊回去就等于改写了历史消费金额。
     */
    fun diffHint(amountCents: Long, settledCents: Long): String {
        val diff = amountCents - settledCents
        return when {
            diff == 0L -> "与待结算消费合计一致"
            diff > 0L -> "多还 ${Money.formatYuan(diff)}（可能是上期尾款或手续费）"
            else -> "少还 ${Money.formatYuan(-diff)}（只还了最低，剩余仍挂账）"
        }
    }
}
