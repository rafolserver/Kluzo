package de.mm20.launcher2.extensions

import de.mm20.launcher2.extensions.importer.KpackSafImporter
import de.mm20.launcher2.extensions.kpack.KpackParser
import de.mm20.launcher2.extensions.runtime.AndroidAppProviderBridge
import de.mm20.launcher2.extensions.runtime.AndroidCalendarBridge
import de.mm20.launcher2.extensions.runtime.AndroidContactsBridge
import de.mm20.launcher2.extensions.runtime.AndroidExtensionToastSink
import de.mm20.launcher2.extensions.runtime.AndroidIntentBridge
import de.mm20.launcher2.extensions.runtime.ExtensionBridgeBundle
import de.mm20.launcher2.extensions.runtime.ExtensionNotificationsBridge
import de.mm20.launcher2.extensions.runtime.ExtensionSandboxEngine
import de.mm20.launcher2.extensions.runtime.NoOpNotificationsBridge
import de.mm20.launcher2.extensions.security.AndroidSignatureChecker
import de.mm20.launcher2.extensions.security.CapabilityGate
import de.mm20.launcher2.extensions.security.ExtensionPolicyProvider
import de.mm20.launcher2.extensions.security.SignatureChecker
import de.mm20.launcher2.extensions.storage.ExtensionPrivateStorage
import de.mm20.launcher2.extensions.storage.ExtensionRegistry
import de.mm20.launcher2.extensions.storage.ExtensionSettingsStore
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module
import java.io.File

val extensionsModule = module {
    single { KpackParser() }
    single<SignatureChecker> { AndroidSignatureChecker(androidContext()) }
    single { ExtensionRegistry(File(androidContext().filesDir, ExtensionConstants.EXTENSIONS_DIR_NAME)) }
    single<ExtensionPolicyProvider> { get<ExtensionRegistry>() }
    single { CapabilityGate(policyProvider = get(), signatureChecker = get()) }
    single { ExtensionPrivateStorage(registry = get(), capabilityGate = get()) }
    single { ExtensionSettingsStore(registry = get()) }
    single {
        KpackSafImporter(
            contentResolver = androidContext().contentResolver,
            parser = get(),
            registry = get(),
        )
    }
    single {
        ExtensionBridgeBundle(
            toastSink = AndroidExtensionToastSink(androidContext()),
            notifications = getOrNull<ExtensionNotificationsBridge>() ?: NoOpNotificationsBridge,
            contacts = AndroidContactsBridge(androidContext()),
            calendar = AndroidCalendarBridge(androidContext()),
            intent = AndroidIntentBridge(androidContext()),
            appProvider = AndroidAppProviderBridge(androidContext()),
        )
    }
    single {
        ExtensionSandboxEngine(
            registry = get(),
            capabilityGate = get(),
            privateStorage = get(),
            settingsStore = get(),
            bridges = get(),
            termuxBridge = getOrNull(),
            shizukuClient = getOrNull(),
        )
    }
    single {
        ExtensionManager(
            registry = get(),
            importer = get(),
            sandbox = get(),
            storage = get(),
            settingsStore = get(),
            capabilityGate = get(),
        )
    }
}
