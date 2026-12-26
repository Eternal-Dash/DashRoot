package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch

private val CrossEnterEasing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

private enum class DetailSheetKind {
    CURRENT_ENV,
    TARGET_MANAGER,
}

private class BenchCoordinates {
    var bench: LayoutCoordinates? = null
    var cards: LayoutCoordinates? = null
    var socket: LayoutCoordinates? = null

    // Sample both corners, including ancestor transforms. The cards' local space
    // is the bench at rest, even while the chamber has scaled it down to .975.
    fun rect(node: LayoutCoordinates?, destination: Boolean = false): Rect? {
        val root = bench?.takeIf { it.isAttached } ?: return null
        if (node == null || !node.isAttached) return null
        val origin = if (destination) cards?.takeIf { it.isAttached } ?: root else root
        val end = Offset(node.size.width.toFloat(), node.size.height.toFloat())
        return Rect(origin.localPositionOf(node, Offset.Zero), origin.localPositionOf(node, end))
            .takeUnless { it.isEmpty }
    }
}

private fun Modifier.crossMotion(
    entrance: Animatable<Float, *>, bridge: SwitchyardClockState?, delay: Int, direction: Int = 0,
) = graphicsLayer {
    val p = CrossEnterEasing.transform(((entrance.value - delay) / 480f).coerceIn(0f, 1f))
    val depart = bridge?.workbenchDepartP ?: 0f
    translationX = direction * 84.dp.toPx() * depart
    translationY = 14.dp.toPx() * (1f - p) + direction * 28.dp.toPx() * depart
    scaleX = .985f + .015f * p - .04f * depart
    scaleY = scaleX
    alpha = p * (1f - depart.coerceIn(0f, 1f))
}

private fun Modifier.modalLayer(visible: Boolean): Modifier = if (!visible) {
    clearAndSetSemantics { }
} else pointerInput(Unit) {
    awaitEachGesture { awaitFirstDown(requireUnconsumed = false) }
}

/**
 * 独立「方案切换」工作台页面（CROSS · 180° 中心错位四卡构图）：
 * - 严格接入真机设备信息、真实管理器安装/签名探测、静默 Root/BL 核验与云端发布元数据；
 * - 宽屏呈现原版 180° 错位四卡 + 中央 `— ⇄ —` 枢纽 + 内嵌 Identity Chamber（含共享元素飞入）+ Detail Sheet；
 * - 窄屏自动切换为清晰纵向错落栈，零重叠零裁切；
 * - 点击「置换构建 →」进入全屏轨辙扳道（Switchyard）准备与执行流程，退出返回时保留已选目标。
 */
