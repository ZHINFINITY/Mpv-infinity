/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NativeMergedTrackCodecTest {
  @Test
  fun mergedPrimarySourceKeepsExternalSubtitleIdentity() {
    val parsed = NativeMergedTrackCodec.parseFormatId("0:external:/storage/sub.srt")
    assertEquals(0, parsed.sourceIndex)
    assertEquals("external:/storage/sub.srt", parsed.unmergedId)
    assertNull(NativeMergedTrackCodec.externalAudioIndex("0:external:/storage/sub.srt", 2))
  }

  @Test
  fun mergedSecondarySourceMarksExternalAudioAndRestoresStreamIndex() {
    val parsed = NativeMergedTrackCodec.parseFormatId("1:2")
    assertEquals(1, parsed.sourceIndex)
    assertEquals("2", parsed.unmergedId)
    assertEquals(0, NativeMergedTrackCodec.externalAudioIndex("1:2", 1))
    assertNull(NativeMergedTrackCodec.externalAudioIndex("1:2", 0))
  }

  @Test
  fun unmergedIdsStayUnchangedAndNonNumericPrefixIsNotASourceIndex() {
    val plain = NativeMergedTrackCodec.parseFormatId("2")
    assertNull(plain.sourceIndex)
    assertEquals("2", plain.unmergedId)
    assertNull(NativeMergedTrackCodec.externalAudioIndex("2", 2))

    val subtitle = NativeMergedTrackCodec.parseFormatId("external:/storage/sub.srt")
    assertNull(subtitle.sourceIndex)
    assertEquals("external:/storage/sub.srt", subtitle.unmergedId)
  }

  @Test
  fun secondExternalAudioSourceMapsToSecondListEntry() {
    assertEquals(1, NativeMergedTrackCodec.externalAudioIndex("2:0", 2))
    assertNull(NativeMergedTrackCodec.externalAudioIndex("3:0", 2))
  }

  @Test
  fun nestedMergePrefixesKeepOutermostSourceIndexAndEmbeddedTrackId() {
    val parsed = NativeMergedTrackCodec.parseFormatId("0:0:2")
    assertEquals(0, parsed.sourceIndex)
    assertEquals("2", parsed.unmergedId)
  }
}
