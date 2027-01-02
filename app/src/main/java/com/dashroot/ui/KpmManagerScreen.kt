package com.dashroot.ui

import android.animation.ValueAnimator
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch

/**
 * DashRoot 原生「KPM 内核模块」子页面：
 * - 完全去除第三方上游品牌文案，由 DashRoot 原生引擎独立托管；
 * - 严格按「临时加载 → 持久加载 → 嵌入内核」三栏排序，配非线性滑块分段栏与方向切换动效；
 * - 支持一键启用/卸载 KPM 内核底座、撤销未应用嵌入队列、还原历史写前备份 boot 与 AOSP 链式重签护盾。
 */
@Composable
internal fun KpmManagerSubpage(
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()

    var status by remember { mutableStateOf(KpmKernelStatus(loading = true)) }
    var activeTab by rememberSaveable { mutableStateOf(KpmLoadMode.RUNTIME) }
    var busyMessage by remember { mutableStateOf<String?>(null) }
    var bannerNotice by remember { mutableStateOf<String?>(null) }

    var importedMeta by remember { mutableStateOf<KpmMetadata?>(null) }
    var controlTarget by remember { mutableStateOf<KpmRuntimeModule?>(null) }
    var maintenanceOpen by remember { mutableStateOf(false) }

    var bootDialogKind by remember { mutableStateOf<KpmBootOperationKind?>(null) }
    var bootProgress by remember { mutableStateOf<KpmBootStepProgress?>(null) }
    var bootRunning by remember { mutableStateOf(false) }

    fun refresh(checkBootAvb: Boolean = false) {
        scope.launch {
            status = status.copy(loading = true, error = null)
            status = KpmManagerBackend.inspectStatus(appContext, checkBootAvb = checkBootAvb)
        }
    }

    LaunchedEffect(Unit) { refresh(checkBootAvb = false) }

    val kpmPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busyMessage = "正在校验所选 .kpm 二进制并读取元数据…"
            runCatching {
                val displayName = appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                } ?: uri.lastPathSegment ?: "module.kpm"
                KpmManagerBackend.importAndInspectKpm(appContext, uri, displayName)
            }.onSuccess { meta ->
                importedMeta = meta
            }.onFailure { err ->
                bannerNotice = err.message ?: "导入 .kpm 模块失败"
            }
            busyMessage = null
        }
    }

    fun startBootOperation(kind: KpmBootOperationKind) {
        maintenanceOpen = false
        bootDialogKind = kind
        bootProgress = null
        bootRunning = false
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 1. 精简克制的顶部标题栏：左返回+标题，右仅保留旋转图标刷新钮 + 导入主钮
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f).padding(end = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MoreBackButton(onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onBack()
                })
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        Text(
                            text = "KPM 内核模块",
                            modifier = Modifier.semantics { heading() },
                            color = P.ink,
                            fontSize = 27.sp,
                            lineHeight = 33.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.8).sp,
                        )
                        Box(
                            Modifier
                                .clip(CircleShape)
                                .background(P.soft)
                                .border(1.dp, P.line, CircleShape)
                                .padding(horizontal = 8.dp, vertical = 2.5.dp),
                        ) {
                            Text(
                                text = "NATIVE KPM",
                                color = P.sub,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.9.sp,
                            )
                        }
                    }
                    Text(
                        text = "临时加载、持久自启与静态嵌入统一托管，启动镜像写入自动过 AOSP 链式重签。",
                        color = P.sub,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                KpmRefreshIconButton(
                    spinning = status.loading,
                    enabled = !status.loading && busyMessage == null,
                    reducedMotion = reducedMotion,
                    onClick = { refresh(checkBootAvb = false) },
                )
                KpmCapsuleButton(
                    label = "+ 导入 .kpm",
                    primary = true,
                    enabled = busyMessage == null,
                    onClick = { kpmPicker.launch(arrayOf("*/*")) },
                )
            }
        }

        // 2. 雕塑感暗黑底座铭牌状态卡（最多两枚动作钮，维护/卸载/还原统一收口至维护面板）
        KpmHeroBaseCard(
            status = status,
            busy = status.loading || busyMessage != null,
            reducedMotion = reducedMotion,
            onEnableBase = { startBootOperation(KpmBootOperationKind.ENABLE_BASE) },
            onCheckAvb = { refresh(checkBootAvb = true) },
            onOpenMaintenance = { maintenanceOpen = true },
        )

        // 若检测到 boot AVB 签名异常，弹出醒目拦截警报条
        AnimatedVisibility(visible = status.avbHealth == KpmBootAvbHealth.NEEDS_RESIGN) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(P.ink)
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "检测到启动镜像 AVB 签名异常",
                        color = P.inverse,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = status.avbDetail.ifBlank { "可能有外部模块改动了 boot 但未重签，请在重启前立即补打 AOSP 链式签名。" },
                        color = P.inverse.copy(alpha = 0.78f),
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(P.inverse)
                        .clickable(role = Role.Button) { startBootOperation(KpmBootOperationKind.RESIGN_BOOT_ONLY) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text("立即补签", color = P.ink, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // 操作反馈提示条
        val feedback = busyMessage ?: bannerNotice ?: status.error
        AnimatedVisibility(visible = !feedback.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(15.dp))
                    .background(P.soft)
                    .border(1.dp, P.line, RoundedCornerShape(15.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (busyMessage != null) {
                    CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = P.ink)
                }
                Text(
                    text = feedback.orEmpty(),
                    color = P.ink,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.weight(1f),
                )
                if (busyMessage == null && bannerNotice != null) {
                    Text(
                        text = "关闭",
                        color = P.sub,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { bannerNotice = null }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }

        // 3. 非线性滑块三栏分段选择器：临时加载 → 持久加载 → 嵌入内核
        KpmSlidingModeBar(
            selected = activeTab,
            runtimeCount = status.runtimeModules.size,
            persistCount = status.persistModules.size,
            embeddedCount = status.embeddedModules.size,
            pendingEmbedCount = status.pendingChangeCount,
            reducedMotion = reducedMotion,
            onSelect = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                activeTab = it
            },
        )

        // 4. 三栏方向感切换内容区
        AnimatedContent(
            targetState = activeTab,
            transitionSpec = {
                if (reducedMotion) {
                    fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                } else {
                    val forward = targetState.ordinal >= initialState.ordinal
                    val shift = if (forward) 1 else -1
                    (fadeIn(tween(220, easing = WizardMotion.EnterEasing)) +
                        slideInHorizontally(tween(260, easing = WizardMotion.EnterEasing)) { shift * (it / 16) }) togetherWith
                        (fadeOut(tween(120)) + slideOutHorizontally(tween(160)) { -shift * (it / 24) })
                }
            },
            label = "kpm-tab-content",
        ) { tab ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = tab.shortDesc,
                    color = P.sub,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )

                when (tab) {
                    KpmLoadMode.RUNTIME -> {
                        if (!status.baseActive) {
                            KpmCalmEmptyCard(
                                title = "内核底座尚未启用",
                                subtitle = "临时加载与持久自启均依赖已激活的 DashRoot KPM 内核底座。启用时会自动备份、注入底座并完成 AOSP 链式重签。",
                                ctaLabel = "启用 KPM 底座",
                                onCta = { startBootOperation(KpmBootOperationKind.ENABLE_BASE) },
                            )
                        } else if (status.runtimeModules.isEmpty()) {
                            KpmCalmEmptyCard(
                                title = "当前无运行中的临时模块",
                                subtitle = "通过右上角「+ 导入 .kpm」选择临时加载即可立即生效，关机或重启后自动失效，适合验证模块兼容性。",
                            )
                        } else {
                            status.runtimeModules.forEach { mod ->
                                KpmRuntimeModuleCard(
                                    module = mod,
                                    onControl = { controlTarget = mod },
                                    onUnload = {
                                        scope.launch {
                                            busyMessage = "正在热卸载 ${mod.name}…"
                                            runCatching { KpmManagerBackend.unloadRuntime(appContext, mod.name) }
                                                .onSuccess { bannerNotice = it }
                                                .onFailure { bannerNotice = it.message }
                                            busyMessage = null
                                            refresh(false)
                                        }
                                    },
                                )
                            }
                        }
                    }

                    KpmLoadMode.PERSIST -> {
                        if (status.persistModules.isEmpty()) {
                            KpmCalmEmptyCard(
                                title = "暂无持久自启模块",
                                subtitle = "通过右上角「+ 导入 .kpm」选择持久加载，将由 DashRoot 自启脚本在每次开机自动加载，不改动 boot 分区，安全模式可自动跳过。",
                            )
                        } else {
                            status.persistModules.forEach { mod ->
                                KpmPersistModuleCard(
                                    module = mod,
                                    onToggleEnable = { nextEnabled ->
                                        scope.launch {
                                            busyMessage = "正在更新 ${mod.name} 自启状态…"
                                            runCatching { KpmManagerBackend.setPersistEnabled(appContext, mod, nextEnabled) }
                                                .onSuccess { bannerNotice = it }
                                                .onFailure { bannerNotice = it.message }
                                            busyMessage = null
                                            refresh(false)
                                        }
                                    },
                                    onRemove = {
                                        scope.launch {
                                            busyMessage = "正在移除 ${mod.name}…"
                                            runCatching { KpmManagerBackend.removePersist(appContext, mod, unloadNow = true) }
                                                .onSuccess { bannerNotice = it }
                                                .onFailure { bannerNotice = it.message }
                                            busyMessage = null
                                            refresh(false)
                                        }
                                    },
                                )
                            }
                        }
                    }

                    KpmLoadMode.EMBEDDED -> {
                        if (status.embeddedModules.isEmpty()) {
                            KpmCalmEmptyCard(
                                title = "暂无静态嵌入模块",
                                subtitle = "通过右上角「+ 导入 .kpm」选择嵌入内核，支持先批量排队多个模块，确认后再统一执行一次 AOSP 链式重签并写入 boot。",
                            )
                        } else {
                            status.embeddedModules.forEach { mod ->
                                KpmEmbeddedModuleCard(
                                    module = mod,
                                    onToggleRemove = {
                                        scope.launch {
                                            val updated = KpmManagerBackend.toggleRemoveEmbedded(appContext, mod.id)
                                            status = status.copy(embeddedModules = updated)
                                        }
                                    },
                                )
                            }
                        }

                        // 待嵌入变更应用 + 一键撤销横条
                        AnimatedVisibility(visible = status.pendingChangeCount > 0) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(P.ink)
                                    .padding(horizontal = 18.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(
                                    Modifier.weight(1f).padding(end = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = "${status.pendingChangeCount} 项嵌入变更待写入 boot",
                                        color = P.inverse,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        text = "写前整份备份 → 批量静态嵌入 → AOSP 链式重签 → SHA-256 回读",
                                        color = P.inverse.copy(alpha = 0.70f),
                                        fontSize = 11.5.sp,
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(P.inverse.copy(alpha = 0.14f))
                                            .border(1.dp, P.inverse.copy(alpha = 0.24f), CircleShape)
                                            .clickable(role = Role.Button) {
                                                scope.launch {
                                                    val reverted = KpmManagerBackend.discardPendingEmbeddedChanges(appContext)
                                                    status = status.copy(embeddedModules = reverted)
                                                    bannerNotice = "已撤销全部未应用的嵌入变更"
                                                }
                                            }
                                            .padding(horizontal = 13.dp, vertical = 8.dp),
                                    ) {
                                        Text("撤销变更", color = P.inverse, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(P.inverse)
                                            .clickable(role = Role.Button) {
                                                startBootOperation(KpmBootOperationKind.APPLY_EMBEDDED)
                                            }
                                            .padding(horizontal = 15.dp, vertical = 8.dp),
                                    ) {
                                        Text("写入并重签", color = P.ink, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // 导入 .kpm 模式选择弹窗
    importedMeta?.let { meta ->
        KpmImportModeDialog(
            meta = meta,
            baseActive = status.baseActive,
            initialMode = activeTab,
            onConfirm = { chosenMode, args, loadNow ->
                importedMeta = null
                activeTab = chosenMode
                scope.launch {
                    when (chosenMode) {
                        KpmLoadMode.RUNTIME -> {
                            busyMessage = "正在临时加载 ${meta.name}…"
                            runCatching { KpmManagerBackend.loadRuntime(appContext, meta, args) }
                                .onSuccess { bannerNotice = it }
                                .onFailure { bannerNotice = it.message }
                            busyMessage = null
                            refresh(false)
                        }
                        KpmLoadMode.PERSIST -> {
                            busyMessage = "正在托管持久模块 ${meta.name}…"
                            runCatching { KpmManagerBackend.installPersist(appContext, meta, args, loadNow) }
                                .onSuccess { bannerNotice = it }
                                .onFailure { bannerNotice = it.message }
                            busyMessage = null
                            refresh(false)
                        }
                        KpmLoadMode.EMBEDDED -> {
                            busyMessage = "正在将 ${meta.name} 加入待嵌入队列…"
                            runCatching { KpmManagerBackend.stageAddEmbedded(appContext, meta, args) }
                                .onSuccess { list ->
                                    status = status.copy(embeddedModules = list)
                                    bannerNotice = "已将 ${meta.name} 加入待嵌入队列，可继续添加或点击「写入并重签」统一应用。"
                                }
                                .onFailure { bannerNotice = it.message }
                            busyMessage = null
                        }
                    }
                }
            },
            onDismiss = { importedMeta = null },
        )
    }

    // 临时模块控制指令（ctl0）弹窗
    controlTarget?.let { target ->
        KpmControlArgsDialog(
            module = target,
            onSend = { cmdArgs, onResult ->
                scope.launch {
                    val out = runCatching { KpmManagerBackend.controlRuntime(appContext, target.name, cmdArgs) }
                        .getOrElse { "执行失败：${it.message}" }
                    onResult(out)
                }
            },
            onDismiss = { controlTarget = null },
        )
    }

    // 底座维护与撤销/卸载面板（集中收纳 补签 boot / 还原最近备份 / 卸载 KPM 底座，防止主卡片按钮泛滥）
    if (maintenanceOpen) {
        KpmMaintenanceSheetDialog(
            status = status,
            onResignBoot = { startBootOperation(KpmBootOperationKind.RESIGN_BOOT_ONLY) },
            onRestoreBackup = { startBootOperation(KpmBootOperationKind.RESTORE_BACKUP) },
            onUninstallBase = { startBootOperation(KpmBootOperationKind.UNINSTALL_BASE) },
            onEnableBase = { startBootOperation(KpmBootOperationKind.ENABLE_BASE) },
            onDismiss = { maintenanceOpen = false },
        )
    }

    // 高规格动画 boot 操作 / AOSP 重签 / 卸载 / 还原弹窗
    bootDialogKind?.let { opKind ->
        KpmBootOperationDialog(
            kind = opKind,
            slotLabel = status.slot?.label ?: "当前",
            progress = bootProgress,
            running = bootRunning,
            pendingModules = KpmManagerParser.resolveFinalEmbeddedList(status.embeddedModules),
            backupLabel = status.latestBackupLabel,
            onStart = {
                if (bootRunning) return@KpmBootOperationDialog
                bootRunning = true
                scope.launch {
                    try {
                        KpmManagerBackend.executeBootOperation(appContext, opKind) { stepState ->
                            bootProgress = stepState
                        }
                    } finally {
                        bootRunning = false
                        refresh(checkBootAvb = false)
                    }
                }
            },
            onReboot = {
                scope.launch { KpmManagerBackend.rebootDevice() }
            },
            onDismiss = {
                if (!bootRunning) {
                    bootDialogKind = null
                    bootProgress = null
                }
            },
        )
    }
}

@Composable
private fun KpmHeroBaseCard(
    status: KpmKernelStatus,
    busy: Boolean,
    reducedMotion: Boolean,
    onEnableBase: () -> Unit,
    onCheckAvb: () -> Unit,
    onOpenMaintenance: () -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    val bgBrush = remember {
        Brush.linearGradient(listOf(Color(0xFF141518), Color(0xFF1E2025), Color(0xFF131417)))
    }
    val pulseAlpha = if (status.baseActive && !reducedMotion) {
        rememberInfiniteTransition(label = "kpm-dot-pulse").animateFloat(
            initialValue = 0.45f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1500, easing = LinearEasing), RepeatMode.Reverse),
            label = "kpm-dot-alpha",
        ).value
    } else if (status.baseActive) 1f else 0.34f

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = 7.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.22f),
                spotColor = Color.Black.copy(alpha = 0.28f),
            )
            .clip(shape)
            .background(bgBrush)
            .border(1.dp, Color.White.copy(alpha = 0.09f), shape),
    ) {
        // 极淡几何同心圆弧装饰（与置换构建暗卡同血统，零光污染）
        Canvas(Modifier.matchParentSize()) {
            val anchor = Offset(size.width * 0.92f, size.height * 0.12f)
            val stroke = Stroke(width = 1.dp.toPx())
            drawCircle(Color.White.copy(alpha = 0.045f), radius = size.height * 0.72f, center = anchor, style = stroke)
            drawCircle(Color.White.copy(alpha = 0.032f), radius = size.height * 1.18f, center = anchor, style = stroke)
        }

        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = pulseAlpha)),
                    )
                    Text(
                        text = when {
                            status.loading -> "正在核验内核底座状态…"
                            status.baseActive -> "内核底座已激活"
                            else -> "内核底座未启用"
                        },
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.3).sp,
                    )
                    if (status.kpVersion.isNotBlank()) {
                        Box(
                            Modifier
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.13f))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "v${status.kpVersion}",
                                color = Color.White.copy(alpha = 0.92f),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                        }
                    }
                }

                // 精简双操作组：验签 boot + 主行动（启用底座 或 底座维护面板）
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.11f))
                            .border(1.dp, Color.White.copy(alpha = 0.20f), CircleShape)
                            .clickable(enabled = !busy, role = Role.Button, onClick = onCheckAvb)
                            .padding(horizontal = 12.dp, vertical = 6.5.dp),
                    ) {
                        Text(
                            text = when (status.avbHealth) {
                                KpmBootAvbHealth.VERIFIED -> "AVB 完好"
                                KpmBootAvbHealth.NEEDS_RESIGN -> "AVB 异常"
                                else -> "验签 boot"
                            },
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    if (!status.baseActive && !status.hasBootBackup) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.White)
                                .clickable(enabled = !busy, role = Role.Button, onClick = onEnableBase)
                                .padding(horizontal = 14.dp, vertical = 6.5.dp),
                        ) {
                            Text("启用底座", color = Color(0xFF141517), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.White)
                                .clickable(enabled = !busy, role = Role.Button, onClick = onOpenMaintenance)
                                .padding(horizontal = 14.dp, vertical = 6.5.dp),
                        ) {
                            Text(
                                text = if (status.baseActive) "底座维护" else "底座与还原",
                                color = Color(0xFF141517),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.10f))

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                KpmHeroMetric(
                    label = "活动槽位",
                    value = status.slot?.let { "${it.label} 槽" } ?: "读取中",
                    modifier = Modifier.weight(0.85f),
                )
                KpmHeroMetric(
                    label = "临时 / 持久 / 嵌入",
                    value = "${status.runtimeModules.size} / ${status.persistModules.size} / ${status.embeddedModules.count { it.installedInBoot }}",
                    modifier = Modifier.weight(1.15f),
                )
                KpmHeroMetric(
                    label = "启动镜像护盾",
                    value = status.avbHealth.label,
                    modifier = Modifier.weight(1.35f),
                )
            }
        }
    }
}

