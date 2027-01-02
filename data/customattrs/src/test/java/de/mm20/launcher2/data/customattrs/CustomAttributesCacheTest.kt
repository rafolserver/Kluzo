package de.mm20.launcher2.data.customattrs

import de.mm20.launcher2.database.CustomAttrsDao
import de.mm20.launcher2.database.entities.CustomAttributeEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CustomAttributesCacheTest {

    private class FakeCustomAttrsDao(
        initialEntities: List<CustomAttributeEntity> = emptyList(),
    ) : CustomAttrsDao {
        val entitiesFlow = MutableStateFlow(initialEntities)
        var getAllCalls = 0
        var searchCalls = 0

        override fun getAllLabelsAndTags(): Flow<List<CustomAttributeEntity>> {
            getAllCalls++
            return entitiesFlow
        }

        override fun search(query: String): Flow<List<String>> {
            searchCalls++
            return emptyFlow()
        }

        override fun getCustomAttribute(key: String, type: String): Flow<CustomAttributeEntity?> = emptyFlow()
        override fun clearCustomAttribute(key: String, type: String) {}
        override fun setCustomAttribute(entity: CustomAttributeEntity) {}
        override suspend fun insertCustomAttributes(entities: List<CustomAttributeEntity>) {}
        override fun getCustomAttributes(keys: List<String>, type: String): Flow<List<CustomAttributeEntity>> = emptyFlow()
        override fun getAllTagsLike(like: String): Flow<List<String>> = emptyFlow()
        override fun getAllTags(): Flow<List<String>> = emptyFlow()
        override fun getItemsWithTag(tag: String): Flow<List<String>> = emptyFlow()
        override suspend fun removeTag(key: String, tag: String) {}
        override suspend fun insertTag(key: String, tag: String) {}
        override suspend fun renameTag(oldName: String, newName: String) {}
        override suspend fun deleteTag(tag: String) {}
    }

    @Test
    fun loadsOnceAndSearchesLabelsAndTagsPurelyInMemory() = runTest {
        val dao = FakeCustomAttrsDao(
            listOf(
                CustomAttributeEntity(key = "app://wa", type = "label", value = "ZapZap"),
                CustomAttributeEntity(key = "app://bank", type = "tag", value = "Finanças"),
                CustomAttributeEntity(key = "app://notes", type = "icon", value = "{}"),
            )
        )
        val cache = CustomAttributesCache(dao, backgroundScope)
        runCurrent()

        assertEquals(1, dao.getAllCalls)
        assertEquals(0, dao.searchCalls)
        assertEquals("ZapZap", cache.snapshot.value.labelsByKey["app://wa"])
        assertEquals(listOf("Finanças"), cache.snapshot.value.tagsByKey["app://bank"])
        assertNull(cache.snapshot.value.labelsByKey["app://notes"])

        assertEquals(listOf("app://wa"), cache.snapshot.value.searchKeys("zap"))
        assertEquals(listOf("app://bank"), cache.snapshot.value.searchKeys("finan"))
        assertTrue(cache.snapshot.value.searchKeys("   ").isEmpty())
        assertEquals(0, dao.searchCalls)
    }

    @Test
    fun optimisticMutationsUpdateSnapshotImmediately() = runTest {
        val dao = FakeCustomAttrsDao()
        val cache = CustomAttributesCache(dao, backgroundScope)
        runCurrent()

        cache.onSetCustomLabel("app://1", "Meu App")
        assertEquals("Meu App", cache.snapshot.value.labelsByKey["app://1"])
        assertEquals(listOf("app://1"), cache.snapshot.value.searchKeys("meu"))

        cache.onClearCustomLabel("app://1")
        assertNull(cache.snapshot.value.labelsByKey["app://1"])

        cache.onSetTags("app://2", listOf("Trabalho", "Diário"))
        assertEquals(listOf("Trabalho", "Diário"), cache.snapshot.value.tagsByKey["app://2"])

        cache.onAddTag("app://2", "Urgente")
        assertEquals(listOf("Trabalho", "Diário", "Urgente"), cache.snapshot.value.tagsByKey["app://2"])

        cache.onRenameTag("Trabalho", "Ofício")
        assertEquals(listOf("Ofício", "Diário", "Urgente"), cache.snapshot.value.tagsByKey["app://2"])
        assertEquals(listOf("app://2"), cache.snapshot.value.searchKeys("ofício"))
        assertTrue(cache.snapshot.value.searchKeys("trabalho").isEmpty())

        cache.onDeleteTag("Diário")
        assertEquals(listOf("Ofício", "Urgente"), cache.snapshot.value.tagsByKey["app://2"])

        cache.onSetItemsForTag("Ofício", listOf("app://3"))
        assertEquals(listOf("Urgente"), cache.snapshot.value.tagsByKey["app://2"])
        assertEquals(listOf("Ofício"), cache.snapshot.value.tagsByKey["app://3"])
    }
}
