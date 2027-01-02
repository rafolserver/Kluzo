package de.mm20.launcher2.extensions.ui

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

object UiTreeValidator {
    const val MAX_DEPTH = 12
    const val MAX_NODES = 250
    const val MAX_CANVAS_COMMANDS = 128
    const val MAX_SVG_PATH_LENGTH = 8_192
    const val MAX_SERIES_POINTS = 120
    const val MAX_HEATMAP_CELLS = 366
    const val MAX_TEXT_LENGTH = 2_000
    const val MAX_DIMENSION = 2_000f
    const val MAX_TRANSITION_MS = 2_000
    const val MAX_GRID_COLUMNS = 12
    const val MAX_SLIDER_STEPS = 200
    const val MAX_EVENT_NAME_LENGTH = 64

    const val ASSET_PREFIX = "asset:"

    private val MATERIAL_ICON_REGEX = Regex("^[a-z0-9_]{1,64}$")
    private val ASSET_SVG_REGEX = Regex("^[a-zA-Z0-9._-]+\\.svg$")
    private val EVENT_NAME_REGEX = Regex("^[a-zA-Z0-9._:-]{1,64}$")
    private val HEX_COLOR_6_REGEX = Regex("^#[0-9a-fA-F]{6}$")
    private val HEX_COLOR_8_REGEX = Regex("^#[0-9a-fA-F]{8}$")
    private val WHITESPACE_OR_COMMA = Regex("[\\s,]+")

    fun parseAndValidate(element: JsonElement): UiNode {
        val state = ParseState()
        return parseNode(element, depth = 1, state = state, path = "root")
    }

    fun isValidIconReference(raw: String): Boolean {
        if (raw.isBlank()) return false
        return if (raw.startsWith(ASSET_PREFIX)) {
            val fileName = raw.removePrefix(ASSET_PREFIX)
            fileName.isNotEmpty() &&
                !fileName.contains("..") &&
                !fileName.contains('/') &&
                !fileName.contains('\\') &&
                ASSET_SVG_REGEX.matches(fileName)
        } else {
            MATERIAL_ICON_REGEX.matches(raw)
        }
    }

    private class ParseState {
        var nodeCount: Int = 0
    }

