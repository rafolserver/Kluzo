package de.mm20.launcher2.preferences

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map

class LauncherSettingsObserver internal constructor(
    dataStore: LauncherDataStore,
) {
    val changes: Flow<Unit> = dataStore.data
        .distinctUntilChanged()
        .drop(1)
        .map {}
}
