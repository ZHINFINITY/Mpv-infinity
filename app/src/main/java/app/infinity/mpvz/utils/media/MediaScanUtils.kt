/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.utils.media

import android.content.Context
import android.media.MediaScannerConnection
import android.util.Log
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * MediaScannerConnection helpers shared by refresh flows. A refresh must wait for MediaStore to
 * index changed files before it queries folders again, otherwise it publishes the pre-scan
 * snapshot and the stale counts stay visible until another event happens.
 */
object MediaScanUtils {
  private const val TAG = "MediaScanUtils"
  const val DEFAULT_TIMEOUT_MS = 5000L
  private const val SCAN_WAITING = 0
  private const val SCAN_RESUMED = 1
  private const val SCAN_ABANDONED = 2
  private const val SCAN_NOTIFIED = 3

  private fun abandonScan(state: AtomicInteger) {
    if (state.compareAndSet(SCAN_WAITING, SCAN_ABANDONED)) return
    if (state.compareAndSet(SCAN_RESUMED, SCAN_NOTIFIED)) {
      MediaLibraryEvents.notifyChanged()
    }
  }

  /**
   * Requests a MediaStore scan for [paths] and suspends until the scanner reports every path or
   * [timeoutMs] elapses. Returns true when all paths completed, false on timeout or error. When
   * the scan finishes after the caller stopped waiting, observers are notified so the list still
   * reloads once MediaStore catches up.
   */
  @OptIn(InternalCoroutinesApi::class)
  suspend fun scanPathsAndAwait(
    context: Context,
    paths: Collection<String>,
    timeoutMs: Long = DEFAULT_TIMEOUT_MS,
  ): Boolean {
    val distinctPaths = paths.filter { it.isNotBlank() }.distinct()
    if (distinctPaths.isEmpty()) return true
    val appContext = context.applicationContext
    val scanState = AtomicInteger(SCAN_WAITING)
    return try {
      withContext(Dispatchers.IO) {
        try {
          val completed =
            withTimeoutOrNull(timeoutMs) {
              suspendCancellableCoroutine<Unit> { continuation ->
                val remaining = AtomicInteger(distinctPaths.size)
                MediaScannerConnection.scanFile(
                  appContext,
                  distinctPaths.toTypedArray(),
                  null,
                ) { path, uri ->
                  Log.d(TAG, "Media scan completed for: $path -> $uri")
                  if (remaining.decrementAndGet() == 0) {
                    if (scanState.compareAndSet(SCAN_WAITING, SCAN_RESUMED)) {
                      val token = continuation.tryResume(Unit)
                      if (token != null) {
                        continuation.completeResume(token)
                      } else if (scanState.compareAndSet(SCAN_RESUMED, SCAN_NOTIFIED)) {
                        MediaLibraryEvents.notifyChanged()
                      }
                    } else if (scanState.compareAndSet(SCAN_ABANDONED, SCAN_NOTIFIED)) {
                      MediaLibraryEvents.notifyChanged()
                    }
                  }
                }
              }
              true
            }
          if (completed == true) {
            true
          } else {
            abandonScan(scanState)
            Log.w(TAG, "Media scan timed out after ${timeoutMs}ms for ${distinctPaths.size} path(s)")
            false
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          abandonScan(scanState)
          Log.e(TAG, "Failed to run media scan", e)
          false
        }
      }
    } catch (e: CancellationException) {
      abandonScan(scanState)
      throw e
    }
  }

  /**
   * Requests a background scan and notifies library observers once every path has completed.
   * Callers keep their immediate event for deletions; this second event publishes additions that
   * MediaStore could resolve only after the scanner finished.
   */
  fun scanPathsAndNotifyOnCompletion(
    context: Context,
    paths: Collection<String>,
  ) {
    val distinctPaths = paths.filter { it.isNotBlank() }.distinct()
    if (distinctPaths.isEmpty()) return
    val appContext = context.applicationContext
    try {
      val remaining = AtomicInteger(distinctPaths.size)
      MediaScannerConnection.scanFile(
        appContext,
        distinctPaths.toTypedArray(),
        null,
      ) { path, uri ->
        Log.d(TAG, "Media scan completed for: $path -> $uri")
        if (remaining.decrementAndGet() == 0) {
          MediaLibraryEvents.notifyChanged()
        }
      }
    } catch (e: Exception) {
      Log.e(TAG, "Failed to run media scan", e)
    }
  }
}
