/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

internal object MpvConfAudioFilterParser {
  fun extractCustomAfFromMpvConf(text: String): String {
    if (text.isBlank()) return ""
    return text
      .lineSequence()
      .map { it.trim() }
      .filter {
        !it.startsWith("#") &&
          (
            it.startsWith("af=") ||
              it.startsWith("af =") ||
              it.startsWith("af-add=") ||
              it.startsWith("af-add =") ||
              it.startsWith("af-append=") ||
              it.startsWith("af-append =")
            )
      }
      .map { line -> line.substringAfter("=").trim() }
      .filter { it.isNotBlank() }
      .joinToString(",")
  }
}
