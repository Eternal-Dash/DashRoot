package com.dashroot.ui

import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val ABOUT_REPO_URL = "https://github.com/Eternal-Dash/DashRoot"
private const val ABOUT_LICENSE_URL = "https://www.gnu.org/licenses/gpl-3.0.html"

private data class AboutPillar(val index: String, val title: String, val detail: String)

private val aboutPillars = listOf(
    AboutPillar("01", "写前整份备份", "写入前强制将流程前分区导出至 FactoryImage，随时可一键还原。"),
    AboutPillar("02", "槽位与指纹锁定", "全程绑定起始 A/B 运行槽与系统指纹，切槽或异常立即中止。"),
    AboutPillar("03", "写后双重校验", "每次 dd fsync 后强制比对字节数与 SHA-256，杜绝静默损坏。"),
    AboutPillar("04", "透明开源溯源", "AVB 重签由纯 Kotlin 独立复刻，上游发布件逐字节原样调用。"),
)

/**
 * 旗舰单色「关于 DashRoot」页：
 *
 * 顶部深色精密工业感品牌陈列卡（支持点击徽标触发脉冲波纹彩蛋）+
 * 两阶段验证矩阵 + 四项安全架构卡 + 当前设备实时环境参数 + 一键复制诊断摘要与外链入口。
 */
