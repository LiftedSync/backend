package com.lifted.service

import com.lifted.data.model.Platform
import com.lifted.data.model.VideoState
import com.lifted.data.repository.RoomRepository
import io.ktor.websocket.*
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.*

class RoomServiceTest {

    private fun mockSession(): WebSocketSession = mockk(relaxed = true)

    private lateinit var roomRepository: RoomRepository
    private lateinit var roomService: RoomService
    private lateinit var hostId: String
    private lateinit var joinerId: String
    private lateinit var anotherId: String

    @BeforeTest
    fun setUp() {
        roomRepository = RoomRepository()
        roomService = RoomService(roomRepository)
        val timestamp = System.nanoTime()
        hostId = "host-$timestamp"
        joinerId = "joiner-$timestamp"
        anotherId = "another-$timestamp"
    }

    @Test
    fun `createRoom creates room with valid ID`() {
        val room = roomService.createRoom(
            hostId = hostId,
            hostName = "TestHost",
            platform = Platform.YOUTUBE,
            session = mockSession()
        )

        assertNotNull(room)
        assertEquals(4, room.id.length)
        assertTrue(room.id.all { it in 'A'..'Z' }, "Room ID should be uppercase letters only")
    }

    @Test
    fun `createRoom adds host to room`() {
        val room = roomService.createRoom(
            hostId = hostId,
            hostName = "TestHost",
            platform = Platform.YOUTUBE,
            session = mockSession()
        )

        assertEquals(1, room.users.size)
        assertTrue(room.users.containsKey(hostId))
        assertEquals("TestHost", room.users[hostId]?.name)
    }

    @Test
    fun `createRoom stores the room and host in the repository`() {
        val room = roomService.createRoom(hostId, "TestHost", Platform.YOUTUBE, mockSession())

        assertSame(room, roomRepository.findById(room.id))
        assertSame(room, roomRepository.findByUserId(hostId))
    }

    @Test
    fun `createRoom retries with a new code when the generated one is taken`() {
        val repository = mockk<RoomRepository>()
        every { repository.insert(any()) } returnsMany listOf(false, true)

        val room = RoomService(repository).createRoom(hostId, "TestHost", Platform.YOUTUBE, mockSession())

        verify(exactly = 2) { repository.insert(any()) }
        assertEquals(hostId, room.hostId)
    }

    @Test
    fun `joinRoom passes the uppercased room ID and sanitized user to the repository`() {
        val repository = mockk<RoomRepository>(relaxed = true)

        RoomService(repository).joinRoom("abcd", joinerId, "  Joiner  ", mockSession())

        verify { repository.addUser("ABCD", match { it.id == joinerId && it.name == "Joiner" }) }
    }

    @Test
    fun `createRoom with currentTime sets it on the room`() {
        val room = roomService.createRoom(
            hostId = hostId,
            hostName = "TestHost",
            platform = Platform.YOUTUBE,
            session = mockSession(),
            currentTime = 99.5
        )

        assertEquals(99.5, room.currentTime)
    }

    @Test
    fun `createRoom without currentTime defaults to zero`() {
        val room = roomService.createRoom(
            hostId = hostId,
            hostName = "TestHost",
            platform = Platform.YOUTUBE,
            session = mockSession()
        )

        assertEquals(0.0, room.currentTime)
    }

    @Test
    fun `joinRoom returns room for valid ID`() {
        val createdRoom = roomService.createRoom(
            hostId = hostId,
            hostName = "TestHost",
            platform = Platform.YOUTUBE,
            session = mockSession()
        )

        val joinedRoom = roomService.joinRoom(
            roomId = createdRoom.id,
            userId = joinerId,
            userName = "Joiner",
            session = mockSession()
        )

        assertNotNull(joinedRoom)
        assertEquals(createdRoom.id, joinedRoom.id)
        assertEquals(2, joinedRoom.users.size)
    }

    @Test
    fun `joinRoom returns null for non-existent room`() {
        val room = roomService.joinRoom(
            roomId = "ZZZZ",
            userId = joinerId,
            userName = "TestUser",
            session = mockSession()
        )

        assertNull(room)
    }

