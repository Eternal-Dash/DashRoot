package com.dashroot.ui

internal fun JourneyStep.description(
    singleStage: Boolean = false,
    managerName: String = "KernelSU",
    kpmEnabled: Boolean = false,
): PreviewStep = when (this) {
    JourneyStep.DEVICE -> PreviewStep(title, "核对本机环境与计划方案", "检查设备、安全补丁、工作目录，并判定选用 43499 或 98260。")
    JourneyStep.SHIZUKU_ACTIVATE -> PreviewStep(title, "开启本机无线调试通道", "内置极简 Shizuku 通道，支持分屏、小窗或通知栏直输配对，重启后可静默恢复。")
    JourneyStep.PREPARATION -> PreviewStep(title, "等待本阶段的 Root 环境就绪", "已有环境可在 $managerName 中确认。")
    JourneyStep.APP_GRANT -> PreviewStep(title, "向本应用授予权限", "通过 $managerName 核实 DashRoot 的实际授权。")
    JourneyStep.EXPORT -> PreviewStep(title, "准备后续步骤的输入", "从当前运行槽提取六个分区镜像并校验，作为后续重签与修补的输入。")
    JourneyStep.RESIGN_IMAGE -> PreviewStep(title, "把镜像换成 testkey 签名", "只读 FactoryImage：vbmeta、vbmeta_system、boot、recovery 换钥重签，init_boot 原样交接；ABL 将替换为内置改件。产物写入 ReSignedImage。")
    JourneyStep.PREPARE_IMAGE -> PreviewStep(title, "给 init_boot 打 $managerName 补丁", "只读 FactoryImage/init_boot.img，使用 $managerName 配套工具按本机 KMI 修补，产物改名回 init_boot.img 写入 PatchedImage。")
    JourneyStep.KPM_PREPARE -> PreviewStep(
        title,
        "可选启用 KPatch-Next 内核补丁",
        "可选择跳过以保持原有精简流程；若开启，将只读 FactoryImage/boot.img 按 KPatch-Next 0.13.5-2 流程修补内核并输出至 PatchedImage/boot.img。",
    )
    JourneyStep.KPM_RESIGN -> PreviewStep(
        title,
        "链式重签修补后的 boot.img",
        "参照原厂 boot.img 的 AVB 参数，使用 testkey 流式重打 hash footer 并校验父 vbmeta 的 CHAIN(boot) 公钥链，产物写入 FinalProduct/boot.img。",
    )
    JourneyStep.KPM_MODULE -> PreviewStep(
        title,
        "安装内置 KPatch-Next 模块",
        "通过 $managerName 对应的 ksud 将内置 KPatch-Next 模块写入待生效队列，重启后即可在 LKM 环境下加载 KPM。",
    )
    JourneyStep.PROCESS_IMAGE -> PreviewStep(
        title,
        "非链式重签管理器镜像",
        if (singleStage) {
            "单阶段直通：只读 FactoryImage/vbmeta.img 与 PatchedImage/init_boot.img，重建 init_boot 尾部并保留原 vbmeta 链式描述符，使用 testkey 签名后写入 FinalProduct。"
        } else {
            "只读 ReSignedImage/vbmeta.img 与 PatchedImage/init_boot.img：init_boot 重打 AVB 尾部、vbmeta 用原描述符重拼，两者都用 testkey 签名，产物写入 FinalProduct。"
        },
    )
    JourneyStep.WRITE_FIRST -> PreviewStep(title, "写回第一阶段镜像", "把 ReSignedImage 里的镜像整组写入当前运行槽的对应分区：写前先备份到 TempFiles/Backup，写完逐个读回校验。")
    JourneyStep.WRITE_FINAL -> PreviewStep(
        title,
        if (kpmEnabled) "写入 boot、init_boot 与 vbmeta" else "写入管理器镜像",
        if (kpmEnabled) {
            "把 FinalProduct 的 boot.img、init_boot.img 与 vbmeta.img 整组写进当前运行槽：写前先备份，写完逐个读回校验，重启后生效。"
        } else {
            "把 FinalProduct 的 init_boot.img 与 vbmeta.img 写进当前运行槽：写前先备份，写完逐个读回校验，重启后生效。"
        },
    )
}

