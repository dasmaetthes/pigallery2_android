package com.example.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * Subtle, sparkle-free Compose highlight indication that replaces Android 12+'s framework
 * [android.graphics.drawable.RippleDrawable] noise shader with a gentle, fast alpha state-layer
 * fade (no expanding hard-edged circles and no pixelated sparkle artifacts).
 */
data class SmoothRippleIndication(
    val bounded: Boolean = true,
    val radius: Dp = Dp.Unspecified,
    val color: Color = Color.Unspecified,
    val cornerRadius: Dp = 0.dp
) : IndicationNodeFactory {

    override fun create(interactionSource: InteractionSource): DelegatableNode {
        return SmoothRippleNode(
            interactionSource = interactionSource,
            bounded = bounded,
            color = color,
            cornerRadius = cornerRadius
        )
    }
}

private class SmoothRippleNode(
    private val interactionSource: InteractionSource,
    private val bounded: Boolean,
    private val color: Color,
    private val cornerRadius: Dp
) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {

    private val overlayAlpha = Animatable(0f)
    private var pressCount = 0
    private var hoverCount = 0
    private var focusCount = 0
    private var dragCount = 0

    override fun onAttach() {
        coroutineScope.launch {
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        pressCount++
                        updateOverlay(entering = true)
                    }
                    is PressInteraction.Release, is PressInteraction.Cancel -> {
                        pressCount = (pressCount - 1).coerceAtLeast(0)
                        updateOverlay(entering = false)
                    }
                    is HoverInteraction.Enter -> {
                        hoverCount++
                        updateOverlay(entering = true)
                    }
                    is HoverInteraction.Exit -> {
                        hoverCount = (hoverCount - 1).coerceAtLeast(0)
                        updateOverlay(entering = false)
                    }
                    is FocusInteraction.Focus -> {
                        focusCount++
                        updateOverlay(entering = true)
                    }
                    is FocusInteraction.Unfocus -> {
                        focusCount = (focusCount - 1).coerceAtLeast(0)
                        updateOverlay(entering = false)
                    }
                    is DragInteraction.Start -> {
                        dragCount++
                        updateOverlay(entering = true)
                    }
                    is DragInteraction.Stop, is DragInteraction.Cancel -> {
                        dragCount = (dragCount - 1).coerceAtLeast(0)
                        updateOverlay(entering = false)
                    }
                }
            }
        }
    }

    override fun onDetach() {
        pressCount = 0
        hoverCount = 0
        focusCount = 0
        dragCount = 0
    }

    private fun updateOverlay(entering: Boolean) {
        val targetAlpha = when {
            pressCount > 0 -> PRESSED_ALPHA
            dragCount > 0 -> DRAGGED_ALPHA
            hoverCount > 0 -> HOVERED_ALPHA
            focusCount > 0 -> FOCUSED_ALPHA
            else -> 0f
        }
        val durationMs = if (entering) ENTER_DURATION_MS else EXIT_DURATION_MS
        coroutineScope.launch {
            overlayAlpha.animateTo(
                targetValue = targetAlpha,
                animationSpec = tween(durationMillis = durationMs, easing = FastOutSlowInEasing)
            )
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()

        val alpha = overlayAlpha.value
        if (alpha <= 0.001f) return

        val resolvedColor = if (color != Color.Unspecified) {
            color
        } else {
            currentValueOf(LocalContentColor)
        }

        val drawHighlight: DrawScope.() -> Unit = {
            drawRect(color = resolvedColor.copy(alpha = alpha))
        }

        if (bounded) {
            val cornerPx = cornerRadius.toPx()
            if (cornerPx > 0f) {
                val clip = Path().apply {
                    addRoundRect(
                        RoundRect(
                            rect = Rect(Offset.Zero, size),
                            cornerRadius = CornerRadius(cornerPx, cornerPx)
                        )
                    )
                }
                clipPath(clip) {
                    drawHighlight()
                }
            } else {
                clipRect {
                    drawHighlight()
                }
            }
        } else {
            drawHighlight()
        }
    }

    private companion object {
        const val PRESSED_ALPHA = 0.06f
        const val HOVERED_ALPHA = 0.04f
        const val FOCUSED_ALPHA = 0.04f
        const val DRAGGED_ALPHA = 0.08f
        const val ENTER_DURATION_MS = 55
        const val EXIT_DURATION_MS = 120
    }
}