@Composable
private fun KpmHeroMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = label, color = Color.White.copy(alpha = 0.50f), fontSize = 11.sp)
        Text(
            text = value,
            color = Color.White,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

/** 非线性滑块分段栏：严格按 临时加载 → 持久加载 → 嵌入内核 排序，底层实心黑胶囊顺滑跟手滑动。 */
@Composable
private fun KpmSlidingModeBar(
    selected: KpmLoadMode,
    runtimeCount: Int,
    persistCount: Int,
    embeddedCount: Int,
    pendingEmbedCount: Int,
    reducedMotion: Boolean,
    onSelect: (KpmLoadMode) -> Unit,
) {
    val shape = RoundedCornerShape(18.dp)
    val modes = KpmLoadMode.entries
    val selectedIdx = modes.indexOf(selected).coerceAtLeast(0)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(P.soft)
            .border(1.dp, P.line, shape)
            .padding(4.dp),
    ) {
        val segWidth = maxWidth / modes.size
        val indicatorOffset by animateDpAsState(
            targetValue = segWidth * selectedIdx,
            animationSpec = tween(
                durationMillis = if (reducedMotion) 0 else 280,
                easing = WizardMotion.EnterEasing,
            ),
            label = "kpm-seg-slide",
        )

        // 滑动实体黑底胶囊
        Box(
            modifier = Modifier
                .offset(x = indicatorOffset)
                .width(segWidth)
                .height(40.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(P.ink),
        )

        Row(modifier = Modifier.fillMaxWidth().height(40.dp)) {
            modes.forEach { mode ->
                val active = mode == selected
                val count = when (mode) {
                    KpmLoadMode.RUNTIME -> runtimeCount
                    KpmLoadMode.PERSIST -> persistCount
                    KpmLoadMode.EMBEDDED -> embeddedCount
                }
                val fg by animateColorAsState(
                    targetValue = if (active) P.inverse else P.sub,
                    animationSpec = tween(200),
                    label = "kpm-tab-fg",
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab,
                        ) { onSelect(mode) },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = mode.label,
                        color = fg,
                        fontSize = 13.5.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (active) P.inverse.copy(alpha = 0.18f) else P.card)
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = if (mode == KpmLoadMode.EMBEDDED && pendingEmbedCount > 0) {
                                "$count · +$pendingEmbedCount"
                            } else {
                                "$count"
                            },
                            color = fg,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun KpmCalmEmptyCard(
    title: String,
    subtitle: String,
    ctaLabel: String? = null,
    onCta: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(P.card)
            .border(1.dp, P.line, shape)
            .padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            color = P.ink,
            fontSize = 15.5.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Text(
            text = subtitle,
            color = P.sub,
            fontSize = 12.5.sp,
            lineHeight = 19.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 520.dp),
        )
        if (!ctaLabel.isNullOrBlank() && onCta != null) {
            Spacer(Modifier.height(4.dp))
            KpmCapsuleButton(label = ctaLabel, primary = true, enabled = true, onClick = onCta)
        }
    }
}

@Composable
private fun KpmRuntimeModuleCard(
    module: KpmRuntimeModule,
    onControl: () -> Unit,
    onUnload: () -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(P.card)
            .border(1.dp, P.line, shape)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f).padding(end = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(module.name, color = P.ink, fontSize = 15.5.sp, fontWeight = FontWeight.Bold)
                if (module.version.isNotBlank()) KpmSmallTag(module.version)
                KpmSmallTag("运行中", filled = true)
            }
            val metaLine = listOfNotNull(
                module.author.takeIf { it.isNotBlank() }?.let { "作者 $it" },
                module.args.takeIf { it.isNotBlank() }?.let { "参数 $it" },
            ).joinToString(" · ")
            if (metaLine.isNotBlank()) Text(metaLine, color = P.sub, fontSize = 12.sp)
            if (module.description.isNotBlank()) {
                Text(module.description, color = P.sub, fontSize = 12.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KpmSmallActionButton("控制指令", primary = false, onClick = onControl)
            KpmSmallActionButton("热卸载", primary = true, onClick = onUnload)
        }
    }
}

@Composable
private fun KpmPersistModuleCard(
    module: KpmPersistModule,
    onToggleEnable: (Boolean) -> Unit,
    onRemove: () -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(P.card)
            .border(1.dp, P.line, shape)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f).padding(end = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(module.name, color = P.ink, fontSize = 15.5.sp, fontWeight = FontWeight.Bold)
                if (module.version.isNotBlank()) KpmSmallTag(module.version)
                KpmSmallTag(if (module.enabled) "开机自启" else "已停用", filled = module.enabled)
                if (module.loadedNow) KpmSmallTag("已加载")
            }
            val metaLine = listOfNotNull(
                module.fileName.takeIf { it.isNotBlank() },
                module.author.takeIf { it.isNotBlank() }?.let { "作者 $it" },
                module.args.takeIf { it.isNotBlank() }?.let { "参数 $it" },
            ).joinToString(" · ")
            if (metaLine.isNotBlank()) Text(metaLine, color = P.sub, fontSize = 12.sp)
            if (module.description.isNotBlank()) {
                Text(module.description, color = P.sub, fontSize = 12.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (module.legacySource) {
                KpmSmallTag("旧版路径 · 只读")
            } else {
                KpmSmallActionButton(if (module.enabled) "停用" else "启用", primary = false) {
                    onToggleEnable(!module.enabled)
                }
                KpmSmallActionButton("移除", primary = true, onClick = onRemove)
            }
        }
    }
}

