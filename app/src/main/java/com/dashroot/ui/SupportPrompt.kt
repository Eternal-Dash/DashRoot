package com.dashroot.ui

import android.animation.ValueAnimator
import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

internal enum class SupportPromptReason {
    THIRD_COLD_LAUNCH,
    AFTER_ROOT_REBOOT,
    AFTER_CONTINUITY_COLD_LAUNCH,
}

/** 仅保存跨进程的提醒状态，进程内的去重标记不写入偏好设置。 */
internal data class SupportPromptState(
    val launches: Int = 0,
    val thirdShown: Boolean = false,
    val lastPeriodicLaunch: Int = 0,
    val afterRoot: Boolean = false,
    val afterContinuity: Boolean = false,
    val muted: Boolean = false,
) {
    fun handled(reason: SupportPromptReason, neverAgain: Boolean): SupportPromptState = when {
        muted || neverAgain -> copy(
            thirdShown = true,
            lastPeriodicLaunch = launches,
            afterRoot = false,
            afterContinuity = false,
            muted = true,
        )
        reason == SupportPromptReason.AFTER_ROOT_REBOOT -> copy(thirdShown = true, afterRoot = false, lastPeriodicLaunch = launches)
        reason == SupportPromptReason.AFTER_CONTINUITY_COLD_LAUNCH -> copy(thirdShown = true, afterContinuity = false, lastPeriodicLaunch = launches)
        else -> copy(thirdShown = true, lastPeriodicLaunch = launches)
    }
}

internal class SupportPromptSession {
    private var recorded = false
    private var armedHere = false

    companion object {
        /** 首次在冷启动提醒的次数门槛（第 2 次冷启动轻弹一次，第 1 次保持完全静默）。 */
        const val FIRST_COLD_LAUNCH_THRESHOLD = 2
        /** 未勾选「不再显示」时，后续每隔 4 次冷启动再温柔提醒一次（2 / 6 / 10 / …）。 */
        const val PERIODIC_LAUNCH_INTERVAL = 4
    }

    fun coldLaunch(state: SupportPromptState): SupportPromptState {
        if (recorded) return state
        recorded = true
        return state.copy(launches = state.launches + 1)
    }

    fun markRootCompletedAfterReboot(state: SupportPromptState) =
        if (state.muted) state else state.copy(afterRoot = true)

    fun armPendingAfterContinuity(state: SupportPromptState): SupportPromptState {
        if (state.muted) return state
        armedHere = true
        return state.copy(afterContinuity = true)
    }

    fun pendingReason(state: SupportPromptState): SupportPromptReason? = when {
        state.muted -> null
        state.afterRoot -> SupportPromptReason.AFTER_ROOT_REBOOT
        armedHere -> null
        state.afterContinuity -> SupportPromptReason.AFTER_CONTINUITY_COLD_LAUNCH
        !state.thirdShown && state.launches >= FIRST_COLD_LAUNCH_THRESHOLD ->
            SupportPromptReason.THIRD_COLD_LAUNCH
        state.thirdShown && state.launches >= FIRST_COLD_LAUNCH_THRESHOLD &&
            (state.launches - state.lastPeriodicLaunch) >= PERIODIC_LAUNCH_INTERVAL ->
            SupportPromptReason.THIRD_COLD_LAUNCH
        else -> null
    }
}

internal object SupportPromptStore {
    private const val PREFS = "dashroot_support_prompt"
    private const val KEY_COLD_LAUNCHES = "cold_launches"
    private const val KEY_THIRD_LAUNCH_SHOWN = "third_launch_shown"
    private const val KEY_LAST_PERIODIC_LAUNCH = "last_periodic_launch"
    private const val KEY_PENDING_AFTER_ROOT = "pending_after_root"
    // 旧键仅代表用户点过确认按钮，不能据此认定更新成功。
    private const val LEGACY_CONTINUITY = "pending_after_continuity"
    private const val KEY_PENDING_AFTER_CONTINUITY = "pending_after_continuity_accepted"
    private const val KEY_NEVER_SHOW = "never_show"
    private val session = SupportPromptSession()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun read(context: Context) = with(prefs(context)) {
        val launches = getInt(KEY_COLD_LAUNCHES, 0)
        val shown = getBoolean(KEY_THIRD_LAUNCH_SHOWN, false)
        val lastPeriodic = if (contains(KEY_LAST_PERIODIC_LAUNCH)) {
            getInt(KEY_LAST_PERIODIC_LAUNCH, 0)
        } else if (shown) {
            launches
        } else {
            0
        }
        SupportPromptState(
            launches = launches,
            thirdShown = shown,
            lastPeriodicLaunch = lastPeriodic,
            afterRoot = getBoolean(KEY_PENDING_AFTER_ROOT, false),
            afterContinuity = getBoolean(KEY_PENDING_AFTER_CONTINUITY, false),
            muted = getBoolean(KEY_NEVER_SHOW, false),
        )
    }

