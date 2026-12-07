# 超级岛：XMSF 投递层补丁包（未落地，等你拍板）

> 目的：把「HyperBridge 那套能真上岛的做法」精简到最小，只补 XM记账 缺的那一步。
> 状态：**已于 v0.13.1 落地**（2026-12-07）。`XmsfGate.kt` / `IslandPoster.kt` 已进
> `00_Source/app/src/main/java/com/xm/expense/util/island/`，测试与出包均已完成。
> 本文保留为**设计依据与取舍记录**，改动实现时请同步这里。
> 日期：2026-12-07

---

## 1. 先说结论：缺的不是 JSON，是掐网

对照 `D4vidDf/HyperBridge` 源码逐行比过，你 v0.12 的失败原因和它的成功原因是同一个位置：

| | 你 v0.12 | HyperBridge |
|---|---|---|
| 岛参数 JSON | `FocusNotification.buildPayload()`，`param_v2` / `param_island` / `bigIslandArea` 都在，结构没问题 | kit 的 `buildJsonParam()`，结构一致 |
| APP_ID | 没有（也没有，个人包本来就拿不到） | **源码与 kit 的 class 里都搜不到 APP_ID 字样** |
| notify 之前 | 直接发 | 先用 Shizuku 的 shell 身份把 `com.xiaomi.xmsf` 的网络掐断，notify 完 1 秒恢复 |
| 结果 | 系统先鉴权、后渲染 → 鉴权失败 → 参数解析失败 → 通知被吞成轻提示 | 鉴权请求出不去 → SystemUI 退回信任本地参数 → 上岛 |

那句“必须配 APP_ID 并验证签名”只对**官方接入**成立。HyperBridge 走的是另一条：不伪造身份，
而是让鉴权**暂时失效**。文档里也把这条明确写成 *Shizuku unlocks CN ROM compatibility*。

代码里对应三处：`ShizukuManager.notifyInPlace()` → `XmsfNetworkHelper` → `ShizukuHook`，
本质就是 `setFirewallChainEnabled(9, true)` + `setUidFirewallRule(9, xmsfUid, DENY)`。

**顺带纠正一条旧结论**：`.workbuddy/memory/2026-12-07.md` 里记的「Shizuku 只解决白名单/保活，
平台 scope 给不了」对**玄戒工具箱**成立，对 HyperBridge 不成立——它压根没申请 scope，
是把鉴权绕过去了。

## 2. 为什么不用引 `hyperisland_kit`

实测了 Maven 上的 `hyperisland_kit:0.4.5`（AAR + POM 都拉下来了）：

| 项 | 值 | 你的工程 | 后果 |
|---|---|---|---|
| `minSdk` | 26 | 24 | 合并清单失败，得抬到 26 或加 `tools:overrideLibrary` |
| Kotlin 元数据 | 2.2.21 | 编译器 2.0.20 | 直接报 incompatible metadata |
| `core-ktx` | 1.17.0 | 1.13.1 / compileSdk 35 | 要求 compileSdk 36，且 AGP 8.6.1 压不住 |

为了一个岛卡片去升 Kotlin + AGP + compileSdk，收益不成比例。而它干的事你已经有 90%：
`FocusNotification.buildPayload()` 就是同一个 `param_v2` 结构。

所以本补丁 **零新依赖**，只补投递层，`build.gradle.kts` 一行不改。

## 3. 落地四步（约 20 分钟）

### 第 1 步：拷两个源文件

```
01_Analysis/超级岛-XMSF投递层/XmsfGate.kt      → 00_Source/app/src/main/java/com/xm/expense/util/island/XmsfGate.kt
01_Analysis/超级岛-XMSF投递层/IslandPoster.kt  → 00_Source/app/src/main/java/com/xm/expense/util/island/IslandPoster.kt
```

### 第 2 步：拷测试

```
01_Analysis/超级岛-XMSF投递层/IslandPosterTest.kt → 00_Source/app/src/test/java/com/xm/expense/IslandPosterTest.kt
```

### 第 3 步：改 `util/BudgetIsland.kt` 末段