@Composable
private fun KpmEmbeddedModuleCard(
    module: KpmEmbeddedModule,
    onToggleRemove: () -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    val badgeText = when (module.pendingAction) {
        KpmPendingEmbedAction.ADD -> "待写入 boot"
        KpmPendingEmbedAction.REMOVE -> "待移除"
        KpmPendingEmbedAction.NONE -> if (module.installedInBoot) "已嵌入内核" else "暂存中"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(P.card)
            .border(1.dp, if (module.pendingAction != KpmPendingEmbedAction.NONE) P.ink.copy(alpha = 0.35f) else P.line, shape)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f).padding(end = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(module.name, color = P.ink, fontSize = 15.5.sp, fontWeight = FontWeight.Bold)
                if (module.version.isNotBlank()) KpmSmallTag(module.version)
                KpmSmallTag(badgeText, filled = module.pendingAction == KpmPendingEmbedAction.ADD || module.installedInBoot)
            }
            val metaLine = listOfNotNull(
                module.fileName.takeIf { it.isNotBlank() },
                module.author.takeIf { it.isNotBlank() }?.let { "作者 $it" },
                module.args.takeIf { it.isNotBlank() }?.let { "参数 $it" },
                module.sha256.takeIf { it.length >= 12 }?.let { "SHA ${it.take(12)}…" },
            ).joinToString(" · ")
            if (metaLine.isNotBlank()) Text(metaLine, color = P.sub, fontSize = 11.5.sp)
            if (module.description.isNotBlank()) {
                Text(module.description, color = P.sub, fontSize = 12.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        val btnText = when {
            !module.installedInBoot -> "撤出队列"
            module.pendingAction == KpmPendingEmbedAction.REMOVE -> "撤销移除"
            else -> "标记移除"
        }
        KpmSmallActionButton(btnText, primary = false, onClick = onToggleRemove)
    }
}

/** 底座维护与撤销弹窗：集中管理 启用/卸载底座、AOSP 补签、以及还原写前备份 boot。 */
@Composable
private fun KpmMaintenanceSheetDialog(
    status: KpmKernelStatus,
    onResignBoot: () -> Unit,
    onRestoreBackup: () -> Unit,
    onUninstallBase: () -> Unit,
    onEnableBase: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = true, usePlatformDefaultWidth = false),
    ) {
        val shape = RoundedCornerShape(26.dp)
        Column(
            modifier = Modifier
                .padding(horizontal = 24.dp, vertical = 18.dp)
                .widthIn(max = 470.dp)
                .fillMaxWidth()
                .dialogEnter()
                .clip(shape)
                .background(P.card)
                .border(1.dp, P.line, shape)
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "底座与启动镜像维护",
                        modifier = Modifier.semantics { heading() },
                        color = P.ink,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "所有写入均执行写前备份、AOSP 链式重签与 SHA-256 回读。",
                        color = P.sub,
                        fontSize = 12.sp,
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(P.soft)
                        .border(1.dp, P.line, CircleShape)
                        .clickable(role = Role.Button, onClick = onDismiss)
                        .padding(horizontal = 11.dp, vertical = 4.dp),
                ) {
                    Text("关闭", color = P.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }

            HorizontalDivider(color = P.line)

            if (!status.baseActive) {
                KpmMaintenanceOptionRow(
                    title = "启用 KPM 内核底座",
                    subtitle = "为当前槽 boot 注入原生 KPM 底座并自动执行 AOSP 链式重签",
                    actionLabel = "启用",
                    emphasized = true,
                    onClick = onEnableBase,
                )
            }

            KpmMaintenanceOptionRow(
                title = "AOSP 链式补签当前 boot",
                subtitle = "不改动内核载荷，仅拦截补打 AOSP 链式签名（防外部模块改坏验签）",
                actionLabel = "补签",
                emphasized = status.avbHealth == KpmBootAvbHealth.NEEDS_RESIGN,
                onClick = onResignBoot,
            )

            if (status.hasBootBackup) {
                KpmMaintenanceOptionRow(
                    title = "还原最近写前备份 boot",
                    subtitle = "撤销上次 boot 修改 · 目标：${status.latestBackupLabel}",
                    actionLabel = "还原",
                    emphasized = false,
                    onClick = onRestoreBackup,
                )
            }

            if (status.baseActive) {
                KpmMaintenanceOptionRow(
                    title = "卸载 KPM 内核底座",
                    subtitle = "剥离底座与全部静态嵌入模块、停用自启脚本并重签恢复纯净 boot",
                    actionLabel = "卸载",
                    emphasized = false,
                    onClick = onUninstallBase,
                )
            }
        }
    }
}

