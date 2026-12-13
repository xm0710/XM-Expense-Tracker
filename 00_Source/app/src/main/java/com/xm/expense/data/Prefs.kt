package com.xm.expense.data

import android.content.Context

/**
 * 轻量偏好存储：设置项 + 更新状态机。
 * 账本数据在 SQLite（[Repository]），这里只放不需要查询的键值。
 */
class Prefs(context: Context) {
    private val sp = context.applicationContext
        .getSharedPreferences("xmexpense_prefs", Context.MODE_PRIVATE)

    init {
        // 旧版本的键名带着已删除链路的字样；这里迁移一次并删掉旧键，
        // 避免两个键并存、读哪个都说不清。只搬值，不改用户的选择。
        if (!sp.contains(KEY_NOTIFY) && sp.contains(KEY_LEGACY_NOTIFY)) {
            sp.edit()
                .putBoolean(KEY_NOTIFY, sp.getBoolean(KEY_LEGACY_NOTIFY, true))
                .remove(KEY_LEGACY_NOTIFY)
                .apply()
        }
    }

    /** 保底吃饭线（分/天）。新建账期时的默认值，也是安全底线的单价。 */
    var floorDailyCents: Long
        get() = sp.getLong("floor_daily_cents", 2500L)
        set(value) = sp.edit().putLong("floor_daily_cents", value.coerceAtLeast(1L)).apply()

    /**
     * 每日吃饭保底是否**按账期自动算**（v0.28）。
     *
     * 开：保底 = 本账期到账 ÷ 账期总天数，账期一换自动跟着变，不用每月手填；
     * 关：用 [floorDailyCents] 那个手填值（老行为）。
     *
     * 默认 **关**：升级上来的用户手填的数字不该被悄悄改掉。
     */
    var floorAuto: Boolean
        get() = sp.getBoolean("floor_auto", false)
        set(value) = sp.edit().putBoolean("floor_auto", value).apply()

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
     * 【通知提醒】总开关（v0.15）：一个开关管三类通知卡片。
     *
     *  - 收支回执：记完一笔推金额与余额（[com.xm.expense.util.TransactionNotify]）；
     *  - 待确认：捕获到支付后提醒去核对（[com.xm.expense.util.CaptureNotify]）；
     *  - 每日核对：每天到点、且真有未核记录时才提醒（[com.xm.expense.util.CheckReminder]）。
     *
     * 关掉即三路全静默，**闹钟也一并取消**——不允许出现「开关关了、定时器还在排」的半开状态，
     * 用户关掉之后不该再被任何一条打扰。
     *
     * 默认开启：收支回执是用户主动记账后的即时反馈，不是无端打扰。
     * Android 13+ 仍受 POST_NOTIFICATIONS 权限约束，没给权限就什么都发不出去。
     */
    var notifyEnabled: Boolean
        get() = sp.getBoolean(KEY_NOTIFY, true)
        set(value) = sp.edit().putBoolean(KEY_NOTIFY, value).apply()

    /**
     * 三类通知的分开关（v0.16）。
     *
     * 为什么又拆回来：v0.15 只有一个总开关，三类卡片的「开/关」只是文字，
     * 用户想「记账回执照推，但每日核对别吵」时没有别的办法，只能全关。
     * 现在总开关仍是**总闸**（关掉全静默、闹钟一并取消），三类各有一个开关，
     * 但三者都受总闸约束：`有效 = 总开关 && 本类开关`。
     *
     * 默认全开：升级上来的用户行为不变，不会因为多了三个开关就少收提醒。
     */
    var notifyTransaction: Boolean
        get() = sp.getBoolean(KEY_NOTIFY_TRANSACTION, true)
        set(value) = sp.edit().putBoolean(KEY_NOTIFY_TRANSACTION, value).apply()

    var notifyCapture: Boolean
        get() = sp.getBoolean(KEY_NOTIFY_CAPTURE, true)
        set(value) = sp.edit().putBoolean(KEY_NOTIFY_CAPTURE, value).apply()

    var notifyCheck: Boolean
        get() = sp.getBoolean(KEY_NOTIFY_CHECK, true)
        set(value) = sp.edit().putBoolean(KEY_NOTIFY_CHECK, value).apply()

    /**
     * 超级岛卡片停留几秒（v0.29.2）。
     *
     * 以前写死 20 秒（`PromotedIsland.HOLD_MS`），想改只能重新出包——
     * 用户要的是「我自己调」，所以做成偏好：10 / 15 / 20 / 30 秒四档，
     * 由设置页「通知提醒」那一栏选。这里只收 5..60，越界一律落回默认 20。
     *
     * 岛卡是 ongoing，必须我们收；这个值同时作用在系统侧 `setTimeoutAfter`
     * 与本地 `postDelayed`、以及前台服务的摘除延时上——三处必须同一个数，
     * 否则会出现「系统收了我们还在等」或者「服务先摘了卡掉回普通通知」。
     */
    var islandHoldSec: Int
        get() = sp.getInt("island_hold_sec", DEFAULT_ISLAND_HOLD_SEC).coerceIn(5, 60)
        set(value) = sp.edit().putInt("island_hold_sec", value.coerceIn(5, 60)).apply()
    /** 当前账期 id；空 = 还没有账期。 */
    var currentPeriodId: String
        get() = sp.getString("current_period_id", "") ?: ""
        set(value) = sp.edit().putString("current_period_id", value).apply()

    // ---- 主题（v0.27）----

    /**
     * APP 主题 id。
     *
     * 存字符串而不是序号：以后往中间插一套新主题时，序号会整体错位，
     * 用户明明选的是「青竹」却变成隔壁那套。字符串认不出来时由
     * `AppTheme.of()` 兜底回默认，不会白屏。
     */
    var appTheme: String
        get() = sp.getString("app_theme", "paper") ?: "paper"
        set(value) = sp.edit().putString("app_theme", value).apply()

    /**
     * 桌面小组件主题 id。
     *
     * 与 [appTheme] 刻意分开存：深色 App + 浅色桌面是很常见的搭配，
     * 一个键管两处就只能「要么都亮要么都暗」。
     */
    var widgetTheme: String
        get() = sp.getString("widget_theme", "porcelain") ?: "porcelain"
        set(value) = sp.edit().putString("widget_theme", value).apply()

    /** 启动时自动检查新版本（节流到至少 6 小时一次）。 */    var autoCheckUpdate: Boolean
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
     * 提醒时刻（0..23）。默认 21:30：晚饭后、睡前，正好把当天花的钱核一遍。
     *
     * 这里只剩「几点」，没有独立的开关：每天要不要提醒，统一由 [notifyEnabled] 决定，
     * 三类通知共用一个开关，不再让用户在三处分别找开关。
     */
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

    companion object {
        /** 岛卡默认停留：20 秒（用户认可过的上限）。投递层与设置页共用这一个默认。 */
        const val DEFAULT_ISLAND_HOLD_SEC = 20

        private const val KEY_NOTIFY = "notify_enabled"
        private const val KEY_NOTIFY_TRANSACTION = "notify_transaction"
        private const val KEY_NOTIFY_CAPTURE = "notify_capture"
        private const val KEY_NOTIFY_CHECK = "notify_check"

        /** v0.14 及以前的键名，只在迁移时读一次。 */
        private const val KEY_LEGACY_NOTIFY = "budget_island_enabled"
    }
}
