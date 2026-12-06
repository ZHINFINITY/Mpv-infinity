/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.preferences

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.infinity.mpvz.preferences.preference.PreferenceStore
import app.infinity.mpvz.preferences.preference.getEnum
import app.infinity.mpvz.repository.subtitle.OnlineSubtitleSearchMode
import app.infinity.mpvz.repository.subtitlehub.MpvInfinitySubtitleHubSources
import app.infinity.mpvz.ui.icons.AppIcon
import app.infinity.mpvz.ui.icons.Icons
import app.infinity.mpvz.ui.player.controls.components.panels.SubtitlesBorderStyle

const val DEFAULT_SUBTITLE_FONT_FAMILY = "sans-serif"

/** Family mpv actually gets when the setting is Default: the bundled font in filesDir/fonts. */
const val BUNDLED_DEFAULT_SUBTITLE_FONT_FAMILY = "Roboto Flex"

class SubtitlesPreferences(
  preferenceStore: PreferenceStore,
) {
  val preferredLanguages = preferenceStore.getString("sub_preferred_languages")
  val autoloadMatchingSubtitles = preferenceStore.getBoolean("sub_autoload_enabled", true)
  val autoEnableSubtitles = preferenceStore.getBoolean("sub_auto_enable", true)

  val fontsFolder = preferenceStore.getString("sub_fonts_folder")
  val font = preferenceStore.getString("sub_font", "")
  val fontSize = preferenceStore.getInt("sub_font_size", 55)
  val subScale = preferenceStore.getFloat("sub_scale", 1f)
  // Negative means follow the primary lane until the user explicitly changes the secondary lane.
  val secondarySubScale = preferenceStore.getFloat("sub_secondary_scale", -1f)
  val borderSize = preferenceStore.getInt("sub_border_size", 3)
  val bold = preferenceStore.getBoolean("sub_bold", false)
  val italic = preferenceStore.getBoolean("sub_italic", false)

  val textColor = preferenceStore.getInt("sub_color_text", Color.White.toArgb())

  val borderColor = preferenceStore.getInt("sub_color_border", Color.Black.toArgb())
  val borderStyle = preferenceStore.getEnum("sub_border_style", SubtitlesBorderStyle.OutlineAndShadow)
  val shadowOffset = preferenceStore.getInt("sub_shadow_offset", 0)
  val backgroundColor = preferenceStore.getInt("sub_color_bg", Color.Transparent.toArgb())
  val shadowColor = preferenceStore.getInt("sub_color_shadow", Color.Black.toArgb())

  val justification = preferenceStore.getEnum("sub_justify", SubtitleJustification.Auto)
  val subPos = preferenceStore.getInt("sub_pos", 100)
  // Negative preserves the automatic overlap-avoidance position for the secondary lane.
  val secondarySubPos = preferenceStore.getInt("sub_secondary_pos", -1)

  val overrideAssSubs = preferenceStore.getBoolean("sub_override_ass")
  val scaleByWindow = preferenceStore.getBoolean("sub_scale_by_window", true)
  val blendSubtitlesWithVideo = preferenceStore.getBoolean("sub_blend_with_video", false)

  val defaultSubDelay = preferenceStore.getInt("sub_default_delay")
  val defaultSubSpeed = preferenceStore.getFloat("sub_default_speed", 1f)
  // Int.MIN_VALUE / a negative speed mean the secondary lane follows the primary default.
  val defaultSecondarySubDelay = preferenceStore.getInt("sub_secondary_default_delay", Int.MIN_VALUE)
  val defaultSecondarySubSpeed = preferenceStore.getFloat("sub_secondary_default_speed", -1f)

  val pickerPath = preferenceStore.getString("sub_picker_path")

  val subtitleSaveFolder = preferenceStore.getString("sub_save_folder", "")
  val subdlLanguages = preferenceStore.getStringSet("subdl_languages", setOf("en"))
  val subtitleSearchLanguages = subdlLanguages
  val onlineSubtitleSearchMode = preferenceStore.getOnlineSubtitleSearchMode()
  val subtitleHubSources = preferenceStore.getStringSet("subtitle_hub_sources", MpvInfinitySubtitleHubSources.DEFAULT)
  val betaSeriesApiKey = preferenceStore.getString("betaseries_api_key", "")
  val jimakuApiKey = preferenceStore.getString("jimaku_api_key", "")
  val subDlApiKey = preferenceStore.getString("subdl_api_key", "")
  val subSourceApiKey = preferenceStore.getString("subsource_api_key", "")
  val subsRoApiKey = preferenceStore.getString("subs_ro_api_key", "")
  val subXApiKey = preferenceStore.getString("subx_api_key", "")

  val wyzieSources = preferenceStore.getStringSet("wyzie_sources", setOf("all"))
  val wyzieFormats = preferenceStore.getStringSet("wyzie_formats", setOf("srt", "ass"))
  val wyzieEncodings = preferenceStore.getStringSet("wyzie_encodings", setOf("utf-8"))
  val wyzieHearingImpaired = preferenceStore.getBoolean("wyzie_hi", false)
  val wyzieApiKey = preferenceStore.getString("wyzie_api_key", "")
  val wyzieCachedSourcesJson = preferenceStore.getString("wyzie_cached_sources_json", "")
  val wyzieRelease = preferenceStore.getString("wyzie_release", "")
  val wyzieFile = preferenceStore.getString("wyzie_file", "")
  val wyzieOrigin = preferenceStore.getString("wyzie_origin", "")
  val wyzieRefresh = preferenceStore.getBoolean("wyzie_refresh", false)
  val wyzieAiSubtitles = preferenceStore.getString("wyzie_ai_subtitles", "all")
}

private fun PreferenceStore.getOnlineSubtitleSearchMode() =
  getObject(
    key = "online_subtitle_search_mode",
    defaultValue = OnlineSubtitleSearchMode.HYBRID,
    serializer = { it.name },
    deserializer = { stored ->
      when (stored) {
        OnlineSubtitleSearchMode.WYZIE.name -> OnlineSubtitleSearchMode.WYZIE
        OnlineSubtitleSearchMode.SUBHUB.name,
        "MPV_INFINITY_SUBTITLE_HUB",
        -> OnlineSubtitleSearchMode.SUBHUB
        OnlineSubtitleSearchMode.HYBRID.name,
        "HYBRID_SEQUENTIAL",
        "HYBRID_PARALLEL",
        -> OnlineSubtitleSearchMode.HYBRID
        else -> OnlineSubtitleSearchMode.HYBRID
      }
    },
  )

enum class SubtitleJustification(
  val value: String,
  val icon: AppIcon,
) {
  Left("left", Icons.RoundedFilled.FormatAlignLeft),
  Center("center", Icons.RoundedFilled.FormatAlignCenter),
  Right("right", Icons.RoundedFilled.FormatAlignRight),
  Auto("auto", Icons.RoundedFilled.FormatAlignJustify),
}
