package de.mm20.launcher2.ui.extensions

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.mm20.launcher2.extensions.ui.CanvasCommand
import de.mm20.launcher2.extensions.ui.UiEasing
import de.mm20.launcher2.extensions.ui.UiNode
import de.mm20.launcher2.extensions.ui.UiStrokeCap
import de.mm20.launcher2.extensions.ui.UiTextAlign
import de.mm20.launcher2.extensions.ui.UiTransition
import kotlin.math.min

internal fun UiTransition.toAnimationSpec() = tween<Float>(
    durationMillis = durationMs,
    easing = when (easing) {
        UiEasing.STANDARD -> FastOutSlowInEasing
        UiEasing.LINEAR -> LinearEasing
        UiEasing.DECELERATE -> LinearOutSlowInEasing
        UiEasing.ACCELERATE -> FastOutLinearInEasing
    },
)

@Composable
internal fun ExtensionCanvasRenderer(
    node: UiNode.CanvasNode,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val textMeasurer = rememberTextMeasurer()

    val parsedPaths = remember(node.commands) {
        val map = HashMap<String, Path>()
        for (cmd in node.commands) {
            if (cmd is CanvasCommand.Path && !map.containsKey(cmd.d)) {
                parseSvgPathSafe(cmd.d)?.let { map[cmd.d] = it }
            }
            val clip = cmd.clip
            if (clip != null && !map.containsKey(clip)) {
                parseSvgPathSafe(clip)?.let { map[clip] = it }
            }
        }
        map
    }

    var started by remember(node.commands, node.animate) {
        mutableStateOf(!node.animate)
    }
    LaunchedEffect(node.commands, node.animate) {
        if (node.animate) started = true
    }
    val targetProgress = if (started) 1f else 0f
    val animProgress by if (node.animate) {
        animateFloatAsState(
            targetValue = targetProgress,
            animationSpec = (node.transition ?: UiTransition()).toAnimationSpec(),
            label = "extCanvasProgress",
        )
    } else {
        remember(targetProgress) { mutableFloatStateOf(targetProgress) }
    }

    val sizedModifier = modifier
        .then(if (node.width != null) Modifier.width(node.width!!.dp) else Modifier.fillMaxWidth())
        .height(node.height.dp)

    Canvas(modifier = sizedModifier) {
        val viewBox = node.viewBox
        val drawContent: DrawScope.() -> Unit = {
            for (cmd in node.commands) {
                val clipPath = cmd.clip?.let { parsedPaths[it] }
                if (clipPath != null) {
                    clipPath(clipPath) {
                        drawCanvasCommand(cmd, parsedPaths, colorScheme, textMeasurer, animProgress)
                    }
                } else {
                    drawCanvasCommand(cmd, parsedPaths, colorScheme, textMeasurer, animProgress)
                }
            }
        }

        if (viewBox != null && size.width > 0f && size.height > 0f) {
            val scaleX = size.width / viewBox.width
            val scaleY = size.height / viewBox.height
            val scale = min(scaleX, scaleY)
            val dx = (size.width - viewBox.width * scale) / 2f - viewBox.minX * scale
            val dy = (size.height - viewBox.height * scale) / 2f - viewBox.minY * scale
            withTransform({
                translate(left = dx, top = dy)
                scale(scaleX = scale, scaleY = scale, pivot = Offset.Zero)
            }) {
                drawContent()
            }
        } else {
            drawContent()
        }
    }
}