    @Synchronized
    private fun update(context: Context, change: (SupportPromptState) -> SupportPromptState) {
        val before = read(context)
        val after = change(before)
        if (before == after) return
        prefs(context).edit()
            .remove(LEGACY_CONTINUITY)
            .putInt(KEY_COLD_LAUNCHES, after.launches)
            .putBoolean(KEY_THIRD_LAUNCH_SHOWN, after.thirdShown)
            .putInt(KEY_LAST_PERIODIC_LAUNCH, after.lastPeriodicLaunch)
            .putBoolean(KEY_PENDING_AFTER_ROOT, after.afterRoot)
            .putBoolean(KEY_PENDING_AFTER_CONTINUITY, after.afterContinuity)
            .putBoolean(KEY_NEVER_SHOW, after.muted)
            .apply()
    }

    fun recordProcessColdLaunch(context: Context) = update(context, session::coldLaunch)

    fun markRootCompletedAfterReboot(context: Context) = update(context, session::markRootCompletedAfterReboot)

    /** 仅在验收结果已确认后登记，当前进程不展示。 */
    fun armPendingAfterContinuity(context: Context) = update(context, session::armPendingAfterContinuity)

    @Synchronized
    fun pendingReason(context: Context) = session.pendingReason(read(context))

    fun markHandled(context: Context, reason: SupportPromptReason, neverShowAgain: Boolean) =
        update(context) { it.handled(reason, neverShowAgain) }
}

/**
 * 独立挂载的赞助提示宿主：不占用 DashRootApp 顶层状态寄存器；
 * 仅在 `canShowNow == true`（当前无任务运行、处于主页空闲态）时温柔展示。
 */
@Composable
internal fun SupportPromptHost(
    canShowNow: Boolean,
    onGoSupport: () -> Unit,
) {
    val context = LocalContext.current
    var activeReason by remember { mutableStateOf<SupportPromptReason?>(null) }

    LaunchedEffect(canShowNow) {
        // 先登记启动次数，再决定此次能否展示。页面切换由进程内标记去重。
        SupportPromptStore.recordProcessColdLaunch(context)
        if (canShowNow && activeReason == null) {
            activeReason = SupportPromptStore.pendingReason(context)
        }
    }

    if (!canShowNow) return
    val reason = activeReason ?: return
    SupportSponsorDialog(
        reason = reason,
        onDismiss = { neverAgain ->
            SupportPromptStore.markHandled(context, reason, neverAgain)
            activeReason = null
        },
        onGoSupport = { neverAgain ->
            SupportPromptStore.markHandled(context, reason, neverAgain)
            activeReason = null
            onGoSupport()
        },
    )
}

