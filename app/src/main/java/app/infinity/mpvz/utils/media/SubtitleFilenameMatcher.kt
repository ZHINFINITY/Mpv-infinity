/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */
package app.infinity.mpvz.utils.media

/**
 * Matches a subtitle sidecar to its video. An exact base name with a language/format suffix wins.
 * Different names are matched only when both files describe the same season and episode (or the
 * same special marker) and no other video in the folder owns the subtitle.
 */
object SubtitleFilenameMatcher {
  private val flagTokens = setOf("forced", "default", "sdh", "cc", "hi")
  private val shortLanguageCode = Regex("^[a-z]{2,3}$")
  private val knownLanguages = setOf(
    "ar", "ara", "arabic", "en", "eng", "english", "fr", "fre", "fra", "french", "es", "spa",
    "spanish", "de", "ger", "deu", "german", "it", "ita", "italian", "ru", "rus", "russian",
    "tr", "tur", "turkish", "fa", "per", "fas", "persian", "farsi", "ur", "urd", "urdu",
    "hi", "hin", "hindi", "ja", "jpn", "jp", "japanese", "ko", "kor", "korean", "zh", "chi",
    "zho", "chinese", "pt", "por", "portuguese", "nl", "dut", "nld", "dutch", "pl", "pol",
    "polish", "el", "gre", "ell", "greek", "he", "heb", "hebrew", "hu", "hun", "hungarian",
    "cs", "cze", "ces", "czech", "ro", "rum", "ron", "romanian", "uk", "ukr", "ukrainian",
    "vi", "vie", "vietnamese", "th", "tha", "thai", "id", "ind", "indonesian", "ms", "may",
    "msa", "malay", "sv", "swe", "swedish", "no", "nor", "norwegian", "da", "dan", "danish",
    "fi", "fin", "finnish", "bg", "bul", "bulgarian", "hr", "hrv", "croatian", "sr", "srp",
    "serbian", "sk", "slk", "slovak", "sl", "slv", "slovenian", "ku", "kur", "ckb", "kurdish",
    "sw", "swa", "swahili", "tl", "tgl", "filipino", "bn", "ben", "bengali", "ta", "tam",
    "tamil", "te", "tel", "telugu", "ml", "mal", "malayalam", "mr", "mar", "marathi",
    "gu", "guj", "gujarati", "pa", "pan", "punjabi", "kn", "kan", "kannada",
  )
  private val trailingFlagRegex =
    Regex("(?i)[._-](?:forced|default|sdh|cc|hi)$")
  private val trailingLanguageRegex =
    Regex("(?i)[._-]([A-Za-z]{2,20}(?:[-_][A-Za-z]{2,4})?)$")
  // Leading-number names ("05 - S1-Title") often contain hyphens in the title, so only dot and
  // underscore can start a language/flag suffix there.
  private val leadingFlagRegex =
    Regex("(?i)[._](?:forced|default|sdh|cc|hi)(?:[-_](?:forced|default|sdh|cc|hi))*$")
  private val leadingLanguageRegex =
    Regex("(?i)[._]([A-Za-z]{2,20}(?:[-_][A-Za-z]{2,4})?(?:[-_](?:forced|default|sdh|cc|hi))*)$")

  fun matches(subtitleFileName: String, videoFileName: String): Boolean =
    matchesInFolder(subtitleFileName, videoFileName, listOf(videoFileName))

  /**
   * Matches against the video while checking all video names present in the folder. The episode
   * fallback is accepted only when no other video matches the exact name and exactly one video
   * matches by season/episode.
   */
  fun matchesInFolder(
    subtitleFileName: String,
    videoFileName: String,
    folderVideoFileNames: Collection<String>,
  ): Boolean {
    if (matchesStrict(subtitleFileName, videoFileName)) return true
    val subtitleTag = EpisodeFilenameParser.parse(subtitleFileName)
    if (subtitleTag.episode == null && subtitleTag.special == null) return false
    if (!hasValidEpisodeSuffix(subtitleFileName)) return false
    val otherVideos =
      folderVideoFileNames.filter { !it.equals(videoFileName, ignoreCase = true) }.distinct()
    if (otherVideos.any { matchesStrict(subtitleFileName, it) }) return false
    val episodeMatches =
      (listOf(videoFileName) + otherVideos)
        .distinctBy { it.lowercase() }
        .filter { name ->
          EpisodeFilenameParser.compatible(EpisodeFilenameParser.parse(name), subtitleTag)
        }
    return episodeMatches.size == 1 &&
      episodeMatches.single().equals(videoFileName, ignoreCase = true)
  }

  /** Matches only when the subtitle shares the video base name plus a language/format suffix. */
  fun matchesStrict(subtitleFileName: String, videoFileName: String): Boolean {
    val subtitleBase =
      EpisodeFilenameParser.withoutExtension(subtitleFileName).trim().lowercase()
    val videoBase = EpisodeFilenameParser.withoutExtension(videoFileName).trim().lowercase()
    if (subtitleBase.isBlank() || videoBase.isBlank()) return false
    if (subtitleBase == videoBase) return true

    val suffix = sequenceOf('.', '_', '-')
      .firstNotNullOfOrNull { separator ->
        val prefix = "$videoBase$separator"
        subtitleBase.takeIf { it.startsWith(prefix) }?.removePrefix(prefix)
      } ?: return false
    return isValidSuffix(suffix)
  }

