package de.mm20.launcher2.extensions

import de.mm20.launcher2.extensions.ui.CanvasCommand
import de.mm20.launcher2.extensions.ui.SemanticColorToken
import de.mm20.launcher2.extensions.ui.UiColorSpec
import de.mm20.launcher2.extensions.ui.UiEasing
import de.mm20.launcher2.extensions.ui.UiNode
import de.mm20.launcher2.extensions.ui.UiTreeValidationException
import de.mm20.launcher2.extensions.ui.UiTreeValidator
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UiTreeValidatorTest {

    private val json = Json

    @Test
    fun parsesAll24NodesAndAll7CanvasCommandsWithClipAndWeights() {
        val raw = """
            {
              "type": "column",
              "spacing": 12,
              "padding": 16,
              "horizontalAlignment": "start",
              "children": [
                {
                  "type": "row",
                  "spacing": 8,
                  "verticalAlignment": "center",
                  "horizontalArrangement": "spaceBetween",
                  "children": [
                    { "type": "text", "value": "Olá", "style": "titleLarge", "color": "onSurface", "maxLines": 2, "align": "start", "weight": 1 },
                    { "type": "icon", "name": "water_drop", "size": 24, "tint": "primary" },
                    { "type": "icon", "name": "asset:drop.svg", "size": 20, "tint": "#FF00AAFF" },
                    { "type": "badge", "label": "Novo", "containerColor": "primaryContainer", "contentColor": "onPrimaryContainer" },
                    { "type": "chip", "label": "Hoje", "selected": true, "icon": "check", "onClick": { "event": "chip_tap", "payload": { "id": 1 } } }
                  ]
                },
                {
                  "type": "box",
                  "padding": 8,
                  "contentAlignment": "center",
                  "width": 120,
                  "height": 60,
                  "background": "surfaceVariant",
                  "cornerRadius": 12,
                  "children": [
                    { "type": "progress_bar", "value": 0.65, "height": 10, "cornerRadius": 5, "transition": { "durationMs": 250, "easing": "standard" } }
                  ]
                },
                {
                  "type": "grid",
                  "columns": 2,
                  "spacing": 8,
                  "children": [
                    { "type": "progress_ring", "value": 0.4, "size": 56, "strokeWidth": 6, "label": "40%", "transition": { "durationMs": 300, "easing": "decelerate" } },
                    { "type": "heatmap", "values": [0, 0.2, 0.5, 1.0], "columns": 2, "cellSize": 12, "gap": 3 }
                  ]
                },
                {
                  "type": "scroll_row",
                  "spacing": 6,
                  "children": [
                    { "type": "spacer", "width": 8, "height": 8 },
                    { "type": "divider", "thickness": 1, "color": "outlineVariant" }
                  ]
                },
                { "type": "sparkline", "values": [100, 250, 500, 300, 750], "fillAlpha": 0.18, "height": 28, "showDots": true },
                {
                  "type": "canvas",
                  "width": 100,
                  "height": 100,
                  "viewBox": "0 0 100 100",
                  "animate": true,
                  "transition": { "durationMs": 250, "easing": "linear" },
                  "commands": [
                    { "op": "rect", "x": 1, "y": 2, "w": 10, "h": 20, "fill": "primary", "clip": "M0 0 L50 0 L50 50 Z", "alpha": 0.5 },
                    { "op": "round_rect", "x": 2, "y": 3, "w": 12, "h": 14, "rx": 4, "ry": 3, "stroke": "outline", "strokeWidth": 2, "clip": "M0 0 L100 0 L100 100 Z" },
                    { "op": "circle", "cx": 50, "cy": 50, "r": 20, "fill": "secondary", "clip": "M10 10 L90 10 L90 90 Z" },
                    { "op": "arc", "x": 10, "y": 10, "w": 80, "h": 80, "startAngle": -90, "sweepAngle": 180, "stroke": "primary", "strokeWidth": 4, "cap": "round", "clip": "M0 0 L100 100 Z" },
                    { "op": "line", "x1": 0, "y1": 0, "x2": 100, "y2": 100, "stroke": "error", "strokeWidth": 1.5, "cap": "butt", "clip": "M0 0 L50 50 Z" },
                    { "op": "path", "d": "M50 8 C50 8 18 46 18 68 Z", "fill": "surfaceVariant", "stroke": "primary", "strokeWidth": 2, "clip": "M0 0 H100 V100 H0 Z" },
                    { "op": "text", "x": 50, "y": 50, "value": "50%", "size": 14, "color": "onSurface", "align": "center", "clip": "M0 0 H100 V100 H0 Z" }
                  ]
                },
                {
                  "type": "row",
                  "spacing": 8,
                  "children": [
                    { "type": "tonal_button", "label": "+250 ml", "weight": 1, "onClick": { "event": "add", "payload": { "ml": 250 } } },
                    { "type": "button", "label": "+500 ml", "weight": 2, "icon": "add", "enabled": true, "onClick": { "event": "add", "payload": { "ml": 500 } } },
                    { "type": "icon_button", "icon": "undo", "contentDescription": "Desfazer", "onClick": { "event": "undo" } }
                  ]
                },
                { "type": "checkbox", "checked": true, "label": "Ativo", "onToggle": { "event": "chk" } },
                { "type": "switch", "checked": false, "label": "Lembretes", "onToggle": { "event": "sw" } },
                { "type": "slider", "value": 5, "min": 0, "max": 10, "steps": 9, "onChange": { "event": "sl" } },
                { "type": "text_input", "value": "", "placeholder": "Nota", "imeAction": "send", "onSubmit": { "event": "sub" } },
                {
                  "type": "clickable",
                  "onClick": { "event": "tap" },
                  "onLongClick": { "event": "hold" },
                  "child": { "type": "text", "value": "Toque" }
                }
              ]
            }
        """.trimIndent()

        val root = UiTreeValidator.parseAndValidate(json.parseToJsonElement(raw)) as UiNode.ColumnNode
        assertEquals(12, root.children.size)

        val canvas = root.children[5] as UiNode.CanvasNode
        assertEquals(7, canvas.commands.size)
        assertTrue(canvas.animate)
        assertEquals(UiEasing.LINEAR, canvas.transition?.easing)
        assertTrue(canvas.commands.all { !it.clip.isNullOrBlank() })
        assertTrue(canvas.commands[0] is CanvasCommand.Rect)
        assertTrue(canvas.commands[1] is CanvasCommand.RoundRect)
        assertTrue(canvas.commands[2] is CanvasCommand.Circle)
        assertTrue(canvas.commands[3] is CanvasCommand.Arc)
        assertTrue(canvas.commands[4] is CanvasCommand.Line)
        assertTrue(canvas.commands[5] is CanvasCommand.Path)
        assertTrue(canvas.commands[6] is CanvasCommand.Text)

        val actionRow = root.children[6] as UiNode.RowNode
        val tonalBtn = actionRow.children[0] as UiNode.TonalButtonNode
        val primaryBtn = actionRow.children[1] as UiNode.ButtonNode
        assertEquals(1f, tonalBtn.weight)
        assertEquals(2f, primaryBtn.weight)

        val topRow = root.children[0] as UiNode.RowNode
        val svgIcon = topRow.children[2] as UiNode.IconNode
        assertEquals("asset:drop.svg", svgIcon.name)
        assertEquals(UiColorSpec.Hex(0xFF00AAFFL), svgIcon.tint)
        val badge = topRow.children[3] as UiNode.BadgeNode
        assertEquals(UiColorSpec.Semantic(SemanticColorToken.PRIMARY_CONTAINER), badge.containerColor)

        val box = root.children[1] as UiNode.BoxNode
        val bar = box.children.first() as UiNode.ProgressBarNode
        assertNotNull(bar.transition)
    }

    @Test
    fun acceptsExactDepth12AndRejectsDepth13() {
        fun nested(depth: Int): JsonObject =
            if (depth == 1) {
                JsonObject(mapOf("type" to JsonPrimitive("text"), "value" to JsonPrimitive("leaf")))
            } else {
                JsonObject(
                    mapOf(
                        "type" to JsonPrimitive("box"),
                        "children" to kotlinx.serialization.json.JsonArray(listOf(nested(depth - 1))),
                    )
                )
            }

        val depth12 = UiTreeValidator.parseAndValidate(nested(UiTreeValidator.MAX_DEPTH))
        assertTrue(depth12 is UiNode.BoxNode)

        var threw = false
        try {
            UiTreeValidator.parseAndValidate(nested(UiTreeValidator.MAX_DEPTH + 1))
        } catch (_: UiTreeValidationException) {
            threw = true
        }
        assertTrue("Expected depth 13 to be rejected", threw)
    }

    @Test
    fun acceptsExact250NodesAndRejects251Nodes() {
        fun treeWithNodes(totalNodes: Int): JsonObject {
            val leaves = (0 until (totalNodes - 1)).map {
                JsonObject(mapOf("type" to JsonPrimitive("text"), "value" to JsonPrimitive("n$it")))
            }
            return JsonObject(
                mapOf(
                    "type" to JsonPrimitive("column"),
                    "children" to kotlinx.serialization.json.JsonArray(leaves),
                )
            )
        }

        val valid = UiTreeValidator.parseAndValidate(treeWithNodes(UiTreeValidator.MAX_NODES)) as UiNode.ColumnNode
        assertEquals(249, valid.children.size)

        var threw = false
        try {
            UiTreeValidator.parseAndValidate(treeWithNodes(UiTreeValidator.MAX_NODES + 1))
        } catch (_: UiTreeValidationException) {
            threw = true
        }
        assertTrue("Expected 251 nodes to be rejected", threw)
    }

    @Test
    fun rejectsTraversalSvgIconsUnknownNodesAndInvalidColors() {
        val badCases = listOf(
            """{ "type": "webview", "url": "https://example.com" }""",
            """{ "type": "icon", "name": "asset:../secret.svg" }""",
            """{ "type": "icon", "name": "asset:sub/icon.svg" }""",
            """{ "type": "icon", "name": "asset:not_svg.png" }""",
            """{ "type": "text", "value": "hi", "color": "rgb(1,2,3)" }""",
            """{ "type": "button", "label": "ok", "weight": 0, "onClick": { "event": "go" } }""",
            """{ "type": "canvas", "height": 50, "viewBox": "0 0 0 10", "commands": [] }""",
            """{ "type": "progress_bar", "value": 0.5, "transition": { "durationMs": 5000 } }""",
        )

        for (raw in badCases) {
            var threw = false
            try {
                UiTreeValidator.parseAndValidate(json.parseToJsonElement(raw))
            } catch (_: UiTreeValidationException) {
                threw = true
            }
            assertTrue("Expected validation failure for: $raw", threw)
        }
    }

    @Test
    fun validatesAguaReferenceWidgetTreeWithClippedDropCanvas() {
        val raw = """
            {
              "type": "column",
              "padding": 16,
              "spacing": 12,
              "children": [
                {
                  "type": "row",
                  "verticalAlignment": "center",
                  "spacing": 12,
                  "children": [
                    {
                      "type": "canvas",
                      "width": 48,
                      "height": 48,
                      "viewBox": "0 0 100 100",
                      "commands": [
                        { "op": "path", "d": "M50 8 C50 8 18 46 18 68 C18 85 32 96 50 96 C68 96 82 85 82 68 C82 46 50 8 50 8 Z", "fill": "surfaceVariant" },
                        { "op": "rect", "x": 14, "y": 50, "w": 72, "h": 50, "fill": "primary", "clip": "M50 8 C50 8 18 46 18 68 C18 85 32 96 50 96 C68 96 82 85 82 68 C82 46 50 8 50 8 Z" },
                        { "op": "path", "d": "M50 8 C50 8 18 46 18 68 C18 85 32 96 50 96 C68 96 82 85 82 68 C82 46 50 8 50 8 Z", "stroke": "primary", "strokeWidth": 4 }
                      ]
                    },
                    {
                      "type": "column",
                      "weight": 1,
                      "spacing": 2,
                      "children": [
                        { "type": "text", "value": "1250 ml", "style": "titleLarge", "color": "onSurface" },
                        { "type": "text", "value": "Meta: 2500 ml (50%)", "style": "bodySmall", "color": "onSurfaceVariant" }
                      ]
                    },
                    { "type": "icon_button", "icon": "undo", "contentDescription": "Desfazer 250 ml", "onClick": { "event": "add", "payload": { "ml": -250 } } }
                  ]
                },
                { "type": "sparkline", "values": [1000, 1500, 2000, 1800, 2500, 2200, 1250], "color": "primary", "fillAlpha": 0.18, "height": 28, "showDots": true },
                {
                  "type": "row",
                  "spacing": 8,
                  "children": [
                    { "type": "tonal_button", "label": "+250 ml", "weight": 1, "onClick": { "event": "add", "payload": { "ml": 250 } } },
                    { "type": "button", "label": "+500 ml", "weight": 1, "onClick": { "event": "add", "payload": { "ml": 500 } } }
                  ]
                }
              ]
            }
        """.trimIndent()

        val root = UiTreeValidator.parseAndValidate(json.parseToJsonElement(raw)) as UiNode.ColumnNode
        assertEquals(3, root.children.size)
    }
}
