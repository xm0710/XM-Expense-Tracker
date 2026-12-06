package com.xm.expense

import android.app.Application
import com.xm.expense.data.Prefs
import com.xm.expense.util.UpdateDownloader

class XMExpenseApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // 装完更新回来打开 App 时，旧安装包在后台静默扫掉
        UpdateDownloader.cleanupAsync(this, Prefs(this))
    }
}
