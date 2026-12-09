package com.saltnote.ui.theme

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.ui.Alignment

object SaltMotion {
    const val PanelDurationMs: Int = 240
    const val RecedeDurationMs: Int = 420
    const val EnergySweepMs: Int = 2600
    const val EnergyBreathMs: Int = 1800
    const val QuickToggleMs: Int = 180

    val StandardEasing: Easing = FastOutSlowInEasing
    val EmphasizedDecelerate: Easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)

    fun panelEnter(expandFrom: Alignment.Horizontal): EnterTransition =
        expandHorizontally(
            animationSpec = tween(PanelDurationMs, easing = EmphasizedDecelerate),
            expandFrom = expandFrom,
        ) + fadeIn(animationSpec = tween(QuickToggleMs, easing = StandardEasing))

    fun panelExit(shrinkTowards: Alignment.Horizontal): ExitTransition =
        shrinkHorizontally(
            animationSpec = tween(PanelDurationMs, easing = StandardEasing),
            shrinkTowards = shrinkTowards,
        ) + fadeOut(animationSpec = tween(QuickToggleMs, easing = StandardEasing))

    fun floatingPanelEnter(fromEdge: Alignment.Horizontal): EnterTransition =
        slideInHorizontally(animationSpec = tween(PanelDurationMs, easing = EmphasizedDecelerate)) {
            if (fromEdge == Alignment.Start) -it else it
        } + fadeIn(animationSpec = tween(QuickToggleMs, easing = StandardEasing))

    fun floatingPanelExit(towardsEdge: Alignment.Horizontal): ExitTransition =
        slideOutHorizontally(animationSpec = tween(PanelDurationMs, easing = StandardEasing)) {
            if (towardsEdge == Alignment.Start) -it else it
        } + fadeOut(animationSpec = tween(QuickToggleMs, easing = StandardEasing))

    fun floatingStubEnter(): EnterTransition =
        fadeIn(animationSpec = tween(QuickToggleMs, delayMillis = 90, easing = StandardEasing)) + scaleIn(
            initialScale = 0.88f,
            animationSpec = tween(PanelDurationMs, delayMillis = 70, easing = EmphasizedDecelerate),
        )

    fun floatingStubExit(): ExitTransition =
        fadeOut(animationSpec = tween(120, easing = StandardEasing)) + scaleOut(
            targetScale = 0.88f,
            animationSpec = tween(140, easing = StandardEasing),
        )
}
