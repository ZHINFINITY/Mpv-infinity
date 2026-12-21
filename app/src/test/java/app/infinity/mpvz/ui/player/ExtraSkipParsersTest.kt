/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtraSkipParsersTest {
  @Test
  fun sponsorBlockParsesIntroOutroAndSponsorSegments() {
    val json =
      """
      [
        {"segment":[12.5,42.0],"category":"intro","UUID":"a"},
        {"segment":[600,640],"category":"sponsor","UUID":"b"},
        {"segment":[1300,1360],"category":"outro","UUID":"c"},
        {"segment":[100,120],"category":"exclusive_access","UUID":"d"}
      ]
      """.trimIndent()
    val segments = ExtraSkipParsers.parseSponsorBlock(json)
    assertEquals(3, segments.size)
    assertEquals(SkipSegmentType.INTRO, segments[0].type)
    assertEquals(12.5, segments[0].startSeconds, 1e-6)
    assertEquals(SkipSegmentType.SPONSOR, segments[1].type)
    assertEquals(SkipSegmentType.OUTRO, segments[2].type)
    assertTrue(segments.all { it.source == ExtraSkipParsers.SOURCE_SPONSORBLOCK })
  }

  @Test
  fun sponsorBlockRejectsMalformedJson() {
    assertEquals(emptyList<SkipSegment>(), ExtraSkipParsers.parseSponsorBlock("not json"))
    assertEquals(emptyList<SkipSegment>(), ExtraSkipParsers.parseSponsorBlock("""{"error":"NotFound"}"""))
  }

  @Test
  fun introSkipperParsesNestedAndFlatShapes() {
    val nested = """
      {"Introduction":{"Start":15.0,"End":75.0},"Credits":{"Start":1350.0,"End":1420.0}}
    """.trimIndent()
    val nestedSegments = ExtraSkipParsers.parseIntroSkipper(nested)
    assertEquals(2, nestedSegments.size)
    assertEquals(SkipSegmentType.INTRO, nestedSegments[0].type)
    assertEquals(15.0, nestedSegments[0].startSeconds, 1e-6)
    assertEquals(75.0, nestedSegments[0].endSeconds, 1e-6)
    assertEquals(SkipSegmentType.CREDITS, nestedSegments[1].type)

    val flat = """{"IntroStart":10.0,"IntroEnd":50.0,"OutroStart":1300.0,"OutroEnd":1400.0}"""
    val flatSegments = ExtraSkipParsers.parseIntroSkipper(flat)
    assertEquals(2, flatSegments.size)
    assertEquals(SkipSegmentType.INTRO, flatSegments[0].type)
    assertEquals(SkipSegmentType.OUTRO, flatSegments[1].type)
    assertTrue(flatSegments.all { it.source == ExtraSkipParsers.SOURCE_JELLYFIN })
  }

  @Test
  fun introSkipperIgnoresInvalidRanges() {
    val json = """{"Introduction":{"Start":50.0,"End":40.0},"Credits":{"Start":100.0,"End":100.0}}"""
    assertEquals(emptyList<SkipSegment>(), ExtraSkipParsers.parseIntroSkipper(json))
  }

  @Test
  fun youtubeVideoIdRecognizesCommonUrlForms() {
    assertEquals("dQw4w9WgXcQ", ExtraSkipParsers.youtubeVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=10s"))
    assertEquals("dQw4w9WgXcQ", ExtraSkipParsers.youtubeVideoId("https://youtu.be/dQw4w9WgXcQ"))
    assertEquals("dQw4w9WgXcQ", ExtraSkipParsers.youtubeVideoId("https://m.youtube.com/shorts/dQw4w9WgXcQ"))
    assertNull(ExtraSkipParsers.youtubeVideoId("https://example.com/watch?v=dQw4w9WgXcQ"))
    assertNull(ExtraSkipParsers.youtubeVideoId("magnet:?xt=urn:btih:abc"))
  }

  @Test
  fun jellyfinSkipTargetExtractsServerItemAndToken() {
    val target =
      ExtraSkipParsers.jellyfinSkipTarget(
        "https://jellyfin.example.com/Videos/410d5bfa97a6330afba10d98d10bd860/stream?static=true&api_key=secret-token",
      )
    assertEquals("https://jellyfin.example.com", target?.baseUrl)
    assertEquals("410d5bfa97a6330afba10d98d10bd860", target?.itemId)
    assertEquals("secret-token", target?.token)
    assertNull(ExtraSkipParsers.jellyfinSkipTarget("http://127.0.0.1:8456/stream/0"))
  }
}
