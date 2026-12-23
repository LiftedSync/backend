package com.lifted.plugin

import io.ktor.server.application.*
import io.ktor.server.auth.*
import org.slf4j.LoggerFactory

private val logger = LoggerFactory.getLogger("com.lifted.plugin.Auth")

fun Application.configureAuth(username: String?, password: String?): Boolean {
    if (username.isNullOrBlank() || password.isNullOrBlank()) {
        logger.warn("Admin credentials not configured — admin endpoints disabled")
        return false
    }

    install(Authentication) {
        basic("admin-basic") {
            realm = "Admin"
            validate { credentials ->
                if (credentials.name == username && credentials.password == password) {
                    UserIdPrincipal(credentials.name)
                } else {
                    null
                }
            }
        }
    }
    return true
}
