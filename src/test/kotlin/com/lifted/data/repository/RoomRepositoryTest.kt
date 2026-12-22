package com.lifted.data.repository

import com.lifted.data.model.Platform
import com.lifted.data.model.Room
import com.lifted.data.model.User
import io.ktor.websocket.*
import io.mockk.mockk
import kotlin.test.*

class RoomRepositoryTest {

    private lateinit var repository: RoomRepository

    private fun user(id: String, name: String = id): User =
        User(id, name, mockk<WebSocketSession>(relaxed = true))

    private fun roomWithHost(id: String, hostId: String): Room =
        Room(id = id, platform = Platform.YOUTUBE, hostId = hostId).apply { users[hostId] = user(hostId) }

    @BeforeTest
    fun setUp() {
        repository = RoomRepository()
    }

    @Test
    fun `insert stores room and indexes its users`() {
        val room = roomWithHost("ABCD", "host")

        assertTrue(repository.insert(room))

        assertSame(room, repository.findById("ABCD"))
        assertSame(room, repository.findByUserId("host"))
        assertEquals(1, repository.count())
    }

    @Test
    fun `insert with taken ID returns false and keeps the original room`() {
        val original = roomWithHost("ABCD", "host1")
        repository.insert(original)

        assertFalse(repository.insert(roomWithHost("ABCD", "host2")))

        assertSame(original, repository.findById("ABCD"))
        assertNull(repository.findByUserId("host2"))
        assertEquals(1, repository.count())
    }

    @Test
    fun `addUser adds user to existing room and indexes it`() {
        val room = roomWithHost("ABCD", "host")
        repository.insert(room)

        val joined = repository.addUser("ABCD", user("guest", "Guest"))

        assertSame(room, joined)
        assertEquals("Guest", room.users["guest"]?.name)
        assertSame(room, repository.findByUserId("guest"))
    }

    @Test
    fun `addUser returns null for missing room and does not index the user`() {
        assertNull(repository.addUser("ZZZZ", user("guest")))
        assertNull(repository.findByUserId("guest"))
    }

    @Test
    fun `addUser matches the room ID exactly`() {
        repository.insert(roomWithHost("ABCD", "host"))

        assertNull(repository.addUser("abcd", user("guest")))
    }

    @Test
    fun `removeUser removes user and index but keeps room while users remain`() {
        val room = roomWithHost("ABCD", "host")
        repository.insert(room)
        repository.addUser("ABCD", user("guest", "Guest"))

        val [leftRoom, leftUser] = assertNotNull(repository.removeUser("guest"))

        assertSame(room, leftRoom)
        assertEquals("Guest", leftUser.name)
        assertFalse(room.users.containsKey("guest"))
        assertNull(repository.findByUserId("guest"))
        assertSame(room, repository.findById("ABCD"))
    }

    @Test
    fun `removeUser deletes the room once empty`() {
        repository.insert(roomWithHost("ABCD", "host"))

        assertNotNull(repository.removeUser("host"))

        assertNull(repository.findById("ABCD"))
        assertNull(repository.findByUserId("host"))
        assertEquals(0, repository.count())
    }

    @Test
    fun `removeUser returns null for user not in a room`() {
        assertNull(repository.removeUser("nobody"))
    }

    @Test
    fun `findAll and count return all rooms`() {
        repository.insert(roomWithHost("AAAA", "host1"))
        repository.insert(roomWithHost("BBBB", "host2"))

        assertEquals(2, repository.count())
        assertEquals(setOf("AAAA", "BBBB"), repository.findAll().map { it.id }.toSet())
    }
}