/**
 * 外层页面键：处于同一阶段（RUN1 或 RUN2）内步进时保持宏观键不变，
 * 让平板横屏左侧的步骤时间轴锚定不动，只切换右侧当前步骤卡。
 */
internal fun macroPageKey(flow: Flow): String = when (flow) {
    Flow.RUN1 -> "STAGE1"
    Flow.RUN2 -> "STAGE2"
    else -> flow.name
}

/** 「等待开始」状态下的固定说明；没有对应条目时沿用运行消息。 */
internal fun stepWaitingText(step: JourneyStep, kpmEnabled: Boolean = false, manager: String = "KernelSU"): String? = when (step) {
    JourneyStep.RESIGN_IMAGE -> "将把刚才提取的原厂镜像重签为 AOSP 镜像，用于调整您设备的信任链。"
    JourneyStep.WRITE_FIRST -> "将把上一步的产物写入您的设备，用于调整您设备的信任链。"
    JourneyStep.KPM_RESIGN -> "将参照原厂 boot.img 的 AVB 参数，使用 testkey 为修补后的 PatchedImage/boot.img 做链式重签并校验父 vbmeta。"
    JourneyStep.KPM_MODULE -> "将通过当前所选的 $manager ksud 安装内置 KPatch-Next 模块，重启后即可自动加载管理 KPM。"
    JourneyStep.WRITE_FINAL -> if (kpmEnabled) {
        "已生成最终产物，接下来会将最终的 boot、init_boot 和 vbmeta 整组写入您的设备。"
    } else {
        "已生成最终产物，接下来会将最终的 init_boot 和 vbmeta 写入您的设备。"
    }
    else -> null
}

/** 「本步骤已完成」状态下的固定说明。 */
internal fun stepDoneText(step: JourneyStep, singleStage: Boolean = false, kpmEnabled: Boolean = false): String? = when (step) {
    JourneyStep.EXPORT -> if (singleStage) {
        "已提取到必要原厂镜像，大小、SHA-256 与原厂 AOSP 信任链校验均通过，可继续修补并固化。"
    } else {
        "已提取到必要原厂镜像，大小和 SHA-256 回读校验均通过，可继续换钥重签并写入第一阶段镜像。"
    }
    JourneyStep.KPM_RESIGN -> "boot.img 链式重签已完成并通过父 vbmeta CHAIN(boot) 公钥与载荷摘要验收，已输出至 FinalProduct/boot.img。"
    JourneyStep.KPM_MODULE -> "内置 KPatch-Next 模块已通过管理器写入待生效队列，最终重启后自动启用。"
    JourneyStep.WRITE_FIRST -> "重签镜像已经写入，稍后请重启您的设备以应用。"
    JourneyStep.WRITE_FINAL -> if (kpmEnabled) {
        "boot、init_boot 与 vbmeta 已全部写入并通过回读校验，请跟随指引重启设备以启用常驻 Root 与 KPM。"
    } else {
        "写入成功，请您跟随指引，完成对设备的重启以应用。"
    }
    else -> null
}

/** 这些步骤后台会上报 0..1 的真实百分比进度。 */
internal fun JourneyStep.reportsDeterminateProgress(): Boolean = this in setOf(
    JourneyStep.RESIGN_IMAGE,
    JourneyStep.WRITE_FIRST,
    JourneyStep.PREPARE_IMAGE,
    JourneyStep.KPM_PREPARE,
    JourneyStep.KPM_RESIGN,
    JourneyStep.KPM_MODULE,
    JourneyStep.PROCESS_IMAGE,
    JourneyStep.WRITE_FINAL,
)
