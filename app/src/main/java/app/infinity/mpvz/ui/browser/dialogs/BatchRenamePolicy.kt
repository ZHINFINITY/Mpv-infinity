/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.dialogs

import app.infinity.mpvz.utils.media.EpisodeFilenameParser
import app.infinity.mpvz.utils.media.EpisodeTag
import app.infinity.mpvz.utils.media.SpecialKind
import app.infinity.mpvz.utils.media.SubtitleFilenameMatcher
import java.util.Locale

/**
 * Pure planning logic for folder-wide batch rename. It reads the real season and episode numbers
 * from file names (or falls back to natural order), pairs sidecar subtitles by exact name first and
 * by a unique season/episode match second, keeps language suffixes, and resolves collisions
 * against existing files without ever overwriting them.
 */
object BatchRenamePolicy {
  const val PLACEHOLDER_BASE = "[New Base Name]"
  private const val MAX_STEM_ATTEMPTS = 10_000

  enum class Kind { VIDEO, SUBTITLE }

  enum class NameFormat(val label: String) {
    EP_SEASON_BASE("01 - S3-Base"),
    BASE_SXE("Base - S03E01"),
    NUMBER_BASE("01 - Base"),
  }

  data class SourceFile(
    val key: String,
    val fileName: String,
    val directory: String = "",
  )

  data class Row(
    val key: String,
    val kind: Kind,
    val originalName: String,
    val newName: String,
    val number: Int,
    val directory: String,
    val pairedVideoKey: String? = null,
    val conflict: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val special: SpecialKind? = null,
  ) {
    val needsRename: Boolean
      get() = conflict == null && originalName != newName
  }

  data class Conflict(
    val key: String,
    val originalName: String,
    val directory: String,
    val message: String,
  )

  data class Plan(
    val videos: List<Row>,
    val subtitles: List<Row>,
    val conflicts: List<Conflict> = emptyList(),
  ) {
    val allRows: List<Row>
      get() = videos + subtitles
  }

  /**
   * Validation messages are shown verbatim in the rename screen.
   * Returns null when the base name can be used.
   */
  fun validateBaseName(baseName: String): String? {
    val trimmed = baseName.trim()
    if (trimmed.isEmpty()) return "Enter a base name"
    if (trimmed == "." || trimmed == "..") return "Invalid base name"
    // Playback's local subtitle matcher strips a dot suffix from the video base name,
    // so an internal dot would hide paired sidecars from discovery.
    if ('.' in trimmed) return "Base name cannot contain dots"
    if (trimmed.any { it == '/' || it == '\\' || it == '\u0000' || it.code < 32 }) {
      return "Base name contains invalid characters"
    }
    return null
  }

  /** Builds a default base name from the selected file names, then from the folder name. */
  fun suggestBaseName(videos: List<SourceFile>): String {
    if (videos.isEmpty()) return ""
    val titles = videos.map { cleanTitleForBase(it.fileName) }.filter { it.isNotBlank() }
    val common = commonWordPrefix(titles)
    val fileCandidate = sanitizeBase(common)
    if (fileCandidate.length >= 2 && fileCandidate.any { it.isLetter() }) return fileCandidate

    val first = videos.first().directory.trimEnd('/', '\\')
    var folder = first.substringAfterLast('/').substringAfterLast('\\')
    var folderCandidate = sanitizeBase(cleanTitleForBase(folder))
    if (folderCandidate.isEmpty()) {
      val parent = parentPath(first).orEmpty()
      folder = parent.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')
      folderCandidate = sanitizeBase(cleanTitleForBase(folder))
    }
    if (folderCandidate.length >= 2 && folderCandidate.any { it.isLetter() }) return folderCandidate
    return ""
  }

