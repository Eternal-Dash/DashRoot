package com.dashroot.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.WindowInsetsController
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

// Saved instance state survives rotation. The token prevents an old instance state from
// suppressing onboarding after a later process launch when the option is unchecked.
private val onboardingProcessToken = UUID.randomUUID().toString()

/** Available from settings without resetting workflow, journal or authorization data. */
internal val LocalReplayOnboarding = staticCompositionLocalOf<() -> Unit> { {} }
internal val LocalOnboardingOptions = staticCompositionLocalOf { OnboardingOptions() }
internal val LocalUpdateOnboardingOptions = staticCompositionLocalOf<(OnboardingOptions) -> Unit> { {} }

private enum class EntryScreen { APP, FIRST_GUIDE, REVIEW_GUIDE }

/** An unfinished task resumes before optional onboarding on a fresh launch. */
@Composable
internal fun DashRootEntry(restoredInstance: Boolean) {
    val context = LocalContext.current
    val store = remember(context) { OnboardingStore(context) }
    val initial = remember(store) {
        val saved = store.read()
        // During an optional review only the checkbox is changed. If it was
        // unchecked and the app is launched again, start a fresh journey while
        // keeping an interrupted, incomplete first journey resumable.
        if (saved.completed && !saved.doNotShowAgain) saved.copy(
            completed = false, page = 0, accepted = false, introExpanded = false,
            introScroll = 0, noticeScroll = 0, welcomeSeen = false,
        ) else saved
    }
    // Finishing the current journey enters the app even if it will be shown again next launch.
    var enteredToken by rememberSaveable { mutableStateOf("") }
    val resumingTask = remember(context) { WorkflowJournal(context).hasUnfinishedWorkflow() }
    LaunchedEffect(resumingTask) {
        if (resumingTask) enteredToken = onboardingProcessToken
    }
    // 冷启动静默查新：仅命中 6h 缓存或后台刷新，不弹窗、不阻塞主界面、不占 DashRootApp 寄存器。
    LaunchedEffect(Unit) {
        ManagerUpdateRepository.checkLatest(context.applicationContext, ManagerKind.KERNELSU, force = false)
    }
    var reviewing by rememberSaveable { mutableStateOf(false) }
    var options by remember(store) { mutableStateOf(store.options()) }
    val appearance = remember(context) { context.getSharedPreferences("appearance", android.content.Context.MODE_PRIVATE) }
    var darkOverride by rememberSaveable {
        mutableStateOf(if (appearance.contains("dark")) appearance.getBoolean("dark", false) else null)
    }
    val destination = when {
        reviewing -> EntryScreen.REVIEW_GUIDE
        resumingTask || initial.completed || enteredToken == onboardingProcessToken -> EntryScreen.APP
        else -> EntryScreen.FIRST_GUIDE
    }
    val appState = rememberSaveableStateHolder()
    // 默认白色浅色外观（不再自动跟随系统深色），用户仍可在设置页手动切换
    val currentDark = darkOverride ?: false
    val backdrop = if (currentDark) Dark.bg else Light.bg
    val appTravel = with(LocalDensity.current) { 20.dp.roundToPx() }

    MaterialTheme(typography = DashRootFonts.typography) {
    CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(fontFamily = DashRootFonts.sansFamily)) {
    AnimatedContent(
        targetState = destination,
        modifier = Modifier.fillMaxSize().clipToBounds().background(backdrop),
        transitionSpec = {
            if (targetState == EntryScreen.APP && ValueAnimator.areAnimatorsEnabled()) {
                val firstEntry = initialState == EntryScreen.FIRST_GUIDE
                val incoming = slideInVertically(
                    tween(if (firstEntry) 370 else 260, easing = OnboardingSettleEasing)
                ) { if (firstEntry) appTravel else appTravel / 2 }
                val outgoing = fadeOut(tween(if (firstEntry) 255 else 170))
                // The live destination is already drawn beneath the departing guide.
                (incoming togetherWith outgoing).using(null).apply { targetContentZIndex = -1f }
            } else if (targetState == EntryScreen.REVIEW_GUIDE && ValueAnimator.areAnimatorsEnabled()) {
                val incoming = fadeIn(tween(240, easing = WizardMotion.EnterEasing)) +
                    scaleIn(tween(260, easing = WizardMotion.EnterEasing), initialScale = 0.975f)
                val outgoing = fadeOut(tween(150, easing = WizardMotion.ExitEasing))
                (incoming togetherWith outgoing).using(null)
            } else {
                (EnterTransition.None togetherWith ExitTransition.None).using(null)
            }
        },
        label = "Onboarding handoff",
    ) { screen ->
        when (screen) {
            EntryScreen.APP -> appState.SaveableStateProvider("app") {
                CompositionLocalProvider(
                    LocalReplayOnboarding provides { reviewing = true },
                    LocalOnboardingOptions provides options,
                    LocalUpdateOnboardingOptions provides { updated ->
                        options = updated
                        store.saveOptions(updated)
                    },
                ) {
                    ContinuityBuildHost(dark = currentDark) {
                        SwitchyardHost(dark = currentDark) {
                            DashRootApp(restoredInstance, darkOverride) { dark ->
                                darkOverride = dark
                                appearance.edit().putBoolean("dark", dark).apply()
                            }
                        }
                    }
                }
            }
            EntryScreen.FIRST_GUIDE, EntryScreen.REVIEW_GUIDE -> OnboardingJourney(
                store = store,
                initial = initial,
                options = options,
                reviewing = screen == EntryScreen.REVIEW_GUIDE,
                isActive = screen == destination,
                currentDark = currentDark,
                onEnterApp = {
                    enteredToken = onboardingProcessToken
                    reviewing = false
                },
            )
        }
    }
    }
    }
}

