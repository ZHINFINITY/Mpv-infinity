/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import java.io.File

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

internal class CustomMpvAfCache {
  private data class Entry(
    val fromFile: Boolean,
    val filePath: String?,
    val lastModified: Long,
    val length: Long,
    val content: String?,
    val prefText: String?,
    val parsedAf: String,
  )

  @Volatile private var cached: Entry? = null

  fun get(
    confFile: File,
    readPrefText: () -> String,
    readFileText: (File) -> String = { it.readText() },
  ): String {
    val existing = cached
    if (confFile.isFile) {
      val path = confFile.path
      val lastModified = confFile.lastModified()
      val length = confFile.length()
      var validatedText: String? = null
      if (
        existing != null &&
        existing.fromFile &&
        existing.filePath == path &&
        existing.lastModified == lastModified &&
        existing.length == length
      ) {
        // Same length and millisecond mtime can hide an edit; confirm the bytes through the
        // injected reader before serving the cached parse so same-size rewrites are never stale.
        val current =
          try {
            readFileText(confFile)
          } catch (_: Exception) {
            return ""
          }
        if (current == existing.content) {
          return existing.parsedAf
        }
        validatedText = current
      }
      val text =
        validatedText
          ?: try {
            readFileText(confFile)
          } catch (_: Exception) {
            // Do not cache transient I/O errors as valid empty configuration;
            // retry reading on the next lookup once file access recovers.
            return ""
          }
      val parsed = MpvConfAudioFilterParser.extractCustomAfFromMpvConf(text)
      cached =
        Entry(
          fromFile = true,
          filePath = path,
          lastModified = lastModified,
          length = length,
          content = text,
          prefText = null,
          parsedAf = parsed,
        )
      return parsed
    }
    val prefText = readPrefText()
    if (existing != null && !existing.fromFile && existing.prefText == prefText) {
      return existing.parsedAf
    }
    val parsed = MpvConfAudioFilterParser.extractCustomAfFromMpvConf(prefText)
    cached =
      Entry(
        fromFile = false,
        filePath = null,
        lastModified = 0L,
        length = 0L,
        content = null,
        prefText = prefText,
        parsedAf = parsed,
      )
    return parsed
  }
}