  fun buildPlan(
    videos: List<SourceFile>,
    subtitles: List<SourceFile>,
    baseName: String,
    existingNamesByDirectory: Map<String, Set<String>> = emptyMap(),
    siblingVideoNamesByDirectory: Map<String, Set<String>> = emptyMap(),
    manualSeason: Int? = null,
    episodeOffset: Int = 0,
    format: NameFormat = NameFormat.EP_SEASON_BASE,
  ): Plan {
    if (videos.isEmpty()) return Plan(emptyList(), emptyList())

    val base = baseName.trim().ifEmpty { PLACEHOLDER_BASE }
    val sortedVideos =
      videos.sortedWith(
        Comparator { a, b ->
          val cmp = naturalCompare(a.fileName, b.fileName)
          if (cmp != 0) cmp else a.key.compareTo(b.key)
        },
      )
    val reservedByDir = mutableMapOf<String, MutableSet<String>>()
    fun reserved(directory: String): MutableSet<String> =
      reservedByDir.getOrPut(directory) { mutableSetOf() }
    existingNamesByDirectory.forEach { (directory, names) ->
      names.forEach { reserved(directory).add(it.lowercase(Locale.ROOT)) }
    }
    (videos + subtitles).forEach { reserved(it.directory).add(it.fileName.lowercase(Locale.ROOT)) }

    val conflicts = mutableListOf<Conflict>()

    fun folderSeasonOf(directory: String): Int? {
      val name = directory.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')
      val season = EpisodeFilenameParser.parseSeason(name)
      if (season != null) return season
      val parent = parentPath(directory).orEmpty()
      val parentName = parent.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')
      return EpisodeFilenameParser.parseSeason(parentName)
    }

    val parsedTags = mutableMapOf<String, EpisodeTag>()
    sortedVideos.forEach { video ->
      val fileTag = EpisodeFilenameParser.parse(video.fileName)
      val season = fileTag.season ?: folderSeasonOf(video.directory)
      parsedTags[video.key] = fileTag.copy(season = season)
    }

    // Specials are numbered separately from normal episodes.
    val maxSpecialByKind = mutableMapOf<SpecialKind, Int>()
    parsedTags.values.forEach { tag ->
      val kind = tag.special
      val episode = tag.episode
      if (kind != null && episode != null) {
        maxSpecialByKind[kind] = maxOf(maxSpecialByKind[kind] ?: 0, episode)
      }
    }
    val specialNumbers = mutableMapOf<String, Int>()
    val normalNumbers = mutableMapOf<String, Int>()
    var normalOrdinal = 0
    sortedVideos.forEach { video ->
      val tag = parsedTags.getValue(video.key)
      val kind = tag.special
      if (kind != null) {
        val existing = tag.episode
        if (existing != null) {
          specialNumbers[video.key] = existing
        } else {
          val next = (maxSpecialByKind[kind] ?: 0) + 1
          maxSpecialByKind[kind] = next
          specialNumbers[video.key] = next
        }
      } else {
        normalOrdinal++
        val raw =
          if (tag.episode != null && tag.episode > 0) {
            tag.episode + episodeOffset
          } else {
            normalOrdinal + episodeOffset
          }
        normalNumbers[video.key] = raw.coerceAtLeast(0)
      }
    }
    val numberWidth =
      maxOf(2, normalNumbers.values.maxOrNull()?.toString()?.length ?: 2)

    fun parsedFor(fileName: String, directory: String): EpisodeTag {
      val tag = EpisodeFilenameParser.parse(fileName)
      return if (tag.season == null) tag.copy(season = folderSeasonOf(directory)) else tag
    }

    // Pair each subtitle sidecar with the most specific matching video in the same folder.
    val subtitlesByVideoKey = mutableMapOf<String, MutableList<Pair<SourceFile, String>>>()
    subtitles
      .filter { it.fileName.isNotBlank() }
      .sortedWith(
        Comparator { a, b ->
          val cmp = naturalCompare(a.fileName, b.fileName)
          if (cmp != 0) cmp else a.key.compareTo(b.key)
        },
      )
      .forEach { subtitle ->
        val subtitleTag = parsedFor(subtitle.fileName, subtitle.directory)
        val siblingNames = siblingVideoNamesByDirectory[subtitle.directory].orEmpty()
        val externalStrict =
          siblingNames.filter { sibling ->
            sortedVideos.none { it.fileName.equals(sibling, ignoreCase = true) } &&
              SubtitleFilenameMatcher.matchesStrict(subtitle.fileName, sibling)
          }
        val strictMatches =
          sortedVideos.filter { video ->
            video.directory == subtitle.directory &&
              SubtitleFilenameMatcher.matchesStrict(subtitle.fileName, video.fileName)
          }
        // Do not pair by episode when the remaining suffix is not a valid language/flag suffix.
        if (strictMatches.isEmpty() && !SubtitleFilenameMatcher.hasValidEpisodeSuffix(subtitle.fileName)) {
          return@forEach
        }
        // Only use the episode fallback when no selected video matches the exact name.
        // It must also not claim a subtitle that an unselected video would match.
        val externalEpisode =
          if (
            strictMatches.isEmpty() &&
              (subtitleTag.episode != null || subtitleTag.special != null)
          ) {
            siblingNames.filter { sibling ->
              sortedVideos.none { it.fileName.equals(sibling, ignoreCase = true) } &&
                EpisodeFilenameParser.compatible(
                  parsedFor(sibling, subtitle.directory),
                  subtitleTag,
                )
            }
          } else {
            emptyList()
          }
        val externalVideos = (externalStrict + externalEpisode).distinct()
        if (externalVideos.isNotEmpty()) {
          conflicts.add(
            Conflict(
              key = subtitle.key,
              originalName = subtitle.fileName,
              directory = subtitle.directory,
              message =
                "Left ${subtitle.fileName} unchanged: it also matches " +
                  "${externalVideos.joinToString(", ")} outside this selection",
            ),
          )
          return@forEach
        }

        if (strictMatches.isNotEmpty()) {
          val video =
            strictMatches.maxWithOrNull(
              Comparator { a, b ->
                val lengthCmp =
                  baseNameOf(a.fileName).trim().length.compareTo(baseNameOf(b.fileName).trim().length)
                if (lengthCmp != 0) lengthCmp else naturalCompare(b.fileName, a.fileName)
              },
            ) ?: return@forEach
          val suffix =
            SubtitleFilenameMatcher.strictSuffix(subtitle.fileName, video.fileName) ?: ""
          subtitlesByVideoKey.getOrPut(video.key) { mutableListOf() }.add(subtitle to suffix)
          return@forEach
        }

        if (subtitleTag.episode == null && subtitleTag.special == null) return@forEach
        val episodeMatches =
          sortedVideos.filter { video ->
            video.directory == subtitle.directory &&
              EpisodeFilenameParser.compatible(
                parsedTags.getValue(video.key),
                subtitleTag,
              )
          }
        when {
          episodeMatches.size == 1 -> {
            val video = episodeMatches.single()
            val suffix = SubtitleFilenameMatcher.languageSuffix(subtitle.fileName)
            subtitlesByVideoKey.getOrPut(video.key) { mutableListOf() }.add(subtitle to suffix)
          }
          episodeMatches.size > 1 -> {
            conflicts.add(
              Conflict(
                key = subtitle.key,
                originalName = subtitle.fileName,
                directory = subtitle.directory,
                message =
                  "Left ${subtitle.fileName} unchanged: it matches more than one video " +
                    "(${episodeMatches.joinToString(", ") { it.fileName }})",
              ),
            )
          }
        }
      }

    val videoRows = mutableListOf<Row>()
    val subtitleRows = mutableListOf<Row>()

    sortedVideos.forEach { video ->
      val tag = parsedTags.getValue(video.key)
      val special = tag.special
      val number =
        if (special != null) specialNumbers.getValue(video.key)
        else normalNumbers.getValue(video.key)
      val season =
        when {
          manualSeason != null -> if (manualSeason <= 0) null else manualSeason
          else -> tag.season
        }
      val stem = buildStem(base, number, numberWidth, season, special, format)
      val videoExt = extension(video.fileName)

      // Distinct suffix+extension pairs keep every target in the group unique for any stem.
      val seenTargetSuffixes = mutableSetOf(extensionPart(videoExt).lowercase(Locale.ROOT))
      val matchedSubtitles = mutableListOf<Pair<SourceFile, String>>()
      subtitlesByVideoKey[video.key].orEmpty().forEach { (subtitle, suffix) ->
        val normalized =
          (suffix + extensionPart(extension(subtitle.fileName))).lowercase(Locale.ROOT)
        if (normalized.isEmpty() || !seenTargetSuffixes.add(normalized)) {
          conflicts.add(
            Conflict(
              key = subtitle.key,
              originalName = subtitle.fileName,
              directory = subtitle.directory,
              message =
                "Left ${subtitle.fileName} unchanged: another subtitle for ${video.fileName} " +
                  "would get the same new name",
            ),
          )
        } else {
          matchedSubtitles.add(subtitle to suffix)
        }
      }

      val originals = listOf(video.fileName) + matchedSubtitles.map { it.first.fileName }
      val dirReserved = reserved(video.directory)

      var stemToUse = stem
      var counter = 1
      var allocated = false
      while (counter <= MAX_STEM_ATTEMPTS) {
        stemToUse = if (counter == 1) stem else "$stem ($counter)"
        val candidates =
          listOf(stemToUse + extensionPart(videoExt)) +
            matchedSubtitles.map { (subtitle, suffix) ->
              stemToUse + suffix + extensionPart(extension(subtitle.fileName))
            }
        val lowerKeys = candidates.map { it.lowercase(Locale.ROOT) }
        val hasDuplicates = lowerKeys.size != lowerKeys.toSet().size
        val hasConflict =
          candidates.indices.any { i ->
            val candidate = candidates[i]
            val original = originals[i]
            !candidate.equals(original, ignoreCase = true) && lowerKeys[i] in dirReserved
          }
        if (!hasDuplicates && !hasConflict) {
          lowerKeys.forEach { dirReserved.add(it) }
          allocated = true
          break
        }
        counter++
      }
      if (!allocated) {
        val message =
          "No free name for ${video.fileName} after $MAX_STEM_ATTEMPTS attempts; change the base name"
        conflicts.add(
          Conflict(
            key = video.key,
            originalName = video.fileName,
            directory = video.directory,
            message = message,
          ),
        )
        videoRows.add(
          Row(
            key = video.key,
            kind = Kind.VIDEO,
            originalName = video.fileName,
            newName = video.fileName,
            number = number,
            directory = video.directory,
            conflict = message,
            season = season,
            episode = tag.episode ?: if (special == null) number else null,
            special = special,
          ),
        )
        return@forEach
      }

      val videoNewName = stemToUse + extensionPart(videoExt)
      videoRows.add(
        Row(
          key = video.key,
          kind = Kind.VIDEO,
          originalName = video.fileName,
          newName = videoNewName,
          number = number,
          directory = video.directory,
          season = season,
          episode = tag.episode ?: if (special == null) number else null,
          special = special,
        ),
      )
      matchedSubtitles.forEach { (subtitle, suffix) ->
        subtitleRows.add(
          Row(
            key = subtitle.key,
            kind = Kind.SUBTITLE,
            originalName = subtitle.fileName,
            newName = stemToUse + suffix + extensionPart(extension(subtitle.fileName)),
            number = number,
            directory = subtitle.directory,
            pairedVideoKey = video.key,
            season = season,
            episode = tag.episode ?: if (special == null) number else null,
            special = special,
          ),
        )
      }
    }

    subtitleRows.sortWith(
      Comparator { a, b ->
        val numberCmp = a.number.compareTo(b.number)
        if (numberCmp != 0) {
          numberCmp
        } else {
          val pairCmp = (a.pairedVideoKey ?: "").compareTo(b.pairedVideoKey ?: "")
          if (pairCmp != 0) {
            pairCmp
          } else {
            naturalCompare(a.originalName, b.originalName)
          }
        }
      },
    )

    return Plan(videoRows, subtitleRows, conflicts)
  }

