package de.mm20.launcher2.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchFiltersTest {
    @Test
    fun offlineDefaultsDisableOnlineCategoriesAndKeepAllOfflineCategoriesEnabled() {
        val defaults = SearchFilters()

        assertFalse(defaults.allowNetwork)
        assertFalse(defaults.websites)
        assertFalse(defaults.articles)
        assertFalse(defaults.places)

        assertTrue(defaults.apps)
        assertTrue(defaults.files)
        assertTrue(defaults.shortcuts)
        assertTrue(defaults.contacts)
        assertTrue(defaults.events)
        assertTrue(defaults.tools)

        assertTrue(defaults.allCategoriesEnabled)
        assertEquals(6, defaults.enabledCategories)
    }
}
