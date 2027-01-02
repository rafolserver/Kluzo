package de.mm20.launcher2.applications

import de.mm20.launcher2.search.StringNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class AppSearchIndexTest {

    private class CountingNormalizer(
        override var id: String = "norm-v1",
    ) : StringNormalizer {
        val calls = mutableListOf<String>()

        override fun normalize(input: String): String {
            calls.add(input)
            return input.lowercase(Locale.ROOT)
                .replace("á", "a")
                .replace("é", "e")
                .replace("í", "i")
                .replace("ó", "o")
                .replace("ú", "u")
                .replace("ã", "a")
                .replace("ç", "c")
        }
    }

    @Test
    fun normalizesItemsOnlyOnceAcrossRepeatedQueries() {
        val normalizer = CountingNormalizer()
        val index = AppSearchIndex<String>(normalizer)

        val entries = listOf(
            index.createEntry(
                item = "app1",
                label = "Câmera",
                aliases = listOf("Foto"),
                keywords = listOf("camera", "snap"),
            ),
            index.createEntry(
                item = "app2",
                label = "Configurações",
                aliases = listOf("Ajustes"),
                keywords = listOf("settings", "preferences"),
            ),
        )

        val callsAtLoad = normalizer.calls.size
        assertTrue(callsAtLoad > 0)
        normalizer.calls.clear()

        val first = index.scoreEntries(entries, "Ajustes")
        assertEquals(listOf("Ajustes"), normalizer.calls)
        assertEquals(listOf("app2"), first.map { it.first })

        normalizer.calls.clear()
        val second = index.scoreEntries(entries, "camera")
        assertEquals(listOf("camera"), normalizer.calls)
        assertEquals(listOf("app1"), second.map { it.first })

        normalizer.calls.clear()
        val third = index.scoreEntries(entries, "snap")
        assertEquals(listOf("snap"), normalizer.calls)
        assertEquals(listOf("app1"), third.map { it.first })
    }

    @Test
    fun renormalizesAutomaticallyWhenNormalizerIdChanges() {
        val normalizer = CountingNormalizer(id = "norm-v1")
        val index = AppSearchIndex<String>(normalizer)

        val entries = listOf(
            index.createEntry(item = "app1", label = "Notas", aliases = listOf("Bloco")),
        )
        normalizer.calls.clear()

        // Same normalizer id => zero item re-normalizations
        val unchanged = index.refreshIfNormalizerChanged(entries)
        assertTrue(unchanged === entries)
        assertTrue(normalizer.calls.isEmpty())

        // Changing id triggers re-normalization
        normalizer.id = "norm-v2"
        val refreshed = index.refreshIfNormalizerChanged(entries)
        assertFalse(refreshed === entries)
        assertEquals("norm-v2", refreshed.single().normalizerId)
        assertEquals(listOf("Notas", "Bloco"), normalizer.calls)
    }

    @Test
    fun shortQueriesDoNotMatchPackageKeywords() {
        val normalizer = CountingNormalizer()
        val index = AppSearchIndex<String>(normalizer)

        val entries = listOf(
            index.createEntry(
                item = "whatsapp",
                label = "Mensagens",
                keywords = listOf("whatsapp", "messenger"),
            ),
        )

        // 2-character query must not match secondary keyword
        val shortResult = index.scoreEntries(entries, "wh")
        assertTrue(shortResult.isEmpty())

        // 3+ character query matches secondary keyword
        val longResult = index.scoreEntries(entries, "wha")
        assertEquals(listOf("whatsapp"), longResult.map { it.first })
    }

    @Test
    fun keywordExtractorFiltersBoilerplateAndSplitsCamelCase() {
        val keywords = AppKeywordExtractor.extractKeywords(
            packageName = "com.android.google.myPhotoEditor_beta",
            label = "Editor",
        )
        assertTrue(keywords.contains("Photo"))
        assertTrue(keywords.contains("beta"))
        assertFalse(keywords.contains("com"))
        assertFalse(keywords.contains("android"))
        assertFalse(keywords.contains("google"))
        assertFalse(keywords.contains("Editor"))

        val aliases = AppKeywordExtractor.extractAliases(
            className = "com.example.CameraShortcutAlias",
            targetActivity = "com.example.MainActivity",
            labelOverride = "Câmera Rápida",
        )
        assertEquals(listOf("Câmera Rápida", "CameraShortcut"), aliases)
    }
}
