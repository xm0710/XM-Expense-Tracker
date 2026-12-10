package com.xm.expense

import android.content.Context
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.xm.expense.ui.widget.DailyWidgetProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 2×2 小组件的渲染冒烟测试。
 *
 * 为什么值得测：RemoteViews 的 id 是字符串对字符串的约定，布局里删掉一个
 * `@+id/widget_*` 而代码还在 `setTextViewText` 时，**编译期完全无感**，
 * 只有装到桌面上才表现为「组件一片空白」。这里用 [android.widget.RemoteViews.apply]
 * 真的 inflate 一遍并执行所有 action，少一个 id 就会抛 ActionException。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class WidgetDailyTest {

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `2x2 布局能完整渲染且不缺 id`() {
        val ctx = context()
        val views = DailyWidgetProvider.render(ctx)
        // apply 会真的按 RemoteViews 里的动作逐条找 View：缺 id 直接失败
        val root: View = views.apply(ctx, null)
        assertNotNull(root)

        // v0.16 方案 A：主数字＝今日支出
        val hero = root.findViewById<TextView>(R.id.widget_hero)
        assertNotNull("主数字必须是 TextView，否则 setTextViewText 会失败", hero)
        assertTrue("没有账期时也要有占位字符，不能空着", hero.text.toString().isNotBlank())

        assertNotNull("日期", root.findViewById<TextView>(R.id.widget_date))
        assertNotNull("本期支出", root.findViewById<TextView>(R.id.widget_period_value))
        assertNotNull("结余", root.findViewById<TextView>(R.id.widget_balance_value))
        assertNotNull("已过 N 天", root.findViewById<TextView>(R.id.widget_elapsed))
        assertNotNull("日均", root.findViewById<TextView>(R.id.widget_daily))
        assertNotNull("账期进度条", root.findViewById<ImageView>(R.id.widget_bar))
        assertNotNull("待还金额", root.findViewById<TextView>(R.id.widget_alert_value))
        assertNotNull("记一笔按钮", root.findViewById<TextView>(R.id.widget_plus))
    }

    @Test
    fun `无账期时待还行整行隐藏`() {
        // 没有账期就没有欠款可谈：留一条空的警示行会让 2×2 看起来像缺了一块
        val root: View = DailyWidgetProvider.render(context()).apply(context(), null)
        val alert = root.findViewById<View>(R.id.widget_alert)
        assertNotNull(alert)
        assertTrue("无账期时待还行必须隐藏", alert.visibility == View.GONE)
    }

    @Test
    fun `矮版收起本期结余行但保留已过天数与主数字`() {
        // 小米 4×7 这类桌面 2×2 只有约 150dp 高：v0.16 按样机 1:1 落，待还那行被顶出卡片。
        // v0.28 改动：收的是「本期 / 结余」行，「已过 N/N 天」必须一直在（账期进度靠它）。
        val ctx = context()
        val compact: View = DailyWidgetProvider.render(ctx, compact = true).apply(ctx, null)
        val secrow = compact.findViewById<View>(R.id.widget_secrow)
        assertNotNull(secrow)
        assertTrue("矮版必须收起本期/结余行", secrow.visibility == View.GONE)
        val capline = compact.findViewById<View>(R.id.widget_capline)
        assertNotNull(capline)
        assertTrue("矮版也要保留已过天数那一行", capline.visibility == View.VISIBLE)
        assertNotNull("矮版也要有已过天数", compact.findViewById<TextView>(R.id.widget_elapsed))
        assertNotNull("矮版也要有主数字", compact.findViewById<TextView>(R.id.widget_hero))
        assertNotNull("矮版也要有进度条", compact.findViewById<ImageView>(R.id.widget_bar))
        assertNotNull("矮版也要有待还行", compact.findViewById<View>(R.id.widget_alert))

        val full: View = DailyWidgetProvider.render(ctx, compact = false).apply(ctx, null)
        assertTrue(
            "正常版本期/结余行要显示",
            full.findViewById<View>(R.id.widget_secrow).visibility == View.VISIBLE
        )
        assertTrue(
            "正常版说明行也要显示",
            full.findViewById<View>(R.id.widget_capline).visibility == View.VISIBLE
        )
    }

    @Test
    fun `真实 2x2 尺寸里待还行不能被顶出卡片`() {
        // v0.16 / v0.16.1 两次真机返工的教训：只断言「id 在、文字在」测不出「最底一块被裁掉」，
        // 必须真的量一遍高度。量的就是这个组件声明到的尺寸（v0.16.3 把箱体抬到 150dp 起，
        // 桌面实际给的是 2 格矩形，这里按 156×180dp 与拉伸下限 156×150dp 两个边界各量一次）。
        val ctx = context()
        val dm = ctx.resources.displayMetrics.density

        fun fits(widthDp: Int, heightDp: Int, compact: Boolean): String? {
            val root = DailyWidgetProvider.render(ctx, compact = compact).apply(ctx, null)
            // 没有账期时待还原本是 GONE，这里显式打开，要量的就是「最满」的样子
            root.findViewById<View>(R.id.widget_alert).visibility = View.VISIBLE
            val w = (widthDp * dm).toInt()
            val h = (heightDp * dm).toInt()
            root.measure(
                View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
            )
            root.layout(0, 0, w, h)
            val alert = root.findViewById<View>(R.id.widget_alert)
            val overflow = alert.bottom - root.height
            if (overflow > 1) {
                val trace = (root as android.view.ViewGroup).let { g ->
                    (0 until g.childCount).joinToString(" / ") { i ->
                        val c = g.getChildAt(i)
                        "${c.javaClass.simpleName}@${c.top}-${c.bottom}"
                    }
                }
                return "${widthDp}×${heightDp}dp（compact=$compact）下待还超出 ${overflow}px / 卡高 ${root.height}px｜$trace"
            }
            // 矮版收起了「本期/结余」行，那一行的金额宽度本来就是 0，不能再量它；
            // v0.28 起要量的是「自由支配」这格有没有被挤成 0。
            val probe = if (compact) {
                root.findViewById<View>(R.id.widget_daily)
            } else {
                root.findViewById<View>(R.id.widget_period_value)
            }
            if (probe.width <= 0) {
                return "${widthDp}×${heightDp}dp（compact=$compact）下金额被压成 0 宽"
            }
            return null
        }

        assertEquals("156×180dp 满配应装得下", null, fits(156, 180, compact = false))
        assertEquals("156×150dp 矮版应装得下（拉伸下限）", null, fits(156, 150, compact = true))
    }

    @Test
    fun `渲染结果不能残留旧的五行文案`() {
        // v0.13.1 及以前是 4×2、五段信息；2×2 里风险改由颜色表达，
        // 这条守住「别再往 2×2 里塞回一整行风险文案」。
        val layout = java.io.File(
            java.io.File(System.getProperty("user.dir") ?: ".").let { dir ->
                var d = dir
                for (i in 0 until 4) {
                    if (java.io.File(d, "build.gradle.kts").exists() && java.io.File(d, "src/main").exists()) break
                    d = d.parentFile ?: break
                }
                d
            },
            "src/main/res/layout/widget_daily.xml"
        ).readText()
        assertTrue("2×2 不再有单独的「吃饭保底」行", !layout.contains("@+id/widget_foot"))
        assertTrue("2×2 不再有单独的风险文案行", !layout.contains("@+id/widget_risk"))
    }

    // ---------------- v0.28：分档色 / 自由支配 / 已过天数 ----------------

    @Test
    fun `主数字三档色按日均日常支出定，边界不漂`() {
        // 用户口径：低于吃饭保底=红，保底~40 元=橙，40 元以上=绿。
        // 分档点写死在测试里：以后谁调阈值，这里必须一起改，改不了就说明改错了。
        assertEquals(R.color.widget_tier_red, DailyWidgetProvider.tierColorFor(2_000L, 2_500L))
        assertEquals(R.color.widget_tier_orange, DailyWidgetProvider.tierColorFor(2_500L, 2_500L))
        assertEquals(R.color.widget_tier_orange, DailyWidgetProvider.tierColorFor(3_999L, 2_500L))
        assertEquals(R.color.widget_tier_green, DailyWidgetProvider.tierColorFor(4_000L, 2_500L))
        // 保底为 0（日期坏掉/未设）时不该整片变红
        assertEquals(R.color.widget_tier_orange, DailyWidgetProvider.tierColorFor(0L, 0L))
    }

    @Test
    fun `自由支配取代日均显示，且已过天数带斜杠总天数`() {
        val ctx = context()
        val root: View = DailyWidgetProvider.render(ctx).apply(ctx, null)
        val label = root.findViewById<TextView>(R.id.widget_daily_label)?.text?.toString().orEmpty()
        assertEquals("右侧格子必须是自由支配", ctx.getString(R.string.widget_free_label), label)
        val elapsed = root.findViewById<TextView>(R.id.widget_elapsed)?.text?.toString().orEmpty()
        assertTrue("没有账期时也要有占位，不能空着", elapsed.isNotBlank())
    }

    @Test
    fun `今日支出标签比主数字小一号`() {
        // 用户原话：标签小 1 号、下面数字大 1 号。锁住 sp 数值，
        // 免得以后调版式时又悄悄回到「标签比数字显眼」。
        val layout = java.io.File(moduleDir(), "src/main/res/layout/widget_daily.xml").readText()
        assertTrue("标签必须是 9.5sp", layout.contains("android:textSize=\"9.5sp\""))
        assertTrue("主数字必须是 23sp", layout.contains("android:textSize=\"23sp\""))
        assertTrue("主数字 autoSize 上限也要跟着抬", layout.contains("android:autoSizeMaxTextSize=\"23sp\""))
    }

    private fun moduleDir(): java.io.File {
        var d = java.io.File(System.getProperty("user.dir") ?: ".")
        for (i in 0 until 4) {
            if (java.io.File(d, "build.gradle.kts").exists() && java.io.File(d, "src/main").exists()) return d
            d = d.parentFile ?: break
        }
        return java.io.File(".")
    }}
