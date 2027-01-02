package de.mm20.launcher2.data.customattrs.utils

import de.mm20.launcher2.data.customattrs.CustomAttributesRepository
import de.mm20.launcher2.search.SavableSearchable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

@Suppress("UNCHECKED_CAST")
fun <T : SavableSearchable> Flow<List<T>>.withCustomLabels(
    customAttributesRepository: CustomAttributesRepository,
): Flow<List<T>> = combine(this, customAttributesRepository.customLabelsAndTags) { items, snapshot ->
    val labelsByKey = snapshot.labelsByKey
    if (labelsByKey.isEmpty() || items.isEmpty()) {
        items
    } else {
        items.map { item ->
            val customLabel = labelsByKey[item.key]
            if (customLabel != null) {
                item.overrideLabel(customLabel) as T
            } else {
                item
            }
        }
    }
}