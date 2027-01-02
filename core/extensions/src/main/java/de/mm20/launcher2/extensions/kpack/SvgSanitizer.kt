package de.mm20.launcher2.extensions.kpack

import de.mm20.launcher2.extensions.ExtensionConstants
import de.mm20.launcher2.extensions.model.UnsafeSvgException
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.ParserConfigurationException

object SvgSanitizer {
    private const val SVG_NAMESPACE = "http://www.w3.org/2000/svg"
    private const val MAX_DEPTH = 32
    private const val MAX_ELEMENTS = 1000

    private val FORBIDDEN_DECLARATIONS = listOf(
        "<!doctype",
        "<!entity",
        "<!element",
        "<!attlist",
        "<![cdata[",
        "<?xml-stylesheet",
        "<?import",
    )

    private val PREDEFINED_ENTITIES = setOf("lt", "gt", "amp", "quot", "apos")
    private val NUMERIC_ENTITY_REGEX = Regex("^#(?:[0-9]+|x[0-9a-fA-F]+)$")
    private val ENTITY_REF_REGEX = Regex("&([a-zA-Z0-9_.:#-]*);")
    private val LOCAL_URL_REF_REGEX = Regex("^url\\(#[a-zA-Z][a-zA-Z0-9_-]{0,63}\\)$")

    private val ALLOWED_ELEMENTS = setOf(
        "svg",
        "g",
        "path",
        "circle",
        "ellipse",
        "rect",
        "line",
        "polyline",
        "polygon",
        "defs",
        "linearGradient",
        "radialGradient",
        "stop",
        "clipPath",
        "title",
        "desc",
    )

    private val ALLOWED_ATTRIBUTES = setOf(
        "viewBox",
        "width",
        "height",
        "fill",
        "fill-opacity",
        "fill-rule",
        "stroke",
        "stroke-width",
        "stroke-linecap",
        "stroke-linejoin",
        "stroke-opacity",
        "stroke-dasharray",
        "stroke-dashoffset",
        "stroke-miterlimit",
        "opacity",
        "d",
        "cx",
        "cy",
        "r",
        "rx",
        "ry",
        "x",
        "y",
        "x1",
        "y1",
        "x2",
        "y2",
        "points",
        "transform",
        "id",
        "clip-path",
        "clip-rule",
        "offset",
        "stop-color",
        "stop-opacity",
        "gradientUnits",
        "gradientTransform",
        "fx",
        "fy",
        "preserveAspectRatio",
    )

    private val FORBIDDEN_VALUE_TOKENS = listOf(
        "javascript:",
        "vbscript:",
        "data:",
        "http://",
        "https://",
        "file://",
        "ftp://",
        "@import",
        "expression(",
    )

    private val URL_ALLOWED_ATTRS = setOf("fill", "stroke", "clip-path")

    fun sanitize(rawBytes: ByteArray, assetPath: String): ByteArray {
        if (rawBytes.isEmpty()) {
            throw UnsafeSvgException("SVG asset '$assetPath' is empty")
        }
        if (rawBytes.size > ExtensionConstants.MAX_SVG_ASSET_BYTES) {
            throw UnsafeSvgException(
                "SVG asset '$assetPath' exceeds ${ExtensionConstants.MAX_SVG_ASSET_BYTES} bytes (${rawBytes.size})"
            )
        }

        val text = decodeStrictUtf8(rawBytes, assetPath)
        if (text.indexOf('\u0000') >= 0) {
            throw UnsafeSvgException("SVG asset '$assetPath' contains NUL bytes")
        }

        runLexicalPreChecks(text, assetPath)
        val document = parseHardenedXml(text, assetPath)

        val root = document.documentElement
            ?: throw UnsafeSvgException("SVG asset '$assetPath' has no root element")
        val rootName = elementLocalName(root)
        if (rootName != "svg") {
            throw UnsafeSvgException("SVG asset '$assetPath' root element must be <svg>, got <$rootName>")
        }
        if (root.namespaceURI != null && root.namespaceURI != SVG_NAMESPACE) {
            throw UnsafeSvgException("SVG asset '$assetPath' uses disallowed root namespace '${root.namespaceURI}'")
        }

        val counter = ElementCounter()
        val sb = StringBuilder(text.length.coerceAtLeast(128))
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        validateAndSerializeElement(root, isRoot = true, depth = 0, counter = counter, assetPath = assetPath, out = sb)

        val sanitizedBytes = sb.toString().toByteArray(Charsets.UTF_8)
        if (sanitizedBytes.size > ExtensionConstants.MAX_SVG_ASSET_BYTES) {
            throw UnsafeSvgException("Sanitized SVG asset '$assetPath' exceeds ${ExtensionConstants.MAX_SVG_ASSET_BYTES} bytes")
        }
        return sanitizedBytes
    }

