package com.xm.expense.domain

/**
 * 金额工具：全链路用「整数分」，禁止 float / double。
 *
 * 为什么：0.1 + 0.2 = 0.30000000000000004。记账应用里一旦出现浮点金额，
 * 汇总、余额、导出三处就会互相差一分钱，用户会认为账本是坏的。
 * 解析也走字符串而不是 toDouble()，避免输入 "12.345" 被静默截断成 12.34。
 */
object Money {

    /** 输入里允许出现的字符：数字与一个小数点。 */
    private val VALID = Regex("""^\d+(\.\d{1,2})?$""")

    /**
     * 把用户输入的元字符串解析成整数分。
     * 只接受最多两位小数（"12" / "12.5" / "12.50"），其余一律返回 null 由调用方提示。
     * 负数不接受：记账金额恒为正，方向由收支类型决定。
     */
    fun parseYuan(input: String): Long? {
        val s = input.trim()
        if (!VALID.matches(s)) return null
        val parts = s.split('.')
        val yuan = parts[0].toLongOrNull() ?: return null
        val frac = if (parts.size > 1) parts[1].padEnd(2, '0') else "00"
        val cents = frac.toLongOrNull() ?: return null
        return yuan * 100 + cents
    }

    /** 分 → "12.50"（不带符号、不带千分位），用于输入框回填与导出。 */
    fun toPlain(cents: Long): String {
        val abs = kotlin.math.abs(cents)
        return "${if (cents < 0) "-" else ""}${abs / 100}.${(abs % 100).toString().padStart(2, '0')}"
    }

    /** 分 → "1,234.50"，用于界面展示。 */
    fun format(cents: Long): String {
        val plain = toPlain(kotlin.math.abs(cents))
        val dot = plain.indexOf('.')
        val intPart = plain.substring(0, dot)
        val frac = plain.substring(dot)
        val sb = StringBuilder()
        for ((i, c) in intPart.withIndex()) {
            if (i > 0 && (intPart.length - i) % 3 == 0) sb.append(',')
            sb.append(c)
        }
        return (if (cents < 0) "-" else "") + sb + frac
    }

    /** 分 → "¥1,234.50"；负数为 "-¥3.20"（符号在货币符号之前）。 */
    fun formatYuan(cents: Long): String =
        if (cents < 0) "-¥" + format(-cents) else "¥" + format(cents)
}
