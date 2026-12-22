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
  ) {
    val needsRename: Boolean
      get() = originalName != newName
  }

  data class Plan(
    val videos: List<Row>,
    val subtitles: List<Row>,
  ) {
    val allRows: List<Row>
      get() = videos + subtitles
  }

  fun validateBaseName(baseName: String): String? {
    val trimmed = baseName.trim()
    if (trimmed.isEmpty()) return "Enter a base name"
    if (trimmed == "." || trimmed == "..") return "Invalid base name"
    if (trimmed.endsWith(".")) return "Base name cannot end with a dot"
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

    val videoRows =
      sortedVideos.mapIndexed { index, video ->
        val number = index + 1
        val ext = extension(video.fileName)
        val tentative = "${pad(number, width)} - $base" + extensionPart(ext)
        val target = allocateUnique(tentative, ext, video.fileName, reserved(video.directory))
        Row(
          key = video.key,
          kind = Kind.VIDEO,
          originalName = video.fileName,
          newName = target,
          number = number,
          directory = video.directory,
        )
      }

    val rowsByKey = videoRows.associateBy { it.key }
    val assigned = mutableListOf<Pair<SourceFile, SourceFile>>()
    subtitles
      .filter { it.fileName.isNotBlank() }
      .sortedWith(
        Comparator { a, b ->
          val cmp = naturalCompare(a.fileName, b.fileName)
          if (cmp != 0) cmp else a.key.compareTo(b.key)
        },
      )
      .forEach { subtitle ->
        val matches =
          sortedVideos.filter { video ->
            video.directory == subtitle.directory &&
              SubtitleFilenameMatcher.matches(subtitle.fileName, video.fileName)
          }
        val video =
          matches.maxWithOrNull(
            Comparator { a, b ->
              val lengthCmp =
                baseNameOf(a.fileName).length.compareTo(baseNameOf(b.fileName).length)
              if (lengthCmp != 0) lengthCmp else naturalCompare(b.fileName, a.fileName)
            },
          ) ?: return@forEach
        assigned.add(subtitle to video)
      }

    val subtitleRows =
      assigned
        .map { (subtitle, video) ->
          val videoRow = rowsByKey.getValue(video.key)
          val videoBase = baseNameOf(video.fileName)
          val subtitleBase = baseNameOf(subtitle.fileName)
          val suffix =
            if (subtitleBase.startsWith(videoBase, ignoreCase = true)) {
              subtitleBase.substring(videoBase.length)
            } else {
              ""
            }
          val subExt = extension(subtitle.fileName)
          val newVideoBase = baseNameOf(videoRow.newName)
          val tentative = newVideoBase + suffix + extensionPart(subExt)
          val target = allocateUnique(tentative, subExt, subtitle.fileName, reserved(subtitle.directory))
          Row(
            key = subtitle.key,
            kind = Kind.SUBTITLE,
            originalName = subtitle.fileName,
            newName = target,
            number = videoRow.number,
            directory = subtitle.directory,
            pairedVideoKey = video.key,
          )
        }.sortedWith(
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

    return Plan(videoRows, subtitleRows)
  }

  private fun allocateUnique(
    tentative: String,
    ext: String,
    originalName: String,
    reserved: MutableSet<String>,
  ): String {
    val tentativeKey = tentative.lowercase(Locale.ROOT)
    val originalKey = originalName.lowercase(Locale.ROOT)
    if (tentative == originalName || tentativeKey == originalKey) {
      reserved.add(tentativeKey)
      return tentative
    }
    if (tentativeKey !in reserved) {
      reserved.add(tentativeKey)
      return tentative
    }
    val stem = tentative.removeSuffix(extensionPart(ext))
    var counter = 2
    while (true) {
      val candidate = "$stem ($counter)" + extensionPart(ext)
      val candidateKey = candidate.lowercase(Locale.ROOT)
      if (candidateKey !in reserved) {
        reserved.add(candidateKey)
        return candidate
      }
      counter++
    }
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