    private fun parseNode(
        element: JsonElement,
        depth: Int,
        state: ParseState,
        path: String,
    ): UiNode {
        if (depth > MAX_DEPTH) {
            throw UiTreeValidationException("UI tree exceeds maximum depth of $MAX_DEPTH at $path")
        }
        state.nodeCount++
        if (state.nodeCount > MAX_NODES) {
            throw UiTreeValidationException("UI tree exceeds maximum node count of $MAX_NODES at $path")
        }

        val obj = element as? JsonObject
            ?: throw UiTreeValidationException("UI node at $path must be a JSON object")
        val type = requireString(obj, "type", path)

        return when (type) {
            "column" -> UiNode.ColumnNode(
                spacing = optionalDimension(obj, "spacing", path) ?: 0f,
                padding = optionalDimension(obj, "padding", path) ?: 0f,
                horizontalAlignment = optionalEnum(
                    obj,
                    "horizontalAlignment",
                    path,
                    UiHorizontalAlignment::fromWireName,
                ) ?: UiHorizontalAlignment.START,
                weight = optionalWeight(obj, path),
                children = parseChildren(obj["children"], depth, state, "$path.children"),
            )

            "row" -> UiNode.RowNode(
                spacing = optionalDimension(obj, "spacing", path) ?: 0f,
                padding = optionalDimension(obj, "padding", path) ?: 0f,
                verticalAlignment = optionalEnum(
                    obj,
                    "verticalAlignment",
                    path,
                    UiVerticalAlignment::fromWireName,
                ) ?: UiVerticalAlignment.TOP,
                horizontalArrangement = optionalEnum(
                    obj,
                    "horizontalArrangement",
                    path,
                    UiHorizontalArrangement::fromWireName,
                ) ?: UiHorizontalArrangement.START,
                weight = optionalWeight(obj, path),
                children = parseChildren(obj["children"], depth, state, "$path.children"),
            )

            "box" -> UiNode.BoxNode(
                padding = optionalDimension(obj, "padding", path) ?: 0f,
                contentAlignment = optionalEnum(
                    obj,
                    "contentAlignment",
                    path,
                    UiBoxAlignment::fromWireName,
                ) ?: UiBoxAlignment.TOP_START,
                width = optionalDimension(obj, "width", path),
                height = optionalDimension(obj, "height", path),
                background = optionalColor(obj, "background", path),
                cornerRadius = optionalDimension(obj, "cornerRadius", path) ?: 0f,
                children = parseChildren(obj["children"], depth, state, "$path.children"),
            )

            "grid" -> {
                val columns = optionalInt(obj, "columns", path) ?: 2
                if (columns !in 1..MAX_GRID_COLUMNS) {
                    throw UiTreeValidationException(
                        "$path.columns must be in 1..$MAX_GRID_COLUMNS, got $columns"
                    )
                }
                UiNode.GridNode(
                    columns = columns,
                    spacing = optionalDimension(obj, "spacing", path) ?: 0f,
                    children = parseChildren(obj["children"], depth, state, "$path.children"),
                )
            }

            "scroll_row" -> UiNode.ScrollRowNode(
                spacing = optionalDimension(obj, "spacing", path) ?: 0f,
                children = parseChildren(obj["children"], depth, state, "$path.children"),
            )

            "spacer" -> UiNode.SpacerNode(
                width = optionalDimension(obj, "width", path),
                height = optionalDimension(obj, "height", path),
                weight = optionalWeight(obj, path),
            )

            "divider" -> {
                val thickness = optionalDimension(obj, "thickness", path) ?: 1f
                if (thickness <= 0f) {
                    throw UiTreeValidationException("$path.thickness must be > 0")
                }
                UiNode.DividerNode(
                    thickness = thickness,
                    color = optionalColor(obj, "color", path)
                        ?: UiColorSpec.Semantic(SemanticColorToken.OUTLINE_VARIANT),
                )
            }

            "text" -> {
                val maxLines = optionalInt(obj, "maxLines", path)
                if (maxLines != null && maxLines < 1) {
                    throw UiTreeValidationException("$path.maxLines must be >= 1")
                }
                UiNode.TextNode(
                    value = requireText(obj, "value", path),
                    style = optionalEnum(obj, "style", path, UiTextStyle::fromWireName)
                        ?: UiTextStyle.BODY_MEDIUM,
                    color = optionalColor(obj, "color", path),
                    maxLines = maxLines,
                    align = optionalEnum(obj, "align", path, UiTextAlign::fromWireName)
                        ?: UiTextAlign.START,
                    weight = optionalWeight(obj, path),
                )
            }

            "icon" -> UiNode.IconNode(
                name = requireIcon(obj, "name", path),
                size = (optionalDimension(obj, "size", path) ?: 24f).also {
                    if (it <= 0f) throw UiTreeValidationException("$path.size must be > 0")
                },
                tint = optionalColor(obj, "tint", path),
            )

            "badge" -> UiNode.BadgeNode(
                label = requireText(obj, "label", path),
                containerColor = optionalColor(obj, "containerColor", path)
                    ?: UiColorSpec.Semantic(SemanticColorToken.SECONDARY_CONTAINER),
                contentColor = optionalColor(obj, "contentColor", path)
                    ?: UiColorSpec.Semantic(SemanticColorToken.ON_SECONDARY_CONTAINER),
            )

            "chip" -> UiNode.ChipNode(
                label = requireText(obj, "label", path),
                selected = optionalBoolean(obj, "selected", path) ?: false,
                icon = optionalIcon(obj, "icon", path),
                onClick = optionalAction(obj, "onClick", path),
            )

            "progress_bar" -> {
                val value = requireFiniteFloat(obj, "value", path).coerceIn(0f, 1f)
                val height = optionalDimension(obj, "height", path) ?: 8f
                if (height <= 0f) {
                    throw UiTreeValidationException("$path.height must be > 0")
                }
                UiNode.ProgressBarNode(
                    value = value,
                    color = optionalColor(obj, "color", path)
                        ?: UiColorSpec.Semantic(SemanticColorToken.PRIMARY),
                    trackColor = optionalColor(obj, "trackColor", path)
                        ?: UiColorSpec.Semantic(SemanticColorToken.SURFACE_VARIANT),
                    height = height,
                    cornerRadius = optionalDimension(obj, "cornerRadius", path) ?: 4f,
                    transition = optionalTransition(obj["transition"], "$path.transition"),
                )
            }

            "progress_ring" -> {
                val value = requireFiniteFloat(obj, "value", path).coerceIn(0f, 1f)
                val size = optionalDimension(obj, "size", path) ?: 56f
                if (size <= 0f) {
                    throw UiTreeValidationException("$path.size must be > 0")
                }
                val strokeWidth = optionalDimension(obj, "strokeWidth", path) ?: 6f
                if (strokeWidth <= 0f) {
                    throw UiTreeValidationException("$path.strokeWidth must be > 0")
                }
                UiNode.ProgressRingNode(
                    value = value,
                    size = size,
                    strokeWidth = strokeWidth,
                    color = optionalColor(obj, "color", path)
                        ?: UiColorSpec.Semantic(SemanticColorToken.PRIMARY),
                    trackColor = optionalColor(obj, "trackColor", path)
                        ?: UiColorSpec.Semantic(SemanticColorToken.SURFACE_VARIANT),
                    label = optionalText(obj, "label", path),
                    transition = optionalTransition(obj["transition"], "$path.transition"),
                )
            }

            "sparkline" -> {
                val values = requireFloatList(obj, "values", path, MAX_SERIES_POINTS)
                val fillAlpha = optionalAlpha(obj, "fillAlpha", path) ?: 0.18f
                val height = optionalDimension(obj, "height", path) ?: 36f
                if (height <= 0f) {
                    throw UiTreeValidationException("$path.height must be > 0")
                }
                UiNode.SparklineNode(
                    values = values,
                    color = optionalColor(obj, "color", path)
                        ?: UiColorSpec.Semantic(SemanticColorToken.PRIMARY),
                    fillAlpha = fillAlpha,
                    height = height,
                    showDots = optionalBoolean(obj, "showDots", path) ?: false,
                )
            }

            "heatmap" -> {
                val values = requireFloatList(obj, "values", path, MAX_HEATMAP_CELLS)
                    .map { it.coerceIn(0f, 1f) }
                val columns = optionalInt(obj, "columns", path) ?: 7
                if (columns !in 1..53) {
                    throw UiTreeValidationException("$path.columns must be in 1..53, got $columns")
                }
                val cellSize = optionalDimension(obj, "cellSize", path) ?: 12f
                if (cellSize <= 0f) {
                    throw UiTreeValidationException("$path.cellSize must be > 0")
                }
                UiNode.HeatmapNode(
                    values = values,
                    columns = columns,
                    cellSize = cellSize,
                    gap = optionalDimension(obj, "gap", path) ?: 3f,
                    color = optionalColor(obj, "color", path)
                        ?: UiColorSpec.Semantic(SemanticColorToken.PRIMARY),
                )
            }

            "canvas" -> {
                val height = optionalDimension(obj, "height", path)
                    ?: throw UiTreeValidationException("$path requires finite 'height'")
                if (height <= 0f) {
                    throw UiTreeValidationException("$path.height must be > 0")
                }
                val width = optionalDimension(obj, "width", path)
                if (width != null && width <= 0f) {
                    throw UiTreeValidationException("$path.width must be > 0")
                }
                val viewBox = optionalViewBox(obj, path)
                val commands = parseCanvasCommands(obj["commands"], "$path.commands")
                UiNode.CanvasNode(
                    width = width,
                    height = height,
                    viewBox = viewBox,
                    animate = optionalBoolean(obj, "animate", path) ?: false,
                    transition = optionalTransition(obj["transition"], "$path.transition"),
                    commands = commands,
                )
            }

            "button" -> UiNode.ButtonNode(
                label = requireText(obj, "label", path),
                icon = optionalIcon(obj, "icon", path),
                enabled = optionalBoolean(obj, "enabled", path) ?: true,
                weight = optionalWeight(obj, path),
                onClick = requireAction(obj, "onClick", path),
            )

            "tonal_button" -> UiNode.TonalButtonNode(
                label = requireText(obj, "label", path),
                icon = optionalIcon(obj, "icon", path),
                enabled = optionalBoolean(obj, "enabled", path) ?: true,
                weight = optionalWeight(obj, path),
                onClick = requireAction(obj, "onClick", path),
            )

            "icon_button" -> UiNode.IconButtonNode(
                icon = requireIcon(obj, "icon", path),
                contentDescription = requireText(obj, "contentDescription", path),
                enabled = optionalBoolean(obj, "enabled", path) ?: true,
                onClick = requireAction(obj, "onClick", path),
            )

            "checkbox" -> UiNode.CheckboxNode(
                checked = requireBoolean(obj, "checked", path),
                label = optionalText(obj, "label", path),
                onToggle = requireAction(obj, "onToggle", path),
            )

            "switch" -> UiNode.SwitchNode(
                checked = requireBoolean(obj, "checked", path),
                label = optionalText(obj, "label", path),
                onToggle = requireAction(obj, "onToggle", path),
            )

            "slider" -> {
                val min = optionalFiniteFloat(obj, "min", path) ?: 0f
                val max = optionalFiniteFloat(obj, "max", path) ?: 1f
                if (max <= min) {
                    throw UiTreeValidationException("$path.max ($max) must be > min ($min)")
                }
                val steps = optionalInt(obj, "steps", path) ?: 0
                if (steps !in 0..MAX_SLIDER_STEPS) {
                    throw UiTreeValidationException("$path.steps must be in 0..$MAX_SLIDER_STEPS")
                }
                UiNode.SliderNode(
                    value = requireFiniteFloat(obj, "value", path).coerceIn(min, max),
                    min = min,
                    max = max,
                    steps = steps,
                    onChange = requireAction(obj, "onChange", path),
                )
            }

            "text_input" -> UiNode.TextInputNode(
                value = optionalText(obj, "value", path).orEmpty(),
                placeholder = optionalText(obj, "placeholder", path).orEmpty(),
                imeAction = optionalEnum(obj, "imeAction", path, UiImeAction::fromWireName)
                    ?: UiImeAction.DONE,
                onSubmit = requireAction(obj, "onSubmit", path),
            )

            "clickable" -> {
                val childElement = obj["child"]
                    ?: throw UiTreeValidationException("$path requires 'child' node")
                UiNode.ClickableNode(
                    onClick = requireAction(obj, "onClick", path),
                    onLongClick = optionalAction(obj, "onLongClick", path),
                    child = parseNode(childElement, depth + 1, state, "$path.child"),
                )
            }

            else -> throw UiTreeValidationException("Unsupported UI node type '$type' at $path")
        }
    }

