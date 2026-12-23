/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.utils.media

enum class SpecialKind(val label: String) {
  SP("SP"),
  OVA("OVA"),
  OAD("OAD"),
  NCOP("NCOP"),
  NCED("NCED"),
}

data class EpisodeTag(
  val season: Int? = null,
  val episode: Int? = null,
  val special: SpecialKind? = null,
)

/**
 * Extracts season, episode and special markers from a file name.
 * The parser is shared by batch rename and subtitle matching so both use the same rules.
 */
object EpisodeFilenameParser {
  // Union of FileTypeUtils.VIDEO_EXTENSIONS, SubtitleOps.isSubtitleFile extensions and
  // PlayerViewModel.VALID_SUBTITLE_EXTENSIONS.
  private val MEDIA_EXTENSIONS = setOf(
    "mkv", "mp4", "avi", "mov", "m4v", "webm", "ts", "m2ts", "wmv", "flv", "mpg", "mpeg",
    "ogm", "divx", "3gp", "3g2", "m2v", "ogv", "mts", "vob", "xvid", "f4v", "rm", "rmvb",
    "asf", "srt", "subrip", "vtt", "ass", "ssa", "sub", "idx", "sup", "xml", "ttml", "dfxp",
    "itt", "ebu", "imsc", "usf", "sbv", "srv1", "srv2", "srv3", "json", "sami", "smi", "mpl",
    "pjs", "stl", "rt", "psb", "cap", "scc", "vttx", "lrc", "krc", "txt", "pgs",
  )

  private val ARABIC_DIGITS =
    mapOf(
      '٠' to '0',
      '١' to '1',
      '٢' to '2',
      '٣' to '3',
      '٤' to '4',
      '٥' to '5',
      '٦' to '6',
      '٧' to '7',
      '٨' to '8',
      '٩' to '9',
    )

  private val ARABIC_SEASONS =
    mapOf(
      "الأول" to 1,
      "الاول" to 1,
      "الثاني" to 2,
      "الثالث" to 3,
      "الرابع" to 4,
      "الخامس" to 5,
      "السادس" to 6,
      "السابع" to 7,
      "الثامن" to 8,
      "التاسع" to 9,
      "العاشر" to 10,
    )

  private val SPECIAL_REGEX =
    Regex(
      """(?i)(?<![A-Za-z0-9])(NCOP|NCED|OVA|OAD|SPECIAL|SP)(?![A-Za-z])[\s._-]*(\d{1,3})?(?!\d)""",
    )
  private val SEASON_EPISODE_REGEX =
    Regex("""(?i)(?<![A-Za-z0-9])S(\d{1,2})[\s._-]*E(\d{1,3})(?!\d)""")
  private val CROSS_EPISODE_REGEX =
    Regex("""(?i)(?<![A-Za-z0-9])(\d{1,2})x(\d{1,3})(?!\d)""")
  private val WORD_EPISODE_REGEX =
    Regex("""(?i)(?<![A-Za-z0-9])Season[\s._-]*(\d{1,2})[\s._-]*(?:Episode|Ep|E)[\s._-]*(\d{1,3})(?!\d)""")
  private val EP_MARKER_REGEX =
    Regex("""(?i)(?<![A-Za-z0-9])(?:Episode|Ep|E)[\s._-]*(\d{1,3})(?!\d)""")
  private val DASH_EPISODE_REGEX =
    Regex("""(?:^|[\s._])(?:-|–|—)\s*(\d{1,4})(?!\d|[pPiI])\b""")
  private val LEADING_EPISODE_REGEX =
    Regex("""^(\d{1,3})\s+[-–—]\s+""")

  private val SEASON_WORD_REGEX =
    Regex("""(?i)(?<![A-Za-z0-9])Season[\s._-]*(\d{1,2})(?!\d)""")
  private val ORDINAL_SEASON_REGEX =
    Regex("""(?i)(?<![A-Za-z0-9])(\d{1,2})(?:st|nd|rd|th)[\s._-]*Season(?!\w)""")
  private val ARABIC_SEASON_REGEX =
    Regex("""(?:ال)?موسم\s*(?:ال)?([0-9]{1,2}|الأول|الاول|الثاني|الثالث|الرابع|الخامس|السادس|السابع|الثامن|التاسع|العاشر)""")
  private val SHORT_SEASON_REGEX =
    Regex("""(?i)(?<![A-Za-z0-9])S(\d{1,2})(?!\d)""")
  private val LEADING_SEASON_REGEX =
    Regex("""^(\d{1,2})(?=[A-Za-z\u0600-\u06FF])(?![Dd]\b)""")

