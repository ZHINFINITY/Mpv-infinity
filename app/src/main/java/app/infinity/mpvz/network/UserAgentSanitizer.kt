/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.network

/**
 * Normalizes a user-supplied user-agent value into one printable, single-line HTTP header value.
 *
 * Users sometimes paste a whole browser request header block ("User-Agent: ...\nAccept-Language: ...\n...").
 * WebSettings.setUserAgentString throws IllegalArgumentException for such multi-line values.
 */
object UserAgentSanitizer {
  private val whitespace = Regex("\\s+")

  fun sanitize(raw: String?): String {
    val lines =
      raw
        .orEmpty()
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .lineSequence()
        .map(String::trim)
        .filter(String::isNotEmpty)
        .toList()
    if (lines.isEmpty()) return ""
    val headerValue =
      lines
        .firstOrNull { it.startsWith("user-agent:", ignoreCase = true) }
        ?.substringAfter(':')
    return (headerValue ?: lines.first())
      .map { if (it in ' '..'~') it else ' ' }
      .joinToString("")
      .replace(whitespace, " ")
      .trim()
  }
}
