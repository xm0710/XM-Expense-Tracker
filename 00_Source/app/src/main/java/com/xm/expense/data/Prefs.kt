package com.xm.expense.data

import android.content.Context

/**
 * 轻量偏好存储：设置项 + 更新状态机。
 * 账本数据在 SQLite（[Repository]），这里只放不需要查询的键值。
 */
class Prefs(context: Context) {
    private val sp = context.applicationContext
        .getSharedPreferences("xmexpense_prefs", Context.MODE_PRIVATE)

    /** 保底吃饭线（分/天）。新建账期时的默认值，也是安全底线的单价。 */
    var floorDailyCents: Long
        get() = sp.getLong("floor_daily_cents", 2500L)
        set(value) = sp.edit().putLong("floor_daily_cents", value.coerceAtLeast(1L)).apply()

    /**
     * 【保护吃饭底线】开关（v0.10）。
     *
     * 开启：非吃饭类消费支出后余额不得低于安全底线；会触线就风险提示、由人确认；
     * 吃饭支出不受限制。
     * 关闭：全部消费不校验底线、无提醒，底线数字仅作展示参考。
     * 默认开启：这个开关的存在意义就是保护吃饭钱，装完默认不保护反而违和。
     */
    var protectMealFloor: Boolean
        get() = sp.getBoolean("protect_meal_floor", true)
        set(value) = sp.edit().putBoolean("protect_meal_floor", value).apply()

    /**
     * 【预算提醒上岛】开关（v0.10）。独立于保护开关。
     *
     * 开启：收支发生时推超级岛（无岛权限自动降级普通通知）。
     * 关闭：不推送任何岛提醒，仅内部记录。
     *
     * v0.12 起默认开启：用户反馈「收支上不了岛」，排查下来除了岛参数结构错，
     * 这道默认关闭的开关也让收支永远不推。收支是用户主动操作后的即时反馈，
     * 不是无端打扰（不像每日核对提醒那样需要谨慎默认关），默认开符合预期；
     * 不想推可以在设置页关掉。Android 13+ 仍受 POST_NOTIFICATIONS 权限约束。
     */
    var budgetIslandEnabled: Boolean
        get() = sp.getBoolean("budget_island_enabled", true)
        set(value) = sp.edit().putBoolean("budget_island_enabled", value).apply()

    /** 当前账期 id；空 = 还没有账期。 */
    var currentPeriodId: String
        get() = sp.getString("current_period_id", "") ?: ""
        set(value) = sp.edit().putString("current_period_id", value).apply()

    /** 启动时自动检查新版本（节流到至少 6 小时一次）。 */
    var autoCheckUpdate: Boolean
        get() = sp.getBoolean("auto_check_update", true)
        set(value) = sp.edit().putBoolean("auto_check_update", value).apply()

    /** 最近一次弹窗提醒过的版本 tag：防止每次启动重复弹同一个版本。 */
    var notifiedVersion: String
        get() = sp.getString("notified_version", "") ?: ""
        set(value) = sp.edit().putString("notified_version", value).apply()

    var lastAutoUpdateCheckAt: Long
        get() = sp.getLong("last_auto_update_check_at", 0L)
        set(value) = sp.edit().putLong("last_auto_update_check_at", value).apply()

    /**
     * 更新下载源（用户主动选择，切换只影响下一次下载）：
     * github = GitHub 直链 / mirror = gh-proxy 镜像 / browser = 跳系统浏览器。
     */
    var updateSource: String
        get() = sp.getString("update_source", "github") ?: "github"
        set(value) = sp.edit().putString("update_source", value).apply()

    /** 开发者通道：验证过密码才看得见开关。 */
    var devVerified: Boolean
        get() = sp.getBoolean("dev_verified", false)
        set(value) = sp.edit().putBoolean("dev_verified", value).apply()

    /** `alpha` = 接收自测包（开），`beta` = 只收正式版与 beta（关）。 */
    var devChannel: String
        get() = sp.getString("dev_channel", "beta") ?: "beta"
        set(value) = sp.edit().putString("dev_channel", value).apply()

    // ---- 通知记账 ----

    /**
     * 是否开启通知捕获。默认关闭：通知使用权能看到全机通知，
     * 必须由用户自己明确打开，而不是装完就偷偷开始读。
     */
    var captureEnabled: Boolean
        get() = sp.getBoolean("capture_enabled", false)
        set(value) = sp.edit().putBoolean("capture_enabled", value).apply()

    /** 最近一次成功捕获的时间，仅用于设置页展示。 */
    var captureLastAt: Long
        get() = sp.getLong("capture_last_at", 0L)
        set(value) = sp.edit().putLong("capture_last_at", value).apply()

    // ---- 无障碍捕获（可选能力，默认关闭）----

    /**
     * 是否用无障碍服务读支付结果页。
     *
     * 默认关闭，且**与通知捕获是两个独立开关**：
     * 无障碍在系统里能看到整屏文字，权限面比通知使用权大得多，
     * 所以不能因为用户开了通知就顺带打开它。很多人只关支付通知、不想要无障碍，
     * 反过来也成立。
     */
    var a11yEnabled: Boolean
        get() = sp.getBoolean("a11y_enabled", false)
        set(value) = sp.edit().putBoolean("a11y_enabled", value).apply()

