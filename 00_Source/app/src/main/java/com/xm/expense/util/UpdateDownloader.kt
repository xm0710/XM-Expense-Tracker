package com.xm.expense.util

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import com.xm.expense.R
import com.xm.expense.data.Prefs
import com.xm.expense.domain.UpdateChecker
import com.xm.expense.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 线上更新：检查 GitHub Releases + 用户主动选源下载 + 系统包安装器安装。
 *
 * 状态机：无包 → 下载中 → 待安装 → 已安装/失效。
 *  - 「待安装」跨进程存活：落在 [Prefs] 的 pending* 字段，启动/进面板时复核。
 *  - 源三选一：github 直链 / mirror 镜像 / browser 浏览器拉取。
 *  - 校验：下载完成验 SHA-256（发布工作流追加到 Release 正文），不过判失效，绝不拉安装器。
 *  - 安装：复制到缓存目录 → FileProvider content:// → ACTION_VIEW 系统包安装器。
 *    App 自己不做确认框，强确认交给系统弹窗——PackageInstaller Session API
 *    在部分 OEM 上「无法拉起安装」，ACTION_VIEW 是所有 ROM 都认的老路径。
 */
object UpdateDownloader {

    sealed class DownloadState {
        object Idle : DownloadState()

        data class Progress(
            val percent: Int, val bytes: Long, val total: Long,
            val speedBps: Long = 0
        ) : DownloadState()

        data class Ready(val file: File, val tag: String) : DownloadState()

        data class Failed(val message: String) : DownloadState()
    }

    /**
     * 「检查更新」的三种结果。
     *
     * ⚠️ 不能把「请求失败」和「没有新版本」混成同一个 null：
     * 国内直连 api.github.com 经常超时，混在一起就会在根本没连上的时候
     * 告诉用户「已是最新版本」——那是假消息，用户会以为版本已经到顶了。
     */
    sealed class CheckOutcome {
        data class Update(val release: UpdateChecker.Release) : CheckOutcome()
        object UpToDate : CheckOutcome()
        data class Failed(val reason: String) : CheckOutcome()
    }

    /** 进程级作用域：更新页面的生命周期绑不住下载，也不该绑。 */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val state: StateFlow<DownloadState> = _state

    /** 串行化「启动下载 / 状态迁移」的判断与置位，杜绝快速双击并行下两份的竞态。 */
    private val startLock = Any()

    private var activeJob: Job? = null

    /** App 是否在前台：决定下载完成后是 Toast 就够还是要补一条通知。 */
    @Volatile
    var appInForeground: Boolean = false

    const val CHANNEL_UPDATE = "update"

    private const val MIRROR_PREFIX = "https://gh-proxy.com/"
    private const val NOTIFY_ID = 2101

    fun isDownloading(): Boolean = _state.value is DownloadState.Progress

    private fun updateDir(context: Context) =
        File(context.filesDir, "update").apply { mkdirs() }

    /**
     * 复核「待安装」状态：启动 / 进入更新管理时调用。
     *  ① pending 版本 ≤ 当前已装版本 → 已安装或被超越，删文件清状态；
     *  ② 文件还在且大小对得上 → 回到 Ready；
     *  ③ 丢了/大小不对 → 判失效，清 pending，绝不拉安装器。
     */
    fun refreshPending(context: Context, prefs: Prefs) {
        synchronized(startLock) {
            if (_state.value is DownloadState.Progress) return
            val appContext = context.applicationContext
            val path = prefs.pendingPath
            if (path.isBlank()) {
                sweep(appContext, null, alsoCache = true)
                return
            }
            val f = File(path)
            val pendingCode = UpdateChecker.parseVersionCode(prefs.pendingTag)
            val localCode = runCatching {
                UpdateChecker.parseVersionCode(
                    appContext.packageManager
                        .getPackageInfo(appContext.packageName, 0).versionName ?: ""
                )
            }.getOrDefault(-1)
            if (pendingCode > 0 && localCode > 0 && pendingCode <= localCode) {
                f.delete()
                prefs.clearPending()
                _state.value = DownloadState.Idle
                sweep(appContext, null, alsoCache = true)
                return
            }
            if (f.exists() && (prefs.pendingSize <= 0 || f.length() == prefs.pendingSize)) {
                _state.value = DownloadState.Ready(f, prefs.pendingTag)
                sweep(appContext, f, alsoCache = false)
            } else {
                f.delete()
                prefs.clearPending()
                _state.value = DownloadState.Idle
                sweep(appContext, null, alsoCache = true)
            }
        }
    }

