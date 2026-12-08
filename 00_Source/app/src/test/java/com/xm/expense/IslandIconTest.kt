package com.xm.expense

import android.app.Notification
import android.content.Context
import android.graphics.drawable.Icon
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import com.xm.expense.util.island.PromotedIsland
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 岛内图标的槽位分配测试。
 *
 * 为什么值得测：`miui.focus.pics` 里六个槽位是**按名字被 JSON 引用**的，
 * 塞错图不会编译报错、也不会崩，只会在真机上表现成「缩小态显示成默认图」——
 * v0.16.3 及以前就是这样：六个槽位全塞彩色桌标位图，胶囊认不了，退回系统默认图。
 *
 * 约定：缩小态（small_icon）+ 状态栏 ticker + AOD（global_light）必须是**单色资源**；
 * 展开态（big_icon）+ 通知大图（expand_icon）+ 背景（global_dark）必须是**彩色位图**。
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
            .build()
        return PromotedIsland.decorate(ctx, n, "支出 ¥25.00", "微信 · 待确认", "¥25.00")
    }

    private fun slot(pics: android.os.Bundle, name: String): Icon {
        val icon = pics.getParcelable(name, Icon::class.java)
        assertNotNull("槽位 $name 必须有图", icon)
        return icon!!
    }

    @Test
    fun `缩小态三个槽位必须是单色资源图标`() {
        val pics = decorated().extras.getBundle(PromotedIsland.EXTRA_PICS)
        assertNotNull("必须挂上图片槽位", pics)
        for (name in listOf("small_icon", "ticker", "global_light")) {
            val icon = slot(pics!!, name)
            assertEquals("$name 必须是资源 Icon（能被系统染色）", Icon.TYPE_RESOURCE, icon.type)
            assertEquals("$name 必须指向单色剪影 ic_island_mono", R.drawable.ic_island_mono, icon.resId)
        }
    }

    @Test
    fun `展开态三个槽位必须是彩色原图标`() {
        val pics = decorated().extras.getBundle(PromotedIsland.EXTRA_PICS)
        assertNotNull("必须挂上图片槽位", pics)
        for (name in listOf("big_icon", "expand_icon", "global_dark")) {
            val icon = slot(pics!!, name)
            // 真机上是 getApplicationIcon 抽出来的位图；单测环境取不到桌标时会退到系统图，
            // 所以这里断言的是「不许复用单色剪影」，而不是死盯 TYPE_BITMAP。
            val isMono = icon.type == Icon.TYPE_RESOURCE && icon.resId == R.drawable.ic_island_mono
            assertEquals("$name 必须是原图标，不能是缩小态那张单色剪影", false, isMono)
        }
    }

    @Test
    fun `岛参数仍然完整挂上`() {
        // 改图标不该动协议层：八个键少一个，真机上就可能是「不出现」，而不是报错
        assertEquals("八个岛键必须齐全", 8, PromotedIsland.countIslandKeys(decorated()))
    }
}
