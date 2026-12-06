/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player.controls.components.panels

import app.infinity.mpvz.ui.player.PlaybackSession

import android.annotation.SuppressLint
import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.infinity.mpvz.R
import app.infinity.mpvz.preferences.BUNDLED_DEFAULT_SUBTITLE_FONT_FAMILY
import app.infinity.mpvz.preferences.SubtitleJustification
import app.infinity.mpvz.preferences.SubtitlesPreferences
import app.infinity.mpvz.preferences.preference.deleteAndGet
import app.infinity.mpvz.presentation.components.ExpandableCard
import app.infinity.mpvz.presentation.components.ExposedTextDropDownMenu
import app.infinity.mpvz.presentation.components.SliderItem
import app.infinity.mpvz.ui.icons.Icon
import app.infinity.mpvz.ui.icons.Icons
import app.infinity.mpvz.ui.player.PlayerViewModel
import app.infinity.mpvz.ui.player.controls.CARDS_MAX_WIDTH
import app.infinity.mpvz.ui.player.controls.panelCardsColors
import app.infinity.mpvz.ui.player.controls.components.playerGlassPane
import app.infinity.mpvz.ui.theme.spacing
import app.infinity.mpvz.ui.utils.currentMpvConfigOverrideOptions
import com.github.k1rakishou.fsaf.FileManager
import com.yubyf.truetypeparser.TTFFile
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import app.infinity.mpvz.ui.preferences.components.ListPreference
import me.zhanghai.compose.preference.ListPreferenceType
import me.zhanghai.compose.preference.ProvidePreferenceLocals
import me.zhanghai.compose.preference.preferenceTheme
import org.koin.compose.koinInject

