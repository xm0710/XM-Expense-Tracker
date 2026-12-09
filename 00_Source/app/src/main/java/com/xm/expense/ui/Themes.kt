package com.xm.expense.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/**
 * 一套配色（v0.27）。
 *
 * 为什么把 14 个色做成一个数据类，而不是每套主题写一个 object：
 * 界面里 `Palette.Xxx` 被上百处引用，换主题必须是「换一整套值」而不是「换几个常量」。
 * 有了 [Tone]，切换就是一次赋值，所有取值点自动跟着变。
 */
data class Tone(
    /** 页面底色。比卡片深一档，卡片才浮得出来。 */
    val paper: Color,
    /** 卡片面。 */
    val card: Color,
    /** 下沉面：输入框、次级按钮、芯片、进度槽。 */
    val sunken: Color,
    /** 正文与主数字。 */
    val ink: Color,
    /** 说明文字。 */
    val muted: Color,
    /** 1dp 结构线。 */
    val line: Color,
    val fixed: Color,
    val base: Color,
    val flex: Color,
    val pleasure: Color,
    val yellow: Color,
    val orange: Color,
    val red: Color,
    /** 主操作色：悬浮「+」、选中态。全应用唯一的高饱和按钮色。 */
    val accent: Color,
    val income: Color,
    /** 深色主题 = true：系统栏与卡片阴影走另一套判断。 */
    val dark: Boolean = false
)

/**
 * APP 主题（v0.27）。
 *
 * 取值原则：**先对齐小米那套视觉，再保留原来那点纸墨气**。
 *  - 澎湃蓝 / 小米橙 / 青竹：对应 HyperOS 的三种系统强调色，白卡 + 浅灰底 + 单一高饱和主色；
 *  - 纸墨：v0.17 以来的原样，升级上来的用户什么都不用做，看上去跟以前一模一样；
 *  - 夜航：整套深色，不是「深色模式凑合」，是按深色重新挑的对比度。
 *
 * 主题只换颜色，不换字号与间距——那两样是排版骨架，跟着主题抖动只会让每套都难看。
 */
enum class AppTheme(
    val id: String,
    val label: String,
    val desc: String,
    val tone: Tone
) {
    PAPER(
        "paper", "纸墨", "v0.17 以来的原样，暖白纸 + 墨字",
        Tone(
            paper = Color(0xFFF3F0E9), card = Color(0xFFFFFFFF), sunken = Color(0xFFEDE9DF),
            ink = Color(0xFF1B1A17), muted = Color(0xFF7B766B), line = Color(0xFFE3DCCD),
            fixed = Color(0xFF8C8A85), base = Color(0xFF3E6E8E), flex = Color(0xFFE5653A),
            pleasure = Color(0xFF7A5AA8), yellow = Color(0xFFC8891B), orange = Color(0xFFD9722B),
            red = Color(0xFFB3261E), accent = Color(0xFF2B6FE0), income = Color(0xFF2F7D5B)
        )
    ),
    HYPER(
        "hyper", "澎湃蓝", "HyperOS 的蓝，白卡 + 冷灰底",
        Tone(
            paper = Color(0xFFF2F3F5), card = Color(0xFFFFFFFF), sunken = Color(0xFFEBEEF3),
            ink = Color(0xFF101216), muted = Color(0xFF7A8089), line = Color(0xFFE3E6EB),
            fixed = Color(0xFF9AA0A8), base = Color(0xFF3482FF), flex = Color(0xFFFF6A00),
            pleasure = Color(0xFF7C5CFF), yellow = Color(0xFFE0A118), orange = Color(0xFFF07A28),
            red = Color(0xFFE23B33), accent = Color(0xFF3482FF), income = Color(0xFF12A150)
        )
    ),
    ORANGE(
        "orange", "小米橙", "橙色主调，暖白纸面",
        Tone(
            paper = Color(0xFFFBF4EC), card = Color(0xFFFFFFFF), sunken = Color(0xFFF5E9DC),
            ink = Color(0xFF1E1A16), muted = Color(0xFF857A6C), line = Color(0xFFEFE0CE),
            fixed = Color(0xFFA2968A), base = Color(0xFFB45B32), flex = Color(0xFFE5653A),
            pleasure = Color(0xFF7A5AA8), yellow = Color(0xFFC8891B), orange = Color(0xFFD9722B),
            red = Color(0xFFB3261E), accent = Color(0xFFFF6900), income = Color(0xFF2F7D5B)
        )
    ),
    GREEN(
        "green", "青竹", "青绿主调，纸面带一点冷",
        Tone(
            paper = Color(0xFFF0F4F1), card = Color(0xFFFFFFFF), sunken = Color(0xFFE4EBE6),
            ink = Color(0xFF16201A), muted = Color(0xFF6E7B72), line = Color(0xFFDCE5DE),
            fixed = Color(0xFF96A09A), base = Color(0xFF2F6F5E), flex = Color(0xFFD97A3A),
            pleasure = Color(0xFF6B5AA8), yellow = Color(0xFFC08A1B), orange = Color(0xFFD9722B),
            red = Color(0xFFB3261E), accent = Color(0xFF12A150), income = Color(0xFF12A150)
        )
    ),
    NIGHT(
        "night", "夜航", "整套深色，夜里看不刺眼",
        Tone(
            paper = Color(0xFF0E1013), card = Color(0xFF191C21), sunken = Color(0xFF232830),
            ink = Color(0xFFEEF1F5), muted = Color(0xFF98A1AD), line = Color(0xFF2B3039),
            fixed = Color(0xFF7B848F), base = Color(0xFF6EA8FF), flex = Color(0xFFFF8A5B),
            pleasure = Color(0xFFA78BFA), yellow = Color(0xFFE8B84B), orange = Color(0xFFFF9A5A),
            red = Color(0xFFFF6B6B), accent = Color(0xFF4D8DFF), income = Color(0xFF43C08A),
            dark = true
        )
    );

    companion object {
        fun of(id: String?): AppTheme = entries.firstOrNull { it.id == id } ?: PAPER
    }
}

