package com.xm.expense.data

import com.xm.expense.domain.Bill
import com.xm.expense.domain.DefaultCategories
import com.xm.expense.domain.IntentItem
import com.xm.expense.domain.Money
import com.xm.expense.domain.Period

/**
 * 离线导出：这是本应用唯一的数据携带方式（没有云同步、没有换机迁移）。
 *
 * JSON 是「可回灌」的完整备份；CSV 是给 Excel / 记账软件看的流水。
 * 金额在 JSON 里存整数分（保真），在 CSV 里写元（人读）。
 */
object Export {

    const val FORMAT_VERSION = 1

    /** 完整备份（可导入）。金额一律整数分。 */
    fun toJson(
        periods: List<Period>,
        bills: List<Bill>,
        intents: List<IntentItem>,
        exportedAt: Long = System.currentTimeMillis()
    ): String {
        val sb = StringBuilder()
        sb.append("{\n")
        sb.append("  \"format\": \"xm-expense-backup\",\n")
        sb.append("  \"formatVersion\": ").append(FORMAT_VERSION).append(",\n")
        sb.append("  \"exportedAt\": ").append(exportedAt).append(",\n")

        sb.append("  \"periods\": [\n")
        periods.forEachIndexed { i, p ->
            sb.append("    {")
            sb.append("\"id\":\"").append(esc(p.id)).append("\",")
            sb.append("\"name\":\"").append(esc(p.name)).append("\",")
            sb.append("\"startDate\":\"").append(p.startDate).append("\",")
            sb.append("\"endDate\":\"").append(p.endDate).append("\",")
            sb.append("\"incomeCents\":").append(p.incomeCents).append(",")
            sb.append("\"fixedCents\":").append(p.fixedCents).append(",")
            sb.append("\"baseCents\":").append(p.baseCents).append(",")
            // v0.8 拆池：两个新字段。`flexCents` 仍然写日常弹性池的值，
            // 让只认旧字段的外部解析器（表格模板、自己写的脚本）不至于读到空。
            sb.append("\"dailyCents\":").append(p.dailyCents).append(",")
            sb.append("\"pleasureCents\":").append(p.pleasureCents).append(",")
            sb.append("\"flexCents\":").append(p.dailyCents).append(",")
            sb.append("\"floorDailyCents\":").append(p.floorDailyCents).append(",")
            sb.append("\"mealTargetDailyCents\":").append(p.mealTargetDailyCents)
            sb.append("}")
            if (i != periods.lastIndex) sb.append(",")
            sb.append("\n")
        }
        sb.append("  ],\n")

        sb.append("  \"bills\": [\n")
        bills.forEachIndexed { i, b ->
            sb.append("    {")
            sb.append("\"id\":\"").append(esc(b.id)).append("\",")
            sb.append("\"periodId\":\"").append(esc(b.periodId)).append("\",")
            sb.append("\"date\":\"").append(b.date).append("\",")
            sb.append("\"amountCents\":").append(b.amountCents).append(",")
            sb.append("\"categoryId\":\"").append(esc(b.categoryId)).append("\",")
            sb.append("\"type\":\"").append(b.type.name).append("\",")
            sb.append("\"needType\":\"").append(b.needType.name).append("\",")
            sb.append("\"pool\":\"").append(b.pool.name).append("\",")
            sb.append("\"note\":\"").append(esc(b.note)).append("\",")
            sb.append("\"tags\":\"").append(esc(b.tags)).append("\",")
            sb.append("\"isBreach\":").append(b.isBreach).append(",")
            sb.append("\"breachReason\":\"").append(esc(b.breachReason)).append("\",")
            // v0.8：不计入本账期 + 花呗挂账 + 退款关联。
            // 这三样都是「导出必须有」的——备份是用户唯一的换机路径，
            // 少了任何一位，恢复出来的账本就跟原来不是同一本。
            sb.append("\"excludedFromPeriod\":").append(b.excludedFromPeriod).append(",")
            sb.append("\"excludeReason\":\"").append(esc(b.excludeReason)).append("\",")
            sb.append("\"accountId\":\"").append(esc(b.accountId)).append("\",")
            sb.append("\"settleStatus\":\"").append(b.settleStatus.name).append("\",")
            sb.append("\"refundOfBillId\":\"").append(esc(b.refundOfBillId)).append("\"")
            sb.append("}")
            if (i != bills.lastIndex) sb.append(",")
            sb.append("\n")
        }
        sb.append("  ],\n")

        sb.append("  \"intents\": [\n")
        intents.forEachIndexed { i, it ->
            sb.append("    {")
            sb.append("\"id\":\"").append(esc(it.id)).append("\",")
            sb.append("\"title\":\"").append(esc(it.title)).append("\",")
            sb.append("\"amountCents\":").append(it.amountCents).append(",")
            sb.append("\"categoryId\":\"").append(esc(it.categoryId)).append("\",")
            sb.append("\"createdPeriodId\":\"").append(esc(it.createdPeriodId)).append("\",")
            sb.append("\"targetPeriodId\":\"").append(esc(it.targetPeriodId)).append("\",")
            sb.append("\"status\":\"").append(it.status.name).append("\"")
            sb.append("}")
            if (i != intents.lastIndex) sb.append(",")
            sb.append("\n")
        }
        sb.append("  ]\n")
        sb.append("}\n")
        return sb.toString()
    }

