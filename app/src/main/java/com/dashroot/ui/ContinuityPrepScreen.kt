package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 续态构建六步定义（准备页左右交错连线卡片与执行页左侧步骤轨严格同源）。
 */
internal enum class ContinuityStepId(
    val orderLabel: String,
    val title: String,
    val cardBrief: String,
    val workspaceTag: String,
    val startActionLabel: String,
    val metaLeftLabel: String,
    val metaLeftValue: String,
    val metaRightLabel: String,
    val metaRightValue: String,
    val subTasks: List<String>,
    val readyDetail: String,
) {
    CHECK_ENV(
        orderLabel = "01",
        title = "检查运行环境",
        cardBrief = "核对当前方案，静默核验 BL 锁定态与 Root 权限",
        workspaceTag = "环境门禁",
        startActionLabel = "确认并开始检查",
        metaLeftLabel = "BL 锁定态",
        metaLeftValue = "静默保守核验",
        metaRightLabel = "Root 权限",
        metaRightValue = "静默探测授权",
        subTasks = listOf(
            "核对当前已安装管理器与活跃 Root 方案",
            "静默核验 Bootloader 锁定状态（已解锁即拒绝）",
            "静默检测 DashRoot 自身 Root 授权状态",
        ),
        readyDetail = "即将检查当前管理器、BL 锁定状态及本应用 Root 权限。若检测到 BL 已解锁将直接终止，未获得授权时将弹窗引导授权。",
    ),
    EXTRACT_IMAGES(
        orderLabel = "02",
        title = "提取设备镜像",
        cardBrief = "新建 UpdateImage 目录并提取当前槽镜像至 InitialImage",
        workspaceTag = "InitialImage",
        startActionLabel = "确认并开始提取",
        metaLeftLabel = "输出目录",
        metaLeftValue = "UpdateImage/InitialImage",
        metaRightLabel = "隔离保护",
        metaRightValue = "不改动 FactoryImage",
        subTasks = listOf(
            "在 TempFiles 下建立 UpdateImage 与三级子目录",
            "参考创生构建首次清单提取当前活动槽镜像",
            "校验长度与 SHA-256 回读摘要并落盘清单",
        ),
        readyDetail = "将在 TempFiles/UpdateImage 下创建 InitialImage、UpdatedImage、FinalImage，并提取当前活动槽更新前镜像至 InitialImage，严格隔离主构建备份。",
    ),
    PATCH_INIT_BOOT(
        orderLabel = "03",
        title = "修补引导镜像",
        cardBrief = "使用新版同源 ksud 修补 init_boot 并输出至 UpdatedImage",
        workspaceTag = "UpdatedImage",
        startActionLabel = "确认并开始修补",
        metaLeftLabel = "修补组件",
        metaLeftValue = "新版同源 ksud",
        metaRightLabel = "产物路径",
        metaRightValue = "UpdateImage/UpdatedImage",
        subTasks = listOf(
            "校验新版云端同源 ksud 与目标 LKM 组件匹配",
            "读取 InitialImage/init_boot.img 执行修补",
            "输出修补后镜像至 UpdatedImage 并校验体积上限",
        ),
        readyDetail = "将使用新版对应的同源 ksud 对 InitialImage/init_boot.img 进行修补，产物写入 TempFiles/UpdateImage/UpdatedImage。",
    ),
    ANALYZE_REBUILD(
        orderLabel = "04",
        title = "分析与重建校验",
        cardBrief = "定位描述符归属、核查 boot 非 GKI 并输出双镜像至 FinalImage",
        workspaceTag = "FinalImage",
        startActionLabel = "确认并开始分析",
        metaLeftLabel = "描述符归属",
        metaLeftValue = "vbmeta / vbmeta_system",
        metaRightLabel = "内核核验",
        metaRightValue = "排查 GKI 第三方内核",
        subTasks = listOf(
            "分析 InitialImage 定位 init_boot 哈希描述符归属父分区",
            "核查 boot.img 内核来源，拦截不支持的 GKI 工作模式",
            "重建归属父分区并汇合两个最终镜像至 FinalImage",
        ),
        readyDetail = "将分析 InitialImage 动态判断重建 vbmeta 或 vbmeta_system，同时核查 boot.img 是否携带第三方内核（命中 GKI 模式将直接拒绝），最终输出两个镜像至 FinalImage。",
    ),
    FLASH_IMAGES(
        orderLabel = "05",
        title = "刷入更新镜像",
        cardBrief = "写前复核后将 FinalImage 两个最终镜像写入当前槽",
        workspaceTag = "分区写入",
        startActionLabel = "确认并开始刷入",
        metaLeftLabel = "写入来源",
        metaLeftValue = "FinalImage 双镜像",
        metaRightLabel = "写入策略",
        metaRightValue = "槽位复核 · 原子登记",
        subTasks = listOf(
            "复核当前运行槽未漂移及 FinalImage 清单摘要一致",
            "顺序写入修补后的 init_boot 与重建后的归属 vbmeta",
            "回读核对写入结果并落盘续态构建登记报告",
        ),
        readyDetail = "将对 FinalImage 里的两个最终镜像进行写前复核并写入当前活动槽，同时衔接新版管理器状态。",
    ),
    REBOOT_VERIFY(
        orderLabel = "06",
        title = "重启完成核验",
        cardBrief = "重启后复核运行槽、新版管理器与 Root 能力闭环",
        workspaceTag = "重启验收",
        startActionLabel = "确认并核验状态",
        metaLeftLabel = "验收阶段",
        metaLeftValue = "等待重启后复核",
        metaRightLabel = "闭环标准",
        metaRightValue = "槽位 · 版本 · Root 一致",
        subTasks = listOf(
            "确认重启后仍运行于目标写入槽、未触发自动回退",
            "核验目标管理器版本与官方签名一致",
            "复核续态构建后的 Root 授权与基础能力正常",
        ),
        readyDetail = "重启后需再次打开应用，核对设备和管理器状态。",
    ),
}

