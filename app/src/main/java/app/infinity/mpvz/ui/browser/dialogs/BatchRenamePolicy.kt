/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.dialogs

import app.infinity.mpvz.utils.media.SubtitleFilenameMatcher
import java.util.Locale

/**
 * Pure planning logic for folder-wide batch rename:
 * numbers videos in natural order (`01 - Base.mkv`), pairs sidecar subtitles with their videos and
 * gives them the same number and base name while keeping their language suffix, and resolves
 * target-name collisions against existing files.
 */
object BatchRenamePolicy {
  const val PLACEHOLDER_BASE = "[New Base Name]"
  private const val MAX_STEM_ATTEMPTS = 10_000

  enum class Kind { VIDEO, SUBTITLE }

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

  fun buildPlan(
    videos: List<SourceFile>,
    subtitles: List<SourceFile>,
    baseName: String,
    existingNamesByDirectory: Map<String, Set<String>> = emptyMap(),
    siblingVideoNamesByDirectory: Map<String, Set<String>> = emptyMap(),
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
    val width = maxOf(2, sortedVideos.size.toString().length)

    val reservedByDir = mutableMapOf<String, MutableSet<String>>()
    fun reserved(directory: String): MutableSet<String> =
      reservedByDir.getOrPut(directory) { mutableSetOf() }
    existingNamesByDirectory.forEach { (directory, names) ->
      names.forEach { reserved(directory).add(it.lowercase(Locale.ROOT)) }
    }
    (videos + subtitles).forEach { reserved(it.directory).add(it.fileName.lowercase(Locale.ROOT)) }

    val conflicts = mutableListOf<Conflict>()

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
        val externalVideos =
          siblingVideoNamesByDirectory[subtitle.directory].orEmpty()
            .filter { sibling ->
              sortedVideos.none { it.fileName.equals(sibling, ignoreCase = true) } &&
                SubtitleFilenameMatcher.matches(subtitle.fileName, sibling)
            }
            .sortedWith { a, b -> naturalCompare(a, b) }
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
        val matches =
          sortedVideos.filter { video ->
            video.directory == subtitle.directory &&
              SubtitleFilenameMatcher.matches(subtitle.fileName, video.fileName)
          }
        val video =
          matches.maxWithOrNull(
            Comparator { a, b ->
              val lengthCmp =
                baseNameOf(a.fileName).trim().length.compareTo(baseNameOf(b.fileName).trim().length)
              if (lengthCmp != 0) lengthCmp else naturalCompare(b.fileName, a.fileName)
            },
          ) ?: return@forEach
        val videoBase = baseNameOf(video.fileName).trim()
        val subtitleBase = baseNameOf(subtitle.fileName).trim()
        val suffix =
          if (subtitleBase.startsWith(videoBase, ignoreCase = true)) {
            subtitleBase.substring(videoBase.length)
          } else {
            ""
          }
        subtitlesByVideoKey.getOrPut(video.key) { mutableListOf() }.add(subtitle to suffix)
      }

    val videoRows = mutableListOf<Row>()
    val subtitleRows = mutableListOf<Row>()

    sortedVideos.forEachIndexed { index, video ->
      val number = index + 1
      val numberedStem = "${pad(number, width)} - $base"
      val videoExt = extension(video.fileName)
      // Distinct suffix+extension pairs keep every target in the group unique for any stem.
      // Ambiguous sidecars whose normalized target duplicates another (or the video itself) are
      // excluded instead of retrying the shared stem endlessly.
      val seenTargetSuffixes = mutableSetOf(extensionPart(videoExt).lowercase(Locale.ROOT))
      val matchedSubtitles =
        subtitlesByVideoKey[video.key].orEmpty().filter { (subtitle, suffix) ->
          val normalized =
            (suffix + extensionPart(extension(subtitle.fileName))).lowercase(Locale.ROOT)
          normalized.isNotEmpty() && seenTargetSuffixes.add(normalized)
        }
      val originals = listOf(video.fileName) + matchedSubtitles.map { it.first.fileName }
      val dirReserved = reserved(video.directory)

      var stem = numberedStem
      var counter = 1
      var allocated = false
      while (counter <= MAX_STEM_ATTEMPTS) {
        stem = if (counter == 1) numberedStem else "$numberedStem ($counter)"
        val candidates =
          listOf(stem + extensionPart(videoExt)) +
            matchedSubtitles.map { (subtitle, suffix) ->
              stem + suffix + extensionPart(extension(subtitle.fileName))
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
          ),
        )
        return@forEachIndexed
      }

      val videoNewName = stem + extensionPart(videoExt)
      videoRows.add(
        Row(
          key = video.key,
          kind = Kind.VIDEO,
          originalName = video.fileName,
          newName = videoNewName,
          number = number,
          directory = video.directory,
        ),
      )
      matchedSubtitles.forEach { (subtitle, suffix) ->
        subtitleRows.add(
          Row(
            key = subtitle.key,
            kind = Kind.SUBTITLE,
            originalName = subtitle.fileName,
            newName = stem + suffix + extensionPart(extension(subtitle.fileName)),
            number = number,
            directory = subtitle.directory,
            pairedVideoKey = video.key,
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
