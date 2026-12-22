/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.networkstreaming

data class EpisodeRename(
  val originalName: String,
  val proposedName: String,
)

/**
 * On-device, offline episode filename normalizer. Scans a folder's file names, recognizes common
 * season/episode markers (S01E02, 1x02, Season 1 Episode 2, EP02) and produces clean, consistent
 * names like "Jujutsu Kaisen - S01E02.mkv" so shuffled release names no longer play out of order.
 */
object EpisodeRenamePolicy {
  private val VIDEO_EXTENSIONS =
    setOf("mkv", "mp4", "avi", "mov", "m4v", "webm", "ts", "m2ts", "wmv", "flv", "mpg", "mpeg", "ogm", "divx", "3gp")

  private val SEASON_EPISODE =
    Regex("""(?i)\bS(\d{1,2})\s*E(\d{1,3})(?:\s*[-~]\s*E?(\d{1,3})|\s*E(\d{1,3}))?\b""")
  private val X_EPISODE = Regex("""(?i)\b(\d{1,2})x(\d{1,3})\b""")
  private val WORD_EPISODE = Regex("""(?i)\bseason\s*(\d{1,2})\s*episode\s*(\d{1,3})\b""")
  private val SHORT_EPISODE = Regex("""(?i)\bep?\s*(\d{1,3})\b""")
  private val BRACKETS = Regex("""\[[^\]]*\]|\([^)]*\)|\{[^}]*\}""")
  private val TITLE_JUNK =
    Regex(
      """(?i)\b(?:2160p|1080p|1080i|720p|576p|480p|4k|uhd|hdr10\+?|hdr|dv|do[vb]i|dolby\s*vision|x264|x265|h\.?264|h\.?265|hevc|avc|10\s*bit|8\s*bit|web[-\s]?dl|webrip|web|bluray|blu[-\s]?ray|bdrip|brrip|dvdrip|hdtv|remux|proper|repack|aac\d?(?:\.\d)?|eac3|ac3|ddp?\d?(?:\.\d)?|dts(?:[-\s]?hd)?|flac|opus|atmos|truehd|dual\s*audio|multi|v\d+)\b""",
    )

  // Show titles keep ordinary words such as "Web", "Proper" or "Multi"; only unambiguous
  // release tags (resolution, codec, source, audio) are stripped from the title segment.
  private val SHOW_TITLE_JUNK =
    Regex(
      """(?i)\b(?:2160p|1080p|1080i|720p|576p|480p|4k|uhd|hdr10\+?|hdr|dolby\s*vision|x264|x265|h\.?264|h\.?265|hevc|avc|10\s*bit|8\s*bit|web[-\s]?dl|webrip|bluray|blu[-\s]?ray|bdrip|brrip|dvdrip|hdtv|remux|aac\d?(?:\.\d)?|eac3|ac3|ddp?\d?(?:\.\d)?|dts(?:[-\s]?hd)?|flac|opus|atmos|truehd)\b""",
    )
  private val NULL_WORDS = Regex("""(?i)^(?:null|none|undefined|na)$""")

  fun propose(
    fileNames: List<String>,
    reservedNames: Collection<String> = emptyList(),
  ): List<EpisodeRename> {
    val parsed =
      fileNames.mapNotNull { name ->
        val parsedName = parse(name) ?: return@mapNotNull null
        if (parsedName == name) null else EpisodeRename(name, parsedName)
      }
    if (parsed.isEmpty()) return emptyList()
    // External reservations (for example AI-suggested targets) are never released. Pending
    // originals are only freed when their own entry is allocated, so a rename can never claim a
    // name another pending file still holds.
    val external = reservedNames.map { it.lowercase() }.toSet()
    val reserved = fileNames.map { it.lowercase() }.toMutableSet()
    val allocated =
      parsed.map { rename ->
        reserved.remove(rename.originalName.lowercase())
        var candidate = rename.proposedName
        if (candidate.lowercase() in reserved || candidate.lowercase() in external) {
          candidate = uniqueName(rename.proposedName, reserved + external)
        }
        reserved += candidate.lowercase()
        rename.copy(proposedName = candidate)
      }
    return allocated.filter { it.proposedName.lowercase() != it.originalName.lowercase() }
  }

  private fun uniqueName(proposed: String, reserved: Set<String>): String {
    val dot = proposed.lastIndexOf('.')
    val stem = if (dot > 0) proposed.substring(0, dot) else proposed
    val ext = if (dot > 0) proposed.substring(dot) else ""
    var index = 2
    while (true) {
      val candidate = "$stem ($index)$ext"
      if (candidate.lowercase() !in reserved) return candidate
      index++
    }
  }