@Composable
private fun SupportSponsorDialog(
    reason: SupportPromptReason,
    onDismiss: (neverAgain: Boolean) -> Unit,
    onGoSupport: (neverAgain: Boolean) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    // 默认不勾选，需用户手动勾选「不再显示此提醒」
    var neverAgain by rememberSaveable(reason) { mutableStateOf(false) }

    val badgeText = when (reason) {
        SupportPromptReason.AFTER_ROOT_REBOOT -> "构建已完成"
        SupportPromptReason.AFTER_CONTINUITY_COLD_LAUNCH -> "续态已就绪"
        SupportPromptReason.THIRD_COLD_LAUNCH -> "一点小心意"
    }
    val body = when (reason) {
        SupportPromptReason.AFTER_ROOT_REBOOT ->
            "创生构建完成啦。要是这次帮你省了些时间，欢迎请开发者喝杯咖啡，支持后续适配。"
        SupportPromptReason.AFTER_CONTINUITY_COLD_LAUNCH ->
            "感谢你一直使用 DashRoot。如果这次续态更新让你觉得省心，欢迎支持日常维护。"
        SupportPromptReason.THIRD_COLD_LAUNCH ->
            "谢谢你又来使用 DashRoot。要是用着顺手，欢迎请开发者喝杯咖啡。所有功能依然免费。"
    }

    Dialog(
        onDismissRequest = { onDismiss(neverAgain) },
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false,
        ),
    ) {
        val cardShape = RoundedCornerShape(28.dp)
        Column(
            Modifier
                .padding(horizontal = 24.dp, vertical = 20.dp)
                .widthIn(max = 446.dp)
                .fillMaxWidth()
                .dialogEnter()
                .clip(cardShape)
                .background(P.card)
                .border(1.dp, P.line, cardShape)
                .verticalScroll(rememberScrollState()),
        ) {
            val dark = P == Dark
            Column(
                Modifier.fillMaxWidth().background(if (dark) Color(0xFF232629) else Color(0xFF141517))
                    .padding(horizontal = 24.dp, vertical = 22.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    CoffeeMark()
                    Text(
                        badgeText,
                        Modifier.border(1.dp, Color.White.copy(alpha = .28f), CircleShape)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        color = Color.White.copy(alpha = .9f), fontSize = 11.sp, lineHeight = 15.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Text(
                    "呐，体验还算顺利嘛？", Modifier.semantics { heading() },
                    color = Color.White, fontSize = 24.sp, lineHeight = 32.sp,
                    fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp,
                )
            }
            if (dark) Spacer(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF3A3E42)))
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp)) {
                Text(body, color = P.ink.copy(alpha = .88f), fontSize = 14.sp, lineHeight = 23.sp)
                Spacer(Modifier.height(4.dp))
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(neverAgain, role = Role.Checkbox) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            neverAgain = it
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    val shape = RoundedCornerShape(5.dp)
                    val check = P.inverse
                    Box(
                        Modifier.size(16.dp).background(if (neverAgain) P.ink else Color.Transparent, shape)
                            .border(1.dp, if (neverAgain) P.ink else P.sub.copy(alpha = .7f), shape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (neverAgain) Canvas(Modifier.size(10.dp)) {
                            drawPath(Path().apply {
                                moveTo(size.width * .1f, size.height * .52f)
                                lineTo(size.width * .4f, size.height * .79f)
                                lineTo(size.width * .9f, size.height * .22f)
                            }, check, style = Stroke(1.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                        }
                    }
                    Text("不再显示此提醒", color = P.sub, fontSize = 12.5.sp, lineHeight = 18.sp)
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SponsorAction("下次再说", Modifier.weight(1f), primary = false) { onDismiss(neverAgain) }
                    SponsorAction("去支持开发", Modifier.weight(1.25f), primary = true) { onGoSupport(neverAgain) }
                }
            }
        }
    }
}

@Composable
private fun CoffeeMark() {
    Canvas(Modifier.size(32.dp)) {
        val w = size.width
        drawPath(Path().apply {
            moveTo(.1f * w, .39f * w)
            lineTo(.71f * w, .39f * w)
            lineTo(.71f * w, .56f * w)
            cubicTo(.71f * w, .91f * w, .1f * w, .91f * w, .1f * w, .56f * w)
            close()
            moveTo(.71f * w, .43f * w)
            cubicTo(.98f * w, .39f * w, .98f * w, .69f * w, .7f * w, .66f * w)
            moveTo(.06f * w, .91f * w)
            lineTo(.79f * w, .91f * w)
            for (x in listOf(.29f, .49f)) {
                moveTo(x * w, .25f * w)
                cubicTo((x - .08f) * w, .16f * w, (x + .08f) * w, .14f * w, x * w, .05f * w)
            }
        }, Color.White, style = Stroke(1.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
private fun SponsorAction(label: String, modifier: Modifier, primary: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed && ValueAnimator.areAnimatorsEnabled()) .965f else 1f,
        WizardMotion.PressSpring, label = "sponsor-press",
    )
    val haptics = LocalHapticFeedback.current
    val tint = if (primary) Color.White else P.ink
    Row(
        modifier.heightIn(min = 48.dp).graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape).background(if (primary) Color(0xFF101112) else P.soft)
            .then(if (primary && P == Dark) Modifier.border(1.dp, P.line, CircleShape) else Modifier)
            .clickable(interactionSource = source, indication = null, role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }.padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = tint, fontSize = 14.sp, fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Medium)
        if (primary) Canvas(Modifier.size(14.dp)) {
            val w = size.width
            drawLine(tint, Offset(.1f * w, .5f * w), Offset(.9f * w, .5f * w), 1.5.dp.toPx(), StrokeCap.Round)
            drawPath(Path().apply {
                moveTo(.55f * w, .15f * w)
                lineTo(.9f * w, .5f * w)
                lineTo(.55f * w, .85f * w)
            }, tint, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
