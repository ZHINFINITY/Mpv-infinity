/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player


internal fun getTrackSelectionId(property: String): Int =
  runCatching { PlaybackSession.getPropertyString(property)?.toIntOrNull() ?: 0 }
    .getOrDefault(0)

/**
 * Secondary subtitle track id, cached for the hot paths.
 *
 * `sub-text` fires on every cue and the observer asks whether a second lane is showing, even when
 * only the primary lane is. Answering from mpv takes the core lock, so a cue landing while mpv
 * re-initialised a subtitle track blocked the caller for the length of that re-init. Every selection
 * goes through [setTrackSelectionId], so the cache is exact; the first call after a core reset fills
 * it once from mpv.
 */
@Volatile
private var secondarySubtitleId: Int? = null

internal fun isSecondaryLaneActive(): Boolean {
  val cached = secondarySubtitleId
  if (cached != null) return cached > 0
  val read = getTrackSelectionId("secondary-sid")
  secondarySubtitleId = read
  return read > 0
}

/** Forgets the cached id, so the next core asks mpv once instead of trusting the previous file. */
internal fun resetSecondaryLaneCache() {
  secondarySubtitleId = null
}

internal fun setTrackSelectionId(
  property: String,
  id: Int?,
) {
  val value = id?.takeIf { it > 0 }?.toString() ?: "no"
  if (property == "secondary-sid") {
    secondarySubtitleId = id?.takeIf { it > 0 } ?: 0
    // The lane was not rendering before, so it was never told the current mode.
    resetSecondaryLaneAssOverride()
  }
  PlaybackSession.setPropertyString(property, value)
}

internal data class MpvSubtitleSelectionIds(
  val primaryId: Int,
  val secondaryId: Int,
)

internal fun toggleMpvSubtitleSelection(
  currentPrimaryId: Int,
  currentSecondaryId: Int,
  tappedId: Int,
): MpvSubtitleSelectionIds {
  val primary = currentPrimaryId.coerceAtLeast(0)
  val secondary = currentSecondaryId.coerceAtLeast(0)
  if (tappedId <= 0) return MpvSubtitleSelectionIds(primary, secondary)
  return when {
    tappedId == primary && secondary > 0 -> MpvSubtitleSelectionIds(secondary, 0)
    tappedId == primary -> MpvSubtitleSelectionIds(0, 0)
    tappedId == secondary -> MpvSubtitleSelectionIds(primary, 0)
    primary <= 0 -> MpvSubtitleSelectionIds(tappedId, secondary)
    secondary <= 0 -> MpvSubtitleSelectionIds(primary, tappedId)
    else -> MpvSubtitleSelectionIds(tappedId, secondary)
  }
}
