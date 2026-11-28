package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.sin

@Composable
internal fun DashRootBottomNavigation(
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    dark: Boolean,
    pagePosition: () -> Float,
) {
    val palette = P
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1f else -1f
    Column(
        Modifier.fillMaxWidth().background(palette.card).navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        HorizontalDivider(color = palette.line)
        BoxWithConstraints(Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(horizontal = 12.dp)) {
            val tabWidth = maxWidth / destinations.size
            val indicatorWidth = minOf(58.dp, tabWidth * .84f)
            // 液态横向拉伸胶囊滑块：跨页移动中途横向舒展，落位回弹。
            Box(
                Modifier.padding(top = 5.dp).size(indicatorWidth, 32.dp).graphicsLayer {
                    val slot = tabWidth.toPx()
                    val position = pagePosition().coerceIn(0f, destinations.lastIndex.toFloat())
                    val travel = position - floor(position)
                    val stretch = if (reducedMotion) 0f else sin(travel * PI).toFloat()
                    translationX = (slot * position + (slot - size.width) / 2) * direction
                    scaleX = 1f + 0.30f * stretch
                    scaleY = 1f - 0.08f * stretch
                }
                    .background(palette.soft, RoundedCornerShape(14.dp)),
            )
            Row(Modifier.fillMaxWidth().selectableGroup()) {
                destinations.forEachIndexed { index, destination ->
                    val selected = index == selectedIndex
                    val interaction = remember { MutableInteractionSource() }
                    val pressed by interaction.collectIsPressedAsState()
                    val pressScale by animateFloatAsState(
                        targetValue = if (pressed && !reducedMotion) 0.90f else 1f,
                        animationSpec = WizardMotion.PressSpring,
                        label = "bottom-tab-press-$index",
                    )
                    val iconScale by animateFloatAsState(
                        targetValue = if (selected && !reducedMotion) 1.14f else 1f,
                        animationSpec = WizardMotion.PressSpring,
                        label = "bottom-icon-scale-$index",
                    )
                    val iconLift by animateFloatAsState(
                        targetValue = if (selected && !reducedMotion) -2f else 0f,
                        animationSpec = WizardMotion.PressSpring,
                        label = "bottom-icon-lift-$index",
                    )
                    val iconAlpha by animateFloatAsState(
                        targetValue = if (selected) 1f else .64f,
                        animationSpec = tween(WizardMotion.LocalSwapMillis),
                        label = "bottom-icon-alpha-$index",
                    )
                    val labelColor by animateColorAsState(
                        targetValue = if (selected) palette.ink else palette.sub,
                        animationSpec = tween(WizardMotion.LocalSwapMillis),
                        label = "bottom-label-color-$index",
                    )
                    Column(
                        Modifier.weight(1f).heightIn(min = 60.dp)
                            .selectable(selected, interactionSource = interaction, indication = null, role = Role.Tab) {
                                onSelect(index)
                            }
                            .graphicsLayer {
                                scaleX = pressScale
                                scaleY = pressScale
                                alpha = if (pressed) .74f else 1f
                            }
                            .padding(top = 9.dp, bottom = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        AssetIcon(
                            if (dark) destination.darkIcon else destination.lightIcon,
                            null,
                            Modifier.size(23.dp).graphicsLayer {
                                scaleX = iconScale
                                scaleY = iconScale
                                translationY = iconLift.dp.toPx()
                                alpha = iconAlpha
                            },
                        )
                        Text(
                            destination.label,
                            color = labelColor,
                            fontSize = 12.sp, lineHeight = 15.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}
