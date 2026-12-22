package com.lifted.data.repository

import com.lifted.data.model.Room
import com.lifted.data.model.User
import java.util.concurrent.ConcurrentHashMap

class RoomRepository {
    private val rooms = ConcurrentHashMap<String, Room>()
    private val userToRoom = ConcurrentHashMap<String, String>()

    /**
     * Stores [room] and indexes its current users.
     * Returns false (and stores nothing) if a room with the same ID already exists.
     */
    fun insert(room: Room): Boolean {
        if (rooms.putIfAbsent(room.id, room) != null) return false
        room.users.keys.forEach { userToRoom[it] = room.id }
        return true
    }

    /** Adds [user] to the room with exactly [roomId]. Returns the room, or null if it does not exist. */
    fun addUser(roomId: String, user: User): Room? {
        val room = rooms.computeIfPresent(roomId) { _, room ->
            room.users[user.id] = user
            room
        } ?: return null
        userToRoom[user.id] = roomId
        return room
    }

    /**
     * Removes the user from their room and deletes the room once nobody is left.
     * Returns the room and the removed user, or null if the user was not in a room.
     */
    fun removeUser(userId: String): Pair<Room, User>? {
        val roomId = userToRoom.remove(userId) ?: return null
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
