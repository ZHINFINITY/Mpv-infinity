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
 * Each failure records the phase that observed it, so a successful discovery pass cannot clear an
 * unverified content count. Callers serialize access.
 */
internal class HiddenVerificationFailureTracker {
  private val contentFailures = hashSetOf<String>()
  private val discoveryFailures = hashSetOf<String>()

  fun markIncomplete(pathKey: String, phase: HiddenVerificationPhase) {
    failuresByPhase(phase).add(pathKey)
  }

  fun markComplete(pathKey: String, phase: HiddenVerificationPhase) {
    failuresByPhase(phase).remove(pathKey)
  }

  fun clearSubtree(pathKey: String, phase: HiddenVerificationPhase) {
    failuresByPhase(phase).removeAll { failedPath ->
      failedPath == pathKey || failedPath.startsWith("$pathKey/")
    }
  }

  fun isIncomplete(pathKey: String, phase: HiddenVerificationPhase): Boolean =
    failuresByPhase(phase).any { failedPath ->
      failedPath == pathKey || failedPath.startsWith("$pathKey/")
    }

  fun isEmpty(): Boolean = contentFailures.isEmpty() && discoveryFailures.isEmpty()

  fun clear() {
    contentFailures.clear()
    discoveryFailures.clear()
  }

  private fun failuresByPhase(phase: HiddenVerificationPhase): MutableSet<String> =
    when (phase) {
      HiddenVerificationPhase.CONTENT -> contentFailures
      HiddenVerificationPhase.DISCOVERY -> discoveryFailures
    }
}