    private fun parseChildren(
        element: JsonElement?,
        depth: Int,
        state: ParseState,
        path: String,
    ): List<UiNode> {
        if (element == null) return emptyList()
        val array = element as? JsonArray
            ?: throw UiTreeValidationException("$path must be a JSON array")
        return array.mapIndexed { index, child ->
            parseNode(child, depth + 1, state, "$path[$index]")
        }
    }

    private fun parseCanvasCommands(element: JsonElement?, path: String): List<CanvasCommand> {
        if (element == null) return emptyList()
        val array = element as? JsonArray
            ?: throw UiTreeValidationException("$path must be a JSON array")
        if (array.size > MAX_CANVAS_COMMANDS) {
            throw UiTreeValidationException("$path exceeds maximum of $MAX_CANVAS_COMMANDS commands")
        }
        return array.mapIndexed { index, item ->
            val cmdPath = "$path[$index]"
            val obj = item as? JsonObject
                ?: throw UiTreeValidationException("$cmdPath must be a JSON object")
            val op = requireString(obj, "op", cmdPath)
            val clip = optionalSvgPath(obj, "clip", cmdPath)
            val alpha = optionalAlpha(obj, "alpha", cmdPath) ?: 1f

            when (op) {
                "rect" -> CanvasCommand.Rect(
                    x = requireFiniteFloat(obj, "x", cmdPath),
                    y = requireFiniteFloat(obj, "y", cmdPath),
                    w = requirePositiveFiniteFloat(obj, "w", cmdPath, allowZero = true),
                    h = requirePositiveFiniteFloat(obj, "h", cmdPath, allowZero = true),
                    fill = optionalColor(obj, "fill", cmdPath),
                    stroke = optionalColor(obj, "stroke", cmdPath),
                    strokeWidth = optionalStrokeWidth(obj, cmdPath),
                    alpha = alpha,
                    clip = clip,
                )

                "round_rect" -> {
                    val rx = requirePositiveFiniteFloat(obj, "rx", cmdPath, allowZero = true)
                    val ry = optionalFiniteFloat(obj, "ry", cmdPath)?.also {
                        if (it < 0f) throw UiTreeValidationException("$cmdPath.ry must be >= 0")
                    } ?: rx
                    CanvasCommand.RoundRect(
                        x = requireFiniteFloat(obj, "x", cmdPath),
                        y = requireFiniteFloat(obj, "y", cmdPath),
                        w = requirePositiveFiniteFloat(obj, "w", cmdPath, allowZero = true),
                        h = requirePositiveFiniteFloat(obj, "h", cmdPath, allowZero = true),
                        rx = rx,
                        ry = ry,
                        fill = optionalColor(obj, "fill", cmdPath),
                        stroke = optionalColor(obj, "stroke", cmdPath),
                        strokeWidth = optionalStrokeWidth(obj, cmdPath),
                        alpha = alpha,
                        clip = clip,
                    )
                }

                "circle" -> CanvasCommand.Circle(
                    cx = requireFiniteFloat(obj, "cx", cmdPath),
                    cy = requireFiniteFloat(obj, "cy", cmdPath),
                    r = requirePositiveFiniteFloat(obj, "r", cmdPath, allowZero = true),
                    fill = optionalColor(obj, "fill", cmdPath),
                    stroke = optionalColor(obj, "stroke", cmdPath),
                    strokeWidth = optionalStrokeWidth(obj, cmdPath),
                    alpha = alpha,
                    clip = clip,
                )

                "arc" -> CanvasCommand.Arc(
                    x = requireFiniteFloat(obj, "x", cmdPath),
                    y = requireFiniteFloat(obj, "y", cmdPath),
                    w = requirePositiveFiniteFloat(obj, "w", cmdPath, allowZero = false),
                    h = requirePositiveFiniteFloat(obj, "h", cmdPath, allowZero = false),
                    startAngle = requireFiniteFloat(obj, "startAngle", cmdPath),
                    sweepAngle = requireFiniteFloat(obj, "sweepAngle", cmdPath),
                    stroke = optionalColor(obj, "stroke", cmdPath)
                        ?: throw UiTreeValidationException("$cmdPath requires 'stroke' color"),
                    strokeWidth = optionalStrokeWidth(obj, cmdPath, default = 2f),
                    cap = optionalEnum(obj, "cap", cmdPath, UiStrokeCap::fromWireName)
                        ?: UiStrokeCap.ROUND,
                    alpha = alpha,
                    clip = clip,
                )

                "line" -> CanvasCommand.Line(
                    x1 = requireFiniteFloat(obj, "x1", cmdPath),
                    y1 = requireFiniteFloat(obj, "y1", cmdPath),
                    x2 = requireFiniteFloat(obj, "x2", cmdPath),
                    y2 = requireFiniteFloat(obj, "y2", cmdPath),
                    stroke = optionalColor(obj, "stroke", cmdPath)
                        ?: throw UiTreeValidationException("$cmdPath requires 'stroke' color"),
                    strokeWidth = optionalStrokeWidth(obj, cmdPath),
                    cap = optionalEnum(obj, "cap", cmdPath, UiStrokeCap::fromWireName)
                        ?: UiStrokeCap.BUTT,
                    alpha = alpha,
                    clip = clip,
                )

                "path" -> {
                    val d = requireSvgPath(obj, "d", cmdPath)
                    CanvasCommand.Path(
                        d = d,
                        fill = optionalColor(obj, "fill", cmdPath),
                        stroke = optionalColor(obj, "stroke", cmdPath),
                        strokeWidth = optionalStrokeWidth(obj, cmdPath),
                        cap = optionalEnum(obj, "cap", cmdPath, UiStrokeCap::fromWireName)
                            ?: UiStrokeCap.ROUND,
                        alpha = alpha,
                        clip = clip,
                    )
                }

                "text" -> {
                    val size = optionalFiniteFloat(obj, "size", cmdPath) ?: 12f
                    if (size <= 0f || size > 500f) {
                        throw UiTreeValidationException("$cmdPath.size must be in (0, 500]")
                    }
                    CanvasCommand.Text(
                        x = requireFiniteFloat(obj, "x", cmdPath),
                        y = requireFiniteFloat(obj, "y", cmdPath),
                        value = requireText(obj, "value", cmdPath),
                        size = size,
                        color = optionalColor(obj, "color", cmdPath)
                            ?: UiColorSpec.Semantic(SemanticColorToken.ON_SURFACE),
                        align = optionalEnum(obj, "align", cmdPath, UiTextAlign::fromWireName)
                            ?: UiTextAlign.START,
                        alpha = alpha,
                        clip = clip,
                    )
                }

                else -> throw UiTreeValidationException("Unsupported canvas op '$op' at $cmdPath")
            }
        }
    }

