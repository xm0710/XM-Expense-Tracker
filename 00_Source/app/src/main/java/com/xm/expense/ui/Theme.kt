package com.xm.expense.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * 视觉方向：工业实用 + 一点粗野主义。
 * 暖白纸底、裸露粗边框、等宽数字——记账应用最怕数字看不清，
 * 所以所有金额一律等宽对齐，扫一眼就能比大小。
 */
object Palette {
    val Paper = Color(0xFFF7F5F0)
    val Card = Color(0xFFFFFDFA)
    val Ink = Color(0xFF1C1B19)
    val Muted = Color(0xFF6E6B66)
    val Line = Color(0xFF1C1B19)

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

private val Scheme = lightColorScheme(
    primary = Palette.Ink,
    onPrimary = Palette.Paper,
    secondary = Palette.Base,
    onSecondary = Palette.Paper,
    background = Palette.Paper,
    onBackground = Palette.Ink,
    surface = Palette.Card,
    onSurface = Palette.Ink,
    error = Palette.Red,
    onError = Palette.Paper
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
    letterSpacing = 0.5.sp
)

private val AppTypography = Typography(
    titleLarge = TextStyle(fontWeight = FontWeight.Black, fontSize = 24.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.Bold, fontSize = 18.sp),
    bodyLarge = TextStyle(fontSize = 16.sp),
    bodyMedium = TextStyle(fontSize = 14.sp),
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
