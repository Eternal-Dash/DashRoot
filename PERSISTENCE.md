# 流程状态持久化、日志与前台保活说明

本文档说明 DashRoot(`com.eternal.root`)在 Android 15 与 Android 16 单阶段直通及标准两阶段流程中的检查点持久化、任务审计日志与前台保活服务的设计边界(适配版本见 [README.md](README.md#适配范围与前置条件))。

## 1. 检查点与重启跨阶段衔接

- **`WorkflowJournal` / `JournalQueue`**：在应用私有存储中通过单次同步提交写入检查点与事件记录。所有状态迁移、授权事件、主动退出与异常恢复统一经由进程级串行队列 `JournalQueue` 提交，避免阻塞 UI 渲染线程或因配置变更中断队列。
- **稳定步骤标识**：检查点同时记录阶段名称、稳定 `step_key`、所选管理器(KernelSU 或 SukiSU Nova)、单阶段路径标记、KPM 决策状态(`kpmDecision`)、起始运行槽(`runningSlot`)、系统开机计数与各步骤任务标识(含 KPM 修补/链式重签/模块安装任务标识)，兼容历史检查点字段迁移。
- **跨重启衔接(`StageProgress`)**：标准两阶段在第一、第二阶段写入完成后均落盘待重启标记；单阶段直通在最终固化写入完成后落盘一次待重启标记。标记同时保存写入槽位与所选管理器；设备重启并再次启动应用后，校验开机计数增长与当前运行槽未发生自动切槽回退，再自动衔接至下一阶段或最终结果页。
- **安全恢复原则**：应用冷启动恢复到任意执行步骤时，始终停留在待确认状态等待用户操作，绝不自动重跑分区写入或权限核验。
- **临时会话尝试纪元(v1.0.1)**：`RootAttemptEpoch` 在应用私有 `root_epoch` 偏好中记录临时会话失败所对应的系统开机计数，确保同一开机周期内不再重复尝试；仅在 `BOOT_COUNT` 递增(确认设备已完成重启)后自动清除。该记录与 `stage_progress` 阶段标记相互独立，互不覆盖。

## 2. 进程中断判定与审计日志

- **配置重建 vs 进程终止**：同进程内 Activity 重建可继续观察运行中的后台 Worker；跨进程冷启动时若存在未闭合的活动检查点，应用追加中断记录并展示恢复确认弹窗。
- **退出原因采集**：在 Android 11 及以上通过 `ActivityManager.getHistoricalProcessExitReasons` 记录最近进程退出原因码与系统描述；若系统未提供则如实标注，不做主观推断。
- **日志导出**：所有步骤运行日志写入共享工作目录 `TempFiles/Log`(`steps.jsonl`)，应用私有区保留最近 200 条事件与任务历史摘要；日志页的「导出日志」以只读方式将日志、事件快照与提取报告打包为 ZIP，不改动原始文件。

## 3. 前台保活服务(`WorkflowForegroundService`)

- **触发时机**：仅在用户主动开始或恢复流程、且界面处于可见状态时启动，并在流程完成、重置或用户主动退出后停止。
- **职责边界**：仅负责展示常驻进度/保活通知以提升进程存活优先级，降低切出应用时被系统回收的概率；服务本身不直接操作分区或镜像文件。
- **平台适配**：采用 Android 14 `specialUse` 前台服务类型，不申请豁免电池优化。若系统或用户关闭通知权限，服务仍遵循系统策略运行，但通知栏可能不展示常驻提示。

## 官方参考

- [启动前台服务](https://developer.android.com/develop/background-work/services/fgs/launch)
- [前台服务类型](https://developer.android.com/develop/background-work/services/fgs/service-types)
- [后台启动限制](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start)
- [ApplicationExitInfo](https://developer.android.com/reference/android/app/ApplicationExitInfo)
