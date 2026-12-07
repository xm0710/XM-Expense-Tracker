package com.xm.expense

import android.app.Application
import com.xm.expense.data.Prefs
import com.xm.expense.util.CheckReminder
import com.xm.expense.util.CrashLogger
import com.xm.expense.util.UpdateDownloader

class XMExpenseApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // 崩溃日志必须最先装：后面任何初始化崩了都要能留档
        CrashLogger.install(this)
        // 装完更新回来打开 App 时，旧安装包在后台静默扫掉
        UpdateDownloader.cleanupAsync(this, Prefs(this))
        // 每日提醒的闹钟可能在重启/清后台时被系统清掉，冷启动补排一次
        runCatching { CheckReminder.rescheduleFromPrefs(this, Prefs(this)) }
    }
}
