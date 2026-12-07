package com.xm.expense

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.xm.expense.data.DbHelper
import com.xm.expense.data.Repo
import com.xm.expense.ui.MainActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 主界面本地启动验证：真的把 MainActivity 创建出来、走完整生命周期。
 *
 * 数据层单测证明不了「点开图标会不会闪退」，
 * 这一组用 ActivityScenario 在 JVM 上走一遍真实的 onCreate → onResume。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ActivityLaunchTest {

    private lateinit var ctx: Context

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        val f = Repo::class.java.getDeclaredField("instance")
        f.isAccessible = true
        f.set(null, null)
        ctx.deleteDatabase(DbHelper.DB_NAME)
    }

    @After
    fun tearDown() {
        val f = Repo::class.java.getDeclaredField("instance")
        f.isAccessible = true
        f.set(null, null)
    }

    @Test
    fun `空库状态下主界面能打开并进入 RESUMED`() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
            scenario.onActivity { assertFalse("界面创建后不应自我结束", it.isFinishing) }
        }
    }

    @Test
    fun `有正常账期时主界面能打开`() {
        val state = com.xm.expense.ui.AppState(ctx)
        state.createPeriod(
            name = "12月", startDate = "2026-12-01", endDate = "2026-12-30",
            incomeCents = 200000, fixedCents = 45400, baseCents = 90000, dailyCents = 64600
        )
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
        }
    }

    @Test
    fun `库里带着坏账期时主界面仍能打开`() {
        DbHelper(ctx).writableDatabase.execSQL(
            """INSERT INTO periods
               (id, name, start_date, end_date, income_cents, fixed_cents, base_cents,
                flex_cents, floor_daily_cents, created_at, updated_at)
               VALUES ('p_bad','坏','2026-1-5','2026-2-4',500000,0,300000,200000,2500,1,1)"""
        )
        // 这就是 v0.3 事故现场：以前走到这里就闪退了
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
        }
    }
}