/**
 * 小部件主题（v0.27）。
 *
 * 和 APP 主题**故意分开**：桌面是浅色壁纸、App 里想用深色，是很常见的组合；
 * 绑在一起就变成「要么都亮要么都暗」。
 *
 * 只定义「板面四色」：底色、字色、辅字色、进度槽。
 * 警示行（待还）与「+」按钮保持语义色不动——它们的颜色表达的是状态，
 * 跟着主题漂移会让「橙色＝欠钱」这条约定失效。
 */
enum class WidgetTheme(
    val id: String,
    val label: String,
    val desc: String,
    val paper: Color,
    val ink: Color,
    val muted: Color,
    val track: Color,
    /** 卡片描边，同时是进度填充色。 */
    val stroke: Color
) {
    PORCELAIN(
        "porcelain", "纸白", "默认：暖白纸 + 墨描边",
        paper = Color(0xFFF7F4EC), ink = Color(0xFF1C1B18),
        muted = Color(0xFF8A877E), track = Color(0xFFE8E3D6), stroke = Color(0xFF1C1B18)
    ),
    INK(
        "ink", "墨黑", "深底亮字，深色桌面更整",
        paper = Color(0xFF15171A), ink = Color(0xFFF4F6F8),
        muted = Color(0xFF9AA3AD), track = Color(0xFF2A2E35), stroke = Color(0xFF3A414B)
    ),
    MIST(
        "mist", "雾蓝", "冷蓝板面，配澎湃蓝的 App",
        paper = Color(0xFFEDF3FC), ink = Color(0xFF16243A),
        muted = Color(0xFF5F7291), track = Color(0xFFD8E2F2), stroke = Color(0xFFB9CCE6)
    ),
    EMBER(
        "ember", "暮橙", "暖橙板面，和记账的支出色同族",
        paper = Color(0xFFFDF2E8), ink = Color(0xFF33200F),
        muted = Color(0xFF96775E), track = Color(0xFFF3DFCB), stroke = Color(0xFFE8C9A8)
    );

    companion object {
        fun of(id: String?): WidgetTheme = entries.firstOrNull { it.id == id } ?: PORCELAIN
    }
}

/**
 * 当前生效的主题。
 *
 * 用 Compose 的 `mutableStateOf` 而不是普通变量，是因为 [Palette] 的每个颜色
 * 都是从这里读的：换主题时读过的位置会自动重组，不需要重启 App，
 * 也不需要给每个页面传主题参数。
 *
 * 只在主线程写（设置页点击），读可以发生在任何地方。
 */
object ThemeState {
    var app by mutableStateOf(AppTheme.PAPER)
    var widget by mutableStateOf(WidgetTheme.PORCELAIN)

    /** 启动时从偏好恢复一次；用户没选过就是默认那套。 */
    fun restore(appId: String?, widgetId: String?) {
        app = AppTheme.of(appId)
        widget = WidgetTheme.of(widgetId)
    }
}
