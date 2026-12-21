package com.lifted.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.net.URI

@Serializable
enum class Platform {
    @SerialName("youtube")
    YOUTUBE,
    @SerialName("crunchyroll")
    CRUNCHYROLL,
    @SerialName("netflix")
    NETFLIX,
    @SerialName("primevideo")
    PRIMEVIDEO
}

private fun matchesDomain(host: String, domain: String): Boolean =
    host == domain || host.endsWith(".$domain")

fun Platform.matchesUrl(url: String): Boolean {
    val uri = try {
        URI(url)
    } catch (_: Exception) {
        return false
    }

    val scheme = uri.scheme?.lowercase() ?: return false
    if (scheme != "http" && scheme != "https") return false

    val host = uri.host?.lowercase() ?: return false
    val path = uri.path ?: ""

    return when (this) {
        Platform.YOUTUBE -> matchesDomain(host, "youtube.com") || matchesDomain(host, "youtu.be")
        Platform.CRUNCHYROLL -> matchesDomain(host, "crunchyroll.com")
        Platform.NETFLIX -> matchesDomain(host, "netflix.com")
        Platform.PRIMEVIDEO -> matchesDomain(host, "primevideo.com") ||
            ((matchesDomain(host, "amazon.com") || matchesDomain(host, "amazon.de")) &&
                path.startsWith("/gp/video"))
    }
}