    private fun optionalTransition(element: JsonElement?, path: String): UiTransition? {
        if (element == null) return null
        val obj = element as? JsonObject
            ?: throw UiTreeValidationException("$path must be a JSON object")
        val durationMs = optionalInt(obj, "durationMs", path) ?: 250
        if (durationMs !in 0..MAX_TRANSITION_MS) {
            throw UiTreeValidationException(
                "$path.durationMs must be in 0..$MAX_TRANSITION_MS, got $durationMs"
            )
        }
        val easing = optionalEnum(obj, "easing", path, UiEasing::fromWireName) ?: UiEasing.STANDARD
        return UiTransition(durationMs = durationMs, easing = easing)
    }

    private fun requireAction(obj: JsonObject, key: String, path: String): UiAction =
        optionalAction(obj, key, path)
            ?: throw UiTreeValidationException("$path missing required action '$key'")

    private fun optionalAction(obj: JsonObject, key: String, path: String): UiAction? {
        val elem = obj[key] ?: return null
        val actionObj = elem as? JsonObject
            ?: throw UiTreeValidationException("$path.$key must be a JSON object")
        val event = requireString(actionObj, "event", "$path.$key")
        if (event.length > MAX_EVENT_NAME_LENGTH || !EVENT_NAME_REGEX.matches(event)) {
            throw UiTreeValidationException("$path.$key invalid event name '$event'")
        }
        val payload = actionObj["payload"] ?: JsonObject(emptyMap())
        return UiAction(event = event, payload = payload)
    }