@Composable
internal fun SchemeSwitchSubpage(
    device: DetectedDevice?,
    selectedTargetKind: ManagerKind?,
    onSelectedTargetKindChange: (ManagerKind?) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val requestSwitchyard = LocalRequestSchemeSwitch.current
    val switchyardActive = LocalSchemeSwitchActive.current

    val ksuUpdateState by ManagerUpdateRepository.observe(ManagerKind.KERNELSU).collectAsState()
    val novaUpdateState by ManagerUpdateRepository.observe(ManagerKind.SUKISU_NOVA).collectAsState()
    val nextUpdateState by ManagerUpdateRepository.observe(ManagerKind.KERNELSU_NEXT).collectAsState()
    val bakaUpdateState by ManagerUpdateRepository.observe(ManagerKind.BAKASU).collectAsState()
    val finaUpdateState by ManagerUpdateRepository.observe(ManagerKind.FINASU).collectAsState()
    val updateStatesByKind = mapOf(
        ManagerKind.KERNELSU to ksuUpdateState,
        ManagerKind.SUKISU_NOVA to novaUpdateState,
        ManagerKind.KERNELSU_NEXT to nextUpdateState,
        ManagerKind.BAKASU to bakaUpdateState,
        ManagerKind.FINASU to finaUpdateState,
    )

    var envRevision by remember { mutableIntStateOf(0) }
    var env by remember { mutableStateOf<SchemeSwitchEnvSnapshot?>(null) }
    var forceBuiltinFallback by remember(selectedTargetKind) { mutableStateOf(false) }

    var chamberOpen by remember { mutableStateOf(false) }
    var detailSheet by remember { mutableStateOf<DetailSheetKind?>(null) }
    val bridge = LocalSchemeSwitchBridge.current
    val reduced = !ValueAnimator.areAnimatorsEnabled()
    val coords = remember { BenchCoordinates() }
    val installedPackageMap = remember(env) {
        env?.inspectionsByKind?.mapValues { it.value.installedPackage }.orEmpty()
    }
    val icons by rememberManagerIcons(envRevision, installedPackageMap)
    val entrance = remember { Animatable(if (reduced) 730f else 0f) }
    LaunchedEffect(reduced) {
        if (reduced) entrance.snapTo(730f) else entrance.animateTo(730f, tween(730, easing = LinearEasing))
    }
    var flightKind by remember { mutableStateOf<ManagerKind?>(null) }
    var flightStart by remember { mutableStateOf(Rect.Zero) }
    var flightEnd by remember { mutableStateOf(Rect.Zero) }
    val flight = remember { Animatable(0f) }
    val chamber = remember { Animatable(0f) }
    LaunchedEffect(chamberOpen, reduced) {
        val target = if (chamberOpen) 1f else 0f
        if (reduced) chamber.snapTo(target)
        else chamber.animateTo(target, tween(if (chamberOpen) 400 else 240, easing = WizardMotion.EnterEasing))
    }

    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                envRevision++
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(envRevision, device) {
        env = SchemeSwitchRepository.loadEnvironment(context.applicationContext, device)
    }

    // 打开目标选择空间时，并发轻触全部 5 款管理器的官方发布元数据刷新（命中缓存零等待）
    LaunchedEffect(chamberOpen) {
        if (!chamberOpen) return@LaunchedEffect
        ManagerCatalog.enabledSpecs.forEach { spec ->
            if (spec.updateSpec?.enabled == true) {
                val st = ManagerUpdateRepository.observe(spec.kind).value
                if (!st.checking && st.latestRelease == null) {
                    launch {
                        ManagerUpdateRepository.checkLatest(context.applicationContext, spec.kind, force = false)
                    }
                }
            }
        }
    }

    // 选中支持云端更新的方案时触发真实云端元数据刷新
    LaunchedEffect(selectedTargetKind, forceBuiltinFallback) {
        val kind = selectedTargetKind ?: return@LaunchedEffect
        val spec = ManagerCatalog.spec(kind)
        if (!forceBuiltinFallback && spec.updateSpec != null && spec.updateSpec.enabled) {
            val st = updateStatesByKind[kind] ?: ManagerUpdateState(kind = kind)
            if (!st.checking && st.latestRelease == null) {
                ManagerUpdateRepository.checkLatest(context.applicationContext, kind, force = false)
            }
        }
    }

    // 处理页面内部浮层优先返回
    BackHandler(enabled = chamberOpen || detailSheet != null) {
        when {
            detailSheet != null -> detailSheet = null
            chamberOpen -> chamberOpen = false
        }
    }

    val snapshot = env ?: remember(device) {
        SchemeSwitchEnvSnapshot(
            deviceName = device?.name?.ifBlank { "Lenovo Y700 四代" } ?: "Lenovo Y700 四代",
            deviceModel = device?.model?.ifBlank { android.os.Build.MODEL.orEmpty() } ?: "TB322FC",
            systemLabel = device?.system?.ifBlank { "Android ${android.os.Build.VERSION.RELEASE}" } ?: "Android",
            kernelShort = shortKernelRelease(device?.kernelRelease),
            kernelFull = device?.kernelRelease.orEmpty(),
            kmiLabel = "android15-6.6",
            slot = device?.runningSlot,
            slotLabel = device?.runningSlot?.let { "${it.label} 槽" } ?: "读取中",
            bootloader = BootloaderEvaluation(BootloaderLockState.UNVERIFIED, "正在核验", emptyList()),
            rootState = ContinuityRootState.UNCHECKED,
            rootActiveInKernel = false,
            activeKind = ManagerKind.KERNELSU,
            activeKindConfirmed = false,
            activeInstalled = false,
            activeInspection = null,
            ksuInspection = null,
            novaInspection = null,
        )
    }

    // 活跃方案确认或变化时，若当前已选目标与活跃方案撞车则自动清空
    LaunchedEffect(snapshot.activeKind, snapshot.activeKindConfirmed, selectedTargetKind) {
        if (selectedTargetKind != null && !SchemeSwitchRepository.isTargetSelectable(snapshot, selectedTargetKind)) {
            flightKind = null
            forceBuiltinFallback = false
            onSelectedTargetKindChange(null)
        }
    }

    val targetSpec = selectedTargetKind?.let { ManagerCatalog.spec(it) }
    val targetUpdateState = selectedTargetKind?.let { updateStatesByKind[it] }
        ?: ManagerUpdateState(kind = ManagerKind.KERNELSU)
    val targetCloudSupported = targetSpec?.updateSpec != null && targetSpec.updateSpec.enabled

    val targetLoadStatus = when {
        targetSpec == null -> SchemeTargetLoadStatus.VACANT
        targetCloudSupported && !forceBuiltinFallback && targetUpdateState.checking && targetUpdateState.latestRelease == null ->
            SchemeTargetLoadStatus.LOADING
        targetCloudSupported && !forceBuiltinFallback && targetUpdateState.checkFailed && targetUpdateState.latestRelease == null ->
            SchemeTargetLoadStatus.ERROR
        else -> SchemeTargetLoadStatus.READY
    }

    val targetInfo: SchemeTargetInfo? = remember(targetSpec, targetUpdateState, snapshot, forceBuiltinFallback, targetLoadStatus) {
        if (targetSpec == null || targetLoadStatus != SchemeTargetLoadStatus.READY) {
            null
        } else {
            SchemeSwitchRepository.buildTargetInfo(
                spec = targetSpec,
                updateState = targetUpdateState,
                env = snapshot,
                forceBuiltinFallback = forceBuiltinFallback,
            )
        }
    }

    val currentPhase = when {
        switchyardActive -> SchemeSwitchPhase.REBUILDING
        selectedTargetKind != null -> SchemeSwitchPhase.COMPARING
        else -> SchemeSwitchPhase.VACANT
    }

    fun selectCandidate(kind: ManagerKind, source: LayoutCoordinates?) {
        if (!chamberOpen || flightKind != null) return
        if (!SchemeSwitchRepository.isTargetSelectable(snapshot, kind)) return
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val from = coords.rect(source)
        val to = coords.rect(coords.socket, destination = true)
        chamberOpen = false
        detailSheet = null
        forceBuiltinFallback = false
        onSelectedTargetKindChange(kind)
        if (!reduced && from != null && to != null) {
            flightStart = from
            flightEnd = to
            flightKind = kind
            scope.launch {
                try {
                    flight.snapTo(0f)
                    flight.animateTo(1f, tween(440, easing = LinearEasing))
                } finally {
                    flightKind = null
                    flight.snapTo(0f)
                }
            }
        }
    }

    fun triggerSwitchyard() {
        val info = targetInfo ?: return
        if (!SchemeSwitchRepository.isTargetSelectable(snapshot, info.spec.kind)) return
        if (flightKind != null || switchyardActive || chamberOpen || detailSheet != null) return
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        chamberOpen = false
        detailSheet = null
        requestSwitchyard(SwitchyardLaunchRequest(env = snapshot, target = info))
    }

    val overlayActive = chamberOpen || detailSheet != null || flightKind != null || switchyardActive
    CompositionLocalProvider(
        LocalManagerIcons provides icons,
        LocalTextStyle provides LocalTextStyle.current.copy(lineHeight = TextUnit.Unspecified),
    ) {
        Column(Modifier.fillMaxSize()) {
            // 顶栏：返回按钮 + 标题「方案切换」+ CROSS 标签 + 右侧三阶段指示器
            SchemeSwitchHeader(
                phase = currentPhase,
                onBack = {
                    when {
                        detailSheet != null -> detailSheet = null
                        chamberOpen -> chamberOpen = false
                        else -> {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onBack()
                        }
                    }
                },
            )

            Spacer(Modifier.height(10.dp))

            // 主体工作台：宽屏严格 180° 中心错位四卡；窄屏垂直错落栈
            BoxWithConstraints(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                val scale = SwitchyardGeometry.benchScale(maxWidth.value, maxHeight.value)
                val wideBench = scale >= .56f && LocalDensity.current.fontScale <= 1.12f
                if (wideBench) {
                    // 严格按 cross.css 黄金错位参数：bw=540, ww=308, ch=288, gx=20, hgy=19, ov=24
                    // 总宽 (540 - 24) * 2 = 1032；总高 (288 + 19) * 2 = 614
                    val bw = (540f * scale).dp
                    val ww = (308f * scale).dp
                    val ch = (288f * scale).dp
                    val gx = (20f * scale).dp
                    val hgy = (19f * scale).dp
                    val ov = (24f * scale).dp
                    val stageW = (1032f * scale).dp
                    val stageH = (614f * scale).dp
                    val cx = stageW / 2f
                    val cy = stageH / 2f

                    val detail by animateFloatAsState(
                        if (detailSheet != null) 1f else 0f, tween(260, easing = CrossEnterEasing), label = "detail",
                    )
                    var lastSheet by remember { mutableStateOf(DetailSheetKind.CURRENT_ENV) }
                    LaunchedEffect(detailSheet) { detailSheet?.let { lastSheet = it } }
                    Box(
                        modifier = Modifier.size(stageW, stageH).onGloballyPositioned { coords.bench = it },
                    ) {
                        Box(Modifier.fillMaxSize().graphicsLayer {
                            val dim = maxOf(detail, chamber.value)
                            alpha = 1f - .86f * dim
                            scaleX = 1f - .025f * dim
                            scaleY = scaleX
                        }) {
                            Box(Modifier.fillMaxSize().onGloballyPositioned { coords.cards = it }) {
                                // Card A：左上暗卡（当前管理器）
                                CurrentManagerDarkCard(
                                    env = snapshot,
                                    scale = scale,
                                    modifier = Modifier
                                        .offset(x = cx - bw + ov, y = cy - ch - hgy)
                                        .size(width = bw, height = ch)
                                        .crossMotion(entrance, bridge, 40, -1),
                                )

                                // Card B：右上伴随白卡（当前运行信息）
                                CurrentRuntimeInfoCard(
                                    env = snapshot,
                                    scale = scale,
                                    onOpenDetail = {
                                        if (!overlayActive) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            detailSheet = DetailSheetKind.CURRENT_ENV
                                        }
                                    },
                                    modifier = Modifier
                                        .offset(x = cx + ov + gx, y = cy - ch - hgy)
                                        .size(width = ww, height = ch)
                                        .crossMotion(entrance, bridge, 100),
                                )

                                // Card C：左下伴随白卡（目标管理器信息）
                                TargetManagerInfoCard(
                                    targetSpec = targetSpec,
                                    loadStatus = targetLoadStatus,
                                    targetInfo = targetInfo,
                                    scale = scale,
                                    onRetryCloud = {
                                        val kind = selectedTargetKind ?: return@TargetManagerInfoCard
                                        forceBuiltinFallback = false
                                        scope.launch {
                                            ManagerUpdateRepository.checkLatest(context.applicationContext, kind, force = true)
                                        }
                                    },
                                    onUseBuiltin = { forceBuiltinFallback = true },
                                    onOpenDetail = {
                                        if (!overlayActive && targetInfo != null) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            detailSheet = DetailSheetKind.TARGET_MANAGER
                                        }
                                    },
                                    modifier = Modifier
                                        .offset(x = cx - ov - gx - ww, y = cy + hgy)
                                        .size(width = ww, height = ch)
                                        .crossMotion(entrance, bridge, 190),
                                )

                                // Card D：右下暗卡（目标管理器，180° 镜像）
                                TargetManagerDarkCard(
                                    targetSpec = targetSpec,
                                    targetInfo = targetInfo,
                                    loadStatus = targetLoadStatus,
                                    emblemAlpha = {
                                        if (flightKind == null) 1f else ((flight.value * 440f - 340f) / 100f).coerceIn(0f, 1f)
                                    },
                                    scale = scale,
                                    onSocketPositioned = {
                                        coords.socket = it
                                        if (flightKind != null) coords.rect(it, true)?.let { rect -> flightEnd = rect }
                                    },
                                    onOpenChamber = {
                                        if (!overlayActive) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            chamberOpen = true
                                        }
                                    },
                                    onClearTarget = {
                                        if (overlayActive) return@TargetManagerDarkCard
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onSelectedTargetKindChange(null)
                                        forceBuiltinFallback = false
                                    },
                                    onStartBuild = ::triggerSwitchyard,
                                    modifier = Modifier
                                        .offset(x = cx - ov, y = cy + hgy)
                                        .size(width = bw, height = ch)
                                        .crossMotion(entrance, bridge, 250, 1),
                                )

                                // 中央 `— ⇄ —` 枢纽（精确锁在四卡中心）
                                CrossNexusJoint(
                                    hasTarget = selectedTargetKind != null,
                                    scale = scale,
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .crossMotion(entrance, bridge, 150),
                                )
                            }
                        }
                        IdentityChamberPanel(
                            env = snapshot,
                            selectedKind = selectedTargetKind,
                            updateStates = updateStatesByKind,
                            flyingKind = flightKind,
                            onSelect = ::selectCandidate,
                            onClose = { chamberOpen = false },
                            modifier = Modifier.fillMaxSize().modalLayer(chamberOpen).graphicsLayer {
                                val p = chamber.value
                                transformOrigin = TransformOrigin(.76f, .80f)
                                scaleX = .56f + .44f * p
                                scaleY = scaleX
                                translationX = if (p == 0f) size.width * 3 else 96.dp.toPx() * scale * (1f - p)
                                translationY = 80.dp.toPx() * scale * (1f - p)
                                alpha = p
                            },
                        )
                        WorkbenchDetailSheet(
                            kind = detailSheet ?: lastSheet, env = snapshot, targetInfo = targetInfo,
                            onClose = { detailSheet = null },
                            modifier = Modifier.fillMaxSize().modalLayer(detailSheet != null).graphicsLayer {
                                scaleX = .96f + .04f * detail
                                scaleY = scaleX
                                translationX = if (detail == 0f) size.width * 3 else 0f
                                alpha = detail
                            },
                        )
                        ManagerKind.entries.forEach { kind ->
                            ManagerEmblemTile(kind, 76.dp, Modifier.clearAndSetSemantics { }.graphicsLayer {
                                val raw = flight.value
                                val t = CrossEnterEasing.transform(raw)
                                val start = flightStart
                                val end = flightEnd
                                transformOrigin = TransformOrigin(0f, 0f)
                                translationX = SwitchyardGeometry.lerp(start.left, end.left, t)
                                translationY = SwitchyardGeometry.lerp(start.top, end.top, t)
                                scaleX = SwitchyardGeometry.lerp(start.width, end.width, t) / size.width
                                scaleY = SwitchyardGeometry.lerp(start.height, end.height, t) / size.height
                                alpha = if (flightKind != kind) 0f else ((1f - raw) * 4.4f).coerceIn(0f, 1f)
                            })
                        }
                    }
                } else {
                    // 竖屏 / 窄屏：纵向优雅错落栈 + 清晰交互
                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CurrentManagerDarkCard(
                            env = snapshot,
                            scale = 0.82f,
                            modifier = Modifier.fillMaxWidth().height(218.dp).crossMotion(entrance, bridge, 40, -1),
                        )
                        CurrentRuntimeInfoCard(
                            env = snapshot,
                            scale = 0.85f,
                            onOpenDetail = { detailSheet = DetailSheetKind.CURRENT_ENV },
                            modifier = Modifier.fillMaxWidth().height(216.dp).crossMotion(entrance, bridge, 100),
                        )
                        Box(Modifier.fillMaxWidth().padding(vertical = 2.dp), contentAlignment = Alignment.Center) {
                            CrossNexusJoint(selectedTargetKind != null, .92f, Modifier.crossMotion(entrance, bridge, 150))
                        }
                        TargetManagerDarkCard(
                            targetSpec = targetSpec,
                            targetInfo = targetInfo,
                            loadStatus = targetLoadStatus,
                            emblemAlpha = { 1f },
                            scale = 0.82f,
                            onSocketPositioned = {},
                            onOpenChamber = { chamberOpen = true },
                            onClearTarget = {
                                onSelectedTargetKindChange(null)
                                forceBuiltinFallback = false
                            },
                            onStartBuild = ::triggerSwitchyard,
                            modifier = Modifier.fillMaxWidth().height(218.dp).crossMotion(entrance, bridge, 250, 1),
                        )
                        TargetManagerInfoCard(
                            targetSpec = targetSpec,
                            loadStatus = targetLoadStatus,
                            targetInfo = targetInfo,
                            scale = 0.85f,
                            onRetryCloud = {
                                val kind = selectedTargetKind ?: return@TargetManagerInfoCard
                                forceBuiltinFallback = false
                                scope.launch {
                                    ManagerUpdateRepository.checkLatest(context.applicationContext, kind, force = true)
                                }
                            },
                            onUseBuiltin = { forceBuiltinFallback = true },
                            onOpenDetail = { if (targetInfo != null) detailSheet = DetailSheetKind.TARGET_MANAGER },
                            modifier = Modifier.fillMaxWidth().height(216.dp).crossMotion(entrance, bridge, 190),
                        )
                    }

                    if (chamberOpen) {
                        IdentityChamberDialog(
                            env = snapshot,
                            selectedKind = selectedTargetKind,
                            updateStates = updateStatesByKind,
                            onSelect = { k -> selectCandidate(k, null) },
                            onClose = { chamberOpen = false },
                        )
                    }
                    detailSheet?.let { kind ->
                        WorkbenchDetailDialog(
                            kind = kind,
                            env = snapshot,
                            targetInfo = targetInfo,
                            onClose = { detailSheet = null },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SchemeSwitchHeader(
    phase: SchemeSwitchPhase,
    onBack: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 560.dp
        if (compact) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    MoreBackButton(onClick = onBack)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "置换构建",
                                modifier = Modifier.semantics { heading() },
                                color = P.ink,
                                fontSize = 26.sp,
                                lineHeight = 32.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.7).sp,
                            )
                            CrossHeaderTag("CROSS")
                        }
                        Text(
                            text = "对比当前与目标管理器，按步骤进入置换构建流程。",
                            color = P.sub,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                CrossPhaseStepper(phase = phase)
            }
        } else {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f).padding(end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    MoreBackButton(onClick = onBack)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "置换构建",
                                modifier = Modifier.semantics { heading() },
                                color = P.ink,
                                fontSize = 28.sp,
                                lineHeight = 33.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.8).sp,
                            )
                            CrossHeaderTag("CROSS")
                        }
                        Text(
                            text = "对比当前与目标管理器，按步骤进入置换构建流程。",
                            color = P.sub,
                            fontSize = 12.5.sp,
                            lineHeight = 17.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                CrossPhaseStepper(phase = phase)
            }
        }
    }
}

