package com.lifted.endpoint

import com.lifted.data.dto.RoomCountDto
import com.lifted.data.dto.RoomDto
import com.lifted.data.model.Platform
import com.lifted.data.model.VideoState
import com.lifted.module
import com.lifted.service.RoomService
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.config.*
import io.ktor.server.config.yaml.*
import io.ktor.server.testing.*
import io.mockk.mockk
import kotlinx.serialization.json.Json
import org.koin.ktor.ext.get
import kotlin.io.path.createTempFile
import kotlin.io.path.deleteIfExists
import kotlin.io.path.pathString
import kotlin.io.path.writeText
import kotlin.test.*

class AdminRoutesTest {

    private val json = Json { ignoreUnknownKeys = true }

    private val adminConfig = MapApplicationConfig(
        "adminAuth.username" to "admin",
        "adminAuth.password" to "admin"
    )

    /** Starts the app and returns the [RoomService] instance it got from Koin, so tests can seed rooms. */
    private suspend fun ApplicationTestBuilder.startAdminApp(): RoomService {
        environment { config = adminConfig }
        lateinit var roomService: RoomService
        application {
            module()
            roomService = get()
        }
        startApplication()
        return roomService
    }

    @Test
    fun `rooms count returns zero when no rooms`() = testApplication {
        environment { config = adminConfig }
        application { module() }

        val response = client.get("/admin/rooms/count") {
            basicAuth("admin", "admin")
        }

        assertEquals(HttpStatusCode.OK, response.status)
        val body = json.decodeFromString<RoomCountDto>(response.bodyAsText())
        assertEquals(0, body.count)
    }

    @Test
    fun `rooms count returns correct count after creating rooms`() = testApplication {
        val roomService = startAdminApp()

        val host1 = "admin-test-host1-${System.nanoTime()}"
        val host2 = "admin-test-host2-${System.nanoTime()}"

        roomService.createRoom(host1, "Host1", Platform.YOUTUBE, mockk(relaxed = true))
        roomService.createRoom(host2, "Host2", Platform.NETFLIX, mockk(relaxed = true))

        val response = client.get("/admin/rooms/count") {
            basicAuth("admin", "admin")
        }

        assertEquals(HttpStatusCode.OK, response.status)
        val body = json.decodeFromString<RoomCountDto>(response.bodyAsText())
        assertEquals(2, body.count)
    }

    @Test
    fun `rooms list returns empty list when no rooms`() = testApplication {
        environment { config = adminConfig }
        application { module() }

        val response = client.get("/admin/rooms") {
            basicAuth("admin", "admin")
        }

        assertEquals(HttpStatusCode.OK, response.status)
        val body = json.decodeFromString<List<RoomDto>>(response.bodyAsText())
        assertTrue(body.isEmpty())
    }

    @Test
    fun `rooms list returns room details`() = testApplication {
        val roomService = startAdminApp()

        val hostId = "admin-test-host-${System.nanoTime()}"
        val joinerId = "admin-test-joiner-${System.nanoTime()}"

        val room = roomService.createRoom(hostId, "Alice", Platform.YOUTUBE, mockk(relaxed = true), 45.0)
        roomService.joinRoom(room.id, joinerId, "Bob", mockk(relaxed = true))
        roomService.updateState(hostId, VideoState.PLAYING, 50.0)

        val response = client.get("/admin/rooms") {
            basicAuth("admin", "admin")
        }

        assertEquals(HttpStatusCode.OK, response.status)
        val rooms = json.decodeFromString<List<RoomDto>>(response.bodyAsText())
        assertEquals(1, rooms.size)

        val dto = rooms[0]
        assertEquals(room.id, dto.id)
        assertEquals(Platform.YOUTUBE, dto.platform)
        assertEquals(hostId, dto.hostId)
        assertEquals(VideoState.PLAYING, dto.currentState)
        assertEquals(50.0, dto.currentTime)
        assertEquals(2, dto.users.size)
        assertTrue(dto.users.any { it.name == "Alice" })
        assertTrue(dto.users.any { it.name == "Bob" })
    }

    @Test
    fun `returns 401 when no credentials provided`() = testApplication {
        environment { config = adminConfig }
        application { module() }

        val response = client.get("/admin/rooms/count")

        assertEquals(HttpStatusCode.Unauthorized, response.status)
    }

    @Test
    fun `returns 401 when wrong credentials provided`() = testApplication {
        environment { config = adminConfig }
        application { module() }

        val response = client.get("/admin/rooms/count") {
            basicAuth("test", "test")
        }

        assertEquals(HttpStatusCode.Unauthorized, response.status)
    }

    @Test
    fun `returns 401 for rooms list without credentials`() = testApplication {
        environment { config = adminConfig }
        application { module() }

        val response = client.get("/admin/rooms")

        assertEquals(HttpStatusCode.Unauthorized, response.status)
    }

    @Test
    fun `admin endpoints disabled when credentials not configured`() = testApplication {
        environment { config = MapApplicationConfig() }
        application { module() }

        val response = client.get("/admin/rooms/count") {
            basicAuth("admin", "admin")
        }

        assertEquals(HttpStatusCode.NotFound, response.status)
    }

    @Test
    fun `admin endpoints disabled when the environment variables are not set`() {
        val file = createTempFile(suffix = ".yaml")
        try {
            file.writeText(
                """
                adminAuth:
                    username: "${'$'}?LIFTED_TEST_UNSET_VARIABLE"
                    password: "${'$'}?LIFTED_TEST_UNSET_VARIABLE"
                """.trimIndent()
            )
            testApplication {
                environment { config = assertNotNull(YamlConfig(file.pathString)) }
                application { module() }

                val response = client.get("/admin/rooms/count") {
                    basicAuth("admin", "admin")
                }

                assertEquals(HttpStatusCode.NotFound, response.status)
            }
        } finally {
            file.deleteIfExists()
        }
    }

    @Test
    fun `admin endpoints disabled when credentials are blank`() = testApplication {
        environment { config = MapApplicationConfig("adminAuth.username" to "", "adminAuth.password" to "") }
        application { module() }

        val response = client.get("/admin/rooms/count") {
            basicAuth("", "")
        }

        assertEquals(HttpStatusCode.NotFound, response.status)
    }
}