```kotlin
// 改前（第 134~137 行）
val notification: Notification = builder.build()
val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
nm.notify(NOTIFY_ID, notification)
true

// 改后
val notification: Notification = builder.build()
// 能上岛就上岛（内部先掐 xmsf 网络，成功才挂参数），任何一步失败都原样发干净通知
IslandPoster.post(app, NOTIFY_ID, notification) {
    FocusNotification.buildPayload(
        title,
        listOf(text, riskText).filter { it.isNotBlank() }.joinToString(" · "),
        title
    )
}
```

记得加 `import com.xm.expense.util.island.IslandPoster`。`FocusNotification` 已在同包，不用改。

> 注意：`BudgetIsland` 那段整体包在 `runCatching { ... }.getOrDefault(false)` 里，
> `IslandPoster.post` 返回 Boolean，直接当最后一行表达式即可，不要写 `return`。

### 第 4 步：改 `data/Prefs.kt` 的 `islandEnabled` 默认值

```kotlin
// 改前（第 160~162 行）：默认开
var islandEnabled: Boolean
    get() = sp.getBoolean("island_enabled", true)

// 改后：默认关，先在真机上点开验证，验证通过再决定是否改回 true
var islandEnabled: Boolean
    get() = sp.getBoolean("island_enabled", false)
```

同时把它的 KDoc 从「焦点通知适配开关」改成「**真挂岛参数**开关（需要 Shizuku）」，
并注明默认关的理由：v0.12 出过事，这功能必须由用户主动打开。

## 4. 守卫要跟着改（这条不能省）

`GuardTest` 现在那条「记账与核对通知绝不许塞岛参数」是 v0.12.1 立的，语义要**反转一半**：
不允许任何业务文件自己塞参数（保持），但允许经 `IslandPoster` 这一条唯一通道挂载。

替换成：

```kotlin
@Test
fun `岛参数只能经 IslandPoster 挂载且必须先掐网`() {
    // v0.12 事故：参数先挂上再 notify，鉴权失败 → 整条通知被吞。
    // 现在只留一条路：IslandPoster 内部「先 block 成功，再 putString」。
    val poster = src("util/island/IslandPoster.kt")
    val blockAt = poster.indexOf("XmsfGate.block(")
    val putAt = poster.indexOf("putString")
    assertTrue("必须先掐网再挂参数，顺序反了就是 v0.12 复现", blockAt in 0..putAt)

    val focus = src("util/FocusNotification.kt")
    assertTrue(
        "attach 保持 no-op：谁都不许绕过 IslandPoster 直接挂",
        focus.substring(focus.indexOf("fun attach(")).contains("): Boolean = false")
    )

    for (file in listOf("util/BudgetIsland.kt", "util/CheckReminder.kt")) {
        val code = src(file).lines()
            .filter { !it.trim().startsWith("*") && !it.trim().startsWith("//") }
            .joinToString("\n")
        assertFalse("$file 不许自己塞岛参数", code.contains("miui.focus.param"))
        assertFalse("$file 不许直接调 FocusNotification.attach", code.contains("FocusNotification.attach"))
    }
}
```

**按你们的铁律，写完守卫必须故意注入一次确认会红**：把 `IslandPoster` 里的
`putString` 挪到 `XmsfGate.block` 之前 → 第一条断言必须失败。验证完恢复并 `git diff` 确认无残留。

## 5. 验收

1. 全量测试（debug + release）应比现在多 4 项，全绿：

   ```bash
   cd E:/Projects/XM-Expense-Tracker/00_Source
   JAVA_HOME=E:/DevTools/jdk-17 ANDROID_HOME=E:/DevTools/android-sdk \
   GRADLE_USER_HOME=E:/DevTools/gradle-home \
   E:/DevTools/gradle-8.7/bin/gradle.bat --console=plain test
   ```
2. 真机自测（**只装你自己的手机，不要装 adb 里看到的其他设备**）：
   - 设置页打开【预算提醒上岛】和新的真挂岛开关；
   - 记一笔支出 → 看岛有没有出现、通知栏是否仍有正常条目；
   - 关键观察点：**通知还在不在**。只要通知在、岛没出，就说明掐网这条没生效（退回干净通知，安全）；
     通知消失了才是危险信号，立刻关开关并记下 HyperOS 版本。
3. 只有第 2 步确认「岛出现 + 通知也在」之后，才谈默认值和公告。

