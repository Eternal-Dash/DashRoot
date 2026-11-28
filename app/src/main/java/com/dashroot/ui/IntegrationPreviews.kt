package com.dashroot.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview

private val previewDevice = DetectedDevice(
    "拯救者 Y700 四代",
    "TB322FC",
    "ZUXOS 1.5.10.259",
    "1.5.10.259",
    DeviceSupport.IN_PLANNED_RANGE,
    BootSlot.B,
    "当前运行槽 B",
)

private val y700PreviewDevice = DetectedDevice(
    "拯救者 Y700 四代",
    "TB322FC",
    "ZUXOS 1.5.10.358",
    "1.5.10.358",
    DeviceSupport.IN_PLANNED_RANGE,
    BootSlot.A,
    "当前运行槽 A",
)

@Composable
private fun WizardPreviewHost(palette: Palette, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalPalette provides palette) {
        Surface(modifier = Modifier.fillMaxSize(), color = palette.bg) {
            content()
        }
    }
}

@Preview(widthDp = 840, heightDp = 600)
@Composable
private fun CurrentSlotBackupPreview() {
    WizardPreviewHost(Light) {
        BuildJourney(
            flow = Flow.RUN1, device = previewDevice, manager = "KernelSU",
            progress = journeySteps(Flow.RUN1).indexOf(JourneyStep.EXPORT), stepState = "DONE",
            onManager = {}, onContinue = {}, onStartStage = {}, onPreviewStep = {}, onNextStep = {},
            onExit = {}, onHome = {}, transitionActive = false,
            operationMessage = "已从 B 槽提取 6 个分区镜像，大小和 SHA-256 回读校验通过。后续步骤从 TempFiles/FactoryImage 读取这组素材，同名文件以本次提取为准。",
            taskSlot = "B",
        )
    }
}

@Preview(widthDp = 420, heightDp = 850)
@Composable
private fun KernelSuSelectionPreview() {
    WizardPreviewHost(Light) {
        BuildJourney(
            flow = Flow.SELECT, device = previewDevice, manager = "KernelSU", progress = 0, stepState = "READY",
            onManager = {}, onContinue = {}, onStartStage = {}, onPreviewStep = {}, onNextStep = {},
            onExit = {}, onHome = {}, transitionActive = false,
        )
    }
}

@Preview(name = "Y700 横屏 · 选择管理器", widthDp = 1105, heightDp = 692)
@Composable
private fun WizardSelectLandscapePreview() {
    WizardPreviewHost(Light) {
        BuildJourney(
            flow = Flow.SELECT, device = y700PreviewDevice, manager = "KernelSU",
            progress = 0, stepState = "READY",
            onManager = {}, onContinue = {}, onStartStage = {}, onPreviewStep = {}, onNextStep = {},
            onExit = {}, onHome = {}, transitionActive = false,
        )
    }
}

@Preview(name = "Y700 横屏 · 准备第一阶段", widthDp = 1105, heightDp = 692)
@Composable
private fun WizardPrepareStage1LandscapePreview() {
    WizardPreviewHost(Light) {
        BuildJourney(
            flow = Flow.PREPARE1, device = y700PreviewDevice, manager = "KernelSU",
            progress = 0, stepState = "READY",
            onManager = {}, onContinue = {}, onStartStage = {}, onPreviewStep = {}, onNextStep = {},
            onExit = {}, onHome = {}, transitionActive = false,
        )
    }
}

@Preview(name = "Y700 横屏 · 写入中(浅色)", widthDp = 1105, heightDp = 692)
@Composable
private fun WizardWriteFirstRunningLandscapePreview() {
    WizardPreviewHost(Light) {
        BuildJourney(
            flow = Flow.RUN1, device = y700PreviewDevice, manager = "KernelSU",
            progress = journeySteps(Flow.RUN1).indexOf(JourneyStep.WRITE_FIRST), stepState = "RUNNING",
            onManager = {}, onContinue = {}, onStartStage = {}, onPreviewStep = {}, onNextStep = {},
            onExit = {}, onHome = {}, transitionActive = false,
            operationMessage = "正在写入 boot(A 槽)",
            taskSlot = "A",
            rootProgress = 0.62f,
        )
    }
}

