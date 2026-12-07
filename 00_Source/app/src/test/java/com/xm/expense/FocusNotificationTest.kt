package com.xm.expense

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.xm.expense.util.FocusNotification
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 超级岛 / 焦点通知 payload 的**参考实现**参数构造测试。
 *
 * v0.12.1 起 App 不再往通知挂岛参数（上岛交给用户侧 LSPosed/HyperIsland 模块），
 * buildPayload 只留作将来走小米平台正规接入时的起点。这组测试继续钉住参数结构，
 * 保证那份参考实现是完整正确的；运行时行为由 GuardTest「不许塞岛参数」那条守。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FocusNotificationTest {

    private fun payload(title: String = "有 3 笔待核对", content: String = "点一下核对") =
        JSONObject(FocusNotification.buildPayload(title, content, title))

    @Test
    fun `根对象必须是 param_v2`() {
        val j = payload()
        assertTrue("根键写错，系统认不出整条参数", j.has("param_v2"))
    }

    @Test
    fun `business 必填且非空`() {
        val v2 = payload().getJSONObject("param_v2")
        assertTrue("business 是必填字段", v2.has("business"))
        assertTrue(v2.getString("business").isNotBlank())
    }

    @Test
    fun `param_island 两个区域必须填真实文本组件而不是空对象`() {
        val island = payload(title = "支出 ¥25.00", content = "余额 ¥100.00")
            .getJSONObject("param_v2").getJSONObject("param_island")
        // 空对象 {} 会导致区域空白、甚至整条参数被系统丢弃——这正是上版收支/核对
        // 都上不了岛的根因。两个区域都必须有 textInfo 且填入真实标题正文。
        val big = island.getJSONObject("bigIslandArea")
        val small = island.getJSONObject("smallIslandArea")
        assertTrue("大岛必须有 textInfo 组件", big.has("textInfo"))
        assertTrue("小岛必须有 textInfo 组件", small.has("textInfo"))
        assertEquals("支出 ¥25.00", big.getJSONObject("textInfo").getString("title"))
        assertEquals("余额 ¥100.00", small.getJSONObject("textInfo").getString("content"))
    }

    @Test
    fun `baseInfo 类型必须是文本组件1`() {
        val base = payload().getJSONObject("param_v2").getJSONObject("baseInfo")
        assertEquals(
            "文本组件的 type 是 1，写 2 系统会按别的模板解析导致内容不显示",
            1,
            base.getInt("type")
        )
    }

    @Test
    fun `权限没开时通知照常显示而不是被丢掉`() {
        // filterWhenNoPermission = true 会让「没开焦点权限」的用户彻底收不到提醒，
        // 这是这一整个适配里最危险的一个字段
        val v2 = payload().getJSONObject("param_v2")
        assertFalse(
            "必须显式 false：权限没开时也要退回普通通知",
            v2.getBoolean("filterWhenNoPermission")
        )
    }

    @Test
    fun `一次性提醒用超时自动收起来`() {
        val v2 = payload().getJSONObject("param_v2")
        assertEquals("-1 = 5 秒后消失，别在岛上挂一整天", -1, v2.getInt("timeout"))
    }

    @Test
    fun `baseInfo 带标题正文和强调色`() {
        val base = payload(title = "有 5 笔待核对", content = "今天花了三笔")
            .getJSONObject("param_v2").getJSONObject("baseInfo")
        assertEquals("有 5 笔待核对", base.getString("title"))
        assertEquals("今天花了三笔", base.getString("content"))
        assertTrue("强调色要是 App 的琥珀色", base.getString("colorTitle").startsWith("#"))
    }

    @Test
    fun `标题里有引号也不会把 JSON 弄坏`() {
        // 手工拼字符串的实现在这里一定炸；用 JSONObject 转义才对
        val j = payload(title = "他说\"该核对了\"", content = "含 {花括号} 与 \\ 反斜杠")
        val base = j.getJSONObject("param_v2").getJSONObject("baseInfo")
        assertEquals("他说\"该核对了\"", base.getString("title"))
        assertTrue(base.getString("content").contains("反斜杠"))
    }

    @Test
    fun `extras 键名必须是 miui 认的那个`() {
        assertEquals("miui.focus.param", FocusNotification.EXTRA_KEY)
    }

    @Test
    fun `非小米机型不报支持`() {
        // Robolectric 的 Settings.System 里没有这个键 → 读到 0 → 必须返回 false
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        assertFalse(
            "探测不到协议就当不支持，别往通知里塞系统看不懂的东西",
            FocusNotification.isSupported(ctx)
        )
    }
}
