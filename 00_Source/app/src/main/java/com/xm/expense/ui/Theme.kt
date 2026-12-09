package com.xm.expense.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 视觉方向：纸 + 墨，克制版（v0.17）。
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
    /** 暖白纸底。比卡片深一档，卡片才能「浮」出来而不需要描边。 */
    val Paper = Color(0xFFF3F0E9)

    /** 卡片面：纯白。 */
    val Card = Color(0xFFFFFFFF)

    /** 下沉面：输入框、次级按钮、芯片、进度槽。 */
    val Sunken = Color(0xFFEDE9DF)

    val Ink = Color(0xFF1B1A17)

    /** 说明文字。比正文浅一档，但保证在纸底上仍有对比度。 */
    val Muted = Color(0xFF7B766B)

    /**
     * 线：**只做 1dp 结构线**，不再是 2dp 黑框。
     *
     * 这个名字被几十处引用，改值比改名安全；语义已从「黑框」变成「细分割」。
     */
    val Line = Color(0xFFE3DCCD)

    /** 固定必扣池：灰。它已经承诺出去了，不参与日常。 */
    val Fixed = Color(0xFF8C8A85)

    /** 基础生存池：蓝。吃饭通勤，红线。 */
    val Base = Color(0xFF3E6E8E)

    /** 弹性快乐池：琥珀。独立开关。 */
    val Flex = Color(0xFFE5653A)

    /**
     * 弹性享乐池：深紫。
     *
     * 必须和 Flex（日常弹性）在色相上明确分开——这两个池子一个「随手花」、
     * 一个「只能最后花」，用同一个颜色会让用户以为它们是一个池子。
     */
    val Pleasure = Color(0xFF7A5AA8)

    /** 语义色：只在表达状态时出现。 */
    val Yellow = Color(0xFFC8891B)
    val Orange = Color(0xFFD9722B)
    val Red = Color(0xFFB3261E)

    /** 主操作蓝：只给悬浮「+」和「今」用。全应用唯一的饱和色按钮。 */
    val Accent = Color(0xFF2B6FE0)

    /** 收入绿：与支出（墨色）区分，只在收支对照时出现。 */
    val Income = Color(0xFF2F7D5B)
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

private val Scheme = lightColorScheme(
    primary = Palette.Ink,
    onPrimary = Palette.Card,
    secondary = Palette.Base,
    onSecondary = Palette.Card,
    background = Palette.Paper,
    onBackground = Palette.Ink,
    surface = Palette.Card,
    onSurface = Palette.Ink,
    error = Palette.Red,
    onError = Palette.Card
)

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
        colorScheme = Scheme,
        typography = AppTypography,
        content = content
    )
}
