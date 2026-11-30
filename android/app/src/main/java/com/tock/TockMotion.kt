package com.tock

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue

/**
 * Centralized Apple-inspired motion tokens and transition specs for Tock.
 *
 * Uses fluid deceleration curves (400-500ms) for screen-level navigation
 * and critically-damped springs for tactile micro-interactions.
 */
object TockMotion {
    const val SCREEN_ENTER_MS = 450
    const val SCREEN_EXIT_MS = 380
    const val MODAL_ENTER_MS = 460
    const val MODAL_EXIT_MS = 380
    const val CONTROL_COLOR_MS = 320

    val AppleEase = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)
    val AppleSheetEase = CubicBezierEasing(0.32f, 0.72f, 0.0f, 1.0f)

    val MicroPressSpring = spring<Float>(
        dampingRatio = 0.88f,
        stiffness = 360f
    )

    val ToggleSpring = spring<Float>(
        dampingRatio = 0.85f,
        stiffness = 320f
    )

    fun horizontalPushTransition(forward: Boolean): ContentTransform {
        val enter = slideInHorizontally(
            animationSpec = tween(SCREEN_ENTER_MS, easing = AppleEase)
        ) { fullWidth ->
            if (forward) fullWidth / 12 else -fullWidth / 12
        } + fadeIn(
            animationSpec = tween(SCREEN_ENTER_MS, easing = AppleEase)
        )

        val exit = slideOutHorizontally(
            animationSpec = tween(SCREEN_EXIT_MS, easing = AppleEase)
        ) { fullWidth ->
            if (forward) -fullWidth / 14 else fullWidth / 14
        } + fadeOut(
            animationSpec = tween(SCREEN_EXIT_MS, easing = AppleEase)
        )

        return ContentTransform(
            targetContentEnter = enter,
            initialContentExit = exit,
            sizeTransform = SizeTransform(clip = false)
        )
    }

    fun verticalSheetTransition(fromBottom: Boolean): ContentTransform {
        val enter = slideInVertically(
            animationSpec = tween(MODAL_ENTER_MS, easing = AppleSheetEase)
        ) { fullHeight ->
            if (fromBottom) fullHeight / 10 else -fullHeight / 10
        } + scaleIn(
            initialScale = 0.985f,
            animationSpec = tween(MODAL_ENTER_MS, easing = AppleSheetEase)
        ) + fadeIn(
            animationSpec = tween(MODAL_ENTER_MS, easing = AppleSheetEase)
        )

        val exit = slideOutVertically(
            animationSpec = tween(MODAL_EXIT_MS, easing = AppleSheetEase)
        ) { fullHeight ->
            if (fromBottom) -fullHeight / 14 else fullHeight / 14
        } + fadeOut(
            animationSpec = tween(MODAL_EXIT_MS, easing = AppleSheetEase)
        )

        return ContentTransform(
            targetContentEnter = enter,
            initialContentExit = exit,
            sizeTransform = SizeTransform(clip = false)
        )
    }

    fun modalPresentationTransition(entering: Boolean): ContentTransform {
        val enter = slideInVertically(
            animationSpec = tween(MODAL_ENTER_MS, easing = AppleSheetEase)
        ) { fullHeight ->
            if (entering) fullHeight / 14 else -fullHeight / 18
        } + scaleIn(
            initialScale = if (entering) 0.97f else 0.985f,
            animationSpec = tween(MODAL_ENTER_MS, easing = AppleSheetEase)
        ) + fadeIn(
            animationSpec = tween(MODAL_ENTER_MS, easing = AppleSheetEase)
        )

        val exit = slideOutVertically(
            animationSpec = tween(MODAL_EXIT_MS, easing = AppleSheetEase)
        ) { fullHeight ->
            if (entering) -fullHeight / 18 else fullHeight / 14
        } + scaleOut(
            targetScale = if (entering) 0.985f else 0.97f,
            animationSpec = tween(MODAL_EXIT_MS, easing = AppleSheetEase)
        ) + fadeOut(
            animationSpec = tween(MODAL_EXIT_MS, easing = AppleSheetEase)
        )

        return ContentTransform(
            targetContentEnter = enter,
            initialContentExit = exit,
            sizeTransform = SizeTransform(clip = false)
        )
    }

    fun gentleScaleFadeTransition(): ContentTransform {
        val enter = fadeIn(
            animationSpec = tween(SCREEN_ENTER_MS, easing = AppleEase)
        ) + scaleIn(
            initialScale = 0.98f,
            animationSpec = tween(SCREEN_ENTER_MS, easing = AppleEase)
        )

        val exit = fadeOut(
            animationSpec = tween(SCREEN_EXIT_MS, easing = AppleEase)
        ) + scaleOut(
            targetScale = 0.99f,
            animationSpec = tween(SCREEN_EXIT_MS, easing = AppleEase)
        )

        return ContentTransform(
            targetContentEnter = enter,
            initialContentExit = exit,
            sizeTransform = SizeTransform(clip = false)
        )
    }
}

/**
 * Returns a [State] for subtle press scale feedback.
 * Read the returned state inside `Modifier.graphicsLayer { ... }` to defer reads to the draw phase.
 */
@Composable
fun rememberTockPressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.96f
): State<Float> {
    val isPressed by interactionSource.collectIsPressedAsState()
    return animateFloatAsState(
        targetValue = if (isPressed) pressedScale else 1f,
        animationSpec = TockMotion.MicroPressSpring,
        label = "tockPressScale"
    )
}
