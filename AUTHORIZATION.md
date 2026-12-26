# DashRoot 准备页与权限流程说明

本文档说明 DashRoot（`com.eternal.root`）在 **v2.0.0** 三大构建体系（创生构建、续态构建、置换构建）与三线临时会话编排中的设备门禁、内置无线调试、应用授权核验、多管理器云端拉取及文件访问权限边界。

- **适用范围**：联想拯救者 Y700 四代（`TB322FC`），覆盖原厂 Android 15 / 16 / 17 系统以及部分已收录内核 Profile 的第三方移植 ROM（例如 ColorOS 16 / 澎湃 OS 4 等）。
- **移植 ROM 启动内核门禁**：对于识别为 Y700 四代硬件的第三方移植 ROM，应用在启动检测阶段即核验宿主机内核版本是否命中已收录的 `Re98260` Profile；未收录的移植包禁止进入创生构建，并在进入主页后弹出「为什么无法使用创生构建？」说明弹窗（若设备已有 Root，仍可使用「更多」页的续态构建与置换构建）。
- **单/双阶段路线自动裁决**：不再依赖 ZUXOS 版本号白名单，而是通过 `AospTrustProbe` 对提取出的原厂镜像执行密码学探针（含零依赖纯 Kotlin `Lzma1Decoder` 解压 `abl.img` 检出 AOSP `testkey_rsa4096` 公钥及 `HASH(init_boot)` 归属识别），自动判定走单阶段直通（1 次重启）或标准两阶段（2 次重启），并原生兼容经典 `vbmeta` 与 Android 17 `vbmeta_system` 拓扑。

## 代码入口

以下源码均位于 `app/src/main/java/com/dashroot/ui/`：

| 文件 | 职责 |
| --- | --- |
| `JourneyStep.kt` / `StepScreen.kt` | 定义创生构建稳定步骤标识（`step_key`）、单/双阶段顺序与页脚操作控制。 |
| `TempSessionBackend.kt` / `TempSessionWorker.kt` | 承载三线临时会话路由（原厂 A15/A16 `43499` / 原厂 A17 `98260` / 第三方移植 ROM `Re98260`）、SHA-256 完整性校验与实时进度遥测。 |
| `WirelessAdbEngine.kt` / `WirelessWindowTracker.kt` / `WirelessPairingNotifier.kt` / `WirelessAdbStepPage.kt` | 内置极简无线调试配对引擎，支持分屏与小窗引导防迷路（含小窗三步手势教程、进小窗自动切回无线调试、配对完成提示切回全屏及 `ongoing` 通知栏备选输入）。 |
| `RootAttemptEpoch.kt` / `RootRebootGate.kt` / `SessionFailurePolicy.kt` | 管理临时会话单次开机尝试纪元、失败分型策略与基于系统开机计数的重启放行门禁。 |
| `RootAuthorization.kt` | 引导打开所选管理器并核验本应用实际获得的 `uid=0` 权限，处理等待、拒绝、重试与退出。 |
| `ManagerCatalog.kt` / `ManagerPackage.kt` / `ManagerGate.kt` / `ManagerCloudFetcher.kt` | 统一管理 5 款 KSU 系管理器（内置 KernelSU `v3.3.2`，云端按需拉取 SukiSU Nova / KernelSU-Next / BakaSU / FinaSU），执行 SHA-256 核验、同源 `ksud` 解包及系统安装器确认流程。 |
| `ContinuityBuild.kt` / `ContinuityBackend.kt` / `ContinuityRunScreen.kt` | 承载「续态构建」全链路增量升级，独立使用 `TempFiles/UpdateImage/` 工作区。 |
| `SwapBuild.kt` / `SwapBackend.kt` / `SwapRunScreen.kt` | 承载「置换构建」跨管理器平滑切换，独立使用 `TempFiles/SwapFile/` 工作区。 |
| `KpmAssets.kt` / `KpmPatchWorker.kt` / `KpmResignWorker.kt` / `KpmModuleWorker.kt` | 承载可选 KPM（`KPatch-Next`）全链路：只读校验原厂 `boot.img`、内核修补、纯 Kotlin 流式 AVB 链式重签与模块安装。 |
| `DebugBypassPrefs.kt` / `SettingsScreen.kt` | 开发者验收调试模式（默认锁定，需输入解锁口令方可开启，关闭后自动重新上锁）。 |
| `WorkspaceAccess.kt` / `JournalExport.kt` / `WorkflowJournal.kt` | 文件访问与通知权限引导、检查点持久化以及只读日志 ZIP 打包导出。 |

## 管理器安装、云端拉取与核验

1. **内置 + 云端精简策略**：自 `v2.0.0` 起，安装包默认仅原样内置官方 **KernelSU `v3.3.2`**（`me.weishu.kernelsu`，`versionCode 32767`）；**SukiSU Nova**、**KernelSU-Next**、**BakaSU**、**FinaSU** 均通过官方发布源与国内镜像备选按需拉取，并执行 SHA-256 核验与同源 `ksud` 提取。
2. **显式确认安装弹窗**：升级或安装管理器时不再直接静默跳转，而是弹出「确认 / 检查」引导弹窗：用户点击「确认」唤起系统安装器后按钮切换为「重新安装」，同时解锁「检查」按钮由用户完成安装后手动复核包名、版本号与签名。
3. **「更多」页无 Root 门禁**：未检测到活跃 Root 或 DashRoot 未获授权时，点击「方案更新」或「方案切换」不会进入危险流程，而是弹窗引导去主页执行创生构建，或跳转至已安装的管理器授权（装有多个管理器时列出带图标的选择列表）。

## 准备页与授权页事件边界

1. 临时会话执行期间保持屏幕常亮，退出后恢复；不提供跳过或强行返回。
2. `TempSessionWorker` 按设备形态与内核构建串严格匹配三线路由：原厂 A15/A16 走 `GhostLock (43499)`，原厂 A17 走 `TB322-Ext (98260)`，已收录移植 ROM 走 `Re98260`。
3. 授权页仅在用户主动点击核验后检查本应用真实权限；管理器明确拒绝时留在本步骤，支持原地重试或手动跳转管理器。
4. 临时会话继续沿用单次开机尝试纪元与 `Settings.Global.BOOT_COUNT` 重启放行门禁，避免在不利内存布局下无效空转。

## 回归验证

每次修改流程或权限逻辑后，均应通过以下本地验证：

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease
```
