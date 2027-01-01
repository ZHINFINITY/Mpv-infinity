/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.utils.storage

internal fun shouldVisitIndexedHiddenDirectory(
  hasVerificationProgress: Boolean,
  attempted: Boolean,
  forceVerification: Boolean,
  verificationIncomplete: Boolean,
  stale: Boolean,
): Boolean =
  when {
    hasVerificationProgress -> !attempted || (forceVerification && verificationIncomplete)
    forceVerification -> true
    else -> stale
  }

enum class HiddenVerificationPhase {
  CONTENT,
  DISCOVERY,
}

/**
 * Tracks failed hidden-folder verification paths for the current refresh.
 *
 * Each failure records the phase that observed it and the root whose indexed rows own it, so a
 * successful discovery pass cannot clear an unverified content count, and evicting one root index
 * cannot clear failures of independently indexed nested roots. Callers serialize access.
 */
internal class HiddenVerificationFailureTracker {
  private val contentFailures = hashMapOf<String, String>()
  private val discoveryFailures = hashMapOf<String, String>()

  fun markIncomplete(pathKey: String, rootKey: String, phase: HiddenVerificationPhase) {
    failuresByPhase(phase)[pathKey] = rootKey
  }

  fun markComplete(pathKey: String, phase: HiddenVerificationPhase) {
    failuresByPhase(phase).remove(pathKey)
  }

  fun clearSubtree(pathKey: String, phase: HiddenVerificationPhase) {
    failuresByPhase(phase).keys.removeAll { failedPath ->
      failedPath == pathKey || failedPath.startsWith("$pathKey/")
    }
  }

  fun evictRoot(rootKey: String, phase: HiddenVerificationPhase) {
    failuresByPhase(phase).entries.removeAll { (_, ownerRootKey) -> ownerRootKey == rootKey }
  }

  fun isIncomplete(pathKey: String, phase: HiddenVerificationPhase): Boolean =
    failuresByPhase(phase).keys.any { failedPath ->
      failedPath == pathKey || failedPath.startsWith("$pathKey/")
    }

  fun isEmpty(): Boolean = contentFailures.isEmpty() && discoveryFailures.isEmpty()

  fun clear() {
    contentFailures.clear()
    discoveryFailures.clear()
  }

  private fun failuresByPhase(phase: HiddenVerificationPhase): MutableMap<String, String> =
    when (phase) {
      HiddenVerificationPhase.CONTENT -> contentFailures
      HiddenVerificationPhase.DISCOVERY -> discoveryFailures
    }
}