## 6. 已知风险（必须如实告知）

| 风险 | 说明 | 兜底 |
|---|---|---|
| 灰名单 API 被拦 | `setUidFirewallRule` 是 `@hide`，Android 9+ 的隐藏 API 限制可能拦反射 | 拦了就是 `block=false` → 不挂参数 → 发干净通知，不会丢通知 |
| 版本白名单 | 若小米按包名/签名做前置白名单，掐网也救不了 | 同样降级成干净通知；这条路就彻底放弃，回到「用户装 HyperIsland 模块」 |
| HyperOS 升级失效 | 私有协议 + 逆向修正，随时可能变 | 同上，开关关掉即可 |
| 小米推送延迟 1 秒 | 掐网窗口内 xmsf 不可用 | 窗口固定 1 秒，不累积 |
| 需要 Shizuku 授权 | 免 root，但用户得装并授权 | 你项目已有 `dev.rikka.shizuku:api:13.1.5`，不新增依赖 |

## 7. 需求与分工（2026-12-07 更新）

- **基线版本 v0.13.1**（versionCode 18）。本文按 v0.13 现状写，v0.13.1 已按其落地。
- **需求（用户拍板）**：岛上只要识别到 **支出 / 收入 / 待确认**，三类都要出卡片。
- **落地状态**：已实现并通过 328 项单测（debug + release），产物 `02_Output/app-release-v0.13.1.apk`。
- 与本节原计划的差异：`FocusNotification.buildPayload` 的 `timeout` **没有**提成参数
  （协议语义未经验证，`GuardTest` 也钉住了 `-1`），待确认卡片同样用 `-1`（约 5 秒收起），
  通知本体留在通知栏，点通知一样进核对页。

### 7.1 三类卡片规格

| 卡片 | 触发点 | 岛内容 | 通知 id |
|---|---|---|---|
| 支出 | `BudgetIsland.notifyTransaction(kind = EXPENSE)`，入账成功后 | 「支出 ¥25.00」+ 余额 / 底线 / 可自由支配，触线加风险行 | 与收入共用 4301，刷新式覆盖 |
| 收入 | 同上 `kind = INCOME`（退款冲减仍走 REFUND 分支） | 「收入 ¥2000.00」+ 余额 / 底线 / 可自由支配 | 共用 4301 |
| 待确认 | `PaymentNotificationListener` 抓到支付通知、成功落入 `captures` 之后 | 「微信支付 ¥23.5 待确认」，点岛直达确认页 | **独立 id（建议 4302）** |

四条必须遵守的细节：

1. 三类都只能走 `IslandPoster.post(...)`，参数各自用 `FocusNotification.buildPayload` 生成，不许旁路挂 extras。
2. **待确认是新增触发点**：现在 `PaymentNotificationListener` 只落库、不推送。需要在落库成功后补一次推送；
   `Prefs.captureEnabled` 关闭时不能推，否则等于绕过了用户的开关。
3. **待确认卡片的点击目标必须是确认页**（`CapturesPage`），不能只进首页；收支卡片才进首页。
4. **两类 id 必须不同**。共用一个 id 会被系统当成同一条通知刷新，用户永远只看到最后来的那一类。

额外一处小改动：`FocusNotification.buildPayload` 的 `timeout` 目前写死 `-1`（5 秒收起），
适用于收支这类「看一眼就走」的卡片；待确认卡片要给用户留出点的时间，需要把 `timeout` 提成
带默认值的参数（默认 `-1`，待确认传更长值）。`FocusNotificationTest` 里那条
「一次性提醒用超时自动收起来」的断言靠默认值就能继续绿。

## 附：来源

- HyperBridge 仓库（Apache-2.0）：https://github.com/D4vidDf/HyperBridge
- 投递逻辑：`service/NotificationReaderService.kt`（`miui.focus.param` 挂载）、
  `util/ShizukuManager.kt`（掐网 → notify → 恢复）、`integration/shizuku/ShizukuHook.kt`（防火墙调用）
- 岛参数 SDK（Apache-2.0，本补丁未采用）：https://github.com/D4vidDf/HyperIsland-ToolKit
- 官方文档对 Shizuku 的定位：https://hyper-bridge.app/docs/shizuku/
