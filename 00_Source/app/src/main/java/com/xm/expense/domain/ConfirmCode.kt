package com.xm.expense.domain

import kotlin.random.Random

/**
 * 高危操作的「手抄随机数」校验。
 *
 * 为什么不用「再点一次确认」：连点两下确认是肌肉记忆，手滑时照样能过。
 * 要求把屏幕上的 6 位数字敲进输入框，任何「顺手点一下」都过不去——
 * 这是专门为批量修改这类「一次动几十条账」的操作设的门槛。
 *
 * 放在 domain 里是为了能脱离界面测：生成与比对都是纯函数。
 */
object ConfirmCode {

    /** 位数。6 位足够拦住误触，又不至于让人烦。 */
    const val DIGITS = 6

    private const val MIN = 100_000
    private const val RANGE = 900_000

    /** 生成一个 6 位码（不含前导零，保证屏幕上就是 6 个字符）。 */
    fun generate(random: Random = Random.Default): String =
        (MIN + random.nextInt(RANGE)).toString()

    /**
     * 比对用户输入。
     *
     * 容忍前后空格与中间空格（有些输入法会自动分词），其余必须逐位相等。
     * 空输入一律不通过。
     */
    fun matches(input: String, expected: String): Boolean {
        val a = input.filter { !it.isWhitespace() }
        val b = expected.filter { !it.isWhitespace() }
        if (a.isEmpty() || b.isEmpty()) return false
        return a == b
    }

    /** 校验输入格式是否「看起来像」一个码：只用来提前禁用按钮，不参与安全判定。 */
    fun isWellFormed(input: String): Boolean {
        val a = input.filter { !it.isWhitespace() }
        return a.length == DIGITS && a.all { it in '0'..'9' }
    }
}
