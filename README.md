# XM记账

面向大学生的**纯离线**三池预算记账 App（Android 原生，Kotlin + Jetpack Compose）。

生活费到账即分三块：**固定必扣**（先预留，不进日均）、**基础生存**（唯一算日均的池子，红线）、
**弹性快乐**（独立开关，花光即停）。核心是承认「人会忍不住」，所以不靠意志力靠隔离。

## 特性

- 三池分流 + 滚动预算：今日可用 = 累计应得 − 累计已花，不允许提前透支未来额度
- 三级提醒：弹性池 70% 黄警 / 基础池累计连续两天超支橙警 / 动到吃饭钱时红色拦截二次确认
- 破防事件自动打标签，账期汇总按类别聚合
- 意向缓冲：想买的东西先标记，延后到下个账期，不占本期基础生活费
- 纯本地 SQLite，运行时零网络请求；离线导出 JSON / CSV
- GitHub Releases 更新：只在点「检查更新」时联网，SHA-256 校验后拉起系统安装器

## 目录

| 路径 | 说明 |
|---|---|
| `00_Source/` | Android 工程源码 |
| `01_Analysis/` | 分析文档 |
| `02_Output/` | 出包产物与版本公告 |
| `03_Recycle/` | 中间件，不入库 |
| `项目手册-环境与工作流程.md` | 环境、构建命令、流程铁律（先读这个） |

## 构建

```bash
cd 00_Source
JAVA_HOME=E:/DevTools/jdk-17 ANDROID_HOME=E:/DevTools/android-sdk \
GRADLE_USER_HOME=E:/DevTools/gradle-home \
E:/DevTools/gradle-8.7/bin/gradle.bat --console=plain test assembleRelease
```

⚠️ 工程路径必须是 ASCII，含中文会导致单元测试类加载失败。详见项目手册第 2 节。

## 版本

| 版本 | 说明 |
|---|---|
| `0.1` | 首版：三池、滚动预算、三级提醒、破防统计、意向缓冲、离线导出、GitHub 更新 |
