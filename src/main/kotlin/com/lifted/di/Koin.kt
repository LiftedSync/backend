package com.lifted.di

import com.lifted.data.repository.RoomRepository
import com.lifted.service.RoomService
import io.ktor.server.application.*
import org.koin.dsl.module
import org.koin.ktor.plugin.Koin
import org.koin.logger.slf4jLogger

val appModule = module {
    single { RoomRepository() }
    single { RoomService(get()) }
}

fun Application.configureKoin() {
    install(Koin) {
        slf4jLogger()
        modules(appModule)
    }
}
