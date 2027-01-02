package de.mm20.launcher2.services.extensions

import de.mm20.launcher2.extensions.runtime.ExtensionNotificationsBridge
import de.mm20.launcher2.services.extensions.commands.ExtensionCommandRepository
import de.mm20.launcher2.services.extensions.commands.ExtensionCommandRepositoryImpl
import de.mm20.launcher2.services.extensions.reminders.LocalExtensionReminderScheduler
import de.mm20.launcher2.services.extensions.reminders.ReminderWorkBackend
import de.mm20.launcher2.services.extensions.reminders.WorkManagerReminderBackend
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

val extensionsServiceModule = module {
    single<ReminderWorkBackend> { WorkManagerReminderBackend(androidContext()) }
    single { LocalExtensionReminderScheduler(backend = get()) }
    single<ExtensionNotificationsBridge> { get<LocalExtensionReminderScheduler>() }
    single(createdAtStart = true) {
        ExtensionRuntimeCoordinator(
            registry = get(),
            sandbox = get(),
            storage = get(),
            settingsStore = get(),
            termuxBridge = getOrNull(),
            reminderBackend = getOrNull(),
        )
    }
    single<ExtensionCommandRepository> {
        ExtensionCommandRepositoryImpl(
            registry = get(),
            coordinator = get(),
            sandbox = get(),
        )
    }
}