    /** 无障碍服务最近一次解析的时刻，用于节流与设置页展示。 */
    var a11yLastAt: Long
        get() = sp.getLong("a11y_last_at", 0L)
        set(value) = sp.edit().putLong("a11y_last_at", value).apply()

    // ---- 每日核对提醒 ----

    /**
     * 每天到点提醒核对捕获记录。默认关闭。
     *
     * 默认关的理由和通知捕获一样：**装完就开始弹通知**是不可接受的。
     * 而且只有真的存在待核对记录时才提醒（见 CheckReminder），
     * 没有待办时也弹，用户三天就会把通知关掉，之后就再也不看了。
     */
    var remindEnabled: Boolean
        get() = sp.getBoolean("remind_enabled", false)
        set(value) = sp.edit().putBoolean("remind_enabled", value).apply()

    /** 提醒时刻（0..23）。默认 21:30：晚饭后、睡前，正好把当天花的钱核一遍。 */
    var remindHour: Int
        get() = sp.getInt("remind_hour", 21).coerceIn(0, 23)
        set(value) = sp.edit().putInt("remind_hour", value.coerceIn(0, 23)).apply()

    var remindMinute: Int
        get() = sp.getInt("remind_minute", 30).coerceIn(0, 59)
        set(value) = sp.edit().putInt("remind_minute", value.coerceIn(0, 59)).apply()

    /** 最近一次真正弹出提醒的时间，仅用于设置页「上次提醒」展示。 */
    var remindLastAt: Long
        get() = sp.getLong("remind_last_at", 0L)
        set(value) = sp.edit().putLong("remind_last_at", value).apply()

    /**
     * 导入账单时保留 0 元流水。默认 **关闭**（保持 v0.6 及以前的行为）。
     *
     * 0 元行大多是「笔笔攒」「0 元试用」「优惠券抵扣」之类的记账噪音，
     * 默认保留会让导入结果看起来很脏；但有人确实要拿 0 元行对账，
     * 所以开关放在导入弹窗里，而不是写死。
     */
    var keepZeroImports: Boolean
        get() = sp.getBoolean("keep_zero_imports", false)
        set(value) = sp.edit().putBoolean("keep_zero_imports", value).apply()

    /**
     * 超级岛 / 焦点通知开关（v0.13.1 起语义变了，仍是这个键，不新增存储）。
     *
     * 开启：收支回执与待确认卡片会尝试**真挂** `miui.focus.param` 上岛——
     * 但 `IslandPoster` 会先用 Shizuku 把小米服务框架的网络掐断，掐网成功才挂参数，
     * notify 后恢复网络并复查，被系统吞掉就摘参数重发。所以「关掉」和「没装 Shizuku」
     * 的结果一样：都是干净标准通知，提醒一定收得到。
     * 关闭：不尝试上岛，只发普通通知（等同于 v0.12.1 的行为）。
     *
     * 默认开启的理由：这条路上任何一步失败都会自动降级，不会出现 v0.12 那种
     * 「既上不了岛、通知也没了」，所以不需要靠默认关来保平安。
     */
    var islandEnabled: Boolean
        get() = sp.getBoolean("island_enabled", true)
        set(value) = sp.edit().putBoolean("island_enabled", value).apply()

    /**
     * root 掐网是否已经验证成功过（KernelSU / Magisk）。
     *
     * Shizuku 只能拿 shell 身份，`setUidFirewallRule` 在部分 HyperOS 上要系统级权限，
     * 所以 v0.13.3 加了 iptables 兜底。su 会弹授权，不能在每次投递前探测，
     * 只在第一次真正掐网成功后置真，之后 [com.xm.expense.util.island.XmsfGate.canAttempt] 认这个值。
     */
    var islandRootGate: Boolean
        get() = sp.getBoolean("island_root_gate", false)
        set(value) = sp.edit().putBoolean("island_root_gate", value).apply()

    // ---- 「待安装」包的持久化状态机（无包 → 下载中 → 待安装 → 已安装/失效）----

    var pendingTag: String
        get() = sp.getString("pending_tag", "") ?: ""
        set(value) = sp.edit().putString("pending_tag", value).apply()

    var pendingSha: String
        get() = sp.getString("pending_sha", "") ?: ""
        set(value) = sp.edit().putString("pending_sha", value).apply()

    var pendingSize: Long
        get() = sp.getLong("pending_size", 0L)
        set(value) = sp.edit().putLong("pending_size", value).apply()

    var pendingPath: String
        get() = sp.getString("pending_path", "") ?: ""
        set(value) = sp.edit().putString("pending_path", value).apply()

    fun clearPending() {
        pendingTag = ""; pendingSha = ""; pendingSize = 0L; pendingPath = ""
    }

    // ---- 「更新公告」缓存：离线也能看最新一版说明 ----

    var updateNotesTag: String
        get() = sp.getString("update_notes_tag", "") ?: ""
        set(value) = sp.edit().putString("update_notes_tag", value).apply()

    var updateNotes: String
        get() = sp.getString("update_notes", "") ?: ""
        set(value) = sp.edit().putString("update_notes", value).apply()

    fun saveUpdateNotes(tag: String, notes: String) {
        updateNotesTag = tag
        updateNotes = notes
    }
}
