/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.database.repository

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class FavoritePathMatchingTest {
  @Test
  fun matchesProviderUrisOnlyWhenTheWholeUriMatches() {
    val provider = "content://com.example.audio.provider/audio/42"
    assertTrue(isFavoritePathMatching(provider, provider))
    assertFalse(
      isFavoritePathMatching(
        provider,
        "content://com.example.other.provider/audio/42",
      ),
    )
    assertFalse(
      isFavoritePathMatching(
        provider,
        "content://com.example.audio.provider/audio/43",
      ),
    )
  }

  @Test
  fun neverMatchesProviderUriPathsToFilesystemPaths() {
    val provider = "content://com.example.audio.provider/storage/emulated/0/Music/song.mp3"
    val localPath = "/storage/emulated/0/Music/song.mp3"
    assertFalse(isFavoritePathMatching(provider, localPath))
    assertFalse(isFavoritePathMatching(localPath, provider))
    assertFalse(
      isFavoritePathMatching(
        "content://media/external/audio/media/42",
        localPath,
      ),
    )
  }

  @Test
  fun treatsDecodedAbsolutePathsWithColonsAsFilesystemPaths() {
    val encoded = "file:///data/user/0/app.infinity.mpvz/files/A%3AB.mp3"
    val decoded = normalizeFavoritePath(encoded)
    assertEquals("/data/user/0/app.infinity.mpvz/files/A:B.mp3", decoded)
    assertTrue(isFavoritePathMatching(decoded, encoded))
    assertTrue(isFavoritePathMatching(encoded, decoded))
    assertFalse(
      isFavoritePathMatching(
        decoded,
        "content://com.example.audio.provider/data/user/0/app.infinity.mpvz/files/A:B.mp3",
      ),
    )
  }

  @Test
  fun keepsFileUriNormalizationAndRejectsCrossHostUrls() {
    assertTrue(
      isFavoritePathMatching(
        "file:///storage/emulated/0/Music/My%20Song.mp3",
        "/storage/emulated/0/Music/My Song.mp3",
      ),
    )
    assertTrue(
      isFavoritePathMatching(
        "/storage/emulated/0/Music/song.mp3",
        "/storage/emulated/0/Music/song.mp3",
      ),
    )
    assertFalse(
      isFavoritePathMatching(
        "https://example.org/stream/song.mp3",
        "https://cdn.example.org/stream/song.mp3",
      ),
    )
    assertTrue(
      isFavoritePathMatching(
        "https://example.org/stream/song.mp3",
        "https://example.org/stream/song.mp3",
      ),
    )
    assertFalse(isFavoritePathMatching("", "/storage/emulated/0/Music/song.mp3"))
  }
}
