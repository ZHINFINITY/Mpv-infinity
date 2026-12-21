package app.infinity.mpvz.utils.history

internal suspend fun clearWatchHistory(
  backfillWatchStatistics: suspend () -> Unit,
  clearMediaHistory: suspend () -> Unit,
) {
  // Playback resume stores are deliberately not part of this operation.
  // If the snapshot cannot be persisted, retain source rows rather than losing statistics.
  backfillWatchStatistics()
  clearMediaHistory()
}
