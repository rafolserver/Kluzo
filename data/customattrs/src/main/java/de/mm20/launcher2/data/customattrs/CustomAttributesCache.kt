package de.mm20.launcher2.data.customattrs

import de.mm20.launcher2.database.CustomAttrsDao
import de.mm20.launcher2.database.entities.CustomAttributeEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale

data class CustomLabelsAndTagsSnapshot(
    val labelsByKey: Map<String, String> = emptyMap(),
    val tagsByKey: Map<String, List<String>> = emptyMap(),
) {
    private val normalizedLabelsByKey: Map<String, String> =
        labelsByKey.mapValues { (_, label) -> label.lowercase(Locale.ROOT) }

    private val normalizedTagsByKey: Map<String, List<String>> =
        tagsByKey.mapValues { (_, tags) -> tags.map { it.lowercase(Locale.ROOT) } }

    fun searchKeys(query: String): List<String> {
        if (query.isBlank()) return emptyList()
        val needle = query.lowercase(Locale.ROOT)
        val matches = LinkedHashSet<String>()
        for ((key, normalizedLabel) in normalizedLabelsByKey) {
            if (normalizedLabel.contains(needle)) {
                matches.add(key)
            }
        }
        for ((key, normalizedTags) in normalizedTagsByKey) {
            if (normalizedTags.any { it.contains(needle) }) {
                matches.add(key)
            }
        }
        return matches.toList()
    }

    fun withLabel(key: String, label: String): CustomLabelsAndTagsSnapshot {
        val updated = labelsByKey.toMutableMap()
        updated[key] = label
        return copy(labelsByKey = updated)
    }

    fun withoutLabel(key: String): CustomLabelsAndTagsSnapshot {
        if (!labelsByKey.containsKey(key)) return this
        val updated = labelsByKey.toMutableMap()
        updated.remove(key)
        return copy(labelsByKey = updated)
    }

    fun withTags(key: String, tags: List<String>): CustomLabelsAndTagsSnapshot {
        val updated = tagsByKey.toMutableMap()
        if (tags.isEmpty()) {
            updated.remove(key)
        } else {
            updated[key] = tags.distinct()
        }
        return copy(tagsByKey = updated)
    }

    fun withItemsForTag(tag: String, keys: List<String>): CustomLabelsAndTagsSnapshot {
        val updated = tagsByKey.toMutableMap()
        val iterator = updated.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val filtered = entry.value.filterNot { it == tag }
            if (filtered.isEmpty()) {
                iterator.remove()
            } else if (filtered.size != entry.value.size) {
                entry.setValue(filtered)
            }
        }
        for (key in keys) {
            val current = updated[key]
            updated[key] = if (current == null) {
                listOf(tag)
            } else if (current.contains(tag)) {
                current
            } else {
                current + tag
            }
        }
        return copy(tagsByKey = updated)
    }

    fun withAddedTag(key: String, tag: String): CustomLabelsAndTagsSnapshot {
        val current = tagsByKey[key]
        if (current != null && current.contains(tag)) return this
        val updated = tagsByKey.toMutableMap()
        updated[key] = if (current == null) listOf(tag) else current + tag
        return copy(tagsByKey = updated)
    }

    fun withRenamedTag(oldName: String, newName: String): CustomLabelsAndTagsSnapshot {
        if (oldName == newName) return this
        var changed = false
        val updated = tagsByKey.toMutableMap()
        for ((key, tags) in tagsByKey) {
            if (tags.contains(oldName)) {
                changed = true
                updated[key] = tags.map { if (it == oldName) newName else it }.distinct()
            }
        }
        return if (changed) copy(tagsByKey = updated) else this
    }

    fun withoutTag(tag: String): CustomLabelsAndTagsSnapshot {
        var changed = false
        val updated = tagsByKey.toMutableMap()
        val iterator = updated.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.value.contains(tag)) {
                changed = true
                val filtered = entry.value.filterNot { it == tag }
                if (filtered.isEmpty()) {
                    iterator.remove()
                } else {
                    entry.setValue(filtered)
                }
            }
        }
        return if (changed) copy(tagsByKey = updated) else this
    }

    companion object {
        fun fromEntities(entities: List<CustomAttributeEntity>): CustomLabelsAndTagsSnapshot {
            val labels = LinkedHashMap<String, String>()
            val tags = LinkedHashMap<String, MutableList<String>>()
            for (entity in entities) {
                when (entity.type) {
                    CustomAttributeType.Label.value -> {
                        labels[entity.key] = entity.value
                    }

                    CustomAttributeType.Tag.value -> {
                        val list = tags.getOrPut(entity.key) { mutableListOf() }
                        if (!list.contains(entity.value)) {
                            list.add(entity.value)
                        }
                    }
                }
            }
            return CustomLabelsAndTagsSnapshot(
                labelsByKey = labels,
                tagsByKey = tags.mapValues { it.value.toList() },
            )
        }
    }
}

internal class CustomAttributesCache(
    customAttrsDao: CustomAttrsDao,
    scope: CoroutineScope,
) {
    private val _snapshot = MutableStateFlow(CustomLabelsAndTagsSnapshot())
    val snapshot: StateFlow<CustomLabelsAndTagsSnapshot> = _snapshot.asStateFlow()

    init {
        scope.launch {
            customAttrsDao.getAllLabelsAndTags().collect { entities ->
                _snapshot.value = CustomLabelsAndTagsSnapshot.fromEntities(entities)
            }
        }
    }

    fun onSetCustomLabel(key: String, label: String) {
        _snapshot.update { it.withLabel(key, label) }
    }

    fun onClearCustomLabel(key: String) {
        _snapshot.update { it.withoutLabel(key) }
    }

    fun onSetTags(key: String, tags: List<String>) {
        _snapshot.update { it.withTags(key, tags) }
    }

    fun onSetItemsForTag(tag: String, keys: List<String>) {
        _snapshot.update { it.withItemsForTag(tag, keys) }
    }

    fun onAddTag(key: String, tag: String) {
        _snapshot.update { it.withAddedTag(key, tag) }
    }

    fun onRenameTag(oldName: String, newName: String) {
        _snapshot.update { it.withRenamedTag(oldName, newName) }
    }

    fun onDeleteTag(tag: String) {
        _snapshot.update { it.withoutTag(tag) }
    }
}