@SuppressLint("MutableCollectionMutableState")
@Composable
fun SubtitleSettingsTypographyCard(
  viewModel: PlayerViewModel,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val resources = LocalResources.current
  val preferences = koinInject<SubtitlesPreferences>()
  val configOwnedOptions = currentMpvConfigOverrideOptions()
  val ownsAny: (Set<String>) -> Boolean = { options -> options.any(configOwnedOptions::contains) }
  val boldOptions = setOf("sub-bold")
  val italicOptions = setOf("sub-italic")
  val justifyOptions = setOf("sub-ass-justify", "sub-justify")
  val fontOptions = setOf("sub-font")
  val fontSizeOptions = setOf("sub-font-size")
  val borderStyleOptions = setOf("sub-border-style")
  val borderSizeOptions = setOf("sub-border-size", "sub-outline-size")
  val shadowOffsetOptions = setOf("sub-shadow-offset")
  val typographyOptions =
    boldOptions + italicOptions + justifyOptions + fontOptions + fontSizeOptions +
      borderStyleOptions + borderSizeOptions + shadowOffsetOptions
  val fileManager = koinInject<FileManager>()
  var isExpanded by remember { mutableStateOf(true) }
  val fonts by remember { mutableStateOf(mutableListOf<String>("Default")) }
  var fontsLoadingIndicator: (@Composable () -> Unit)? by remember {
    val indicator: (@Composable () -> Unit) = {
      CircularProgressIndicator(Modifier.size(32.dp))
    }
    mutableStateOf(indicator)
  }
  LaunchedEffect(Unit) {
    withContext(Dispatchers.IO) {
      val fontsDir = fileManager.fromPath(context.filesDir.path + "/fonts")
      if (fileManager.exists(fontsDir)) {
        fonts.addAll(
          fileManager
            .listFiles(fontsDir)
            .filter { fileManager.isFile(it) && fileManager.getName(it).lowercase().matches(".*\\.[ot]tf$".toRegex()) }
            .mapNotNull {
              runCatching {
                TTFFile
                  .open(fileManager.getInputStream(it) ?: return@mapNotNull null)
                  .families.values
                  .first()
              }.getOrNull()
            }.distinct(),
        )
      }
      fontsLoadingIndicator = null
    }
  }

  ExpandableCard(
    isExpanded = isExpanded,
    onExpand = { isExpanded = !isExpanded },
    title = {
      Row(
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.medium),
      ) {
        Icon(Icons.RoundedFilled.FormatColorText, null)
        Text(stringResource(R.string.player_sheets_sub_typography_card_title))
      }
    },
    modifier = modifier.widthIn(max = CARDS_MAX_WIDTH),
    colors = panelCardsColors(),
  ) {
    Column {
      AssOverrideWarningBanner(viewModel = viewModel, preferences = preferences)

      val isBold by PlaybackSession.propBoolean["sub-bold"].collectAsState()
      val isItalic by PlaybackSession.propBoolean["sub-italic"].collectAsState()
      val mpvJustify by PlaybackSession.propString["sub-justify"].collectAsState()
      val justify by remember {
        derivedStateOf { SubtitleJustification.entries.first { it.value == mpvJustify } }
      }
      // Driven by the stored preference: mpv resolves the bundled font to "Roboto Flex", so reading
      // the property back would show an explicit Roboto Flex choice as "Default".
      var selectedFont by remember { mutableStateOf(preferences.font.get()) }
      val fontSize by PlaybackSession.propInt["sub-font-size"].collectAsState()
      val mpvBorderStyle by PlaybackSession.propString["sub-border-style"].collectAsState()
      val borderStyle by remember {
        derivedStateOf {
          SubtitlesBorderStyle.entries.firstOrNull { it.value == mpvBorderStyle }
            ?: SubtitlesBorderStyle.OutlineAndShadow
        }
      }
      val borderSize by PlaybackSession.propInt["sub-outline-size"].collectAsState()
      val shadowOffset by PlaybackSession.propInt["sub-shadow-offset"].collectAsState()
      var localShadowOffset by remember(shadowOffset) {
        mutableStateOf(shadowOffset ?: preferences.shadowOffset.get())
      }
      Row(
        Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState())
          .padding(start = MaterialTheme.spacing.extraSmall, end = MaterialTheme.spacing.medium),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        IconToggleButton(
          checked = isBold == true,
          enabled = !ownsAny(boldOptions),
          modifier = Modifier.playerGlassPane(enabled = true, cornerRadius = 14.dp),
          onCheckedChange = {
            preferences.bold.set(it)
            PlaybackSession.setSubtitleStyleProperty("sub-bold", it)
            viewModel.refreshAssStyleOverrides()
          },
        ) {
          Icon(
            Icons.RoundedFilled.FormatBold,
            null,
            modifier = Modifier.size(32.dp),
          )
        }
        IconToggleButton(
          checked = isItalic == true,
          enabled = !ownsAny(italicOptions),
          modifier = Modifier.playerGlassPane(enabled = true, cornerRadius = 14.dp),
          onCheckedChange = {
            preferences.italic.set(it)
            PlaybackSession.setSubtitleStyleProperty("sub-italic", it)
            viewModel.refreshAssStyleOverrides()
          },
        ) {
          Icon(
            Icons.RoundedFilled.FormatItalic,
            null,
            modifier = Modifier.size(32.dp),
          )
        }
        SubtitleJustification.entries.minus(SubtitleJustification.Auto).forEach { justification ->
          IconToggleButton(
            checked = justify == justification,
            enabled = !ownsAny(justifyOptions),
            modifier = Modifier.playerGlassPane(enabled = true, cornerRadius = 14.dp),
            onCheckedChange = {
              PlaybackSession.setSubtitleStyleProperty("sub-ass-justify", it)
              if (it) {
                preferences.justification.set(justification)
                PlaybackSession.setSubtitleStyleProperty("sub-justify", justification.value)
              } else {
                preferences.justification.set(SubtitleJustification.Auto)
                PlaybackSession.setSubtitleStyleProperty("sub-justify", SubtitleJustification.Auto.value)
              }
            },
          ) {
            Icon(justification.icon, null)
          }
        }
        // Build 1910: this row is horizontally scrollable so Reset remains reachable at 320dp and in long locales.
        TextButton(
          enabled = !ownsAny(typographyOptions),
          onClick = {
            resetTypography(preferences)
            selectedFont = ""
            viewModel.refreshAssStyleOverrides()
          },
        ) {
          Row(
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(Icons.RoundedFilled.FormatClear, null)
            Text(stringResource(R.string.generic_reset))
          }
        }
      }
      Row(
        modifier = Modifier.padding(horizontal = MaterialTheme.spacing.medium),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.medium),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(
          Icons.RoundedFilled.BrandFamily,
          null,
          modifier = Modifier.size(32.dp),
        )
        ExposedTextDropDownMenu(
          selectedValue = selectedFont.ifBlank { "Default" },
          options = fonts.toImmutableList(),
          label = stringResource(R.string.player_sheets_sub_typography_font),
          modifier = Modifier.playerGlassPane(enabled = true, cornerRadius = 14.dp),
          glassStyle = true,
          onValueChangedEvent = {
            val storedFont = if (it == "Default") "" else it
            val actualFont = storedFont.ifBlank { BUNDLED_DEFAULT_SUBTITLE_FONT_FAMILY }
            selectedFont = storedFont
            preferences.font.set(storedFont)
            PlaybackSession.setSubtitleStyleProperty("sub-font", actualFont)
            viewModel.refreshAssStyleOverrides()
          },
          leadingIcon = fontsLoadingIndicator,
          enabled = !ownsAny(fontOptions),
        )
      }
      SliderItem(
        label = stringResource(R.string.player_sheets_sub_typography_font_size),
        max = 100,
        min = 1,
        value = fontSize ?: preferences.fontSize.get(),
        valueText = fontSize.toString(),
        onChange = {
          preferences.fontSize.set(it)
          PlaybackSession.setSubtitleStyleProperty("sub-font-size", it)
          viewModel.refreshAssStyleOverrides()
        },
        enabled = !ownsAny(fontSizeOptions),
      ) {
        Icon(Icons.RoundedFilled.FormatSize, null)
      }
      ProvidePreferenceLocals(
        theme = preferenceTheme(iconContainerMinWidth = 64.dp),
      ) {
        ListPreference(
          borderStyle,
          onValueChange = {
            preferences.borderStyle.set(it)
            PlaybackSession.setSubtitleStyleProperty("sub-border-style", it.value)
            viewModel.refreshAssStyleOverrides()
          },
          title = { Text(stringResource(R.string.player_sheets_subtitles_border_style)) },
          valueToText = { AnnotatedString(resources.getString(it.titleRes)) },
          values = SubtitlesBorderStyle.entries,
          enabled = !ownsAny(borderStyleOptions),
          type = ListPreferenceType.DROPDOWN_MENU,
          summary = { Text(stringResource(borderStyle.titleRes)) },
          icon = { Icon(Icons.RoundedFilled.BorderStyle, null) },
        )
      }
      SliderItem(
        stringResource(R.string.player_sheets_sub_typography_border_size),
        value = borderSize ?: preferences.borderSize.get(),
        valueText = (borderSize ?: preferences.borderSize.get()).toString(),
        onChange = {
          preferences.borderSize.set(it)
          PlaybackSession.setSubtitleStyleProperty("sub-border-size", it)
          PlaybackSession.setSubtitleStyleProperty("sub-outline-size", it)
          viewModel.refreshAssStyleOverrides()
        },
        max = 20,
        enabled = !ownsAny(borderSizeOptions),
        icon = { Icon(Icons.RoundedFilled.BorderColor, null) },
      )
      SliderItem(
        stringResource(R.string.player_sheets_subtitles_shadow_offset),
        value = localShadowOffset.coerceIn(-20, 20),
        valueText =
          localShadowOffset.coerceIn(-20, 20).let {
            if (it > 0) "+$it" else it.toString()
          },
        onChange = {
          localShadowOffset = it
          preferences.shadowOffset.set(it)
          PlaybackSession.setSubtitleStyleProperty("sub-shadow-offset", it)
          viewModel.refreshAssStyleOverrides()
        },
        min = -20,
        max = 20,
        enabled = !ownsAny(shadowOffsetOptions),
        icon = { Icon(Icons.RoundedFilled.Shadow, null) },
      )
    }
  }
}

