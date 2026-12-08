/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.preferences

import androidx.compose.foundation.layout.Box
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Spacer
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import app.infinity.mpvz.ui.preferences.components.SettingsScaffold as Scaffold
import androidx.compose.material3.Text
import app.infinity.mpvz.ui.preferences.components.SettingsTopAppBar as TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import app.infinity.mpvz.R
import app.infinity.mpvz.domain.thumbnail.ThumbnailRepository
import app.infinity.mpvz.preferences.AppearancePreferences
import app.infinity.mpvz.preferences.BrowserPreferences
import app.infinity.mpvz.preferences.GesturePreferences
import app.infinity.mpvz.preferences.MultiChoiceSegmentedButton
import app.infinity.mpvz.preferences.PlayerPreferences
import app.infinity.mpvz.preferences.ThumbnailMode
import app.infinity.mpvz.preferences.ThumbnailQuality
import app.infinity.mpvz.preferences.TreeFlattenDepth
import app.infinity.mpvz.preferences.preference.collectAsState
import app.infinity.mpvz.presentation.Screen
import app.infinity.mpvz.presentation.components.ConfirmDialog
import app.infinity.mpvz.ui.icons.Icon
import app.infinity.mpvz.ui.icons.Icons
import app.infinity.mpvz.ui.player.ControlsAnimationStyle
import app.infinity.mpvz.ui.player.NavigationAnimStyle
import app.infinity.mpvz.ui.player.VideoOpenAnimation
import app.infinity.mpvz.ui.preferences.components.SwitchPreference
import app.infinity.mpvz.ui.preferences.components.CustomThemeSettings
import app.infinity.mpvz.ui.preferences.components.ThemePicker
import app.infinity.mpvz.ui.theme.DarkMode
import app.infinity.mpvz.ui.theme.GlassSurface
import app.infinity.mpvz.ui.theme.GlassSurfacePolicy
import app.infinity.mpvz.ui.player.controls.components.GlassSwitch
import app.infinity.mpvz.ui.player.controls.components.GlassSlider
import app.infinity.mpvz.ui.theme.LocalThemeTransitionState
import app.infinity.mpvz.ui.utils.LocalBackStack
import app.infinity.mpvz.ui.utils.LocalShowSettingsBackArrow
import app.infinity.mpvz.ui.utils.popSafely
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import app.infinity.mpvz.ui.player.controls.AudioBadgeStyle
import app.infinity.mpvz.ui.preferences.components.ListPreference
import me.zhanghai.compose.preference.ProvidePreferenceLocals
import app.infinity.mpvz.ui.preferences.components.SliderPreference
import org.koin.compose.koinInject
import kotlin.math.roundToInt