@Composable
internal fun AboutDashRootScreen(
    device: DetectedDevice,
    onOpenCredits: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val isDark = P.bg.red < 0.5f

    var copied by remember { mutableStateOf(false) }
    var emblemTapCount by remember { mutableIntStateOf(0) }
    val pulseRing = remember { Animatable(1f) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(2200)
            copied = false
        }
    }

    fun openExternal(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(context, "没有可用的浏览器，暂时打不开链接。", Toast.LENGTH_SHORT).show()
        }
    }

    fun copyDiagnostics() {
        val summary = buildString {
            append("DashRoot v").append(BuildConfig.VERSION_NAME)
            append(" (Build ").append(BuildConfig.VERSION_CODE).append(")\n")
            append("设备：").append(device.name).append(" (").append(device.model).append(")\n")
            append("系统：").append(device.system).append('\n')
            append("运行槽：").append(device.runningSlot?.label?.let { "${it} 槽" } ?: "未确认").append('\n')
            append("工作目录：").append(WorkspacePaths.root().absolutePath)
        }
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("DashRoot 诊断摘要", summary))
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        copied = true
    }

    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1. 深色精密品牌陈列主卡（含可交互徽标冲击波）
        AboutHeroShowcase(
            reducedMotion = reducedMotion,
            isDark = isDark,
            pulseRing = pulseRing,
            tapCount = emblemTapCount,
            onTapEmblem = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                emblemTapCount++
                if (!reducedMotion) {
                    scope.launch {
                        pulseRing.snapTo(0f)
                        pulseRing.animateTo(1f, tween(780, easing = WizardMotion.EnterEasing))
                    }
                }
            },
            modifier = Modifier.cascadeEnter(0, travelDp = 16.dp),
        )

        // 2. 两阶段流程与机型验证矩阵卡
        AboutStageMatrixCard(Modifier.cascadeEnter(1))

        // 3. 四项安全架构支柱（横屏 2×2 / 窄屏 1 列）
        BoxWithConstraints(Modifier.fillMaxWidth().cascadeEnter(2)) {
            if (maxWidth >= 560.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AboutPillarCard(aboutPillars[0], Modifier.weight(1f).fillMaxHeight())
                        AboutPillarCard(aboutPillars[1], Modifier.weight(1f).fillMaxHeight())
                    }
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AboutPillarCard(aboutPillars[2], Modifier.weight(1f).fillMaxHeight())
                        AboutPillarCard(aboutPillars[3], Modifier.weight(1f).fillMaxHeight())
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    aboutPillars.forEach { AboutPillarCard(it, Modifier.fillMaxWidth()) }
                }
            }
        }

        // 4. 运行环境与构建规格卡 + 快捷操作入口（横屏双栏 / 窄屏纵排）
        BoxWithConstraints(Modifier.fillMaxWidth().cascadeEnter(3)) {
            if (maxWidth >= 720.dp) {
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AboutSpecsCard(device, Modifier.weight(1.08f).fillMaxHeight())
                    AboutActionsCard(
                        copied = copied,
                        onCopyDiagnostics = ::copyDiagnostics,
                        onOpenCredits = onOpenCredits,
                        onOpenRepo = { openExternal(ABOUT_REPO_URL) },
                        onOpenLicense = { openExternal(ABOUT_LICENSE_URL) },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    AboutSpecsCard(device, Modifier.fillMaxWidth())
                    AboutActionsCard(
                        copied = copied,
                        onCopyDiagnostics = ::copyDiagnostics,
                        onOpenCredits = onOpenCredits,
                        onOpenRepo = { openExternal(ABOUT_REPO_URL) },
                        onOpenLicense = { openExternal(ABOUT_LICENSE_URL) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        // 5. 极简署名尾注
        Text(
            ProjectCredits.ABOUT_FOOTER_LINE,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp),
            color = P.sub.copy(alpha = 0.72f),
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

@Composable
private fun AboutHeroShowcase(
    reducedMotion: Boolean,
    isDark: Boolean,
    pulseRing: Animatable<Float, *>,
    tapCount: Int,
    onTapEmblem: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val orbitState = if (!reducedMotion) {
        val inf = rememberInfiniteTransition(label = "about-orbit")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(26_000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "about-orbit-deg",
        )
    } else null

    val emblemSource = remember { MutableInteractionSource() }
    val emblemPressed by emblemSource.collectIsPressedAsState()
    val emblemScale by animateFloatAsState(
        targetValue = if (emblemPressed && !reducedMotion) 0.90f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "about-emblem-scale",
    )

    val inverse = P.inverse
    val shape = RoundedCornerShape(28.dp)
    Box(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(P.ink),
    ) {
        // 精密轨道背景 + 点击徽标时的扩散波纹（纯绘制层读取，零重组）。
        Canvas(Modifier.matchParentSize()) {
            val orbit = orbitState?.value ?: 0f
            val pivot = Offset(size.width * 0.84f, size.height * 0.52f)
            val thin = Stroke(width = 1.dp.toPx())
            val arcStroke = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round)
            val r1 = 68.dp.toPx()
            val r2 = 114.dp.toPx()
            val r3 = 168.dp.toPx()
            drawCircle(inverse.copy(alpha = 0.06f), r1, pivot, style = thin)
            drawCircle(inverse.copy(alpha = 0.045f), r2, pivot, style = thin)
            drawCircle(inverse.copy(alpha = 0.028f), r3, pivot, style = thin)
            drawArc(
                color = inverse.copy(alpha = 0.16f),
                startAngle = orbit,
                sweepAngle = 78f,
                useCenter = false,
                topLeft = Offset(pivot.x - r2, pivot.y - r2),
                size = Size(r2 * 2f, r2 * 2f),
                style = arcStroke,
            )
            drawArc(
                color = inverse.copy(alpha = 0.11f),
                startAngle = -orbit * 0.65f + 190f,
                sweepAngle = 56f,
                useCenter = false,
                topLeft = Offset(pivot.x - r3, pivot.y - r3),
                size = Size(r3 * 2f, r3 * 2f),
                style = arcStroke,
            )
            val shock = pulseRing.value
            if (shock in 0.01f..0.99f) {
                val origin = Offset(62.dp.toPx(), 62.dp.toPx())
                drawCircle(
                    color = inverse.copy(alpha = (1f - shock) * 0.42f),
                    radius = 34.dp.toPx() + size.maxDimension * 0.58f * shock,
                    center = origin,
                    style = Stroke(width = 1.8.dp.toPx()),
                )
            }
        }

        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 26.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(
                    Modifier
                        .size(62.dp)
                        .graphicsLayer { scaleX = emblemScale; scaleY = emblemScale }
                        .clip(RoundedCornerShape(18.dp))
                        .background(inverse.copy(alpha = 0.12f))
                        .border(1.dp, inverse.copy(alpha = 0.18f), RoundedCornerShape(18.dp))
                        .clickable(interactionSource = emblemSource, indication = null, role = Role.Button, onClick = onTapEmblem),
                    contentAlignment = Alignment.Center,
                ) {
                    AssetIcon(
                        if (isDark) R.drawable.ic_brand_light else R.drawable.ic_brand_dark,
                        "DashRoot 徽标",
                        Modifier.size(36.dp),
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            "DashRoot",
                            modifier = Modifier.semantics { heading() },
                            color = inverse,
                            fontSize = 30.sp,
                            lineHeight = 35.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.8).sp,
                        )
                        Box(
                            Modifier
                                .clip(CircleShape)
                                .background(inverse.copy(alpha = 0.14f))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(
                                "v${BuildConfig.VERSION_NAME}",
                                color = inverse,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                        }
                    }
                    Text(
                        "面向拯救者 Y700 四代原厂系统及部分移植 ROM 的可验证 Root 编排工具",
                        color = inverse.copy(alpha = 0.78f),
                        fontSize = 13.5.sp,
                        lineHeight = 20.sp,
                    )
                }
            }

            // 精炼规格徽章条
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HeroSpecChip("Build ${BuildConfig.VERSION_CODE}")
                HeroSpecChip("TB322FC")
                HeroSpecChip("GPL-3.0")
                if (tapCount > 0) {
                    HeroSpecChip("165Hz 满帧就绪")
                }
            }
        }
    }
}