@OptIn(FlowPreview::class)
@Composable
private fun OnboardingJourney(
    store: OnboardingStore,
    initial: OnboardingSaved,
    options: OnboardingOptions,
    reviewing: Boolean,
    isActive: Boolean,
    currentDark: Boolean,
    onEnterApp: () -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = LocalView.current
    val journeyStart = remember(reviewing) {
        if (reviewing) store.read().copy(completed = false, page = 0, accepted = false,
            introExpanded = false, introScroll = 0, noticeScroll = 0, welcomeSeen = false)
        else initial
    }
    var permissions by remember(context) { mutableStateOf(readOnboardingPermissions(context)) }
    var networkRefreshKey by remember { mutableIntStateOf(0) }
    var deviceVerification by remember { mutableStateOf(OnboardingDeviceVerification(readDeviceFacts(context))) }
    var verificationRequest by remember { mutableIntStateOf(0) }
    var workspaceError by remember { mutableStateOf(false) }
    var showingCredits by rememberSaveable(reviewing) { mutableStateOf(false) }
    var page by rememberSaveable(reviewing) {
        mutableIntStateOf(safeOnboardingPage(journeyStart.page, journeyStart.accepted))
    }
    var accepted by rememberSaveable(reviewing) { mutableStateOf(journeyStart.accepted) }
    var expanded by rememberSaveable(reviewing) { mutableStateOf(journeyStart.introExpanded) }
    var doNotShowAgain by rememberSaveable(reviewing) { mutableStateOf(journeyStart.doNotShowAgain) }
    val introScroll = rememberScrollState(journeyStart.introScroll)
    val noticeScroll = rememberScrollState(journeyStart.noticeScroll)
    val scope = rememberCoroutineScope()
    val motion = rememberOnboardingMotionState(page, !journeyStart.welcomeSeen && page == 0, !ValueAnimator.areAnimatorsEnabled())
    val dark by rememberSaveable(reviewing) { mutableStateOf(currentDark) }
    val palette = if (dark) Dark else Light
    var finishing by remember { mutableStateOf(false) }
    val maySave by rememberUpdatedState(isActive && !reviewing && !finishing)

    fun snapshot() = OnboardingSaved(completed = false, page = page, accepted = accepted,
        introExpanded = expanded, introScroll = introScroll.value, noticeScroll = noticeScroll.value,
        welcomeSeen = true, doNotShowAgain = doNotShowAgain)
    fun refreshPermissions() {
        permissions = readOnboardingPermissions(context)
        networkRefreshKey++
    }
    fun move(target: Int) {
        val destination = safeOnboardingPage(target, accepted)
        if (destination != page) {
            showingCredits = false
            if (destination == 2 && !deviceVerification.passed) {
                deviceVerification = deviceVerification.copy(checking = true)
            }
        }
        page = destination
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            motion.animateTo(destination, !ValueAnimator.areAnimatorsEnabled())
        }
    }
    fun back() {
        if (!isActive || finishing) return
        if (page > 0) move(page - 1)
        else if (reviewing) onEnterApp()
        else (context as? Activity)?.finish()
    }
    val configuration = LocalConfiguration.current
    var orientationRecheckCount by remember { mutableIntStateOf(0) }
    var landscapeHint by remember { mutableStateOf<String?>(null) }
    var latestIsLandscape by remember { mutableStateOf(true) }

    fun next() {
        if (!isActive || finishing || (page == 3 && !accepted)) return
        if (requiresLandscapeOnboardingGate(page) && !latestIsLandscape) {
            orientationRecheckCount++
            landscapeHint = "当前仍为竖屏，请将平板横过来后再继续"
            return
        }
        refreshPermissions()
        // 文件访问是硬前置；通知和设备校验都只提示、不拦截。
        if (page >= 2 && !permissions.files) {
            if (page > 2) move(2)
            return
        }
        if (page < LAST_PAGE) move(page + 1) else {
            finishing = true
            if (!reviewing) store.save(completedOnboarding(snapshot()))
            onEnterApp()
        }
    }

    BackHandler(enabled = isActive && !finishing) { back() }
    LaunchedEffect(Unit) {
        snapshotFlow { snapshot() }.debounce(200).collect { if (maySave) store.save(it) }
    }
    DisposableEffect(owner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshPermissions()
            if (event == Lifecycle.Event.ON_STOP && maySave) store.save(snapshot())
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(isActive, permissions.files) {
        if (isActive && !finishing && !permissions.files && page > 2) move(2)
    }
    LaunchedEffect(isActive, page, verificationRequest) {
        // 仅在第 3 页（设备与授权）或用户点重试时于 IO 线程校验，绝不在第 4/5 页重复卡帧校验
        if (!isActive || page != 2) return@LaunchedEffect
        val started = SystemClock.elapsedRealtime()
        val (facts, slot) = withContext(Dispatchers.IO) {
            readDeviceFacts(context) to readRunningSlot()
        }
        if (ValueAnimator.areAnimatorsEnabled()) {
            // 等待 420ms 切页图形变形完全平稳落位后再刷新卡片展开状态，杜绝右侧图形被连带抽搐
            val remaining = 480 - (SystemClock.elapsedRealtime() - started)
            if (remaining > 0) delay(remaining)
        }
        val checked = OnboardingDeviceVerification(
            facts.copy(runningSlot = slot.slot, slotDescription = slot.description),
            checking = false,
        )
        // 校验不通过只留一条警告，不再把人退回第 3 页。
        deviceVerification = checked
    }
    LaunchedEffect(isActive, page, permissions.files) {
        // 只要拿到文件访问就试建一次工作目录，与设备是否在校验范围内无关。
        if (isActive && page == 2 && permissions.files) {
            workspaceError = withContext(Dispatchers.IO) { runCatching { WorkspacePaths.prepare(context) }.isFailure }
        } else {
            workspaceError = false
        }
    }
    LaunchedEffect(view, dark, isActive) {
        if (!isActive) return@LaunchedEffect
        val window = (view.context as? Activity)?.window
        if (window != null) {
            val color = if (dark) android.graphics.Color.rgb(17, 18, 17) else android.graphics.Color.rgb(243, 243, 241)
            if (window.statusBarColor != color) window.statusBarColor = color
            if (window.navigationBarColor != color) window.navigationBarColor = color
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                window.insetsController?.setSystemBarsAppearance(if (dark) 0 else bars, bars)
            } else @Suppress("DEPRECATION") {
                view.systemUiVisibility = if (dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            }
        }
    }

    val networkStatus = rememberOnboardingNetworkStatus(
        active = isActive && page == 2,
        refreshKey = networkRefreshKey,
    )

    CompositionLocalProvider(LocalPalette provides palette) {
        BoxWithConstraints(
            Modifier.fillMaxSize().background(palette.bg).statusBarsPadding().navigationBarsPadding(),
        ) {
            val viewW = maxWidth.value
            val viewH = maxHeight.value
            val isLandscape = remember(viewW, viewH, configuration.orientation, orientationRecheckCount) {
                val resOrientation = context.resources.configuration.orientation
                isLandscapeViewport(viewW, viewH, resOrientation)
            }
            LaunchedEffect(isLandscape) {
                latestIsLandscape = isLandscape
                if (isLandscape) landscapeHint = null
            }
            val blockPortrait = requiresLandscapeOnboardingGate(page) && !isLandscape

            AnimatedContent(
                targetState = blockPortrait,
                transitionSpec = {
                    if (ValueAnimator.areAnimatorsEnabled()) {
                        fadeIn(tween(240, easing = WizardMotion.EnterEasing)) togetherWith
                            fadeOut(tween(160, easing = WizardMotion.ExitEasing))
                    } else {
                        EnterTransition.None togetherWith ExitTransition.None
                    }
                },
                label = "onboarding-landscape-gate",
            ) { blocked ->
                if (blocked) {
                    OnboardingLandscapeGateScreen(
                        isFinalPage = page == LAST_PAGE,
                        viewportWidthDp = viewW.toInt(),
                        viewportHeightDp = viewH.toInt(),
                        recheckHint = landscapeHint,
                        onRecheck = {
                            orientationRecheckCount++
                            val rechecked = isLandscapeViewport(
                                viewW,
                                viewH,
                                context.resources.configuration.orientation,
                            )
                            latestIsLandscape = rechecked
                            landscapeHint = if (rechecked) {
                                null
                            } else {
                                "仍检测到竖屏（${viewW.toInt()} × ${viewH.toInt()} dp），请横向旋转设备或开启系统自动旋转"
                            }
                        },
                    )
                } else {
                    Column(Modifier.fillMaxSize()) {
                        OnboardingHeader(page)
                        OnboardingStage(
                            options, motion, page, accepted, { accepted = it }, expanded, { expanded = it },
                            introScroll, noticeScroll, doNotShowAgain,
                            onDoNotShowAgainChange = {
                                if (!isActive || finishing) return@OnboardingStage
                                doNotShowAgain = it
                                if (reviewing) {
                                    val saved = store.read()
                                    store.save(saved.copy(completed = if (it) true else saved.completed, doNotShowAgain = it))
                                } else store.save(snapshot())
                            },
                            onCredits = { showingCredits = true },
                            deviceVerification = deviceVerification,
                            onVerifyDevice = {
                                deviceVerification = deviceVerification.copy(checking = true)
                                verificationRequest++
                            },
                            permissions = permissions,
                            networkStatus = networkStatus,
                            workspaceError = workspaceError,
                            onRefreshPermissions = ::refreshPermissions,
                            modifier = Modifier.weight(1f).fillMaxSize()
                        )
                        val nextEnabled = onboardingNextEnabled(page, accepted, permissions.files) &&
                            (!requiresLandscapeOnboardingGate(page) || isLandscape)
                        OnboardingActionBar(page, nextEnabled, ::back, ::next)
                    }
                }
            }
        }
        if (page == 3 && isActive && showingCredits) DashRootCreditsDialog { showingCredits = false }
    }
}
