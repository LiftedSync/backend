package com.lifted.data.model

import com.lifted.data.dto.RoomDto
import com.lifted.data.websocket.RoomJoinedMessage
import java.util.concurrent.ConcurrentHashMap

data class Room(
    val id: String,
    var platform: Platform,
    val hostId: String,
    val users: ConcurrentHashMap<String, User> = ConcurrentHashMap(),
    var currentState: VideoState = VideoState.PAUSED,
    var currentTime: Double = 0.0,
    var updatedAt: Long = System.currentTimeMillis(),
    var stateVersion: Long = 0L
) {
    fun liveTime(now: Long = System.currentTimeMillis()): Double =
        if (currentState == VideoState.PLAYING) {
            currentTime + (now - updatedAt).coerceAtLeast(0L) / 1000.0
        } else {
            currentTime
        }
}

fun Room.toDto() = RoomDto(
    id = id,
    platform = platform,
    hostId = hostId,
    currentState = currentState,
    currentTime = currentTime,
    users = users.values.map { it.toDto() }
)

fun Room.toJoinedMessage(now: Long): RoomJoinedMessage = synchronized(this) {
    RoomJoinedMessage(
        roomId = id,
        platform = platform,
        state = currentState,
        currentTime = liveTime(now),
        users = users.values.map { it.toDto() },
        updatedAt = now,
        serverTime = now,
        version = stateVersion
    )
}