    private fun optionalViewBox(obj: JsonObject, path: String): CanvasViewBox? {
        val raw = optionalString(obj, "viewBox", path) ?: return null
        val parts = raw.trim().split(WHITESPACE_OR_COMMA).filter { it.isNotEmpty() }
        if (parts.size != 4) {
            throw UiTreeValidationException("$path.viewBox must have exactly 4 numbers, got '$raw'")
        }
        val nums = parts.map { token ->
            token.toFloatOrNull()?.takeIf { it.isFinite() }
                ?: throw UiTreeValidationException("$path.viewBox contains invalid number '$token'")
        }
        if (nums[2] <= 0f || nums[3] <= 0f) {
            throw UiTreeValidationException("$path.viewBox width and height must be > 0")
        }
        return CanvasViewBox(nums[0], nums[1], nums[2], nums[3])
    }

    private fun optionalColor(obj: JsonObject, key: String, path: String): UiColorSpec? {
        val raw = optionalString(obj, key, path) ?: return null
        val trimmed = raw.trim()
        SemanticColorToken.fromWireName(trimmed)?.let {
            return UiColorSpec.Semantic(it)
        }
        return when {
            HEX_COLOR_6_REGEX.matches(trimmed) -> {
                val rgb = trimmed.substring(1).toLong(16)
                UiColorSpec.Hex(0xFF000000L or rgb)
            }

            HEX_COLOR_8_REGEX.matches(trimmed) -> {
                val argb = trimmed.substring(1).toLong(16)
                UiColorSpec.Hex(argb)
            }

            else -> throw UiTreeValidationException(
                "$path.$key has invalid color token '$raw'"
            )
        }
    }

