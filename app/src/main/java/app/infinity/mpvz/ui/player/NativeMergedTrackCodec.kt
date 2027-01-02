/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

data class NativeMergedFormatIdentity(
  val sourceIndex: Int?,
  val unmergedId: String?,
)

/**
 * Media3 MergingMediaSource prefixes TrackGroup and Format ids with `<sourceIndex>:`. Parse that
 * prefix so embedded tracks keep their original stream id and external audio sources stay
 * distinguishable from tracks in the primary media item.
 */
object NativeMergedTrackCodec {
  private val mergedPrefix = Regex("^(\\d+):(.*)$", RegexOption.DOT_MATCHES_ALL)

  fun parseFormatId(formatId: String?): NativeMergedFormatIdentity {
    if (formatId.isNullOrEmpty()) return NativeMergedFormatIdentity(null, formatId)
    val match = mergedPrefix.matchEntire(formatId)
      ?: return NativeMergedFormatIdentity(null, formatId)
    val sourceIndex = match.groupValues[1].toIntOrNull()
    var unmergedId = match.groupValues[2]
    // Media3 can nest MergingMediaSource prefixes; strip every numeric merge prefix while
    // keeping only the outermost source index.
    while (true) {
      val nested = mergedPrefix.matchEntire(unmergedId) ?: break
      unmergedId = nested.groupValues[2]
    }
    return NativeMergedFormatIdentity(
      sourceIndex = sourceIndex,
      unmergedId = unmergedId,
    )
  }

  /** Zero-based index into the engine's external audio list, or null for primary-source tracks. */
  fun externalAudioIndex(formatId: String?, externalAudioCount: Int): Int? {
    val sourceIndex = parseFormatId(formatId).sourceIndex ?: return null
    return (sourceIndex - 1).takeIf { it in 0 until externalAudioCount }
  }
}
