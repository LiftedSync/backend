package com.lifted.di

import com.lifted.data.model.Platform
import com.lifted.data.repository.RoomRepository
import com.lifted.service.RoomService
import io.mockk.mockk
import org.koin.dsl.koinApplication
import kotlin.test.Test
import kotlin.test.assertSame

class KoinTest {

    @Test
    fun `appModule provides RoomRepository and RoomService as singletons`() {
        val koin = koinApplication { modules(appModule) }.koin

        try {
            assertSame(koin.get<RoomRepository>(), koin.get<RoomRepository>())
            assertSame(koin.get<RoomService>(), koin.get<RoomService>())
        } finally {
            koin.close()
        }
    }

    @Test
    fun `RoomService is wired to the RoomRepository singleton`() {
        val koin = koinApplication { modules(appModule) }.koin

        try {
            val room = koin.get<RoomService>().createRoom("host", "Host", Platform.YOUTUBE, mockk(relaxed = true))
            assertSame(room, koin.get<RoomRepository>().findById(room.id))
        } finally {
            koin.close()
        }
    }
}
