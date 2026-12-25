/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */
package app.infinity.mpvz.ui.player.screenshot

import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenshotTemplateTest {
  private val fixedNow = LocalDateTime.of(2026, 12, 24, 12, 34, 56)

  @Test
  fun fdDescriptorFilenameFallsBackToMediaTitle() {
    val actual =
      ScreenshotTemplate.buildFileName(
        template = "%f_%F_%p",
        extension = "jpg",
        now = fixedNow,
        filename = "343",
        filenameNoExt = "343",
        mediaTitle = "My Movie",
        path = "fdclose://329",
        positionSeconds = 72.5,
      )

    assertEquals("My Movie_My Movie_00_01_12.jpg", actual)
  }

  @Test
  fun normalFilenameAndExtensionlessNameArePreserved() {
    val actual =
      ScreenshotTemplate.buildFileName(
        template = "%f_%F",
        extension = "png",
        now = fixedNow,
        filename = "clip.mp4",
        filenameNoExt = "clip",
        mediaTitle = "Embedded Title",
        path = "/storage/emulated/0/Movies/clip.mp4",
      )

    assertEquals("clip.mp4_clip.png", actual)
  }

  @Test
  fun numericPathLeafFallsThroughToMediaTitle() {
    val actual =
      ScreenshotTemplate.buildFileName(
        template = "%F",
        extension = "png",
        now = fixedNow,
        mediaTitle = "Holiday",
        path = "fdclose://777",
      )

    assertEquals("Holiday.png", actual)
  }

  @Test
  fun mediaTitlePlaceholderExpandsAndFallsBackToResolvedFilename() {
    val withTitle =
      ScreenshotTemplate.buildFileName(
        template = "%{media-title}",
        extension = "jpg",
        now = fixedNow,
        filename = "343",
        filenameNoExt = "343",
        mediaTitle = "My Movie",
        path = "fdclose://329",
      )

    assertEquals("My Movie.jpg", withTitle)

    val withoutTitle =
      ScreenshotTemplate.buildFileName(
        template = "%{media-title}",
        extension = "jpg",
        now = fixedNow,
        filename = "clip.mp4",
        filenameNoExt = "clip",
      )

    assertEquals("clip.mp4.jpg", withoutTitle)
  }

  @Test
  fun replacementValuesAreNotExpandedAgainAsTemplateTokens() {
    val actual =
      ScreenshotTemplate.buildFileName(
        template = "%f_%F_%{media-title}",
        extension = "png",
        now = fixedNow,
        filename = "clip%{media-title}%p%F.mp4",
        filenameNoExt = "clip%{media-title}%p%F",
        mediaTitle = "Embedded Title",
        path = "/storage/emulated/0/Movies/clip%{media-title}%p%F.mp4",
      )

    assertEquals(
      "clip%{media-title}%p%F.mp4_clip%{media-title}%p%F_Embedded Title.png",
      actual,
    )
  }
}