    private fun decodeStrictUtf8(bytes: ByteArray, assetPath: String): String {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: CharacterCodingException) {
            throw UnsafeSvgException("SVG asset '$assetPath' is not valid UTF-8", e)
        }
    }

    private fun runLexicalPreChecks(text: String, assetPath: String) {
        val lower = text.lowercase()
        for (forbidden in FORBIDDEN_DECLARATIONS) {
            if (lower.contains(forbidden)) {
                throw UnsafeSvgException("SVG asset '$assetPath' contains forbidden XML construct '$forbidden'")
            }
        }
        if (lower.contains("<script") || lower.contains("</script")) {
            throw UnsafeSvgException("SVG asset '$assetPath' must not contain <script>")
        }
        // Reject any XML entity reference outside the 5 predefined XML entities or numeric char refs.
        var match = ENTITY_REF_REGEX.find(text)
        while (match != null) {
            val entityName = match.groupValues[1]
            if (entityName !in PREDEFINED_ENTITIES && !NUMERIC_ENTITY_REGEX.matches(entityName)) {
                throw UnsafeSvgException(
                    "SVG asset '$assetPath' contains disallowed XML entity '&$entityName;'"
                )
            }
            match = match.next()
        }
    }

    private fun parseHardenedXml(text: String, assetPath: String): Document {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        factory.isValidating = false
        factory.isExpandEntityReferences = false
        factory.isXIncludeAware = false
        factory.isIgnoringComments = true

        setFeatureQuietly(factory, "http://apache.org/xml/features/disallow-doctype-decl", true)
        setFeatureQuietly(factory, "http://xml.org/sax/features/external-general-entities", false)
        setFeatureQuietly(factory, "http://xml.org/sax/features/external-parameter-entities", false)
        setFeatureQuietly(factory, "http://apache.org/xml/features/nonvalidating/load-external-dtd", false)

        return try {
            val builder = factory.newDocumentBuilder()
            builder.setEntityResolver { _, _ ->
                throw UnsafeSvgException("External XML entities are forbidden in '$assetPath'")
            }
            builder.parse(InputSource(StringReader(text)))
        } catch (e: UnsafeSvgException) {
            throw e
        } catch (e: Exception) {
            throw UnsafeSvgException("SVG asset '$assetPath' failed XML parsing: ${e.message}", e)
        }
    }

    private fun setFeatureQuietly(factory: DocumentBuilderFactory, feature: String, value: Boolean) {
        try {
            factory.setFeature(feature, value)
        } catch (_: ParserConfigurationException) {
            // Android's Expat/Harmony parser does not implement all Apache Xerces features; lexical checks already guard these.
        }
    }

    private fun validateAndSerializeElement(
        element: Element,
        isRoot: Boolean,
        depth: Int,
        counter: ElementCounter,
        assetPath: String,
        out: StringBuilder,
    ) {
        if (depth > MAX_DEPTH) {
            throw UnsafeSvgException("SVG asset '$assetPath' exceeds maximum nesting depth ($MAX_DEPTH)")
        }
        counter.count++
        if (counter.count > MAX_ELEMENTS) {
            throw UnsafeSvgException("SVG asset '$assetPath' exceeds maximum element count ($MAX_ELEMENTS)")
        }

        val localName = elementLocalName(element)
        if (localName !in ALLOWED_ELEMENTS) {
            throw UnsafeSvgException("SVG asset '$assetPath' contains disallowed element <$localName>")
        }
        if (element.namespaceURI != null && element.namespaceURI != SVG_NAMESPACE) {
            throw UnsafeSvgException(
                "SVG asset '$assetPath' element <$localName> uses disallowed namespace '${element.namespaceURI}'"
            )
        }

        val attrs = sortedMapOf<String, String>()
        if (isRoot) {
            attrs["xmlns"] = SVG_NAMESPACE
        }

        val nodeMap = element.attributes
        for (i in 0 until nodeMap.length) {
            val attr = nodeMap.item(i)
            val attrName = attr.nodeName
            val attrLocal = attr.localName ?: attrName
            val attrValue = attr.nodeValue ?: ""

            if (attrName == "xmlns" || attrName == "xmlns:svg") {
                if (attrValue != SVG_NAMESPACE) {
                    throw UnsafeSvgException(
                        "SVG asset '$assetPath' declares disallowed namespace '$attrValue'"
                    )
                }
                continue
            }
            if (attrName.startsWith("xmlns:")) {
                throw UnsafeSvgException(
                    "SVG asset '$assetPath' declares disallowed XML namespace prefix '$attrName'"
                )
            }
            if (attr.namespaceURI != null && attr.namespaceURI != SVG_NAMESPACE) {
                throw UnsafeSvgException(
                    "SVG asset '$assetPath' attribute '$attrName' uses disallowed namespace '${attr.namespaceURI}'"
                )
            }

            val lowerName = attrLocal.lowercase()
            if (lowerName.startsWith("on")) {
                throw UnsafeSvgException("SVG asset '$assetPath' contains forbidden event attribute '$attrName'")
            }
            if (lowerName in setOf("href", "src", "style", "action", "formaction")) {
                throw UnsafeSvgException("SVG asset '$assetPath' contains forbidden attribute '$attrName'")
            }
            if (attrLocal !in ALLOWED_ATTRIBUTES) {
                throw UnsafeSvgException("SVG asset '$assetPath' contains disallowed attribute '$attrName'")
            }

            validateAttributeValue(attrLocal, attrValue, assetPath)
            attrs[attrLocal] = attrValue
        }

        out.append('<').append(localName)
        for ((k, v) in attrs) {
            out.append(' ').append(k).append("=\"").append(escapeXml(v)).append('"')
        }

        val childNodes = element.childNodes
        var hasContent = false
        for (i in 0 until childNodes.length) {
            val child = childNodes.item(i)
            when (child.nodeType) {
                Node.ELEMENT_NODE -> hasContent = true
                Node.TEXT_NODE -> if (!child.nodeValue.isNullOrBlank()) hasContent = true
                Node.COMMENT_NODE -> Unit
                Node.ENTITY_REFERENCE_NODE -> throw UnsafeSvgException(
                    "SVG asset '$assetPath' contains forbidden entity reference node"
                )
                Node.PROCESSING_INSTRUCTION_NODE -> throw UnsafeSvgException(
                    "SVG asset '$assetPath' contains forbidden processing instruction"
                )
                Node.CDATA_SECTION_NODE -> throw UnsafeSvgException(
                    "SVG asset '$assetPath' contains forbidden CDATA section"
                )
                else -> throw UnsafeSvgException(
                    "SVG asset '$assetPath' contains disallowed XML node type ${child.nodeType}"
                )
            }
        }

        if (!hasContent) {
            out.append("/>")
            return
        }

        out.append('>')
        for (i in 0 until childNodes.length) {
            val child = childNodes.item(i)
            when (child.nodeType) {
                Node.ELEMENT_NODE -> validateAndSerializeElement(
                    element = child as Element,
                    isRoot = false,
                    depth = depth + 1,
                    counter = counter,
                    assetPath = assetPath,
                    out = out,
                )
                Node.TEXT_NODE -> {
                    val value = child.nodeValue.orEmpty()
                    if (localName == "title" || localName == "desc") {
                        out.append(escapeXml(value))
                    } else if (value.isNotBlank()) {
                        throw UnsafeSvgException(
                            "SVG asset '$assetPath' contains unexpected text inside <$localName>"
                        )
                    }
                }
                else -> Unit
            }
        }
        out.append("</").append(localName).append('>')
    }

    private fun validateAttributeValue(name: String, value: String, assetPath: String) {
        val lower = value.lowercase()
        for (token in FORBIDDEN_VALUE_TOKENS) {
            if (lower.contains(token)) {
                throw UnsafeSvgException(
                    "SVG asset '$assetPath' attribute '$name' contains forbidden value token '$token'"
                )
            }
        }
        if (lower.contains("url(")) {
            if (name !in URL_ALLOWED_ATTRS || !LOCAL_URL_REF_REGEX.matches(value.trim())) {
                throw UnsafeSvgException(
                    "SVG asset '$assetPath' attribute '$name' contains disallowed url() reference '$value'"
                )
            }
        }
    }

    private fun elementLocalName(element: Element): String =
        element.localName ?: element.tagName

    private fun escapeXml(value: String): String = buildString(value.length) {
        for (ch in value) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }

    private class ElementCounter {
        var count: Int = 0
    }
}