@Composable
private fun HeroSpecChip(text: String) {
    Box(
        Modifier
            .clip(CircleShape)
            .background(P.inverse.copy(alpha = 0.11f))
            .border(1.dp, P.inverse.copy(alpha = 0.14f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text,
            color = P.inverse.copy(alpha = 0.90f),
            fontSize = 11.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.Medium,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

@Composable
private fun AboutStageMatrixCard(modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(P.card)
            .border(1.dp, P.line, shape)
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("自适应构建模型", color = P.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text("支持单阶段直通与标准两阶段，并可选开启 KPatch-Next (KPM) 链式重签与模块安装。", color = P.sub, fontSize = 12.5.sp)
            }
        }

        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 560.dp) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StagePillBlock("STAGE 01", "备份与信任链准备", "提取 6 份原厂分区；非原生 AOSP 固件先换钥重签并重启", Modifier.weight(1f))
                    StagePillBlock("STAGE 02 / 直通", "修补、KPM 与固化", "修补 init_boot → 可选 KPM 链式重签与装模块 → 写入最终镜像", Modifier.weight(1f))
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StagePillBlock("STAGE 01", "备份与信任链准备", "提取 6 份原厂分区；非原生 AOSP 固件先换钥重签并重启", Modifier.fillMaxWidth())
                    StagePillBlock("STAGE 02 / 直通", "修补、KPM 与固化", "修补 init_boot → 可选 KPM 链式重签与装模块 → 写入最终镜像", Modifier.fillMaxWidth())
                }
            }
        }

        HorizontalDivider(color = P.line)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VerificationBadge("原厂 A15 / A16 / A17", "43499 · 98260 自适应路线", verified = true, Modifier.weight(1f))
            VerificationBadge("部分第三方移植 ROM", "Re98260 · 内核 Profile 核验", verified = true, Modifier.weight(1f))
        }
    }
}

