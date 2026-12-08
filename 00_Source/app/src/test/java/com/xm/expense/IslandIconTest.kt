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
 * 约定：胶囊（small_icon）+ 展开态（big_icon）+ 通知大图（expand_icon）+ 背景（global_dark）
 * 都是**原色资源图标**（桌面那张）；状态栏 ticker 与 AOD（global_light）是**单色剪影资源**。
 * 关键约束是「必须是资源 Icon」——位图 Icon 会被岛静默丢掉。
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
    fun `胶囊拿原色图标，状态栏与 AOD 拿单色剪影`() {
        val pics = decorated().extras.getBundle(PromotedIsland.EXTRA_PICS)
        assertNotNull("必须挂上图片槽位", pics)

        val pill = slot(pics!!, "small_icon")
        assertEquals("胶囊必须是资源 Icon（位图会被系统丢掉）", Icon.TYPE_RESOURCE, pill.type)
        assertEquals("胶囊必须指向桌面原图标 ic_launcher", R.drawable.ic_launcher, pill.resId)

        for (name in listOf("ticker", "global_light")) {
            val icon = slot(pics, name)
            assertEquals("$name 必须是资源 Icon", Icon.TYPE_RESOURCE, icon.type)
            assertEquals("$name 必须指向单色剪影 ic_island_mono", R.drawable.ic_island_mono, icon.resId)
        }
    }

    @Test
    fun `展开态三个槽位必须是原色图标`() {
        val pics = decorated().extras.getBundle(PromotedIsland.EXTRA_PICS)
        assertNotNull("必须挂上图片槽位", pics)
        for (name in listOf("big_icon", "expand_icon", "global_dark")) {
            val icon = slot(pics!!, name)
            assertEquals("$name 必须是资源 Icon", Icon.TYPE_RESOURCE, icon.type)
            assertEquals("$name 必须指向桌面原图标", R.drawable.ic_launcher, icon.resId)
        }
    }

    @Test
    fun `岛参数仍然完整挂上`() {
        // 改图标不该动协议层：八个键少一个，真机上就可能是「不出现」，而不是报错
        assertEquals("八个岛键必须齐全", 8, PromotedIsland.countIslandKeys(decorated()))
    }
}
