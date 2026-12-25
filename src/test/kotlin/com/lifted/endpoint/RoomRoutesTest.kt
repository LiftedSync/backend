package com.lifted.endpoint

import com.lifted.data.model.Platform
import com.lifted.data.model.VideoState
import com.lifted.data.websocket.ErrorMessage
import com.lifted.data.websocket.NavigateAckMessage
import com.lifted.data.websocket.NavigateUpdateMessage
import com.lifted.data.websocket.PlatformChangedMessage
import com.lifted.data.websocket.RoomCreatedMessage
import com.lifted.data.websocket.RoomJoinedMessage
import com.lifted.data.websocket.SyncUpdateMessage
import com.lifted.data.websocket.UserLeftMessage
import com.lifted.module
import com.lifted.plugin.wsJson
import com.lifted.service.RoomService
import io.ktor.client.*
import io.ktor.client.plugins.websocket.*
import io.ktor.server.testing.*
import io.ktor.websocket.*
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.koin.ktor.ext.get
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds

class RoomRoutesTest {

    private fun websocketTest(block: suspend ApplicationTestBuilder.(HttpClient) -> Unit) = testApplication {
        application { module() }
        val client = createClient { install(WebSockets) }
        block(client)
    }

    private suspend fun awaitRoomCount(roomService: RoomService, expected: Int) {
        withTimeout(2000.milliseconds) {
            while (roomService.getRoomCount() != expected) delay(10.milliseconds)
        }
        assertEquals(expected, roomService.getRoomCount())
    }

    @Test
    fun `create room returns room ID`() = websocketTest { client ->
        client.webSocket("/ws") {
            // Send create_room message
            val createMsg = """{"type":"create_room","userName":"Alice","platform":"youtube"}"""
            send(Frame.Text(createMsg))

            // Should receive room_created
            val frame1 = incoming.receive() as Frame.Text
            val response1 = wsJson.decodeFromString<RoomCreatedMessage>(frame1.readText())
            assertEquals("room_created", response1.type)
            assertEquals(4, response1.roomId.length)
            assertTrue(response1.roomId.all { it in 'A'..'Z' })

            // Should also receive room_joined
            val frame2 = incoming.receive() as Frame.Text
            val response2 = wsJson.decodeFromString<RoomJoinedMessage>(frame2.readText())
            assertEquals("room_joined", response2.type)
            assertEquals(response1.roomId, response2.roomId)
            assertEquals(Platform.YOUTUBE, response2.platform)
        }
    }

    @Test
    fun `create room with currentTime returns that time in room_joined`() = websocketTest { client ->
        client.webSocket("/ws") {
            val createMsg = """{"type":"create_room","userName":"Alice","platform":"youtube","currentTime":75.3}"""
            send(Frame.Text(createMsg))

            // room_created
            incoming.receive()

            // room_joined should have the specified currentTime
            val frame = incoming.receive() as Frame.Text
            val response = wsJson.decodeFromString<RoomJoinedMessage>(frame.readText())
            assertEquals("room_joined", response.type)
            assertEquals(75.3, response.currentTime)
        }
    }

    @Test
    fun `create room without currentTime defaults to zero in room_joined`() = websocketTest { client ->
        client.webSocket("/ws") {
            val createMsg = """{"type":"create_room","userName":"Alice","platform":"youtube"}"""
            send(Frame.Text(createMsg))

            // room_created
            incoming.receive()

            // room_joined should default to 0.0
            val frame = incoming.receive() as Frame.Text
            val response = wsJson.decodeFromString<RoomJoinedMessage>(frame.readText())
            assertEquals("room_joined", response.type)
            assertEquals(0.0, response.currentTime)
        }
    }

    @Test
    fun `join room receives room state`() = websocketTest { client ->
        val roomIdDeferred = CompletableDeferred<String>()

        coroutineScope {
            // Host creates room and stays connected
            val hostJob = launch {
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"create_room","userName":"Host","platform":"youtube"}"""))
                    val frame = incoming.receive() as Frame.Text
                    val response = wsJson.decodeFromString<RoomCreatedMessage>(frame.readText())
                    roomIdDeferred.complete(response.roomId)
                    // Consume room_joined message
                    incoming.receive()
                    // Wait for guest to join (receive user_joined notification)
                    incoming.receive()
                    // Stay connected briefly
                    delay(100.milliseconds)
                }
            }

            // Another user joins after room is created
            val guestJob = launch {
                val roomId = roomIdDeferred.await()
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"join_room","roomId":"$roomId","userName":"Guest"}"""))

