package com.lifted.service

import com.lifted.data.model.Platform
import com.lifted.data.model.Room
import com.lifted.data.model.User
import com.lifted.data.model.VideoState
import com.lifted.data.model.matchesUrl
import com.lifted.data.repository.RoomRepository
import io.ktor.websocket.*

class RoomService(
    private val roomRepository: RoomRepository,
    private val clock: () -> Long = System::currentTimeMillis
) {
    fun now(): Long = clock()

    private companion object {
        const val ROOM_CODE_LENGTH = 4
        const val MAX_USERNAME_LENGTH = 32
        const val MAX_URL_LENGTH = 2048
        val ROOM_CODE_CHARS = 'A'..'Z'
    }

    private fun sanitizeTime(time: Double): Double =
        if (time.isFinite()) time.coerceAtLeast(0.0) else 0.0

    private fun sanitizeUserName(name: String): String =
        name.trim().take(MAX_USERNAME_LENGTH).ifEmpty { "Guest" }

    fun createRoom(
        hostId: String,
        hostName: String,
        platform: Platform,
        session: WebSocketSession,
        currentTime: Double = 0.0
    ): Room {
        val cleanName = sanitizeUserName(hostName)
        val cleanTime = sanitizeTime(currentTime)
        while (true) {
            val room = Room(
                id = generateRoomCode(),
                platform = platform,
                hostId = hostId,
                currentTime = cleanTime,
                updatedAt = clock()
            )
            room.users[hostId] = User(hostId, cleanName, session)

            if (roomRepository.insert(room)) return room
        }
    }

    /** Joins the room with [roomId] (case-insensitive). Returns null if the room does not exist. */
    fun joinRoom(roomId: String, userId: String, userName: String, session: WebSocketSession): Room? {
        val cleanName = sanitizeUserName(userName)
        return roomRepository.addUser(roomId.uppercase(), User(userId, cleanName, session))
    }

    /**
     * Removes the user from their room and deletes the room once nobody is left.
     * Returns the room and the user who left, or null if the user was not in a room.
     */
    fun leaveRoom(userId: String): Pair<Room, User>? = roomRepository.removeUser(userId)

    fun getRoomForUser(userId: String): Room? = roomRepository.findByUserId(userId)

    /** Sets the playback state of the user's room. Returns the room, or null if the user is not in one. */
    fun updateState(userId: String, state: VideoState, currentTime: Double): Room? {
        val room = getRoomForUser(userId) ?: return null
        val cleanTime = sanitizeTime(currentTime)
        synchronized(room) {
            room.currentState = state
            room.currentTime = cleanTime
            room.updatedAt = clock()
            room.stateVersion++
        }
        return room
    }

    /** Switches the user's room to [url] and pauses playback at [currentTime]. */
    fun navigate(userId: String, url: String, currentTime: Double = 0.0): NavigateResult {
        val room = getRoomForUser(userId) ?: return NavigateResult.NotInRoom
        if (url.length > MAX_URL_LENGTH || !room.platform.matchesUrl(url)) {
            return NavigateResult.InvalidUrl(room.platform)
        }

        val cleanTime = sanitizeTime(currentTime)
        synchronized(room) {
            room.currentState = VideoState.PAUSED
            room.currentTime = cleanTime
            room.updatedAt = clock()
            room.stateVersion++
        }
        return NavigateResult.Success(room)
    }

    /** Changes the user's room to [platform] and [url], pausing everyone at [currentTime]. */
    fun changePlatform(
        userId: String,
        platform: Platform,
        url: String,
        currentTime: Double = 0.0
    ): ChangePlatformResult {
        val room = getRoomForUser(userId) ?: return ChangePlatformResult.NotInRoom
        if (url.length > MAX_URL_LENGTH || !platform.matchesUrl(url)) {
            return ChangePlatformResult.InvalidUrl(platform)
        }

        val cleanTime = sanitizeTime(currentTime)
        synchronized(room) {
            room.platform = platform
            room.currentState = VideoState.PAUSED
            room.currentTime = cleanTime
            room.updatedAt = clock()
            room.stateVersion++
        }
        return ChangePlatformResult.Success(room)
    }

    fun getAllRooms(): List<Room> = roomRepository.findAll()

    fun getRoomCount(): Int = roomRepository.count()

    private fun generateRoomCode(): String =
        (1..ROOM_CODE_LENGTH).map { ROOM_CODE_CHARS.random() }.joinToString("")
}