  private fun buildStem(
    base: String,
    number: Int,
    width: Int,
    season: Int?,
    special: SpecialKind?,
    format: NameFormat,
  ): String {
    val episodeToken =
      if (special != null) "${special.label} ${pad(number, maxOf(2, number.toString().length))}"
      else pad(number, width)
    return when (format) {
      NameFormat.EP_SEASON_BASE -> {
        val seasonPrefix = if (season != null) "S$season-" else ""
        "$episodeToken - $seasonPrefix$base"
      }
      NameFormat.BASE_SXE -> {
        if (special != null) {
          val seasonPrefix = if (season != null) "S${pad(season, 2)} " else ""
          "$base - $seasonPrefix$episodeToken"
        } else {
          val marker =
            if (season != null) "S${pad(season, 2)}E${pad(number, width)}"
            else "E${pad(number, width)}"
          "$base - $marker"
        }
      }
      NameFormat.NUMBER_BASE -> "$episodeToken - $base"
    }
  }

  private fun cleanTitleForBase(fileName: String): String {
    var text = fileName.substringBeforeLast('.', fileName)
    text = text.replace(Regex("""\[[^\]]*]|\([^)]*\)|[{][^}]*[}]"""), " ")
    text = text.replace(Regex("""(?i)(?<![A-Za-z0-9])S\d{1,2}[\s._-]*E\d{1,3}(?!\d)"""), " ")
    text = text.replace(Regex("""(?i)(?<![A-Za-z0-9])Season[\s._-]*\d{1,2}(?!\d)"""), " ")
    text = text.replace(Regex("""(?i)(?<![A-Za-z0-9])\d{1,2}(?:st|nd|rd|th)[\s._-]*Season(?!\w)"""), " ")
    text = text.replace(Regex("""(?i)(?<![A-Za-z0-9])\d{1,2}x\d{1,3}(?!\d)"""), " ")
    text = text.replace(Regex("""(?i)(?<![A-Za-z0-9])S\d{1,2}(?!\d)"""), " ")
    text = text.replace(Regex("""(?i)(?<![A-Za-z0-9])(?:Episode|Ep|E)[\s._-]*\d{1,3}(?!\d)"""), " ")
    text = text.replace(Regex("""(?i)(?<![A-Za-z0-9])(?:NCOP|NCED|OVA|OAD|SPECIAL|SP)(?![A-Za-z]).*$"""), " ")
    text = text.replace(Regex("""(?i)\s+[-–—]\s*\d{1,4}.*$"""), " ")
    text = text.replace(Regex("""(?i)(?:ال)?موسم\s*(?:ال)?[0-9٠-٩]+"""), " ")
    text =
      text.replace(
        Regex(
          """(?i)(?<![A-Za-z0-9])(?:2160p|1080p|1080i|720p|576p|480p|4k|uhd|hdr10\+?|hdr|dolby\s*vision|dovi|x264|x265|h\.?264|h\.?265|hevc|avc|10\s*bit|8\s*bit|web[-.\s]?dl|webrip|bluray|blu[-.\s]?ray|bdrip|brrip|dvdrip|hdtv|remux|aac\d?(?:\.\d)?|eac3|ac3|ddp?\d?(?:\.\d)?|dts(?:[-.\s]?hd)?|flac|opus|atmos|truehd|v\d+)(?!\w)""",
        ),
        " ",
      )
    text = text.replace(Regex("""[._]+"""), " ")
    text = text.replace(Regex("""\s+"""), " ").trim(' ', '-', '–', '—', '.', ',')
    return text
  }