fun resetTypography(preferences: SubtitlesPreferences) {
  val bold = preferences.bold.deleteAndGet()
  val italic = preferences.italic.deleteAndGet()
  val justify = preferences.justification.deleteAndGet().value
  val font = preferences.font.deleteAndGet().ifBlank { BUNDLED_DEFAULT_SUBTITLE_FONT_FAMILY }
  val fontSize = preferences.fontSize.deleteAndGet()
  val borderSize = preferences.borderSize.deleteAndGet()
  val shadowOffset = preferences.shadowOffset.deleteAndGet()
  val borderStyle = preferences.borderStyle.deleteAndGet().value

  PlaybackSession.setSubtitleStyleProperty("sub-bold", bold)
  PlaybackSession.setSubtitleStyleProperty("sub-italic", italic)
  PlaybackSession.setSubtitleStyleProperty("sub-justify", justify)
  PlaybackSession.setSubtitleStyleProperty("sub-font", font)
  PlaybackSession.setSubtitleStyleProperty("sub-font-size", fontSize)
  PlaybackSession.setSubtitleStyleProperty("sub-border-size", borderSize)
  PlaybackSession.setSubtitleStyleProperty("sub-outline-size", borderSize)
  PlaybackSession.setSubtitleStyleProperty("sub-shadow-offset", shadowOffset)
  PlaybackSession.setSubtitleStyleProperty("sub-border-style", borderStyle)
  PlaybackSession.setSubtitleStyleProperty("sub-ass-justify", false)
}

enum class SubtitlesBorderStyle(
  val value: String,
  @StringRes val titleRes: Int,
) {
  OutlineAndShadow("outline-and-shadow", R.string.player_sheets_subtitles_border_style_outline_and_shadow),
  OpaqueBox("opaque-box", R.string.player_sheets_subtitles_border_style_opaque_box),
  BackgroundBox("background-box", R.string.player_sheets_subtitles_border_style_background_box),
}
