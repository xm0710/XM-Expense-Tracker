package com.xm.expense.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FactCheck
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.xm.expense.domain.BillType
import com.xm.expense.domain.CaptureKind
import com.xm.expense.domain.Money
import com.xm.expense.domain.UpdateChecker
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.xm.expense.util.AppPermissions
import com.xm.expense.util.BugReport
import com.xm.expense.util.CheckReminder
import com.xm.expense.util.UpdateDownloader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 从 SAF uri 里取显示文件名。 */
private fun queryName(context: Context, uri: android.net.Uri): String? = runCatching {
    context.contentResolver.query(uri, null, null, null, null)?.use { c ->
        val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
        if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
    }
}.getOrNull()

/**
 * 打开外部链接。
 *
 * Markdown 渲染层已经只放行 https，这里是第二道闸——UI 层不信任调用方，
 * 万一以后有人从别处调进来，也不会把 `javascript:` 交给浏览器。
 */
private fun openExternalUrl(context: Context, url: String) {
    if (!url.startsWith("https://", ignoreCase = true)) return
    runCatching {
        context.startActivity(
            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

/**
 * 页面层级：只用来决定转场方向。
 *
 * 一级 = 底部导航三格；二级 = 抽屉里的账本/设置、首页顶栏的报表/日历；
 * 三级 = 长文详情（从设置点进去）。层数变大时从右侧推进来，变小时反向。
 */
private fun depthOf(page: AppPage): Int = when (page) {
    AppPage.Main -> 0
    AppPage.Ledger, AppPage.Settings, AppPage.Report, AppPage.Calendar -> 1
    is AppPage.Doc -> 2
}

class MainActivity : ComponentActivity() {

    /** 每次回到前台 +1：驱动界面刷新权限状态和捕获列表。 */
    private val resumeTick = mutableStateOf(0)

    /** 点提醒通知进来时要落到「待核对」页；用一次性标记，消费掉就复位。 */
    private val wantCaptures = mutableStateOf(false)

    /** 小组件「+」进来：直接弹记一笔（v0.16）。 */
    private val wantAdd = mutableStateOf(false)

    /** 小组件「待还」行进来：落到账本页（v0.16）。 */
    private val wantLedger = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        readIntent(intent)
        setContent {
            XMExpenseTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = Palette.Paper
                ) {
                    AppRoot(resumeTick, wantCaptures, wantAdd, wantLedger)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readIntent(intent)
    }

    private fun readIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(CheckReminder.EXTRA_OPEN_CAPTURES, false)) {
            wantCaptures.value = true
        }
        // 小组件上的两个快捷入口（v0.16）
        if (intent.getBooleanExtra(EXTRA_OPEN_ADD, false)) wantAdd.value = true
        if (intent.getBooleanExtra(EXTRA_OPEN_LEDGER, false)) wantLedger.value = true
    }

    override fun onResume() {
        super.onResume()
        UpdateDownloader.appInForeground = true
        resumeTick.value++
    }

    override fun onPause() {
        super.onPause()
        UpdateDownloader.appInForeground = false
    }

    companion object {
        /** 小组件「+」：进来后直接弹出记一笔。 */
        const val EXTRA_OPEN_ADD = "openAdd"

        /** 小组件「待还」行：进来后落到账本页。 */
        const val EXTRA_OPEN_LEDGER = "openLedger"
    }
}

/** 自动检查的最小间隔：6 小时。冷启动每次都查会把用户逼疯。 */
private const val AUTO_CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L

@Composable
fun AppRoot(
    resumeTick: androidx.compose.runtime.MutableState<Int> = remember { mutableStateOf(0) },
    wantCaptures: androidx.compose.runtime.MutableState<Boolean> = remember { mutableStateOf(false) },
    wantAdd: androidx.compose.runtime.MutableState<Boolean> = remember { mutableStateOf(false) },
    wantLedger: androidx.compose.runtime.MutableState<Boolean> = remember { mutableStateOf(false) }
) {
    val context = LocalContext.current
    val state = remember { AppState(context) }
    val scope = rememberCoroutineScope()
    val tick by resumeTick
    val openCaptures by wantCaptures
    val openAdd by wantAdd
    val openLedger by wantLedger

    var tab by remember { mutableStateOf(0) }
    /**
     * 二级页面。抽屉里的「我的账本」「设置·关于」「公告」，以及首页顶栏的
     * 报表/日历，都走这里。不引入 Navigation 组件——目的地数量还没到需要它的程度。
     *
     * v0.12 起维护一条真实返回栈：page 只是栈顶的镜像，跳出页面一律走
     * navigate/popToMain，系统返回键也走同一条路。之前没有栈、也没有 BackHandler，
     * 按返回键直接 finish 掉 Activity → 从报表/日历/公告「返回桌面」。
     */
    var page by remember { mutableStateOf<AppPage>(AppPage.Main) }
    val backStack = remember { mutableStateListOf<AppPage>(AppPage.Main) }
    var showAddBill by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf<BillDraft?>(null) }
    /** 非空 = 正在修改这笔已记下的账单。 */
    var editingBill by remember { mutableStateOf<com.xm.expense.domain.Bill?>(null) }
    var showNewPeriod by remember { mutableStateOf(false) }
    var showEditPeriod by remember { mutableStateOf(false) }
    var showAddIntent by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var showPeriodSummary by remember { mutableStateOf(false) }
    var showMealFloor by remember { mutableStateOf(false) }
    var updatePrompt by remember { mutableStateOf<UpdateChecker.Release?>(null) }
    var toast by remember { mutableStateOf("") }

    // ---- 统一导航：所有跳页都过这里，栈和 page 永远同步 ----
    fun navigate(target: AppPage) {
        if (target == page) return
        backStack.add(target)
        page = target
    }

    /** 返回上一级。已在栈顶（首页）时返回 false，交给调用方决定是否退出。 */
    fun popBack(): Boolean {
        if (backStack.size <= 1) return false
        backStack.removeAt(backStack.lastIndex)
        page = backStack.last()
        return true
    }

    /** 回主页：清掉整条子页栈（底部导航切换 / 从通知进来）。 */
    fun popToMain() {
        backStack.clear()
        backStack.add(AppPage.Main)
        page = AppPage.Main
    }

    // 回到前台：从系统设置授权回来、后台捕获到新通知，都要能看到最新状态
    LaunchedEffect(tick) { state.refresh() }

    // 从提醒通知点进来：直接落到底部导航的「待核对」
    LaunchedEffect(openCaptures) {
        if (!openCaptures) return@LaunchedEffect
        popToMain()
        showPeriodSummary = false
        tab = 2
        wantCaptures.value = false
    }

    // 小组件「+」：回到首页并直接弹记一笔（v0.16）
    LaunchedEffect(openAdd) {
        if (!openAdd) return@LaunchedEffect
        popToMain()
        tab = 0
        showAddBill = true
        wantAdd.value = false
    }

    // 小组件「待还」行：落到账本页（v0.16）
    LaunchedEffect(openLedger) {
        if (!openLedger) return@LaunchedEffect
        popToMain()
        navigate(AppPage.Ledger)
        wantLedger.value = false
    }

    val localVersion = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
        }.getOrDefault("")
    }
    val localCode = remember(localVersion) { UpdateChecker.parseVersionCode(localVersion) }

    // 导出：SAF 选位置，不申请任何存储权限
    var pendingExport by remember { mutableStateOf<String?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val kind = pendingExport
        pendingExport = null
        if (uri == null || kind == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val text = when (kind) {
                "json" -> state.exportJson()
                "csv" -> state.exportCsv()
                else -> BugReport.build(context, state.prefs, state.healthStats())
            }
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
                true
            }.getOrDefault(false)
            withContext(Dispatchers.Main) {
                toast = if (ok) "已导出" else "导出失败"
            }
        }
    }

    // 导入：SAF 选文件，同样不需要存储权限
    var importFile by remember { mutableStateOf<Pair<String, ByteArray>?>(null) }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val loaded = runCatching {
                val name = queryName(context, uri) ?: "导入文件"
                val data = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (data == null) null else name to data
            }.getOrNull()
            withContext(Dispatchers.Main) {
                if (loaded == null) toast = "读取文件失败" else importFile = loaded
            }
        }
    }

    // 启动自动检查（节流）
    LaunchedEffect(Unit) {
        UpdateDownloader.refreshPending(context, state.prefs)
        if (!state.prefs.autoCheckUpdate) return@LaunchedEffect
        val now = System.currentTimeMillis()
        if (now - state.prefs.lastAutoUpdateCheckAt < AUTO_CHECK_INTERVAL_MS) return@LaunchedEffect
        state.prefs.lastAutoUpdateCheckAt = now
        val outcome = UpdateDownloader.check(
            repo = UpdateChecker.REPO,
            localCode = localCode,
            prefs = state.prefs,
            allowAlpha = state.prefs.devVerified && state.prefs.devChannel == "alpha",
            localTag = localVersion
        )
        // 后台自动检查失败一律静默：用户没主动问，就别用红字打扰。
        if (outcome is UpdateDownloader.CheckOutcome.Update) {
            val r = outcome.release
            if (state.prefs.notifiedVersion != r.tagName) {
                state.prefs.notifiedVersion = r.tagName
                updatePrompt = r
            }
        }
    }

    // 底部导航只留三格：报表和日历从首页顶栏进，不占常驻位置
    val navItems = listOf(
        NavItem("首页", Icons.Outlined.Home),
        NavItem("流水", Icons.Outlined.ReceiptLong),
        NavItem("待核对", Icons.Outlined.FactCheck, badge = state.pendingCaptures.size)
    )

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val drawerScope = rememberCoroutineScope()

    /**
     * 系统返回键：先把最上层的弹窗/抽屉/编辑态收掉，再退页面栈。
     * Compose 的 Dialog 自带返回拦截（onDismissRequest），这里兜住页面层；
     * 到首页再按一次才 finish，避免误触把用户弹回桌面。
     */
    val activity = context as? android.app.Activity
    BackHandler {
        when {
            showAddBill -> showAddBill = false
            draft != null -> draft = null
            editingBill != null -> editingBill = null
            showNewPeriod -> showNewPeriod = false
            showEditPeriod -> showEditPeriod = false
            showAddIntent -> showAddIntent = false
            showClearConfirm -> showClearConfirm = false
            showMealFloor -> showMealFloor = false
            updatePrompt != null -> updatePrompt = null
            importFile != null -> importFile = null
            showPeriodSummary -> showPeriodSummary = false
            drawerState.isOpen -> drawerScope.launch { drawerState.close() }
            popBack() -> Unit
            else -> activity?.finish()
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = Palette.Paper,
                drawerShape = RoundedCornerShape(0.dp),
                modifier = Modifier.width(300.dp)
            ) {
                SettingsDrawer(
                    unreadAnnouncements = state.unreadAnnouncements,
                    onOpenLedger = {
                        popToMain()
                        navigate(AppPage.Ledger)
                        drawerScope.launch { drawerState.close() }
                    },
                    onOpenSettings = {
                        popToMain()
                        navigate(AppPage.Settings)
                        drawerScope.launch { drawerState.close() }
                    }
                )
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            Box(modifier = Modifier.weight(1f)) {
                // 页面转场：进二级页从右侧轻推进来，返回时反向。
                // 之前这里是直接替换，从抽屉点「设置」看不出点没点上——
                // 抽屉收起的动画和页面切换是两件事，只有页面也动了，反馈才完整。
                AnimatedContent(
                    targetState = page,
                    transitionSpec = {
                        val forward = depthOf(targetState) >= depthOf(initialState)
                        val spec = tween<IntOffset>(durationMillis = 240)
                        val fade = tween<Float>(durationMillis = 180)
                        if (forward) {
                            (slideInHorizontally(spec) { it / 5 } + fadeIn(fade)) togetherWith
                                (slideOutHorizontally(spec) { -it / 5 } + fadeOut(fade))
                        } else {
                            (slideInHorizontally(spec) { -it / 5 } + fadeIn(fade)) togetherWith
                                (slideOutHorizontally(spec) { it / 5 } + fadeOut(fade))
                        }
                    },
                    label = "pageTransition"
                ) { current ->
                when (current) {
                    is AppPage.Ledger -> LedgerPage(
                        state = state,
                        onBack = { popBack() },
                        onNewPeriod = { showNewPeriod = true },
                        onEditPeriod = { showEditPeriod = true },
                        onOpenPeriodSummary = {
                            popToMain()
                            showPeriodSummary = true
                        },
                        onMessage = { toast = it }
                    )

                    is AppPage.Settings -> SettingsPage(
                        state = state,
                        localVersion = localVersion,
                        localCode = localCode,
                        onBack = { popBack() },
                        onExportJson = {
                            pendingExport = "json"
                            exportLauncher.launch("xm-expense-backup.json")
                        },
                        onExportCsv = {
                            pendingExport = "csv"
                            exportLauncher.launch("xm-expense-bills.csv")
                        },
                        onImport = {
                            importLauncher.launch(
                                arrayOf(
                                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                    "text/csv",
                                    "text/comma-separated-values",
                                    "application/zip",
                                    "application/octet-stream",
                                    "*/*"
                                )
                            )
                        },
                        onExportBugReport = {
                            pendingExport = "bug"
                            exportLauncher.launch("xm-expense-bugreport.txt")
                        },
                        onClearAll = { showClearConfirm = true },
                        onOpenDoc = { navigate(AppPage.Doc(it)) },
                        onUpdatePrompt = { updatePrompt = it },
                        onMessage = { toast = it }
                    )

                    is AppPage.Doc -> {
                        val doc = state.documents.firstOrNull { it.id == current.id }
                        // 打开即已读：徽标要跟着消失，否则用户以为没点对
                        LaunchedEffect(current.id) { state.markDocRead(current.id) }
                        if (doc == null) {
                            Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                                EmptyHint(
                                    title = "这篇内容不在了",
                                    body = "可能被清理或与当前版本不匹配。",
                                    actionLabel = "返回设置",
                                    onAction = { popBack() }
                                )
                            }
                        } else {
                            MarkdownPage(
                                title = doc.title,
                                bodyMd = doc.bodyMd,
                                onBack = { popBack() },
                                onOpenLink = { url -> openExternalUrl(context, url) }
                            )
                        }
                    }

                    AppPage.Main -> if (showPeriodSummary) {
                        PeriodSummaryScreen(state, onAddIntent = { showAddIntent = true })
                    } else {
                        when (tab) {
                            0 -> HomeScreen(
                                state = state,
                                onAddBill = { showAddBill = true },
                                onNewPeriod = { showNewPeriod = true },
                                onOpenDrawer = { drawerScope.launch { drawerState.open() } },
                                onOpenCalendar = { navigate(AppPage.Calendar) },
                                onOpenReport = { navigate(AppPage.Report) },
                                onOpenCaptures = { tab = 2 },
                                onEditBill = { editingBill = it },
                                onEditMealFloor = { showMealFloor = true },
                                onOpenLedger = { navigate(AppPage.Ledger) }
                            )
                            1 -> FlowScreen(
                                state = state,
                                onOpenDrawer = { drawerScope.launch { drawerState.open() } },
                                onEditBill = { editingBill = it }
                            )
                            else -> CapturesScreen(
                                state = state,
                                onOpenDrawer = { drawerScope.launch { drawerState.open() } },
                                onConfirm = { c ->
                                    draft = BillDraft(
                                        amountYuan = Money.toPlain(c.amountCents),
                                        note = listOf(c.source, c.merchant)
                                            .filter { it.isNotBlank() }
                                            .joinToString(" · "),
                                        date = c.date,
                                        captureId = c.id,
                                        // 退款必须落成 REFUND：落成 INCOME 会让「收入」虚高，
                                        // 落成 EXPENSE 更糟——同一笔钱先记支出、再记一次支出。
                                        type = when (c.kind) {
                                            CaptureKind.INCOME -> BillType.INCOME
                                            CaptureKind.REFUND -> BillType.REFUND
                                            else -> BillType.EXPENSE
                                        },
                                        // 来源先当默认标签：入账后还能改，
                                        // 但用户搜「微信支付」时能立刻对上
                                        tags = c.source
                                    )
                                },
                                onOpenSettings = { navigate(AppPage.Settings) },
                                onMessage = { toast = it },
                                onEditBill = { editingBill = it }
                            )
                        }
                    }

                    AppPage.Report -> ReportScreen(
                        state = state,
                        onBack = { popBack() },
                        onAddBill = { showAddBill = true }
                    )

                    AppPage.Calendar -> CalendarScreen(
                        state = state,
                        onBack = { popBack() },
                        onAddBill = { showAddBill = true },
                        onEditBill = { editingBill = it }
                    )
                }
                }
            }

            BottomNav(
                items = navItems,
                selected = if (page == AppPage.Main) tab else -1,
                onSelect = {
                    popToMain()
                    showPeriodSummary = false
                    tab = it
                },
                modifier = Modifier.navigationBarsPadding()
            )
        }
    }

    if (showAddBill) {
        AddBillDialog(
            state = state,
            onDismiss = { showAddBill = false },
            onSaved = { toast = it },
            onCreatePeriod = { showNewPeriod = true }
        )
    }
    if (showMealFloor) MealFloorDialog(state = state, onDismiss = { showMealFloor = false })
    draft?.let { d ->
        AddBillDialog(
            state = state,
            onDismiss = { draft = null },
            draft = d,
            onSaved = { toast = it },
            onCreatePeriod = { showNewPeriod = true }
        )
    }
    editingBill?.let { b ->
        AddBillDialog(
            state = state,
            onDismiss = { editingBill = null },
            editing = b,
            onSaved = { toast = it },
            onCreatePeriod = { showNewPeriod = true }
        )
    }
    if (showNewPeriod) NewPeriodDialog(state) { showNewPeriod = false }
    if (showEditPeriod) EditPeriodDialog(state) { showEditPeriod = false }
    if (showAddIntent) AddIntentDialog(state) { showAddIntent = false }
    importFile?.let { (name, data) ->
        ImportDialog(
            state = state,
            fileName = name,
            bytes = data,
            onDismiss = { importFile = null },
            onDone = { msg ->
                importFile = null
                toast = msg
            }
        )
    }
    if (showClearConfirm) {
        ConfirmDialog(
            title = "清空全部数据",
            body = "所有账期、账单、意向都会被删除，且无法恢复。确定已经导出备份了吗？",
            confirmLabel = "确认清空",
            onConfirm = { state.clearAll(); toast = "已清空" },
            onDismiss = { showClearConfirm = false }
        )
    }
    updatePrompt?.let { r ->
        UpdatePromptDialog(
            tag = r.tagName,
            notes = UpdateChecker.dialogNotes(r.notes),
            onDownload = { UpdateDownloader.download(context, r, state.prefs.updateSource) },
            onDismiss = { updatePrompt = null }
        )
    }
    if (toast.isNotBlank()) {
        LaunchedEffect(toast) {
            kotlinx.coroutines.delay(1800)
            toast = ""
        }
        ToastBar(toast)
    }
}