    @Test
    fun `leaveRoom removes user`() {
        val room = roomService.createRoom(
            hostId = hostId,
            hostName = "TestHost",
            platform = Platform.YOUTUBE,
            session = mockSession()
        )

        roomService.joinRoom(room.id, joinerId, "Joiner", mockSession())
        assertEquals(2, room.users.size)

        val [leftRoom, leftUser] = assertNotNull(roomService.leaveRoom(joinerId))

        assertEquals("Joiner", leftUser.name)
        assertEquals(1, leftRoom.users.size)
        assertFalse(leftRoom.users.containsKey(joinerId))
    }

    @Test
    fun `leaveRoom deletes empty room`() {
        val room = roomService.createRoom(
            hostId = hostId,
            hostName = "TestHost",
            platform = Platform.YOUTUBE,
            session = mockSession()
        )
        val roomId = room.id

        assertNotNull(roomService.leaveRoom(hostId))

        // Room should be deleted - verify by trying to join
        val joinAttempt = roomService.joinRoom(
            roomId = roomId,
            userId = anotherId,
            userName = "Another",
            session = mockSession()
        )
        assertNull(joinAttempt, "Room should have been deleted")
    }

    @Test
    fun `updateState updates state`() {
        val room = roomService.createRoom(
            hostId = hostId,
            hostName = "TestHost",
            platform = Platform.YOUTUBE,
            session = mockSession()
        )

        assertEquals(VideoState.PAUSED, room.currentState)
        assertEquals(0.0, room.currentTime)

        roomService.updateState(hostId, VideoState.PLAYING, 42.5)

        val updatedRoom = roomService.getRoomForUser(hostId)
        assertNotNull(updatedRoom)
        assertEquals(VideoState.PLAYING, updatedRoom.currentState)
        assertEquals(42.5, updatedRoom.currentTime)
    }

    @Test
    fun `joinRoom ignores case of room ID`() {
        val room = roomService.createRoom(hostId, "TestHost", Platform.YOUTUBE, mockSession())

        val joinedRoom = roomService.joinRoom(room.id.lowercase(), joinerId, "Joiner", mockSession())

        assertNotNull(joinedRoom)
        assertEquals(room.id, joinedRoom.id)
    }

    @Test
    fun `leaveRoom keeps room while users remain`() {
        val room = roomService.createRoom(hostId, "TestHost", Platform.YOUTUBE, mockSession())
        roomService.joinRoom(room.id, joinerId, "Joiner", mockSession())

        roomService.leaveRoom(hostId)

        assertEquals(1, roomService.getRoomCount())
        assertEquals(room.id, roomService.getRoomForUser(joinerId)?.id)
    }

    @Test
    fun `leaveRoom returns null for user not in a room`() {
        assertNull(roomService.leaveRoom(anotherId))
    }

    @Test
    fun `updateState returns null for user not in a room`() {
        assertNull(roomService.updateState(anotherId, VideoState.PLAYING, 1.0))
    }

    @Test
    fun `navigate with matching URL resets playback to paused at zero`() {
        val room = roomService.createRoom(hostId, "TestHost", Platform.YOUTUBE, mockSession(), currentTime = 120.0)
        roomService.updateState(hostId, VideoState.PLAYING, 130.0)

        val result = roomService.navigate(hostId, "https://youtube.com/watch?v=new")

        assertIs<NavigateResult.Success>(result)
        assertEquals(room.id, result.room.id)
        assertEquals(VideoState.PAUSED, room.currentState)
        assertEquals(0.0, room.currentTime)
    }

    @Test
    fun `navigate with currentTime pauses playback at that time`() {
        val room = roomService.createRoom(hostId, "TestHost", Platform.YOUTUBE, mockSession(), currentTime = 120.0)
        roomService.updateState(hostId, VideoState.PLAYING, 130.0)

        val result = roomService.navigate(hostId, "https://youtube.com/watch?v=new", currentTime = 54.25)

        assertIs<NavigateResult.Success>(result)
        assertEquals(room.id, result.room.id)
        assertEquals(VideoState.PAUSED, room.currentState)
        assertEquals(54.25, room.currentTime)
    }