    /** 流水 CSV：UTF-8 BOM 开头，Excel 直接双击不乱码。 */
    fun toCsv(periods: List<Period>, bills: List<Bill>): String {
        val nameOf = periods.associate { it.id to it.name }
        val sb = StringBuilder()
        sb.append('\uFEFF')
        sb.append(
            "账期,日期,类型,分类,金额(元),刚需/弹性,扣款池," +
                "不计入本账期,排除原因,付款账户,结算状态,退款原单,是否破防,破防原因,备注,标签\n"
        )
        for (b in bills) {
            sb.append(csv(nameOf[b.periodId] ?: "")).append(',')
            sb.append(b.date).append(',')
            sb.append(typeLabel(b.type.name)).append(',')
            sb.append(csv(DefaultCategories.name(b.categoryId))).append(',')
            sb.append(Money.toPlain(b.amountCents)).append(',')
            sb.append(if (b.needType.name == "NEED") "刚需" else "弹性").append(',')
            sb.append(poolLabel(b.pool.name)).append(',')
            sb.append(if (b.excludedFromPeriod) "是" else "否").append(',')
            sb.append(csv(b.excludeReason)).append(',')
            sb.append(csv(b.accountId)).append(',')
            sb.append(if (b.settleStatus == com.xm.expense.domain.SettleStatus.PENDING) "未结算" else "已结算")
            sb.append(',')
            sb.append(csv(b.refundOfBillId)).append(',')
            sb.append(if (b.isBreach) "是" else "否").append(',')
            sb.append(csv(b.breachReason)).append(',')
            sb.append(csv(b.note)).append(',')
            sb.append(csv(b.tags)).append('\n')
        }
        return sb.toString()
    }

    private fun typeLabel(type: String) = when (type) {
        "INCOME" -> "收入"
        "REFUND" -> "退款"
        else -> "支出"
    }

    private fun poolLabel(pool: String) = when (pool) {
        "FIXED" -> "固定必扣池"
        "BASE" -> "基础生存池"
        "DAILY" -> "日常弹性池"
        "PLEASURE" -> "弹性享乐池"
        // 旧值兜底：手改过库、或从旧版本导出的 CSV 里可能还有这个
        "FLEX" -> "日常弹性池"
        else -> pool
    }

    private fun csv(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' }) {
            "\"" + s.replace("\"", "\"\"") + "\""
        } else s

    private fun esc(s: String): String = buildString {
        for (c in s) when (c) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> append(c)
        }
    }
}
