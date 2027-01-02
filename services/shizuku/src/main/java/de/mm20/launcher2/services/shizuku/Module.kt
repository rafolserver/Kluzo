package de.mm20.launcher2.services.shizuku

import org.koin.dsl.module

val shizukuModule = module {
    single<ShizukuClient> { ShizukuClientImpl() }
}
