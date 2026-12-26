# 流程状态持久化、日志与前台保活说明

本文档说明 DashRoot（`com.eternal.root`）在 **v2.0.0** 三大构建体系（创生构建、续态构建、置换构建）中的工作区目录隔离、检查点持久化、任务审计日志与前台保活服务设计边界（适配范围见 [README.md](README.md#适配范围与前置条件)）。

## 1. 三套独立工作区目录隔离

为防止不同构建体系互相污染原厂留底，共享工作目录 `/storage/emulated/0/TempFiles/` 下严格分域隔离：

| 构建体系 | 专属目录 | 职责与隔离红线 |
| --- | --- | --- |
| **创生构建** | `FactoryImage/`、`ReSignedImage/`、`PatchedImage/`、`FinalProduct/`、`Backup/` | 保存首次原厂 6 分区快照、换钥重签产物与最终固化镜像；`FactoryImage/` 为最高保护区，其他流程严禁写入或清空。 |
| **续态构建** | `UpdateImage/`（含 `InitialImage/`、`UpdatedImage/`、`FinalImage/`） | 独立承载增量升级快照、新版 `ksud` 修补产物与最终待刷双镜像，采用事务暂存落盘。 |
| **置换构建** | `SwapFile/`（含 `Outdated/`、`Overwrite/`、`Product/`） | 独立承载跨管理器切换的当前槽提取、目标 `ksud` 覆写修补与非链式重签最终产物。 |
| **共享日志与扩展** | `Log/`、`ExtProfiles/` | 存放步骤审计日志与外置扩展 Profile 热加载文件。 |

## 2. 检查点与重启跨阶段衔接

- **`WorkflowJournal` / `JournalQueue`**：在应用私有存储中经由进程级串行队列 `JournalQueue` 同步落盘检查点与事件记录，避免阻塞 UI 渲染或因配置变更丢状态。
- **稳定步骤标识**：检查点同时记录阶段名称、稳定 `step_key`、所选管理器（覆盖 5 款 KSU 系管理器）、单/双阶段路径标记、KPM 决策状态（`kpmDecision`）、起始运行槽（`runningSlot`）、设备确认标识、系统开机计数与任务标识。
- **跨重启衔接（`StageProgress`）**：创生构建第一/二阶段、续态构建及置换构建在写入完成后均落盘待重启标记；重启返回后校验开机计数递增且运行槽未回退，自动衔接至下一阶段或完成验收页（流程中与重启回归时自动静默抑制非必要弹窗干扰）。
- **安全恢复原则**：冷启动恢复到任意执行步骤时，始终展示带明确上下文的恢复确认弹窗并停留在待确认状态，绝不自动重跑分区写入。
- **临时会话尝试纪元**：`RootAttemptEpoch` 在应用私有 `root_epoch` 偏好中记录临时会话失败所对应的 `BOOT_COUNT`，确认完成重启后自动清除，与 `stage_progress` 相互独立。

## 3. 进程中断判定与审计日志

- **配置重建 vs 进程终止**：同进程内 Activity 重建可继续观察运行中的后台 Worker；跨进程冷启动时若存在未闭合的活动检查点，应用追加中断记录并展示恢复确认弹窗。
- **退出原因采集**：在 Android 11 及以上通过 `ActivityManager.getHistoricalProcessExitReasons` 记录最近进程退出原因码与系统描述，不做主观推断。
- **日志导出**：全部步骤运行日志落盘 `TempFiles/Log`（`steps.jsonl`），应用私有区保留最近事件摘要；日志页「导出日志」以只读方式打包为 ZIP，不改动原始文件。

## 4. 前台保活服务（`WorkflowForegroundService`）

- **触发时机**：仅在用户主动开始或恢复流程、且界面处于可见状态时启动，并在流程完成、重置或主动退出后停止。
- **职责边界**：仅负责展示常驻进度/保活通知，降低切出应用（如无线调试配对或前往管理器授权）时被系统回收的概率；服务本身不直接操作分区。
- **无线调试配对通知隔离**：`WirelessPairingNotifier` 使用独立通知渠道与 `ongoing = true` 标志，防止在部分第三方 ROM（如澎湃 OS）中被通知栏一键清理误删，并在锁屏界面隐藏敏感配对信息（`VISIBILITY_SECRET`）。
- **平台适配**：采用 Android 14 `specialUse` 前台服务类型，不申请豁免电池优化。

## 官方参考

- [启动前台服务](https://developer.android.com/develop/background-work/services/fgs/launch)
- [前台服务类型](https://developer.android.com/develop/background-work/services/fgs/service-types)
- [后台启动限制](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start)
- [ApplicationExitInfo](https://developer.android.com/reference/android/app/ApplicationExitInfo)
