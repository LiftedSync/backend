package com.lifted.endpoint

import io.ktor.http.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import org.slf4j.LoggerFactory

private val logger = LoggerFactory.getLogger("com.lifted.endpoint.StatusRoutes")

fun Route.statusRoutes(version: String) {
    get("/health") {
        logger.debug("GET /health")
        call.respondText("OK", ContentType.Text.Plain)
    }

    get("/version") {
        logger.debug("GET /version — {}", version)
        call.respondText(version, ContentType.Text.Plain)
    }
}