package de.mm20.launcher2.services.termux

import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

val termuxModule = module {
    single { TermuxExecutionRegistry() }
    single { TermuxBridgeImpl(launcher = AndroidTermuxIntentLauncher(androidContext()), registry = get()) }
    single<TermuxBridge> { get<TermuxBridgeImpl>() }
    single<TermuxResultDispatcher> { get<TermuxBridgeImpl>() }
}