internal enum class ContinuityStepPhase {
    READY,
    RUNNING,
    AWAITING_CONFIRM,
    DONE,
    FAILED,
    BLOCKED,
}

/**
 * 全新优化的「续态构建」专属几何徽标（Twin-Arc Relay Mark）：
 * 双阶承续圆弧 + 中心跃升实心节点，单色极简、高辨识度，
 * 与主构建 DashRoot 原标形成「创生 / 续态」双子视觉体系。
 */
@Composable
internal fun ContinuityMarkIcon(
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    badgeStyle: Boolean = true,
    spinning: Boolean = false,
) {
    val palette = P
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val infinite = rememberInfiniteTransition(label = "continuity-mark")
    val spinAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "continuity-mark-spin",
    )
    val bgColor = if (badgeStyle) palette.ink else Color.Transparent
    val fgColor = if (badgeStyle) palette.inverse else palette.ink
    val cornerRadius = (size.value * 0.28f).dp

    Box(
        modifier = modifier
            .size(size)
            .then(
                if (badgeStyle) {
                    Modifier
                        .clip(RoundedCornerShape(cornerRadius))
                        .background(bgColor)
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            Modifier
                .fillMaxSize()
                .padding(if (badgeStyle) (size.value * 0.19f).dp else 2.dp)
                .graphicsLayer {
                    if (spinning && !reducedMotion) rotationZ = spinAngle
                },
        ) {
            val w = this.size.width
            val h = this.size.height
            val minSide = minOf(w, h)
            val strokeW = (minSide * 0.145f).coerceAtLeast(1.6.dp.toPx())
            val inset = strokeW * 0.85f
            val arcSize = Size(w - inset * 2f, h - inset * 2f)
            val arcTopLeft = Offset(inset, inset)

            // 下承弧（既有 Root 基态）
            drawArc(
                color = fgColor.copy(alpha = 0.50f),
                startAngle = 32f,
                sweepAngle = 148f,
                useCenter = false,
                topLeft = arcTopLeft,
                size = arcSize,
                style = Stroke(width = strokeW, cap = StrokeCap.Round),
            )
            // 上续弧（增量承接与跃升）
            drawArc(
                color = fgColor,
                startAngle = 208f,
                sweepAngle = 146f,
                useCenter = false,
                topLeft = arcTopLeft,
                size = arcSize,
                style = Stroke(width = strokeW, cap = StrokeCap.Round),
            )
            // 中心双阶跃升连线 + 节点
            val cx = w * 0.5f
            val cy = h * 0.5f
            val dx = minSide * 0.15f
            val dy = minSide * 0.13f
            drawLine(
                color = fgColor.copy(alpha = 0.82f),
                start = Offset(cx - dx, cy + dy),
                end = Offset(cx + dx, cy - dy),
                strokeWidth = strokeW * 0.82f,
                cap = StrokeCap.Round,
            )
            drawCircle(
                color = fgColor,
                radius = strokeW * 0.82f,
                center = Offset(cx + dx, cy - dy),
            )
            drawCircle(
                color = fgColor.copy(alpha = 0.45f),
                radius = strokeW * 0.58f,
                center = Offset(cx - dx, cy + dy),
            )
        }
    }
}

