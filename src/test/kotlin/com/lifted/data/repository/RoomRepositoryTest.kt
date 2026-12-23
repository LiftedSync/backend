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

    @Test
    fun `insert removes user from previous room and deletes it when empty`() {
        repository.insert(roomWithHost("AAAA", "alice"))

        assertTrue(repository.insert(roomWithHost("BBBB", "alice")))

        assertNull(repository.findById("AAAA"))
        assertEquals("BBBB", repository.findByUserId("alice")?.id)
        assertEquals(1, repository.count())
    }

    @Test
    fun `addUser removes user from previous room and keeps non-empty old room`() {
        val roomA = roomWithHost("AAAA", "bob")
        repository.insert(roomA)
        repository.addUser("AAAA", user("alice", "Alice"))
        val roomB = roomWithHost("BBBB", "charlie")
        repository.insert(roomB)

        assertSame(roomB, repository.addUser("BBBB", user("alice", "Alice")))

        assertFalse(roomA.users.containsKey("alice"))
        assertTrue(roomB.users.containsKey("alice"))
        assertSame(roomB, repository.findByUserId("alice"))
    }

    @Test
    fun `addUser deletes previous room when moving its last user`() {
        repository.insert(roomWithHost("AAAA", "alice"))
        repository.insert(roomWithHost("BBBB", "bob"))

        assertNotNull(repository.addUser("BBBB", user("alice", "Alice")))

        assertNull(repository.findById("AAAA"))
        assertEquals(1, repository.count())
    }

    @Test
    fun `addUser for missing or same room leaves current membership intact`() {
        val roomA = roomWithHost("AAAA", "alice")
        repository.insert(roomA)

        assertNull(repository.addUser("ZZZZ", user("alice", "Alice")))
        assertSame(roomA, repository.findByUserId("alice"))

        assertSame(roomA, repository.addUser("AAAA", user("alice", "Alice2")))
        assertSame(roomA, repository.findById("AAAA"))
        assertEquals("Alice2", roomA.users["alice"]?.name)
    }
}
