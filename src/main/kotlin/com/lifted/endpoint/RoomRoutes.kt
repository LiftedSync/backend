package com.lifted.endpoint

import com.lifted.data.model.Room
import com.lifted.data.model.User
import com.lifted.data.model.toDto
import com.lifted.data.model.toJoinedMessage
import com.lifted.data.websocket.*
import com.lifted.plugin.wsJson
import com.lifted.service.ChangePlatformResult
import com.lifted.service.NavigateResult
import com.lifted.service.RoomService
import io.ktor.server.routing.*
import io.ktor.server.websocket.*
import io.ktor.websocket.*
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.koin.ktor.ext.inject
import org.slf4j.LoggerFactory
import java.util.*

private val logger = LoggerFactory.getLogger("com.lifted.endpoint.RoomRoutes")

fun Route.roomRoutes() {
    val roomService by inject<RoomService>()

    webSocket("/ws") {
        val userId = UUID.randomUUID().toString()
        logger.info("New WebSocket connection: userId=$userId")

        try {
            for (frame in incoming) {
                if (frame is Frame.Text) {
                    val text = frame.readText()
                    val message = MessageParser.parseClientMessage(text)

                    if (message == null) {
                        logger.warn("Failed to parse message from {}: {}", userId, text)
                        sendError(this, "INVALID_MESSAGE", "Could not parse message")
                        continue
                    }
                    if (message is HeartbeatMessage) continue

                    logger.debug("Received message from {}: {}", userId, text)
                    when (message) {
                        is CreateRoomMessage -> handleCreateRoom(roomService, userId, message, this)
                        is JoinRoomMessage -> handleJoinRoom(roomService, userId, message, this)
                        is VideoUpdateMessage -> handleVideoUpdate(roomService, userId, message)
                        is NavigateMessage -> handleNavigate(roomService, userId, message, this)
                        is ChangePlatformMessage -> handleChangePlatform(roomService, userId, message, this)
                        is LeaveRoomMessage -> handleLeaveRoom(roomService, userId)
                    }
                }
            }
        } catch (_: ClosedReceiveChannelException) {
            logger.info("Client disconnected: userId=$userId")
        } catch (e: Exception) {
            logger.error("Error handling WebSocket for userId=$userId", e)
        } finally {
            handleDisconnect(roomService, userId)
        }
    }
}

private suspend fun handleCreateRoom(
    roomService: RoomService,
    userId: String,
    message: CreateRoomMessage,
    session: WebSocketSession
) {
    handleDisconnect(roomService, userId)
    logger.info("Creating room: userId=$userId, userName=${message.userName}, platform=${message.platform}")
    val room = roomService.createRoom(userId, message.userName, message.platform, session, message.currentTime)
    logger.info("Room created: roomId=${room.id}, host=${message.userName}")

    val response = RoomCreatedMessage(roomId = room.id)
    session.send(Frame.Text(wsJson.encodeToString(response)))

    // Also send room_joined to give the host the full room state
    session.send(Frame.Text(wsJson.encodeToString(room.toJoinedMessage(roomService.now()))))
}

private suspend fun handleJoinRoom(
    roomService: RoomService,
    userId: String,
    message: JoinRoomMessage,
    session: WebSocketSession
) {
    logger.info("Join room request: userId=$userId, userName=${message.userName}, roomId=${message.roomId}")
    val previousRoom = roomService.getRoomForUser(userId)
    val previousUser = previousRoom?.users?.get(userId)
    val room = roomService.joinRoom(message.roomId, userId, message.userName, session)

    if (room == null) {
        logger.warn("Room not found: roomId=${message.roomId}")
        sendError(session, "ROOM_NOT_FOUND", "Room ${message.roomId} does not exist")
        return
    }

    if (previousRoom != null && previousUser != null && previousRoom.id != room.id) {
        broadcastUserLeft(previousRoom, previousUser)
    }

    val joinedName = room.users[userId]?.name ?: message.userName
    logger.info("User joined room: roomId=${room.id}, userName=$joinedName, userCount=${room.users.size}")

    // Send room state to the joining user
    session.send(Frame.Text(wsJson.encodeToString(room.toJoinedMessage(roomService.now()))))

    // Notify other users in the room
    if (previousRoom?.id != room.id) {
        val userJoinedMessage = UserJoinedMessage(
            userName = joinedName,
            userCount = room.users.size,
            users = room.users.values.map { it.toDto() }
        )
        broadcastToRoom(room, wsJson.encodeToString(userJoinedMessage), excludeUserId = userId)
    }
}

private suspend fun handleVideoUpdate(roomService: RoomService, userId: String, message: VideoUpdateMessage) {
    val room = roomService.updateState(userId, message.state, message.currentTime) ?: return

    val syncMessage = synchronized(room) {
        val now = roomService.now()
        SyncUpdateMessage(
            state = room.currentState,
            currentTime = room.currentTime,
            fromUserId = userId,
            updatedAt = room.updatedAt,
            serverTime = now,
            version = room.stateVersion
        )
    }

    logger.debug(
        "Video update: roomId={}, userId={}, state={}, time={}, version={}",
        room.id,
        userId,
        syncMessage.state,
        syncMessage.currentTime,
        syncMessage.version
    )

    // Broadcast to other users
    broadcastToRoom(room, wsJson.encodeToString(syncMessage), excludeUserId = userId)
}

