package com.lifted.service

import com.lifted.data.model.Platform
import com.lifted.data.model.Room

sealed interface ChangePlatformResult {
    data class Success(val room: Room) : ChangePlatformResult

    data class InvalidUrl(val platform: Platform) : ChangePlatformResult

    data object NotInRoom : ChangePlatformResult
}
