/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.data.network

import java.net.URI

object ServerUrlUtils {

  private val IPV4_REGEX = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")
  private val SCHEME_PREFIX_REGEX = Regex("""^([A-Za-z][A-Za-z0-9+.-]*)://""")

  /**
   * Determines if a host is a local network address, private IP range, Tailscale/CGNAT,
   * loopback, or single-label LAN hostname.
   */
  fun isLocalOrPrivateHost(host: String): Boolean {
    val cleanHost = host.trim().removePrefix("[").removeSuffix("]").lowercase()
    if (cleanHost.isBlank()) return false

    if (cleanHost == "localhost" || cleanHost == "127.0.0.1" || cleanHost == "::1") {
      return true
    }

    if (cleanHost.endsWith(".local") ||
      cleanHost.endsWith(".lan") ||
      cleanHost.endsWith(".home") ||
      cleanHost.endsWith(".internal")
    ) {
      return true
    }

    // Single-label hostnames without a dot (e.g. "homeserver", "truenas", "raspberrypi")
    if (!cleanHost.contains(".")) {
      return true
    }

    // Check IPv4
    val match = IPV4_REGEX.matchEntire(cleanHost)
    if (match != null) {
      val (p1Str, p2Str, p3Str, p4Str) = match.destructured
      val p1 = p1Str.toIntOrNull() ?: return false
      val p2 = p2Str.toIntOrNull() ?: return false
      val p3 = p3Str.toIntOrNull() ?: return false
      val p4 = p4Str.toIntOrNull() ?: return false

      if (p1 !in 0..255 || p2 !in 0..255 || p3 !in 0..255 || p4 !in 0..255) {
        return false
      }

      // 10.0.0.0/8
      if (p1 == 10) return true
      // 172.16.0.0/12 (172.16.x.x - 172.31.x.x)
      if (p1 == 172 && p2 in 16..31) return true
      // 192.168.0.0/16
      if (p1 == 192 && p2 == 168) return true
      // 127.0.0.0/8
      if (p1 == 127) return true
      // 169.254.0.0/16 (Link-local)
      if (p1 == 169 && p2 == 254) return true
      // 100.64.0.0/10 (CGNAT / Tailscale)
      if (p1 == 100 && p2 in 64..127) return true

      // Any other raw IPv4 address (e.g. direct public IP without domain)
      return true
    }

    // IPv6 link-local or unique-local
    if (cleanHost.startsWith("fe80:") || cleanHost.startsWith("fc00:") || cleanHost.startsWith("fd00:")) {
      return true
    }

    return false
  }

  /**
   * Generates prioritized URL candidates for connecting to a server:
   * - Explicit http:// or https:// schemes are honored directly.
   * - Local IPs / LAN hosts prioritize http:// first, then https://.
   * - Hosted domains / FQDNs prioritize https:// first, then http://.
   * - If defaultPort is provided and port is missing, candidates with defaultPort are generated.
   */
  fun generateCandidateUrls(rawUrl: String, defaultPort: Int? = null): List<String> {
    val trimmed = rawUrl.trim().removeSuffix("/")
    if (trimmed.isBlank()) return emptyList()

    val hasExplicitHttp = trimmed.startsWith("http://", ignoreCase = true)
    val hasExplicitHttps = trimmed.startsWith("https://", ignoreCase = true)

    if (hasExplicitHttp || hasExplicitHttps) {
      // URI schemes are case-insensitive, but downstream playback URI handling
      // expects the conventional lowercase spelling. Preserve the remainder.
      val schemeEnd = trimmed.indexOf("://")
      val normalizedScheme = if (hasExplicitHttps) "https" else "http"
      val normalized = normalizedScheme + trimmed.substring(schemeEnd)
      val parsedUri = runCatching { URI(normalized) }.getOrNull()
      val hasPort = parsedUri?.port != null && parsedUri.port != -1
      return if (!hasPort && defaultPort != null && defaultPort > 0) {
        listOf(normalized, "$normalized:$defaultPort")
      } else {
        listOf(normalized)
      }
    }

    val clean = trimmed.removePrefix("//")
    val fakeUri = runCatching { URI("http://$clean") }.getOrNull()
    val host = fakeUri?.host?.takeIf { it.isNotBlank() }
      ?: clean.substringBefore("/").substringBeforeLast(":").removePrefix("[").removeSuffix("]")
    val port = fakeUri?.port ?: -1
    val hasPort = port != -1
    val path = fakeUri?.rawPath?.takeIf { it.isNotBlank() && it != "/" } ?: ""

    val isLocalOrIp = isLocalOrPrivateHost(host)
    val hostWithPort = if (hasPort) clean else null

    return if (isLocalOrIp) {
      // Local IP / LAN host: HTTP first, then HTTPS
      val candidates = mutableListOf<String>()
      if (hostWithPort != null) {
        candidates.add("http://$hostWithPort")
        candidates.add("https://$hostWithPort")
      } else if (defaultPort != null && defaultPort > 0) {
        val hostPart = if (host.contains(":") && !host.startsWith("[")) "[$host]" else host
        candidates.add("http://$hostPart:$defaultPort$path")
        candidates.add("http://$clean")
        candidates.add("https://$hostPart:$defaultPort$path")
        candidates.add("https://$clean")
      } else {
        candidates.add("http://$clean")
        candidates.add("https://$clean")
      }
      candidates.distinct()
    } else {
      // Hosted domain / FQDN: HTTPS first, then HTTP
      val candidates = mutableListOf<String>()
      if (hostWithPort != null) {
        candidates.add("https://$hostWithPort")
        candidates.add("http://$hostWithPort")
      } else {
        candidates.add("https://$clean")
        if (defaultPort != null && defaultPort > 0) {
          val hostPart = if (host.contains(":") && !host.startsWith("[")) "[$host]" else host
          candidates.add("https://$hostPart:$defaultPort$path")
          candidates.add("http://$clean")
          candidates.add("http://$hostPart:$defaultPort$path")
        } else {
          candidates.add("http://$clean")
        }
      }
      candidates.distinct()
    }
  }

