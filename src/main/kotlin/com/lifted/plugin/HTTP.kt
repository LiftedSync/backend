package com.lifted.plugin

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.plugins.cors.routing.*

fun Application.configureHTTP(allowAnyHost: Boolean) {
    install(CORS) {
        allowMethod(HttpMethod.Options)

        allowHeader(HttpHeaders.Authorization)
        allowHeader(HttpHeaders.ContentType)

        if (allowAnyHost) {
            anyHost()
        } else {
            //Currently allow any Chrome or Firefox extension to connect.
            allowOrigins { origin ->
                origin.startsWith("chrome-extension://") || origin.startsWith("moz-extension://")
            }
        }
    }
}