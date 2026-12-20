package app.infinity.mpvz.domain.thumbnail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalEmbeddedArtworkPolicyTest {
  @Test
  fun localSourcesCoverContentFileAndRawPathsOnly() {
    assertTrue(LocalEmbeddedArtwork.isLocalSource("content://com.android.providers.media.documents/document/audio%3A1"))
    assertTrue(LocalEmbeddedArtwork.isLocalSource("file:///storage/emulated/0/Music/song.flac"))
    assertTrue(LocalEmbeddedArtwork.isLocalSource("/storage/emulated/0/Music/song.flac"))
    assertFalse(LocalEmbeddedArtwork.isLocalSource("fdclose://42"))
    assertFalse(LocalEmbeddedArtwork.isLocalSource("fd://42"))
    assertFalse(LocalEmbeddedArtwork.isLocalSource("https://example.com/song.mp3"))
    assertFalse(LocalEmbeddedArtwork.isLocalSource(""))
    assertFalse(LocalEmbeddedArtwork.isLocalSource(null))
  }

  @Test
  fun explicitArtworkWinsOverLocalEmbeddedKey() {
    assertEquals(
      "https://example.com/cover.jpg",
      LocalEmbeddedArtwork.keyForItem(
        "https://example.com/cover.jpg",
        "content://media/1",
        "content://media/1",
      ),
    )
  }

  @Test
  fun localItemFallsBackToLocalSourceKey() {
    assertEquals(
      "local-embedded:content://media/1",
      LocalEmbeddedArtwork.keyForItem(
        null,
        "content://media/1",
        "file:///storage/emulated/0/song.mp3",
      ),
    )
    assertEquals(
      "local-embedded:file:///storage/emulated/0/song.mp3",
      LocalEmbeddedArtwork.keyForItem(
        "  ",
        "https://example.com/song.mp3",
        "file:///storage/emulated/0/song.mp3",
      ),
    )
    assertNull(
      LocalEmbeddedArtwork.keyForItem(
        null,
        "https://example.com/song.mp3",
        "https://example.com/song.mp3",
      ),
    )
  }
}
