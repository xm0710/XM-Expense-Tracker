package com.xm.expense

import android.content.Context
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.xm.expense.ui.widget.DailyWidgetProvider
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
class WidgetDailyTest {

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `2x2 布局能完整渲染且不缺 id`() {
        val ctx = context()
        val views = DailyWidgetProvider.render(ctx)
        // apply 会真的按 RemoteViews 里的动作逐条找 View：缺 id 直接失败
        val root: View = views.apply(ctx, null)
        assertNotNull(root)

        val amount = root.findViewById<TextView>(R.id.widget_amount)
        assertNotNull("余额必须是 TextView，否则 setTextViewText 会失败", amount)
        assertTrue("没有账期时也要有占位字符，不能空着", amount.text.toString().isNotBlank())

        assertNotNull("账期名", root.findViewById<TextView>(R.id.widget_period))
        assertNotNull("天数 / 已触线", root.findViewById<TextView>(R.id.widget_days))
        assertNotNull("安全底线", root.findViewById<TextView>(R.id.widget_floor))
        assertNotNull("可自由支配", root.findViewById<TextView>(R.id.widget_free))
    }

    @Test
    fun `渲染结果不能残留旧的五行文案`() {
        // v0.13.1 及以前是 4×2、五段信息；2×2 里风险改由颜色 + 右上角标签表达，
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