@Composable
private fun KpmMaintenanceOptionRow(
    title: String,
    subtitle: String,
    actionLabel: String,
    emphasized: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (emphasized) P.soft else P.bg)
            .border(1.dp, if (emphasized) P.ink.copy(alpha = 0.28f) else P.line, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = P.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = P.sub, fontSize = 11.5.sp, lineHeight = 16.sp)
        }
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .background(if (emphasized) P.ink else P.card)
                .then(if (emphasized) Modifier else Modifier.border(1.dp, P.line, CircleShape))
                .padding(horizontal = 13.dp, vertical = 6.dp),
        ) {
            Text(
                text = actionLabel,
                color = if (emphasized) P.inverse else P.ink,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun KpmImportModeDialog(
    meta: KpmMetadata,
    baseActive: Boolean,
    initialMode: KpmLoadMode,
    onConfirm: (KpmLoadMode, String, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var chosenMode by remember {
        mutableStateOf(if (!baseActive && initialMode == KpmLoadMode.RUNTIME) KpmLoadMode.EMBEDDED else initialMode)
    }
    var argsText by remember { mutableStateOf(meta.args) }
    var loadNow by remember { mutableStateOf(baseActive) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = true, usePlatformDefaultWidth = false),
    ) {
        val shape = RoundedCornerShape(26.dp)
        Column(
            modifier = Modifier
                .padding(horizontal = 24.dp, vertical = 18.dp)
                .widthIn(max = 500.dp)
                .fillMaxWidth()
                .dialogEnter()
                .clip(shape)
                .background(P.card)
                .border(1.dp, P.line, shape)
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = "选择模块托管方式",
                    modifier = Modifier.semantics { heading() },
                    color = P.ink,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "${meta.name}${if (meta.version.isNotBlank()) " · ${meta.version}" else ""}（${meta.sizeBytes / 1024} KB）",
                    color = P.sub,
                    fontSize = 12.5.sp,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                KpmLoadMode.entries.forEach { mode ->
                    val enabled = !(mode == KpmLoadMode.RUNTIME && !baseActive)
                    val selected = chosenMode == mode
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (selected) P.soft else P.bg)
                            .border(1.dp, if (selected) P.ink else P.line, RoundedCornerShape(16.dp))
                            .clickable(enabled = enabled, role = Role.RadioButton) { chosenMode = mode }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            Modifier
                                .size(16.dp)
                                .clip(CircleShape)
                                .border(if (selected) 5.dp else 1.5.dp, if (enabled) P.ink else P.line, CircleShape),
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = mode.label + if (!enabled) "（需先启用底座）" else "",
                                color = if (enabled) P.ink else P.sub,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(mode.shortDesc, color = P.sub, fontSize = 11.5.sp, lineHeight = 16.sp)
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("启动参数（可选）", color = P.sub, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(P.soft)
                        .border(1.dp, P.line, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    BasicTextField(
                        value = argsText,
                        onValueChange = { argsText = it },
                        singleLine = true,
                        textStyle = TextStyle(color = P.ink, fontSize = 13.sp, fontFamily = FontFamily.Monospace),
                        cursorBrush = SolidColor(P.ink),
                        modifier = Modifier.fillMaxWidth(),
                        decorationBox = { inner ->
                            if (argsText.isEmpty()) Text("留空则以默认参数加载", color = P.sub.copy(alpha = 0.65f), fontSize = 12.5.sp)
                            inner()
                        },
                    )
                }
            }

            if (chosenMode == KpmLoadMode.PERSIST && baseActive) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { loadNow = !loadNow }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier
                            .size(16.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (loadNow) P.ink else P.card)
                            .border(1.dp, if (loadNow) P.ink else P.line, RoundedCornerShape(4.dp)),
                    )
                    Text("托管完成后本次开机立即加载一次", color = P.ink, fontSize = 12.5.sp)
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                KpmCapsuleButton("取消", primary = false, enabled = true, modifier = Modifier.weight(1f), onClick = onDismiss)
                val confirmLabel = when (chosenMode) {
                    KpmLoadMode.RUNTIME -> "立即临时加载"
                    KpmLoadMode.PERSIST -> "加入持久自启"
                    KpmLoadMode.EMBEDDED -> "加入待嵌入队列"
                }
                KpmCapsuleButton(confirmLabel, primary = true, enabled = true, modifier = Modifier.weight(1.3f)) {
                    onConfirm(chosenMode, argsText, loadNow)
                }
            }
        }
    }
}