  /** Fields recovered from a pasted server address such as `https://user@nas:5006/dav`. */
  data class ParsedServerAddress(
    val scheme: String?,
    val host: String,
    val port: Int?,
    val path: String?,
    val username: String?,
  )

  /**
   * Splits a pasted address into its parts so connection forms can fill every field at once.
   * Returns null for plain host names/IPs (nothing to split) and for unparsable input.
   */
  fun parseServerAddress(raw: String): ParsedServerAddress? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val schemeMatch = SCHEME_PREFIX_REGEX.find(trimmed)
    val hasExtras = schemeMatch != null || trimmed.contains('/') || trimmed.contains('@') ||
      (trimmed.count { it == ':' } == 1)
    if (!hasExtras) return null
    val scheme = schemeMatch?.groupValues?.get(1)?.lowercase()
    val uri = runCatching { URI(if (scheme != null) trimmed else "placeholder://$trimmed") }.getOrNull() ?: return null
    val host = uri.host?.removePrefix("[")?.removeSuffix("]")?.takeIf { it.isNotBlank() } ?: return null
    return ParsedServerAddress(
      scheme = scheme,
      host = host,
      port = uri.port.takeIf { it in 1..65535 },
      path = uri.rawPath?.takeIf { it.isNotBlank() && it != "/" }?.let { java.net.URLDecoder.decode(it, "UTF-8") },
      username = uri.rawUserInfo?.substringBefore(':')?.takeIf { it.isNotBlank() },
    )
  }

  fun normalizeUrl(rawUrl: String, defaultPort: Int? = null): String {
    return generateCandidateUrls(rawUrl, defaultPort).firstOrNull() ?: rawUrl.trim()
  }

  /**
   * Returns a dynamic hint for the UI describing how the connection will be attempted.
   */
  fun getConnectionHint(rawUrl: String): String {
    val trimmed = rawUrl.trim()
    if (trimmed.isBlank()) {
      return "HTTP will be tried first for local IPs, HTTPS for domains"
    }
    if (trimmed.startsWith("http://", ignoreCase = true)) {
      return "Using HTTP connection"
    }
    if (trimmed.startsWith("https://", ignoreCase = true)) {
      return "Using secure HTTPS connection"
    }
    val clean = trimmed.removePrefix("//")
    val fakeUri = runCatching { URI("http://$clean") }.getOrNull()
    val host = fakeUri?.host?.takeIf { it.isNotBlank() }
      ?: clean.substringBefore("/").substringBeforeLast(":").removePrefix("[").removeSuffix("]")
    return if (isLocalOrPrivateHost(host)) {
      "Local address detected: HTTP will be tried first"
    } else {
      "Domain detected: HTTPS will be tried first"
    }
  }
}