  private fun commonWordPrefix(titles: List<String>): String {
    if (titles.isEmpty()) return ""
    val first = titles.first().split(Regex("""\s+""")).filter { it.isNotBlank() }
    if (first.isEmpty()) return ""
    var count = first.size
    titles.drop(1).forEach { title ->
      val words = title.split(Regex("""\s+""")).filter { it.isNotBlank() }
      var shared = 0
      while (shared < count && shared < words.size &&
        first[shared].equals(words[shared], ignoreCase = true)
      ) {
        shared++
      }
      count = shared
    }
    return first.take(count).joinToString(" ")
  }

  private fun sanitizeBase(text: String): String =
    text
      .replace(Regex("""[./\\:*?"<>|]"""), " ")
      .replace(Regex("""\s+"""), " ")
      .trim(' ', '-', '–', '—', '.', ',')

  private fun parentPath(directory: String): String? {
    val trimmed = directory.trimEnd('/', '\\')
    val separator = trimmed.indexOfLast { it == '/' || it == '\\' }
    if (separator <= 0) return null
    return trimmed.substring(0, separator)
  }

  private fun baseNameOf(fileName: String): String = fileName.substringBeforeLast('.', fileName)

  private fun extension(fileName: String): String =
    if ('.' in fileName) fileName.substringAfterLast('.') else ""

  private fun extensionPart(ext: String): String = if (ext.isEmpty()) "" else ".$ext"

  private fun pad(number: Int, width: Int): String = number.toString().padStart(width, '0')

  internal fun naturalCompare(a: String, b: String): Int {
    val left = a.lowercase(Locale.ROOT)
    val right = b.lowercase(Locale.ROOT)
    var i = 0
    var j = 0
    while (i < left.length && j < right.length) {
      val li = left[i]
      val rj = right[j]
      if (li.isDigit() && rj.isDigit()) {
        var ei = i
        while (ei < left.length && left[ei].isDigit()) ei++
        var ej = j
        while (ej < right.length && right[ej].isDigit()) ej++
        val numA = left.substring(i, ei).trimStart('0')
        val numB = right.substring(j, ej).trimStart('0')
        if (numA.length != numB.length) return numA.length.compareTo(numB.length)
        val cmp = numA.compareTo(numB)
        if (cmp != 0) return cmp
        val lengthCmp = (ei - i).compareTo(ej - j)
        if (lengthCmp != 0) return lengthCmp
        i = ei
        j = ej
      } else {
        if (li != rj) return li.compareTo(rj)
        i++
        j++
      }
    }
    return (left.length - i).compareTo(right.length - j)
  }
}
