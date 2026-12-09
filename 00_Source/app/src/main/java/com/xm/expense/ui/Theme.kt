package com.xm.expense.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 视觉方向：纸 + 墨，克制版（v0.17）；v0.27 起多主题，颜色从这里读当前生效的那套。
 *
 * v0.16 及以前叫「粗野主义」：2dp 纯黑边框把每张卡、每个按钮都框起来。单个卡片看是有性格的，
 * 但设置页那种「卡里套卡、每个按钮都描一圈黑」的密度下，黑线会连成一张网——用户的反馈是
 * 「看着难受、一股无名火」。原因很具体：**所有元素边框粗细相同、颜色相同，视线找不到主次**。
 *
 * v0.17 只做一件事：把「线」的权重降到最低，让**字重与字号**承担层级。
 *  - 卡片：白底 + 1dp 极淡线 + 16dp 圆角，只负责「这是一组」，不抢戏；
 *  - 主按钮：唯一实心墨块，全页只有一个焦点；
 *  - 次按钮：浅灰底、无边框，从「框」降为「面」；
 *  - 分隔/进度槽：浅到几乎看不见的底色，不再用黑线画。
 *
 * 数字仍然一律等宽：记账应用最怕数字看不清，扫一眼要能比大小。
 */
object Palette {
    /**
     * v0.27 起，这里是**只读视图**，真正的值来自 [ThemeState.app]。
     *
     * 为什么不是「改成语义上更正确的 CompositionLocal」：`Palette.Xxx` 在界面里
     * 被上百处引用，改读取方式要动上百个调用点，而这上百处里没有一处会因此变清楚。
     * 改成 getter 后，调用点一个字都不用动，换主题却已经全局生效——
     * 代价只是这些属性不再是编译期常量，不能用在 `const` 场景（本来也没有）。
     */
    private val t: Tone get() = ThemeState.app.tone

    /** 页面底色。比卡片深一档，卡片才浮得出来。 */
    val Paper: Color get() = t.paper

    /** 卡片面。 */
    val Card: Color get() = t.card

    /** 下沉面：输入框、次级按钮、芯片、进度槽。 */
    val Sunken: Color get() = t.sunken

    val Ink: Color get() = t.ink

    /** 说明文字。比正文浅一档，但保证在纸底上仍有对比度。 */
    val Muted: Color get() = t.muted

    /** 线：只做 1dp 结构线。名字被几十处引用，改值比改名安全。 */
    val Line: Color get() = t.line

    /** 固定必扣池：灰。它已经承诺出去了，不参与日常。 */
    val Fixed: Color get() = t.fixed

    /** 基础生存池。吃饭通勤，红线。 */
    val Base: Color get() = t.base

    /** 弹性快乐池。独立开关。 */
    val Flex: Color get() = t.flex

    /**
     * 弹性享乐池。
     *
     * 必须和 Flex（日常弹性）在色相上明确分开——这两个池子一个「随手花」、
     * 一个「只能最后花」，用同一个颜色会让用户以为它们是一个池子。
     */
    val Pleasure: Color get() = t.pleasure

    /** 语义色：只在表达状态时出现。 */
    val Yellow: Color get() = t.yellow
    val Orange: Color get() = t.orange
    val Red: Color get() = t.red

    /** 主操作色：只给悬浮「+」和「今」、以及选中态用。 */
    val Accent: Color get() = t.accent

    /** 收入绿：与支出（墨色）区分，只在收支对照时出现。 */
    val Income: Color get() = t.income
}

/**
 * 圆角三档。
 *
 * 只有三档是有意的：卡片、控件、芯片各一档，任何地方要圆角都从这里取，
 * 不再出现 2dp / 3dp / 4dp / 13dp 混着用的情况（那正是「排版像散装」的来源）。
 */
object Radius {
    val card = 16.dp
    val control = 12.dp
    val chip = 8.dp

    val cardShape = RoundedCornerShape(card)
    val controlShape = RoundedCornerShape(control)
    val chipShape = RoundedCornerShape(chip)
}

/** 间距刻度：组与组 20、组内块与块 12、行内 6。 */
object Space {
    val group = 20.dp
    val block = 12.dp
    val row = 6.dp
}

/**
 * 配色方案由当前主题现算（v0.27）。
 *
 * 之前是一个 `private val Scheme`（编译期常量）。主题一多就不能再固定：
 * 深色的「夜航」必须走 `darkColorScheme`，否则 Material 的默认可见性判断
 * （比如 OutlinedTextField 的描边、Dialog 的遮罩）会按浅色算，深色下直接糊掉。
 */
private val currentScheme: ColorScheme
    get() {
        val t = ThemeState.app.tone
        return if (t.dark) {
            darkColorScheme(
                primary = t.ink,
                onPrimary = t.card,
                secondary = t.base,
                onSecondary = t.card,
                background = t.paper,
                onBackground = t.ink,
                surface = t.card,
                onSurface = t.ink,
                error = t.red,
                onError = t.card
            )
        } else {
            lightColorScheme(
                primary = t.ink,
                onPrimary = t.card,
                secondary = t.base,
                onSecondary = t.card,
                background = t.paper,
                onBackground = t.ink,
                surface = t.card,
                onSurface = t.ink,
                error = t.red,
                onError = t.card
            )
        }
    }

/** 金额一律等宽：等宽字体下每一位数字等宽，扫视时能直接比大小。 */
val MoneyStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Bold,
    fontSize = 28.sp
)

val MoneySmall = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Medium,
    fontSize = 15.sp
)

val LabelStyle = TextStyle(
    fontWeight = FontWeight.Medium,
    fontSize = 12.sp,
    lineHeight = 17.sp,
    letterSpacing = 0.3.sp
)

/** 分组标题：13sp、比正文重一档——分组靠它划分，不再靠外框。 */
val SectionStyle = TextStyle(
    fontWeight = FontWeight.Bold,
    fontSize = 13.sp,
    letterSpacing = 0.4.sp
)

/** 说明文字：13sp / 1.45 行高。设置页里大多数「看着累」是行高太挤造成的。 */
val HintStyle = TextStyle(
    fontSize = 13.sp,
    lineHeight = 19.sp
)

private val AppTypography = Typography(
    titleLarge = TextStyle(fontWeight = FontWeight.Black, fontSize = 24.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.Bold, fontSize = 18.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 14.sp)
)

@Composable
fun XMExpenseTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = currentScheme,
        typography = AppTypography,
        content = content
    )
}
