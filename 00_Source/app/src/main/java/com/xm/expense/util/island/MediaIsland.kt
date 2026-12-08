package com.xm.expense.util.island

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * 生产用的上岛通道：借媒体岛把记账卡片送到头顶。
 *
 * ## 为什么不是焦点参数
 *
 * v0.13.1~v0.13.8 把焦点参数这条路走到底了：参数挂上了（`miui.focus.param`）、
 * 后端掐网成功（root/iptables）、系统也解析了（dump 里 `focusType=PARAMS`）、
 * 字段和 `miui.focus.pics` 图片包都补齐了、退到后台也一样——**就是不渲染**。
 *
 * 说明这台的焦点通道还卡在一层我们够不到的地方（大概率是 SystemUI 侧的岛业务白名单，
 * `canShowFocus` 只管"能否发焦点通知"，不管"能否占用岛"）。再往下猜成本已经超过收益。
 *
 * 而媒体通道是**真机上唯一被证实能出岛的**：只要 App 不在前台，媒体通知立刻变胶囊。
 * 记账场景天生满足——捕获支付通知的那一刻，用户正在微信/支付宝里付钱，XM记账本来就在后台。
 *
 * ## 代价，写在明处
 *
 * 系统会把 XM记账当成一个播放器：可能出现在媒体控制中心、锁屏媒体控件、蓝牙会话列表里，
 * 音量键也可能被关联。所以这条通道**用完就收**：
 *  - 通知只挂 [HOLD_MS]（12 秒），到点自动 cancel；
 *  - 最后一条撤掉时把 session 置 `STATE_NONE` 并失活，不在系统里留"正在播放"的假象；
 *  - 通知本身 `setOngoing(false)`，用户随时能划掉。
 *
 * 这不是长期挂着的播放会话，是"借道 12 秒的通知快递"。
 */
object MediaIsland {

    /** 独立渠道：与核对提醒、实验台都分开，方便单独关。 */
    const val CHANNEL = "xm_island_media"

    /** 一条卡片在头顶停多久。太长会挡状态栏，太短来不及看。 */
    const val HOLD_MS = 15_000L

    private val main = Handler(Looper.getMainLooper())
    private var session: MediaSession? = null
    private val holding = mutableSetOf<Int>()

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = nm(context) ?: return
        if (nm.getNotificationChannel(CHANNEL) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "记账岛卡片", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "捕获到收支/待确认时，借媒体岛弹一条，12 秒后自动收起"
                // HyperBridge 同样把声音和振动关掉：岛要的是"看见"，不是"被吵"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
        )
    }

    private fun nm(context: Context): NotificationManager? =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

    /** 通知权限还在不在。没有权限时上层直接跳过，别做无用功。 */
    fun canPost(context: Context): Boolean = runCatching {
        androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()
    }.getOrDefault(false)

    /**
     * 推一条记账岛卡片。
     *
     * @param id 业务通知 id（4301 收支 / 4302 待确认），两条互不覆盖
     * @param title 主文案，会显示在岛的左侧标题位
     * @param text 副文案
     * @param contentIntent 点卡片去哪
     */
    fun post(
        context: Context,
        id: Int,
        title: String,
        text: String,
        contentIntent: PendingIntent?
    ): Boolean = runCatching {
        val app = context.applicationContext
        if (!canPost(app)) return false
        ensureChannel(app)
        val s = ensureSession(app)
        // 关键：媒体卡渲染的是 MediaSession 的 metadata，**不是**通知的 title/text。
        // 不更新它，岛上永远显示「XM记账 / 记账提醒」，金额和商户全丢——三类卡片长得一模一样。
        applyMeta(s, title, text)

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(app, CHANNEL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(app)
        }
        builder
            .setSmallIcon(android.R.drawable.ic_menu_recent_history)
            .setContentTitle(title)
            .setContentText(text)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setShowWhen(false)
            .setOngoing(false)
            .setOnlyAlertOnce(true)
        if (contentIntent != null) builder.setContentIntent(contentIntent)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            builder.setStyle(Notification.MediaStyle().setMediaSession(s.sessionToken))
        }

        nm(app)?.notify(id, builder.build()) ?: return false
        holding.add(id)
        scheduleDismiss(app, id)
        true
    }.getOrDefault(false)

    /**
     * 收摊：撤通知，最后一条撤完就把 session 置空闲。
     *
     * 必须真的置 `STATE_NONE` 并 `isActive=false`，否则系统会一直以为这个 App 在放音频，
     * 蓝牙、车机、音量键都会跟着黏上来。
     */
    fun dismiss(context: Context, id: Int) {
        val app = context.applicationContext
        runCatching { nm(app)?.cancel(id) }
        holding.remove(id)
        if (holding.isEmpty()) releaseSession()
    }

    /**
     * 把本轮卡片的文案写进 session metadata。
     *
     * 媒体卡的大标题取 `METADATA_KEY_TITLE`，次行取 `METADATA_KEY_ARTIST`。
     * 所以「支出 ¥25.00」放 title，「微信 · 待确认」放 artist，岛的形态才像一张账单卡，
     * 而不是一个正在放歌的播放器。
     */
    private fun applyMeta(s: MediaSession, title: String, text: String) {
        runCatching {
            s.setMetadata(
                MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, text)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, HOLD_MS)
                    .build()
            )
        }
    }

    private fun releaseSession() {
        val s = session ?: return
        runCatching {
            s.setPlaybackState(
                PlaybackState.Builder()
                    .setState(PlaybackState.STATE_NONE, 0L, 0f)
                    .build()
            )
            s.isActive = false
        }
    }

    /**
     * 记住"12 秒后必须收"，并在这 12 秒里保持播放态。
     *
     * 为什么要有播放态：SystemUI 判定"这是播放类"才给岛。没有 PLAYING，媒体通知只是一个
     * 普通可见通知，不上岛——这正是 v0.13.4 那次"媒体要等一分钟才上岛"的原因之一。
     */
    private fun scheduleDismiss(context: Context, id: Int) {
        main.postDelayed({
            runCatching { dismiss(context, id) }
        }, HOLD_MS)
    }

    private fun ensureSession(app: Context): MediaSession {
        session?.let { s ->
            runCatching {
                s.setPlaybackState(
                    PlaybackState.Builder()
                        .setState(PlaybackState.STATE_PLAYING, System.currentTimeMillis(), 1f)
                        .build()
                )
                s.isActive = true
            }
            return s
        }
        val s = MediaSession(app, "XM记账").apply {
            setFlags(
                MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS
            )
            setMetadata(
                MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, "XM记账")
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, "记账提醒")
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, HOLD_MS)
                    .build()
            )
            setPlaybackState(
                PlaybackState.Builder()
                    .setState(PlaybackState.STATE_PLAYING, System.currentTimeMillis(), 1f)
                    .build()
            )
            isActive = true
        }
        session = s
        return s
    }
}
