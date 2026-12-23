package com.lifted.plugin

import com.lifted.module
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.server.config.*
import io.ktor.server.testing.*
import kotlin.test.*

class HTTPTest {

    private suspend fun ApplicationTestBuilder.healthStatus(origin: String): HttpStatusCode =
        client.get("/health") { header(HttpHeaders.Origin, origin) }.status

    @Test
    fun `only browser extensions are allowed by default`() = testApplication {
        environment { config = MapApplicationConfig() }
        application { module() }

        assertEquals(HttpStatusCode.Forbidden, healthStatus("https://example.com"))
        assertEquals(HttpStatusCode.OK, healthStatus("chrome-extension://abc"))
        assertEquals(HttpStatusCode.OK, healthStatus("moz-extension://abc"))
    }

    @Test
    fun `every origin is allowed with allowAnyHost`() = testApplication {
        environment { config = MapApplicationConfig("cors.allowAnyHost" to "true") }
        application { module() }

        assertEquals(HttpStatusCode.OK, healthStatus("https://example.com"))
    }
}