  /**
   * Accepts flag-only suffixes, a known language code or full name with an optional region
   * subtag, then flags such as forced/sdh. Arbitrary words are rejected.
   */
  private fun isValidSuffix(suffix: String): Boolean {
    val dotParts = suffix.split('.')
    if (dotParts.any { it.isEmpty() }) return false
    fun isFlagPart(part: String): Boolean {
      val tokens = part.split('-', '_')
      return tokens.isNotEmpty() && tokens.all { it.isNotEmpty() && it in flagTokens }
    }
    val first = dotParts.first()
    val firstTokens = first.split('-', '_')
    if (firstTokens.any { it.isEmpty() }) return false
    if (isFlagPart(first)) return dotParts.drop(1).all { part -> isFlagPart(part) }
    val primary = firstTokens.first()
    if (primary !in knownLanguages && !shortLanguageCode.matches(primary)) return false
    var index = 1
    // A region subtag such as -US or _BR may follow the language. A dot starts a new suffix.
    if (index < firstTokens.size) {
      val next = firstTokens[index]
      if (next !in flagTokens && next.length in 2..4 && next.all { it.isLetter() }) {
        index++
      }
    }
    if (!firstTokens.drop(index).all { it in flagTokens }) return false
    return dotParts.drop(1).all { part -> isFlagPart(part) }
  }

  /** True when the text after the episode/special marker is empty or a valid language/flag suffix. */
  fun hasValidEpisodeSuffix(subtitleFileName: String): Boolean {
    // Leading-number names ("05 - S1-Title.ar") put the title after the episode marker, so
    // validate only the trailing suffix instead of the text after the marker. If a later
    // explicit marker exists ("05 - Other.S01E05.en.notes"), use that marker instead.
    if (
      EpisodeFilenameParser.hasLeadingEpisodeNumber(subtitleFileName) &&
        !EpisodeFilenameParser.hasExplicitEpisodeMarker(subtitleFileName)
    ) {
      return hasValidLeadingNumberSuffix(subtitleFileName)
    }
    val suffix = EpisodeFilenameParser.suffixAfterEpisodeMarker(subtitleFileName) ?: return true
    val trimmed = suffix.trimStart('.', '_', '-')
    if (trimmed.isEmpty()) return true
    if (trimmed.any { it.isWhitespace() }) return false
    return isValidSuffix(trimmed.lowercase())
  }

  private fun hasValidLeadingNumberSuffix(subtitleFileName: String): Boolean {
    val base = EpisodeFilenameParser.withoutExtension(subtitleFileName).trim()
    val suffix = languageSuffix(subtitleFileName)
    val title = if (suffix.isEmpty()) base else base.dropLast(suffix.length)
    val dot = title.lastIndexOf('.')
    if (dot < 0) return true
    val token = title.substring(dot + 1).lowercase()
    if (token.isEmpty() || !token.all { it.isLetter() }) return true
    return token !in flagTokens && token !in knownLanguages && !shortLanguageCode.matches(token)
  }

  /** Returns the language/format suffix after the video base, including its leading separator. */
  fun strictSuffix(subtitleFileName: String, videoFileName: String): String? {
    val subtitleBase = EpisodeFilenameParser.withoutExtension(subtitleFileName).trim()
    val videoBase = EpisodeFilenameParser.withoutExtension(videoFileName).trim()
    if (!subtitleBase.startsWith(videoBase, ignoreCase = true)) return null
    return subtitleBase.substring(videoBase.length)
  }

  /**
   * Extracts a trailing language tag (and optional flags such as forced/sdh) from a subtitle
   * name that does not share the video base name. Returns "" when no known tag is present.
   */
  fun languageSuffix(subtitleFileName: String): String {
    val base = EpisodeFilenameParser.withoutExtension(subtitleFileName).trim()
    val leadingOnly =
      EpisodeFilenameParser.hasLeadingEpisodeNumber(subtitleFileName) &&
        !EpisodeFilenameParser.hasExplicitEpisodeMarker(subtitleFileName)
    val flagRegex = if (leadingOnly) leadingFlagRegex else trailingFlagRegex
    val languageRegex = if (leadingOnly) leadingLanguageRegex else trailingLanguageRegex
    var cut = base.length
    while (true) {
      val flag = flagRegex.find(base.substring(0, cut)) ?: break
      cut = flag.range.first
    }
    languageRegex.find(base.substring(0, cut))?.let { match ->
      val token = match.groupValues[1].lowercase()
      val primary = token.substringBefore('-').substringBefore('_')
      if (
        token in knownLanguages ||
          primary in knownLanguages ||
          shortLanguageCode.matches(primary)
      ) {
        cut = match.range.first
      }
    }
    if (cut >= base.length) return ""
    return base.substring(cut)
  }
}
