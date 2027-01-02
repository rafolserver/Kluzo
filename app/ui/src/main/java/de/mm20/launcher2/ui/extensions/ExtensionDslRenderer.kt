package de.mm20.launcher2.ui.extensions

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.mm20.launcher2.extensions.ui.UiAction
import de.mm20.launcher2.extensions.ui.UiBoxAlignment
import de.mm20.launcher2.extensions.ui.UiHorizontalAlignment
import de.mm20.launcher2.extensions.ui.UiHorizontalArrangement
import de.mm20.launcher2.extensions.ui.UiImeAction
import de.mm20.launcher2.extensions.ui.UiNode
import de.mm20.launcher2.extensions.ui.UiTextAlign
import de.mm20.launcher2.extensions.ui.UiTextStyle
import de.mm20.launcher2.extensions.ui.UiVerticalAlignment
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.max

@Composable
internal fun ExtensionDslRenderer(
    extensionId: String,
    node: UiNode,
    onAction: (UiAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    RenderNode(
        extensionId = extensionId,
        node = node,
        onAction = onAction,
        modifier = modifier,
    )
}

@Composable
private fun RenderNode(
    extensionId: String,
    node: UiNode,
    onAction: (UiAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    when (node) {
        is UiNode.ColumnNode -> {
            Column(
                modifier = modifier.padding(node.padding.dp),
                verticalArrangement = if (node.spacing > 0f) Arrangement.spacedBy(node.spacing.dp) else Arrangement.Top,
                horizontalAlignment = node.horizontalAlignment.toCompose(),
            ) {
                for (child in node.children) {
                    val weight = child.extractWeight()
                    val childModifier = if (weight != null) Modifier.weight(weight) else Modifier
                    RenderNode(extensionId, child, onAction, childModifier)
                }
            }
        }

        is UiNode.RowNode -> {
            Row(
                modifier = modifier
                    .fillMaxWidth()
                    .padding(node.padding.dp),
                horizontalArrangement = when {
                    node.horizontalArrangement != UiHorizontalArrangement.START ->
                        node.horizontalArrangement.toCompose()
                    node.spacing > 0f -> Arrangement.spacedBy(node.spacing.dp)
                    else -> Arrangement.Start
                },
                verticalAlignment = node.verticalAlignment.toCompose(),
            ) {
                for (child in node.children) {
                    val weight = child.extractWeight()
                    val childModifier = if (weight != null) Modifier.weight(weight) else Modifier
                    RenderNode(extensionId, child, onAction, childModifier)
                }
            }
        }

        is UiNode.BoxNode -> {
            val shape = RoundedCornerShape(node.cornerRadius.dp)
            val boxModifier = modifier
                .then(if (node.width != null) Modifier.width(node.width!!.dp) else Modifier)
                .then(if (node.height != null) Modifier.height(node.height!!.dp) else Modifier)
                .then(if (node.cornerRadius > 0f) Modifier.clip(shape) else Modifier)
                .then(
                    if (node.background != null) {
                        Modifier.background(node.background!!.resolve(colorScheme), shape)
                    } else {
                        Modifier
                    }
                )
                .padding(node.padding.dp)

            Box(
                modifier = boxModifier,
                contentAlignment = node.contentAlignment.toCompose(),
            ) {
                for (child in node.children) {
                    RenderNode(extensionId, child, onAction)
                }
            }
        }

        is UiNode.GridNode -> {
            val rows = remember(node.children, node.columns) {
                node.children.chunked(node.columns)
            }
            Column(
                modifier = modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(node.spacing.dp),
            ) {
                for (rowItems in rows) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(node.spacing.dp),
                    ) {
                        for (item in rowItems) {
                            Box(modifier = Modifier.weight(1f)) {
                                RenderNode(extensionId, item, onAction)
                            }
                        }
                        repeat(node.columns - rowItems.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        is UiNode.ScrollRowNode -> {
            Row(
                modifier = modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(node.spacing.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (child in node.children) {
                    RenderNode(extensionId, child, onAction)
                }
            }
        }

        is UiNode.SpacerNode -> {
            Spacer(
                modifier = modifier
                    .then(if (node.width != null) Modifier.width(node.width!!.dp) else Modifier)
                    .then(if (node.height != null) Modifier.height(node.height!!.dp) else Modifier)
            )
        }

        is UiNode.DividerNode -> {
            HorizontalDivider(
                modifier = modifier.fillMaxWidth(),
                thickness = node.thickness.dp,
                color = node.color.resolve(colorScheme),
            )
        }

        is UiNode.TextNode -> {
            val style = when (node.style) {
                UiTextStyle.TITLE_LARGE -> MaterialTheme.typography.titleLarge
                UiTextStyle.TITLE_MEDIUM -> MaterialTheme.typography.titleMedium
                UiTextStyle.TITLE_SMALL -> MaterialTheme.typography.titleSmall
                UiTextStyle.BODY_MEDIUM -> MaterialTheme.typography.bodyMedium
                UiTextStyle.BODY_SMALL -> MaterialTheme.typography.bodySmall
                UiTextStyle.LABEL_SMALL -> MaterialTheme.typography.labelSmall
                UiTextStyle.MONO -> MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
            }
            Text(
                text = node.value,
                modifier = modifier,
                style = style,
                color = node.color?.resolve(colorScheme) ?: colorScheme.onSurface,
                maxLines = node.maxLines ?: Int.MAX_VALUE,
                overflow = if (node.maxLines != null) TextOverflow.Ellipsis else TextOverflow.Clip,
                textAlign = when (node.align) {
                    UiTextAlign.START -> TextAlign.Start
                    UiTextAlign.CENTER -> TextAlign.Center
                    UiTextAlign.END -> TextAlign.End
                },
            )
        }

        is UiNode.IconNode -> {
            ExtensionIcon(
                extensionId = extensionId,
                iconRef = node.name,
                size = node.size.dp,
                tint = node.tint?.resolve(colorScheme) ?: colorScheme.onSurface,
                modifier = modifier,
            )
        }

        is UiNode.BadgeNode -> {
            Surface(
                modifier = modifier,
                shape = RoundedCornerShape(999.dp),
                color = node.containerColor.resolve(colorScheme),
                contentColor = node.contentColor.resolve(colorScheme),
            ) {
                Text(
                    text = node.label,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }

        is UiNode.ChipNode -> {
            FilterChip(
                selected = node.selected,
                onClick = { node.onClick?.let(onAction) },
                label = {
                    Text(
                        text = node.label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = if (node.icon != null) {
                    {
                        ExtensionIcon(
                            extensionId = extensionId,
                            iconRef = node.icon!!,
                            size = 18.dp,
                        )
                    }
                } else {
                    null
                },
                enabled = node.onClick != null,
                modifier = modifier,
            )
        }

        is UiNode.ProgressBarNode -> {
            val target = node.value.coerceIn(0f, 1f)
            val animatedValue by if (node.transition != null) {
                animateFloatAsState(
                    targetValue = target,
                    animationSpec = node.transition!!.toAnimationSpec(),
                    label = "extProgressBar",
                )
            } else {
                remember(target) { mutableFloatStateOf(target) }
            }
            val barColor = node.color.resolve(colorScheme)
            val trackColor = node.trackColor.resolve(colorScheme)
            val shape = RoundedCornerShape(node.cornerRadius.dp)
            Box(
                modifier = modifier
                    .fillMaxWidth()
                    .height(node.height.dp)
                    .clip(shape)
                    .background(trackColor),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animatedValue.coerceIn(0f, 1f))
                        .height(node.height.dp)
                        .clip(shape)
                        .background(barColor),
                )
            }
        }

        is UiNode.ProgressRingNode -> {
            val target = node.value.coerceIn(0f, 1f)
            val animatedValue by if (node.transition != null) {
                animateFloatAsState(
                    targetValue = target,
                    animationSpec = node.transition!!.toAnimationSpec(),
                    label = "extProgressRing",
                )
            } else {
                remember(target) { mutableFloatStateOf(target) }
            }
            val ringColor = node.color.resolve(colorScheme)
            val trackColor = node.trackColor.resolve(colorScheme)
            Box(
                modifier = modifier.size(node.size.dp),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val strokePx = node.strokeWidth.dp.toPx()
                    val stroke = Stroke(width = strokePx, cap = StrokeCap.Round)
                    val inset = strokePx / 2f
                    val arcSize = androidx.compose.ui.geometry.Size(
                        width = (size.width - strokePx).coerceAtLeast(0f),
                        height = (size.height - strokePx).coerceAtLeast(0f),
                    )
                    drawArc(
                        color = trackColor,
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = stroke,
                    )
                    drawArc(
                        color = ringColor,
                        startAngle = -90f,
                        sweepAngle = 360f * animatedValue.coerceIn(0f, 1f),
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = stroke,
                    )
                }
                if (!node.label.isNullOrBlank()) {
                    Text(
                        text = node.label!!,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        is UiNode.SparklineNode -> {
            val lineColor = node.color.resolve(colorScheme)
            val fillColor = lineColor.copy(alpha = (lineColor.alpha * node.fillAlpha).coerceIn(0f, 1f))
            Canvas(
                modifier = modifier
                    .fillMaxWidth()
                    .height(node.height.dp),
            ) {
                val values = node.values
                if (values.isEmpty()) return@Canvas
                val minVal = values.minOrNull() ?: 0f
                val maxVal = values.maxOrNull() ?: 1f
                val range = max(maxVal - minVal, 1e-4f)
                val padX = if (node.showDots) 4.dp.toPx() else 1.dp.toPx()
                val padY = if (node.showDots) 4.dp.toPx() else 2.dp.toPx()
                val drawW = (size.width - padX * 2f).coerceAtLeast(1f)
                val drawH = (size.height - padY * 2f).coerceAtLeast(1f)

                val points = values.mapIndexed { idx, v ->
                    val x = if (values.size == 1) {
                        size.width / 2f
                    } else {
                        padX + drawW * (idx.toFloat() / (values.size - 1).toFloat())
                    }
                    val norm = if (maxVal == minVal) {
                        if (v > 0f) 0.5f else 0f
                    } else {
                        ((v - minVal) / range).coerceIn(0f, 1f)
                    }
                    val y = padY + drawH * (1f - norm)
                    Offset(x, y)
                }

                if (points.size >= 2) {
                    val linePath = Path().apply {
                        moveTo(points.first().x, points.first().y)
                        for (i in 1 until points.size) {
                            lineTo(points[i].x, points[i].y)
                        }
                    }
                    if (node.fillAlpha > 0f) {
                        val fillPath = Path().apply {
                            addPath(linePath)
                            lineTo(points.last().x, size.height)
                            lineTo(points.first().x, size.height)
                            close()
                        }
                        drawPath(fillPath, color = fillColor)
                    }
                    drawPath(
                        path = linePath,
                        color = lineColor,
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
                if (node.showDots) {
                    val dotRadius = 2.5.dp.toPx()
                    for (pt in points) {
                        drawCircle(color = lineColor, radius = dotRadius, center = pt)
                    }
                }
            }
        }

        is UiNode.HeatmapNode -> {
            val baseColor = node.color.resolve(colorScheme)
            val emptyColor = colorScheme.surfaceVariant
            val rows = remember(node.values, node.columns) {
                node.values.chunked(node.columns)
            }
            Column(
                modifier = modifier,
                verticalArrangement = Arrangement.spacedBy(node.gap.dp),
            ) {
                for (rowValues in rows) {
                    Row(horizontalArrangement = Arrangement.spacedBy(node.gap.dp)) {
                        for (v in rowValues) {
                            val clamped = v.coerceIn(0f, 1f)
                            val cellColor = if (clamped <= 0f) {
                                emptyColor
                            } else {
                                baseColor.copy(alpha = (0.2f + clamped * 0.8f).coerceIn(0f, 1f))
                            }
                            Box(
                                modifier = Modifier
                                    .size(node.cellSize.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(cellColor),
                            )
                        }
                    }
                }
            }
        }

        is UiNode.CanvasNode -> {
            ExtensionCanvasRenderer(
                node = node,
                modifier = modifier,
            )
        }

        is UiNode.ButtonNode -> {
            Button(
                onClick = { onAction(node.onClick) },
                enabled = node.enabled,
                modifier = modifier,
                contentPadding = if (node.icon != null) {
                    ButtonDefaults.ButtonWithIconContentPadding
                } else {
                    ButtonDefaults.ContentPadding
                },
            ) {
                if (node.icon != null) {
                    ExtensionIcon(
                        extensionId = extensionId,
                        iconRef = node.icon!!,
                        size = ButtonDefaults.IconSize,
                        modifier = Modifier.padding(end = ButtonDefaults.IconSpacing),
                    )
                }
                Text(text = node.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        is UiNode.TonalButtonNode -> {
            FilledTonalButton(
                onClick = { onAction(node.onClick) },
                enabled = node.enabled,
                modifier = modifier,
                contentPadding = if (node.icon != null) {
                    ButtonDefaults.ButtonWithIconContentPadding
                } else {
                    ButtonDefaults.ContentPadding
                },
            ) {
                if (node.icon != null) {
                    ExtensionIcon(
                        extensionId = extensionId,
                        iconRef = node.icon!!,
                        size = ButtonDefaults.IconSize,
                        modifier = Modifier.padding(end = ButtonDefaults.IconSpacing),
                    )
                }
                Text(text = node.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        is UiNode.IconButtonNode -> {
            IconButton(
                onClick = { onAction(node.onClick) },
                enabled = node.enabled,
                modifier = modifier,
            ) {
                ExtensionIcon(
                    extensionId = extensionId,
                    iconRef = node.icon,
                    contentDescription = node.contentDescription,
                )
            }
        }

        is UiNode.CheckboxNode -> {
            Row(
                modifier = modifier,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Checkbox(
                    checked = node.checked,
                    onCheckedChange = { next ->
                        onAction(node.onToggle.withMergedPayload("checked", JsonPrimitive(next)))
                    },
                )
                if (!node.label.isNullOrBlank()) {
                    Text(text = node.label!!, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        is UiNode.SwitchNode -> {
            Row(
                modifier = modifier,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!node.label.isNullOrBlank()) {
                    Text(
                        text = node.label!!,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                Switch(
                    checked = node.checked,
                    onCheckedChange = { next ->
                        onAction(node.onToggle.withMergedPayload("checked", JsonPrimitive(next)))
                    },
                )
            }
        }

        is UiNode.SliderNode -> {
            var sliderValue by remember(node.value) { mutableFloatStateOf(node.value) }
            Slider(
                value = sliderValue,
                onValueChange = { sliderValue = it },
                onValueChangeFinished = {
                    onAction(node.onChange.withMergedPayload("value", JsonPrimitive(sliderValue)))
                },
                valueRange = node.min..node.max,
                steps = node.steps,
                modifier = modifier.fillMaxWidth(),
            )
        }

        is UiNode.TextInputNode -> {
            var textValue by remember(node.value) { mutableStateOf(node.value) }
            OutlinedTextField(
                value = textValue,
                onValueChange = { textValue = it },
                placeholder = if (node.placeholder.isNotEmpty()) {
                    { Text(node.placeholder) }
                } else {
                    null
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    imeAction = when (node.imeAction) {
                        UiImeAction.DONE -> ImeAction.Done
                        UiImeAction.SEND -> ImeAction.Send
                        UiImeAction.SEARCH -> ImeAction.Search
                        UiImeAction.GO -> ImeAction.Go
                        UiImeAction.NEXT -> ImeAction.Next
                    }
                ),
                keyboardActions = KeyboardActions(
                    onAny = {
                        onAction(node.onSubmit.withMergedPayload("value", JsonPrimitive(textValue)))
                    }
                ),
                modifier = modifier.fillMaxWidth(),
            )
        }

        is UiNode.ClickableNode -> {
            Box(
                modifier = modifier.combinedClickable(
                    onClick = { onAction(node.onClick) },
                    onLongClick = node.onLongClick?.let { longAction -> { onAction(longAction) } },
                ),
            ) {
                RenderNode(extensionId, node.child, onAction)
            }
        }
    }
}

private fun UiNode.extractWeight(): Float? = when (this) {
    is UiNode.ColumnNode -> weight
    is UiNode.RowNode -> weight
    is UiNode.SpacerNode -> weight
    is UiNode.TextNode -> weight
    is UiNode.ButtonNode -> weight
    is UiNode.TonalButtonNode -> weight
    else -> null
}

private fun UiAction.withMergedPayload(key: String, value: JsonElement): UiAction {
    val map = when (payload) {
        is JsonObject -> (payload as JsonObject).toMutableMap()
        else -> LinkedHashMap()
    }
    map[key] = value
    return copy(payload = JsonObject(map))
}

private fun UiHorizontalAlignment.toCompose(): Alignment.Horizontal = when (this) {
    UiHorizontalAlignment.START -> Alignment.Start
    UiHorizontalAlignment.CENTER -> Alignment.CenterHorizontally
    UiHorizontalAlignment.END -> Alignment.End
}

private fun UiVerticalAlignment.toCompose(): Alignment.Vertical = when (this) {
    UiVerticalAlignment.TOP -> Alignment.Top
    UiVerticalAlignment.CENTER -> Alignment.CenterVertically
    UiVerticalAlignment.BOTTOM -> Alignment.Bottom
}

private fun UiHorizontalArrangement.toCompose(): Arrangement.Horizontal = when (this) {
    UiHorizontalArrangement.START -> Arrangement.Start
    UiHorizontalArrangement.CENTER -> Arrangement.Center
    UiHorizontalArrangement.END -> Arrangement.End
    UiHorizontalArrangement.SPACE_BETWEEN -> Arrangement.SpaceBetween
    UiHorizontalArrangement.SPACE_EVENLY -> Arrangement.SpaceEvenly
}

private fun UiBoxAlignment.toCompose(): Alignment = when (this) {
    UiBoxAlignment.TOP_START -> Alignment.TopStart
    UiBoxAlignment.TOP_CENTER -> Alignment.TopCenter
    UiBoxAlignment.TOP_END -> Alignment.TopEnd
    UiBoxAlignment.CENTER_START -> Alignment.CenterStart
    UiBoxAlignment.CENTER -> Alignment.Center
    UiBoxAlignment.CENTER_END -> Alignment.CenterEnd
    UiBoxAlignment.BOTTOM_START -> Alignment.BottomStart
    UiBoxAlignment.BOTTOM_CENTER -> Alignment.BottomCenter
    UiBoxAlignment.BOTTOM_END -> Alignment.BottomEnd
}
