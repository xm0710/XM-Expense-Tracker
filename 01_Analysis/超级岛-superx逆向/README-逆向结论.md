# 超级岛 · superx 逆向：灵动蓝盒 1.7.1

> 本目录是 v0.13.11~v0.13.13 的取证实物与结论。生产从 v0.13.13 起走 superx 通道（`util/island/SuperxIsland.kt`），
> 媒体借道（`MediaIsland`）降级为回滚保留。结论先用一句话说完：
> **澎湃 OS 4 的岛要的不是只有 `miui.focus.param`，它还要 `notification.superx.*` 的显式声明 + `island_data` 正文包 + Android 16 的提升通知通道，三层缺一不给岛。**

## 样本

| 项 | 值 |
|---|---|
| 文件 | `base.apk(4).1`（微信接收，用户提供） |
| 包名 / 版本 | `com.lingdonglanhe.cjd` / versionName 1.7.1 / versionCode 20 |
| 大小 / SHA-256 | 3,257,279 字节 / `31289407515b124403282fc27f7552ac4b7b94000d09b7a80446249dff23832e` |
| SDK | minSdk 24 / targetSdk 36 / compileSdk 37 |
| 关键权限 | `POST_NOTIFICATIONS`、**`POST_PROMOTED_NOTIFICATIONS`**、`moe.shizuku.manager.permission.API_V23`、自定义 `...permission.VIVO_ISLAND_BRIDGE` |

样本本身不入库（第三方包，体积也没必要）。要复现，把这个文件放回任意路径，按下面步骤重跑即可。

## 怎么复现（本机已具备的工具）

```powershell
# 1) 清单与权限
& 'E:\DevTools\android-sdk\build-tools\36.0.0\aapt2.exe' dump badging <apk>
& 'E:\DevTools\android-sdk\build-tools\36.0.0\aapt2.exe' dump xmltree --file AndroidManifest.xml <apk>

# 2) 抽 classes.dex（PowerShell 自带 ZipFile，不必装 unzip）
Add-Type -AssemblyName System.IO.Compression.FileSystem
$z=[IO.Compression.ZipFile]::OpenRead(<apk>)
[IO.Compression.ZipFileExtensions]::ExtractToFile(($z.Entries | ? FullName -eq 'classes.dex'), 'classes.dex', $true)

# 3) 反汇编（build-tools 自带 dexdump，不需要 jadx/apktool）
& 'E:\DevTools\android-sdk\build-tools\36.0.0\dexdump.exe' -d classes.dex > dump.txt

# 4) 定位：按 const-string 找键名，再往上回溯 "Class descriptor"
Select-String -Path dump.txt -Pattern 'notification.superx.template' -Context 0,0
```

命中类：`com.lingdonglanhe.cjd.live.ResidentIslandNotificationService`（常驻前台服务），
方法里有一段 `MiuiGlowTester` 通知的构建代码——就是它给用户做「岛自检」的那条。
摘录见 `证据-通知挂法反汇编.txt`（类头 + `0x0424~0x05a8` 方法体）。

## 它到底挂了什么（逐键对照）

| 层 | 键 / 值 | v0.13.10 的我们 |
|---|---|---|
| 旧协议 | `miui.focus.param` = `param_v2{...}` JSON | 有，结构一致 |
| 图片包 | `miui.focus.pics` = Bundle，槽位 `ticker` / `big_icon` / `small_icon` / `expand_icon` / `global_light` / `global_dark`，值为 `Icon` | 有，但键名是自造的 `miui.focus.pic_*` |
| **新协议开关** | `notification.superx.legacy=true`、`.operation=1`、`.template=7`、`.islandNotify=1`、`.showNotify=1` | **没有** |
| **正文包** | `island_data` → `island.superx.leftTemplate=1`、`island.superx.leftInfo.icon`（Icon）、`island.superx.baseInfos.title/content`（CharSequence）+ `.icon` | **没有** |
| **官方提升** | extras `android.requestPromotedOngoing=true`、`android.shortCriticalText="…"`；SDK≥36 时反射 `setRequestPromotedOngoing(true)` 与 `setShortCriticalText(...)` | **没有**（只在 4394 试过反射，没配权限/没配 extras） |
| flags | `flags |= 0x00040002`（0x2 = ONGOING，0x40000 是它额外置的岛位） | 只有普通 flags |
| 投递方 | 常驻前台服务 `startForeground(...)` | 进程里 `notify()` |

另外两个「不是原因」的排除项（都查过 dex）：

- **没有** `iptables` / `firewall` / `setUidFirewallRule` / `appops` → 它**不靠掐网鉴权**，HyperBridge 那套对它不是必需；
- dex 里没有可读的模板 JSON 字面量 → 模板在代码里拼（`D2/n.a(...)`），键顺序与我们一致。

## 真机验证结果（2026-12-08）

| 实验 | 通知 id | 结果 |
|---|---|---|
| 灵动复刻（进程内 notify + 三层 extras） | 4397 | **上岛** |
| 灵动·前台服务（同一套 extras，但走 `startForeground`） | 4398 | **上岛** |
| 媒体 + superx 叠加 | 4399 | 未达预期（皮肤仍由 MediaStyle 决定） |
| 旧焦点参数（v0.13.1~v0.13.8） | 4392 / 4396 | 全程不渲染（`focusType=PARAMS` 也没用） |

结论：**进程内 notify 就够，不必挂前台服务**。生产因此选简单的那条（4397 的做法），
20 秒后自动 cancel 腾出岛位。

## 落地映射

| 逆向结论 | 代码位置 |
|---|---|
| 三层 extras + flags + 图片槽位 | `00_Source/app/src/main/java/com/xm/expense/util/island/SuperxIsland.kt`（`build()` / `decorate()` / `picsBundle()` / `focusParam()`） |
| 提升通知权限申请 | 同文件 `promotedGranted()` / `requestPromoted()`；实验台按钮「授权提升通知」（requestCode 4108） |
| 前台服务对照实验 | `00_Source/app/src/main/java/com/xm/expense/service/IslandProbeService.kt`（4398，12 秒自停） |
| 生产投递 | `BudgetIsland`(4301) / `CaptureIsland`(4302) → `SuperxIsland.post(...)` |
| 回滚通道 | `util/island/MediaIsland.kt`（保留完整实现，生产不再引用） |
| 守卫 | `GuardTest`：`灵动复刻必须挂齐三层…`、`记账卡片必须走 superx 岛且到点腾出岛位`、`前台服务探针必须真进前台且十二秒自停` |

## 还没解决 / 待观察

- 4399「媒体+superx」不上岛换肤：说明岛皮肤由 `MediaStyle` 决定，盖 extras 盖不动。
- `template=7` 是灵动蓝盒自检用的模板值，我们照抄；其它模板值（1/2/…）对应什么样式没试，
  等有需求再做矩阵实验。
- 若将来换机或系统升级后 superx 失效：先跑实验台「灵动复刻」复验，再决定是否启用媒体回滚。