    private fun requireSvgPath(obj: JsonObject, key: String, path: String): String {
        val d = requireString(obj, key, path).trim()
        if (d.isEmpty() || d.length > MAX_SVG_PATH_LENGTH) {
            throw UiTreeValidationException("$path.$key SVG path must be 1..$MAX_SVG_PATH_LENGTH chars")
        }
        return d
    }

    private fun optionalSvgPath(obj: JsonObject, key: String, path: String): String? {
        val d = optionalString(obj, key, path)?.trim() ?: return null
        if (d.isEmpty() || d.length > MAX_SVG_PATH_LENGTH) {
            throw UiTreeValidationException("$path.$key SVG path must be 1..$MAX_SVG_PATH_LENGTH chars")
        }
        return d
    }

    private fun requireIcon(obj: JsonObject, key: String, path: String): String {
        val raw = requireString(obj, key, path).trim()
        if (!isValidIconReference(raw)) {
            throw UiTreeValidationException("$path.$key has invalid icon reference '$raw'")
        }
        return raw
    }

    private fun optionalIcon(obj: JsonObject, key: String, path: String): String? {
        val raw = optionalString(obj, key, path)?.trim() ?: return null
        if (!isValidIconReference(raw)) {
            throw UiTreeValidationException("$path.$key has invalid icon reference '$raw'")
        }
        return raw
    }