                    val frame = incoming.receive() as Frame.Text
                    val response = wsJson.decodeFromString<RoomJoinedMessage>(frame.readText())

                    assertEquals("room_joined", response.type)
                    assertEquals(roomId, response.roomId)
                    assertEquals(Platform.YOUTUBE, response.platform)
                    assertEquals(VideoState.PAUSED, response.state)
                    assertEquals(0.0, response.currentTime)
                    assertEquals(2, response.users.size)
                }
            }

            hostJob.join()
            guestJob.join()
        }
    }

    @Test
    fun `video update broadcasts to others`() = websocketTest { client ->
        val roomIdDeferred = CompletableDeferred<String>()
        val guestJoined = CompletableDeferred<Unit>()

        coroutineScope {
            // Host creates room, waits for guest, then sends video update
            val hostJob = launch {
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"create_room","userName":"Host","platform":"youtube"}"""))
                    val frame = incoming.receive() as Frame.Text
                    val response = wsJson.decodeFromString<RoomCreatedMessage>(frame.readText())
                    roomIdDeferred.complete(response.roomId)
                    // Consume room_joined
                    incoming.receive()
                    // Wait for guest to join (user_joined notification)
                    incoming.receive()
                    guestJoined.complete(Unit)
                    // Send video update
                    send(Frame.Text("""{"type":"video_update","state":"playing","currentTime":30.0}"""))
                    // Stay connected briefly
                    delay(100.milliseconds)
                }
            }

            // Guest joins and waits for sync
            val guestJob = launch {
                val roomId = roomIdDeferred.await()
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"join_room","roomId":"$roomId","userName":"Guest"}"""))
                    // Receive room_joined
                    incoming.receive()
                    // Wait until host knows we joined
                    guestJoined.await()
                    // Wait for sync_update from host
                    withTimeout(2000.milliseconds) {
                        val frame = incoming.receive() as Frame.Text
                        val response = wsJson.decodeFromString<SyncUpdateMessage>(frame.readText())

                        assertEquals("sync_update", response.type)
                        assertEquals(VideoState.PLAYING, response.state)
                        assertEquals(30.0, response.currentTime)
                    }
                }
            }

            hostJob.join()
            guestJob.join()
        }
    }

    @Test
    fun `join invalid room returns error`() = websocketTest { client ->
        client.webSocket("/ws") {
            // Try to join non-existent room
            send(Frame.Text("""{"type":"join_room","roomId":"ZZZZ","userName":"Guest"}"""))

            val frame = incoming.receive() as Frame.Text
            val response = wsJson.decodeFromString<ErrorMessage>(frame.readText())

            assertEquals("error", response.type)
            assertEquals("ROOM_NOT_FOUND", response.code)
            assertTrue(response.message.contains("ZZZZ"))
        }
    }

    @Test
    fun `disconnect cleans up user`() = websocketTest { client ->
        val roomIdDeferred = CompletableDeferred<String>()
        val guestDisconnected = CompletableDeferred<Unit>()
        val testComplete = CompletableDeferred<Unit>()

        coroutineScope {
            // Host creates room and stays connected throughout the test
            val hostJob = launch {
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"create_room","userName":"Host","platform":"youtube"}"""))
                    val frame = incoming.receive() as Frame.Text
                    val response = wsJson.decodeFromString<RoomCreatedMessage>(frame.readText())
                    roomIdDeferred.complete(response.roomId)
                    // Consume room_joined
                    incoming.receive()
                    // Wait for guest to join (user_joined)
                    incoming.receive()
                    // Wait for guest to disconnect (user_left)
                    incoming.receive()
                    guestDisconnected.complete(Unit)
                    // Wait for new guest to join (user_joined)
                    incoming.receive()
                    // Stay connected until test completes
                    testComplete.await()
                }
            }

            // Guest joins then disconnects
            val guestJob = launch {
                val roomId = roomIdDeferred.await()
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"join_room","roomId":"$roomId","userName":"Guest"}"""))
                    incoming.receive() // room_joined
                    // Disconnect by ending the block
                }
            }
            guestJob.join()

            // Wait for host to receive user_left
            guestDisconnected.await()

            // NewGuest joins - should not see disconnected Guest
            val newGuestJob = launch {
                val roomId = roomIdDeferred.await()
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"join_room","roomId":"$roomId","userName":"NewGuest"}"""))
                    val frame = incoming.receive() as Frame.Text
                    val response = wsJson.decodeFromString<RoomJoinedMessage>(frame.readText())

                    // Should have 2 users: host + new guest (disconnected guest should be gone)
                    assertEquals(2, response.users.size)
                    assertTrue(response.users.any { it.name == "Host" })
                    assertTrue(response.users.any { it.name == "NewGuest" })
                    assertFalse(response.users.any { it.name == "Guest" })
                }
            }
            newGuestJob.join()

            testComplete.complete(Unit)
            hostJob.join()
        }
    }

    @Test
    fun `navigate resets room time to zero`() = websocketTest { client ->
        val roomIdDeferred = CompletableDeferred<String>()
        val navigated = CompletableDeferred<Unit>()

        coroutineScope {
            // Host creates room with non-zero time, then navigates
            val hostJob = launch {
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"create_room","userName":"Host","platform":"youtube","currentTime":120.0}"""))
                    val frame1 = incoming.receive() as Frame.Text
                    val created = wsJson.decodeFromString<RoomCreatedMessage>(frame1.readText())
                    roomIdDeferred.complete(created.roomId)
                    incoming.receive() // room_joined

                    // Wait for guest to join
                    incoming.receive() // user_joined

                    // Navigate to a new video
                    send(Frame.Text("""{"type":"navigate","url":"https://youtube.com/watch?v=new"}"""))
                    // Host receives navigate_update then sync_update (reset)
                    incoming.receive() // navigate_update
                    incoming.receive() // sync_update
                    navigated.complete(Unit)

                    // Stay connected for guest to rejoin
                    incoming.receive() // user_left (guest disconnects)
                    incoming.receive() // user_joined (guest rejoins)
                    delay(100.milliseconds)
                }
            }

            // Guest joins, waits for navigate, then rejoins to check room state
            val guestJob = launch {
                val roomId = roomIdDeferred.await()
                // First connection — join the room
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"join_room","roomId":"$roomId","userName":"Guest"}"""))
                    incoming.receive() // room_joined
                    // Wait for navigate
                    navigated.await()
                    // Disconnect
                }

                // Second connection — rejoin and verify time was reset
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"join_room","roomId":"$roomId","userName":"Guest"}"""))
                    val frame = incoming.receive() as Frame.Text
                    val joined = wsJson.decodeFromString<RoomJoinedMessage>(frame.readText())

                    assertEquals(0.0, joined.currentTime)
                    assertEquals(VideoState.PAUSED, joined.state)
                }
            }

            hostJob.join()
            guestJob.join()
        }
    }

    @Test
    fun `navigate with excludeSelf sends navigate_update and sync_update only to others, and navigate_ack with state to initiator`() = websocketTest { client ->
        val roomIdDeferred = CompletableDeferred<String>()
        val guestJoined = CompletableDeferred<Unit>()
        val navigated = CompletableDeferred<Unit>()
        val lateJoinerChecked = CompletableDeferred<Unit>()

        coroutineScope {
            val hostJob = launch {
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"create_room","userName":"Host","platform":"youtube","currentTime":120.0}"""))
                    val created = wsJson.decodeFromString<RoomCreatedMessage>((incoming.receive() as Frame.Text).readText())
                    roomIdDeferred.complete(created.roomId)
                    incoming.receive() // room_joined
                    incoming.receive() // user_joined (Guest)
                    guestJoined.complete(Unit)

                    send(Frame.Text("""{"type":"navigate","url":"https://www.youtube.com/watch?v=here","currentTime":37.5,"excludeSelf":true}"""))

                    // Initiator must NOT receive navigate_update or sync_update; it receives navigate_ack with the new state
                    val ack = withTimeout(2000.milliseconds) {
                        wsJson.decodeFromString<NavigateAckMessage>((incoming.receive() as Frame.Text).readText())
                    }
                    assertEquals("navigate_ack", ack.type)
                    assertEquals(VideoState.PAUSED, ack.state)
                    assertEquals(37.5, ack.currentTime)
                    assertEquals(1L, ack.version)
                    assertTrue(ack.updatedAt > 0L)
                    assertTrue(ack.serverTime >= ack.updatedAt)
                    navigated.complete(Unit)

                    lateJoinerChecked.await()
                }
            }

            val guestJob = launch {
                val roomId = roomIdDeferred.await()
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"join_room","roomId":"$roomId","userName":"Guest"}"""))
                    incoming.receive() // room_joined
                    guestJoined.await()

                    val nav = withTimeout(2000.milliseconds) {
                        wsJson.decodeFromString<NavigateUpdateMessage>((incoming.receive() as Frame.Text).readText())
                    }
                    assertEquals("https://www.youtube.com/watch?v=here", nav.url)

                    val sync = withTimeout(2000.milliseconds) {
                        wsJson.decodeFromString<SyncUpdateMessage>((incoming.receive() as Frame.Text).readText())
                    }
                    assertEquals(VideoState.PAUSED, sync.state)
                    assertEquals(37.5, sync.currentTime)

                    lateJoinerChecked.await()
                }
            }

            val lateJoinerJob = launch {
                val roomId = roomIdDeferred.await()
                navigated.await()
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"join_room","roomId":"$roomId","userName":"LateGuest"}"""))
                    val joined = wsJson.decodeFromString<RoomJoinedMessage>((incoming.receive() as Frame.Text).readText())

                    assertEquals(VideoState.PAUSED, joined.state)
                    assertEquals(37.5, joined.currentTime)
                    assertEquals(1L, joined.version)
                    lateJoinerChecked.complete(Unit)
                }
            }

            hostJob.join()
            guestJob.join()
            lateJoinerJob.join()
        }
    }

    @Test
    fun `navigate with excludeSelf and mismatched URL returns INVALID_URL error`() = websocketTest { client ->
        client.webSocket("/ws") {
            send(Frame.Text("""{"type":"create_room","userName":"Host","platform":"youtube"}"""))
            incoming.receive() // room_created
            incoming.receive() // room_joined

            send(Frame.Text("""{"type":"navigate","url":"https://www.netflix.com/watch/123","currentTime":15.0,"excludeSelf":true}"""))
            val error = wsJson.decodeFromString<ErrorMessage>((incoming.receive() as Frame.Text).readText())

            assertEquals("error", error.type)
            assertEquals("INVALID_URL", error.code)
        }
    }

    @Test
    fun `navigate and change_platform return NOT_IN_ROOM error when not in a room`() = websocketTest { client ->
        client.webSocket("/ws") {
            send(Frame.Text("""{"type":"navigate","url":"https://www.youtube.com/watch?v=abc","currentTime":10.0,"excludeSelf":true}"""))
            val navError = wsJson.decodeFromString<ErrorMessage>((incoming.receive() as Frame.Text).readText())
            assertEquals("error", navError.type)
            assertEquals("NOT_IN_ROOM", navError.code)

            send(Frame.Text("""{"type":"change_platform","platform":"netflix","url":"https://www.netflix.com/watch/123","currentTime":10.0}"""))
            val platformError = wsJson.decodeFromString<ErrorMessage>((incoming.receive() as Frame.Text).readText())
            assertEquals("error", platformError.type)
            assertEquals("NOT_IN_ROOM", platformError.code)
        }
    }

    @Test
    fun `failed send to another user does not drop the sender`() = testApplication {
        lateinit var roomService: RoomService
        application {
            module()
            roomService = get()
        }
        val client = createClient { install(WebSockets) }

        client.webSocket("/ws") {
            send(Frame.Text("""{"type":"create_room","userName":"Host","platform":"youtube"}"""))
            val created = wsJson.decodeFromString<RoomCreatedMessage>((incoming.receive() as Frame.Text).readText())
            incoming.receive() // room_joined

            // A peer whose connection is being torn down: sending to it throws CancellationException
            val brokenSession = mockk<WebSocketSession>(relaxed = true)
            coEvery { brokenSession.send(any()) } throws CancellationException("peer closed")
            roomService.joinRoom(created.roomId, "broken-peer", "Broken", brokenSession)

            // Broadcast to the broken peer fails
            send(Frame.Text("""{"type":"video_update","state":"playing","currentTime":5.0}"""))

            // The host is still connected and still served
            send(Frame.Text("""{"type":"navigate","url":"https://www.netflix.com/watch/1"}"""))
            val reply = withTimeout(2000.milliseconds) { incoming.receive() as Frame.Text }
            assertEquals("INVALID_URL", wsJson.decodeFromString<ErrorMessage>(reply.readText()).code)
            assertEquals(2, roomService.getAllRooms().single().users.size)
        }
    }

    @Test
    fun `sync_update includes monotonic version and timestamps`() = websocketTest { client ->
        val roomIdDeferred = CompletableDeferred<String>()
        val guestJoined = CompletableDeferred<Unit>()

        coroutineScope {
            val hostJob = launch {
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"create_room","userName":"Host","platform":"youtube"}"""))
                    val created = wsJson.decodeFromString<RoomCreatedMessage>((incoming.receive() as Frame.Text).readText())
                    roomIdDeferred.complete(created.roomId)
                    incoming.receive() // room_joined
                    incoming.receive() // user_joined
                    guestJoined.complete(Unit)

                    send(Frame.Text("""{"type":"video_update","state":"playing","currentTime":10.0}"""))
                    send(Frame.Text("""{"type":"video_update","state":"paused","currentTime":15.0}"""))
                    delay(100.milliseconds)
                }
            }

            val guestJob = launch {
                val roomId = roomIdDeferred.await()
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"join_room","roomId":"$roomId","userName":"Guest"}"""))
                    val joined = wsJson.decodeFromString<RoomJoinedMessage>((incoming.receive() as Frame.Text).readText())
                    assertEquals(0L, joined.version)
                    assertTrue(joined.serverTime > 0L)

                    guestJoined.await()

                    val update1 = wsJson.decodeFromString<SyncUpdateMessage>((incoming.receive() as Frame.Text).readText())
                    val update2 = wsJson.decodeFromString<SyncUpdateMessage>((incoming.receive() as Frame.Text).readText())

                    assertEquals(1L, update1.version)
                    assertEquals(2L, update2.version)
                    assertTrue(update1.updatedAt > 0L)
                    assertTrue(update1.serverTime >= update1.updatedAt)
                    assertTrue(update2.updatedAt >= update1.updatedAt)
                }
            }

            hostJob.join()
            guestJob.join()
        }
    }

    @Test
    fun `late joiner receives live elapsed time for playing room`() = websocketTest { client ->
        val roomIdDeferred = CompletableDeferred<String>()
        val playingStarted = CompletableDeferred<Unit>()
        val guestChecked = CompletableDeferred<Unit>()

        coroutineScope {
            val hostJob = launch {
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"create_room","userName":"Host","platform":"youtube"}"""))
                    val created = wsJson.decodeFromString<RoomCreatedMessage>((incoming.receive() as Frame.Text).readText())
                    roomIdDeferred.complete(created.roomId)
                    incoming.receive() // room_joined

                    send(Frame.Text("""{"type":"video_update","state":"playing","currentTime":100.0}"""))
                    delay(250.milliseconds)
                    playingStarted.complete(Unit)

                    guestChecked.await()
                }
            }

            val guestJob = launch {
                val roomId = roomIdDeferred.await()
                playingStarted.await()
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"join_room","roomId":"$roomId","userName":"LateGuest"}"""))
                    val joined = wsJson.decodeFromString<RoomJoinedMessage>((incoming.receive() as Frame.Text).readText())

                    assertEquals(VideoState.PLAYING, joined.state)
                    assertTrue(joined.currentTime >= 100.2, "Expected live time >= 100.2, got ${joined.currentTime}")
                    assertEquals(1L, joined.version)
                    guestChecked.complete(Unit)
                }
            }

            hostJob.join()
            guestJob.join()
        }
    }

    @Test
    fun `change_platform broadcasts platform_changed to all and navigate_update only to others`() = websocketTest { client ->
        val roomIdDeferred = CompletableDeferred<String>()
        val guestJoined = CompletableDeferred<Unit>()
        val guestChecked = CompletableDeferred<Unit>()

        coroutineScope {
            val hostJob = launch {
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"create_room","userName":"Host","platform":"youtube","currentTime":90.0}"""))
                    val created = wsJson.decodeFromString<RoomCreatedMessage>((incoming.receive() as Frame.Text).readText())
                    roomIdDeferred.complete(created.roomId)
                    incoming.receive() // room_joined
                    incoming.receive() // user_joined
                    guestJoined.complete(Unit)

                    send(Frame.Text("""{"type":"change_platform","platform":"netflix","url":"https://www.netflix.com/watch/123","currentTime":42.5}"""))

                    val changed = wsJson.decodeFromString<PlatformChangedMessage>((incoming.receive() as Frame.Text).readText())
                    assertEquals("platform_changed", changed.type)
                    assertEquals(Platform.NETFLIX, changed.platform)
                    assertEquals(VideoState.PAUSED, changed.state)
                    assertEquals(42.5, changed.currentTime)
                    assertEquals(1L, changed.version)
                    assertTrue(changed.updatedAt > 0L)
                    assertTrue(changed.serverTime >= changed.updatedAt)

                    // Initiator must NOT receive navigate_update; verify by waiting for guest to finish and disconnect
                    guestChecked.await()
                    val nextText = (incoming.receive() as Frame.Text).readText()
                    assertTrue(nextText.contains(""""type":"user_left""""), "Expected user_left, got: $nextText")
                }
            }

            val guestJob = launch {
                val roomId = roomIdDeferred.await()
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"join_room","roomId":"$roomId","userName":"Guest"}"""))
                    incoming.receive() // room_joined
                    guestJoined.await()

                    val changed = withTimeout(2000.milliseconds) {
                        wsJson.decodeFromString<PlatformChangedMessage>((incoming.receive() as Frame.Text).readText())
                    }
                    assertEquals(Platform.NETFLIX, changed.platform)
                    assertEquals(VideoState.PAUSED, changed.state)
                    assertEquals(42.5, changed.currentTime)

                    val nav = withTimeout(2000.milliseconds) {
                        wsJson.decodeFromString<NavigateUpdateMessage>((incoming.receive() as Frame.Text).readText())
                    }
                    assertEquals("https://www.netflix.com/watch/123", nav.url)
                    guestChecked.complete(Unit)
                }
            }

            hostJob.join()
            guestJob.join()
        }
    }

    @Test
    fun `non-host can change platform and late joiner sees updated platform and time`() = websocketTest { client ->
        val roomIdDeferred = CompletableDeferred<String>()
        val platformChanged = CompletableDeferred<Unit>()
        val lateJoinerChecked = CompletableDeferred<Unit>()

        coroutineScope {
            val hostJob = launch {
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"create_room","userName":"Host","platform":"youtube"}"""))
                    val created = wsJson.decodeFromString<RoomCreatedMessage>((incoming.receive() as Frame.Text).readText())
                    roomIdDeferred.complete(created.roomId)
                    incoming.receive() // room_joined
                    incoming.receive() // user_joined (Guest)

                    val changed = withTimeout(2000.milliseconds) {
                        wsJson.decodeFromString<PlatformChangedMessage>((incoming.receive() as Frame.Text).readText())
                    }
                    assertEquals(Platform.CRUNCHYROLL, changed.platform)
                    assertEquals(18.0, changed.currentTime)

                    val nav = withTimeout(2000.milliseconds) {
                        wsJson.decodeFromString<NavigateUpdateMessage>((incoming.receive() as Frame.Text).readText())
                    }
                    assertEquals("https://www.crunchyroll.com/watch/G123", nav.url)

                    lateJoinerChecked.await()
                }
            }

            val guestJob = launch {
                val roomId = roomIdDeferred.await()
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"join_room","roomId":"$roomId","userName":"Guest"}"""))
                    incoming.receive() // room_joined

                    send(Frame.Text("""{"type":"change_platform","platform":"crunchyroll","url":"https://www.crunchyroll.com/watch/G123","currentTime":18.0}"""))
                    incoming.receive() // platform_changed
                    platformChanged.complete(Unit)

                    lateJoinerChecked.await()
                }
            }

            val lateJoinerJob = launch {
                val roomId = roomIdDeferred.await()
                platformChanged.await()
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"join_room","roomId":"$roomId","userName":"LateGuest"}"""))
                    val joined = wsJson.decodeFromString<RoomJoinedMessage>((incoming.receive() as Frame.Text).readText())

                    assertEquals(Platform.CRUNCHYROLL, joined.platform)
                    assertEquals(VideoState.PAUSED, joined.state)
                    assertEquals(18.0, joined.currentTime)
                    assertEquals(1L, joined.version)
                    lateJoinerChecked.complete(Unit)
                }
            }

            hostJob.join()
            guestJob.join()
            lateJoinerJob.join()
        }
    }

    @Test
    fun `change_platform with mismatched URL returns INVALID_URL error`() = websocketTest { client ->
        client.webSocket("/ws") {
            send(Frame.Text("""{"type":"create_room","userName":"Host","platform":"youtube"}"""))
            incoming.receive() // room_created
            incoming.receive() // room_joined

            send(Frame.Text("""{"type":"change_platform","platform":"netflix","url":"https://www.youtube.com/watch?v=wrong"}"""))
            val error = wsJson.decodeFromString<ErrorMessage>((incoming.receive() as Frame.Text).readText())

            assertEquals("error", error.type)
            assertEquals("INVALID_URL", error.code)
        }
    }

    @Test
    fun `creating a second room notifies old room peers and stops old room updates`() = testApplication {
        lateinit var roomService: RoomService
        application {
            module()
            roomService = get()
        }
        val client = createClient { install(WebSockets) }
        val room1Deferred = CompletableDeferred<String>()
        val bobJoined = CompletableDeferred<Unit>()
        val aliceSwitched = CompletableDeferred<Unit>()
        val bobSentUpdate = CompletableDeferred<Unit>()

        coroutineScope {
            val aliceJob = launch {
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"create_room","userName":"Alice","platform":"youtube"}"""))
                    val created1 = wsJson.decodeFromString<RoomCreatedMessage>((incoming.receive() as Frame.Text).readText())
                    room1Deferred.complete(created1.roomId)
                    incoming.receive() // room_joined
                    incoming.receive() // user_joined (Bob)
                    bobJoined.complete(Unit)

                    send(Frame.Text("""{"type":"create_room","userName":"Alice","platform":"netflix"}"""))
                    val created2 = wsJson.decodeFromString<RoomCreatedMessage>((incoming.receive() as Frame.Text).readText())
                    assertNotEquals(created1.roomId, created2.roomId)
                    incoming.receive() // room_joined
                    aliceSwitched.complete(Unit)

                    // Wait for Bob's update in room 1, then verify Alice only receives her own error (no old-room sync_update)
                    bobSentUpdate.await()
                    send(Frame.Text("""{"type":"navigate","url":"https://www.youtube.com/watch?v=wrong"}"""))
                    val error = wsJson.decodeFromString<ErrorMessage>(
                        withTimeout(2000.milliseconds) { (incoming.receive() as Frame.Text).readText() }
                    )
                    assertEquals("INVALID_URL", error.code)
                }
            }

            val bobJob = launch {
                val room1Id = room1Deferred.await()
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"join_room","roomId":"$room1Id","userName":"Bob"}"""))
                    incoming.receive() // room_joined
                    bobJoined.await()

                    val left = withTimeout(2000.milliseconds) {
                        wsJson.decodeFromString<UserLeftMessage>((incoming.receive() as Frame.Text).readText())
                    }
                    assertEquals("Alice", left.userName)
                    assertEquals(1, left.userCount)

                    aliceSwitched.await()
                    send(Frame.Text("""{"type":"video_update","state":"playing","currentTime":42.0}"""))
                    bobSentUpdate.complete(Unit)
                    delay(100.milliseconds)
                }
            }

            aliceJob.join()
            bobJob.join()
        }

        awaitRoomCount(roomService, 0)
    }

    @Test
    fun `joining a second room notifies old room peers and leaves no leaked rooms`() = testApplication {
        lateinit var roomService: RoomService
        application {
            module()
            roomService = get()
        }
        val client = createClient { install(WebSockets) }
        val room1Deferred = CompletableDeferred<String>()
        val room2Deferred = CompletableDeferred<String>()
        val aliceLeftRoom1 = CompletableDeferred<Unit>()
        val done = CompletableDeferred<Unit>()

        coroutineScope {
            val bobJob = launch {
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"create_room","userName":"Bob","platform":"youtube"}"""))
                    val created = wsJson.decodeFromString<RoomCreatedMessage>((incoming.receive() as Frame.Text).readText())
                    room1Deferred.complete(created.roomId)
                    incoming.receive() // room_joined
                    incoming.receive() // user_joined (Alice)

                    val left = withTimeout(2000.milliseconds) {
                        wsJson.decodeFromString<UserLeftMessage>((incoming.receive() as Frame.Text).readText())
                    }
                    assertEquals("Alice", left.userName)
                    assertEquals(1, left.userCount)
                    aliceLeftRoom1.complete(Unit)
                    done.await()
                }
            }

            val charlieJob = launch {
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"create_room","userName":"Charlie","platform":"netflix"}"""))
                    val created = wsJson.decodeFromString<RoomCreatedMessage>((incoming.receive() as Frame.Text).readText())
                    room2Deferred.complete(created.roomId)
                    incoming.receive() // room_joined
                    incoming.receive() // user_joined (Alice)
                    done.await()
                }
            }

            val aliceJob = launch {
                val room1Id = room1Deferred.await()
                val room2Id = room2Deferred.await()
                client.webSocket("/ws") {
                    send(Frame.Text("""{"type":"join_room","roomId":"$room1Id","userName":"Alice"}"""))
                    incoming.receive() // room_joined

                    send(Frame.Text("""{"type":"join_room","roomId":"$room2Id","userName":"Alice"}"""))
                    val joined2 = wsJson.decodeFromString<RoomJoinedMessage>((incoming.receive() as Frame.Text).readText())
                    assertEquals(room2Id, joined2.roomId)
                    assertEquals(2, joined2.users.size)

                    aliceLeftRoom1.await()
                    done.complete(Unit)
                }
            }

            bobJob.join()
            charlieJob.join()
            aliceJob.join()
        }

        awaitRoomCount(roomService, 0)
    }

    @Test
    fun `repeated create_room and invalid or same-room join_room do not leak rooms`() = testApplication {
        lateinit var roomService: RoomService
        application {
            module()
            roomService = get()
        }
        val client = createClient { install(WebSockets) }

        client.webSocket("/ws") {
            lateinit var lastRoomId: String
            repeat(50) {
                send(Frame.Text("""{"type":"create_room","userName":"Alice","platform":"youtube"}"""))
                lastRoomId = wsJson.decodeFromString<RoomCreatedMessage>((incoming.receive() as Frame.Text).readText()).roomId
                incoming.receive() // room_joined
            }
            assertEquals(1, roomService.getRoomCount())

            // Joining a missing room keeps Alice in her current room
            send(Frame.Text("""{"type":"join_room","roomId":"ZZZZ","userName":"Alice"}"""))
            assertEquals("ROOM_NOT_FOUND", wsJson.decodeFromString<ErrorMessage>((incoming.receive() as Frame.Text).readText()).code)
            assertEquals(1, roomService.getRoomCount())

            // Rejoining the same room keeps it alive
            send(Frame.Text("""{"type":"join_room","roomId":"$lastRoomId","userName":"Alice"}"""))
            assertEquals(lastRoomId, wsJson.decodeFromString<RoomJoinedMessage>((incoming.receive() as Frame.Text).readText()).roomId)
            assertEquals(1, roomService.getRoomCount())
        }

        awaitRoomCount(roomService, 0)
    }
}
