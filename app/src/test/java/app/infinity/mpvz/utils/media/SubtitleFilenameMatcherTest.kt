package app.infinity.mpvz.utils.media

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleFilenameMatcherTest {
  @Test
  fun acceptsLanguageAndTrackSuffixesIncludingGreek() {
    assertTrue(SubtitleFilenameMatcher.matches("My Video.el.srt", "My Video.mp4"))
    assertTrue(SubtitleFilenameMatcher.matches("Μάθημα.el.srt", "Μάθημα.mkv"))
    assertTrue(SubtitleFilenameMatcher.matches("My Video_el.srt", "My Video.mp4"))
    assertTrue(SubtitleFilenameMatcher.matches("My Video.en-US.forced.srt", "My Video.mp4"))
    assertTrue(SubtitleFilenameMatcher.matches("My Video-Greek.srt", "My Video.mp4"))
  }

  @Test
  fun acceptsExactBasenameAndRejectsDifferentVideoPrefix() {
    assertTrue(SubtitleFilenameMatcher.matches("episode.srt", "episode.webm"))
    assertFalse(SubtitleFilenameMatcher.matches("episode2.el.srt", "episode.mp4"))
    assertFalse(SubtitleFilenameMatcher.matches("other.el.srt", "episode.mp4"))
  }

  @Test
  fun rejectsArbitrarySuffixesAndNumericLookalikes() {
    assertFalse(SubtitleFilenameMatcher.matches("episode.comment.srt", "episode.mp4"))
    assertFalse(SubtitleFilenameMatcher.matches("episode-2.srt", "episode.mp4"))
    assertFalse(SubtitleFilenameMatcher.matches("episode.notes.srt", "episode.mp4"))
  }

  @Test
  fun matchesDifferentNamesWithSameSeasonAndEpisode() {
    assertTrue(SubtitleFilenameMatcher.matches("Other.Name.S01E05.ar.srt", "Show.S01E05.1080p.mkv"))
    assertTrue(SubtitleFilenameMatcher.matches("Other.Name.S01E05.ar.srt", "Show.S01E05.mkv"))
    assertTrue(SubtitleFilenameMatcher.matches("Show - 05.ar.srt", "Show - 05.mkv"))
    assertFalse(SubtitleFilenameMatcher.matches("Other.Name.S01E06.ar.srt", "Show.S01E05.1080p.mkv"))
    assertFalse(SubtitleFilenameMatcher.matches("Other.Name.S02E05.ar.srt", "Show.S01E05.1080p.mkv"))
    assertFalse(SubtitleFilenameMatcher.matches("Other.Name.OVA.01.ar.srt", "Show.S01E01.1080p.mkv"))
  }

  @Test
  fun rejectsInvalidSuffixInEpisodeFallback() {
    assertFalse(SubtitleFilenameMatcher.matches("Show.S01E02.en.alt.srt", "Show.S01E02.mkv"))
    assertFalse(SubtitleFilenameMatcher.matches("Other.S01E05.alt.en.srt", "Show.S01E05.mkv"))
    assertTrue(SubtitleFilenameMatcher.matches("Other.S01E02.srt", "Show.S01E02.mkv"))
    assertTrue(SubtitleFilenameMatcher.matches("Other.S01E05.english.srt", "Show.S01E05.mkv"))
    assertTrue(SubtitleFilenameMatcher.matches("Other.S01E05.en-US.srt", "Show.S01E05.mkv"))
    assertTrue(SubtitleFilenameMatcher.matches("Other.S01E05.ar.forced.srt", "Show.S01E05.mkv"))
    assertTrue(SubtitleFilenameMatcher.matches("05 - S1-Other.ar.srt", "Show.S01E05.mkv"))
    assertFalse(SubtitleFilenameMatcher.matches("05 - S1-Other.en.alt.srt", "Show.S01E05.mkv"))
    assertFalse(SubtitleFilenameMatcher.matches("05 - S1-Other.alt.en.srt", "Show.S01E05.mkv"))
    assertTrue(SubtitleFilenameMatcher.matches("05 - Other.S01E05.eu.srt", "Show.S01E05.mkv"))
    assertFalse(SubtitleFilenameMatcher.matches("05 - Other.S01E05.en.notes.srt", "Show.S01E05.mkv"))
    assertTrue(SubtitleFilenameMatcher.languageSuffix("Other.Name.S01E05.eu.srt") == ".eu")
    assertTrue(SubtitleFilenameMatcher.languageSuffix("05 - S1-Up.srt") == "")
    assertTrue(SubtitleFilenameMatcher.languageSuffix("05 - S1-Other.eu.srt") == ".eu")
    assertTrue(SubtitleFilenameMatcher.languageSuffix("05 - S1-Other.ar.forced.srt") == ".ar.forced")
    assertTrue(SubtitleFilenameMatcher.matches("05 - S1-Other.ar-forced.srt", "Show.S01E05.mkv"))
    assertTrue(SubtitleFilenameMatcher.matches("05 - S1-Other.forced-sdh.srt", "Show.S01E05.mkv"))
    assertTrue(SubtitleFilenameMatcher.languageSuffix("05 - S1-Other.ar-forced.srt") == ".ar-forced")
    assertTrue(SubtitleFilenameMatcher.languageSuffix("05 - S1-Other.forced-sdh.srt") == ".forced-sdh")
  }

  @Test
  fun rejectsEpisodeFallbackWhenAnotherVideoOwnsSubtitle() {
    assertFalse(
      SubtitleFilenameMatcher.matchesInFolder(
        "ShowB.S01E01.1080p.en.srt",
        "ShowA.S01E01.1080p.mkv",
        listOf("ShowA.S01E01.1080p.mkv", "ShowB.S01E01.1080p.mkv"),
      ),
    )
    assertTrue(
      SubtitleFilenameMatcher.matchesInFolder(
        "Other.S01E05.ar.srt",
        "Show.S01E05.mkv",
        listOf("Show.S01E05.mkv"),
      ),
    )
    assertFalse(
      SubtitleFilenameMatcher.matchesInFolder(
        "Other - 05.ar.srt",
        "Show.S01E05.mkv",
        listOf("Show.S01E05.mkv", "Show.S02E05.mkv"),
      ),
    )
  }

  @Test
  fun acceptsFlagOnlyAndRepeatedFlagSuffixes() {
    assertTrue(SubtitleFilenameMatcher.matchesStrict("05 - S1-Show.forced.srt", "05 - S1-Show.mkv"))
    assertTrue(
      SubtitleFilenameMatcher.matchesStrict(
        "05 - S1-Show.ar.forced.sdh.srt",
        "05 - S1-Show.mkv",
      ),
    )
    assertFalse(SubtitleFilenameMatcher.matchesStrict("05 - S1-Show.comment.srt", "05 - S1-Show.mkv"))
  }

  @Test
  fun acceptsFullLanguageNamesInStrictMatching() {
    assertTrue(SubtitleFilenameMatcher.matchesStrict("05 - Show.english.srt", "05 - Show.mkv"))
    assertTrue(
      SubtitleFilenameMatcher.matchesStrict("05 - Show.english.forced.srt", "05 - Show.mkv"),
    )
    assertTrue(SubtitleFilenameMatcher.matchesStrict("05 - Show.greek.srt", "05 - Show.mkv"))
    assertTrue(SubtitleFilenameMatcher.matchesStrict("05 - Show.en-US.forced.srt", "05 - Show.mkv"))
    assertFalse(SubtitleFilenameMatcher.matchesStrict("05 - Show.notes.srt", "05 - Show.mkv"))
    assertFalse(SubtitleFilenameMatcher.matchesStrict("05 - Show.en.alt.srt", "05 - Show.mkv"))
    assertFalse(SubtitleFilenameMatcher.matchesStrict("Movie.en.alt.srt", "Movie.mkv"))
  }

  @Test
  fun stripsAllSupportedVideoAndSubtitleExtensions() {
    assertTrue(SubtitleFilenameMatcher.matches("Movie.en.srt", "Movie.rmvb"))
    assertTrue(SubtitleFilenameMatcher.matches("Movie.en.srt", "Movie.vob"))
    assertTrue(SubtitleFilenameMatcher.matches("Movie.en.srt", "Movie.mts"))
    assertTrue(SubtitleFilenameMatcher.matches("Movie.txt", "Movie.mkv"))
    assertTrue(SubtitleFilenameMatcher.matches("Movie.smi", "Movie.mkv"))
    assertTrue(SubtitleFilenameMatcher.matches("Movie.lrc", "Movie.mkv"))
  }

  @Test
  fun extractsKnownLanguageSuffixFromDifferentName() {
    assertTrue(SubtitleFilenameMatcher.languageSuffix("Other.Name.S01E05.ar.srt") == ".ar")
    assertTrue(SubtitleFilenameMatcher.languageSuffix("Other.Name.S01E05.ar.forced.srt") == ".ar.forced")
    assertTrue(SubtitleFilenameMatcher.languageSuffix("Other.Name.S01E05.english.srt") == ".english")
    assertTrue(SubtitleFilenameMatcher.languageSuffix("Other.Name.S01E05.forced.srt") == ".forced")
    assertTrue(SubtitleFilenameMatcher.languageSuffix("Other.Name.S01E05.srt") == "")
  }
}
