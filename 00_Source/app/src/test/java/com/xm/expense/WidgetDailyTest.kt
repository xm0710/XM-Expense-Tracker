package com.xm.expense

import android.content.Context
import android.view.View
import android.widget.ProgressBar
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
        assertNotNull("账期进度条", root.findViewById<ProgressBar>(R.id.widget_bar))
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
    fun `矮版收起说明行但保留主数字与待还行`() {
        // 小米 4×7 这类桌面 2×2 只有约 150dp 高：v0.16 按样机 1:1 落，待还那行被顶出卡片。
        // 矮版把「已过 N 天 · 日均」收起，主数字/进度条/待还都必须在。
        val ctx = context()
        val compact: View = DailyWidgetProvider.render(ctx, compact = true).apply(ctx, null)
        val capline = compact.findViewById<View>(R.id.widget_capline)
        assertNotNull(capline)
        assertTrue("矮版必须收起说明行", capline.visibility == View.GONE)
        assertNotNull("矮版也要有主数字", compact.findViewById<TextView>(R.id.widget_hero))
        assertNotNull("矮版也要有进度条", compact.findViewById<ProgressBar>(R.id.widget_bar))
        assertNotNull("矮版也要有待还行", compact.findViewById<View>(R.id.widget_alert))

        val full: View = DailyWidgetProvider.render(ctx, compact = false).apply(ctx, null)
        assertTrue(
            "正常版要显示说明行",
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
            val period = root.findViewById<View>(R.id.widget_period_value)
            if (period.width <= 0) return "${widthDp}×${heightDp}dp 下「本期」金额被压成 0 宽"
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
}
