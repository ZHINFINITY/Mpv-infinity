/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.utils.storage

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HiddenVerificationFailureTrackerTest {
  @Test
  fun discoveryCompletionPreservesFailedContentVerificationUntilContentCompletes() {
    val tracker = HiddenVerificationFailureTracker()
    val root = "/storage/emulated/0/Shows/.hidden"
    tracker.markIncomplete(root, HiddenVerificationPhase.CONTENT)
    tracker.markIncomplete(root, HiddenVerificationPhase.DISCOVERY)

    tracker.markComplete(root, HiddenVerificationPhase.DISCOVERY)

    assertFalse(tracker.isEmpty())
    assertTrue(tracker.isIncomplete(root, HiddenVerificationPhase.CONTENT))
    assertFalse(tracker.isIncomplete(root, HiddenVerificationPhase.DISCOVERY))
    assertTrue(
      tracker.isIncomplete("/storage/emulated/0/Shows", HiddenVerificationPhase.CONTENT),
    )

    tracker.markComplete(root, HiddenVerificationPhase.CONTENT)
    assertTrue(tracker.isEmpty())
  }

  @Test
  fun contentRecoveryRevisitsAttemptedFailuresAndVisitsFreshEntries() {
    assertTrue(
      shouldVisitIndexedHiddenDirectory(
        hasVerificationProgress = true,
        attempted = true,
        forceVerification = true,
        verificationIncomplete = true,
        stale = false,
      ),
    )
    assertFalse(
      shouldVisitIndexedHiddenDirectory(
        hasVerificationProgress = true,
        attempted = true,
        forceVerification = false,
        verificationIncomplete = true,
        stale = true,
      ),
    )
    assertTrue(
      shouldVisitIndexedHiddenDirectory(
        hasVerificationProgress = true,
        attempted = false,
        forceVerification = false,
        verificationIncomplete = false,
        stale = false,
      ),
    )
    assertTrue(
      shouldVisitIndexedHiddenDirectory(
        hasVerificationProgress = false,
        attempted = false,
        forceVerification = false,
        verificationIncomplete = false,
        stale = true,
      ),
    )
  }

  @Test
  fun recoveredDiscoveryWithPriorContentFailureStillRequiresContentVerification() {
    val tracker = HiddenVerificationFailureTracker()
    val root = "/storage/emulated/0/Shows/.hidden"
    tracker.markIncomplete(root, HiddenVerificationPhase.CONTENT)
    tracker.markIncomplete(root, HiddenVerificationPhase.DISCOVERY)

    tracker.markComplete(root, HiddenVerificationPhase.DISCOVERY)

    assertFalse(tracker.isEmpty())
    assertTrue(tracker.isIncomplete(root, HiddenVerificationPhase.CONTENT))
    assertTrue(
      shouldVisitIndexedHiddenDirectory(
        hasVerificationProgress = true,
        attempted = true,
        forceVerification = true,
        verificationIncomplete = tracker.isIncomplete(root, HiddenVerificationPhase.CONTENT),
        stale = false,
      ),
    )

    tracker.markComplete(root, HiddenVerificationPhase.CONTENT)
    assertTrue(tracker.isEmpty())
    assertFalse(tracker.isIncomplete(root, HiddenVerificationPhase.CONTENT))
  }

  @Test
  fun recoveredDiscoveryWithoutPriorContentFailureNeedsNoForcedContentRevisit() {
    val tracker = HiddenVerificationFailureTracker()
    val root = "/storage/emulated/0/Shows/.hidden"
    tracker.markIncomplete(root, HiddenVerificationPhase.DISCOVERY)

    tracker.markComplete(root, HiddenVerificationPhase.DISCOVERY)

    assertTrue(tracker.isEmpty())
    assertFalse(tracker.isIncomplete(root, HiddenVerificationPhase.CONTENT))
    assertFalse(
      shouldVisitIndexedHiddenDirectory(
        hasVerificationProgress = true,
        attempted = true,
        forceVerification = true,
        verificationIncomplete = tracker.isIncomplete(root, HiddenVerificationPhase.CONTENT),
        stale = false,
      ),
    )
  }

  @Test
  fun discoveryDeletionDoesNotClearContentFailuresForRowsStillIndexed() {
    val tracker = HiddenVerificationFailureTracker()
    val path = "/storage/emulated/0/Shows/.hidden/Episode"
    tracker.markIncomplete(path, HiddenVerificationPhase.CONTENT)
    tracker.markIncomplete(path, HiddenVerificationPhase.DISCOVERY)

    tracker.clearSubtree(path, HiddenVerificationPhase.DISCOVERY)

    assertTrue(tracker.isIncomplete(path, HiddenVerificationPhase.CONTENT))
    assertFalse(tracker.isIncomplete(path, HiddenVerificationPhase.DISCOVERY))
  }
}