private suspend fun handleNavigate(
    roomService: RoomService,
    userId: String,
    message: NavigateMessage,
    session: WebSocketSession
) {
    logger.info(
        "Navigate request: userId=$userId, url=${message.url}, currentTime=${message.currentTime}, excludeSelf=${message.excludeSelf}"
    )

    when (val result = roomService.navigate(userId, message.url, message.currentTime)) {
        is NavigateResult.NotInRoom -> {
            sendError(session, "NOT_IN_ROOM", "Not in a room")
        }
        is NavigateResult.InvalidUrl -> {
            logger.warn("Invalid URL for platform: platform=${result.platform}, url=${message.url}")
            sendError(session, "INVALID_URL", "URL does not match room platform (${result.platform})")
        }
        is NavigateResult.Success -> {
            val room = result.room
            val excludeUserId = if (message.excludeSelf) userId else null
            val syncReset = synchronized(room) {
                val now = roomService.now()
                SyncUpdateMessage(
                    state = room.currentState,
                    currentTime = room.currentTime,
                    fromUserId = userId,
                    updatedAt = room.updatedAt,
                    serverTime = now,
                    version = room.stateVersion
                )
            }

            val navigateMessage = NavigateUpdateMessage(
                url = message.url,
                fromUserId = userId
            )
            broadcastToRoom(
                room,
                wsJson.encodeToString(navigateMessage),
                excludeUserId = excludeUserId
            )

            // Tell navigated users the room state for the new video
            broadcastToRoom(
                room,
                wsJson.encodeToString(syncReset),
                excludeUserId = excludeUserId
            )

            if (message.excludeSelf) {
                val ack = NavigateAckMessage(
                    state = syncReset.state,
                    currentTime = syncReset.currentTime,
                    updatedAt = syncReset.updatedAt,
                    serverTime = syncReset.serverTime,
                    version = syncReset.version
                )
                session.send(Frame.Text(wsJson.encodeToString(ack)))
            }
        }
    }
}

private suspend fun handleChangePlatform(
    roomService: RoomService,
    userId: String,
    message: ChangePlatformMessage,
    session: WebSocketSession
) {
    logger.info(
        "Change platform request: userId=$userId, platform=${message.platform}, url=${message.url}, currentTime=${message.currentTime}"
    )

    when (val result = roomService.changePlatform(userId, message.platform, message.url, message.currentTime)) {
        is ChangePlatformResult.NotInRoom -> {
            sendError(session, "NOT_IN_ROOM", "Not in a room")
        }
        is ChangePlatformResult.InvalidUrl -> {
            logger.warn("Invalid URL for target platform: platform=${result.platform}, url=${message.url}")
            sendError(session, "INVALID_URL", "URL does not match target platform (${result.platform})")
        }
        is ChangePlatformResult.Success -> {
            val room = result.room
            val platformChanged = synchronized(room) {
                val now = roomService.now()
                PlatformChangedMessage(
                    platform = room.platform,
                    state = room.currentState,
                    currentTime = room.currentTime,
                    fromUserId = userId,
                    updatedAt = room.updatedAt,
                    serverTime = now,
                    version = room.stateVersion
                )
            }
            broadcastToRoom(room, wsJson.encodeToString(platformChanged))

            // Only navigate other users; the initiator is already on the target URL
            val navigateMessage = NavigateUpdateMessage(
                url = message.url,
                fromUserId = userId
            )
            broadcastToRoom(room, wsJson.encodeToString(navigateMessage), excludeUserId = userId)
        }
    }
}

private suspend fun handleLeaveRoom(roomService: RoomService, userId: String) {
    logger.info("User leaving room: userId=$userId")
    handleDisconnect(roomService, userId)
}

private suspend fun handleDisconnect(roomService: RoomService, userId: String) {
    val [room, user] = roomService.leaveRoom(userId) ?: return
    broadcastUserLeft(room, user)
}

private suspend fun broadcastUserLeft(room: Room, user: User) {
    logger.info("User left room: roomId=${room.id}, userName=${user.name}, remainingUsers=${room.users.size}")
    if (room.users.isEmpty()) return

    val leftMessage = UserLeftMessage(
        userName = user.name,
        userCount = room.users.size,
        users = room.users.values.map { it.toDto() }
    )
    broadcastToRoom(room, wsJson.encodeToString(leftMessage))
}

private suspend fun broadcastToRoom(
    room: Room,
    jsonMessage: String,
    excludeUserId: String? = null
) {
    logger.debug("Broadcasting to room ${room.id} (excluding $excludeUserId): $jsonMessage")

    room.users.values.forEach { user ->
        if (user.id != excludeUserId) {
            try {
                user.session.send(Frame.Text(jsonMessage))
            } catch (e: Exception) {
                // Only stop if our own coroutine was canceled; a peer's failed send must not drop the sender
                currentCoroutineContext().ensureActive()
                logger.warn("Failed to send message to user ${user.id}: ${e.message}")
            }
        }
    }
}

private suspend fun sendError(session: WebSocketSession, code: String, message: String) {
    logger.warn("Sending error: code=$code, message=$message")
    val errorMessage = ErrorMessage(code = code, message = message)
    session.send(Frame.Text(wsJson.encodeToString(errorMessage)))
}
