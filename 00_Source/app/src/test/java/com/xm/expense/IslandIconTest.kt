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
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("支出 ¥25.00")
            .setContentText("微信 · 待确认")
            .setLargeIcon(PromotedIsland.largeIcon(ctx))
            .build()
        return PromotedIsland.decorate(ctx, n, "支出 ¥25.00", "微信 · 待确认", "¥25.00")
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
    fun `通知大图必须是位图且比岛内那张大`() {
        // 岛卡片右侧那块图来自 setLargeIcon；参考 App 给的是 Bitmap，不是 Icon。
        val bmp = PromotedIsland.largeIcon(context())
        assertNotNull("必须能拿到通知大图", bmp)
        val side = maxOf(bmp!!.width, bmp.height)
        assertTrue("大图长边必须大于岛内图标（否则下拉通知栏会发虚）", side > PromotedIsland.ICON_MAX_PX)
        assertTrue("大图边长上限 192px（实际 $side）", side <= 192)
    }

    @Test
    fun `岛参数仍然完整挂上`() {
        // 改图标不该动协议层：八个键少一个，真机上就可能是「不出现」，而不是报错
        assertEquals("八个岛键必须齐全", 8, PromotedIsland.countIslandKeys(decorated()))
    }
}
