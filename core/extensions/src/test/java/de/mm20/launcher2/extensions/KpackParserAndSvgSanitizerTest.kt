package de.mm20.launcher2.extensions

import de.mm20.launcher2.extensions.kpack.KpackParser
import de.mm20.launcher2.extensions.kpack.SvgSanitizer
import de.mm20.launcher2.extensions.model.DisallowedEntryException
import de.mm20.launcher2.extensions.model.MalformedArchiveException
import de.mm20.launcher2.extensions.model.MissingRequiredEntryException
import de.mm20.launcher2.extensions.model.SizeLimitExceededException
import de.mm20.launcher2.extensions.model.UnsafeSvgException
import de.mm20.launcher2.extensions.model.ZipSlipException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class KpackParserAndSvgSanitizerTest {
    private val parser = KpackParser()

    private val validManifest = """
        {
          "schemaVersion": 1,
          "engineApiVersion": 1,
          "id": "com.rafol.kluzo.sample",
          "name": "Sample",
          "version": "1.0.0",
          "capabilities": [
            { "type": "storage:self", "reason": "Salvar estado local da extensão." }
          ]
        }
    """.trimIndent()

    private val validMainJs = """
        export function render(state, ctx) {
          return { type: "text", value: "ok" };
        }
    """.trimIndent()

    private val validSvg = """
        <svg viewBox="0 0 24 24" width="24" height="24" xmlns="http://www.w3.org/2000/svg">
          <defs>
            <clipPath id="drop"><path d="M12 2 L20 14 L4 14 Z"/></clipPath>
          </defs>
          <path d="M12 2 C12 2 4 12 4 16 C4 20 8 22 12 22 Z" fill="primary" clip-path="url(#drop)"/>
          <title>Drop &amp; Wave</title>
        </svg>
    """.trimIndent()

    @Test
    fun `parses valid kpack and computes deterministic sha256 regardless of zip entry order`() {
        val zipOrderA = buildZip(
            listOf(
                "manifest.json" to validManifest.toByteArray(),
                "main.js" to validMainJs.toByteArray(),
                "assets/" to null,
                "assets/icon.svg" to validSvg.toByteArray(),
            )
        )
        val zipOrderB = buildZip(
            listOf(
                "assets/icon.svg" to validSvg.toByteArray(),
                "main.js" to validMainJs.toByteArray(),
                "manifest.json" to validManifest.toByteArray(),
            )
        )

        val parsedA = parser.parse(ByteArrayInputStream(zipOrderA))
        val parsedB = parser.parse(ByteArrayInputStream(zipOrderB))

        assertEquals(parsedA.sha256, parsedB.sha256)
        assertEquals("com.rafol.kluzo.sample", parsedA.manifest.id)
        assertTrue(parsedA.files.containsKey("assets/icon.svg"))
        assertEquals(64, parsedA.sha256.length)
    }

    @Test(expected = ZipSlipException::class)
    fun `rejects parent traversal zip slip entry`() {
        val zip = buildZip(
            listOf(
                "manifest.json" to validManifest.toByteArray(),
                "main.js" to validMainJs.toByteArray(),
                "../evil.js" to "bad".toByteArray(),
            )
        )
        parser.parse(ByteArrayInputStream(zip))
    }

    @Test(expected = ZipSlipException::class)
    fun `rejects nested zip slip inside assets`() {
        val zip = buildZip(
            listOf(
                "manifest.json" to validManifest.toByteArray(),
                "main.js" to validMainJs.toByteArray(),
                "assets/../../evil.svg" to validSvg.toByteArray(),
            )
        )
        parser.parse(ByteArrayInputStream(zip))
    }

    @Test(expected = ZipSlipException::class)
    fun `rejects absolute unix path`() {
        val zip = buildZip(
            listOf(
                "manifest.json" to validManifest.toByteArray(),
                "main.js" to validMainJs.toByteArray(),
                "/etc/passwd" to "root".toByteArray(),
            )
        )
        parser.parse(ByteArrayInputStream(zip))
    }

    @Test(expected = ZipSlipException::class)
    fun `rejects backslash path separator`() {
        val zip = buildZip(
            listOf(
                "manifest.json" to validManifest.toByteArray(),
                "main.js" to validMainJs.toByteArray(),
                "assets\\icon.svg" to validSvg.toByteArray(),
            )
        )
        parser.parse(ByteArrayInputStream(zip))
    }

    @Test(expected = DisallowedEntryException::class)
    fun `rejects disallowed executable file`() {
        val zip = buildZip(
            listOf(
                "manifest.json" to validManifest.toByteArray(),
                "main.js" to validMainJs.toByteArray(),
                "payload.dex" to byteArrayOf(1, 2, 3),
            )
        )
        parser.parse(ByteArrayInputStream(zip))
    }

    @Test(expected = DisallowedEntryException::class)
    fun `rejects nested asset directory and non-svg assets`() {
        val zip = buildZip(
            listOf(
                "manifest.json" to validManifest.toByteArray(),
                "main.js" to validMainJs.toByteArray(),
                "assets/sub/icon.svg" to validSvg.toByteArray(),
            )
        )
        parser.parse(ByteArrayInputStream(zip))
    }

    @Test(expected = DisallowedEntryException::class)
    fun `rejects png asset`() {
        val zip = buildZip(
            listOf(
                "manifest.json" to validManifest.toByteArray(),
                "main.js" to validMainJs.toByteArray(),
                "assets/icon.png" to byteArrayOf(1, 2, 3),
            )
        )
        parser.parse(ByteArrayInputStream(zip))
    }

    @Test(expected = MissingRequiredEntryException::class)
    fun `rejects archive missing main js`() {
        val zip = buildZip(listOf("manifest.json" to validManifest.toByteArray()))
        parser.parse(ByteArrayInputStream(zip))
    }

    @Test(expected = MalformedArchiveException::class)
    fun `rejects duplicate entry`() {
        val raw = buildZip(
            listOf(
                "manifest.json" to validManifest.toByteArray(),
                "main.js" to validMainJs.toByteArray(),
                "ma1n.js" to validMainJs.toByteArray(),
            )
        )
        // Patch the 7-byte filename in local/central headers so ZipInputStream actually sees duplicate "main.js".
        val patched = raw.copyOf()
        val needle = "ma1n.js".toByteArray(Charsets.US_ASCII)
        val replacement = "main.js".toByteArray(Charsets.US_ASCII)
        var i = 0
        var occurrences = 0
        while (i <= patched.size - needle.size) {
            if ((needle.indices).all { patched[i + it] == needle[it] }) {
                replacement.copyInto(patched, i)
                occurrences++
                i += needle.size
            } else {
                i++
            }
        }
        assertTrue("Expected header occurrences to patch", occurrences >= 1)
        parser.parse(ByteArrayInputStream(patched))
    }

    @Test(expected = SizeLimitExceededException::class)
    fun `rejects zip bomb expanding past 5MB uncompressed`() {
        val hugeMainJs = ByteArray(6 * 1024 * 1024) { 'a'.code.toByte() }
        val zip = buildZip(
            listOf(
                "manifest.json" to validManifest.toByteArray(),
                "main.js" to hugeMainJs,
            )
        )
        assertTrue("Expected compressed zip to stay tiny (< 100 KB)", zip.size < 100_000)
        parser.parse(ByteArrayInputStream(zip))
    }

    @Test(expected = SizeLimitExceededException::class)
    fun `rejects compressed stream over 5MB`() {
        val entryWithExtra = ByteArrayOutputStream().apply {
            val zos = ZipOutputStream(this)
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(validManifest.toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("main.js"))
            val rand = java.util.Random(42)
            val chunk = ByteArray(1024 * 1024)
            // Write 6 x 1MB random chunks so compressed size itself exceeds 5 MB.
            repeat(6) {
                rand.nextBytes(chunk)
                zos.write(chunk)
            }
            zos.closeEntry()
            zos.close()
        }.toByteArray()
        assertTrue(entryWithExtra.size > 5 * 1024 * 1024)
        parser.parse(ByteArrayInputStream(entryWithExtra))
    }

    @Test
    fun `svg sanitizer accepts clean static svg`() {
        val sanitized = SvgSanitizer.sanitize(validSvg.toByteArray(), "assets/icon.svg").toString(Charsets.UTF_8)
        assertTrue(sanitized.contains("xmlns=\"http://www.w3.org/2000/svg\""))
        assertTrue(sanitized.contains("Drop &amp; Wave"))
    }

    @Test(expected = UnsafeSvgException::class)
    fun `svg sanitizer rejects oversized svg over 64KB`() {
        val pad = "M0 0 ".repeat(14_000)
        val bigSvg = "<svg viewBox=\"0 0 10 10\"><path d=\"$pad\"/></svg>"
        SvgSanitizer.sanitize(bigSvg.toByteArray(), "assets/big.svg")
    }

    @Test(expected = UnsafeSvgException::class)
    fun `svg sanitizer rejects script element`() {
        val bad = """<svg viewBox="0 0 10 10"><script>alert(1)</script></svg>"""
        SvgSanitizer.sanitize(bad.toByteArray(), "assets/bad.svg")
    }

    @Test(expected = UnsafeSvgException::class)
    fun `svg sanitizer rejects XXE doctype and entity`() {
        val bad = """
            <!DOCTYPE svg [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
            <svg viewBox="0 0 10 10"><title>&xxe;</title></svg>
        """.trimIndent()
        SvgSanitizer.sanitize(bad.toByteArray(), "assets/xxe.svg")
    }

    @Test(expected = UnsafeSvgException::class)
    fun `svg sanitizer rejects custom named entity even without doctype`() {
        val bad = """<svg viewBox="0 0 10 10"><title>&custom;</title></svg>"""
        SvgSanitizer.sanitize(bad.toByteArray(), "assets/ent.svg")
    }

    @Test(expected = UnsafeSvgException::class)
    fun `svg sanitizer rejects event handler attribute`() {
        val bad = """<svg viewBox="0 0 10 10" onload="evil()"><circle cx="5" cy="5" r="4"/></svg>"""
        SvgSanitizer.sanitize(bad.toByteArray(), "assets/onload.svg")
    }

    @Test(expected = UnsafeSvgException::class)
    fun `svg sanitizer rejects foreignObject`() {
        val bad = """<svg viewBox="0 0 10 10"><foreignObject width="10" height="10"/></svg>"""
        SvgSanitizer.sanitize(bad.toByteArray(), "assets/foreign.svg")
    }

    @Test(expected = UnsafeSvgException::class)
    fun `svg sanitizer rejects external image reference`() {
        val bad = """<svg viewBox="0 0 10 10"><image href="https://evil.example/x.png"/></svg>"""
        SvgSanitizer.sanitize(bad.toByteArray(), "assets/img.svg")
    }

    @Test(expected = UnsafeSvgException::class)
    fun `svg sanitizer rejects javascript url inside attribute`() {
        val bad = """<svg viewBox="0 0 10 10"><path d="M0 0" fill="url(javascript:alert(1))"/></svg>"""
        SvgSanitizer.sanitize(bad.toByteArray(), "assets/jsurl.svg")
    }

    private fun buildZip(entries: List<Pair<String, ByteArray?>>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                if (bytes != null) {
                    zip.write(bytes)
                }
                zip.closeEntry()
            }
        }
        return baos.toByteArray()
    }
}