/**
 * 续态构建专属顶栏（准备页与执行页复用同一结构骨架，参考主构建 BuildHeader）：
 * 左侧专属 ContinuityMarkIcon + 「续态构建」+ 动态融合状态胶囊；
 * 右侧版本跨度/步骤计数；底缘 2.5dp 弹性细轨。
 */
@Composable
internal fun ContinuityHeader(
    badgeLabel: String,
    rightCounter: String,
    progressFraction: Float,
    spinning: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val animatedProgress by animateFloatAsState(
        targetValue = progressFraction.coerceIn(0f, 1f),
        animationSpec = if (reducedMotion) tween(0) else WizardMotion.RailSpring,
        label = "continuity-header-progress",
    )
    val trackColor = P.line
    val fillColor = P.ink

    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            Modifier
                .widthIn(max = 920.dp)
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ContinuityMarkIcon(size = 24.dp, badgeStyle = true, spinning = spinning)
            Text(
                text = "续态构建",
                color = P.ink,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(P.soft)
                    .border(1.dp, P.line, RoundedCornerShape(50))
                    .animateContentSize(animationSpec = WizardMotion.ContentSizeSpring)
                    .padding(horizontal = 10.dp, vertical = 3.dp),
            ) {
                LocalSwap(badgeLabel, alignment = Alignment.Center) { label ->
                    Text(
                        text = label,
                        color = P.sub,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            LocalSwap(
                targetState = rightCounter,
                alignment = Alignment.CenterEnd,
                verticalDrift = 4.dp,
            ) { text ->
                Text(
                    text = text,
                    color = P.sub,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }
        Canvas(
            Modifier
                .widthIn(max = 920.dp)
                .fillMaxWidth()
                .height(2.5.dp)
                .clip(RoundedCornerShape(50)),
        ) {
            val corner = CornerRadius(size.height / 2f, size.height / 2f)
            drawRoundRect(color = trackColor, size = size, cornerRadius = corner)
            val width = size.width * animatedProgress
            if (width > 0f) {
                drawRoundRect(color = fillColor, size = Size(width, size.height), cornerRadius = corner)
            }
        }
    }
}

/**
 * 续态构建「准备页面」：
 * - 最上方参考主构建顶栏，配备全新续态构建徽标；
 * - 中间上方居中大标题 + 版本胶囊，下方 6 张步骤小卡片左右交错（Zig-Zag）排布；
 * - 入场动效：左侧卡片从屏幕右边缘滑入左侧、右侧卡片从屏幕左边缘滑入右侧；
 * - 落位后，按 01→02→03→04→05→06 顺序动态绘出平滑 S 形连线；
 * - 点击「开始续态构建」后由宿主驱动整页向上完全滑出视野，再滑入执行页顶栏与双栏工作台。
 */
@Composable
internal fun ContinuityPrepScreen(
    request: ContinuityLaunchRequest,
    revealReady: Boolean,
    exiting: Boolean,
    onExit: () -> Unit,
    onConfirmStart: () -> Unit,
) {
    val steps = remember { ContinuityStepId.entries }
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val density = LocalDensity.current
    val screenWidthPx = with(density) { LocalConfiguration.current.screenWidthDp.dp.toPx() }

    val titleReveal = remember { Animatable(if (reducedMotion) 1f else 0f) }
    val cardSlides = remember { List(steps.size) { Animatable(if (reducedMotion) 1f else 0f) } }
    val lineProgress = remember { Animatable(if (reducedMotion) (steps.size - 1).toFloat() else 0f) }

    LaunchedEffect(revealReady, reducedMotion) {
        if (!revealReady) return@LaunchedEffect
        if (reducedMotion) {
            titleReveal.snapTo(1f)
            cardSlides.forEach { it.snapTo(1f) }
            lineProgress.snapTo((steps.size - 1).toFloat())
            return@LaunchedEffect
        }
        launch {
            titleReveal.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 360, easing = WizardMotion.EnterEasing),
            )
        }
        // 左右交错对冲滑入（非线性先快后慢，总体更从容舒缓）：偶数卡从右屏缘滑左，奇数卡从左屏缘滑右。
        val staggeredEasing = CubicBezierEasing(0.14f, 0.92f, 0.24f, 1f)
        cardSlides.forEachIndexed { idx, anim ->
            launch {
                delay(90L + idx * 115L)
                anim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = 760,
                        easing = staggeredEasing,
                    ),
                )
            }
        }
        // 卡片大部分顺畅减速落位后，按步骤顺序较慢且丝滑地绘出 01→02→03→04→05→06 动态连线。
        delay(920L)
        lineProgress.animateTo(
            targetValue = (steps.size - 1).toFloat(),
            animationSpec = tween(
                durationMillis = 1320,
                easing = CubicBezierEasing(0.18f, 0.88f, 0.28f, 1f),
            ),
        )
    }

    val versionSpan = "${request.fromVersion} → ${request.toVersion}"

    Column(Modifier.fillMaxSize().background(P.bg)) {
        ContinuityHeader(
            badgeLabel = "流程说明",
            rightCounter = "${request.spec.displayName} · $versionSpan",
            progressFraction = 0f,
        )

        BoxWithConstraints(
            Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            val wide = maxWidth >= 680.dp
            val horizontalPad = if (maxWidth >= 600.dp) 34.dp else 20.dp

            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = horizontalPad, vertical = if (wide) 18.dp else 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // 居中大标题区（M3 Expressive 层次鲜明、不过载）
                Column(
                    Modifier
                        .widthIn(max = 860.dp)
                        .fillMaxWidth()
                        .graphicsLayer {
                            val t = titleReveal.value
                            alpha = t
                            translationY = (1f - t) * 18.dp.toPx()
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(P.soft)
                            .border(1.dp, P.line, RoundedCornerShape(50))
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(P.ink))
                        Text(
                            text = "${request.spec.displayName} · $versionSpan · 共 ${steps.size} 步",
                            color = P.sub,
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp,
                            fontWeight = FontWeight.Medium,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "准备开始续态构建",
                        modifier = Modifier.semantics { heading() },
                        color = P.ink,
                        fontSize = if (wide) 30.sp else 26.sp,
                        lineHeight = if (wide) 36.sp else 32.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.8).sp,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "将在 TempFiles/UpdateImage 隔离目录中按以下 6 步原地更新，每步开始前与完成后均由您确认，不会改动 FactoryImage 原厂备份。",
                        color = P.sub,
                        fontSize = 13.5.sp,
                        lineHeight = 20.sp,
                        textAlign = TextAlign.Center,
                    )
                }

                Spacer(Modifier.height(if (wide) 20.dp else 18.dp))

                // 左右交错小卡片 + 动态步骤顺序连线舞台
                StaggeredStepsConstellation(
                    steps = steps,
                    wide = wide,
                    screenWidthPx = screenWidthPx,
                    cardSlides = cardSlides,
                    lineProgress = lineProgress.value,
                    modifier = Modifier
                        .widthIn(max = 880.dp)
                        .fillMaxWidth(),
                )
            }
        }

        WizardActionBar(
            backLabel = "退出",
            onBack = onExit,
            backEnabled = !exiting,
            nextLabel = "确认",
            onNext = onConfirmStart,
            nextEnabled = !exiting,
            acceptTaps = !exiting,
            busy = false,
            forwardCue = true,
        )
    }
}

