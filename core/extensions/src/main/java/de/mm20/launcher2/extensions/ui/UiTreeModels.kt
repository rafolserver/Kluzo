package de.mm20.launcher2.extensions.ui

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

class UiTreeValidationException(message: String, cause: Throwable? = null) :
    IllegalArgumentException(message, cause)

enum class UiHorizontalAlignment(val wireName: String) {
    START("start"),
    CENTER("center"),
    END("end");

    companion object {
        fun fromWireName(value: String): UiHorizontalAlignment? =
            entries.firstOrNull { it.wireName == value }
    }
}

enum class UiVerticalAlignment(val wireName: String) {
    TOP("top"),
    CENTER("center"),
    BOTTOM("bottom");

    companion object {
        fun fromWireName(value: String): UiVerticalAlignment? =
            entries.firstOrNull { it.wireName == value }
    }
}

enum class UiHorizontalArrangement(val wireName: String) {
    START("start"),
    CENTER("center"),
    END("end"),
    SPACE_BETWEEN("spaceBetween"),
    SPACE_EVENLY("spaceEvenly");

    companion object {
        fun fromWireName(value: String): UiHorizontalArrangement? =
            entries.firstOrNull { it.wireName == value }
    }
}

enum class UiBoxAlignment(val wireName: String) {
    TOP_START("topStart"),
    TOP_CENTER("topCenter"),
    TOP_END("topEnd"),
    CENTER_START("centerStart"),
    CENTER("center"),
    CENTER_END("centerEnd"),
    BOTTOM_START("bottomStart"),
    BOTTOM_CENTER("bottomCenter"),
    BOTTOM_END("bottomEnd");

    companion object {
        fun fromWireName(value: String): UiBoxAlignment? =
            entries.firstOrNull { it.wireName == value }
    }
}

enum class UiTextStyle(val wireName: String) {
    TITLE_LARGE("titleLarge"),
    TITLE_MEDIUM("titleMedium"),
    TITLE_SMALL("titleSmall"),
    BODY_MEDIUM("bodyMedium"),
    BODY_SMALL("bodySmall"),
    LABEL_SMALL("labelSmall"),
    MONO("mono");

    companion object {
        fun fromWireName(value: String): UiTextStyle? =
            entries.firstOrNull { it.wireName == value }
    }
}

enum class UiTextAlign(val wireName: String) {
    START("start"),
    CENTER("center"),
    END("end");

    companion object {
        fun fromWireName(value: String): UiTextAlign? =
            entries.firstOrNull { it.wireName == value }
    }
}

enum class UiStrokeCap(val wireName: String) {
    BUTT("butt"),
    ROUND("round"),
    SQUARE("square");

    companion object {
        fun fromWireName(value: String): UiStrokeCap? =
            entries.firstOrNull { it.wireName == value }
    }
}

enum class UiImeAction(val wireName: String) {
    DONE("done"),
    SEND("send"),
    SEARCH("search"),
    GO("go"),
    NEXT("next");

    companion object {
        fun fromWireName(value: String): UiImeAction? =
            entries.firstOrNull { it.wireName == value }
    }
}

enum class UiEasing(val wireName: String) {
    STANDARD("standard"),
    LINEAR("linear"),
    DECELERATE("decelerate"),
    ACCELERATE("accelerate");

    companion object {
        fun fromWireName(value: String): UiEasing? =
            entries.firstOrNull { it.wireName == value }
    }
}

enum class SemanticColorToken(val wireName: String) {
    PRIMARY("primary"),
    ON_PRIMARY("onPrimary"),
    PRIMARY_CONTAINER("primaryContainer"),
    ON_PRIMARY_CONTAINER("onPrimaryContainer"),
    SECONDARY("secondary"),
    ON_SECONDARY("onSecondary"),
    SECONDARY_CONTAINER("secondaryContainer"),
    ON_SECONDARY_CONTAINER("onSecondaryContainer"),
    TERTIARY("tertiary"),
    ON_TERTIARY("onTertiary"),
    TERTIARY_CONTAINER("tertiaryContainer"),
    ON_TERTIARY_CONTAINER("onTertiaryContainer"),
    SURFACE("surface"),
    SURFACE_VARIANT("surfaceVariant"),
    ON_SURFACE("onSurface"),
    ON_SURFACE_VARIANT("onSurfaceVariant"),
    OUTLINE("outline"),
    OUTLINE_VARIANT("outlineVariant"),
    ERROR("error"),
    ON_ERROR("onError"),
    ERROR_CONTAINER("errorContainer"),
    ON_ERROR_CONTAINER("onErrorContainer"),
    TRANSPARENT("transparent");

