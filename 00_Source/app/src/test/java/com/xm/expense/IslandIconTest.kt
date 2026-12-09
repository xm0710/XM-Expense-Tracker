package com.xm.expense

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import com.xm.expense.util.island.PromotedIsland
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 岛内图标的形态测试。
 *
 * 为什么值得测：`miui.focus.pics` 里六个槽位是**按名字被 JSON 引用**的，
 * 塞错图不会编译报错、也不会崩，只会在真机上表现成「左区是个染色圆」——
 * v0.16.3~v0.18 一直是这样：给的是资源 Icon，系统按剪影处理，退回默认形态。
 *
 * v0.19.0 的约定（反汇编参考 App 得来）：六个槽位、左区图标、基准图标
 * **全是同一张应用图标位图**，长边不超过 96px；通知大图是 Bitmap 而不是 Icon。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IslandIconTest {

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    private fun decorated(): Notification {
        val ctx = context()
        val n: Notification = NotificationCompat.Builder(ctx, "test_channel")
            .setSmallIcon(PromotedIsland.notifyIcon(ctx))
            .setContentTitle("支出 ¥25.00")
            .setContentText("微信 · 待确认")
            .build()
        return PromotedIsland.decorate(ctx, n, "支出 ¥25.00", "微信 · 待确认", "¥25.00")
    }

    @Test
    fun `通知小图标必须是应用图标位图`() {
        // 用户原话「我要的是 app 的图标」。
        // 位图 Icon 系统照原样画；资源 Icon 会被当剪影，左区就退成染色圆里的三条白杠。
        val n = PromotedIsland.sampleNotification(context())
        val small = n.smallIcon
        assertNotNull("通知必须带小图标", small)
        assertEquals("小图标必须是位图 Icon，不能是剪影资源", Icon.TYPE_BITMAP, small.type)
        assertNotNull("小图标位图必须能解码出来", small.loadDrawable(context()))
    }

    @Test
    fun `掐网不可用时照样把通知发出去`() {
        // 掐网只是「能不能上岛」的加分项，不许变成「发不出通知」的单点。
        // 测试环境没有 Shizuku，闸门必然失败——此时通知仍必须投递成功。
        val ctx = context()
        val ok = PromotedIsland.post(
            ctx,
            4999,
            PromotedIsland.sampleNotification(ctx),
            "支出 ¥25.00",
            "微信 · 待确认",
            "¥25.00"
        )
        assertTrue("没有 Shizuku 也必须把通知发出去", ok)
        assertFalse("掐网没成功就不能声称成功", com.xm.expense.util.island.XmsfGate.lastBlocked)
        assertTrue("失败原因要能摊开给人看", com.xm.expense.util.island.XmsfGate.lastError.isNotBlank())
    }

    private fun slot(pics: android.os.Bundle, name: String): Icon {
        val icon = pics.getParcelable(name, Icon::class.java)
        assertNotNull("槽位 $name 必须有图", icon)
        return icon!!
    }

    /** `Icon.getBitmap()` 是系统隐藏方法，测试里改走 loadDrawable（位图 Icon 会包成 BitmapDrawable）。 */
    private fun bitmapOf(icon: Icon): Bitmap? =
        (icon.loadDrawable(context()) as? BitmapDrawable)?.bitmap

    @Test
    fun `六个图片槽位必须是同一张应用图标位图`() {
        val pics = decorated().extras.getBundle(PromotedIsland.EXTRA_PICS)
        assertNotNull("必须挂上图片槽位", pics)

        val names = listOf("ticker", "big_icon", "small_icon", "expand_icon", "global_light", "global_dark")
        val icons = names.map { slot(pics!!, it) }

        icons.forEachIndexed { i, icon ->
            assertEquals(
                "${names[i]} 必须是位图 Icon：资源 Icon 会被系统当剪影，左区就退成染色圆",
                Icon.TYPE_BITMAP,
                icon.type
            )
            assertNotNull("${names[i]} 必须能取到位图", bitmapOf(icon))
        }

        val bitmaps: List<Bitmap?> = icons.map { bitmapOf(it) }
        names.forEachIndexed { i, name ->
            assertTrue("$name 必须与其他槽位共用同一张位图", bitmaps[i] === bitmaps[0])
        }

        val bmp = bitmaps.first()!!
        val side = maxOf(bmp.width, bmp.height)
        assertTrue("位图不能是空图", side > 0)
        assertTrue("位图长边必须 ≤ ${PromotedIsland.ICON_MAX_PX}px（实际 $side）", side <= PromotedIsland.ICON_MAX_PX)
    }

    @Test
    fun `左区图标与基准图标也必须是同一张位图`() {
        val n = decorated()
        val islandData = n.extras.getBundle(PromotedIsland.KEY_ISLAND_DATA)
        assertNotNull("必须挂上 island_data", islandData)

        val left = islandData!!
            .getBundle(PromotedIsland.KEY_LEFT_INFO)
            ?.getParcelable(PromotedIsland.KEY_LEFT_ICON, Icon::class.java)
        assertNotNull("左区必须有图标（左区不显示图标的真因就在这个值的类型上）", left)
        assertEquals("左区图标必须是位图 Icon", Icon.TYPE_BITMAP, left!!.type)

        val base = islandData
            .getBundle(PromotedIsland.KEY_BASE_INFOS)
            ?.getParcelable(PromotedIsland.KEY_BASE_ICON, Icon::class.java)
        assertNotNull("基准区必须有图标", base)
        assertEquals("基准区图标必须是位图 Icon", Icon.TYPE_BITMAP, base!!.type)

        val pics = n.extras.getBundle(PromotedIsland.EXTRA_PICS)!!
        assertTrue(
            "左区图标必须与图片槽位同一张位图（参考 App 就是这么给的）",
            bitmapOf(left) === bitmapOf(slot(pics, "small_icon"))
        )
    }

    @Test
    fun `卡片不许再挂大图`() {
        // 用户要求：「图标在左边，右边不该有东西」。那块右侧大图就是 setLargeIcon 画的，
        // 所以从通知本体到自检卡都不许再挂。（三类通知的静态检查在 GuardTest）
        val n = PromotedIsland.sampleNotification(context())
        assertTrue(
            "自检卡不许带大图（右侧那块图就是它）",
            n.extras.getParcelable(Notification.EXTRA_LARGE_ICON, android.graphics.Bitmap::class.java) == null
        )
    }

    @Test
    fun `点岛卡片必须能跳回应用`() {
        // 展开后点一下要回 App：靠通知的 contentIntent，自检卡也得有，否则点了没反应。
        val n = PromotedIsland.sampleNotification(context())
        assertNotNull("自检卡必须带点击意图", n.contentIntent)
        val ctx = context()
        val decorated = PromotedIsland.decorate(ctx, n, "支出 ¥25.00", "微信 · 待确认", "¥25.00")
        assertNotNull("装饰之后点击意图不能被弄丢", decorated.contentIntent)
    }

    @Test
    fun `岛参数仍然完整挂上`() {
        // 改图标不该动协议层：八个键少一个，真机上就可能是「不出现」，而不是报错
        assertEquals("八个岛键必须齐全", 8, PromotedIsland.countIslandKeys(decorated()))
    }

    /**
     * 焦点参数的结构对照。
     *
     * v0.20.0 的真因：结构不对（`islandProperty=1`、文字放左区、缺 `iconTextInfo`）时，
     * 系统根本不认这是岛，退回焦点通知形态——左区染色圆、中间用通知自带标题正文。
     * 这条测试把参考 App 的字段形状钉住，改一处就红。
     */
    @Test
    fun `焦点参数必须是参考 App 那份图文岛结构`() {
        val raw = decorated().extras.getString(PromotedIsland.EXTRA_PARAM)
        assertNotNull("必须挂上 miui.focus.param", raw)
        val v2 = org.json.JSONObject(raw!!).getJSONObject("param_v2")

        assertEquals("缺 showSmallIcon，左区会再叠一颗小图标", false, v2.getBoolean("showSmallIcon"))
        assertTrue("islandFirstFloat 必须给", v2.has("islandFirstFloat"))
        assertEquals("baseInfo.type 必须是 2", 2, v2.getJSONObject("baseInfo").getInt("type"))
        assertEquals(
            "第一行必须是应用名",
            "XM记账",
            v2.getJSONObject("baseInfo").getString("title")
        )

        // 图标文字块：type 0 + 指向 expand_icon 槽位
        val anim = v2.getJSONObject("iconTextInfo").getJSONObject("animIconInfo")
        assertEquals("animIconInfo.type 必须是 0", 0, anim.getInt("type"))
        assertEquals("animIconInfo.src 必须指向槽位", "expand_icon", anim.getString("src"))

        // 背景图：亮/暗两张，缺 picDark 夜间会掉图
        val bg = v2.getJSONObject("picInfo")
        assertEquals("global_light", bg.getString("pic"))
        assertEquals("global_dark", bg.getString("picDark"))

        val island = v2.getJSONObject("param_island")
        assertEquals("islandProperty 必须是 2（1 是纯图标岛，不认文字）", 2, island.getInt("islandProperty"))

        val area = island.getJSONObject("bigIslandArea")
        val left = area.getJSONObject("imageTextInfoLeft")
        assertTrue("左区只放图，不许塞 textInfo（v0.19 之前就是这么错的）", !left.has("textInfo"))
        assertEquals("big_icon", left.getJSONObject("picInfo").getString("pic"))
        assertEquals("文字必须在 imageTextInfoRight", 3, area.getJSONObject("imageTextInfoRight").getInt("type"))
        assertEquals(
            "第二行必须是「标题：正文」",
            "支出 ¥25.00：微信 · 待确认",
            area.getJSONObject("imageTextInfoRight").getJSONObject("textInfo").getString("content")
        )

        // 老结构里的自造字段必须消失：它们是我们自己拼的，参考 App 没有
        assertTrue("不许再带 bgInfo", !v2.has("bgInfo"))
        assertTrue("不许再带 protocol", !v2.has("protocol"))
        assertTrue("不许再带 business", !v2.has("business"))
    }
}