private fun DrawScope.drawCanvasCommand(
    cmd: CanvasCommand,
    parsedPaths: Map<String, Path>,
    colorScheme: androidx.compose.material3.ColorScheme,
    textMeasurer: androidx.compose.ui.text.TextMeasurer,
    progress: Float,
) {
    when (cmd) {
        is CanvasCommand.Rect -> {
            val topLeft = Offset(cmd.x, cmd.y)
            val rectSize = Size(cmd.w, cmd.h)
            cmd.fill?.let {
                drawRect(color = it.resolve(colorScheme, cmd.alpha * progress), topLeft = topLeft, size = rectSize)
            }
            cmd.stroke?.let {
                drawRect(
                    color = it.resolve(colorScheme, cmd.alpha * progress),
                    topLeft = topLeft,
                    size = rectSize,
                    style = Stroke(width = cmd.strokeWidth),
                )
            }
        }

        is CanvasCommand.RoundRect -> {
            val topLeft = Offset(cmd.x, cmd.y)
            val rectSize = Size(cmd.w, cmd.h)
            val radius = CornerRadius(cmd.rx, cmd.ry)
            cmd.fill?.let {
                drawRoundRect(
                    color = it.resolve(colorScheme, cmd.alpha * progress),
                    topLeft = topLeft,
                    size = rectSize,
                    cornerRadius = radius,
                )
            }
            cmd.stroke?.let {
                drawRoundRect(
                    color = it.resolve(colorScheme, cmd.alpha * progress),
                    topLeft = topLeft,
                    size = rectSize,
                    cornerRadius = radius,
                    style = Stroke(width = cmd.strokeWidth),
                )
            }
        }

        is CanvasCommand.Circle -> {
            val center = Offset(cmd.cx, cmd.cy)
            cmd.fill?.let {
                drawCircle(
                    color = it.resolve(colorScheme, cmd.alpha * progress),
                    radius = cmd.r,
                    center = center,
                )
            }
            cmd.stroke?.let {
                drawCircle(
                    color = it.resolve(colorScheme, cmd.alpha * progress),
                    radius = cmd.r,
                    center = center,
                    style = Stroke(width = cmd.strokeWidth),
                )
            }
        }

        is CanvasCommand.Arc -> {
            drawArc(
                color = cmd.stroke.resolve(colorScheme, cmd.alpha),
                startAngle = cmd.startAngle,
                sweepAngle = cmd.sweepAngle * progress,
                useCenter = false,
                topLeft = Offset(cmd.x, cmd.y),
                size = Size(cmd.w, cmd.h),
                style = Stroke(width = cmd.strokeWidth, cap = cmd.cap.toComposeCap()),
            )
        }

        is CanvasCommand.Line -> {
            drawLine(
                color = cmd.stroke.resolve(colorScheme, cmd.alpha * progress),
                start = Offset(cmd.x1, cmd.y1),
                end = Offset(cmd.x2, cmd.y2),
                strokeWidth = cmd.strokeWidth,
                cap = cmd.cap.toComposeCap(),
            )
        }

        is CanvasCommand.Path -> {
            val path = parsedPaths[cmd.d] ?: return
            cmd.fill?.let {
                drawPath(
                    path = path,
                    color = it.resolve(colorScheme, cmd.alpha * progress),
                )
            }
            cmd.stroke?.let {
                drawPath(
                    path = path,
                    color = it.resolve(colorScheme, cmd.alpha * progress),
                    style = Stroke(width = cmd.strokeWidth, cap = cmd.cap.toComposeCap()),
                )
            }
        }

        is CanvasCommand.Text -> {
            val layout = textMeasurer.measure(
                text = cmd.value,
                style = TextStyle(
                    color = cmd.color.resolve(colorScheme, cmd.alpha * progress),
                    fontSize = cmd.size.sp,
                ),
            )
            val xOffset = when (cmd.align) {
                UiTextAlign.START -> cmd.x
                UiTextAlign.CENTER -> cmd.x - layout.size.width / 2f
                UiTextAlign.END -> cmd.x - layout.size.width.toFloat()
            }
            drawText(
                textLayoutResult = layout,
                topLeft = Offset(xOffset, cmd.y),
            )
        }
    }
}

private fun UiStrokeCap.toComposeCap(): StrokeCap = when (this) {
    UiStrokeCap.BUTT -> StrokeCap.Butt
    UiStrokeCap.ROUND -> StrokeCap.Round
    UiStrokeCap.SQUARE -> StrokeCap.Square
}

private fun parseSvgPathSafe(d: String): Path? = try {
    PathParser().parsePathString(d).toPath()
} catch (_: Throwable) {
    null
}
