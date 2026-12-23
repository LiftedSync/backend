package com.lifted.data.repository

import com.lifted.data.model.Room
import com.lifted.data.model.User
import java.util.concurrent.ConcurrentHashMap

class RoomRepository {
    private val rooms = ConcurrentHashMap<String, Room>()
    private val userToRoom = ConcurrentHashMap<String, String>()

    /**
     * Stores [room] and indexes its current users, removing them from any previous room.
     * Returns false (and stores nothing) if a room with the same ID already exists.
     */
    fun insert(room: Room): Boolean {
        if (rooms.putIfAbsent(room.id, room) != null) return false
        room.users.keys.forEach { userId ->
            userToRoom.put(userId, room.id)?.takeIf { it != room.id }?.let { removeFromRoom(it, userId) }
        }
        return true
    }

    /** Adds [user] to the room with exactly [roomId], leaving any previous room. Returns null if not found. */
    fun addUser(roomId: String, user: User): Room? {
        val room = rooms.computeIfPresent(roomId) { _, room ->
            room.users[user.id] = user
            room
        } ?: return null
        userToRoom.put(user.id, roomId)?.takeIf { it != roomId }?.let { removeFromRoom(it, user.id) }
        return room
    }

    /**
     * Removes the user from their room and deletes the room once nobody is left.
     * Returns the room and the removed user, or null if the user was not in a room.
     */
    fun removeUser(userId: String): Pair<Room, User>? {
        val roomId = userToRoom.remove(userId) ?: return null
        return removeFromRoom(roomId, userId)
    }

    private fun removeFromRoom(roomId: String, userId: String): Pair<Room, User>? {
        var result: Pair<Room, User>? = null
        rooms.computeIfPresent(roomId) { _, room ->
            room.users.remove(userId)?.let { result = room to it }
            if (room.users.isEmpty()) null else room
        }
        return result
    }

    fun findById(roomId: String): Room? = rooms[roomId]

    fun findByUserId(userId: String): Room? = userToRoom[userId]?.let { rooms[it] }

    fun findAll(): List<Room> = rooms.values.toList()

    fun count(): Int = rooms.size
}
