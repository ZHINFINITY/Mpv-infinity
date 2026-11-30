package app.infinity.mpvz.data.jellyfin

import org.junit.Assert.assertEquals
import org.junit.Test

class SubtitleDeliveryExtensionTest {
  @Test
  fun textSubtitleCodecsAreRequestedAsWebVtt() {
    assertEquals("vtt", subtitleDeliveryExtension("subrip"))
    assertEquals("vtt", subtitleDeliveryExtension("srt"))
    assertEquals("vtt", subtitleDeliveryExtension("webvtt"))
    assertEquals("vtt", subtitleDeliveryExtension("ttml"))
  }

  @Test
  fun assAndImageSubtitleCodecsKeepTheirOwnFormat() {
    assertEquals("ass", subtitleDeliveryExtension("ass"))
    assertEquals("ass", subtitleDeliveryExtension("ssa"))
    assertEquals("hdmv_pgs_subtitle", subtitleDeliveryExtension("hdmv_pgs_subtitle"))
    assertEquals("dvd_subtitle", subtitleDeliveryExtension("dvd_subtitle"))
  }
}