@Composable
private fun KpmControlArgsDialog(
    module: KpmRuntimeModule,
    onSend: (String, (String) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    var cmdArgs by remember { mutableStateOf("") }
    var output by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = true, usePlatformDefaultWidth = false),
    ) {
        val shape = RoundedCornerShape(24.dp)
        Column(
            modifier = Modifier
                .padding(horizontal = 24.dp, vertical = 18.dp)
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .dialogEnter()
                .clip(shape)
                .background(P.card)
                .border(1.dp, P.line, shape)
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("发送控制指令 · ${module.name}", color = P.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(P.soft)
                    .border(1.dp, P.line, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                BasicTextField(
                    value = cmdArgs,
                    onValueChange = { cmdArgs = it },
                    singleLine = true,
                    textStyle = TextStyle(color = P.ink, fontSize = 13.sp, fontFamily = FontFamily.Monospace),
                    cursorBrush = SolidColor(P.ink),
                    modifier = Modifier.fillMaxWidth(),
                    decorationBox = { inner ->
                        if (cmdArgs.isEmpty()) Text("输入下发给模块的 ctl0 参数", color = P.sub.copy(alpha = 0.65f), fontSize = 12.5.sp)
                        inner()
                    },
                )
            }
            if (!output.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(P.bg)
                        .border(1.dp, P.line, RoundedCornerShape(12.dp))
                        .padding(12.dp),
                ) {
                    Text(output.orEmpty(), color = P.ink, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                KpmCapsuleButton("关闭", primary = false, enabled = true, modifier = Modifier.weight(1f), onClick = onDismiss)
                KpmCapsuleButton(
                    label = if (sending) "发送中…" else "发送指令",
                    primary = true,
                    enabled = !sending && cmdArgs.isNotBlank(),
                    modifier = Modifier.weight(1.2f),
                ) {
                    sending = true
                    onSend(cmdArgs) { res ->
                        output = res
                        sending = false
                    }
                }
            }
        }
    }
}

@Composable
private fun KpmRefreshIconButton(
    spinning: Boolean,
    enabled: Boolean,
    reducedMotion: Boolean,
    onClick: () -> Unit,
) {
    val angle = if (spinning && !reducedMotion) {
        rememberInfiniteTransition(label = "kpm-refresh-spin").animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
            label = "kpm-refresh-deg",
        ).value
    } else 0f

    val fg = if (enabled) P.ink else P.sub
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(P.card)
            .border(1.dp, P.line, CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(16.dp).graphicsLayer { rotationZ = angle }) {
            val s = 1.75.dp.toPx()
            val pad = s
            val sz = size.minDimension - pad * 2f
            drawArc(
                color = fg,
                startAngle = -50f,
                sweepAngle = 285f,
                useCenter = false,
                topLeft = Offset(pad, pad),
                size = androidx.compose.ui.geometry.Size(sz, sz),
                style = Stroke(width = s, cap = StrokeCap.Round),
            )
            val head = Path().apply {
                moveTo(size.width * 0.72f, size.height * 0.10f)
                lineTo(size.width * 0.88f, size.height * 0.28f)
                lineTo(size.width * 0.64f, size.height * 0.34f)
            }
            drawPath(head, fg, style = Stroke(width = s, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
private fun KpmCapsuleButton(
    label: String,
    primary: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.96f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "kpm-btn-scale",
    )
    Box(
        modifier = modifier
            .height(38.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(if (primary) P.ink else P.card)
            .then(if (primary) Modifier else Modifier.border(1.dp, P.line, CircleShape))
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 15.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (primary) P.inverse else P.ink,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun KpmSmallActionButton(label: String, primary: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (primary) P.ink else P.soft)
            .then(if (primary) Modifier else Modifier.border(1.dp, P.line, CircleShape))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(label, color = if (primary) P.inverse else P.ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun KpmSmallTag(label: String, filled: Boolean = false) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (filled) P.ink else P.soft)
            .then(if (filled) Modifier else Modifier.border(1.dp, P.line, CircleShape))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(label, color = if (filled) P.inverse else P.sub, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
    }
}