    @Test
    fun `navigate clamps negative and non-finite currentTime to zero`() {
        val room = roomService.createRoom(hostId, "TestHost", Platform.YOUTUBE, mockSession())

        val negativeResult = roomService.navigate(hostId, "https://youtube.com/watch?v=new1", currentTime = -5.0)
        assertIs<NavigateResult.Success>(negativeResult)
        assertEquals(0.0, room.currentTime)

        val nanResult = roomService.navigate(hostId, "https://youtube.com/watch?v=new2", currentTime = Double.NaN)
        assertIs<NavigateResult.Success>(nanResult)
        assertEquals(0.0, room.currentTime)
    }

    @Test
    fun `navigate with URL of another platform changes nothing`() {
        val room = roomService.createRoom(hostId, "TestHost", Platform.YOUTUBE, mockSession())
        roomService.updateState(hostId, VideoState.PLAYING, 30.0)

        val result = roomService.navigate(hostId, "https://netflix.com/watch/123")

        assertEquals(NavigateResult.InvalidUrl(Platform.YOUTUBE), result)
        assertEquals(VideoState.PLAYING, room.currentState)
        assertEquals(30.0, room.currentTime)
    }

    @Test
    fun `navigate returns NotInRoom for user not in a room`() {
        assertEquals(NavigateResult.NotInRoom, roomService.navigate(anotherId, "https://youtube.com/watch?v=x"))
    }

    @Test
    fun `leaveRoom removes user from the user index`() {
        val room = roomService.createRoom(hostId, "TestHost", Platform.YOUTUBE, mockSession())
        roomService.joinRoom(room.id, joinerId, "Joiner", mockSession())

        roomService.leaveRoom(joinerId)

        assertNull(roomService.getRoomForUser(joinerId))
    }

    @Test
    fun `getAllRooms and getRoomCount return all rooms`() {
        val first = roomService.createRoom(hostId, "Host1", Platform.YOUTUBE, mockSession())
        val second = roomService.createRoom(anotherId, "Host2", Platform.NETFLIX, mockSession())

        assertEquals(2, roomService.getRoomCount())
        assertEquals(setOf(first.id, second.id), roomService.getAllRooms().map { it.id }.toSet())
    }

    @Test
    fun `liveTime advances while playing and stays fixed while paused`() {
        var now = 10_000L
        val timedService = RoomService(RoomRepository(), clock = { now })
        val room = timedService.createRoom(hostId, "Host", Platform.YOUTUBE, mockSession(), currentTime = 10.0)

        now = 15_000L
        assertEquals(10.0, room.liveTime(now), 0.001)

        timedService.updateState(hostId, VideoState.PLAYING, 20.0)
        assertEquals(15_000L, room.updatedAt)
        assertEquals(1L, room.stateVersion)

        now = 18_500L
        assertEquals(23.5, room.liveTime(now), 0.001)

        timedService.updateState(hostId, VideoState.PAUSED, 23.5)
        assertEquals(18_500L, room.updatedAt)
        assertEquals(2L, room.stateVersion)

        now = 25_000L
        assertEquals(23.5, room.liveTime(now), 0.001)
    }

    @Test
    fun `navigate increments stateVersion and updates timestamp`() {
        var now = 5_000L
        val timedService = RoomService(RoomRepository(), clock = { now })
        val room = timedService.createRoom(hostId, "Host", Platform.YOUTUBE, mockSession())
        assertEquals(0L, room.stateVersion)

        now = 9_000L
        timedService.navigate(hostId, "https://youtube.com/watch?v=next")

        assertEquals(1L, room.stateVersion)
        assertEquals(9_000L, room.updatedAt)
        assertEquals(0.0, room.liveTime(12_000L), 0.001)
    }

    @Test
    fun `changePlatform updates platform and pauses at currentTime`() {
        val room = roomService.createRoom(hostId, "TestHost", Platform.YOUTUBE, mockSession(), currentTime = 120.0)
        roomService.updateState(hostId, VideoState.PLAYING, 130.0)

        val result = roomService.changePlatform(
            userId = hostId,
            platform = Platform.NETFLIX,
            url = "https://www.netflix.com/watch/123",
            currentTime = 45.5
        )

        assertIs<ChangePlatformResult.Success>(result)
        assertEquals(room.id, result.room.id)
        assertEquals(Platform.NETFLIX, room.platform)
        assertEquals(VideoState.PAUSED, room.currentState)
        assertEquals(45.5, room.currentTime)
    }