@Composable
private fun StaggeredStepsConstellation(
    steps: List<ContinuityStepId>,
    wide: Boolean,
    screenWidthPx: Float,
    cardSlides: List<Animatable<Float, *>>,
    lineProgress: Float,
    modifier: Modifier = Modifier,
) {
    val cardWindowRects = remember { mutableStateMapOf<Int, Rect>() }
    val rootWindowOrigin = remember { androidx.compose.runtime.mutableStateOf(Offset.Zero) }
    val lineColor = P.ink.copy(alpha = if (P == Dark) 0.42f else 0.34f)
    val nodeColor = P.ink
    val cardBg = P.card

    Box(
        modifier.onGloballyPositioned { coords ->
            rootWindowOrigin.value = coords.positionInWindow()
        },
    ) {
        // 底层动态连线画布：按步骤 01→02→03→04→05→06 精确连接每张卡片的真实锚点（窗口坐标系对齐，零父子时序偏移）
        Canvas(Modifier.matchParentSize()) {
            if (lineProgress <= 0.001f) return@Canvas
            val origin = rootWindowOrigin.value
            val strokePx = 1.8.dp.toPx()
            val dotR = 3.4.dp.toPx()
            val ringR = 5.4.dp.toPx()
            val measure = PathMeasure()
            val segmentPath = Path()

            for (i in 0 until steps.lastIndex) {
                val segProgress = (lineProgress - i).coerceIn(0f, 1f)
                if (segProgress <= 0.001f) continue
                val aRaw = cardWindowRects[i] ?: continue
                val bRaw = cardWindowRects[i + 1] ?: continue
                val a = aRaw.translate(-origin.x, -origin.y)
                val b = bRaw.translate(-origin.x, -origin.y)
                val fromLeft = i % 2 == 0

                val start: Offset
                val end: Offset
                val path = Path()

                if (wide) {
                    if (fromLeft) {
                        // 左卡右中点 -> 右卡左中点（横向优雅 S 曲线）
                        start = Offset(a.right + 2.dp.toPx(), a.center.y)
                        end = Offset(b.left - 2.dp.toPx(), b.center.y)
                        val midX = (start.x + end.x) * 0.5f
                        path.moveTo(start.x, start.y)
                        path.cubicTo(midX, start.y, midX, end.y, end.x, end.y)
                    } else {
                        // 右卡左中点 -> 下一行左卡右中点（斜向走廊平滑 S 曲线）
                        start = Offset(a.left - 2.dp.toPx(), a.center.y + 4.dp.toPx())
                        end = Offset(b.right + 2.dp.toPx(), b.center.y - 4.dp.toPx())
                        val midX = (start.x + end.x) * 0.5f
                        val c1x = start.x - (start.x - midX) * 0.72f
                        val c2x = end.x + (midX - end.x) * 0.72f
                        path.moveTo(start.x, start.y)
                        path.cubicTo(c1x, start.y + 18.dp.toPx(), c2x, end.y - 18.dp.toPx(), end.x, end.y)
                    }
                } else {
                    // 竖屏左右错落卡片：底边中心靠内 -> 下卡顶边中心靠内
                    start = Offset(if (fromLeft) a.left + a.width * 0.65f else a.left + a.width * 0.35f, a.bottom + 1.dp.toPx())
                    end = Offset(if (fromLeft) b.left + b.width * 0.35f else b.left + b.width * 0.65f, b.top - 1.dp.toPx())
                    val midY = (start.y + end.y) * 0.5f
                    path.moveTo(start.x, start.y)
                    path.cubicTo(start.x, midY, end.x, midY, end.x, end.y)
                }

                measure.setPath(path, false)
                segmentPath.reset()
                measure.getSegment(0f, measure.length * segProgress, segmentPath, true)
                drawPath(
                    path = segmentPath,
                    color = lineColor,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )

                // 起点与已抵达的终点微节点
                drawCircle(color = cardBg, radius = ringR, center = start)
                drawCircle(color = nodeColor, radius = dotR, center = start)
                if (segProgress >= 0.96f) {
                    val tipAlpha = ((segProgress - 0.96f) / 0.04f).coerceIn(0f, 1f)
                    drawCircle(color = cardBg.copy(alpha = tipAlpha), radius = ringR, center = end)
                    drawCircle(color = nodeColor.copy(alpha = tipAlpha), radius = dotR, center = end)
                }
            }
        }

        if (wide) {
            // 横屏大屏：3 组左右交错阶梯（每组左卡居上、右卡下错 22dp，中间留出 60dp 走廊给动态连线）
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                for (pairIdx in 0 until steps.size step 2) {
                    val leftStep = steps[pairIdx]
                    val rightStep = steps.getOrNull(pairIdx + 1)
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(60.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Box(
                            Modifier
                                .weight(1f)
                                .padding(bottom = 22.dp)
                                .onGloballyPositioned { coords ->
                                    cardWindowRects[pairIdx] = coords.boundsInWindow()
                                },
                        ) {
                            PrepStepMiniCard(
                                step = leftStep,
                                slideProgress = cardSlides[pairIdx].value,
                                slideFromRight = true,
                                screenWidthPx = screenWidthPx,
                            )
                        }
                        Box(
                            Modifier
                                .weight(1f)
                                .padding(top = 22.dp)
                                .onGloballyPositioned { coords ->
                                    if (rightStep != null) {
                                        cardWindowRects[pairIdx + 1] = coords.boundsInWindow()
                                    }
                                },
                        ) {
                            if (rightStep != null) {
                                PrepStepMiniCard(
                                    step = rightStep,
                                    slideProgress = cardSlides[pairIdx + 1].value,
                                    slideFromRight = false,
                                    screenWidthPx = screenWidthPx,
                                )
                            }
                        }
                    }
                }
            }
        } else {
            // 竖屏/窄屏：左右交错缩进卡片，同样实现左卡右进、右卡左进 + 动态 S 连线
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                steps.forEachIndexed { idx, step ->
                    val onLeft = idx % 2 == 0
                    Box(
                        Modifier.fillMaxWidth(),
                        contentAlignment = if (onLeft) Alignment.CenterStart else Alignment.CenterEnd,
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(0.84f)
                                .onGloballyPositioned { coords ->
                                    cardWindowRects[idx] = coords.boundsInWindow()
                                },
                        ) {
                            PrepStepMiniCard(
                                step = step,
                                slideProgress = cardSlides[idx].value,
                                slideFromRight = onLeft,
                                screenWidthPx = screenWidthPx,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PrepStepMiniCard(
    step: ContinuityStepId,
    slideProgress: Float,
    slideFromRight: Boolean,
    screenWidthPx: Float,
) {
    val shape = RoundedCornerShape(20.dp)
    val dark = P == Dark
    // 严格遵守：左侧卡从右屏缘滑到左侧 (+screenWidthPx → 0)，右侧卡从左屏缘滑到右侧 (-screenWidthPx → 0)
    val startOffset = if (slideFromRight) screenWidthPx * 0.94f else -screenWidthPx * 0.94f

    Row(
        Modifier
            .fillMaxWidth()
            .graphicsLayer {
                val p = slideProgress
                translationX = (1f - p) * startOffset
                alpha = (p * 3.8f).coerceIn(0f, 1f)
                val s = 0.96f + 0.04f * p.coerceIn(0f, 1.02f)
                scaleX = s
                scaleY = s
            }
            .shadow(
                elevation = if (dark) 0.dp else 6.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.08f),
                spotColor = Color.Black.copy(alpha = 0.12f),
            )
            .clip(shape)
            .background(P.card)
            .border(1.dp, P.line, shape)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(P.ink),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = step.orderLabel,
                color = P.inverse,
                fontSize = 12.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.Bold,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
        Column(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = step.title,
                    color = P.ink,
                    fontSize = 14.5.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(P.soft)
                        .border(1.dp, P.line, RoundedCornerShape(50))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = step.workspaceTag,
                        color = P.sub,
                        fontSize = 10.sp,
                        lineHeight = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
            Text(
                text = step.cardBrief,
                color = P.sub,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