@Composable
private fun StagePillBlock(code: String, title: String, desc: String, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(P.soft)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(code, color = P.sub, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
        Text(title, color = P.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text(desc, color = P.sub, fontSize = 12.sp, lineHeight = 18.sp)
    }
}

@Composable
private fun VerificationBadge(version: String, status: String, verified: Boolean, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (verified) P.ink else P.soft)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(if (verified) P.inverse else P.sub),
        )
        Column(Modifier.weight(1f)) {
            Text(
                version,
                color = if (verified) P.inverse else P.ink,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                style = TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                status,
                color = if (verified) P.inverse.copy(alpha = 0.74f) else P.sub,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AboutPillarCard(pillar: AboutPillar, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier
            .clip(shape)
            .background(P.card)
            .border(1.dp, P.line, shape)
            .padding(horizontal = 18.dp, vertical = 15.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(P.soft)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(
                    pillar.index,
                    color = P.ink,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
            Text(pillar.title, color = P.ink, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(pillar.detail, color = P.sub, fontSize = 12.5.sp, lineHeight = 19.sp)
    }
}

@Composable
private fun AboutSpecsCard(device: DetectedDevice, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier
            .clip(shape)
            .background(P.card)
            .border(1.dp, P.line, shape)
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("环境与构建信息", color = P.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(2.dp))
        AboutSpecRow("应用版本", "v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})")
        HorizontalDivider(color = P.line)
        AboutSpecRow("原厂系统", "ZUXOS Android 15 / 16 / 17（43499 · 98260）")
        HorizontalDivider(color = P.line)
        AboutSpecRow("移植 ROM", "部分已收录 Re98260 Profile 的 Y700 四代移植包")
        HorizontalDivider(color = P.line)
        AboutSpecRow("当前设备", "${device.name} · ${device.model}")
        HorizontalDivider(color = P.line)
        AboutSpecRow("系统与槽位", "${device.system} · ${device.runningSlot?.label?.let { "${it} 槽" } ?: "槽位待确认"}")
        HorizontalDivider(color = P.line)
        AboutSpecRow("工作目录", WorkspacePaths.root().absolutePath)
        HorizontalDivider(color = P.line)
        AboutSpecRow("开发与维护", ProjectCredits.PRIMARY_AUTHOR)
        HorizontalDivider(color = P.line)
        AboutSpecRow("支线与协作", "${ProjectCredits.BRANCH_AND_MAIN_MAINTAINER}（${ProjectCredits.BRANCH_ROLE_SHORT}）")
        HorizontalDivider(color = P.line)
        AboutSpecRow("构想发起", ProjectCredits.CONCEPT_ORIGINATOR)
        HorizontalDivider(color = P.line)
        Text(
            "部分非正式版可能兼容，但尚未经过充分验证，实际兼容性以设备环境检测结果为参考，检测通过不代表运行结果得到保证。",
            color = P.sub,
            fontSize = 11.sp,
            lineHeight = 16.sp,
        )
    }
}

@Composable
private fun AboutSpecRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = P.sub, fontSize = 12.5.sp, modifier = Modifier.width(72.dp))
        Text(
            value,
            color = P.ink,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
            style = TextStyle(fontFeatureSettings = "tnum"),
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun AboutActionsCard(
    copied: Boolean,
    onCopyDiagnostics: () -> Unit,
    onOpenCredits: () -> Unit,
    onOpenRepo: () -> Unit,
    onOpenLicense: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(22.dp)
    val copyBg by animateColorAsState(
        targetValue = if (copied) P.ink else P.soft,
        animationSpec = tween(200),
        label = "copy-bg",
    )
    val copyFg by animateColorAsState(
        targetValue = if (copied) P.inverse else P.ink,
        animationSpec = tween(200),
        label = "copy-fg",
    )
    Column(
        modifier
            .clip(shape)
            .background(P.card)
            .border(1.dp, P.line, shape)
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Text("项目与实用入口", color = P.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(2.dp))
        AboutActionRow(
            title = if (copied) "✓ 已复制诊断摘要" else "复制版本与设备摘要",
            subtitle = "便于反馈问题或核对当前槽位环境",
            bg = copyBg,
            fg = copyFg,
            subFg = if (copied) P.inverse.copy(alpha = 0.74f) else P.sub,
            external = false,
            inverted = copied,
            onClick = onCopyDiagnostics,
        )
        AboutActionRow(
            title = "致谢与上游溯源",
            subtitle = "查看完整开源星图与仓库引用",
            bg = P.soft,
            fg = P.ink,
            subFg = P.sub,
            external = false,
            onClick = onOpenCredits,
        )
        AboutActionRow(
            title = "GitHub 开源仓库",
            subtitle = "github.com/Eternal-Dash/DashRoot",
            bg = P.soft,
            fg = P.ink,
            subFg = P.sub,
            external = true,
            onClick = onOpenRepo,
        )
        AboutActionRow(
            title = "GNU GPL-3.0 许可协议",
            subtitle = "查看自由软件分发与源码条款",
            bg = P.soft,
            fg = P.ink,
            subFg = P.sub,
            external = true,
            onClick = onOpenLicense,
        )
    }
}

@Composable
private fun AboutActionRow(
    title: String,
    subtitle: String,
    bg: androidx.compose.ui.graphics.Color,
    fg: androidx.compose.ui.graphics.Color,
    subFg: androidx.compose.ui.graphics.Color,
    external: Boolean,
    inverted: Boolean = false,
    onClick: () -> Unit,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val isDark = P.bg.red < 0.5f
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.978f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "about-act-scale",
    )
    val nudge by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 4f else 0f,
        animationSpec = WizardMotion.PressSpring,
        label = "about-act-nudge",
    )
    val useLightIcon = if (inverted) !isDark else isDark
    val icon = when {
        external && useLightIcon -> R.drawable.ic_arrow_out_dark
        external -> R.drawable.ic_arrow_out_light
        useLightIcon -> R.drawable.ic_forward_dark
        else -> R.drawable.ic_forward_light
    }
    Row(
        Modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            LocalSwap(title) { t ->
                Text(t, color = fg, fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
            }
            Text(subtitle, color = subFg, fontSize = 11.5.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        AssetIcon(icon, null, Modifier.size(15.dp).graphicsLayer { translationX = nudge.dp.toPx() })
    }
}