    @Test
    fun `changePlatform clamps negative currentTime to zero`() {
        val room = roomService.createRoom(hostId, "TestHost", Platform.YOUTUBE, mockSession())

        val result = roomService.changePlatform(
            userId = hostId,
            platform = Platform.CRUNCHYROLL,
            url = "https://www.crunchyroll.com/watch/abc",
            currentTime = -10.0
        )

        assertIs<ChangePlatformResult.Success>(result)
        assertEquals(Platform.CRUNCHYROLL, room.platform)
        assertEquals(0.0, room.currentTime)
    }

    @Test
    fun `changePlatform with non-matching URL changes nothing`() {
        val room = roomService.createRoom(hostId, "TestHost", Platform.YOUTUBE, mockSession())
        roomService.updateState(hostId, VideoState.PLAYING, 30.0)

        val result = roomService.changePlatform(
            userId = hostId,
            platform = Platform.NETFLIX,
            url = "https://www.youtube.com/watch?v=abc",
            currentTime = 12.0
        )

        assertEquals(ChangePlatformResult.InvalidUrl(Platform.NETFLIX), result)
        assertEquals(Platform.YOUTUBE, room.platform)
        assertEquals(VideoState.PLAYING, room.currentState)
        assertEquals(30.0, room.currentTime)
    }

    @Test
    fun `changePlatform returns NotInRoom for user not in a room`() {
        assertEquals(
            ChangePlatformResult.NotInRoom,
            roomService.changePlatform(anotherId, Platform.NETFLIX, "https://www.netflix.com/watch/1")
        )
    }

    @Test
    fun `changePlatform increments stateVersion and updates timestamp`() {
        var now = 5_000L
        val timedService = RoomService(RoomRepository(), clock = { now })
        val room = timedService.createRoom(hostId, "Host", Platform.YOUTUBE, mockSession())
        assertEquals(0L, room.stateVersion)

        now = 9_000L
        timedService.changePlatform(hostId, Platform.PRIMEVIDEO, "https://www.primevideo.com/detail/1", 25.0)

        assertEquals(1L, room.stateVersion)
        assertEquals(9_000L, room.updatedAt)
        assertEquals(Platform.PRIMEVIDEO, room.platform)
        assertEquals(25.0, room.liveTime(12_000L), 0.001)
    }

    @Test
    fun `sanitizes non-finite currentTime to zero across operations`() {
        val room = roomService.createRoom(hostId, "Host", Platform.YOUTUBE, mockSession(), currentTime = Double.NaN)
        assertEquals(0.0, room.currentTime)

        roomService.updateState(hostId, VideoState.PLAYING, Double.POSITIVE_INFINITY)
        assertEquals(0.0, room.currentTime)

        roomService.changePlatform(hostId, Platform.NETFLIX, "https://www.netflix.com/watch/1", Double.NEGATIVE_INFINITY)
        assertEquals(0.0, room.currentTime)
    }

    @Test
    fun `sanitizes blank and overly long usernames`() {
        val longName = "A".repeat(100)
        val room = roomService.createRoom(hostId, "   $longName   ", Platform.YOUTUBE, mockSession())
        assertEquals(32, room.users[hostId]?.name?.length)

        roomService.joinRoom(room.id, joinerId, "   ", mockSession())
        assertEquals("Guest", room.users[joinerId]?.name)
    }

    @Test
    fun `rejects overly long URLs on navigate and changePlatform`() {
        roomService.createRoom(hostId, "Host", Platform.YOUTUBE, mockSession())
        val longUrl = "https://www.youtube.com/watch?v=" + "a".repeat(3000)

        assertEquals(NavigateResult.InvalidUrl(Platform.YOUTUBE), roomService.navigate(hostId, longUrl))
        assertEquals(
            ChangePlatformResult.InvalidUrl(Platform.YOUTUBE),
            roomService.changePlatform(hostId, Platform.YOUTUBE, longUrl)
        )
    }
}