    private fun optionalDimension(obj: JsonObject, key: String, path: String): Float? {
        val value = optionalFiniteFloat(obj, key, path) ?: return null
        if (value < 0f || value > MAX_DIMENSION) {
            throw UiTreeValidationException("$path.$key must be in 0..$MAX_DIMENSION, got $value")
        }
        return value
    }

    private fun optionalWeight(obj: JsonObject, path: String): Float? {
        val weight = optionalFiniteFloat(obj, "weight", path) ?: return null
        if (weight <= 0f || weight > 100f) {
            throw UiTreeValidationException("$path.weight must be in (0, 100], got $weight")
        }
        return weight
    }

    private fun optionalStrokeWidth(obj: JsonObject, path: String, default: Float = 1f): Float {
        val value = optionalFiniteFloat(obj, "strokeWidth", path) ?: return default
        if (value < 0f || value > 200f) {
            throw UiTreeValidationException("$path.strokeWidth must be in 0..200, got $value")
        }
        return value
    }

    private fun optionalAlpha(obj: JsonObject, key: String, path: String): Float? {
        val value = optionalFiniteFloat(obj, key, path) ?: return null
        if (value < 0f || value > 1f) {
            throw UiTreeValidationException("$path.$key must be in 0..1, got $value")
        }
        return value
    }

    private fun requireFloatList(
        obj: JsonObject,
        key: String,
        path: String,
        maxSize: Int,
    ): List<Float> {
        val elem = obj[key]
            ?: throw UiTreeValidationException("$path missing required array '$key'")
        val arr = elem as? JsonArray
            ?: throw UiTreeValidationException("$path.$key must be a JSON array")
        if (arr.size > maxSize) {
            throw UiTreeValidationException("$path.$key exceeds max size of $maxSize")
        }
        return arr.mapIndexed { idx, item ->
            val p = item as? JsonPrimitive
            val d = if (p != null && !p.isString) p.doubleOrNull else null
            if (d == null || !d.isFinite()) {
                throw UiTreeValidationException("$path.$key[$idx] must be a finite number")
            }
            d.toFloat().also {
                if (!it.isFinite()) {
                    throw UiTreeValidationException("$path.$key[$idx] overflows float range")
                }
            }
        }
    }