  private val NOISE_EPISODE_NUMBERS = setOf(264, 265, 480, 576, 720, 1080, 2160)

  private fun normalizeDigits(text: String): String =
    buildString(text.length) { text.forEach { char -> append(ARABIC_DIGITS[char] ?: char) } }

  private fun isNoiseNumber(number: Int): Boolean =
    number in 1900..2099 || number in NOISE_EPISODE_NUMBERS

  /** Removes a known media extension while preserving dots inside base names. */
  fun withoutExtension(fileName: String): String {
    val dot = fileName.lastIndexOf('.')
    if (dot <= 0) return fileName
    val extension = fileName.substring(dot + 1).lowercase()
    return if (extension in MEDIA_EXTENSIONS) fileName.substring(0, dot) else fileName
  }

  fun parse(fileName: String): EpisodeTag {
    val base = normalizeDigits(withoutExtension(fileName))
    val specialMatch = SPECIAL_REGEX.find(base)
    val specialKind =
      when (specialMatch?.groupValues?.get(1)?.uppercase()) {
        "SP",
        "SPECIAL" -> SpecialKind.SP
        "OVA" -> SpecialKind.OVA
        "OAD" -> SpecialKind.OAD
        "NCOP" -> SpecialKind.NCOP
        "NCED" -> SpecialKind.NCED
        else -> null
      }
    if (specialKind != null) {
      val number = specialMatch?.groupValues?.getOrNull(2)?.toIntOrNull()?.takeIf { it > 0 }
      return EpisodeTag(season = parseSeason(base), episode = number, special = specialKind)
    }

    var season: Int? = null
    var episode: Int? = null

    SEASON_EPISODE_REGEX.find(base)?.let { match ->
      val parsedSeason = match.groupValues[1].toIntOrNull()
      val parsedEpisode = match.groupValues[2].toIntOrNull()
      if (parsedSeason != null && parsedEpisode != null && parsedEpisode > 0) {
        season = parsedSeason.takeIf { it >= 0 }
        episode = parsedEpisode
      }
    }
    if (episode == null) {
      CROSS_EPISODE_REGEX.find(base)?.let { match ->
        val parsedSeason = match.groupValues[1].toIntOrNull()
        val parsedEpisode = match.groupValues[2].toIntOrNull()
        if (parsedSeason != null && parsedEpisode != null && parsedEpisode > 0) {
          season = parsedSeason.takeIf { it >= 0 }
          episode = parsedEpisode
        }
      }
    }
    if (episode == null) {
      WORD_EPISODE_REGEX.find(base)?.let { match ->
        val parsedSeason = match.groupValues[1].toIntOrNull()
        val parsedEpisode = match.groupValues[2].toIntOrNull()
        if (parsedSeason != null && parsedEpisode != null && parsedEpisode > 0) {
          season = parsedSeason.takeIf { it >= 0 }
          episode = parsedEpisode
        }
      }
    }
    if (episode == null) {
      EP_MARKER_REGEX.findAll(base).forEach { match ->
        val value = match.groupValues[1].toIntOrNull()
        if (episode == null && value != null && value > 0 && !isNoiseNumber(value)) {
          episode = value
        }
      }
    }
    if (episode == null) {
      DASH_EPISODE_REGEX.findAll(base).forEach { match ->
        val value = match.groupValues[1].toIntOrNull()
        if (episode == null && value != null && value > 0 && !isNoiseNumber(value)) {
          episode = value
        }
      }
    }
    if (episode == null) {
      LEADING_EPISODE_REGEX.find(base.trim())?.let { match ->
        val value = match.groupValues[1].toIntOrNull()
        if (value != null && value > 0 && !isNoiseNumber(value)) {
          episode = value
        }
      }
    }

    if (season == null) season = parseSeason(base)
    return EpisodeTag(season = season, episode = episode)
  }

