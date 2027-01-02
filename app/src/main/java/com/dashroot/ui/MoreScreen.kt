package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.sin

private val ManagerInspection.versionLabel: String
    get() = if (!SchemeSwitchRepository.isManagerPresent(this)) installedDisplay else {
        val version = installedVersionName?.trim()?.trimStart('v', 'V').orEmpty()
        if (version.isEmpty()) "已安装" else "v$version" + (installedVersionCode?.let { " ($it)" } ?: "")
    }

internal enum class MoreToolGlyph {
    SCHEME_UPDATE,
    SCHEME_SWITCH,
    KPM_MANAGER,
}

internal data class MoreToolEntry(
    val id: String,
    val title: String,
    val headline: String,
    val subtitle: String,
    val glyph: MoreToolGlyph,
    val statusBadge: String? = "开发中",
    val highlightBadge: Boolean = false,
    val metaLabel: String? = null,
    val metaValue: String? = null,
    val secondaryMetaLabel: String? = null,
    val secondaryMetaValue: String? = null,
    val enabled: Boolean = false,
    val onClick: () -> Unit = {},
)

private enum class MoreSubpage {
    OVERVIEW,
    SCHEME_UPDATE,
    SCHEME_SWITCH,
    KPM_MANAGER,
}

private data class SchemeHeroCopy(
    val englishStatus: String,
    val chineseStatus: String,
)

/**
 * 「更多」一级扩展工具页（插在「主页」与「日志」之间）：
 * - 首页去副标题、整体上移，两张卡保持严格等宽等高与柔和轻微阴影；
 * - 方案更新页仅针对当前设备运行方案，采用黑色动态波浪大卡 + 左阴影可滚更新日志卡 + 右内嵌版本操作卡，
 *   点击「更新构建」弹出续态构建确认窗并以同款全屏涟漪转场进入轻盈四步续态流水线。
 */
@Composable
internal fun MoreScreen(
    tools: List<MoreToolEntry>? = null,
    device: DetectedDevice? = null,
    wide: Boolean = true,
) {
    val tabSelected = LocalTabSelected.current
    var everSelected by remember { mutableStateOf(tabSelected) }
    LaunchedEffect(tabSelected) {
        if (tabSelected && !everSelected) everSelected = true
    }

    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val goHome = LocalGoHome.current
    val density = LocalDensity.current
    var subpage by rememberSaveable { mutableStateOf(MoreSubpage.OVERVIEW) }
    var switchTargetKind by rememberSaveable { mutableStateOf<ManagerKind?>(null) }
    var inspectionRevision by remember { mutableIntStateOf(0) }
    var probe by remember { mutableStateOf(MoreAccessSnapshot()) }
    val manual by ManagerIdentityOverridePrefs.state.collectAsState()
    val debugBypass by DebugBypassPrefs.state.collectAsState()
    val accessSnapshot = remember(probe, manual, debugBypass) {
        val merged = probe.copy(manualKind = manual?.kind)
        if (!merged.allowed && debugBypass && merged.rootState != ContinuityRootState.UNCHECKED) {
            val fallbackKind = merged.detectedKind
                ?: merged.inspectionsByKind.values.firstOrNull { SchemeSwitchRepository.isManagerPresent(it) }?.spec?.kind
                ?: ManagerKind.KERNELSU
            val fallbackMap = if (merged.inspectionsByKind.isNotEmpty()) {
                merged.inspectionsByKind
            } else {
                ManagerCatalog.enabledSpecs.associate { it.kind to ManagerInspection(ManagerInstallStatus.MISSING, spec = it) }
            }
            merged.copy(
                rootState = ContinuityRootState.GRANTED,
                inspectionsByKind = fallbackMap,
                automatic = ManagerDetection(fallbackKind, DetectionSource.SINGLE_INSTALLED_WEAK),
            )
        } else {
            merged
        }
    }
    var gateDialogFeature by remember { mutableStateOf<String?>(null) }
    var noManagerNotice by remember { mutableStateOf(false) }
    var pickerManagers by remember { mutableStateOf<List<InstalledRootManager>?>(null) }
    var manualOverrideDialogOpen by remember { mutableStateOf(false) }
    val activeUpdateState = accessSnapshot.detectedKind?.let {
        ManagerUpdateRepository.observe(it).collectAsState().value
    }

    LaunchedEffect(Unit) {
        DebugBypassPrefs.load(context.applicationContext)
    }

    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                inspectionRevision++
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    // 同一轮前台检查只采样一次。切换子页、修改身份和刷新云端数据复用快照。
    LaunchedEffect(tabSelected, inspectionRevision) {
        if (tabSelected) probe = MoreAccessPolicy.inspect(context.applicationContext)
    }

    LaunchedEffect(tabSelected, accessSnapshot) {
        if (!tabSelected) return@LaunchedEffect
        val latest = accessSnapshot
        if (!latest.allowed && latest.access != MoreAccess.CHECKING) subpage = MoreSubpage.OVERVIEW
        val activeKind = latest.detectedKind
        val activeSpec = activeKind?.let { ManagerCatalog.spec(it) }
        if (latest.allowed && activeKind != null && activeSpec?.updateSpec?.enabled == true) {
            val st = ManagerUpdateRepository.observe(activeKind).value
            if (st.latestRelease == null && !st.checking) {
                ManagerUpdateRepository.checkLatest(context.applicationContext, activeKind, force = false)
            }
        }
    }

    fun handleOpenManagers() {
        scope.launch {
            val installed = RootManagerLauncherCatalog.scanInstalled(context.applicationContext)
            when (installed.size) {
                0 -> {
                    noManagerNotice = true
                }
                1 -> {
                    noManagerNotice = false
                    gateDialogFeature = null
                    RootManagerLauncherCatalog.launch(context, installed.single())
                }
                else -> {
                    noManagerNotice = false
                    gateDialogFeature = null
                    pickerManagers = installed
                }
            }
        }
    }

    BackHandler(enabled = tabSelected && subpage != MoreSubpage.OVERVIEW) {
        subpage = MoreSubpage.OVERVIEW
    }

    val resolvedTools = tools ?: remember(activeUpdateState, accessSnapshot) {
        val allowed = accessSnapshot.allowed
        val activeInspection = accessSnapshot.inspection
        val activeSpec = activeInspection?.spec
        val release = activeUpdateState?.latestRelease

        val updateEntry = if (!allowed || activeSpec == null || activeUpdateState == null) {
            MoreToolEntry(
                id = "scheme_update",
                title = "方案更新",
                headline = accessSnapshot.access.headline,
                subtitle = accessSnapshot.access.hint,
                glyph = MoreToolGlyph.SCHEME_UPDATE,
                statusBadge = null,
                highlightBadge = false,
                metaLabel = null,
                metaValue = null,
                secondaryMetaLabel = null,
                secondaryMetaValue = null,
                enabled = true,
                onClick = {
                    if (accessSnapshot.access != MoreAccess.CHECKING) {
                        noManagerNotice = false
                        gateDialogFeature = "方案更新"
                    }
                },
            )
        } else {
            val cloudEnabled = activeSpec.updateSpec?.enabled == true
            val installedVer = activeInspection.versionLabel
            val hasCloudUpdate = cloudEnabled && release != null && activeUpdateState.verdict == UpgradeVerdict.UPDATE_AVAILABLE
            val updateBadge = when {
                !cloudEnabled -> "暂未开放"
                activeUpdateState.checking -> "正在获取"
                hasCloudUpdate -> "发现更新"
                activeUpdateState.verdict == UpgradeVerdict.UP_TO_DATE -> "已是最新"
                activeUpdateState.verdict == UpgradeVerdict.DOWNGRADE_BLOCKED -> "本机更新"
                activeUpdateState.verdict == UpgradeVerdict.UNVERIFIED_ASSET ||
                    activeUpdateState.verdict == UpgradeVerdict.VERSION_CONFLICT -> "校验异常"
                activeUpdateState.checkFailed && release == null -> "获取失败"
                else -> "待检查"
            }
            val cloudShort = when {
                !cloudEnabled -> "暂未开放"
                release != null -> "v${release.versionName} (${release.versionCode})"
                activeUpdateState.checking -> "正在获取…"
                activeUpdateState.checkFailed -> "暂时无法获取"
                activeSpec.builtinVersionName != null -> "内置 v${activeSpec.builtinVersionName}"
                else -> "待联网获取"
            }
            MoreToolEntry(
                id = "scheme_update",
                title = "方案更新",
                headline = activeSpec.displayName,
                subtitle = "官方发布新版本同步",
                glyph = MoreToolGlyph.SCHEME_UPDATE,
                statusBadge = updateBadge,
                highlightBadge = true,
                metaLabel = "当前版本",
                metaValue = installedVer,
                secondaryMetaLabel = "云端最新",
                secondaryMetaValue = cloudShort,
                enabled = true,
                onClick = { subpage = MoreSubpage.SCHEME_UPDATE },
            )
        }

        val switchEntry = if (!allowed || activeSpec == null) {
            MoreToolEntry(
                id = "scheme_switch",
                title = "方案切换",
                headline = accessSnapshot.access.headline,
                subtitle = accessSnapshot.access.hint,
                glyph = MoreToolGlyph.SCHEME_SWITCH,
                statusBadge = null,
                highlightBadge = false,
                metaLabel = "当前状态",
                metaValue = accessSnapshot.access.headline,
                secondaryMetaLabel = "可切目标",
                secondaryMetaValue = "5 款 KSU 系管理器",
                enabled = true,
                onClick = {
                    if (accessSnapshot.access != MoreAccess.CHECKING) {
                        noManagerNotice = false
                        gateDialogFeature = "置换构建"
                    }
                },
            )
        } else {
            MoreToolEntry(
                id = "scheme_switch",
                title = "方案切换",
                headline = activeSpec.displayName,
                subtitle = "跨方案对照与置换构建",
                glyph = MoreToolGlyph.SCHEME_SWITCH,
                statusBadge = "就绪",
                highlightBadge = true,
                metaLabel = "当前方案",
                metaValue = "${activeSpec.displayName} · ${accessSnapshot.detectionSource.label}",
                secondaryMetaLabel = "可切目标",
                secondaryMetaValue = "5 款 KSU 系管理器",
                enabled = true,
                onClick = { subpage = MoreSubpage.SCHEME_SWITCH },
            )
        }

        listOf(updateEntry, switchEntry)
    }

    val kernelTools = remember(accessSnapshot) {
        val allowed = accessSnapshot.allowed
        listOf(
            MoreToolEntry(
                id = "kpm_manager",
                title = "KPM 内核模块",
                headline = if (allowed) "原生内核引擎" else accessSnapshot.access.headline,
                subtitle = if (allowed) "临时加载、持久自启与静态嵌入统一托管" else accessSnapshot.access.hint,
                glyph = MoreToolGlyph.KPM_MANAGER,
                statusBadge = if (allowed) "已就绪" else null,
                highlightBadge = allowed,
                metaLabel = "加载方式",
                metaValue = "临时 / 持久 / 嵌入",
                secondaryMetaLabel = "安全护盾",
                secondaryMetaValue = "boot 自动 AOSP 重签",
                enabled = true,
                onClick = {
                    if (allowed) {
                        subpage = MoreSubpage.KPM_MANAGER
                    } else if (accessSnapshot.access != MoreAccess.CHECKING) {
                        noManagerNotice = false
                        gateDialogFeature = "KPM 内核模块"
                    }
                },
            ),
        )
    }

    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val enterShiftPx = with(density) { 24.dp.roundToPx() }
    val backShiftPx = with(density) { 18.dp.roundToPx() }
    AnimatedContent(
        modifier = Modifier.fillMaxSize(),
        targetState = subpage,
        transitionSpec = {
            if (reducedMotion) {
                fadeIn(tween(0)) togetherWith fadeOut(tween(0))
            } else if (targetState != MoreSubpage.OVERVIEW) {
                val shift = if (targetState == MoreSubpage.SCHEME_SWITCH) enterShiftPx / 2 else enterShiftPx
                (fadeIn(tween(240, easing = WizardMotion.EnterEasing)) +
                    slideInHorizontally(tween(300, easing = WizardMotion.EnterEasing)) { shift } +
                    scaleIn(tween(300, easing = WizardMotion.EnterEasing), initialScale = 0.986f)) togetherWith
                    (fadeOut(tween(130, easing = WizardMotion.ExitEasing)) +
                        slideOutHorizontally(tween(180, easing = WizardMotion.ExitEasing)) { -backShiftPx / 2 } +
                        scaleOut(tween(180, easing = WizardMotion.ExitEasing), targetScale = 0.992f))
            } else {
                (fadeIn(tween(220, easing = WizardMotion.EnterEasing)) +
                    slideInHorizontally(tween(280, easing = WizardMotion.EnterEasing)) { -backShiftPx } +
                    scaleIn(tween(280, easing = WizardMotion.EnterEasing), initialScale = 0.992f)) togetherWith
                    (fadeOut(tween(125, easing = WizardMotion.ExitEasing)) +
                        slideOutHorizontally(tween(170, easing = WizardMotion.ExitEasing)) { enterShiftPx / 2 } +
                        scaleOut(tween(170, easing = WizardMotion.ExitEasing), targetScale = 0.988f))
            }
        },
        label = "more-subpage-switch",
    ) { active ->
        val noOuterScroll = active == MoreSubpage.SCHEME_SWITCH || active == MoreSubpage.SCHEME_UPDATE
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 1050.dp).fillMaxSize()
                    .then(if (noOuterScroll) Modifier else Modifier.verticalScroll(rememberScrollState()))
                    .padding(
                        horizontal = if (wide) 38.dp else 20.dp,
                        vertical = if (active == MoreSubpage.SCHEME_UPDATE) {
                            if (wide) 20.dp else 14.dp
                        } else {
                            if (wide) 24.dp else 18.dp
                        },
                    )
            ) {
                when (active) {
                    MoreSubpage.OVERVIEW -> {
                        MoreOverviewContent(
                            tools = resolvedTools,
                            kernelTools = if (tools == null) kernelTools else emptyList(),
                            everSelected = everSelected,
                        )
                    }
                    MoreSubpage.SCHEME_UPDATE -> accessSnapshot.installedInspection?.let { inspection ->
                        SchemeUpdateSubpage(
                            activeInspection = inspection,
                            identityVerified = accessSnapshot.allowed,
                            onBack = { subpage = MoreSubpage.OVERVIEW },
                        )
                    }
                    MoreSubpage.SCHEME_SWITCH -> if (accessSnapshot.allowed) SchemeSwitchSubpage(
                        access = accessSnapshot,
                        envRevision = inspectionRevision,
                        device = device,
                        selectedTargetKind = switchTargetKind,
                        onSelectedTargetKindChange = { switchTargetKind = it },
                        onBack = { subpage = MoreSubpage.OVERVIEW },
                    )
                    MoreSubpage.KPM_MANAGER -> if (accessSnapshot.allowed) KpmManagerSubpage(
                        onBack = { subpage = MoreSubpage.OVERVIEW },
                    )
                }
                if (!noOuterScroll) Spacer(Modifier.height(28.dp))
            }
        }
    }

    gateDialogFeature?.let { featureTitle ->
        MoreAccessGateDialog(
            access = accessSnapshot.access,
            featureTitle = featureTitle,
            noManagerFoundNotice = noManagerNotice,
            onDismiss = {
                gateDialogFeature = null
                noManagerNotice = false
            },
            onGoHome = {
                gateDialogFeature = null
                noManagerNotice = false
                goHome()
            },
            onOpenManagers = ::handleOpenManagers,
            onRecheck = {
                noManagerNotice = false
                gateDialogFeature = null
                inspectionRevision++
            },
            onManualOverride = if (accessSnapshot.access == MoreAccess.UNSUPPORTED) {
                {
                    gateDialogFeature = null
                    noManagerNotice = false
                    manualOverrideDialogOpen = true
                }
            } else null,
        )
    }

    if (manualOverrideDialogOpen) {
        LaunchCorrectionDialog(
            snapshot = accessSnapshot,
            onDismiss = { manualOverrideDialogOpen = false },
        )
    }

    pickerManagers?.let { managers ->
        ManagerPickerSecondaryDialog(
            managers = managers,
            onSelect = { selected ->
                pickerManagers = null
                RootManagerLauncherCatalog.launch(context, selected)
            },
            onDismiss = { pickerManagers = null },
        )
    }
}

