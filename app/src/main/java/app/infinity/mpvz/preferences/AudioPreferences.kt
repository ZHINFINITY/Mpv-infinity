/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.preferences

import androidx.annotation.StringRes
import app.infinity.mpvz.R
import app.infinity.mpvz.preferences.preference.PreferenceStore
import app.infinity.mpvz.preferences.preference.getEnum
import app.infinity.mpvz.ui.player.controls.components.sheets.EqualizerMode
import app.infinity.mpvz.ui.player.controls.components.sheets.EqualizerPreset

class AudioPreferences(
  preferenceStore: PreferenceStore,
) {
  val preferredLanguages = preferenceStore.getString("audio_preferred_languages")
  val defaultAudioDelay = preferenceStore.getInt("audio_delay_default")
  val rememberBluetoothAudioDelay = preferenceStore.getBoolean("audio_remember_bt_delay", true)
  val bluetoothAudioDelayOffsets = preferenceStore.getString("audio_bt_delay_offsets", "")
  val headphoneCrossfeed = preferenceStore.getBoolean("audio_headphone_crossfeed", false)
  val pickerPath = preferenceStore.getString("audio_picker_path")
  val audioPitchCorrection = preferenceStore.getBoolean("audio_pitch_correction", true)
  val audioChannels = preferenceStore.getEnum("audio_channels", AudioChannels.AutoSafe)
  val volumeBoostCap = preferenceStore.getInt("audio_volume_boost_cap", 30)
  val backgroundPlayback = preferenceStore.getBoolean("automatic_background_playback", false)
  /**
   * Audio-player-only background playback; video retains [backgroundPlayback] (default off).
   * On by default so music keeps playing after minimize, Back or leaving the app. The default only
   * applies while the key is unset, so users who turned it off stay off.
   */
  val audioBackgroundPlayback = preferenceStore.getBoolean("audio_player_background_playback", true)
  val volumeNormalization = preferenceStore.getBoolean("audio_volume_normalization", false)
  val replaygain = preferenceStore.getString("replaygain", "no")
  val drcEnabled = preferenceStore.getBoolean("audio_drc_enabled", false)
  val showAudioVisualizer = preferenceStore.getBoolean("show_audio_visualizer", false)
  /** Persisted equalizer state, so a new playback session restores the user's settings. */
  val equalizerEnabled = preferenceStore.getBoolean("audio_equalizer_enabled", false)
  val equalizerMode = preferenceStore.getEnum("audio_equalizer_mode", EqualizerMode.DYNAMIC)
  val equalizerPreset = preferenceStore.getEnum("audio_equalizer_preset", EqualizerPreset.FLAT)
  val equalizerBandGains = preferenceStore.getObject(
    key = "audio_equalizer_band_gains",
    defaultValue = listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f),
    serializer = { list -> list.joinToString(",") { it.toString() } },
    deserializer = { str ->
      str.split(",").mapNotNull { it.toFloatOrNull() }.ifEmpty { listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f) }
    },
  )
  val equalizerVolumeBoostDb = preferenceStore.getInt("audio_equalizer_volume_boost_db", 0)
  /** Dynamic-mode tone controls; restored with the rest of the equalizer state. */
  val equalizerToneX = preferenceStore.getInt("audio_equalizer_tone_x", 0)
  val equalizerToneY = preferenceStore.getInt("audio_equalizer_tone_y", 0)
  val equalizerToneFocused = preferenceStore.getBoolean("audio_equalizer_tone_focused", false)
  val audioVisualizerStyle = preferenceStore.getEnum("audio_visualizer_style", AudioVisualizerStyle.Blob)
  val audioOrientation = preferenceStore.getEnum("audio_player_orientation", AudioPlayerOrientation.Auto)
  val audioAmbientMode = preferenceStore.getBoolean("audio_ambient_mode", true)
  /** Use artwork-derived colors for the music player background instead of the app theme. */
  val audioPaletteBackground = preferenceStore.getBoolean("audio_palette_background", true)
  val audioImmersiveArtwork = preferenceStore.getBoolean("audio_immersive_artwork", true)
  val audioStandbyMode = preferenceStore.getBoolean("audio_standby_mode", false)
  val audioStandbyDelaySeconds = preferenceStore.getInt("audio_standby_delay_seconds", 5)
  val audioWavySeekbar = preferenceStore.getBoolean("audio_wavy_seekbar", true)
  val enabledMusicTabs = preferenceStore.getStringSet(
    "enabled_music_tabs",
    setOf("SONGS", "ALBUMS", "ARTISTS", "PLAYLISTS", "FOLDERS"),
  )
  val musicTabOrder = preferenceStore.getObject(
    key = "music_tab_order",
    defaultValue = listOf("SONGS", "ALBUMS", "ARTISTS", "PLAYLISTS", "FOLDERS"),
    serializer = { list -> list.joinToString(",") },
    deserializer = { str ->
      val parsed = str.split(",").map { it.trim() }.filter { it.isNotEmpty() }
      val missing = listOf("SONGS", "ALBUMS", "ARTISTS", "PLAYLISTS", "FOLDERS") - parsed.toSet()
      parsed + missing
    },
  )

  val lyricsAutoTranslate = preferenceStore.getBoolean("lyrics_auto_translate", false)
  val lyricsTargetLanguage = preferenceStore.getString("lyrics_target_language", "en")
  val lyricsTranslationDisplayMode = preferenceStore.getEnum("lyrics_translation_display_mode", LyricsTranslationDisplayMode.DualLine)

  init {
    // Consolidate the old audio-only screen-lock switch into the single global setting.
    val legacyScreenLockPlayback = preferenceStore.getBoolean("play_audio_after_screen_lock", false)
    if (legacyScreenLockPlayback.get()) backgroundPlayback.set(true)
    if (legacyScreenLockPlayback.isSet()) legacyScreenLockPlayback.delete()
  }
}

enum class LyricsTranslationDisplayMode(
  @StringRes val title: Int,
) {
  DualLine(R.string.pref_lyrics_display_dual_line),
  Replace(R.string.pref_lyrics_display_replace),
}

enum class AudioPlayerOrientation(
  @StringRes val titleRes: Int,
) {
  Auto(R.string.pref_audio_channels_auto),
  Portrait(R.string.pref_player_orientation_portrait),
  Landscape(R.string.pref_player_orientation_landscape),
}

enum class AudioVisualizerStyle(
  @StringRes val title: Int,
) {
  Blob(R.string.pref_audio_visualizer_style_blob),
  Galaxy(R.string.pref_audio_visualizer_style_galaxy),
  Cuboid(R.string.pref_audio_visualizer_style_cuboid),
  Particle(R.string.pref_audio_visualizer_style_particle),
}


enum class AudioChannels(
  @StringRes val title: Int,
  val property: String,
  val value: String,
) {
  /** Let mpv prefer the source layout when the output device reports that it is supported. */
  Auto(R.string.pref_audio_channels_auto, "audio-channels", "auto"),
  /** Use the system-preferred layout and safely fall back to stereo. This is mpv's default. */
  AutoSafe(R.string.pref_audio_channels_auto_safe, "audio-channels", "auto-safe"),
  Mono(R.string.pref_audio_channels_mono, "audio-channels", "mono"),
  Stereo(R.string.pref_audio_channels_stereo, "audio-channels", "stereo"),
  ReverseStereo(R.string.pref_audio_channels_stereo_reversed, "af", "pan=[stereo|c0=c1|c1=c0]"),
}
