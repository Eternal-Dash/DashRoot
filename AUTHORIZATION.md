# DashRoot 准备页与权限流程说明

本文档说明 DashRoot(`com.eternal.root`)在单阶段直通与标准两阶段编排中的临时会话准备、应用授权核验、管理器安装引导及文件访问权限边界。

- **适用范围**：联想拯救者 Y700 四代(`TB322FC`)，支持 Android 15 全系正式版(`ZUXOS 1.1.10.043 ~ 1.1.11.263`)及 Android 16 全系正式版(`ZUXOS 1.5.10.004 ~ 1.5.10.358`)。部分非正式版可能兼容，但尚未经过充分验证，实际兼容性以设备环境检测结果为参考，检测通过不代表运行结果得到保证。
- **阶段边界**：Android 15(`1.1.10.043 ~ 1.1.11.263`)与早期 Android 16(`1.5.10.004 ~ 1.5.10.182`)在点击「开始构建」时即按版本门禁前置锁定单阶段直通，并在提取原厂镜像时通过 AOSP `testkey_rsa4096` 信任链自检复核(「获取临时 Root → 授权给 DashRoot → 提取原厂镜像 → 准备管理器镜像 → 配置 KPM 支持 [可选：链式重签启动镜像 → 安装 KPatch-Next 模块] → 处理管理器镜像 → 写入最终镜像 → 1 次重启」)；Android 16(`1.5.10.183 ~ 1.5.10.358`)及未通过单阶段信任链复核的适配设备一律走标准两阶段(第一阶段「获取临时 Root → 授权给 DashRoot → 提取原厂镜像 → 重签镜像 → 写入第一阶段镜像 → 重启」，第二阶段静默核验权限后依次修补管理器镜像、可选配置 KPM 支持、非链式重签并写入最终镜像)。两条路径均以原厂分区未改动、设备当前未 Root 为前置条件。

## 代码入口

以下源码均位于 `app/src/main/java/com/dashroot/ui/`：

| 文件 | 职责 |
| --- | --- |
| `JourneyStep.kt` | 定义稳定的步骤标识(`step_key`)、单阶段直通与标准两阶段顺序以及文件访问/应用授权前置条件。 |
| `StepScreen.kt` | 根据当前步骤渲染对应页面、进度与页脚操作；仅在当前步骤完成后开放「下一步」。 |
| `TempSessionPage.kt` / `TempSessionWorker.kt` | 执行内置临时会话组件与内核 profile 校验，逐行记录运行日志并以本轮证据判定结果。 |
| `RootAttemptEpoch.kt` / `RootRebootGate.kt` / `SessionFailurePolicy.kt` | 管理临时会话单次开机尝试纪元、失败分型策略与基于系统开机计数的重启放行门禁。 |
| `MainActivity.kt` | 承载整体流程状态机、任务标识(`FlowGates`)与槽位一致性守护；仅在授权步骤响应用户发起的授权核验。 |
| `RootAuthorization.kt` | 引导打开所选管理器并核验本应用实际获得的权限，处理等待、拒绝、重试与退出。 |
| `ManagerCatalog.kt` / `ManagerPackage.kt` / `ManagerGate.kt` | 管理双管理器规格并核验所选管理器(KernelSU 或 SukiSU Nova)的安装状态、版本号与签名一致性，提供系统确认安装与异常恢复状态机。 |
| `KsudLocator.kt` / `AndroidKsudLocator.kt` | 定位并核验所选管理器配套 `ksud`(支持 KernelSU 内置兜底、SukiSU Nova 已安装独占及高版本指纹回退扫描)。 |
| `KpmAssets.kt` / `KpmPatchWorker.kt` / `KpmResignWorker.kt` / `KpmModuleWorker.kt` | 承载可选 KPM (`KPatch-Next`) 全链路：只读校验原厂 `boot.img` 与 `CONFIG_KALLSYMS_ALL`、内核修补、纯 Kotlin 1 MiB 流式 AVB 链式重签与 `CHAIN(boot)` 公钥验收，以及经所选管理器 `ksud` 安装内置模块。 |
| `WorkspaceAccess.kt` / `JournalExport.kt` | 调起系统文件访问与通知设置并在返回前台后复核真实权限状态；只读打包导出日志。 |
| `WorkflowJournal.kt` | 在应用私有存储中原子记录流程检查点与最近操作日志，供中断恢复使用。 |

## 管理器安装与兼容性核验

欢迎页、选型页与安装引导弹窗统一调用 `inspectManager(context, spec)` 检测所选管理器的已安装版本与签名：

- 内置配套正式版：KernelSU `v3.3.1`(`me.weishu.kernelsu`, `versionCode 32680`) · SukiSU Nova `v3.0.0`(`com.sukisu.nova`, `versionCode 35000`)。
- 状态分型：`MATCHED`(版本与签名一致，直接放行)、`MISSING`(未安装，必须安装后继续)、`VERSION_OLDER`(支持直接覆盖升级)、`VERSION_NEWER`(禁止降级覆盖，可沿用高版本继续并附温和兼容性提醒)、`SIGNATURE_MISMATCH`(签名不一致，明确提示无法直接覆盖)、`PR_VARIANT`(管理器测试分支包)、`QUERY_RESTRICTED`(系统限制查询包信息)。
- 安装流程始终经由 Android 系统安装器与「安装未知应用」权限页确认；弹窗通过 `InstallGatePhase` 状态机与 `ON_RESUME` 生命周期恢复机制处理取消安装、拒绝授权与前后台切换，避免滞留加载态。

## 准备页与授权页事件边界

1. 进入临时会话准备页期间保持屏幕常亮，退出后恢复；执行期间不提供跳过或强行返回。
2. `TempSessionWorker` 依据当前设备 `uname -r` 内核构建串匹配 `assets/profiles/gki_*.bin`，全部运行记录写入工作目录日志并按本轮结果判定。
3. 授权页仅在用户主动点击核验后检查本应用实际权限；管理器明确拒绝时留在本步骤，支持原地重试或手动跳转管理器。
4. 跨阶段或异常中断恢复后，凡缺少本阶段前置确认的步骤，宿主先回退至对应准备/授权步骤，完成确认后再由用户手动继续。
5. **临时会话重启门禁(v1.0.1)**：同一开机周期内临时会话失败一次后，再次进入该步骤不再重复拉起执行组件，而是提示重启设备；点击「我已重启，继续」时读取 `Settings.Global.BOOT_COUNT`，计数未递增则不放行。异常分型定义见 `SessionFailurePolicy.kt`，门禁记录保存在应用私有 `root_epoch` 偏好中，与阶段一/二的跨重启标记相互隔离。

## 文件权限与检查点恢复

- Android 11 及以上通过系统「所有文件访问权限」授权工作目录(`TempFiles`)；拒绝授权时原地停留并允许重试，不阻塞私有日志读写。
- 通知权限为可选项，开启后用于挂载后台保活常驻通知，降低切出应用时被系统回收的风险。
- 存在未完成检查点或待重启标记时，冷启动直接进入恢复确认或对应重启页；恢复操作永远等待用户确认，绝不自动发起分区写入。

## 回归验证

每次修改流程或权限逻辑后，均应通过以下本地验证：

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease
```