    companion object {
        fun fromWireName(value: String): SemanticColorToken? =
            entries.firstOrNull { it.wireName == value }
    }
}

sealed interface UiColorSpec {
    data class Semantic(val token: SemanticColorToken) : UiColorSpec
    data class Hex(val argb: Long) : UiColorSpec
}

data class UiTransition(
    val durationMs: Int = 250,
    val easing: UiEasing = UiEasing.STANDARD,
)

data class UiAction(
    val event: String,
    val payload: JsonElement = JsonObject(emptyMap()),
)

data class CanvasViewBox(
    val minX: Float,
    val minY: Float,
    val width: Float,
    val height: Float,
)

sealed interface CanvasCommand {
    val clip: String?
    val alpha: Float

    data class Rect(
        val x: Float,
        val y: Float,
        val w: Float,
        val h: Float,
        val fill: UiColorSpec? = null,
        val stroke: UiColorSpec? = null,
        val strokeWidth: Float = 1f,
        override val alpha: Float = 1f,
        override val clip: String? = null,
    ) : CanvasCommand

    data class RoundRect(
        val x: Float,
        val y: Float,
        val w: Float,
        val h: Float,
        val rx: Float,
        val ry: Float = rx,
        val fill: UiColorSpec? = null,
        val stroke: UiColorSpec? = null,
        val strokeWidth: Float = 1f,
        override val alpha: Float = 1f,
        override val clip: String? = null,
    ) : CanvasCommand

    data class Circle(
        val cx: Float,
        val cy: Float,
        val r: Float,
        val fill: UiColorSpec? = null,
        val stroke: UiColorSpec? = null,
        val strokeWidth: Float = 1f,
        override val alpha: Float = 1f,
        override val clip: String? = null,
    ) : CanvasCommand

    data class Arc(
        val x: Float,
        val y: Float,
        val w: Float,
        val h: Float,
        val startAngle: Float,
        val sweepAngle: Float,
        val stroke: UiColorSpec,
        val strokeWidth: Float = 2f,
        val cap: UiStrokeCap = UiStrokeCap.ROUND,
        override val alpha: Float = 1f,
        override val clip: String? = null,
    ) : CanvasCommand

    data class Line(
        val x1: Float,
        val y1: Float,
        val x2: Float,
        val y2: Float,
        val stroke: UiColorSpec,
        val strokeWidth: Float = 1f,
        val cap: UiStrokeCap = UiStrokeCap.BUTT,
        override val alpha: Float = 1f,
        override val clip: String? = null,
    ) : CanvasCommand

    data class Path(
        val d: String,
        val fill: UiColorSpec? = null,
        val stroke: UiColorSpec? = null,
        val strokeWidth: Float = 1f,
        val cap: UiStrokeCap = UiStrokeCap.ROUND,
        override val alpha: Float = 1f,
        override val clip: String? = null,
    ) : CanvasCommand

    data class Text(
        val x: Float,
        val y: Float,
        val value: String,
        val size: Float = 12f,
        val color: UiColorSpec = UiColorSpec.Semantic(SemanticColorToken.ON_SURFACE),
        val align: UiTextAlign = UiTextAlign.START,
        override val alpha: Float = 1f,
        override val clip: String? = null,
    ) : CanvasCommand
}

/**
 * Closed set of the 24 declarative UI nodes supported in engineApiVersion 1.
 */
sealed interface UiNode {
    // 1. Layout (7)
    data class ColumnNode(
        val spacing: Float = 0f,
        val padding: Float = 0f,
        val horizontalAlignment: UiHorizontalAlignment = UiHorizontalAlignment.START,
        val weight: Float? = null,
        val children: List<UiNode> = emptyList(),
    ) : UiNode

    data class RowNode(
        val spacing: Float = 0f,
        val padding: Float = 0f,
        val verticalAlignment: UiVerticalAlignment = UiVerticalAlignment.TOP,
        val horizontalArrangement: UiHorizontalArrangement = UiHorizontalArrangement.START,
        val weight: Float? = null,
        val children: List<UiNode> = emptyList(),
    ) : UiNode

    data class BoxNode(
        val padding: Float = 0f,
        val contentAlignment: UiBoxAlignment = UiBoxAlignment.TOP_START,
        val width: Float? = null,
        val height: Float? = null,
        val background: UiColorSpec? = null,
        val cornerRadius: Float = 0f,
        val children: List<UiNode> = emptyList(),
    ) : UiNode

    data class GridNode(
        val columns: Int = 2,
        val spacing: Float = 0f,
        val children: List<UiNode> = emptyList(),
    ) : UiNode