@Composable
private fun CrossHeaderTag(text: String) {
    val isDark = P == Dark
    Box(
        Modifier
            .clip(CircleShape)
            .background(if (isDark) Color(0xFF252726) else Color(0xFFE9EAE6))
            .border(1.dp, P.line.copy(alpha = 0.7f), CircleShape)
            .padding(horizontal = 9.dp, vertical = 3.dp),
    ) {
        Text(
            text = text,
            color = P.sub,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.1.sp,
        )
    }
}

@Composable
private fun CrossPhaseStepper(phase: SchemeSwitchPhase) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(P.card)
            .border(1.dp, P.line, CircleShape)
            .padding(horizontal = 12.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SchemeSwitchPhase.entries.forEachIndexed { idx, item ->
            val isActive = item == phase
            val isPassed = item.index < phase.index
            val badgeBg = if (isActive) P.ink else if (isPassed) P.line else P.soft
            val badgeFg = if (isActive) P.inverse else if (isPassed) P.ink else P.sub
            val textColor = if (isActive || isPassed) P.ink else P.sub.copy(alpha = .75f)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(badgeBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = item.code,
                        color = badgeFg,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
                Text(
                    text = item.label,
                    color = textColor,
                    fontSize = 12.sp,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
            if (idx < SchemeSwitchPhase.entries.lastIndex) {
                Box(
                    Modifier
                        .width(14.dp)
                        .height(1.dp)
                        .background(P.line),
                )
            }
        }
    }
}

/** 中央 `— ⇄ —` 枢纽（无目标浅灰，选定目标后旋转 180° 并转为高对比黑底白箭）。 */
@Composable
private fun CrossNexusJoint(
    hasTarget: Boolean,
    scale: Float,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val rot by animateFloatAsState(
        targetValue = if (hasTarget && !reducedMotion) 180f else 0f,
        animationSpec = tween(460, easing = CrossEnterEasing),
        label = "nexus-rot",
    )
    val tickW = (if (hasTarget) 44f else 28f) * scale
    val tickColor = if (hasTarget) P.ink else P.line
    val coreBg = if (hasTarget) P.ink else P.card
    val coreFg = if (hasTarget) P.inverse else P.sub
    val coreBorder = if (hasTarget) P.ink else P.line

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy((10f * scale).dp),
    ) {
        Box(Modifier.width(tickW.dp).height(1.dp).background(tickColor))
        Box(
            modifier = Modifier
                .size((28f * scale).coerceAtLeast(26f).dp)
                .shadow(
                    elevation = if (hasTarget) 6.dp else 2.dp,
                    shape = CircleShape,
                    ambientColor = Color.Black.copy(alpha = if (hasTarget) 0.22f else 0.06f),
                    spotColor = Color.Black.copy(alpha = if (hasTarget) 0.24f else 0.08f),
                )
                .clip(CircleShape)
                .background(coreBg)
                .border(1.dp, coreBorder, CircleShape)
                .graphicsLayer { rotationZ = rot },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(13.dp)) {
                val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val w = size.width
                val h = size.height
                // 上向右箭头
                drawLine(coreFg, Offset(w * 0.16f, h * 0.34f), Offset(w * 0.82f, h * 0.34f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawPath(
                    Path().apply {
                        moveTo(w * 0.62f, h * 0.16f)
                        lineTo(w * 0.84f, h * 0.34f)
                        lineTo(w * 0.62f, h * 0.52f)
                    },
                    color = coreFg,
                    style = stroke,
                )
                // 下向左箭头
                drawLine(coreFg, Offset(w * 0.84f, h * 0.66f), Offset(w * 0.18f, h * 0.66f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawPath(
                    Path().apply {
                        moveTo(w * 0.38f, h * 0.48f)
                        lineTo(w * 0.16f, h * 0.66f)
                        lineTo(w * 0.38f, h * 0.84f)
                    },
                    color = coreFg,
                    style = stroke,
                )
            }
        }
        Box(Modifier.width(tickW.dp).height(1.dp).background(tickColor))
    }
}

/**
 * Card A（左上 · 暗色单色主卡）：当前活跃管理器（左文右图 + 同心圆弧 + 三列真实设备基线）。
 */
@Composable
private fun CurrentManagerDarkCard(
    env: SchemeSwitchEnvSnapshot,
    scale: Float,
    modifier: Modifier = Modifier,
) {
    val isDark = P == Dark
    val corner = (26f * scale).coerceIn(20f, 22f).dp
    val shape = RoundedCornerShape(corner)
    val padH = (26f * scale).coerceAtLeast(14f).dp
    val padV = (21f * scale).coerceAtLeast(11f).dp
    val tileSize = (90f * scale).coerceIn(66f, 76f).dp
    val titleSp = (36f * scale).coerceIn(24f, 28f).sp
    val metaSp = (13f * scale).coerceIn(11.5f, 13f).sp
    val roleSp = (12.5f * scale).coerceIn(11f, 13f).sp

    val darkBrush = remember(isDark) {
        if (isDark) {
            Brush.linearGradient(listOf(Color(0xFF1A1B1E), Color(0xFF23252A), Color(0xFF18191C)))
        } else {
            Brush.linearGradient(listOf(Color(0xFF151618), Color(0xFF1E2024), Color(0xFF141517)))
        }
    }

    Box(
        modifier = modifier
            .shadow(
                elevation = if (isDark) 3.dp else 6.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.24f),
                spotColor = Color.Black.copy(alpha = 0.30f),
            )
            .clip(shape)
            .background(darkBrush)
            .border(1.dp, Color.White.copy(alpha = if (isDark) 0.13f else 0.08f), shape),
    ) {
        // 极淡同心轨道细圆弧装饰（alpha = 0.05，克制无光污染）
        DarkCardOrbitalArcs(rightAnchored = true)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = padH, vertical = padV),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Zone 1：顶标签 + 活跃槽位状态胶囊
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "当前管理器",
                    color = Color.White.copy(alpha = 0.58f),
                    fontSize = roleSp,
                    fontWeight = FontWeight.SemiBold,
                )
                DarkStatusPill(
                    label = env.activeStatusPill,
                    showPulseDot = env.rootGranted || env.rootActiveInKernel,
                    scale = scale,
                )
            }

            // Zone 2：左名称+版本/包名，右暖白实体官方图标托盘
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = (14f * scale).dp),
                    verticalArrangement = Arrangement.spacedBy((8f * scale).coerceAtLeast(6f).dp),
                ) {
                    Text(
                        text = env.activeSpec.displayName,
                        color = Color.White,
                        fontSize = titleSp,
                        lineHeight = (titleSp.value * 1.08f).sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-1.0f * scale).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy((8f * scale).coerceAtLeast(6f).dp),
                    ) {
                        Box(
                            Modifier
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.16f))
                                .padding(horizontal = (10f * scale).coerceAtLeast(8f).dp, vertical = 2.5.dp),
                        ) {
                            Text(
                                text = env.activeVersionShort,
                                color = Color.White,
                                fontSize = metaSp,
                                fontWeight = FontWeight.SemiBold,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                                maxLines = 1,
                            )
                        }
                        Text(
                            text = env.activeSpec.officialPackage,
                            color = Color.White.copy(alpha = 0.62f),
                            fontSize = metaSp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                ManagerEmblemTile(kind = env.activeKind, size = tileSize)
            }

            // Zone 3：底部分隔线 + 三列真实设备信息
            Column(Modifier.fillMaxWidth()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(Color.White.copy(alpha = 0.10f)),
                )
                Spacer(Modifier.height((11f * scale).coerceAtLeast(8f).dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy((12f * scale).coerceAtLeast(8f).dp),
                ) {
                    DarkDeviceFact(
                        label = "当前设备",
                        value = env.deviceName,
                        scale = scale,
                        modifier = Modifier.weight(1.25f),
                    )
                    DarkDeviceFact(
                        label = "系统版本",
                        value = env.systemLabel,
                        scale = scale,
                        modifier = Modifier.weight(0.95f),
                    )
                    DarkDeviceFact(
                        label = "内核基线",
                        value = env.kernelShort,
                        scale = scale,
                        modifier = Modifier.weight(1.15f),
                    )
                }
            }
        }
    }
}