@Preview(name = "Y700 横屏 · 写入中(深色)", widthDp = 1105, heightDp = 692)
@Composable
private fun WizardWriteFirstRunningDarkPreview() {
    WizardPreviewHost(Dark) {
        BuildJourney(
            flow = Flow.RUN1, device = y700PreviewDevice, manager = "KernelSU",
            progress = journeySteps(Flow.RUN1).indexOf(JourneyStep.WRITE_FIRST), stepState = "RUNNING",
            onManager = {}, onContinue = {}, onStartStage = {}, onPreviewStep = {}, onNextStep = {},
            onExit = {}, onHome = {}, transitionActive = false,
            operationMessage = "正在写入 boot(A 槽)",
            taskSlot = "A",
            rootProgress = 0.62f,
        )
    }
}

@Preview(name = "Y700 横屏 · 获取临时 Root", widthDp = 1105, heightDp = 692)
@Composable
private fun WizardTempRootRunningLandscapePreview() {
    WizardPreviewHost(Light) {
        BuildJourney(
            flow = Flow.RUN1, device = y700PreviewDevice, manager = "KernelSU",
            progress = journeySteps(Flow.RUN1).indexOf(JourneyStep.PREPARATION), stepState = "RUNNING",
            onManager = {}, onContinue = {}, onStartStage = {}, onPreviewStep = {}, onNextStep = {},
            onExit = {}, onHome = {}, transitionActive = false,
            operationMessage = "正在加载 KernelSU 内核模块…",
            taskSlot = "A",
            rootProgress = 0.45f,
        )
    }
}

@Preview(name = "Y700 竖屏 · 提取完成", widthDp = 692, heightDp = 1105)
@Composable
private fun WizardExportDonePortraitPreview() {
    WizardPreviewHost(Light) {
        BuildJourney(
            flow = Flow.RUN1, device = y700PreviewDevice, manager = "KernelSU",
            progress = journeySteps(Flow.RUN1).indexOf(JourneyStep.EXPORT), stepState = "DONE",
            onManager = {}, onContinue = {}, onStartStage = {}, onPreviewStep = {}, onNextStep = {},
            onExit = {}, onHome = {}, transitionActive = false,
            taskSlot = "A",
        )
    }
}

@Preview(name = "Y700 横屏 · 阶段 1 完成", widthDp = 1105, heightDp = 692)
@Composable
private fun WizardStage1DoneLandscapePreview() {
    WizardPreviewHost(Light) {
        BuildJourney(
            flow = Flow.DONE1, device = y700PreviewDevice, manager = "KernelSU",
            progress = 0, stepState = "READY",
            onManager = {}, onContinue = {}, onStartStage = {}, onPreviewStep = {}, onNextStep = {},
            onExit = {}, onHome = {}, transitionActive = false,
        )
    }
}

@Preview(name = "Y700 横屏 · 最终重启(深色)", widthDp = 1105, heightDp = 692)
@Composable
private fun WizardRestartStage2DarkPreview() {
    WizardPreviewHost(Dark) {
        BuildJourney(
            flow = Flow.RESTART2, device = y700PreviewDevice, manager = "KernelSU",
            progress = 0, stepState = "READY",
            onManager = {}, onContinue = {}, onStartStage = {}, onPreviewStep = {}, onNextStep = {},
            onExit = {}, onHome = {}, transitionActive = false,
        )
    }
}

@Preview(name = "Y700 横屏 · 流程完成", widthDp = 1105, heightDp = 692)
@Composable
private fun WizardCompleteLandscapePreview() {
    WizardPreviewHost(Light) {
        BuildJourney(
            flow = Flow.COMPLETE, device = y700PreviewDevice, manager = "KernelSU",
            progress = 0, stepState = "READY",
            onManager = {}, onContinue = {}, onStartStage = {}, onPreviewStep = {}, onNextStep = {},
            onExit = {}, onHome = {}, transitionActive = false,
            finalRootState = "已获得(当前可用)",
        )
    }
}