@Composable
private fun MoreOverviewContent(
    tools: List<MoreToolEntry>,
    kernelTools: List<MoreToolEntry> = emptyList(),
    everSelected: Boolean,
) {
    Column(Modifier.fillMaxWidth()) {
        // 去掉多余副标题，下方「Root 方案」与双卡整体上移补位，布局更加利落紧凑
        Text(
            text = "更多",
            modifier = Modifier
                .semantics { heading() }
                .moreReveal(index = 0, revealed = everSelected, travelDp = 12.dp),
            color = P.ink,
            fontSize = 30.sp,
            lineHeight = 38.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-1).sp,
        )

        Spacer(Modifier.height(16.dp))

        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp)
                    .moreReveal(index = 1, revealed = everSelected, travelDp = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "「Root 方案」",
                    color = P.ink,
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.2).sp,
                )
                Text(
                    text = "ROOT SCHEMES",
                    color = P.sub.copy(alpha = 0.65f),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 1.1.sp,
                )
            }

            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val twoColumn = maxWidth >= 680.dp
                if (twoColumn) {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        tools.chunked(2).forEachIndexed { rowIdx, pair ->
                            // 使用 IntrinsicSize.Min + fillMaxHeight() 严格确保左右两张卡片长宽完全一致
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .height(IntrinsicSize.Min)
                                    .moreReveal(index = 2 + rowIdx, revealed = everSelected, travelDp = 14.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                pair.forEach { entry ->
                                    MoreToolTileCard(
                                        entry = entry,
                                        modifier = Modifier.weight(1f).fillMaxHeight(),
                                    )
                                }
                                if (pair.size == 1) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        tools.forEachIndexed { idx, entry ->
                            MoreToolTileCard(
                                entry = entry,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .moreReveal(index = 2 + idx.coerceAtMost(3), revealed = everSelected, travelDp = 12.dp),
                            )
                        }
                    }
                }
            }
        }

        if (kernelTools.isNotEmpty()) {
            Spacer(Modifier.height(18.dp))
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp)
                        .moreReveal(index = 3, revealed = everSelected, travelDp = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "「内核扩展」",
                        color = P.ink,
                        fontSize = 16.sp,
                        lineHeight = 22.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.2).sp,
                    )
                    Text(
                        text = "KERNEL EXTENSIONS",
                        color = P.sub.copy(alpha = 0.65f),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 1.1.sp,
                    )
                }

                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val twoColumn = maxWidth >= 680.dp
                    if (twoColumn) {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            kernelTools.chunked(2).forEachIndexed { rowIdx, pair ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(IntrinsicSize.Min)
                                        .moreReveal(index = 4 + rowIdx, revealed = everSelected, travelDp = 14.dp),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    pair.forEach { entry ->
                                        MoreToolTileCard(
                                            entry = entry,
                                            modifier = Modifier.weight(1f).fillMaxHeight(),
                                        )
                                    }
                                    if (pair.size == 1) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            kernelTools.forEachIndexed { idx, entry ->
                                MoreToolTileCard(
                                    entry = entry,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .moreReveal(index = 4 + idx.coerceAtMost(3), revealed = everSelected, travelDp = 12.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 全新「方案更新」子页面（严格锁定当前运行方案，去右上角方案切换）：
 * - 上方：暗黑流动波浪大卡片（放大 `Update`、纯白实字英文状态且与波浪留清净空隙、右下倾斜真实官方图标）；
 * - 下方：双卡并排（左略长「更新日志」白卡带阴影 + 内嵌微色差可滚动 GitHub Release 正文；右略短「版本与操作」无阴影内嵌凹卡）；
 * - 点击「更新构建」弹出续态构建确认窗，确认后触发同款全屏双层光环涟漪转场进入轻盈四步续态流水线。
 */
@Composable
private fun SchemeUpdateSubpage(
    activeInspection: ManagerInspection,
    identityVerified: Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val requestContinuityBuild = LocalRequestContinuityBuild.current

    var revision by remember { mutableIntStateOf(0) }
    var activeCachedBundle by remember(activeInspection) { mutableStateOf<VerifiedManagerBundle?>(null) }
    var deviceKmi by remember { mutableStateOf<String?>(null) }
    var showReleaseLinkDialog by remember { mutableStateOf(false) }
    var showDetailDialog by remember { mutableStateOf(false) }
    var showHistoryDialog by remember { mutableStateOf(false) }
    var fullChangelogSnapshot by remember { mutableStateOf<Triple<String, String, List<String>>?>(null) }
    var updateBtnCenter by remember { mutableStateOf(Offset.Zero) }

    val selectedSpec = activeInspection.spec
    val activeKind = selectedSpec.kind
    val activeState by ManagerUpdateRepository.observe(activeKind).collectAsState()
    val cloudSupported = selectedSpec.updateSpec != null && selectedSpec.updateSpec.enabled

    fun triggerRefresh(force: Boolean) {
        if (!cloudSupported) return
        scope.launch {
            ManagerUpdateRepository.checkLatest(context.applicationContext, activeKind, force = force)
            revision++
        }
    }

    LaunchedEffect(Unit) {
        deviceKmi = withContext(Dispatchers.IO) { detectDeviceKmiQuick() }
        revision++
    }

    LaunchedEffect(activeKind, cloudSupported) {
        if (!cloudSupported) return@LaunchedEffect
        val cur = ManagerUpdateRepository.observe(activeKind).value
        val needBodyFetch = cur.latestRelease == null || cur.latestRelease.body.isNullOrBlank()
        if (!cur.checking) {
            ManagerUpdateRepository.checkLatest(
                context = context.applicationContext,
                kind = activeKind,
                force = needBodyFetch,
            )
            revision++
        }
    }

    LaunchedEffect(revision, activeInspection, activeState.latestRelease?.apkAsset, activeState.latestRelease?.versionCode) {
        activeCachedBundle = withContext(Dispatchers.IO) {
            val code = activeState.latestRelease?.versionCode ?: activeInspection.installedVersionCode
            if (cloudSupported) ManagerUpdateRepository.findVerifiedBundle(context, activeKind, expectedVersionCode = code)
            else null
        }
    }

    DisposableEffect(owner, activeKind, cloudSupported) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch {
                    if (cloudSupported) {
                        ManagerUpdateRepository.checkLatest(context.applicationContext, activeKind, force = false)
                    }
                    revision++
                }
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    val release = activeState.latestRelease
    val isVerdictBlocked = activeState.verdict == UpgradeVerdict.UNVERIFIED_ASSET ||
        activeState.verdict == UpgradeVerdict.VERSION_CONFLICT
    val hasUpdate = cloudSupported && release != null && !isVerdictBlocked &&
        activeState.verdict == UpgradeVerdict.UPDATE_AVAILABLE
    val isAhead = cloudSupported && activeState.verdict == UpgradeVerdict.DOWNGRADE_BLOCKED
    val isUpToDate = cloudSupported && !hasUpdate && !isAhead && !isVerdictBlocked &&
        activeState.verdict == UpgradeVerdict.UP_TO_DATE && release != null
    val isFailed = cloudSupported && activeState.checkFailed && release == null
    val cachedBundleNow = activeCachedBundle
    val cachedMatchesLatest = cachedBundleNow != null && release != null && cachedBundleNow.release.versionCode == release.versionCode
    var verifyRevision by remember { mutableIntStateOf(0) }
    val cachedApk = cachedBundleNow?.takeIf { cachedMatchesLatest }?.apkFile
    // 目标、摘要或安装态变化时立即清空旧结果，避免上一版本的对号短暂出现在新版本旁。
    val verificationState = remember(activeKind, activeState, activeInspection, cachedApk, revision, verifyRevision) {
        mutableStateOf(ApkVerification(
            Sha256VerifyStatus.PENDING,
            if (activeState.checking) "正在获取发布信息…" else "正在核验 SHA-256…",
            if (cloudSupported) release?.apkAsset?.sha256Hex else selectedSpec.builtinApkSha256,
        ))
    }
    LaunchedEffect(verificationState) {
        verificationState.value = verifyManagerApk(
            context.applicationContext, selectedSpec, activeState, activeInspection, isUpToDate, cachedApk,
        )
    }
    val verification = verificationState.value
    val verifiedCache = cachedMatchesLatest && verification.source == ApkSource.CACHE &&
        verification.status == Sha256VerifyStatus.VERIFIED
    val lkmReady = verifiedCache && (
        selectedSpec.updateSpec?.lkmAssetPattern == null ||
            (cachedBundleNow?.lkmFile != null && (selectedSpec.updateSpec.ksuinitAssetName == null || cachedBundleNow.ksuinitFile != null))
        )

    val heroCopy = when {
        !cloudSupported -> SchemeHeroCopy("Coming soon", "云端更新通道暂未开放")
        activeState.checking -> SchemeHeroCopy("Checking for updates", "正在获取版本信息...")
        isVerdictBlocked -> SchemeHeroCopy("Verification blocked", "远端版本或摘要校验未通过")
        isFailed -> SchemeHeroCopy("Unable to check", "暂时无法获取更新")
        hasUpdate -> SchemeHeroCopy("Update available", "已有新版本可用")
        isAhead -> SchemeHeroCopy("Ahead of release", "当前已装版本高于云端发布版")
        isUpToDate -> SchemeHeroCopy("Up to date", "当前已是最新版本")
        else -> SchemeHeroCopy("Checking for updates", "正在获取版本信息...")
    }

    val fromVersionShort = activeInspection.versionLabel
    val toVersionShort = remember(release, selectedSpec) {
        when {
            release != null -> "v${release.versionName} (${release.versionCode})"
            selectedSpec.builtinVersionName != null -> "v${selectedSpec.builtinVersionName} (${selectedSpec.builtinVersionCode})"
            else -> "待联网获取"
        }
    }

    val parsedChangelog = remember(release?.body, cloudSupported, activeState.checking, isFailed) {
        formatReleaseChangelog(
            rawBody = release?.body,
            cloudSupported = cloudSupported,
            checking = activeState.checking,
            failed = isFailed,
        )
    }

    Column(Modifier.fillMaxSize()) {
        // 顶部极简返回 + 「方案更新」大标题 + 右侧「历史版本」时间轴入口
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MoreBackButton(onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onBack()
                })
                Text(
                    text = "方案更新",
                    modifier = Modifier.semantics { heading() },
                    color = P.ink,
                    fontSize = 27.sp,
                    lineHeight = 33.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.8).sp,
                )
            }
            if (cloudSupported) {
                SchemeHistoryActionPill(
                    enabled = true,
                    onClick = { showHistoryDialog = true },
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        // 上方核心黑色大卡片（放大 Update、实字放大英文状态且不与波浪相交、真实官方桌面图标）
        SchemeUpdateHeroBanner(
            kind = activeKind,
            title = selectedSpec.displayName,
            copy = heroCopy,
            accelerated = activeState.checking,
        )

        Spacer(Modifier.height(14.dp))

        // 下方双卡片区域：左略长「更新日志」（阴影白卡 + 内嵌可滚正文 + 底部紧凑查看完整日志），右略短「方案版本与操作」
        val canUpdateNow = identityVerified && canOfferManagerUpdate(activeState, activeInspection, verification)
        val primaryBtnLabel = when {
            !identityVerified -> "仅供对照"
            !cloudSupported -> "暂未开放"
            isVerdictBlocked -> "校验异常"
            canUpdateNow -> "更新构建"
            isUpToDate -> "已是最新"
            isAhead -> "已是较新"
            else -> "更新构建"
        }
        val fullRawLines = remember(release?.body, parsedChangelog) {
            val raw = release?.body?.trim().orEmpty()
            if (raw.isNotEmpty()) {
                raw.replace("\r\n", "\n").lineSequence().map { it.trimEnd() }.toList()
            } else {
                parsedChangelog
            }
        }
        val canOpenFullLog = !activeState.checking && fullRawLines.isNotEmpty()
        val versionBadgeText = if (release != null) "v${release.versionName} (${release.versionCode})" else "v${selectedSpec.builtinVersionName}"
        val onOpenFullChangelog = {
            fullChangelogSnapshot = Triple(
                "${selectedSpec.displayName} 完整更新日志",
                versionBadgeText,
                fullRawLines,
            )
        }
        val onLaunchContinuity = {
            if (release != null && canUpdateNow) {
                requestContinuityBuild(
                    ContinuityLaunchRequest(
                        spec = selectedSpec,
                        fromVersion = fromVersionShort,
                        toVersion = toVersionShort,
                        targetVersionCode = release.versionCode,
                        originInRoot = updateBtnCenter,
                    )
                )
            }
        }

        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(bottom = 18.dp),
        ) {
            val twoCards = maxWidth >= 600.dp
            val cappedCardH = maxHeight.coerceAtMost(316.dp).coerceAtLeast(248.dp)
            if (twoCards) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(cappedCardH),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    ChangelogShadowCard(
                        versionBadge = versionBadgeText,
                        lines = parsedChangelog,
                        showFullLogAction = canOpenFullLog,
                        onOpenFullLog = onOpenFullChangelog,
                        onOpenReleasePage = { showReleaseLinkDialog = true },
                        modifier = Modifier.weight(1.20f).fillMaxHeight(),
                    )
                    VersionInsetActionCard(
                        spec = selectedSpec,
                        inspection = activeInspection,
                        activeRootPresent = identityVerified,
                        release = release,
                        hasUpdate = canUpdateNow,
                        stretch = twoCards,
                        verification = verification,
                        checking = activeState.checking,
                        cloudSupported = cloudSupported,
                        cachedMatchesLatest = verifiedCache,
                        lkmReady = lkmReady,
                        deviceKmi = deviceKmi,
                        primaryLabel = primaryBtnLabel,
                        primaryEnabled = canUpdateNow,
                        onPrimaryPositioned = { updateBtnCenter = it },
                        onRefresh = { triggerRefresh(force = true) },
                        onLaunchUpdateBuild = onLaunchContinuity,
                        onOpenDetail = { showDetailDialog = true },
                        modifier = Modifier.weight(0.92f).fillMaxHeight(),
                    )
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    ChangelogShadowCard(
                        versionBadge = versionBadgeText,
                        lines = parsedChangelog,
                        showFullLogAction = canOpenFullLog,
                        onOpenFullLog = onOpenFullChangelog,
                        onOpenReleasePage = { showReleaseLinkDialog = true },
                        modifier = Modifier.fillMaxWidth().height(256.dp),
                    )
                    VersionInsetActionCard(
                        spec = selectedSpec,
                        inspection = activeInspection,
                        activeRootPresent = identityVerified,
                        release = release,
                        hasUpdate = canUpdateNow,
                        stretch = twoCards,
                        verification = verification,
                        checking = activeState.checking,
                        cloudSupported = cloudSupported,
                        cachedMatchesLatest = verifiedCache,
                        lkmReady = lkmReady,
                        deviceKmi = deviceKmi,
                        primaryLabel = primaryBtnLabel,
                        primaryEnabled = canUpdateNow,
                        onPrimaryPositioned = { updateBtnCenter = it },
                        onRefresh = { triggerRefresh(force = true) },
                        onLaunchUpdateBuild = onLaunchContinuity,
                        onOpenDetail = { showDetailDialog = true },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }

    if (showHistoryDialog) {
        SchemeReleaseHistoryDialog(
            spec = selectedSpec,
            installedVersionCode = activeInspection.installedVersionCode,
            installedVersionName = activeInspection.installedVersionName,
            latestTagName = release?.tagName,
            onDismiss = { showHistoryDialog = false },
        )
    }

    fullChangelogSnapshot?.let { (dlgTitle, dlgVersion, dlgLines) ->
        FullChangelogDialog(
            title = dlgTitle,
            versionLabel = dlgVersion,
            lines = dlgLines,
            onDismiss = { fullChangelogSnapshot = null },
        )
    }

    if (showReleaseLinkDialog) {
        val releasePageUrl = release?.htmlUrl?.takeIf { it.isNotBlank() }
            ?: selectedSpec.updateSpec?.repository?.let { "https://github.com/$it/releases" }
            ?: "https://github.com/tiann/KernelSU/releases"
        OpenReleaseExternalDialog(
            schemeName = selectedSpec.displayName,
            versionLabel = if (release != null) "${release.tagName} (${release.versionCode})" else "官方发布页",
            url = releasePageUrl,
            onDismiss = { showReleaseLinkDialog = false },
            onConfirmOpen = {
                showReleaseLinkDialog = false
                runCatching {
                    context.startActivity(
                        android.content.Intent(
                            android.content.Intent.ACTION_VIEW,
                            android.net.Uri.parse(releasePageUrl),
                        )
                    )
                }
            },
        )
    }

    if (showDetailDialog) {
        SchemeVersionDetailDialog(
            spec = selectedSpec,
            inspection = activeInspection,
            updateState = activeState,
            cachedBundle = activeCachedBundle?.takeIf { verifiedCache },
            verification = verification,
            onRecheck = { verifyRevision++ },
            deviceKmi = deviceKmi,
            onDismiss = { showDetailDialog = false },
        )
    }
}

private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

/**
 * 左侧略长「更新日志」白卡（压缩上下留白、放大内嵌微色差可滚正文；右上角外链矢量图标弹窗跳 Release 页，去底部重复入口）。
 */
@Composable
private fun ChangelogShadowCard(
    versionBadge: String,
    lines: List<String>,
    showFullLogAction: Boolean,
    onOpenFullLog: () -> Unit,
    onOpenReleasePage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDark = P.bg.red < 0.5f
    val haptic = LocalHapticFeedback.current
    val shape = RoundedCornerShape(24.dp)
    val insetBg = if (isDark) Color(0xFF1F2120) else Color(0xFFF6F6F4)
    val insetBorder = if (isDark) Color.White.copy(alpha = 0.06f) else Color(0xFFE7E7E3)

    val extSource = remember { MutableInteractionSource() }
    val extPressed by extSource.collectIsPressedAsState()
    val extScale by animateFloatAsState(
        targetValue = if (extPressed) 0.92f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "release-ext-scale",
    )
    val extBg by animateColorAsState(
        targetValue = if (extPressed) P.ink else P.soft,
        animationSpec = tween(180),
        label = "release-ext-bg",
    )
    val extFg by animateColorAsState(
        targetValue = if (extPressed) P.inverse else P.ink,
        animationSpec = tween(180),
        label = "release-ext-fg",
    )

    Column(
        modifier = modifier
            .shadow(
                elevation = if (isDark) 4.dp else 7.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = if (isDark) 0.28f else 0.07f),
                spotColor = Color.Black.copy(alpha = if (isDark) 0.34f else 0.11f),
            )
            .clip(shape)
            .background(P.card)
            .border(1.dp, P.line.copy(alpha = if (isDark) 0.9f else 0.7f), shape)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "更新日志",
                    color = P.ink,
                    fontSize = 17.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Bold,
                )
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(P.soft)
                        .border(1.dp, P.line, CircleShape)
                        .padding(horizontal = 9.dp, vertical = 3.dp),
                ) {
                    LocalSwap(versionBadge, alignment = Alignment.Center) { badge ->
                        Text(
                            text = badge,
                            color = P.sub,
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                }
            }
            // 清晰可辨的「外链跳转」圆角图标按钮（点击弹出确认窗前往 Release 详情页）
            Box(
                Modifier
                    .size(36.dp)
                    .graphicsLayer { scaleX = extScale; scaleY = extScale }
                    .clip(CircleShape)
                    .background(extBg)
                    .border(1.dp, P.line, CircleShape)
                    .clickable(
                        interactionSource = extSource,
                        indication = null,
                        role = Role.Button,
                    ) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenReleasePage()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.size(16.dp)) {
                    val w = size.width
                    val h = size.height
                    val strokeW = 1.85.dp.toPx()
                    val stroke = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    // 左下外框（留出右上角缺口供外链箭头穿出）
                    val boxPath = Path().apply {
                        moveTo(w * 0.46f, h * 0.16f)
                        lineTo(w * 0.20f, h * 0.16f)
                        lineTo(w * 0.20f, h * 0.84f)
                        lineTo(w * 0.84f, h * 0.84f)
                        lineTo(w * 0.84f, h * 0.54f)
                    }
                    drawPath(boxPath, extFg.copy(alpha = 0.78f), style = stroke)
                    // 清晰粗壮的右上外链箭头
                    drawLine(
                        color = extFg,
                        start = Offset(w * 0.48f, h * 0.52f),
                        end = Offset(w * 0.84f, h * 0.16f),
                        strokeWidth = strokeW,
                        cap = StrokeCap.Round,
                    )
                    val head = Path().apply {
                        moveTo(w * 0.58f, h * 0.16f)
                        lineTo(w * 0.84f, h * 0.16f)
                        lineTo(w * 0.84f, h * 0.42f)
                    }
                    drawPath(head, extFg, style = stroke)
                }
            }
        }

        // 内嵌微色差可滚动正文区域（自适应卡片剩余高度，零外层溢出，下方附紧凑「查看完整日志」入口）
        val insetShape = RoundedCornerShape(16.dp)
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(insetShape)
                .background(insetBg)
                .border(1.dp, insetBorder, insetShape)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            LocalSwap(lines, modifier = Modifier.fillMaxWidth()) { shownLines ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    shownLines.forEach { line ->
                        val isBullet = line.startsWith("• ")
                        Text(
                            text = line,
                            color = if (isBullet) P.ink.copy(alpha = 0.88f) else P.sub,
                            fontSize = 12.5.sp,
                            lineHeight = 19.sp,
                            fontWeight = if (isBullet) FontWeight.Normal else FontWeight.Medium,
                        )
                    }
                }
            }
        }

        if (showFullLogAction) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier
                        .clip(CircleShape)
                        .background(P.soft)
                        .border(1.dp, P.line, CircleShape)
                        .clickable(role = Role.Button) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onOpenFullLog()
                        }
                        .padding(horizontal = 11.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "查看完整日志",
                        color = P.ink,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    AssetIcon(
                        id = if (isDark) R.drawable.ic_forward_dark else R.drawable.ic_forward_light,
                        description = null,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun OpenReleaseExternalDialog(
    schemeName: String,
    versionLabel: String,
    url: String,
    onDismiss: () -> Unit,
    onConfirmOpen: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false,
        ),
    ) {
        val shape = RoundedCornerShape(28.dp)
        Column(
            Modifier
                .padding(horizontal = 24.dp, vertical = 20.dp)
                .widthIn(max = 436.dp)
                .fillMaxWidth()
                .dialogEnter()
                .clip(shape)
                .background(P.card)
                .border(1.dp, P.line, shape)
                .padding(24.dp),
        ) {
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(P.soft)
                    .border(1.dp, P.line, CircleShape)
                    .padding(horizontal = 10.dp, vertical = 3.dp),
            ) {
                Text(
                    text = "前往外部页面",
                    color = P.sub,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = "打开 $schemeName Release 详情页？",
                modifier = Modifier.semantics { heading() },
                color = P.ink,
                fontSize = 19.sp,
                lineHeight = 25.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "即将调用系统浏览器前往官方 GitHub Release 页面查看 $versionLabel 的完整发布说明与资源列表。",
                color = P.sub,
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.height(12.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(P.soft)
                    .border(1.dp, P.line, RoundedCornerShape(14.dp))
                    .padding(horizontal = 13.dp, vertical = 10.dp),
            ) {
                Text(
                    text = url,
                    color = P.ink,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(18.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ContinuityDialogButton(
                    label = "取消",
                    primary = false,
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
                ContinuityDialogButton(
                    label = "前往查看",
                    primary = true,
                    onClick = onConfirmOpen,
                    modifier = Modifier.weight(1.15f),
                )
            }
        }
    }
}

/**
 * 右侧略短「方案版本与操作」内嵌式卡片（无阴影、微凹内嵌质感，补齐「发布日期」三行均衡信息 + 全文案过渡动画）。
 */
@Composable
private fun VersionInsetActionCard(
    spec: ManagerSpec,
    inspection: ManagerInspection?,
    activeRootPresent: Boolean,
    release: ManagerRelease?,
    hasUpdate: Boolean,
    stretch: Boolean,
    verification: ApkVerification,
    checking: Boolean,
    cloudSupported: Boolean,
    cachedMatchesLatest: Boolean,
    lkmReady: Boolean,
    deviceKmi: String?,
    primaryLabel: String,
    primaryEnabled: Boolean,
    onPrimaryPositioned: (Offset) -> Unit,
    onRefresh: () -> Unit,
    onLaunchUpdateBuild: () -> Unit,
    onOpenDetail: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDark = P.bg.red < 0.5f
    val shape = RoundedCornerShape(24.dp)
    val insetBg = if (isDark) Color(0xFF141615) else Color(0xFFECECE9)
    val insetBorder = if (isDark) Color.White.copy(alpha = 0.08f) else Color(0xFFDFDFDA)

    val headlineVersion = when {
        release != null && hasUpdate -> {
            val cur = inspection?.installedVersionName?.trim()?.let {
                if (it.startsWith("v", ignoreCase = true)) it else if (it.isNotEmpty()) "v$it" else "未安装"
            } ?: "未安装"
            "$cur → v${release.versionName}"
        }
        release != null -> "v${release.versionName} (${release.versionCode})"
        else -> "v${spec.builtinVersionName} (${spec.builtinVersionCode})"
    }

    val publishedShort = remember(release?.publishedAt, release?.apkAsset?.sizeBytes, cloudSupported) {
        val dateStr = release?.publishedAt?.takeIf { it.length >= 10 }?.substring(0, 10)
        val sizeStr = release?.apkAsset?.sizeBytes?.takeIf { it > 0L }?.let {
            String.format(java.util.Locale.US, "%.1f MB", it / (1024f * 1024f))
        }
        when {
            !cloudSupported -> "内置基线版"
            dateStr != null && sizeStr != null -> "$dateStr · $sizeStr"
            dateStr != null -> dateStr
            sizeStr != null -> sizeStr
            else -> "官方正式发布"
        }
    }

    Column(
        modifier = modifier
            .clip(shape)
            .background(insetBg)
            .border(1.dp, insetBorder, shape)
            .padding(horizontal = 18.dp, vertical = 15.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "${spec.displayName} 版本",
                    color = P.ink,
                    fontSize = 17.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "详情 →",
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button, onClick = onOpenDetail)
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    color = P.sub,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                LocalSwap(headlineVersion, modifier = Modifier.fillMaxWidth()) { ver ->
                    Text(
                        text = ver,
                        color = P.ink,
                        fontSize = 20.sp,
                        lineHeight = 25.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.4).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
                VerificationRow(verification, onOpenDetail)
            }

            HorizontalDivider(color = P.line)

            Column(
                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(if (stretch) 10.dp else 8.dp),
            ) {
                SchemeMetaRow(
                    prominent = true,
                    label = "当前环境",
                    value = when {
                        inspection == null -> "读取中…"
                        !SchemeSwitchRepository.isManagerPresent(inspection) -> inspection.installedDisplay
                        else -> (inspection.installedVersionName ?: "已安装") +
                            if (activeRootPresent) " · 已激活" else " · 待核实"
                    },
                )
                SchemeMetaRow(
                    prominent = true,
                    label = "同源组件",
                    value = when {
                        !cloudSupported -> "内置配套"
                        lkmReady -> "${deviceKmi ?: "KMI"} 已验真就绪"
                        cachedMatchesLatest -> "APK 已验真缓存"
                        deviceKmi != null -> "待同步 ($deviceKmi)"
                        else -> "构建时自动同步"
                    },
                )
                SchemeMetaRow(
                    prominent = true,
                    label = "发布信息",
                    value = publishedShort,
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            MoreCompactPillButton(
                label = if (checking) "获取中…" else "重新获取",
                primary = false,
                busy = checking,
                enabled = cloudSupported && !checking,
                modifier = Modifier.weight(1f),
                onClick = onRefresh,
            )
            MoreCompactPillButton(
                label = primaryLabel,
                primary = true,
                busy = false,
                enabled = primaryEnabled,
                modifier = Modifier
                    .weight(1f)
                    .onGloballyPositioned { coords ->
                        onPrimaryPositioned(coords.boundsInRoot().center)
                    },
                onClick = onLaunchUpdateBuild,
            )
        }
    }
}

/**
 * 方案更新页核心黑色大卡片：
 * - 多层次艺术感丝带潮汐波浪（4 层多谐波丝绸光带 + 渐变微光填充 + 流动高光主弦，检查更新时加速跃动）；
 * - 英文状态、标题与中文副文均使用 LocalSwap 平滑过渡。
 */
@Composable
private fun SchemeUpdateHeroBanner(
    kind: ManagerKind,
    title: String,
    copy: SchemeHeroCopy,
    accelerated: Boolean,
) {

    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    var wavePhase by remember { mutableFloatStateOf(0f) }
    val targetSpeed by animateFloatAsState(
        targetValue = if (accelerated) 3.4f else 0.58f,
        animationSpec = tween(420),
        label = "wave-speed",
    )
    val energy by animateFloatAsState(
        targetValue = if (accelerated) 1.38f else 1f,
        animationSpec = tween(480),
        label = "wave-energy",
    )

    LaunchedEffect(reducedMotion) {
        if (reducedMotion) return@LaunchedEffect
        var lastNs = 0L
        while (isActive) {
            withFrameNanos { frameNs ->
                if (lastNs != 0L) {
                    val dt = ((frameNs - lastNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    wavePhase = (wavePhase + dt * targetSpeed) % (2f * PI.toFloat() * 8f)
                }
                lastNs = frameNs
            }
        }
    }

    val shape = RoundedCornerShape(26.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .height(190.dp)
            .shadow(
                elevation = 8.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.22f),
                spotColor = Color.Black.copy(alpha = 0.28f),
            )
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(0xFF151618), Color(0xFF1E2024), Color(0xFF16171A)),
                )
            )
            .border(1.dp, Color.White.copy(alpha = 0.08f), shape),
    ) {
        // 艺术感多谐波丝带潮汐流波（优雅约束于上方 16%–42% 区间，与下方英文状态和右下倾斜图标留清净空隙）
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val steps = 96

            fun buildHarmonicWave(
                baseY: Float,
                amp1: Float,
                amp2: Float,
                freq1: Float,
                freq2: Float,
                phaseMul: Float,
                phaseShift: Float,
            ): Pair<Path, List<Offset>> {
                val p = Path()
                val pts = ArrayList<Offset>(steps + 1)
                for (i in 0..steps) {
                    val frac = i / steps.toFloat()
                    val x = frac * w
                    // 两端轻柔收束包络，中段舒展流动，像丝绸声波而非呆板正弦
                    val envelope = 0.55f + 0.45f * sin(frac * PI.toFloat())
                    val a1 = frac * freq1 * PI.toFloat() - wavePhase * phaseMul + phaseShift
                    val a2 = frac * freq2 * PI.toFloat() - wavePhase * (phaseMul * 1.45f) + phaseShift * 1.7f
                    val y = baseY + (sin(a1) * amp1 + sin(a2) * amp2) * envelope * energy
                    pts.add(Offset(x, y))
                    if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
                }
                return p to pts
            }

            val (waveBack, ptsBack) = buildHarmonicWave(h * 0.34f, h * 0.036f, h * 0.015f, 1.6f, 3.1f, 0.52f, 2.3f)
            val (waveMid, ptsMid) = buildHarmonicWave(h * 0.30f, h * 0.044f, h * 0.018f, 2.0f, 3.8f, 0.78f, 1.1f)
            val (waveLead, ptsLead) = buildHarmonicWave(h * 0.27f, h * 0.050f, h * 0.020f, 2.3f, 4.4f, 1.05f, 0.0f)
            val (waveSilk, _) = buildHarmonicWave(h * 0.24f, h * 0.030f, h * 0.014f, 2.8f, 5.2f, 1.32f, 3.6f)

            // 1. 两条主波之间极淡的丝绸半透明渐变光带（营造立体漂浮艺术感）
            val ribbon = Path().apply {
                ptsLead.forEachIndexed { idx, pt ->
                    if (idx == 0) moveTo(pt.x, pt.y) else lineTo(pt.x, pt.y)
                }
                for (idx in ptsBack.lastIndex downTo 0) {
                    val pt = ptsBack[idx]
                    lineTo(pt.x, pt.y)
                }
                close()
            }
            drawPath(
                path = ribbon,
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.01f),
                        Color.White.copy(alpha = 0.085f),
                        Color.White.copy(alpha = 0.045f),
                        Color.White.copy(alpha = 0.095f),
                        Color.White.copy(alpha = 0.015f),
                    )
                ),
            )

            // 2. 中层轻雾带
            val mist = Path().apply {
                ptsMid.forEachIndexed { idx, pt ->
                    if (idx == 0) moveTo(pt.x, pt.y) else lineTo(pt.x, pt.y)
                }
                for (idx in ptsBack.lastIndex downTo 0) {
                    val pt = ptsBack[idx]
                    lineTo(pt.x, pt.y + 4.dp.toPx())
                }
                close()
            }
            drawPath(
                path = mist,
                brush = Brush.verticalGradient(
                    colors = listOf(Color.White.copy(alpha = 0.055f), Color.Transparent),
                    startY = h * 0.16f,
                    endY = h * 0.44f,
                ),
            )

            // 3. 四层渐进亮度细弦（远景雾弦 → 中景过渡弦 → 细密丝弦 → 流动高光主弦）
            drawPath(waveBack, color = Color.White.copy(alpha = 0.10f), style = Stroke(width = 0.9.dp.toPx(), cap = StrokeCap.Round))
            drawPath(waveSilk, color = Color.White.copy(alpha = 0.15f), style = Stroke(width = 1.0.dp.toPx(), cap = StrokeCap.Round))
            drawPath(
                path = waveMid,
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.08f),
                        Color.White.copy(alpha = 0.28f),
                        Color.White.copy(alpha = 0.14f),
                        Color.White.copy(alpha = 0.26f),
                        Color.White.copy(alpha = 0.06f),
                    )
                ),
                style = Stroke(width = 1.25.dp.toPx(), cap = StrokeCap.Round),
            )
            // 主流光弦：跟随相位滑动的高亮段
            val glintPos = ((wavePhase * 0.16f) % 1f).coerceIn(0f, 1f)
            val s0 = (glintPos - 0.22f).coerceIn(0f, 1f)
            val s1 = glintPos
            val s2 = (glintPos + 0.22f).coerceIn(0f, 1f)
            drawPath(
                path = waveLead,
                brush = Brush.horizontalGradient(
                    colorStops = arrayOf(
                        0.0f to Color.White.copy(alpha = 0.14f),
                        s0 to Color.White.copy(alpha = 0.24f),
                        s1 to Color.White.copy(alpha = 0.68f),
                        s2 to Color.White.copy(alpha = 0.22f),
                        1.0f to Color.White.copy(alpha = 0.16f),
                    )
                ),
                style = Stroke(width = 1.75.dp.toPx(), cap = StrokeCap.Round),
            )
        }

        // 右下方倾斜圆角大方块真实官方图标（精准处于波浪线下方）
        HeroSchemeTiltedTile(
            kind = kind,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .graphicsLayer {
                    translationX = 8.dp.toPx()
                    translationY = 20.dp.toPx()
                    rotationZ = -18f
                },
        )

        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 26.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Update",
                color = Color(0xFFECEDF0),
                fontSize = 20.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.1.sp,
            )

            Column(
                Modifier.padding(end = 136.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                LocalSwap(copy.englishStatus, alignment = Alignment.CenterStart, verticalDrift = 4.dp) { eng ->
                    Text(
                        text = eng,
                        color = Color(0xFFF3F4F6),
                        fontSize = 16.sp,
                        lineHeight = 21.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                LocalSwap(title, alignment = Alignment.CenterStart) { t ->
                    Text(
                        text = t,
                        color = Color.White,
                        fontSize = 33.sp,
                        lineHeight = 39.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.8).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(1.dp))
                LocalSwap(copy.chineseStatus, alignment = Alignment.CenterStart, verticalDrift = 3.dp) { zh ->
                    Text(
                        text = zh,
                        color = Color(0xFFA2A5AC),
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * 方案更新黑色大卡片右下角圆角大方块真实官方图标：
 * - KernelSU：官方双对角方格矢量 + 柔雾灰底；
 * - SukiSU Nova：直接还原自官方 APK 的真实桌面矢量 `ic_sukisu_official_fg` + 柔雾灰底（与桌面应用图标一致，做适度降饱和柔化）；
 * - 其余未来方案：回退暗色磨砂圆角大方块。
 */
@Composable
private fun HeroSchemeTiltedTile(
    kind: ManagerKind,
    modifier: Modifier = Modifier,
) {
    val spec = ManagerCatalog.spec(kind)
    val tileShape = RoundedCornerShape(26.dp)
    val tileSize = 122.dp
    val softFilter = remember {
        val matrix = ColorMatrix().apply { setToSaturation(0.72f) }
        ColorFilter.colorMatrix(matrix)
    }
    Box(
        modifier
            .size(tileSize)
            .shadow(
                elevation = 10.dp,
                shape = tileShape,
                ambientColor = Color.Black.copy(alpha = 0.45f),
                spotColor = Color.Black.copy(alpha = 0.55f),
            )
            .clip(tileShape)
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(0xFFD8D7D4), Color(0xFFB6B5B2)),
                ),
            )
            .border(1.dp, Color.White.copy(alpha = 0.24f), tileShape)
            .padding(if (kind == ManagerKind.KERNELSU) 0.dp else 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        when {
            kind == ManagerKind.KERNELSU -> KernelCheckerboard(Modifier.size(72.dp))
            spec.fallbackIconRes != null -> Image(
                painter = painterResource(spec.fallbackIconRes),
                contentDescription = spec.displayName,
                contentScale = ContentScale.Fit,
                colorFilter = if (kind == ManagerKind.BAKASU || kind == ManagerKind.KERNELSU_NEXT) null else softFilter,
                alpha = 0.94f,
                modifier = Modifier.fillMaxSize(),
            )
            else -> KernelCheckerboard(Modifier.size(72.dp))
        }
    }
}

/** 将 GitHub Release Markdown 正文温和清洗为清晰可读的纯文本行。 */
private fun formatReleaseChangelog(
    rawBody: String?,
    cloudSupported: Boolean,
    checking: Boolean,
    failed: Boolean,
): List<String> {
    if (!cloudSupported) {
        return listOf("当前方案云端更新通道暂未开放，发布说明将在接入后自动同步。")
    }
    val body = rawBody?.trim().orEmpty()
    if (body.isEmpty()) {
        return when {
            checking -> listOf("正在从官方发布源拉取更新日志…")
            failed -> listOf("暂时无法拉取更新日志，请点击右侧「重新获取」重试。")
            else -> listOf("本次官方发布未附带详细文本说明，可稍后点击「重新获取」刷新。")
        }
    }
    val linkPattern = Regex("""\[([^]]+)]\(([^)]+)\)""")
    val boldPattern = Regex("""\*\*([^*]+)\*\*""")
    val codePattern = Regex("""`([^`]+)`""")
    val parsed = body.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("<!--") && !it.startsWith("---") }
        .map { raw ->
            var text = raw
                .replace(linkPattern, "$1")
                .replace(boldPattern, "$1")
                .replace(codePattern, "$1")
            when {
                text.startsWith("### ") -> text.removePrefix("### ").trim()
                text.startsWith("## ") -> text.removePrefix("## ").trim()
                text.startsWith("# ") -> text.removePrefix("# ").trim()
                text.startsWith("- ") -> "• " + text.removePrefix("- ").trim()
                text.startsWith("* ") -> "• " + text.removePrefix("* ").trim()
                else -> text
            }
        }
        .filter { it.isNotBlank() }
        .toList()
    return parsed.ifEmpty { listOf("本次官方发布暂无详细文本说明。") }
}

@Composable
private fun FullChangelogDialog(
    title: String,
    versionLabel: String,
    lines: List<String>,
    onDismiss: () -> Unit,
) {
    val isDark = P.bg.red < 0.5f
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false,
        ),
    ) {
        val shape = RoundedCornerShape(26.dp)
        Column(
            Modifier
                .padding(horizontal = 24.dp, vertical = 20.dp)
                .widthIn(max = 680.dp)
                .fillMaxWidth()
                .dialogEnter()
                .clip(shape)
                .background(P.card)
                .border(1.dp, P.line, shape)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = title,
                        modifier = Modifier.semantics { heading() },
                        color = P.ink,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(P.soft)
                            .border(1.dp, P.line, CircleShape)
                            .padding(horizontal = 10.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = versionLabel,
                            color = P.sub,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                }
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(P.soft)
                        .border(1.dp, P.line, CircleShape)
                        .clickable(role = Role.Button, onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    AssetIcon(
                        id = if (isDark) R.drawable.ic_close_dark else R.drawable.ic_close_light,
                        description = "关闭",
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
            SelectionContainer {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 240.dp, max = 440.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(P.soft)
                        .border(1.dp, P.line, RoundedCornerShape(16.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    lines.forEach { line ->
                        val trimmed = line.trimStart()
                        val isHeading = trimmed.startsWith("#") || trimmed.startsWith("• ") || trimmed.startsWith("- ")
                        Text(
                            text = line.ifBlank { " " },
                            color = if (isHeading) P.ink else P.sub,
                            fontSize = 13.5.sp,
                            lineHeight = 22.sp,
                            fontWeight = if (trimmed.startsWith("#")) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                Box(
                    Modifier
                        .height(42.dp)
                        .clip(CircleShape)
                        .background(P.ink)
                        .clickable(role = Role.Button, onClick = onDismiss)
                        .padding(horizontal = 28.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("关闭", color = P.inverse, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun MoreCompactPillButton(
    label: String,
    primary: Boolean,
    busy: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current

    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reducedMotion) 0.965f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "more-compact-pill",
    )
    val bg by animateColorAsState(
        targetValue = when {
            primary && (enabled || busy) -> P.ink
            primary -> P.card
            else -> P.card
        },
        animationSpec = tween(240),
        label = "more-pill-bg",
    )
    val fg by animateColorAsState(
        targetValue = when {
            primary && (enabled || busy) -> P.inverse
            primary -> P.sub
            enabled || busy -> P.ink
            else -> P.sub
        },
        animationSpec = tween(240),
        label = "more-pill-fg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (!primary || !enabled) P.line else P.ink,
        animationSpec = tween(240),
        label = "more-pill-border",
    )
    val btnAlpha by animateFloatAsState(
        targetValue = if (!enabled && !busy) 0.58f else 1f,
        animationSpec = tween(220),
        label = "more-pill-alpha",
    )
    Row(
        modifier
            .heightIn(min = 42.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = btnAlpha
            }
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, borderColor, CircleShape)
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = enabled,
                role = Role.Button,
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (busy) {
            CircularProgressIndicator(
                modifier = Modifier.size(13.dp),
                color = fg,
                strokeWidth = 1.7.dp,
            )
            Spacer(Modifier.width(7.dp))
        }
        LocalSwap(label, alignment = Alignment.Center) { text ->
            Text(
                text = text,
                color = fg,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SchemeVersionDetailDialog(
    spec: ManagerSpec,
    inspection: ManagerInspection?,
    updateState: ManagerUpdateState,
    cachedBundle: VerifiedManagerBundle?,
    verification: ApkVerification,
    onRecheck: () -> Unit,
    deviceKmi: String?,
    onDismiss: () -> Unit,
) {
    val release = updateState.latestRelease
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false,
        ),
    ) {
        val shape = RoundedCornerShape(28.dp)
        Column(
            Modifier
                .padding(horizontal = 24.dp, vertical = 20.dp)
                .widthIn(max = 440.dp)
                .fillMaxWidth()
                .dialogEnter()
                .clip(shape)
                .background(P.card)
                .border(1.dp, P.line, shape)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "${spec.displayName} 版本详情",
                modifier = Modifier.semantics { heading() },
                color = P.ink,
                fontSize = 19.sp,
                lineHeight = 25.sp,
                fontWeight = FontWeight.SemiBold,
            )

            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(P.soft)
                        .border(1.dp, P.line, RoundedCornerShape(16.dp))
                        .padding(horizontal = 15.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SchemeMetaRow("包名标识", spec.officialPackage)
                    HorizontalDivider(color = P.line)
                    SchemeMetaRow("当前已装", inspection?.installedDisplay ?: "读取中…")
                    HorizontalDivider(color = P.line)
                    SchemeMetaRow("内置基线", "v${spec.builtinVersionName} (${spec.builtinVersionCode})")
                    HorizontalDivider(color = P.line)
                    SchemeMetaRow(
                        "云端发布",
                        when {
                            spec.updateSpec == null -> "暂未开放"
                            release != null -> "${release.tagName} (${release.versionCode})"
                            updateState.checkFailed -> "暂时无法获取"
                            else -> "尚未获取"
                        },
                    )
                    if (cachedBundle != null) {
                        HorizontalDivider(color = P.line)
                        val ksudStatus = if (cachedBundle.extractedKsudFile != null) "已隔离解包" else "待按需解包"
                        val lkmStatus = if (cachedBundle.lkmFile != null) "${cachedBundle.kmi} 已就绪" else "未缓存"
                        SchemeMetaRow("同源组件", "ksud $ksudStatus · LKM $lkmStatus")
                    }
                    if (deviceKmi != null) {
                        HorizontalDivider(color = P.line)
                        SchemeMetaRow("本机 KMI", deviceKmi)
                    }
                }

                VerificationRow(verification)
                SelectionContainer {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        val reference = if (spec.updateSpec?.enabled == true) "上游" else "内置 APK"
                        DigestText("$reference SHA-256", verification.expected)
                        DigestText("${verification.source?.label ?: "本地 APK"} SHA-256", verification.actual)
                    }
                }
                Text(
                    "重新核验", color = P.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.End).clip(CircleShape)
                        .clickable(enabled = !updateState.checking, role = Role.Button, onClick = onRecheck)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                )
            }

            Box(
                Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(CircleShape)
                    .background(P.ink)
                    .clickable(role = Role.Button, onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Text("关闭", color = P.inverse, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun DigestText(label: String, digest: String?) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = P.sub, fontSize = 12.sp, lineHeight = 16.sp)
        Text(digest ?: "暂无摘要", color = P.ink, fontFamily = FontFamily.Monospace,
            fontSize = 12.sp, lineHeight = 17.sp, softWrap = true)
    }
}

@Composable
private fun VerificationRow(result: ApkVerification, onOpenDetail: (() -> Unit)? = null) {
    val tint = if (result.status == Sha256VerifyStatus.PENDING) P.sub else P.ink
    Row(
        Modifier.fillMaxWidth().then(
            if (onOpenDetail != null) Modifier.clip(RoundedCornerShape(8.dp))
                .clickable(role = Role.Button, onClickLabel = "查看摘要对比", onClick = onOpenDetail)
                .padding(vertical = 2.dp)
            else Modifier
        ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Canvas(Modifier.size(16.dp)) {
            val w = size.minDimension
            val stroke = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawCircle(tint, radius = w * .45f, style = Stroke(1.3.dp.toPx()))
            val mark = Path()
            when (result.status) {
                Sha256VerifyStatus.PENDING -> {
                    mark.moveTo(.37f * w, .39f * w)
                    mark.cubicTo(.37f * w, .2f * w, .64f * w, .2f * w, .64f * w, .39f * w)
                    mark.cubicTo(.64f * w, .49f * w, .5f * w, .5f * w, .5f * w, .59f * w)
                    drawCircle(tint, .055f * w, Offset(.5f * w, .74f * w))
                }
                Sha256VerifyStatus.MISMATCH -> {
                    mark.moveTo(.33f * w, .33f * w)
                    mark.lineTo(.67f * w, .67f * w)
                    mark.moveTo(.67f * w, .33f * w)
                    mark.lineTo(.33f * w, .67f * w)
                }
                Sha256VerifyStatus.VERIFIED -> {
                    mark.moveTo(.27f * w, .51f * w)
                    mark.lineTo(.44f * w, .67f * w)
                    mark.lineTo(.74f * w, .34f * w)
                }
            }
            drawPath(mark, tint, style = stroke)
        }
        Text(
            text = result.caption,
            modifier = Modifier.weight(1f),
            color = tint,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SchemeMetaRow(label: String, value: String, prominent: Boolean = false) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = label,
            color = P.sub,
            fontSize = if (prominent) 13.5.sp else 12.sp,
            lineHeight = if (prominent) 19.sp else 17.sp,
        )
        LocalSwap(
            targetState = value,
            alignment = Alignment.CenterEnd,
            modifier = Modifier.weight(1f),
        ) { shown ->
            Text(
                text = shown,
                color = P.ink,
                fontSize = if (prominent) 14.sp else 12.5.sp,
                lineHeight = if (prominent) 19.sp else 17.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.End,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
    }
}

@Composable
internal fun MoreBackButton(onClick: () -> Unit) {

    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.92f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "more-back-scale",
    )
    val ink = P.ink
    Box(
        Modifier
            .size(38.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(if (pressed) P.soft else P.card)
            .border(1.dp, P.line, CircleShape)
            .clickable(
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(16.dp)) {
            val stroke = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            val w = size.width
            val h = size.height
            drawLine(ink, Offset(w * 0.78f, h * 0.5f), Offset(w * 0.24f, h * 0.5f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            val head = Path().apply {
                moveTo(w * 0.48f, h * 0.22f)
                lineTo(w * 0.22f, h * 0.5f)
                lineTo(w * 0.48f, h * 0.78f)
            }
            drawPath(head, ink, style = stroke)
        }
    }
}

internal fun defaultMoreTools(): List<MoreToolEntry> = listOf(
    MoreToolEntry(
        id = "scheme_update",
        title = "方案更新",
        headline = "KernelSU",
        subtitle = "官方发布新版本同步",
        glyph = MoreToolGlyph.SCHEME_UPDATE,
        statusBadge = "已是最新",
        highlightBadge = true,
        metaLabel = "当前版本",
        metaValue = "v${ManagerCatalog.KERNELSU.builtinVersionName}",
        secondaryMetaLabel = "云端最新",
        secondaryMetaValue = "v${ManagerCatalog.KERNELSU.builtinVersionName} (${ManagerCatalog.KERNELSU.builtinVersionCode})",
        enabled = true,
    ),
    MoreToolEntry(
        id = "scheme_switch",
        title = "方案切换",
        headline = "KernelSU",
        subtitle = "置换对照与轨辙扳道切换",
        glyph = MoreToolGlyph.SCHEME_SWITCH,
        statusBadge = "就绪",
        highlightBadge = true,
        metaLabel = "当前方案",
        metaValue = "KernelSU · 正在工作",
        secondaryMetaLabel = "可切目标",
        secondaryMetaValue = "SukiSU Nova / KernelSU",
        enabled = true,
    ),
)

/**
 * 「更多」首页精密工具卡片（严格等宽等高、柔和轻微阴影、紧凑留白）。
 */
@Composable
private fun MoreToolTileCard(
    entry: MoreToolEntry,
    modifier: Modifier = Modifier,
) {

    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val haptic = LocalHapticFeedback.current
    val isDark = P.bg.red < 0.5f
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (entry.enabled && pressed && !reducedMotion) 0.985f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "more-tile-scale",
    )
    val arrowNudge by animateFloatAsState(
        targetValue = if (entry.enabled && pressed && !reducedMotion) 4f else 0f,
        animationSpec = WizardMotion.PressSpring,
        label = "more-tile-arrow",
    )
    val bg by animateColorAsState(
        targetValue = if (entry.enabled && pressed) P.soft else P.card,
        animationSpec = tween(140),
        label = "more-tile-bg",
    )

    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(
                elevation = if (isDark) 4.dp else 6.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = if (isDark) 0.28f else 0.07f),
                spotColor = Color.Black.copy(alpha = if (isDark) 0.34f else 0.10f),
            )
            .clip(shape)
            .background(bg)
            .border(1.dp, P.line.copy(alpha = if (isDark) 0.9f else 0.72f), shape)
            .then(
                if (entry.enabled) {
                    Modifier.clickable(
                        interactionSource = source,
                        indication = null,
                        role = Role.Button,
                    ) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        entry.onClick()
                    }
                } else {
                    Modifier
                },
            )
            .padding(20.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(11.dp),
                ) {
                    Box(
                        Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(P.soft),
                        contentAlignment = Alignment.Center,
                    ) {
                        MoreToolGlyphIcon(
                            glyph = entry.glyph,
                            tint = if (entry.enabled) P.ink else P.ink.copy(alpha = 0.72f),
                            size = 19.dp,
                        )
                    }
                    Text(
                        text = entry.title,
                        color = if (entry.enabled) P.ink else P.ink.copy(alpha = 0.88f),
                        fontSize = 18.sp,
                        lineHeight = 23.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.3).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!entry.statusBadge.isNullOrBlank()) {
                        MoreStatusPill(entry.statusBadge, highlighted = entry.highlightBadge)
                    }
                    if (entry.enabled) {
                        AssetIcon(
                            id = if (isDark) R.drawable.ic_forward_dark else R.drawable.ic_forward_light,
                            description = null,
                            modifier = Modifier
                                .size(16.dp)
                                .graphicsLayer {
                                    alpha = if (pressed) 1f else 0.68f
                                    translationX = arrowNudge.dp.toPx()
                                },
                        )
                    }
                }
            }

            Spacer(Modifier.height(15.dp))

            Text(
                text = entry.headline,
                color = if (entry.enabled) P.ink else P.ink.copy(alpha = 0.86f),
                fontSize = 23.sp,
                lineHeight = 29.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.6).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = entry.subtitle,
                color = P.sub,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (!entry.metaLabel.isNullOrBlank() && !entry.metaValue.isNullOrBlank()) {
            Column {
                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = P.line)
                Spacer(Modifier.height(11.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MoreCardSpecLine(label = entry.metaLabel, value = entry.metaValue)
                    if (!entry.secondaryMetaLabel.isNullOrBlank() && !entry.secondaryMetaValue.isNullOrBlank()) {
                        MoreCardSpecLine(label = entry.secondaryMetaLabel, value = entry.secondaryMetaValue)
                    }
                }
            }
        }
    }
}

@Composable
private fun MoreCardSpecLine(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = label,
            modifier = Modifier.width(62.dp),
            color = P.sub,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            maxLines = 1,
        )
        Text(
            text = value,
            modifier = Modifier.weight(1f),
            color = P.ink,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

@Composable
private fun MoreStatusPill(label: String, highlighted: Boolean = false) {
    Box(
        Modifier
            .clip(CircleShape)
            .background(if (highlighted) P.ink else P.soft)
            .then(if (highlighted) Modifier else Modifier.border(1.dp, P.line, CircleShape))
            .padding(horizontal = 11.dp, vertical = 4.dp),
    ) {
        Text(
            text = label,
            color = if (highlighted) P.inverse else P.sub,
            fontSize = 11.5.sp,
            lineHeight = 15.sp,
            fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun MoreToolGlyphIcon(
    glyph: MoreToolGlyph,
    tint: Color,
    size: Dp,
    strokeDp: Dp = 1.9.dp,
) {
    Canvas(Modifier.size(size)) {
        val stroke = Stroke(
            width = strokeDp.toPx(),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )
        val w = this.size.width
        val h = this.size.height
        when (glyph) {
            MoreToolGlyph.SCHEME_UPDATE -> {
                drawCircle(
                    color = tint.copy(alpha = 0.92f),
                    radius = w * 0.40f,
                    center = Offset(w * 0.5f, h * 0.5f),
                    style = stroke,
                )
                drawLine(
                    color = tint,
                    start = Offset(w * 0.5f, h * 0.68f),
                    end = Offset(w * 0.5f, h * 0.32f),
                    strokeWidth = stroke.width,
                    cap = StrokeCap.Round,
                )
                val upHead = Path().apply {
                    moveTo(w * 0.35f, h * 0.46f)
                    lineTo(w * 0.50f, h * 0.31f)
                    lineTo(w * 0.65f, h * 0.46f)
                }
                drawPath(upHead, tint, style = stroke)
            }
            MoreToolGlyph.SCHEME_SWITCH -> {
                drawLine(tint, Offset(w * 0.16f, h * 0.33f), Offset(w * 0.82f, h * 0.33f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                val rightHead = Path().apply {
                    moveTo(w * 0.62f, h * 0.16f)
                    lineTo(w * 0.83f, h * 0.33f)
                    lineTo(w * 0.62f, h * 0.50f)
                }
                drawPath(rightHead, tint, style = stroke)
                drawLine(tint, Offset(w * 0.84f, h * 0.67f), Offset(w * 0.18f, h * 0.67f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                val leftHead = Path().apply {
                    moveTo(w * 0.38f, h * 0.50f)
                    lineTo(w * 0.17f, h * 0.67f)
                    lineTo(w * 0.38f, h * 0.84f)
                }
                drawPath(leftHead, tint, style = stroke)
            }
            MoreToolGlyph.KPM_MANAGER -> {
                // 极简单色内核芯片与四向引脚图标
                val inset = w * 0.24f
                val box = w * 0.52f
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(inset, inset),
                    size = Size(box, box),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.12f, w * 0.12f),
                    style = stroke,
                )
                drawCircle(
                    color = tint,
                    radius = w * 0.08f,
                    center = Offset(w * 0.5f, h * 0.5f),
                )
                val p1 = w * 0.38f
                val p2 = w * 0.62f
                // 上下引脚
                drawLine(tint, Offset(p1, h * 0.08f), Offset(p1, inset), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(p2, h * 0.08f), Offset(p2, inset), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(p1, inset + box), Offset(p1, h * 0.92f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(p2, inset + box), Offset(p2, h * 0.92f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                // 左右引脚
                drawLine(tint, Offset(w * 0.08f, p1), Offset(inset, p1), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.08f, p2), Offset(inset, p2), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(inset + box, p1), Offset(w * 0.92f, p1), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(inset + box, p2), Offset(w * 0.92f, p2), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun Modifier.moreReveal(
    index: Int,
    revealed: Boolean,
    travelDp: Dp = 14.dp,
): Modifier {

    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val progress = remember { Animatable(if (reducedMotion || revealed) 1f else 0f) }
    LaunchedEffect(revealed, reducedMotion) {
        if (reducedMotion) {
            progress.snapTo(1f)
        } else if (revealed && progress.value < 1f) {
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = 340,
                    delayMillis = (index.coerceIn(0, 6) * 44),
                    easing = WizardMotion.EnterEasing,
                ),
            )
        }
    }
    return this.graphicsLayer {
        val t = progress.value
        alpha = t
        translationY = (1f - t) * travelDp.toPx()
        val s = 0.97f + 0.03f * t
        scaleX = s
        scaleY = s
    }
}

@Preview(name = "更多 · 平板横屏浅色", widthDp = 960, heightDp = 640, showBackground = true)
@Composable
private fun MoreLandscapeLightPreview() {
    androidx.compose.runtime.CompositionLocalProvider(LocalPalette provides Light, LocalTabSelected provides true) {
        Box(Modifier.background(Light.bg).padding(32.dp)) { MoreScreen(tools = defaultMoreTools()) }
    }
}

@Preview(name = "更多 · 竖屏深色", widthDp = 420, heightDp = 640, showBackground = true)
@Composable
private fun MorePortraitDarkPreview() {
    androidx.compose.runtime.CompositionLocalProvider(LocalPalette provides Dark, LocalTabSelected provides true) {
        Box(Modifier.background(Dark.bg).padding(20.dp)) { MoreScreen(tools = defaultMoreTools()) }
    }
}