  /** Finds a season marker in a file or folder name. */
  fun parseSeason(name: String): Int? {
    val base = normalizeDigits(name)
    ORDINAL_SEASON_REGEX.find(base)?.let { match ->
      match.groupValues[1].toIntOrNull()?.takeIf { it >= 0 }?.let { return it }
    }
    SEASON_WORD_REGEX.find(base)?.let { match ->
      match.groupValues[1].toIntOrNull()?.takeIf { it >= 0 }?.let { return it }
    }
    ARABIC_SEASON_REGEX.find(base)?.let { match ->
      val value = match.groupValues[1]
      val parsed = value.toIntOrNull() ?: ARABIC_SEASONS[value]
      parsed?.takeIf { it >= 0 }?.let { return it }
    }
    SEASON_EPISODE_REGEX.find(base)?.let { match ->
      match.groupValues[1].toIntOrNull()?.takeIf { it >= 0 }?.let { return it }
    }
    SHORT_SEASON_REGEX.find(base)?.let { match ->
      match.groupValues[1].toIntOrNull()?.takeIf { it >= 0 }?.let { return it }
    }
    LEADING_SEASON_REGEX.find(base.trim())?.let { match ->
      match.groupValues[1].toIntOrNull()?.takeIf { it >= 0 }?.let { return it }
    }
    return null
  }

  /** True when the name has an episode or special marker other than a leading episode number. */
  fun hasExplicitEpisodeMarker(fileName: String): Boolean {
    val base = normalizeDigits(withoutExtension(fileName))
    if (SPECIAL_REGEX.containsMatchIn(base)) return true
    if (SEASON_EPISODE_REGEX.containsMatchIn(base)) return true
    if (CROSS_EPISODE_REGEX.containsMatchIn(base)) return true
    if (WORD_EPISODE_REGEX.containsMatchIn(base)) return true
    if (
      EP_MARKER_REGEX.findAll(base).any { match ->
        val value = match.groupValues[1].toIntOrNull()
        value != null && value > 0 && !isNoiseNumber(value)
      }
    ) {
      return true
    }
    if (
      DASH_EPISODE_REGEX.findAll(base).any { match ->
        val value = match.groupValues[1].toIntOrNull()
        value != null && value > 0 && !isNoiseNumber(value)
      }
    ) {
      return true
    }
    return false
  }

  /** True when the name starts with a leading episode number such as "05 - Title". */
  fun hasLeadingEpisodeNumber(fileName: String): Boolean {
    val base = normalizeDigits(withoutExtension(fileName)).trim()
    val match = LEADING_EPISODE_REGEX.find(base) ?: return false
    val value = match.groupValues[1].toIntOrNull()
    return value != null && value > 0 && !isNoiseNumber(value)
  }

  /** Returns the text after the episode/special marker, or null when no marker is found. */
  fun suffixAfterEpisodeMarker(fileName: String): String? {
    val base = normalizeDigits(withoutExtension(fileName))
    val ends = mutableListOf<Int>()
    SPECIAL_REGEX.find(base)?.let { ends.add(it.range.last) }
    SEASON_EPISODE_REGEX.find(base)?.let { ends.add(it.range.last) }
    CROSS_EPISODE_REGEX.find(base)?.let { ends.add(it.range.last) }
    WORD_EPISODE_REGEX.find(base)?.let { ends.add(it.range.last) }
    EP_MARKER_REGEX.findAll(base).forEach { match ->
      val value = match.groupValues[1].toIntOrNull()
      if (value != null && value > 0 && !isNoiseNumber(value)) ends.add(match.range.last)
    }
    DASH_EPISODE_REGEX.findAll(base).forEach { match ->
      val value = match.groupValues[1].toIntOrNull()
      if (value != null && value > 0 && !isNoiseNumber(value)) ends.add(match.range.last)
    }
    LEADING_EPISODE_REGEX.find(base)?.let { match ->
      val value = match.groupValues[1].toIntOrNull()
      if (value != null && value > 0 && !isNoiseNumber(value)) ends.add(match.range.last)
    }
    val markerEnd = ends.maxOrNull() ?: return null
    return base.substring(markerEnd + 1)
  }

  /** True when a subtitle and a video describe the same season/episode or special. */
  fun compatible(video: EpisodeTag, subtitle: EpisodeTag): Boolean {
    if (video.special != subtitle.special) return false
    val videoSeason = video.season
    val subtitleSeason = subtitle.season
    if (videoSeason != null && subtitleSeason != null && videoSeason != subtitleSeason) {
      return false
    }
    val videoEpisode = video.episode
    val subtitleEpisode = subtitle.episode
    if (video.special != null && videoEpisode == null && subtitleEpisode == null) return true
    if (videoEpisode == null || subtitleEpisode == null) return false
    return videoEpisode == subtitleEpisode
  }
}