    data class ScrollRowNode(
        val spacing: Float = 0f,
        val children: List<UiNode> = emptyList(),
    ) : UiNode

    data class SpacerNode(
        val width: Float? = null,
        val height: Float? = null,
        val weight: Float? = null,
    ) : UiNode

    data class DividerNode(
        val thickness: Float = 1f,
        val color: UiColorSpec = UiColorSpec.Semantic(SemanticColorToken.OUTLINE_VARIANT),
    ) : UiNode

    // 2. Display (8)
    data class TextNode(
        val value: String,
        val style: UiTextStyle = UiTextStyle.BODY_MEDIUM,
        val color: UiColorSpec? = null,
        val maxLines: Int? = null,
        val align: UiTextAlign = UiTextAlign.START,
        val weight: Float? = null,
    ) : UiNode

    data class IconNode(
        val name: String,
        val size: Float = 24f,
        val tint: UiColorSpec? = null,
    ) : UiNode

    data class BadgeNode(
        val label: String,
        val containerColor: UiColorSpec = UiColorSpec.Semantic(SemanticColorToken.SECONDARY_CONTAINER),
        val contentColor: UiColorSpec = UiColorSpec.Semantic(SemanticColorToken.ON_SECONDARY_CONTAINER),
    ) : UiNode

    data class ChipNode(
        val label: String,
        val selected: Boolean = false,
        val icon: String? = null,
        val onClick: UiAction? = null,
    ) : UiNode

    data class ProgressBarNode(
        val value: Float,
        val color: UiColorSpec = UiColorSpec.Semantic(SemanticColorToken.PRIMARY),
        val trackColor: UiColorSpec = UiColorSpec.Semantic(SemanticColorToken.SURFACE_VARIANT),
        val height: Float = 8f,
        val cornerRadius: Float = 4f,
        val transition: UiTransition? = null,
    ) : UiNode

    data class ProgressRingNode(
        val value: Float,
        val size: Float = 56f,
        val strokeWidth: Float = 6f,
        val color: UiColorSpec = UiColorSpec.Semantic(SemanticColorToken.PRIMARY),
        val trackColor: UiColorSpec = UiColorSpec.Semantic(SemanticColorToken.SURFACE_VARIANT),
        val label: String? = null,
        val transition: UiTransition? = null,
    ) : UiNode

    data class SparklineNode(
        val values: List<Float>,
        val color: UiColorSpec = UiColorSpec.Semantic(SemanticColorToken.PRIMARY),
        val fillAlpha: Float = 0.18f,
        val height: Float = 36f,
        val showDots: Boolean = false,
    ) : UiNode

    data class HeatmapNode(
        val values: List<Float>,
        val columns: Int = 7,
        val cellSize: Float = 12f,
        val gap: Float = 3f,
        val color: UiColorSpec = UiColorSpec.Semantic(SemanticColorToken.PRIMARY),
    ) : UiNode

    // 3. Free drawing (1)
    data class CanvasNode(
        val width: Float? = null,
        val height: Float,
        val viewBox: CanvasViewBox? = null,
        val animate: Boolean = false,
        val transition: UiTransition? = null,
        val commands: List<CanvasCommand> = emptyList(),
    ) : UiNode

    // 4. Interaction (8)
    data class ButtonNode(
        val label: String,
        val icon: String? = null,
        val enabled: Boolean = true,
        val weight: Float? = null,
        val onClick: UiAction,
    ) : UiNode

    data class TonalButtonNode(
        val label: String,
        val icon: String? = null,
        val enabled: Boolean = true,
        val weight: Float? = null,
        val onClick: UiAction,
    ) : UiNode

    data class IconButtonNode(
        val icon: String,
        val contentDescription: String,
        val enabled: Boolean = true,
        val onClick: UiAction,
    ) : UiNode

    data class CheckboxNode(
        val checked: Boolean,
        val label: String? = null,
        val onToggle: UiAction,
    ) : UiNode

    data class SwitchNode(
        val checked: Boolean,
        val label: String? = null,
        val onToggle: UiAction,
    ) : UiNode

    data class SliderNode(
        val value: Float,
        val min: Float = 0f,
        val max: Float = 1f,
        val steps: Int = 0,
        val onChange: UiAction,
    ) : UiNode

    data class TextInputNode(
        val value: String = "",
        val placeholder: String = "",
        val imeAction: UiImeAction = UiImeAction.DONE,
        val onSubmit: UiAction,
    ) : UiNode

    data class ClickableNode(
        val onClick: UiAction,
        val onLongClick: UiAction? = null,
        val child: UiNode,
    ) : UiNode
}