    private fun requireString(obj: JsonObject, key: String, path: String): String {
        val elem = obj[key]
            ?: throw UiTreeValidationException("$path missing required string '$key'")
        val p = elem as? JsonPrimitive
        if (p == null || !p.isString) {
            throw UiTreeValidationException("$path.$key must be a string")
        }
        return p.content
    }

    private fun optionalString(obj: JsonObject, key: String, path: String): String? {
        val elem = obj[key] ?: return null
        val p = elem as? JsonPrimitive
        if (p == null || !p.isString) {
            throw UiTreeValidationException("$path.$key must be a string")
        }
        return p.content
    }

    private fun requireText(obj: JsonObject, key: String, path: String): String {
        val value = requireString(obj, key, path)
        if (value.length > MAX_TEXT_LENGTH) {
            throw UiTreeValidationException("$path.$key exceeds $MAX_TEXT_LENGTH characters")
        }
        return value
    }

    private fun optionalText(obj: JsonObject, key: String, path: String): String? {
        val value = optionalString(obj, key, path) ?: return null
        if (value.length > MAX_TEXT_LENGTH) {
            throw UiTreeValidationException("$path.$key exceeds $MAX_TEXT_LENGTH characters")
        }
        return value
    }

    private fun requireBoolean(obj: JsonObject, key: String, path: String): Boolean =
        optionalBoolean(obj, key, path)
            ?: throw UiTreeValidationException("$path missing required boolean '$key'")

    private fun optionalBoolean(obj: JsonObject, key: String, path: String): Boolean? {
        val elem = obj[key] ?: return null
        val p = elem as? JsonPrimitive
        if (p == null || p.isString) {
            throw UiTreeValidationException("$path.$key must be a boolean")
        }
        return p.booleanOrNull
            ?: throw UiTreeValidationException("$path.$key must be a boolean")
    }

    private fun optionalInt(obj: JsonObject, key: String, path: String): Int? {
        val elem = obj[key] ?: return null
        val p = elem as? JsonPrimitive
        if (p == null || p.isString) {
            throw UiTreeValidationException("$path.$key must be an integer")
        }
        return p.intOrNull
            ?: throw UiTreeValidationException("$path.$key must be a valid integer")
    }

    private fun requireFiniteFloat(obj: JsonObject, key: String, path: String): Float =
        optionalFiniteFloat(obj, key, path)
            ?: throw UiTreeValidationException("$path missing required number '$key'")

    private fun requirePositiveFiniteFloat(
        obj: JsonObject,
        key: String,
        path: String,
        allowZero: Boolean,
    ): Float {
        val value = requireFiniteFloat(obj, key, path)
        if (allowZero && value < 0f) {
            throw UiTreeValidationException("$path.$key must be >= 0, got $value")
        }
        if (!allowZero && value <= 0f) {
            throw UiTreeValidationException("$path.$key must be > 0, got $value")
        }
        return value
    }

    private fun optionalFiniteFloat(obj: JsonObject, key: String, path: String): Float? {
        val elem = obj[key] ?: return null
        val p = elem as? JsonPrimitive
        if (p == null || p.isString) {
            throw UiTreeValidationException("$path.$key must be a number")
        }
        val d = p.doubleOrNull
            ?: throw UiTreeValidationException("$path.$key must be a number")
        if (!d.isFinite()) {
            throw UiTreeValidationException("$path.$key must be finite")
        }
        val f = d.toFloat()
        if (!f.isFinite()) {
            throw UiTreeValidationException("$path.$key overflows float range")
        }
        return f
    }

    private fun <T> optionalEnum(
        obj: JsonObject,
        key: String,
        path: String,
        parser: (String) -> T?,
    ): T? {
        val raw = optionalString(obj, key, path) ?: return null
        return parser(raw)
            ?: throw UiTreeValidationException("$path.$key has unsupported value '$raw'")
    }
}