  fun parse(fileName: String): String? {
    val trimmed = fileName.trim()
    if (trimmed.isEmpty() || trimmed.startsWith(".")) return null
    val dot = trimmed.lastIndexOf('.')
    if (dot <= 0) return null
    val ext = trimmed.substring(dot + 1).lowercase()
    if (ext !in VIDEO_EXTENSIONS) return null
    val rawBase = trimmed.substring(0, dot)
    val withoutBrackets = BRACKETS.replace(rawBase, " ")
    if (withoutBrackets == rawBase && !rawBase.any { it == ' ' || it == '.' || it == '_' }) return null

    val normalized = normalize(withoutBrackets)
    if (normalized.isBlank()) return null

    val marker = findMarker(normalized) ?: return null
    val titleSegment = normalized.substring(0, marker.range.first)
    val restSegment = normalized.substring(marker.range.last + 1)
    val showTitle = cleanTitle(titleSegment, stripEpisodeAfter = true, showTitle = true)
    if (showTitle.isBlank()) return null
    val episodeTitle = cleanTitle(restSegment, stripEpisodeAfter = false).takeIf { it.isNotBlank() }
    val name = buildString {
      append(showTitle)
      append(" - ")
      append(marker.label)
      if (episodeTitle != null) {
        append(" - ")
        append(episodeTitle)
      }
    }
    val result = "$name.$ext"
    return if (result.lowercase() == trimmed.lowercase()) null else result
  }

  private data class Marker(val label: String, val range: IntRange)

  private fun findMarker(text: String): Marker? {
    SEASON_EPISODE.find(text)?.let { match ->
      val season = match.groupValues[1].toIntOrNull() ?: return@let
      val firstEpisode = match.groupValues[2].toIntOrNull() ?: return@let
      val secondEpisode =
        (match.groupValues.getOrNull(3)?.takeIf { it.isNotEmpty() } ?: match.groupValues.getOrNull(4))
          ?.toIntOrNull()
      if (firstEpisode <= 0) return@let
      val label =
        if (secondEpisode != null && secondEpisode > firstEpisode) {
          "S%02dE%02d-E%02d".format(season, firstEpisode, secondEpisode)
        } else {
          "S%02dE%02d".format(season, firstEpisode)
        }
      return Marker(label, match.range)
    }
    WORD_EPISODE.find(text)?.let { match ->
      val season = match.groupValues[1].toIntOrNull() ?: return@let
      val episode = match.groupValues[2].toIntOrNull() ?: return@let
      if (episode <= 0) return@let
      return Marker("S%02dE%02d".format(season, episode), match.range)
    }
    X_EPISODE.find(text)?.let { match ->
      val season = match.groupValues[1].toIntOrNull() ?: return@let
      val episode = match.groupValues[2].toIntOrNull() ?: return@let
      if (episode <= 0) return@let
      return Marker("S%02dE%02d".format(season, episode), match.range)
    }
    val normalizedForShort = text
    SHORT_EPISODE.find(normalizedForShort)?.let { match ->
      val episode = match.groupValues[1].toIntOrNull() ?: return@let
      if (episode <= 0) return@let
      val before = text.substring(0, match.range.first).trim()
      // Bare "E02" / "EP02" only counts as an episode marker when it isn't part of a title token.
      if (before.isEmpty()) return@let
      return Marker("S01E%02d".format(episode), match.range)
    }
    return null
  }

  private fun normalize(text: String): String =
    text
      .replace(Regex("""[._]+"""), " ")
      .replace(Regex("""\s+"""), " ")
      .trim(' ', '-', '–', '—')

  private fun cleanTitle(segment: String, stripEpisodeAfter: Boolean, showTitle: Boolean = false): String {
    var text = segment
    if (stripEpisodeAfter) {
      // Drop a trailing season-only token like "S01" or "Season 1" left before the marker.
      text = text.replace(Regex("""(?i)(?:^|[\s\-–—])s\d{1,2}$"""), "")
      text = text.replace(Regex("""(?i)(?:^|[\s\-–—])season\s*\d{1,2}$"""), "")
    }
    text = (if (showTitle) SHOW_TITLE_JUNK else TITLE_JUNK).replace(text, " ")
    text = text.replace(Regex("""\s*[-–—]\s*$"""), "")
    text = text.replace(Regex("""^[\s\-–—]+|[\s\-–—]+$"""), "")
    text = text.replace(Regex("""\s+"""), " ").trim()
    val words = text.split(' ').filter { it.isNotBlank() && !NULL_WORDS.matches(it) }
    val cleaned = words.joinToString(" ")
    return cleaned.trim(' ', '-', '–', '—', ',')
  }
}