@Composable
private fun DarkDeviceFact(
    label: String,
    value: String,
    scale: Float,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.48f),
            fontSize = (11f * scale).coerceIn(10f, 11.5f).sp,
            maxLines = 1,
        )
        Text(
            text = value,
            color = Color.White.copy(alpha = 0.94f),
            fontSize = (13.5f * scale).coerceIn(11.5f, 14f).sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

/**
 * Card B（右上 · 浅色伴随卡）：当前运行信息（大字授权锚点 + 槽位胶囊 + 三行真实 KV + 签名摘要）。
 */
@Composable
private fun CurrentRuntimeInfoCard(
    env: SchemeSwitchEnvSnapshot,
    scale: Float,
    onOpenDetail: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDark = P == Dark
    val corner = (26f * scale).coerceIn(20f, 22f).dp
    val shape = RoundedCornerShape(corner)
    val padH = (20f * scale).coerceAtLeast(11f).dp
    val padV = (18f * scale).coerceAtLeast(10f).dp

    Column(
        modifier = modifier
            .shadow(
                elevation = if (isDark) 2.dp else 3.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = if (isDark) 0.24f else 0.05f),
                spotColor = Color.Black.copy(alpha = if (isDark) 0.28f else 0.07f),
            )
            .clip(shape)
            .background(P.card)
            .border(1.dp, P.line, shape)
            .padding(horizontal = padH, vertical = padV),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // 顶行
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "当前运行信息",
                    color = P.ink,
                    fontSize = (15f * scale).coerceIn(13.5f, 15.5f).sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                CrossDetailButton(onOpenDetail)
            }
            Spacer(Modifier.height((8f * scale).coerceAtLeast(6f).dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(P.line))
        }

        // 大字锚点 + 槽位胶囊
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = env.heroCalloutText,
                color = P.ink,
                fontSize = (25f * scale).coerceIn(20f, 22f).sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.7).sp,
                maxLines = 1,
            )
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(P.soft)
                    .padding(horizontal = 9.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(Modifier.size(5.5.dp).clip(CircleShape).background(P.ink))
                Text(
                    text = env.slotLabel,
                    color = P.ink,
                    fontSize = (11.5f * scale).coerceIn(10.5f, 12.5f).sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }

        // 三行真实 KV
        Column(verticalArrangement = Arrangement.spacedBy((7f * scale).coerceAtLeast(5f).dp)) {
            WorkbenchKvRow("BL 锁定态", env.bootloaderShortLabel, scale)
            WorkbenchKvRow("内核 KMI", env.kmiLabel, scale)
            WorkbenchKvRow("CLI 引擎", env.cliEngineLabel, scale)
        }

        // 底部摘要条
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(P.soft)
                .padding(horizontal = 10.dp, vertical = (7f * scale).coerceAtLeast(5.5f).dp),
        ) {
            Text(
                text = env.signatureFootNote,
                color = P.sub,
                fontSize = (11.5f * scale).coerceIn(10.5f, 12f).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Card C（左下 · 浅色伴随卡）：目标管理器信息（等待选择 / 获取中 / 就绪 / 失败重试）。
 */
@Composable
private fun TargetManagerInfoCard(
    targetSpec: ManagerSpec?,
    loadStatus: SchemeTargetLoadStatus,
    targetInfo: SchemeTargetInfo?,
    scale: Float,
    onRetryCloud: () -> Unit,
    onUseBuiltin: () -> Unit,
    onOpenDetail: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDark = P == Dark
    val corner = (26f * scale).coerceIn(20f, 22f).dp
    val shape = RoundedCornerShape(corner)
    val padH = (20f * scale).coerceAtLeast(11f).dp
    val padV = (18f * scale).coerceAtLeast(10f).dp

    val badgeLabel = when (loadStatus) {
        SchemeTargetLoadStatus.VACANT -> "等待选择"
        SchemeTargetLoadStatus.LOADING -> "获取中"
        SchemeTargetLoadStatus.READY -> targetInfo?.channelBadge ?: "已就绪"
        SchemeTargetLoadStatus.ERROR -> "获取失败"
    }
    val badgeDark = loadStatus == SchemeTargetLoadStatus.READY

    Column(
        modifier = modifier
            .shadow(
                elevation = if (isDark) 2.dp else 3.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = if (isDark) 0.24f else 0.05f),
                spotColor = Color.Black.copy(alpha = if (isDark) 0.28f else 0.07f),
            )
            .clip(shape)
            .background(P.card)
            .border(1.dp, P.line, shape)
            .padding(horizontal = padH, vertical = padV),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (scale < .76f) "目标信息" else "目标管理器信息",
                    color = P.ink,
                    fontSize = (15f * scale).coerceIn(13.5f, 15.5f).sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(if (badgeDark) P.ink else P.soft)
                            .then(if (badgeDark) Modifier else Modifier.border(1.dp, P.line, CircleShape))
                            .padding(horizontal = 8.dp, vertical = 2.5.dp),
                    ) {
                        Text(
                            text = badgeLabel,
                            color = if (badgeDark) P.inverse else P.sub,
                            fontSize = (10.5f * scale).coerceIn(10f, 11.5f).sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                    if (loadStatus == SchemeTargetLoadStatus.READY && targetInfo != null) {
                        CrossDetailButton(onOpenDetail)
                    }
                }
            }
            Spacer(Modifier.height((8f * scale).coerceAtLeast(6f).dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(P.line))
        }

        AnimatedContent(
            targetState = Triple(loadStatus, targetSpec, targetInfo),
            transitionSpec = { fadeIn(tween(240)) togetherWith fadeOut(tween(150)) },
            modifier = Modifier.weight(1f).fillMaxWidth(),
            label = "target-info-body",
        ) { (status, shownSpec, shownInfo) ->
            when (status) {
                SchemeTargetLoadStatus.VACANT -> {
                    Column(
                        Modifier.fillMaxSize().padding(top = (10f * scale).dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy((7f * scale).coerceAtLeast(6f).dp)) {
                            GhostBlueprintRow("目标版本", "—", scale)
                            GhostBlueprintRow("发布来源", "—", scale)
                            GhostBlueprintRow("适配 KMI", "—", scale)
                        }
                        Text(
                            text = "在右侧目标管理器槽位选定方案后，自动对照版本、KMI 与校验摘要。",
                            color = P.sub,
                            fontSize = (12f * scale).coerceIn(11f, 13f).sp,
                            lineHeight = (17f * scale).coerceIn(15.5f, 18.5f).sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                SchemeTargetLoadStatus.LOADING -> {
                    val infinite = rememberInfiniteTransition(label = "target-loading-bar")
                    val sweep by infinite.animateFloat(
                        initialValue = -0.4f,
                        targetValue = 1.4f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(1100, easing = LinearEasing),
                            repeatMode = RepeatMode.Restart,
                        ),
                        label = "sweep",
                    )
                    Column(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = "正在同步 ${shownSpec?.displayName.orEmpty()} 元数据…",
                            color = P.ink,
                            fontSize = (14f * scale).coerceIn(13f, 15.5f).sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = shownSpec?.updateSpec?.repository ?: "本地基线",
                            color = P.sub,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                        )
                        Spacer(Modifier.height(12.dp))
                        val trackColor = P.line
                        val barColor = P.ink
                        Canvas(
                            Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(CircleShape),
                        ) {
                            drawRect(trackColor)
                            val barW = size.width * 0.36f
                            val startX = size.width * sweep
                            drawRoundRect(
                                color = barColor,
                                topLeft = Offset(startX, 0f),
                                size = Size(barW, size.height),
                                cornerRadius = CornerRadius(size.height / 2f, size.height / 2f),
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Box(Modifier.fillMaxWidth(0.76f).height(10.dp).clip(RoundedCornerShape(5.dp)).background(P.soft))
                        Spacer(Modifier.height(7.dp))
                        Box(Modifier.fillMaxWidth(0.56f).height(10.dp).clip(RoundedCornerShape(5.dp)).background(P.soft))
                    }
                }

                SchemeTargetLoadStatus.ERROR -> {
                    Column(
                        Modifier.fillMaxSize().padding(top = (10f * scale).dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(P.soft)
                                .border(1.dp, P.line, RoundedCornerShape(12.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "暂时无法获取云端发布",
                                color = P.ink,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "所有上游路线均未返回有效版本，可重新获取或直接切用内置签名基线。",
                                color = P.sub,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MiniActionPill("重新获取", primary = true, onClick = onRetryCloud)
                            MiniActionPill("改用内置基线", primary = false, onClick = onUseBuiltin)
                        }
                    }
                }

                SchemeTargetLoadStatus.READY -> {
                    val info = shownInfo
                    if (info != null) {
                        Column(
                            Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(top = (8f * scale).dp),
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = info.versionShort,
                                    color = P.ink,
                                    fontSize = (25f * scale).coerceIn(20f, 22f).sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = (-0.6).sp,
                                    maxLines = 1,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                )
                                Text(
                                    text = info.sizeLabel,
                                    color = P.sub,
                                    fontSize = (11.5f * scale).coerceIn(10.5f, 12.5f).sp,
                                    fontWeight = FontWeight.Medium,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                )
                            }

                            Column(verticalArrangement = Arrangement.spacedBy((7f * scale).coerceAtLeast(5f).dp)) {
                                WorkbenchKvRow("发布日期", info.publishedLabel, scale)
                                WorkbenchKvRow("KMI 适配", info.kmiLabel, scale)
                                WorkbenchKvRow("APK 摘要", info.sha256Short, scale)
                            }

                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(P.soft)
                                    .padding(horizontal = 10.dp, vertical = (7f * scale).coerceAtLeast(5.5f).dp),
                            ) {
                                Text(
                                    text = info.summaryNote,
                                    color = P.sub,
                                    fontSize = (11.5f * scale).coerceIn(10.5f, 12f).sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GhostBlueprintRow(label: String, placeholder: String, scale: Float) {
    val lineCol = P.line
    Box(
        Modifier
            .fillMaxWidth()
            .height((29f * scale).coerceAtLeast(26f).dp)
            .clip(RoundedCornerShape(9.dp))
            .background(P.soft.copy(alpha = 0.72f)),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawRoundRect(
                color = lineCol,
                cornerRadius = CornerRadius(9.dp.toPx(), 9.dp.toPx()),
                style = Stroke(
                    width = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
                ),
            )
        }
        Row(
            Modifier.fillMaxSize().padding(horizontal = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(text = label, color = P.sub.copy(alpha = 0.8f), fontSize = (12f * scale).coerceIn(11f, 12.5f).sp)
            Text(text = placeholder, color = P.sub.copy(alpha = 0.55f), fontSize = (12f * scale).coerceIn(11f, 12.5f).sp)
        }
    }
}

@Composable
private fun WorkbenchKvRow(label: String, value: String, scale: Float) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            color = P.sub,
            fontSize = (13f * scale).coerceIn(12f, 13f).sp,
            maxLines = 1,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = value,
            color = P.ink,
            fontSize = (13f * scale).coerceIn(12f, 13f).sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

@Composable
private fun MiniActionPill(
    label: String,
    primary: Boolean,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .height(33.dp)
            .clip(CircleShape)
            .background(if (primary) P.ink else P.card)
            .border(1.dp, if (primary) P.ink else P.line, CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (primary) P.inverse else P.ink,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

/**
 * Card D（右下 · 暗色镜像主卡）：目标管理器（左槽位右文，与 Card A 呈 180° 镜像）。
 */
@Composable
private fun TargetManagerDarkCard(
    targetSpec: ManagerSpec?,
    targetInfo: SchemeTargetInfo?,
    loadStatus: SchemeTargetLoadStatus,
    emblemAlpha: () -> Float,
    scale: Float,
    onSocketPositioned: (LayoutCoordinates) -> Unit,
    onOpenChamber: () -> Unit,
    onClearTarget: () -> Unit,
    onStartBuild: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDark = P == Dark
    val corner = (26f * scale).coerceIn(20f, 22f).dp
    val shape = RoundedCornerShape(corner)
    val padH = (26f * scale).coerceAtLeast(14f).dp
    val padV = (21f * scale).coerceAtLeast(11f).dp
    val tileSize = (90f * scale).coerceIn(66f, 76f).dp
    val titleSp = if (targetSpec != null) {
        (36f * scale).coerceIn(24f, 28f).sp
    } else {
        (31f * scale).coerceIn(22f, 27f).sp
    }
    val metaSp = (13f * scale).coerceIn(11.5f, 13f).sp
    val roleSp = (12.5f * scale).coerceIn(11f, 13f).sp

    val isVacant = targetSpec == null
    val canLaunch = targetInfo != null && loadStatus == SchemeTargetLoadStatus.READY

    val darkBrush = remember(isDark, isVacant) {
        if (isVacant) {
            Brush.linearGradient(listOf(Color(0xFF191A1D), Color(0xFF23252A), Color(0xFF18191C)))
        } else {
            Brush.linearGradient(listOf(Color(0xFF151618), Color(0xFF1E2024), Color(0xFF141517)))
        }
    }

    Box(
        modifier = modifier
            .shadow(
                elevation = if (isDark) 3.dp else 6.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.24f),
                spotColor = Color.Black.copy(alpha = 0.30f),
            )
            .clip(shape)
            .background(darkBrush)
            .border(1.dp, Color.White.copy(alpha = if (isDark) 0.13f else 0.08f), shape),
    ) {
        DarkCardOrbitalArcs(rightAnchored = false)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = padH, vertical = padV),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Zone 1（镜像：左状态胶囊，右角色名）
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                DarkStatusPill(
                    label = when {
                        targetSpec == null -> "待定"
                        loadStatus == SchemeTargetLoadStatus.LOADING -> "核对目标中…"
                        loadStatus == SchemeTargetLoadStatus.ERROR -> "待确认来源"
                        else -> "已锁定目标"
                    },
                    showPulseDot = canLaunch,
                    scale = scale,
                )
                Text(
                    text = "目标管理器",
                    color = Color.White.copy(alpha = 0.58f),
                    fontSize = roleSp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            // Zone 2（镜像：左图标槽位按钮，右右对齐名称与元信息）
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TargetSocketTileButton(
                    targetKind = targetSpec?.kind,
                    emblemAlpha = emblemAlpha,
                    size = tileSize,
                    onPositioned = onSocketPositioned,
                    onClick = onOpenChamber,
                )

                Column(
                    modifier = Modifier.weight(1f).padding(start = (14f * scale).dp),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy((8f * scale).coerceAtLeast(6f).dp),
                ) {
                    Text(
                        text = targetSpec?.displayName ?: "待选定方案",
                        color = Color.White.copy(alpha = if (isVacant) 0.94f else 1f),
                        fontSize = titleSp,
                        lineHeight = (titleSp.value * 1.08f).sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.9f * scale).sp,
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (targetSpec == null) {
                        Text(
                            text = "点按左侧图标选择目标管理器",
                            color = Color.White.copy(alpha = 0.64f),
                            fontSize = (13.5f * scale).coerceIn(11.5f, 14f).sp,
                            lineHeight = (19f * scale).coerceIn(16f, 20f).sp,
                            textAlign = TextAlign.End,
                            maxLines = 2,
                        )
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy((8f * scale).coerceAtLeast(6f).dp),
                        ) {
                            Text(
                                text = targetSpec.officialPackage,
                                color = Color.White.copy(alpha = 0.62f),
                                fontSize = metaSp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Box(
                                Modifier
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.16f))
                                    .padding(horizontal = (10f * scale).coerceAtLeast(8f).dp, vertical = 2.5.dp),
                            ) {
                                Text(
                                    text = targetInfo?.versionShort
                                        ?: targetSpec.builtinVersionName?.let { "v$it" }
                                        ?: "云端版",
                                    color = Color.White,
                                    fontSize = metaSp,
                                    fontWeight = FontWeight.SemiBold,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }

            // Zone 3：底部操作条
            Column(Modifier.fillMaxWidth()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(Color.White.copy(alpha = 0.10f)),
                )
                Spacer(Modifier.height((11f * scale).coerceAtLeast(8f).dp))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    if (isVacant) {
                        Text(
                            text = "选择目标后可对照版本",
                            color = Color.White.copy(alpha = 0.48f),
                            fontSize = (12.5f * scale).coerceIn(11f, 13f).sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                        WhiteCapsuleCta(
                            label = "选择目标",
                            enabled = true,
                            scale = scale,
                            onClick = onOpenChamber,
                        )
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy((7f * scale).coerceAtLeast(6f).dp),
                        ) {
                            DarkGhostPill("取消", subtle = true, scale = scale, onClick = onClearTarget)
                            DarkGhostPill("更换目标", subtle = false, scale = scale, onClick = onOpenChamber)
                        }
                        WhiteCapsuleCta(
                            label = "置换构建",
                            enabled = canLaunch,
                            scale = scale,
                            onClick = onStartBuild,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DarkStatusPill(
    label: String,
    showPulseDot: Boolean,
    scale: Float,
) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.11f))
            .border(1.dp, Color.White.copy(alpha = 0.09f), CircleShape)
            .padding(horizontal = (11f * scale).coerceAtLeast(9f).dp, vertical = 3.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (showPulseDot) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(Color.White),
            )
        }
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.92f),
            fontSize = (12f * scale).coerceIn(10.5f, 12.5f).sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun DarkGhostPill(
    label: String,
    subtle: Boolean,
    scale: Float,
    onClick: () -> Unit,
) {
    val h = (38f * scale).coerceIn(33f, 40f).dp
    Box(
        Modifier
            .height(h)
            .clip(CircleShape)
            .background(if (subtle) Color.Transparent else Color.White.copy(alpha = 0.08f))
            .then(
                if (subtle) Modifier
                else Modifier.border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape),
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = if (subtle) 10.dp else (13f * scale).coerceAtLeast(11f).dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = Color.White.copy(alpha = if (subtle) 0.62f else 0.90f),
            fontSize = (13f * scale).coerceIn(12f, 13f).sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun WhiteCapsuleCta(
    label: String,
    enabled: Boolean,
    scale: Float,
    onClick: () -> Unit,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reducedMotion) 0.96f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "cta-press",
    )
    val h = (40f * scale).coerceIn(35f, 42f).dp
    Box(
        Modifier
            .height(h)
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
                alpha = if (enabled) 1f else 0.42f
            }
            .clip(CircleShape)
            .background(Color.White)
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = (18f * scale).coerceAtLeast(10f).dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                text = label,
                color = Color(0xFF141517),
                fontSize = (14f * scale).coerceIn(12.5f, 14.5f).sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            AssetIcon(R.drawable.ic_forward_light, null, Modifier.size(14.dp))
        }
    }
}

/** 暗卡内部极淡同心轨道圆弧装饰。 */
@Composable
private fun DarkCardOrbitalArcs(rightAnchored: Boolean) {
    Canvas(Modifier.fillMaxSize()) {
        val center = if (rightAnchored) {
            Offset(size.width * 0.88f, size.height * 0.52f)
        } else {
            Offset(size.width * 0.12f, size.height * 0.52f)
        }
        val baseR = size.height * 0.46f
        listOf(1.0f, 1.48f, 1.98f).forEachIndexed { i, mul ->
            drawCircle(
                color = Color.White.copy(alpha = 0.045f - i * 0.01f),
                radius = baseR * mul,
                center = center,
                style = Stroke(width = 1.dp.toPx()),
            )
        }
    }
}

/**
 * Card D 左侧槽位按钮：空缺时绘制四角取景 L 形准星 + `?`，选定后变为实体暖白托盘。
 */
@Composable
private fun TargetSocketTileButton(
    targetKind: ManagerKind?,
    emblemAlpha: () -> Float,
    size: Dp,
    onPositioned: (LayoutCoordinates) -> Unit,
    onClick: () -> Unit,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.94f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "socket-press",
    )
    val corner = (size.value * 0.24f).dp

    Box(
        modifier = Modifier
            .size(size)
            .onGloballyPositioned { coords -> onPositioned(coords) }
            .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
            .clip(RoundedCornerShape(corner))
            .clickable(
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (targetKind != null) {
            ManagerEmblemTile(kind = targetKind, size = size, modifier = Modifier.graphicsLayer { alpha = emblemAlpha() })
        } else {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.White.copy(alpha = 0.05f)),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val cr = corner.toPx()
                    // 虚线外框
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.30f),
                        cornerRadius = CornerRadius(cr, cr),
                        style = Stroke(
                            width = 1.3.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 9f)),
                        ),
                    )
                    // 四角取景 L 形准星
                    val m = this.size.width * 0.20f
                    val arm = this.size.width * 0.14f
                    val sw = 1.7.dp.toPx()
                    val c = Color.White.copy(alpha = 0.72f)
                    // 左上
                    drawLine(c, Offset(m, m + arm), Offset(m, m), sw, StrokeCap.Round)
                    drawLine(c, Offset(m, m), Offset(m + arm, m), sw, StrokeCap.Round)
                    // 右上
                    drawLine(c, Offset(this.size.width - m - arm, m), Offset(this.size.width - m, m), sw, StrokeCap.Round)
                    drawLine(c, Offset(this.size.width - m, m), Offset(this.size.width - m, m + arm), sw, StrokeCap.Round)
                    // 左下
                    drawLine(c, Offset(m, this.size.height - m - arm), Offset(m, this.size.height - m), sw, StrokeCap.Round)
                    drawLine(c, Offset(m, this.size.height - m), Offset(m + arm, this.size.height - m), sw, StrokeCap.Round)
                    // 右下
                    drawLine(c, Offset(this.size.width - m - arm, this.size.height - m), Offset(this.size.width - m, this.size.height - m), sw, StrokeCap.Round)
                    drawLine(c, Offset(this.size.width - m, this.size.height - m - arm), Offset(this.size.width - m, this.size.height - m), sw, StrokeCap.Round)
                }
                Text(
                    text = "?",
                    color = Color.White.copy(alpha = 0.88f),
                    fontSize = (size.value * 0.34f).sp,
                    fontWeight = FontWeight.Light,
                )
            }
        }
    }
}

/**
 * 工作台内嵌 Identity Chamber（黑白高对比清爽目标管理器选择面板）。
 */
@Composable
private fun IdentityChamberPanel(
    env: SchemeSwitchEnvSnapshot,
    selectedKind: ManagerKind?,
    updateStates: Map<ManagerKind, ManagerUpdateState>,
    flyingKind: ManagerKind?,
    onSelect: (ManagerKind, LayoutCoordinates?) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dark = P == Dark
    val shape = RoundedCornerShape(24.dp)
    val panelSurface = if (dark) Color(0xFF0E0F10) else Color(0xFFF4F5F3)
    val panelBorder = if (dark) Color.White.copy(alpha = 0.14f) else Color(0xFF111213).copy(alpha = 0.12f)
    Column(
        modifier = modifier
            .shadow(
                elevation = if (dark) 12.dp else 10.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = if (dark) 0.45f else 0.16f),
                spotColor = Color.Black.copy(alpha = if (dark) 0.50f else 0.18f),
            )
            .clip(shape)
            .background(panelSurface)
            .border(1.dp, panelBorder, shape)
            .padding(horizontal = 22.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // 顶头：黑白清晰层级，信息克制
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "选择目标管理器",
                    color = P.ink,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp,
                )
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(P.ink)
                        .padding(horizontal = 10.dp, vertical = 3.5.dp),
                ) {
                    Text(
                        text = "当前 ${env.activeSpec.displayName}",
                        color = P.inverse,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
            CrossCloseButton(dark, onClose)
        }

        Spacer(Modifier.height(14.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(P.line))
        Spacer(Modifier.height(14.dp))

        // 3 × 2 清爽六格（5 款 KSU 系管理器 + 1 格预留）
        val recommendedKind = if (env.activeKind == ManagerKind.KERNELSU) {
            ManagerKind.SUKISU_NOVA
        } else {
            ManagerKind.KERNELSU
        }
        val candidates = listOf(
            ManagerCatalog.SUKISU_NOVA,
            ManagerCatalog.KERNELSU,
            ManagerCatalog.KERNELSU_NEXT,
            ManagerCatalog.BAKASU,
            ManagerCatalog.FINASU,
        )
        val topRow = candidates.take(3)
        val bottomRow = candidates.drop(3)

        fun versionSummaryOf(spec: ManagerSpec): String {
            val st = updateStates[spec.kind]
            val rel = st?.latestRelease
            return when {
                rel != null -> "v${rel.versionName}"
                st?.checking == true -> "查询中…"
                spec.builtinVersionName != null -> "内置 v${spec.builtinVersionName}"
                else -> "官方云端"
            }
        }

        Column(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                topRow.forEach { spec ->
                    val isCurrent = env.activeKindConfirmed && spec.kind == env.activeKind
                    val selectable = SchemeSwitchRepository.isTargetSelectable(env, spec.kind)
                    ChamberCandidateCard(
                        spec = spec,
                        versionSummary = versionSummaryOf(spec),
                        isCurrent = isCurrent,
                        selectable = selectable,
                        isSelected = selectable && spec.kind == selectedKind,
                        isRecommended = selectable && spec.kind == recommendedKind,
                        inFlight = spec.kind == flyingKind,
                        compact = true,
                        onPick = { rect -> if (selectable) onSelect(spec.kind, rect) },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            }
            Row(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                bottomRow.forEach { spec ->
                    val isCurrent = env.activeKindConfirmed && spec.kind == env.activeKind
                    val selectable = SchemeSwitchRepository.isTargetSelectable(env, spec.kind)
                    ChamberCandidateCard(
                        spec = spec,
                        versionSummary = versionSummaryOf(spec),
                        isCurrent = isCurrent,
                        selectable = selectable,
                        isSelected = selectable && spec.kind == selectedKind,
                        isRecommended = selectable && spec.kind == recommendedKind,
                        inFlight = spec.kind == flyingKind,
                        compact = true,
                        onPick = { rect -> if (selectable) onSelect(spec.kind, rect) },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
                ChamberRoadmapPlaceholder(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        }
    }
}

@Composable
private fun ChamberCandidateCard(
    spec: ManagerSpec,
    versionSummary: String,
    isCurrent: Boolean,
    selectable: Boolean,
    isSelected: Boolean,
    isRecommended: Boolean,
    onPick: (LayoutCoordinates?) -> Unit,
    inFlight: Boolean = false,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val dark = P == Dark
    var emblemCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val shape = RoundedCornerShape(18.dp)
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && selectable && ValueAnimator.areAnimatorsEnabled()) 0.975f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "chamber-card-press",
    )

    // 黑白高对比配色：选中为纯黑底白字，普通为洁白卡片黑字，不可选清晰柔灰
    val cardBg = when {
        isSelected -> if (dark) Color.White else Color(0xFF111213)
        !selectable -> if (dark) Color(0xFF141516) else Color(0xFFECEEEB)
        else -> if (dark) Color(0xFF18191B) else Color.White
    }
    val cardBorder = when {
        isSelected -> if (dark) Color.White else Color(0xFF111213)
        !selectable -> P.line.copy(alpha = 0.7f)
        else -> if (dark) Color.White.copy(alpha = 0.12f) else Color(0xFF111213).copy(alpha = 0.10f)
    }
    val titleColor = when {
        isSelected -> if (dark) Color(0xFF111213) else Color.White
        !selectable -> P.sub
        else -> P.ink
    }
    val subColor = when {
        isSelected -> if (dark) Color(0xFF111213).copy(alpha = 0.72f) else Color.White.copy(alpha = 0.74f)
        !selectable -> P.sub.copy(alpha = 0.72f)
        else -> P.sub
    }

    val badgeText = when {
        isCurrent && !selectable -> "当前方案"
        isSelected -> "已选"
        isRecommended -> "推荐"
        else -> null
    }
    val badgeBg = when {
        isSelected -> if (dark) Color(0xFF111213) else Color.White
        !selectable -> P.line.copy(alpha = 0.85f)
        else -> P.ink
    }
    val badgeFg = when {
        isSelected -> if (dark) Color.White else Color(0xFF111213)
        !selectable -> P.sub
        else -> P.inverse
    }

    val shortTag = when (spec.kind) {
        ManagerKind.SUKISU_NOVA -> "KPM · SUSFS · 随机 CLI"
        ManagerKind.KERNELSU -> "官方主线 · 唯一内置"
        ManagerKind.KERNELSU_NEXT -> "活跃衍生 · 同源 LKM"
        ManagerKind.BAKASU -> "单包集成全系 GKI"
        ManagerKind.FINASU -> "FolkZygisk · Sui 引擎"
    }

    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
                alpha = if (selectable) 1f else 0.62f
            }
            .clip(shape)
            .background(cardBg)
            .border(if (isSelected) 1.5.dp else 1.dp, cardBorder, shape)
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = selectable,
                role = Role.Button,
            ) { onPick(emblemCoords) }
            .padding(horizontal = if (compact) 15.dp else 18.dp, vertical = if (compact) 14.dp else 16.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            ManagerEmblemTile(
                kind = spec.kind,
                size = 46.dp,
                modifier = Modifier
                    .border(
                        1.dp,
                        if (isSelected) Color.Transparent else P.line.copy(alpha = 0.65f),
                        RoundedCornerShape(24),
                    )
                    .onGloballyPositioned { emblemCoords = it }
                    .graphicsLayer { alpha = if (inFlight) 0f else 1f },
            )
            if (badgeText != null) {
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(badgeBg)
                        .padding(horizontal = 9.dp, vertical = 3.5.dp),
                ) {
                    Text(
                        text = badgeText,
                        color = badgeFg,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = spec.displayName,
                color = titleColor,
                fontSize = if (compact) 18.sp else 19.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = shortTag,
                color = subColor,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = versionSummary,
                color = if (isSelected) titleColor else P.ink.copy(alpha = if (selectable) 0.88f else 0.55f),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                style = TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (selectable) {
                val useDarkIcon = if (isSelected) !dark else dark
                AssetIcon(
                    id = if (useDarkIcon) R.drawable.ic_forward_dark else R.drawable.ic_forward_light,
                    description = null,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

@Composable
private fun ChamberRoadmapPlaceholder(modifier: Modifier = Modifier) {
    val dark = P == Dark
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (dark) Color(0xFF141516) else Color(0xFFEEF0ED)),
    ) {
        val dashColor = if (dark) Color.White.copy(alpha = 0.16f) else Color(0xFF111213).copy(alpha = 0.16f)
        Canvas(Modifier.fillMaxSize()) {
            drawRoundRect(
                color = dashColor,
                cornerRadius = CornerRadius(18.dp.toPx(), 18.dp.toPx()),
                style = Stroke(
                    width = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f)),
                ),
            )
        }
        Column(
            Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(if (dark) Color.White.copy(alpha = 0.08f) else Color.White),
                contentAlignment = Alignment.Center,
            ) {
                Text("+", color = P.sub, fontSize = 22.sp, fontWeight = FontWeight.Light)
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = "更多方案",
                    color = P.ink.copy(alpha = 0.72f),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "后续版本持续扩充",
                    color = P.sub,
                    fontSize = 12.5.sp,
                )
            }
        }
    }
}

/** 工作台内嵌 Detail Sheet（完整技术详情，双列展示真实字段）。 */
@Composable
private fun WorkbenchDetailSheet(
    kind: DetailSheetKind,
    env: SchemeSwitchEnvSnapshot,
    targetInfo: SchemeTargetInfo?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(22.dp)
    val title = when (kind) {
        DetailSheetKind.CURRENT_ENV -> "当前运行环境技术详情"
        DetailSheetKind.TARGET_MANAGER -> "${targetInfo?.spec?.displayName ?: "目标方案"} 校验详情"
    }
    val pairs: List<Pair<String, String>> = when (kind) {
        DetailSheetKind.CURRENT_ENV -> listOf(
            "当前方案" to "${env.activeSpec.displayName} ${env.activeVersionFull}",
            "官方包名" to env.activeSpec.officialPackage,
            "硬件机型" to "${env.deviceName} (${env.deviceModel})",
            "系统版本" to env.systemLabel,
            "活动槽位" to env.slotLabel,
            "Root 状态" to "${env.heroCalloutText} · ${env.rootState.name}",
            "BL 核验" to env.bootloader.summary,
            "内核 KMI" to env.kmiLabel,
            "完整内核" to env.kernelFull,
            "签名核验" to env.signatureFootNote,
        )
        DetailSheetKind.TARGET_MANAGER -> targetInfo?.detailPairs.orEmpty()
    }
    val footNote = when (kind) {
        DetailSheetKind.CURRENT_ENV -> "以上参数由本机只读系统属性、包管理器与静默 Root 探测实时采集。"
        DetailSheetKind.TARGET_MANAGER -> targetInfo?.sourceFootnote ?: ""
    }

    Column(
        modifier = modifier
            .shadow(8.dp, shape, ambientColor = Color.Black.copy(alpha = 0.14f), spotColor = Color.Black.copy(alpha = 0.16f))
            .clip(shape)
            .background(P.card)
            .border(1.dp, P.line, shape)
            .padding(horizontal = 20.dp, vertical = 15.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                color = P.ink,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
            )
            CrossCloseButton(P.bg.red < .5f, onClose)
        }
        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(P.line))
        Spacer(Modifier.height(14.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            pairs.chunked(2).forEach { rowPairs ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    rowPairs.forEach { (k, v) ->
                        Column(
                            Modifier
                                .weight(1f)
                                .border(0.dp, Color.Transparent),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(text = k, color = P.sub, fontSize = 11.5.sp)
                            Text(
                                text = v,
                                color = P.ink,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                            Spacer(Modifier.height(6.dp))
                            Box(Modifier.fillMaxWidth().height(1.dp).background(P.soft))
                        }
                    }
                    if (rowPairs.size == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(P.soft)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Text(text = footNote, color = P.sub, fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
}

/** 窄屏弹窗形式 Identity Chamber（黑白高对比清爽设计）。 */
@Composable
private fun IdentityChamberDialog(
    env: SchemeSwitchEnvSnapshot,
    selectedKind: ManagerKind?,
    updateStates: Map<ManagerKind, ManagerUpdateState>,
    onSelect: (ManagerKind) -> Unit,
    onClose: () -> Unit,
) {
    val dark = P == Dark
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val shape = RoundedCornerShape(24.dp)
        Column(
            Modifier
                .padding(18.dp)
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .clip(shape)
                .background(if (dark) Color(0xFF0E0F10) else Color(0xFFF4F5F3))
                .border(1.dp, if (dark) Color.White.copy(alpha = 0.14f) else P.line, shape)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("选择目标管理器", color = P.ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                CrossCloseButton(dark, onClose)
            }
            val recommendedKind = if (env.activeKind == ManagerKind.KERNELSU) ManagerKind.SUKISU_NOVA else ManagerKind.KERNELSU
            listOf(
                ManagerCatalog.SUKISU_NOVA,
                ManagerCatalog.KERNELSU,
                ManagerCatalog.KERNELSU_NEXT,
                ManagerCatalog.BAKASU,
                ManagerCatalog.FINASU,
            ).forEach { spec ->
                val isCurrent = env.activeKindConfirmed && spec.kind == env.activeKind
                val selectable = SchemeSwitchRepository.isTargetSelectable(env, spec.kind)
                val rel = updateStates[spec.kind]?.latestRelease
                val verText = when {
                    rel != null -> "v${rel.versionName}"
                    spec.builtinVersionName != null -> "内置 v${spec.builtinVersionName}"
                    else -> "官方云端"
                }
                ChamberCandidateCard(
                    spec = spec,
                    versionSummary = verText,
                    isCurrent = isCurrent,
                    selectable = selectable,
                    isSelected = selectable && spec.kind == selectedKind,
                    isRecommended = selectable && spec.kind == recommendedKind,
                    onPick = { if (selectable) onSelect(spec.kind) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 148.dp),
                )
            }
        }
    }
}

/** 窄屏弹窗形式 Detail Sheet。 */
@Composable
private fun WorkbenchDetailDialog(
    kind: DetailSheetKind,
    env: SchemeSwitchEnvSnapshot,
    targetInfo: SchemeTargetInfo?,
    onClose: () -> Unit,
) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        WorkbenchDetailSheet(
            kind = kind,
            env = env,
            targetInfo = targetInfo,
            onClose = onClose,
            modifier = Modifier
                .padding(18.dp)
                .widthIn(max = 500.dp)
                .fillMaxWidth()
                .heightIn(max = 560.dp),
        )
    }
}

@Composable
private fun CrossDetailButton(onClick: () -> Unit) {
    Row(Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 3.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("详情", color = P.sub, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
        AssetIcon(if (P.bg.red < .5f) R.drawable.ic_forward_dark else R.drawable.ic_forward_light,
            null, Modifier.size(13.dp))
    }
}

@Composable
private fun CrossCloseButton(dark: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(36.dp).clip(CircleShape)
        .background(if (dark) Color.White.copy(.1f) else P.soft)
        .clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        AssetIcon(if (dark) R.drawable.ic_close_dark else R.drawable.ic_close_light,
            "关闭", Modifier.size(16.dp))
    }
}