/** 底部轻提示条。 */
@Composable
fun ToastBar(message: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .padding(16.dp),
        contentAlignment = Alignment.BottomCenter
    ) {
        BrutalCard(borderColor = Palette.Ink, background = Palette.Ink) {
            Text(message, color = Palette.Paper, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** 更新面板：检查 / 选源 / 下载 / 安装 / 公告。 */
@Composable
fun UpdatePanel(
    context: Context,
    localVersion: String,
    localCode: Int,
    prefs: com.xm.expense.data.Prefs,
    onPrompt: (UpdateChecker.Release) -> Unit,
    onMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val dlState by UpdateDownloader.state.collectAsState()
    var checking by remember { mutableStateOf(false) }
    var source by remember { mutableStateOf(prefs.updateSource) }
    var lastRelease by remember { mutableStateOf<UpdateChecker.Release?>(null) }
    /** 上一次检查失败的原因。和「已是最新」严格分开，见 CheckOutcome 的注释。 */
    var checkError by remember { mutableStateOf("") }
    val lifecycleOwner = LocalLifecycleOwner.current
    var canInstallUnknown by remember { mutableStateOf(AppPermissions.canInstallUnknownApps(context)) }
    var pendingInstallFile by remember { mutableStateOf<java.io.File?>(null) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event != Lifecycle.Event.ON_RESUME) return@LifecycleEventObserver
            canInstallUnknown = AppPermissions.canInstallUnknownApps(context)
            val file = pendingInstallFile
            if (canInstallUnknown && file != null) {
                pendingInstallFile = null
                val started = UpdateDownloader.install(context, file)
                if (!started) onMessage("安装包无法打开，请重新下载后再试")
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    SettingsGroup(title = "版本与更新") {
        Text(
            "当前 v$localVersion · 记账不联网，只有这里会访问 GitHub；下载源连不上就换一个。",
            style = MaterialTheme.typography.bodyMedium,
            color = Palette.Muted
        )

        Spacer(Modifier.height(10.dp))
        Text("下载源", style = LabelStyle, color = Palette.Muted)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("github" to "GitHub", "mirror" to "镜像", "browser" to "浏览器").forEach { (key, label) ->
                ChoiceChip(label, source == key, Palette.Ink) {
                    source = key
                    prefs.updateSource = key
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        when (val s = dlState) {
            is UpdateDownloader.DownloadState.Progress -> {
                Text(
                    if (s.total > 0) "下载中 ${s.percent}%" else "正在连接…",
                    style = MoneySmall
                )
                Spacer(Modifier.height(6.dp))
                Bar(if (s.total > 0) s.percent / 100.0 else 0.0, Palette.Ink)
                Spacer(Modifier.height(10.dp))
                GhostButton("取消下载", { UpdateDownloader.cancel() }, modifier = Modifier.fillMaxWidth())
            }
            is UpdateDownloader.DownloadState.Ready -> {
                Text("${s.tag} 已下载并校验通过", style = MoneySmall, color = Palette.Base)
                if (!canInstallUnknown) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "系统还不允许 XM记账 安装应用。点下面按钮进入授权页，允许后返回会自动继续安装。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Flex
                    )
                }
                Spacer(Modifier.height(10.dp))
                PrimaryButton(
                    if (canInstallUnknown) "立即安装" else "允许安装未知应用",
                    onClick = {
                        if (!canInstallUnknown) {
                            pendingInstallFile = s.file
                            runCatching {
                                context.startActivity(AppPermissions.unknownSourcesIntent(context))
                            }.onFailure {
                                pendingInstallFile = null
                                onMessage("打不开安装权限设置，请手动到系统设置中允许安装未知应用")
                            }
                        } else {
                            val started = UpdateDownloader.install(context, s.file)
                            if (!started) onMessage("安装包无法打开，请重新下载后再试")
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            is UpdateDownloader.DownloadState.Failed -> {
                Text(s.message, style = MaterialTheme.typography.bodyMedium, color = Palette.Red)
                Spacer(Modifier.height(10.dp))
                GhostButton("重试", {
                    lastRelease?.let { UpdateDownloader.download(context, it, source) }
                }, modifier = Modifier.fillMaxWidth())
            }
            UpdateDownloader.DownloadState.Idle -> {
                PrimaryButton(
                    if (checking) "检查中…" else "检查更新",
                    onClick = {
                        if (checking) return@PrimaryButton
                        checking = true
                        checkError = ""
                        scope.launch {
                            val outcome = UpdateDownloader.check(
                                repo = UpdateChecker.REPO,
                                localCode = localCode,
                                prefs = prefs,
                                allowAlpha = prefs.devVerified && prefs.devChannel == "alpha",
                                localTag = localVersion
                            )
                            checking = false
                            when (outcome) {
                                is UpdateDownloader.CheckOutcome.Update -> {
                                    lastRelease = outcome.release
                                    onPrompt(outcome.release)
                                }
                                UpdateDownloader.CheckOutcome.UpToDate -> {
                                    lastRelease = null
                                    onMessage("已是最新版本")
                                }
                                is UpdateDownloader.CheckOutcome.Failed -> {
                                    // 网络没通 ≠ 没有新版本。必须明说，否则用户会以为版本到顶了。
                                    lastRelease = null
                                    checkError = outcome.reason
                                    onMessage(outcome.reason)
                                }
                            }
                        }
                    },
                    enabled = !checking,
                    modifier = Modifier.fillMaxWidth()
                )
                if (checkError.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        checkError,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Red
                    )
                    Spacer(Modifier.height(6.dp))
                    GhostButton(
                        "在浏览器打开 Releases 页面",
                        {
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(UpdateChecker.RELEASES_PAGE))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }.onFailure { onMessage("没有可用的浏览器") }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}
