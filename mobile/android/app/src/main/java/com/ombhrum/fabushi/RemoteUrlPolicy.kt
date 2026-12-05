package com.ombhrum.fabushi

import java.net.URI
import java.util.Locale

private val ALLOWED_REMOTE_COMPUTER_HOSTS = setOf(
    "fabushi.ombhrum.com",
    "remote.fabushi.ombhrum.com",
)

/**
 * Pure-JVM URL allowlist validator for restricted remote computer URLs.
 * Permits only HTTPS URLs on exact allowlisted hosts without userinfo or non-443 ports.
 */
internal fun isAllowedRemoteComputerUrl(url: String): Boolean {
    val trimmed = url.trim()
    if (trimmed.isEmpty()) return false
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    if (uri.userInfo != null || uri.rawUserInfo != null) return false
    val host = uri.host?.lowercase(Locale.ROOT) ?: return false
    if (host !in ALLOWED_REMOTE_COMPUTER_HOSTS) return false
    return uri.port == -1 || uri.port == 443
}