    /**
     * 自动清扫往期或已安装的安装包。
     * keep = null 表示当前没有任何要保留的包，全清。
     * Ready 期间不动缓存副本：系统安装器可能正要读它。
     */
    private fun sweep(context: Context, keep: File?, alsoCache: Boolean) {
        runCatching {
            updateDir(context).listFiles()?.forEach {
                if (keep == null || it.absolutePath != keep.absolutePath) it.delete()
            }
            if (alsoCache) File(File(context.cacheDir, "install").apply { mkdirs() }, "update.apk").delete()
        }
    }

    /** 启动时异步清理：装完更新回来打开 App，旧安装包后台静默扫掉。 */
    fun cleanupAsync(context: Context, prefs: Prefs) {
        val appContext = context.applicationContext
        scope.launch(Dispatchers.IO) { refreshPending(appContext, prefs) }
    }

    /** 用户主动取消：停协程、删半成品、状态回 Idle。只取消下载，不动已完成的包。 */
    fun cancel() {
        synchronized(startLock) {
            activeJob?.cancel()
            activeJob = null
            if (_state.value is DownloadState.Progress) {
                _state.value = DownloadState.Idle
            }
        }
    }

    /**
     * 检查更新（挂起函数，调用方放在自己的 IO 上下文里）。
     * @param allowAlpha 开发者通道开关打开时为 true：alpha 也参与挑选
     * @param localTag 本机版本名，判断「是不是同一个包」与三通道排序
     * @param apiUrlOverride 仅供单测指向本地 server，正式调用传 null
     */
    suspend fun check(
        repo: String,
        localCode: Int,
        prefs: Prefs? = null,
        allowAlpha: Boolean = false,
        localTag: String = "",
        apiUrlOverride: String? = null
    ): CheckOutcome =
        withContext(Dispatchers.IO) {
            var conn: HttpURLConnection? = null
            try {
                conn = URL(apiUrlOverride ?: UpdateChecker.apiUrl(repo)).openConnection() as HttpURLConnection
                conn.requestMethod = "GET"
                conn.connectTimeout = 10000
                conn.readTimeout = 10000
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.setRequestProperty("User-Agent", "XMExpense-UpdateChecker")
                val code = conn.responseCode
                if (code != 200) return@withContext CheckOutcome.Failed("GitHub 返回 HTTP $code")

                val json = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                if (json.isBlank()) return@withContext CheckOutcome.Failed("GitHub 响应为空")

                val r = if (allowAlpha) UpdateChecker.pickBestAny(json) else UpdateChecker.pickBest(json)
                // 公告缓存与「是否有新版」无关：只要有 Release 就同步正文
                if (r != null && prefs != null) prefs.saveUpdateNotes(r.tagName, r.notes)

                when {
                    r == null -> CheckOutcome.UpToDate
                    r.apkUrl.isBlank() -> CheckOutcome.UpToDate
                    !UpdateChecker.isUpdateAvailable(r, localCode, localTag) -> CheckOutcome.UpToDate
                    else -> CheckOutcome.Update(r)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                CheckOutcome.Failed(describeFailure(e))
            } finally {
                runCatching { conn?.disconnect() }
            }
        }

    /**
     * 把网络异常翻译成用户看得懂的一句话。
     * 纯函数，可 JVM 单测——别让「超时」和「DNS 挂了」在界面上都变成同一句废话。
     */
    fun describeFailure(e: Throwable): String {
        val name = e::class.java.simpleName
        return when {
            e is java.net.UnknownHostException -> "连不上 GitHub（域名解析失败），检查网络后重试"
            e is java.net.SocketTimeoutException -> "连接 GitHub 超时，检查网络后重试"
            e is javax.net.ssl.SSLException -> "与 GitHub 建立安全连接失败，检查网络后重试"
            e is java.io.IOException -> "网络中断（$name），检查网络后重试"
            else -> "检查更新失败（$name）"
        }
    }

    /** 按用户选中的源执行更新动作。重复调用保护：下载中 / 同版本已 Ready 都忽略。 */
    fun download(context: Context, release: UpdateChecker.Release, source: String) {
        if (source == "browser") {
            openInBrowser(context, release)
            return
        }
        val appContext = context.applicationContext
        synchronized(startLock) {
            val cur = _state.value
            if (cur is DownloadState.Progress) return
            if (cur is DownloadState.Ready && cur.tag == release.tagName) return

            val prefs = Prefs(appContext)
            val oldPending = prefs.pendingPath
            if (oldPending.isNotBlank() && prefs.pendingTag != release.tagName) {
                File(oldPending).delete()
                prefs.clearPending()
                _state.value = DownloadState.Idle
            }

            // 在 launch 之前就置位：scope.launch 是异步调度的，
            // 若等协程体里再置位，快速双击会两次都读到 Idle。
            _state.value = DownloadState.Progress(0, 0, 0)
            UpdateDownloadService.start(appContext)
            activeJob = scope.launch {
                try {
                    toast(appContext, R.string.update_toast_started)

                    val url = when (source) {
                        "mirror" ->
                            if (release.apkUrl.contains("github.com")) MIRROR_PREFIX + release.apkUrl
                            else release.apkUrl
                        else -> release.apkUrl
                    }
                    if (release.apkUrl.isBlank()) {
                        fail(appContext, appContext.getString(R.string.update_failed_bad_url))
                        return@launch
                    }

                    val dir = updateDir(appContext)
                    dir.listFiles()?.forEach {
                        if (it.name != apkName(release.tagName)) it.delete()
                    }
                    val out = File(dir, apkName(release.tagName))

                    // 本地已有同版本完整包：校验通过直接进「待安装」，不重复下载
                    if (out.exists() && out.length() > 0) {
                        val remoteSize = headContentLength(url)
                        val sizeOk = remoteSize == null || remoteSize == out.length()
                        val shaOk = release.sha.isBlank() || sha256(out) == release.sha
                        if (sizeOk && shaOk) {
                            currentCoroutineContext().ensureActive()
                            markReady(appContext, out, release, R.string.update_toast_ready)
                            return@launch
                        }
                        out.delete()
                    }

                    try {
                        downloadTo(url, out, release)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        // 只有还是当前任务时才删：「取消→立刻重下」后新任务在写同一个文件
                        if (activeJob === currentCoroutineContext().job) out.delete()
                        throw e
                    }

                    val self = currentCoroutineContext().job
                    if (activeJob !== self) return@launch

                    if (!verify(out, release)) {
                        out.delete()
                        fail(appContext, appContext.getString(R.string.update_invalid))
                        return@launch
                    }
                    markReady(appContext, out, release, R.string.update_toast_ready)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val self = currentCoroutineContext().job
                    if (activeJob === self) {
                        fail(appContext, appContext.getString(R.string.update_toast_failed))
                    }
                } finally {
                    val self = coroutineContext.job
                    if (activeJob === self) activeJob = null
                }
            }
        }
    }

    private fun apkName(tag: String) = "xmexpense-$tag.apk"

    private suspend fun fail(context: Context, msg: String) {
        synchronized(startLock) { _state.value = DownloadState.Failed(msg) }
        toast(context, 0, raw = msg)
    }

    /**
     * 下载完成后的收尾：持久化待安装状态 → 自动拉起系统安装器。
     * 包在 NonCancellable 里：Ready 之后被取消的话提示全被跳过，
     * 用户看到的就是「下完了却什么都没发生」。
     */
    private suspend fun markReady(appContext: Context, out: File, release: UpdateChecker.Release, toastRes: Int) {
        withContext(NonCancellable) {
            val prefs = Prefs(appContext)
            prefs.pendingTag = release.tagName
            prefs.pendingSha = release.sha
            prefs.pendingSize = out.length()
            prefs.pendingPath = out.absolutePath
            synchronized(startLock) { _state.value = DownloadState.Ready(out, release.tagName) }
            toast(appContext, toastRes)
            val launched = launchInstaller(appContext, out)
            if (!launched && !appInForeground) notifyReady(appContext, release.tagName)
        }
    }

    private fun verify(out: File, release: UpdateChecker.Release): Boolean {
        if (out.length() <= 0) return false
        if (release.sha.isNotBlank() && sha256(out) != release.sha) return false
        return true
    }

    private fun sha256(file: File): String = runCatching {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrDefault("")

    /**
     * 单源下载：写入 out，进度带速度。
     * readTimeout 兼做停滞检测：12 秒没数据就断，算失败（用户可换源重试）。
     */
    private suspend fun downloadTo(url: String, out: File, release: UpdateChecker.Release) {
        var conn: HttpURLConnection? = null
        try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 10000
            conn.readTimeout = 12000
            conn.setRequestProperty("User-Agent", "XMExpense-Updater")
            val total = conn.contentLengthLong.let { if (it > 0) it else -1L }

            conn.inputStream.use { input ->
                out.outputStream().use { fos ->
                    val buf = ByteArray(8192)
                    var read = 0L
                    var lastPercent = -1
                    var lastReported = 0L
                    var sampleBytes = 0L
                    var sampleStart = System.currentTimeMillis()
                    var speedBps = 0L
                    while (true) {
                        // 阻塞读也要响应取消：否则 cancel 后协程会把文件下完
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        fos.write(buf, 0, n)
                        read += n
                        sampleBytes += n
                        val now = System.currentTimeMillis()
                        val elapsed = now - sampleStart
                        if (elapsed >= 400) {
                            speedBps = sampleBytes * 1000 / elapsed
                            sampleBytes = 0
                            sampleStart = now
                        }
                        if (total > 0) {
                            val percent = (read * 100 / total).toInt()
                            if (percent != lastPercent) {
                                lastPercent = percent
                                _state.value = DownloadState.Progress(percent, read, total, speedBps)
                            }
                        } else if (read - lastReported >= 100_000) {
                            lastReported = read
                            _state.value = DownloadState.Progress(0, read, total, speedBps)
                        }
                    }
                    fos.flush()
                }
            }

            if (total > 0 && out.length() != total) throw IllegalStateException("下载不完整")
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun headContentLength(url: String): Long? {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.requestMethod = "HEAD"
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            conn.setRequestProperty("User-Agent", "XMExpense-Updater")
            conn.contentLengthLong.takeIf { it > 0 }
        } catch (e: Exception) {
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private suspend fun toast(context: Context, resId: Int, raw: String? = null) {
        withContext(Dispatchers.Main) {
            val text = raw ?: if (resId != 0) context.getString(resId) else ""
            if (text.isNotBlank()) Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
        }
    }

    private fun notifyReady(context: Context, tag: String) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_UPDATE,
                    context.getString(R.string.update_notify_channel),
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val intent = Intent(context, MainActivity::class.java)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pi = PendingIntent.getActivity(
            context, NOTIFY_ID, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_UPDATE)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(context.getString(R.string.update_notify_title))
            .setContentText(context.getString(R.string.update_notify_text, tag))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(NOTIFY_ID, notification) }
    }

    /** 浏览器拉取：跳系统浏览器打开 APK 直链，App 不接管进度。 */
    fun openInBrowser(context: Context, release: UpdateChecker.Release): Boolean {
        if (release.apkUrl.isBlank()) return false
        val appContext = context.applicationContext
        val ok = runCatching {
            appContext.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(release.apkUrl))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        }.getOrDefault(false)
        if (ok) {
            runCatching {
                Toast.makeText(
                    appContext,
                    appContext.getString(R.string.update_toast_browser),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        return ok
    }

    /**
     * 安装「待安装」状态的包：复制到缓存目录 → FileProvider → 系统包安装器。
     * 缺「安装未知应用」授权时静默跳系统授权页，回来再点一次即可。
     */
    fun install(context: Context, file: File): Boolean {
        val appContext = context.applicationContext
        if (!file.exists()) {
            scope.launch { notifyInvalid(appContext) }
            return false
        }
        if (needsUnknownSourcesGrant(appContext)) return requestUnknownSources(appContext)
        scope.launch(Dispatchers.IO) { launchInstaller(appContext, file) }
        return true
    }

    private fun needsUnknownSourcesGrant(appContext: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !appContext.packageManager.canRequestPackageInstalls()

    private fun requestUnknownSources(appContext: Context): Boolean {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${appContext.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { appContext.startActivity(intent); true }.getOrDefault(false)
    }

    private suspend fun launchInstaller(appContext: Context, file: File): Boolean {
        if (!file.exists()) {
            notifyInvalid(appContext)
            return false
        }
        if (needsUnknownSourcesGrant(appContext)) return requestUnknownSources(appContext)

        val dst = File(File(appContext.cacheDir, "install").apply { mkdirs() }, "update.apk")
        val copied = withContext(Dispatchers.IO) {
            runCatching {
                file.inputStream().use { input -> dst.outputStream().use { input.copyTo(it) } }
                dst.length() > 0
            }.getOrDefault(false)
        }
        if (!copied) {
            notifyInvalid(appContext)
            return false
        }

        return withContext(Dispatchers.Main) {
            val uri = FileProvider.getUriForFile(
                appContext, "${appContext.packageName}.fileprovider", dst
            )
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            val launched = runCatching { appContext.startActivity(intent); true }
                .getOrElse {
                    runCatching {
                        appContext.startActivity(
                            Intent(Intent.ACTION_INSTALL_PACKAGE)
                                .setDataAndType(uri, "application/vnd.android.package-archive")
                                .addFlags(
                                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                        Intent.FLAG_ACTIVITY_NEW_TASK
                                )
                        )
                        true
                    }.getOrDefault(false)
                }
            if (!launched) notifyInvalid(appContext)
            launched
        }
    }

    private suspend fun notifyInvalid(appContext: Context) {
        fail(appContext, appContext.getString(R.string.update_invalid))
    }
}