@Serializable
object AppearancePreferencesScreen : Screen {
  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  override fun Content() {
    val context = LocalContext.current
    val preferences = koinInject<AppearancePreferences>()
    val browserPreferences = koinInject<BrowserPreferences>()
    val gesturePreferences = koinInject<GesturePreferences>()
    val playerPreferences = koinInject<PlayerPreferences>()
    val thumbnailRepository = koinInject<ThumbnailRepository>()
    val backstack = LocalBackStack.current
    val scope = rememberCoroutineScope()
    val systemDarkTheme = isSystemInDarkTheme()
    val themeTransition = LocalThemeTransitionState.current

  val darkMode by preferences.darkMode.collectAsState()
  val appTheme by preferences.appTheme.collectAsState()
  val activeCustomThemeId by preferences.activeCustomThemeId.collectAsState()
  val customThemes by preferences.customThemes.collectAsState()
    var pendingThumbnailMode by remember { mutableStateOf<ThumbnailMode?>(null) }
    var isThemeSectionExpanded by rememberSaveable { mutableStateOf(true) }
    val storedThumbnailMode by browserPreferences.thumbnailMode.collectAsState()
    val thumbnailQuality by browserPreferences.thumbnailQuality.collectAsState()
    val thumbnailFramePosition by browserPreferences.thumbnailFramePosition.collectAsState()
    val dualPaneForTablet by browserPreferences.dualPaneForTablet.collectAsState()
    val treeFlattenDepth by browserPreferences.treeFlattenDepth.collectAsState()
    val thumbnailCacheClearedMessage = stringResource(R.string.pref_thumbnail_cache_cleared)

    val thumbnailMode = storedThumbnailMode

    // Determine if we're in dark mode for theme preview
    val isDarkMode =
      when (darkMode) {
        DarkMode.Dark -> true
        DarkMode.Light -> false
        DarkMode.System -> systemDarkTheme
      }

    if (pendingThumbnailMode != null) {
      ConfirmDialog(
        title = stringResource(R.string.pref_appearance_thumbnail_generation_change_title),
        subtitle = stringResource(R.string.pref_appearance_thumbnail_generation_change_summary),
        onConfirm = {
          val selectedMode = pendingThumbnailMode
          pendingThumbnailMode = null
          if (selectedMode != null) {
            browserPreferences.thumbnailMode.set(selectedMode)
            scope.launch {
              val result =
                withContext(Dispatchers.IO) {
                  runCatching { thumbnailRepository.clearThumbnailCache() }
                }
              result
                .onSuccess {
                  Toast
                    .makeText(
                      context,
                      thumbnailCacheClearedMessage,
                      Toast.LENGTH_SHORT,
                    ).show()
                }.onFailure { error ->
                  Toast
                    .makeText(
                      context,
                      context.resources.getString(
                        R.string.pref_thumbnail_cache_clear_failed,
                        error.message ?: "Unknown error",
                      ),
                      Toast.LENGTH_LONG,
                    ).show()
                }
            }
          }
        },
        onCancel = { pendingThumbnailMode = null },
      )
    }

    Scaffold(
      topBar = {
        TopAppBar(
          title = {
            Text(
              text = stringResource(R.string.pref_appearance_title),
              style = MaterialTheme.typography.headlineSmall,
              fontWeight = FontWeight.ExtraBold,
              color = MaterialTheme.colorScheme.primary,
            )
          },
          navigationIcon = {
            if (LocalShowSettingsBackArrow.current) {
              IconButton(onClick = { backstack.popSafely() }) {
                Icon(
                  Icons.RoundedFilled.ArrowBack,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.secondary,
                )
              }
            }
          },
        )
      },
    ) { padding ->
      ProvidePreferenceLocals {
        val (settingsListState, settingsHighlight) =
          rememberSettingsSearchList(AppearancePreferencesScreen, MaterialTheme.colorScheme.primary)
        LazyColumn(
          state = settingsListState,
          modifier =
            Modifier
              .fillMaxSize()
              .padding(padding)
              .then(settingsHighlight),
        ) {
          item {
            PreferenceSectionHeader(
              title = stringResource(id = R.string.pref_appearance_category_theme),
              modifier = Modifier.settingsSearchTarget(R.string.pref_appearance_title),
            )
          }

          item {
            PreferenceCard {
              Row(
                modifier =
                  Modifier
                    .fillMaxWidth()
                    .clickable { isThemeSectionExpanded = !isThemeSectionExpanded }
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Column(
                  modifier = Modifier.weight(1f),
                  verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                  Text(
                    text = stringResource(id = R.string.pref_appearance_category_theme),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                  )
                  Text(
                    text = "${stringResource(darkMode.titleRes)} · ${customThemes.firstOrNull { it.id == activeCustomThemeId }?.name ?: stringResource(appTheme.titleRes)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                  )
                }
                Icon(
                  imageVector = if (isThemeSectionExpanded) Icons.RoundedFilled.ExpandLess else Icons.RoundedFilled.ExpandMore,
                  contentDescription = null,
                  modifier = Modifier.size(20.dp),
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }

              AnimatedVisibility(visible = isThemeSectionExpanded) {
                Column {
                  PreferenceDivider()

                  Column(modifier = Modifier.padding(vertical = 8.dp)) {
                    MultiChoiceSegmentedButton(
                      choices =
                        DarkMode.entries
                          .map {
                            stringResource(
                              it.titleRes,
                            )
                          }.toImmutableList(),
                      selectedIndices = persistentListOf(DarkMode.entries.indexOf(darkMode)),
                      onClick = { index, position ->
                        if (themeTransition?.isAnimating != true) {
                          themeTransition?.startTransition(position)
                          scope.launch {
                            delay(50)
                            preferences.darkMode.set(DarkMode.entries[index])
                          }
                        }
                      },
                    )
                  }

                  PreferenceDivider()

                  val amoledMode by preferences.amoledMode.collectAsState()
                  val liquidGlassSurfaces by preferences.liquidGlassSurfaces.collectAsState()
                  ThemePicker(
                    currentTheme = appTheme,
                    isDarkMode = isDarkMode,
                    onThemeSelected = { theme, position ->
                      if ((theme != appTheme || activeCustomThemeId.isNotEmpty()) && themeTransition?.isAnimating != true) {
                        themeTransition?.startTransition(position)
                        scope.launch {
                          delay(50)
                          preferences.appTheme.set(theme)
                          preferences.activeCustomThemeId.set("")
                        }
                      }
                    },
                    customThemes = customThemes,
                    activeCustomThemeId = activeCustomThemeId,
                    onCustomThemeSelected = { theme, position ->
                      if (activeCustomThemeId != theme.id && themeTransition?.isAnimating != true) {
                        themeTransition?.startTransition(position)
                        scope.launch {
                          delay(50)
                          preferences.activeCustomThemeId.set(theme.id)
                        }
                      }
                    },
                    modifier = Modifier.padding(vertical = 8.dp),
                  )

                  PreferenceDivider()

                  CustomThemeSettings(
                    preferences = preferences,
                    modifier = Modifier.padding(horizontal = 16.dp),
                  )

                  PreferenceDivider()

                  SwitchPreference(
                    modifier = Modifier.settingsSearchTarget(R.string.pref_appearance_amoled_mode_title),
                    value = amoledMode,
                    onValueChange = { newValue ->
                      if (themeTransition?.isAnimating != true) {
                        themeTransition?.startTransition(
                          androidx.compose.ui.geometry.Offset.Zero,
                        )
                        scope.launch {
                          delay(50)
                          preferences.amoledMode.set(newValue)
                        }
                      }
                    },
                    title = {
                      Text(
                        text = stringResource(id = R.string.pref_appearance_amoled_mode_title),
                      )
                    },
                    summary = {
                      Text(
                        text =
                          stringResource(
                            id = R.string.pref_appearance_amoled_mode_summary,
                          ),
                        color = MaterialTheme.colorScheme.outline,
                      )
                    },
                    enabled = darkMode != DarkMode.Light,
                  )

                  PreferenceDivider()

                  val glassContext = androidx.compose.ui.platform.LocalContext.current
                  val glassVerdict = remember(glassContext, liquidGlassSurfaces) {
                    app.infinity.mpvz.ui.theme.GlassDeviceSupport.verdict(glassContext)
                  }
                  SwitchPreference(
                    value = liquidGlassSurfaces && !glassVerdict.hard,
                    onValueChange = { on ->
                      // Switching it back on after a recorded glass crash is the user's retry.
                      if (on) app.infinity.mpvz.ui.theme.GlassDeviceSupport.clearCrashRecord(glassContext)
                      preferences.liquidGlassSurfaces.set(on)
                    },
                    title = { Text(stringResource(R.string.settings_appearance_liquid_glass)) },
                    summary = {
                      val engineText =
                        if (liquidGlassSurfaces && app.infinity.mpvz.ui.theme.lens.LocalLensGlassEnabled.current) {
                          "On — lens refraction active (Android 13+)"
                        } else if (liquidGlassSurfaces) {
                          "On — frost fallback on this device"
                        } else {
                          app.infinity.mpvz.ui.theme.GlassDeviceSupportText.summary(glassVerdict)
                        }
                      Text(engineText)
                    },
                    enabled = !glassVerdict.hard,
                  )

                  PreferenceDivider()

                  val glassOpacity by preferences.glassSurfaceOpacity.collectAsState()
                  val glassHighlight by preferences.glassSurfaceHighlight.collectAsState()
                  val frostStrength by preferences.glassFrostStrength.collectAsState()
                  val refractionStrength by preferences.glassRefractionStrength.collectAsState()
                  val depthStrength by preferences.glassDepthStrength.collectAsState()
                  val motionIntensity by preferences.glassMotionIntensity.collectAsState()
                  val glassRimStrength by preferences.glassRimStrength.collectAsState()
                  val glassRimWidth by preferences.glassRimWidth.collectAsState()
                  val glassRimSoftness by preferences.glassRimSoftness.collectAsState()
                  val lensRefraction by preferences.lensRefraction.collectAsState()
                  val lensDepth by preferences.lensDepth.collectAsState()
                  val colourEdge by preferences.colourEdge.collectAsState()
                  GlassCustomizationPreference(
                    title = stringResource(R.string.settings_appearance_frost_strength), summary = stringResource(R.string.settings_appearance_frost_strength_summary),
                    value = app.infinity.mpvz.ui.theme.GlassCustomizationPolicy.strength(frostStrength),
                    enabled = liquidGlassSurfaces, onValueChange = preferences.glassFrostStrength::set,
                  )
                  GlassCustomizationPreference(
                    title = stringResource(R.string.settings_appearance_refraction_strength), summary = stringResource(R.string.settings_appearance_refraction_strength_summary),
                    value = app.infinity.mpvz.ui.theme.GlassCustomizationPolicy.strength(refractionStrength),
                    enabled = liquidGlassSurfaces, onValueChange = preferences.glassRefractionStrength::set,
                  )
                  GlassCustomizationPreference(
                    title = stringResource(R.string.settings_appearance_glass_depth), summary = stringResource(R.string.settings_appearance_glass_depth_summary),
                    value = app.infinity.mpvz.ui.theme.GlassCustomizationPolicy.strength(depthStrength),
                    enabled = liquidGlassSurfaces, onValueChange = preferences.glassDepthStrength::set,
                  )
                  GlassCustomizationPreference(
                    title = stringResource(R.string.pref_glass_lens_refraction), summary = stringResource(R.string.pref_glass_lens_refraction_summary),
                    value = lensRefraction, enabled = liquidGlassSurfaces, onValueChange = preferences.lensRefraction::set,
                  )
                  GlassCustomizationPreference(
                    title = stringResource(R.string.pref_glass_lens_depth), summary = stringResource(R.string.pref_glass_lens_depth_summary),
                    value = lensDepth, enabled = liquidGlassSurfaces, onValueChange = preferences.lensDepth::set,
                  )
                  SwitchPreference(value = colourEdge, onValueChange = preferences.colourEdge::set,
                    title = { Text(stringResource(R.string.pref_glass_colour_edge)) },
                    summary = { Text(stringResource(R.string.pref_glass_colour_edge_summary)) }, enabled = liquidGlassSurfaces)
                  GlassCustomizationPreference(
                    title = stringResource(R.string.settings_appearance_glass_motion), summary = stringResource(R.string.settings_appearance_glass_motion_summary),
                    value = app.infinity.mpvz.ui.theme.GlassCustomizationPolicy.motion(motionIntensity), maximum = 1f,
                    enabled = liquidGlassSurfaces, onValueChange = preferences.glassMotionIntensity::set,
                  )
                  SliderPreference(value = glassRimStrength, onValueChange = { preferences.glassRimStrength.set(it) },
                    sliderValue = glassRimStrength, onSliderValueChange = {}, title = { Text(stringResource(R.string.pref_glass_rim_strength)) },
                    summary = { Text(stringResource(R.string.pref_glass_rim_strength_summary)) }, valueRange = 0f..2f, enabled = liquidGlassSurfaces)
                  SliderPreference(value = glassRimWidth, onValueChange = { preferences.glassRimWidth.set(it) },
                    sliderValue = glassRimWidth, onSliderValueChange = {}, title = { Text(stringResource(R.string.pref_glass_rim_width)) },
                    summary = { Text(stringResource(R.string.pref_glass_rim_width_summary)) }, valueRange = 0.5f..3f, enabled = liquidGlassSurfaces)
                  SliderPreference(value = glassRimSoftness, onValueChange = { preferences.glassRimSoftness.set(it) },
                    sliderValue = glassRimSoftness, onSliderValueChange = {}, title = { Text(stringResource(R.string.pref_glass_rim_softness)) },
                    summary = { Text(stringResource(R.string.pref_glass_rim_softness_summary)) }, valueRange = 0f..1f, enabled = liquidGlassSurfaces)
                  SliderPreference(
                    value = GlassSurfacePolicy.opacity(glassOpacity),
                    onValueChange = { preferences.glassSurfaceOpacity.set(GlassSurfacePolicy.opacity(it)) },
                    sliderValue = GlassSurfacePolicy.opacity(glassOpacity),
                    onSliderValueChange = {},
                    title = { Text(stringResource(R.string.settings_appearance_surface_opacity)) },
                    summary = { app.infinity.mpvz.ui.components.SliderValueSummary("${(GlassSurfacePolicy.opacity(glassOpacity) * 100).toInt()}%",
                      "${(GlassSurfacePolicy.MinOpacity * 100).toInt()}%", "${(GlassSurfacePolicy.MaxOpacity * 100).toInt()}%", "keeps text readable") },
                    valueRange = GlassSurfacePolicy.MinOpacity..GlassSurfacePolicy.MaxOpacity,
                    enabled = liquidGlassSurfaces,
                  )
                  SliderPreference(
                    value = GlassSurfacePolicy.highlight(glassHighlight),
                    onValueChange = { preferences.glassSurfaceHighlight.set(GlassSurfacePolicy.highlight(it)) },
                    sliderValue = GlassSurfacePolicy.highlight(glassHighlight),
                    onSliderValueChange = {},
                    title = { Text(stringResource(R.string.settings_appearance_highlight_strength)) },
                    summary = { app.infinity.mpvz.ui.components.SliderValueSummary("${(GlassSurfacePolicy.highlight(glassHighlight) * 100).toInt()}%",
                      "${(GlassSurfacePolicy.MinHighlight * 100).toInt()}%", "${(GlassSurfacePolicy.MaxHighlight * 100).toInt()}%", "edge reflections; text and icons stay sharp") },
                    valueRange = GlassSurfacePolicy.MinHighlight..GlassSurfacePolicy.MaxHighlight,
                    enabled = liquidGlassSurfaces,
                  )
                  GlassLivePreview(
                    enabled = liquidGlassSurfaces,
                    opacity = glassOpacity,
                    highlight = glassHighlight,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                  )
                  PreferenceDivider()
                  val useSystemFont by preferences.useSystemFont.collectAsState()
                  SwitchPreference(
                    modifier = Modifier.settingsSearchTarget(R.string.pref_appearance_system_font_title),
                    value = useSystemFont,
                    onValueChange = preferences.useSystemFont::set,
                    title = {
                      Text(
                        text = stringResource(id = R.string.pref_appearance_system_font_title),
                      )
                    },
                    summary = {
                      Text(
                        text =
                          stringResource(
                            id = R.string.pref_appearance_system_font_summary,
                          ),
                        color = MaterialTheme.colorScheme.outline,
                      )
                    },
                  )
                  val animateInfinityLogo by preferences.animateInfinityLogo.collectAsState()
                  SwitchPreference(
                    modifier = Modifier.settingsSearchTarget(R.string.pref_appearance_animate_infinity_logo_title),
                    value = animateInfinityLogo,
                    onValueChange = preferences.animateInfinityLogo::set,
                    title = {
                      Text(text = stringResource(id = R.string.pref_appearance_animate_infinity_logo_title))
                    },
                    summary = {
                      Text(
                        text = stringResource(id = R.string.pref_appearance_animate_infinity_logo_summary),
                        color = MaterialTheme.colorScheme.outline,
                      )
                    },
                  )
                }
              }
            }
          }

          item {
            PreferenceSectionHeader(
              title = stringResource(id = R.string.pref_appearance_category_file_browser),
            )
          }

          item {
            PreferenceCard {
              val unlimitedNameLines by preferences.unlimitedNameLines.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_appearance_unlimited_name_lines_title),
                value = unlimitedNameLines,
                onValueChange = { preferences.unlimitedNameLines.set(it) },
                title = {
                  Text(
                    text = stringResource(id = R.string.pref_appearance_unlimited_name_lines_title),
                  )
                },
                summary = {
                  Text(
                    text =
                      stringResource(
                        id = R.string.pref_appearance_unlimited_name_lines_summary,
                      ),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val showUnplayedOldVideoLabel by preferences.showUnplayedOldVideoLabel.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_appearance_show_unplayed_old_video_label_title),
                value = showUnplayedOldVideoLabel,
                onValueChange = { preferences.showUnplayedOldVideoLabel.set(it) },
                title = {
                  Text(
                    text =
                      stringResource(
                        id = R.string.pref_appearance_show_unplayed_old_video_label_title,
                      ),
                  )
                },
                summary = {
                  Text(
                    text =
                      stringResource(
                        id = R.string.pref_appearance_show_unplayed_old_video_label_summary,
                      ),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val unplayedOldVideoDays by preferences.unplayedOldVideoDays.collectAsState()
              SliderPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_appearance_unplayed_old_video_days_title),
                value = unplayedOldVideoDays.toFloat(),
                onValueChange = { preferences.unplayedOldVideoDays.set(it.roundToInt()) },
                title = {
                  Text(
                    text = stringResource(id = R.string.pref_appearance_unplayed_old_video_days_title),
                  )
                },
                valueRange = 0f..30f,
                valueSteps = 29,
                summary = {
                  Text(
                    text =
                      if (unplayedOldVideoDays == 0) {
                        "Unlimited — NEW stays until the watched threshold is reached"
                      } else {
                        stringResource(
                          id = R.string.pref_appearance_unplayed_old_video_days_summary,
                          unplayedOldVideoDays,
                        )
                      },
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
                onSliderValueChange = { preferences.unplayedOldVideoDays.set(it.roundToInt()) },
                sliderValue = unplayedOldVideoDays.toFloat(),
                enabled = showUnplayedOldVideoLabel,
              )

              PreferenceDivider()

              val autoScrollToLastPlayed by browserPreferences.autoScrollToLastPlayed.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_appearance_auto_scroll_title),
                value = autoScrollToLastPlayed,
                onValueChange = { browserPreferences.autoScrollToLastPlayed.set(it) },
                title = {
                  Text(text = stringResource(R.string.pref_appearance_auto_scroll_title))
                },
                summary = {
                  Text(
                    text = stringResource(R.string.pref_appearance_auto_scroll_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              ListPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_tree_flatten_depth_title),
                value = treeFlattenDepth,
                onValueChange = browserPreferences.treeFlattenDepth::set,
                values = TreeFlattenDepth.entries,
                valueToText = { AnnotatedString(it.displayName) },
                title = { Text(stringResource(R.string.pref_tree_flatten_depth_title)) },
                summary = {
                  Text(
                    stringResource(
                      R.string.pref_tree_flatten_depth_summary,
                      treeFlattenDepth.displayName,
                    ),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.ui_dual_pane_view),
                value = dualPaneForTablet,
                onValueChange = { browserPreferences.dualPaneForTablet.set(it) },
                title = {
                  Text(
                    text =
                      androidx.compose.ui.res.stringResource(
                        app.infinity.mpvz.R.string.ui_dual_pane_view,
                      ),
                  )
                },
                summary = {
                  Text(
                    text =
                      androidx.compose.ui.res.stringResource(
                        app.infinity.mpvz.R.string.ui_enable_dual_pane_layout_on_tablets_in_folder_view,
                      ),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val watchedThreshold by browserPreferences.watchedThreshold.collectAsState()
              val effectiveThreshold = watchedThreshold.coerceAtLeast(0)
              val thresholdDisplayValue = if (effectiveThreshold == 0) 0f else effectiveThreshold.toFloat()
              SliderPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_appearance_watched_threshold_title),
                value = thresholdDisplayValue,
                onValueChange = { browserPreferences.watchedThreshold.set(it.roundToInt()) },
                sliderValue = thresholdDisplayValue,
                onSliderValueChange = { browserPreferences.watchedThreshold.set(it.roundToInt()) },
                title = {
                  Text(
                    text = stringResource(id = R.string.pref_appearance_watched_threshold_title),
                  )
                },
                valueRange = 0f..100f,
                valueSteps = 20,
                summary = {
                  Text(
                    text =
                      if (effectiveThreshold == 0) {
                        stringResource(R.string.pref_appearance_watched_threshold_summary_infinite)
                      } else {
                        stringResource(
                          id = R.string.pref_appearance_watched_threshold_summary,
                          effectiveThreshold,
                        )
                      },
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val deleteFolderAllContents by browserPreferences.deleteFolderAllContents.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.ui_delete_folder_all_contents),
                value = deleteFolderAllContents,
                onValueChange = { browserPreferences.deleteFolderAllContents.set(it) },
                title = {
                  Text(
                    androidx.compose.ui.res.stringResource(
                      app.infinity.mpvz.R.string.ui_delete_folder_all_contents,
                    ),
                  )
                },
                summary = {
                  Text(
                    text =
                      if (deleteFolderAllContents) {
                        "Deletes entire folder (all files)"
                      } else {
                        "Only media files (audio/video) are deleted"
                      },
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )
            }
          }

          item {
            PreferenceSectionHeader(
              title = stringResource(id = R.string.pref_appearance_category_player),
            )
          }

          item {
            PreferenceCard {
              val showMediaBadges by preferences.showMediaBadges.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_appearance_media_badges_title),
                value = showMediaBadges,
                onValueChange = { preferences.showMediaBadges.set(it) },
                title = {
                  Text(text = stringResource(id = R.string.pref_appearance_media_badges_title))
                },
                summary = {
                  Text(
                    text = stringResource(id = R.string.pref_appearance_media_badges_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )
              PreferenceDivider()
              val videoBadgeStyle by preferences.videoBadgeStyle.collectAsState()
              ListPreference(
                value = AudioBadgeStyle.fromId(videoBadgeStyle),
                onValueChange = { preferences.videoBadgeStyle.set(it.id) },
                values = AudioBadgeStyle.entries.toList(),
                title = { Text(stringResource(R.string.pref_video_badge_style_title)) },
                summary = {
                  Text(
                    when (AudioBadgeStyle.fromId(videoBadgeStyle)) {
                      AudioBadgeStyle.Text -> stringResource(R.string.pref_audio_badge_style_text)
                      AudioBadgeStyle.GlassVibrant -> "Glass Vibrant"
                      AudioBadgeStyle.Neon -> "Neon"
                      AudioBadgeStyle.Solid -> "Solid"
                      AudioBadgeStyle.Frost -> "Frost"
                      AudioBadgeStyle.Liquid -> "Liquid Glass"
                      AudioBadgeStyle.Prism -> "Prism"
                      AudioBadgeStyle.NeonCinema -> "Neon Cinema"
                      AudioBadgeStyle.Goat -> "GOAT"
                      AudioBadgeStyle.Shamil -> "Shamil"
                      AudioBadgeStyle.ShamilSvg -> "Shamil SVG"
                      AudioBadgeStyle.Cyrusir -> "Cyrus"
                      AudioBadgeStyle.Blry12 -> "blry12"
                      AudioBadgeStyle.Iaemtary -> "IaemTary"
                      AudioBadgeStyle.Dustincos -> "Dustincos"
                      AudioBadgeStyle.Tea -> "Tea"
                      AudioBadgeStyle.Rayw -> "RayW"
                      AudioBadgeStyle.Gold -> "Gold"
                      AudioBadgeStyle.Sterzeck -> "Sterzeck"
                      AudioBadgeStyle.BorderedColoured -> "Bordered Coloured"
                      AudioBadgeStyle.FilledColoured -> "Filled Coloured"
                      AudioBadgeStyle.FrBlackWhite -> "Black & White"
                      AudioBadgeStyle.FrIconDark -> "Icon Dark"
                      AudioBadgeStyle.FrIconLight -> "Icon Light"
                      AudioBadgeStyle.FrLight -> "FR Light"
                      AudioBadgeStyle.FrMinimal -> "FR Minimal"
                      AudioBadgeStyle.FrNeonIcon -> "FR Neon Icon"
                      AudioBadgeStyle.FrSplit -> "FR Split"
                      AudioBadgeStyle.FrTextBlack -> "FR Text Black"
                      AudioBadgeStyle.FrTextWhite -> "FR Text White"
                    },
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
                valueToText = { AnnotatedString(it.name) },
              )
              PreferenceDivider()
              val autoScrollMediaBadges by preferences.autoScrollMediaBadges.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_appearance_auto_scroll_badges_title),
                value = autoScrollMediaBadges,
                onValueChange = { preferences.autoScrollMediaBadges.set(it) },
                title = {
                  Text(text = stringResource(id = R.string.pref_appearance_auto_scroll_badges_title))
                },
                summary = {
                  Text(
                    text = stringResource(id = R.string.pref_appearance_auto_scroll_badges_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )
            }
          }

          item {
            PreferenceSectionHeader(
              title = stringResource(id = R.string.pref_appearance_category_thumbnails),
            )
          }

          item {
            PreferenceCard {
              val showVideoThumbnails by browserPreferences.showVideoThumbnails.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_appearance_show_video_thumbnails_title),
                value = showVideoThumbnails,
                onValueChange = { browserPreferences.showVideoThumbnails.set(it) },
                title = {
                  Text(
                    text = stringResource(id = R.string.pref_appearance_show_video_thumbnails_title),
                  )
                },
                summary = {
                  Text(
                    text =
                      stringResource(
                        id = R.string.pref_appearance_show_video_thumbnails_summary,
                      ),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              ListPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_appearance_thumbnail_generation_title),
                value = thumbnailMode,
                onValueChange = { newMode ->
                  if (newMode != thumbnailMode) {
                    pendingThumbnailMode = newMode
                  }
                },
                values = ThumbnailMode.entries,
                valueToText = { AnnotatedString(it.displayName) },
                title = {
                  Text(
                    text = stringResource(id = R.string.pref_appearance_thumbnail_generation_title),
                  )
                },
                summary = {
                  Text(
                    text =
                      when (thumbnailMode) {
                        ThumbnailMode.FrameAtPosition ->
                          "${thumbnailMode.displayName} (${thumbnailFramePosition.roundToInt()}%)"
                        else -> thumbnailMode.displayName
                      },
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
                enabled = showVideoThumbnails,
              )

              PreferenceDivider()

              ListPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_appearance_thumbnail_quality_title),
                value = thumbnailQuality,
                onValueChange = { newQuality ->
                  if (newQuality != thumbnailQuality) {
                    scope.launch {
                      withContext(Dispatchers.IO) {
                        thumbnailRepository.clearThumbnailCache()
                      }
                      browserPreferences.thumbnailQuality.set(newQuality)
                    }
                  }
                },
                values = ThumbnailQuality.entries,
                valueToText = { AnnotatedString(it.displayName) },
                title = {
                  Text(
                    text = stringResource(id = R.string.pref_appearance_thumbnail_quality_title),
                  )
                },
                summary = {
                  Text(
                    text =
                      stringResource(
                        id = R.string.pref_appearance_thumbnail_quality_summary,
                        thumbnailQuality.maxSizePx,
                      ),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
                enabled = showVideoThumbnails,
              )

              if (thumbnailMode == ThumbnailMode.FrameAtPosition) {
                PreferenceDivider()

                SliderPreference(
                  value = thumbnailFramePosition,
                  onValueChange = { browserPreferences.thumbnailFramePosition.set(it) },
                  sliderValue = thumbnailFramePosition,
                  onSliderValueChange = { browserPreferences.thumbnailFramePosition.set(it) },
                  title = {
                    Text(
                      text = stringResource(id = R.string.pref_appearance_thumbnail_position_title),
                    )
                  },
                  valueRange = 0f..100f,
                  valueSteps = 99,
                  summary = {
                    Text(
                      text =
                        stringResource(
                          id = R.string.pref_appearance_thumbnail_position_summary,
                          thumbnailFramePosition.roundToInt(),
                        ),
                      color = MaterialTheme.colorScheme.outline,
                    )
                  },
                  enabled = showVideoThumbnails,
                )
              }

              PreferenceDivider()

              val tapThumbnailToSelect by gesturePreferences.tapThumbnailToSelect.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_gesture_tap_thumbnail_to_select_title),
                value = tapThumbnailToSelect,
                onValueChange = { gesturePreferences.tapThumbnailToSelect.set(it) },
                title = {
                  Text(
                    text = stringResource(id = R.string.pref_gesture_tap_thumbnail_to_select_title),
                  )
                },
                summary = {
                  Text(
                    text =
                      stringResource(
                        id = R.string.pref_gesture_tap_thumbnail_to_select_summary,
                      ),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
                enabled = showVideoThumbnails,
              )

              PreferenceDivider()

              val showNetworkThumbnails by preferences.showNetworkThumbnails.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_appearance_show_network_thumbnails_title),
                value = showNetworkThumbnails,
                onValueChange = { preferences.showNetworkThumbnails.set(it) },
                title = {
                  Text(
                    text =
                      stringResource(
                        id = R.string.pref_appearance_show_network_thumbnails_title,
                      ),
                  )
                },
                summary = {
                  Text(
                    text =
                      stringResource(
                        id = R.string.pref_appearance_show_network_thumbnails_summary,
                      ),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
                enabled = showVideoThumbnails,
              )
            }
          }

          item {
            PreferenceSectionHeader(
              title = stringResource(id = R.string.pref_appearance_category_navigation),
            )
          }

          item {
            PreferenceCard {
              val showHomeTab by preferences.showHomeTab.collectAsState()
              val showMusicTab by preferences.showMusicTab.collectAsState()
              val showJellyfinTab by preferences.showJellyfinTab.collectAsState()
              val showNavidromeTab by preferences.showNavidromeTab.collectAsState()
              val showAudiobooksTab by preferences.showAudiobooksTab.collectAsState()
              val showProfileTab by preferences.showProfileTab.collectAsState()

              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_nav_home_title),
                value = showHomeTab,
                onValueChange = preferences.showHomeTab::set,
                title = { Text(text = stringResource(id = R.string.pref_nav_home_title)) },
                summary = {
                  Text(
                    text = stringResource(id = R.string.pref_nav_home_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_nav_music_title),
                value = showMusicTab,
                onValueChange = preferences.showMusicTab::set,
                title = { Text(text = stringResource(id = R.string.pref_nav_music_title)) },
                summary = {
                  Text(
                    text = stringResource(id = R.string.pref_nav_music_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_nav_jellyfin_title),
                value = showJellyfinTab,
                onValueChange = preferences.showJellyfinTab::set,
                title = { Text(text = stringResource(id = R.string.pref_nav_jellyfin_title)) },
                summary = {
                  Text(
                    text = stringResource(id = R.string.pref_nav_jellyfin_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_nav_navidrome_title),
                value = showNavidromeTab,
                onValueChange = preferences.showNavidromeTab::set,
                title = { Text(text = stringResource(id = R.string.pref_nav_navidrome_title)) },
                summary = {
                  Text(
                    text = stringResource(id = R.string.pref_nav_navidrome_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_nav_audiobooks_title),
                value = showAudiobooksTab,
                onValueChange = preferences.showAudiobooksTab::set,
                title = { Text(text = stringResource(id = R.string.pref_nav_audiobooks_title)) },
                summary = {
                  Text(
                    text = stringResource(id = R.string.pref_nav_audiobooks_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_nav_profile_title),
                value = showProfileTab,
                onValueChange = preferences.showProfileTab::set,
                title = { Text(text = stringResource(id = R.string.pref_nav_profile_title)) },
                summary = {
                  Text(
                    text = stringResource(id = R.string.pref_nav_profile_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val autoShowJellyfinTab by preferences.autoShowJellyfinTab.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_nav_jellyfin_auto_title),
                value = autoShowJellyfinTab,
                onValueChange = preferences.autoShowJellyfinTab::set,
                title = { Text(text = stringResource(id = R.string.pref_nav_jellyfin_auto_title)) },
                summary = {
                  Text(
                    text = stringResource(id = R.string.pref_nav_jellyfin_auto_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val showQuickPlayFab by preferences.showQuickPlayFab.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_quick_play_fab_title),
                value = showQuickPlayFab,
                onValueChange = preferences.showQuickPlayFab::set,
                title = { Text(text = stringResource(id = R.string.pref_quick_play_fab_title)) },
                summary = {
                  Text(
                    text = stringResource(id = R.string.pref_quick_play_fab_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val quickPlayFabDirect by preferences.quickPlayFabDirect.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_quick_play_fab_direct_title),
                value = quickPlayFabDirect,
                onValueChange = preferences.quickPlayFabDirect::set,
                enabled = showQuickPlayFab,
                title = { Text(text = stringResource(id = R.string.pref_quick_play_fab_direct_title)) },
                summary = {
                  Text(
                    text = stringResource(id = R.string.pref_quick_play_fab_direct_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )
            }
          }

          // ── Animations ────────────────────────────────────────
          item {
            PreferenceSectionHeader(title = stringResource(R.string.pref_section_animations))
          }

          item {
            PreferenceCard {
              val controlsAnimStyle by playerPreferences.controlsAnimStyle.collectAsState()
              ListPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_anim_controls_style_title),
                value = controlsAnimStyle,
                onValueChange = playerPreferences.controlsAnimStyle::set,
                values = ControlsAnimationStyle.entries,
                valueToText = { AnnotatedString(it.displayName) },
                title = { Text(stringResource(R.string.pref_anim_controls_style_title)) },
                summary = {
                  Text(
                    controlsAnimStyle.displayName,
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val videoOpenAnim by playerPreferences.videoOpenAnimation.collectAsState()
              ListPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_anim_video_open_title),
                value = videoOpenAnim,
                onValueChange = playerPreferences.videoOpenAnimation::set,
                values = VideoOpenAnimation.entries,
                valueToText = { AnnotatedString(it.displayName) },
                title = { Text(stringResource(R.string.pref_anim_video_open_title)) },
                summary = {
                  Text(
                    videoOpenAnim.displayName,
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val appNavStyle by playerPreferences.appNavStyle.collectAsState()
              ListPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_anim_screen_nav_style_title),
                value = appNavStyle,
                onValueChange = playerPreferences.appNavStyle::set,
                values = NavigationAnimStyle.entries,
                valueToText = { AnnotatedString(it.displayName) },
                title = { Text(stringResource(R.string.pref_anim_screen_nav_style_title)) },
                summary = { Text(appNavStyle.displayName, color = MaterialTheme.colorScheme.outline) },
              )

              PreferenceDivider()

              val animSpeed by playerPreferences.animationSpeed.collectAsState()
              SliderPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_anim_speed_title),
                value = animSpeed,
                onValueChange = { playerPreferences.animationSpeed.set(it) },
                title = { Text(stringResource(R.string.pref_anim_speed_title)) },
                valueRange = 0.25f..2.5f,
                summary = {
                  val label =
                    when {
                      animSpeed < 0.6f ->
                        stringResource(
                          R.string.pref_anim_speed_very_fast,
                          animSpeed,
                        )
                      animSpeed < 0.9f -> stringResource(R.string.pref_anim_speed_fast, animSpeed)
                      animSpeed < 1.1f -> stringResource(R.string.pref_anim_speed_normal, animSpeed)
                      animSpeed < 1.6f -> stringResource(R.string.pref_anim_speed_slow, animSpeed)
                      else -> stringResource(R.string.pref_anim_speed_very_slow, animSpeed)
                    }
                  Text(label, color = MaterialTheme.colorScheme.outline)
                },
                onSliderValueChange = { playerPreferences.animationSpeed.set(it) },
                sliderValue = animSpeed,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun GlassCustomizationPreference(
  title: String,
  summary: String,
  value: Float,
  enabled: Boolean,
  maximum: Float = 2f,
  onValueChange: (Float) -> Unit,
) {
  val bounded = value.coerceIn(0f, maximum)
  SliderPreference(
    value = bounded, onValueChange = { onValueChange(it.coerceIn(0f, maximum)) },
    sliderValue = bounded, onSliderValueChange = {},
    title = { Text(title) }, summary = { app.infinity.mpvz.ui.components.SliderValueSummary("${(bounded * 100).toInt()}%", "0%", "${(maximum * 100).toInt()}%", summary) },
    valueRange = 0f..maximum, enabled = enabled,
  )
}

@Composable
private fun GlassLivePreview(enabled: Boolean, opacity: Float, highlight: Float, modifier: Modifier = Modifier) {
  val lens = enabled && app.infinity.mpvz.ui.theme.lens.LocalLensGlassEnabled.current
  if (lens) {
    LensGlassPreview(opacity, highlight, modifier)
    return
  }
  // Frosted fallback: the checkerboard stays in GlassSurface's source layer so the pane frosts it.
  GlassSurface(
    enabled = enabled,
    opacity = opacity,
    highlight = highlight,
    cornerRadius = 20.dp,
    modifier = modifier,
    backdrop = { GlassPreviewCheckerboard(Modifier.fillMaxSize()) },
  ) {
    GlassPreviewContent(Modifier.height(132.dp).fillMaxWidth().padding(16.dp))
  }
}

/** Two-colour checkerboard; straight edges make refraction, magnification and colour edges visible. */
@Composable
internal fun GlassPreviewCheckerboard(modifier: Modifier = Modifier) {
  Canvas(modifier) {
    val cell = GlassPreviewPolicy.CellDp.dp.toPx()
    val columns = kotlin.math.ceil(size.width / cell).toInt()
    val rows = kotlin.math.ceil(size.height / cell).toInt()
    drawRect(GlassPreviewPolicy.ColourB)
    for (r in 0 until rows) for (c in 0 until columns) {
      if (GlassPreviewPolicy.isColourA(r, c)) drawRect(
        GlassPreviewPolicy.ColourA,
        androidx.compose.ui.geometry.Offset(c * cell, r * cell),
        androidx.compose.ui.geometry.Size(cell, cell),
      )
    }
  }
}

@Composable
private fun GlassPreviewContent(modifier: Modifier) {
  Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(stringResource(R.string.pref_glass_preview), style = MaterialTheme.typography.titleSmall)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
      listOf("A", "B", "C").forEach { Text(it, Modifier.background(MaterialTheme.colorScheme.surface.copy(alpha = .42f), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 4.dp)) }
      Spacer(Modifier.weight(1f))
      var on by remember { mutableStateOf(true) }
      GlassSwitch(checked = on, onCheckedChange = { on = it })
    }
    var level by remember { mutableFloatStateOf(.65f) }
    GlassSlider(value = level, onValueChange = { level = it }, modifier = Modifier.fillMaxWidth())
  }
}

/**
 * Lens preview: the checkerboard is recorded as a SIBLING layer, and an inset glass card above it
 * refracts, magnifies and (optionally) colour-splits its edges with the live Liquid Glass settings.
 */
@Composable
private fun LensGlassPreview(opacity: Float, highlight: Float, modifier: Modifier) {
  val tuning = app.infinity.mpvz.ui.theme.LocalGlassCustomization.current
  val checker = com.kyant.backdrop.backdrops.rememberLayerBackdrop()
  val cardShape = RoundedCornerShape(GlassPreviewPolicy.CardRadiusDp.dp)
  val surface = MaterialTheme.colorScheme.surface
  val surfaceAlpha = GlassPreviewPolicy.surfaceAlpha(GlassSurfacePolicy.opacity(opacity))
  val rimAlpha = GlassSurfacePolicy.highlight(highlight).coerceIn(0f, 1f)
  Box(modifier.height(GlassPreviewPolicy.HeightDp.dp).clip(RoundedCornerShape(20.dp)).testTag("glass_preview_lens")) {
    GlassPreviewCheckerboard(Modifier.matchParentSize().layerBackdrop(checker))
    Box(
      Modifier
        .matchParentSize()
        .padding(GlassPreviewPolicy.InsetDp.dp)
        .drawBackdrop(
          backdrop = checker,
          shape = { cardShape },
          effects = {
            blur(GlassPreviewPolicy.blurDp(tuning.frost).dp.toPx())
            lens(
              refractionHeight = app.infinity.mpvz.ui.theme.lens.LensGlassPolicy.refractionHeightPx(
                GlassPreviewPolicy.RefractionHeightDp.dp.toPx(), GlassPreviewPolicy.CardRadiusDp.dp.toPx(), tuning.lensDepth),
              refractionAmount = app.infinity.mpvz.ui.theme.lens.LensGlassPolicy.refractionAmountPx(
                GlassPreviewPolicy.RefractionAmountDp.dp.toPx(), size.minDimension, tuning.lensRefraction),
              depthEffect = true,
              chromaticAberration = tuning.colourEdge,
            )
          },
          highlight = { com.kyant.backdrop.highlight.Highlight.Default.copy(alpha = rimAlpha) },
          onDrawSurface = { drawRect(surface.copy(alpha = surfaceAlpha)) },
        ),
    ) {
      GlassPreviewContent(Modifier.fillMaxSize().padding(14.dp))
    }
  }
}

/** Pure numbers for the live preview (unit-tested). */
internal object GlassPreviewPolicy {
  const val CellDp = 14f
  const val HeightDp = 176f
  const val InsetDp = 18f
  const val CardRadiusDp = 24f
  const val RefractionHeightDp = 18f
  const val RefractionAmountDp = 30f
  val ColourA = androidx.compose.ui.graphics.Color(0xFFE53935)
  val ColourB = androidx.compose.ui.graphics.Color(0xFF1E63D6)
  fun isColourA(row: Int, column: Int): Boolean = (row + column) % 2 == 0
  /** Frost setting (0..2) to a modest blur, so the checker edges stay visible through the lens. */
  fun blurDp(frost: Float): Float = (if (frost.isFinite()) frost else 1f).coerceIn(0f, 2f) * 1.5f
  /** The tint keeps text readable but never hides the checkerboard. */
  fun surfaceAlpha(opacity: Float): Float = ((if (opacity.isFinite()) opacity else .5f) * 0.35f).coerceIn(0.06f, 0.40f)
}
