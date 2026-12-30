/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.preferences

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.infinity.mpvz.R
import app.infinity.mpvz.preferences.AppearancePreferences
import app.infinity.mpvz.preferences.preference.collectAsState
import app.infinity.mpvz.presentation.Screen
import app.infinity.mpvz.ui.icons.Icon
import app.infinity.mpvz.ui.icons.Icons
import app.infinity.mpvz.ui.preferences.components.SettingsScaffold as Scaffold
import app.infinity.mpvz.ui.preferences.components.SettingsTopAppBar as TopAppBar
import app.infinity.mpvz.ui.preferences.components.SliderPreference
import app.infinity.mpvz.ui.preferences.components.SwitchPreference
import app.infinity.mpvz.ui.theme.GlassCustomization
import app.infinity.mpvz.ui.theme.GlassCustomizationPolicy
import app.infinity.mpvz.ui.theme.GlassDeviceSupport
import app.infinity.mpvz.ui.theme.GlassDeviceSupportText
import app.infinity.mpvz.ui.theme.GlassRimLightPolicy
import app.infinity.mpvz.ui.theme.GlassSurfacePolicy
import app.infinity.mpvz.ui.theme.LocalGlassCustomization
import app.infinity.mpvz.ui.theme.RuntimeShaderSupport
import app.infinity.mpvz.ui.theme.BetterGlassProfile
import app.infinity.mpvz.ui.theme.lens.LocalLensGlassEnabled
import app.infinity.mpvz.ui.utils.LocalBackStack
import app.infinity.mpvz.ui.utils.LocalShowSettingsBackArrow
import app.infinity.mpvz.ui.utils.popSafely
import kotlinx.serialization.Serializable
import me.zhanghai.compose.preference.ProvidePreferenceLocals
import org.koin.compose.koinInject

/** Test tag of the pinned live preview in the Liquid glass screen. */
internal const val GlassPreviewPinnedTag = "glass_preview_pinned"

/**
 * Liquid glass settings. The preview is pinned above the options and only the settings scroll,
 * so every change is visible on the glass while the slider that drives it is being dragged.
 */
@Serializable
object GlassPreferencesScreen : Screen {
  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  override fun Content() {
    val preferences = koinInject<AppearancePreferences>()
    val backstack = LocalBackStack.current
    val glassContext = LocalContext.current
    val liquidGlassSurfaces by preferences.liquidGlassSurfaces.collectAsState()
    val frostedFastGlass by preferences.frostedFastGlass.collectAsState()
    val glassOpacity by preferences.glassSurfaceOpacity.collectAsState()
    val glassHighlight by preferences.glassSurfaceHighlight.collectAsState()
    // Values a slider is currently dragging, so the preview follows the thumb before release.
    val glassDrags = remember { mutableStateMapOf<String, Float>() }
    Scaffold(
      topBar = {
        TopAppBar(
          title = {
            Text(
              text = stringResource(R.string.settings_appearance_liquid_glass),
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
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
          // The preview and the settings each take at most half of the window, so a short
          // landscape window still leaves the controls usable; the preview is clipped to its
          // box rather than pushing the list off screen.
          Box(modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).clipToBounds()) {
            // The preview reads these values directly instead of the theme's snapshot, so a
            // slider drag is visible on the glass in the same frame as the preference change.
            val previewCustomization = previewGlassCustomization(glassDrags)
            androidx.compose.runtime.CompositionLocalProvider(LocalGlassCustomization provides previewCustomization) {
              GlassLivePreview(
                enabled = liquidGlassSurfaces,
                opacity = glassOpacity,
                highlight = glassHighlight,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag(GlassPreviewPinnedTag),
              )
            }
          }
          LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            // The list owns all the space the preview leaves, and this keeps the last card's
            // bottom edge clear of the window inset instead of clipping it at the list edge.
            contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
          ) {
            item {
              PreferenceSectionHeader(
                title = stringResource(R.string.settings_appearance_liquid_glass),
                modifier = Modifier.settingsSearchTarget(R.string.settings_appearance_liquid_glass),
              )
            }
            item {
              PreferenceCard {
                val glassVerdict = remember(glassContext, liquidGlassSurfaces) {
                  GlassDeviceSupport.verdict(glassContext)
                }
                SwitchPreference(
                  value = liquidGlassSurfaces && !glassVerdict.hard,
                  onValueChange = { on ->
                    // Switching it back on after a recorded glass crash is the user's retry.
                    if (on) GlassDeviceSupport.clearCrashRecord(glassContext)
                    preferences.liquidGlassSurfaces.set(on)
                  },
                  title = { Text(stringResource(R.string.settings_appearance_liquid_glass)) },
                  summary = {
                    val engineText =
                      if (liquidGlassSurfaces && frostedFastGlass) {
                        stringResource(R.string.pref_glass_status_frosted_fast)
                      } else if (liquidGlassSurfaces && LocalLensGlassEnabled.current) {
                        stringResource(R.string.pref_glass_status_lens)
                      } else if (liquidGlassSurfaces) {
                        stringResource(R.string.pref_glass_status_frost)
                      } else {
                        GlassDeviceSupportText.summary(glassVerdict)
                      }
                    Text(engineText)
                  },
                  enabled = !glassVerdict.hard,
                )
                SwitchPreference(
                  value = frostedFastGlass,
                  onValueChange = preferences.frostedFastGlass::set,
                  title = { Text(stringResource(R.string.pref_glass_frosted_fast)) },
                  summary = { Text(stringResource(R.string.pref_glass_frosted_fast_summary)) },
                  enabled = liquidGlassSurfaces && !glassVerdict.hard,
                )
                PreferenceDivider()
                val lensSlidersEnabled = liquidGlassSurfaces && !frostedFastGlass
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
                  value = GlassCustomizationPolicy.strength(glassDrags["frost"] ?: frostStrength),
                  enabled = liquidGlassSurfaces,
                  onValueChange = { glassDrags.remove("frost"); preferences.glassFrostStrength.set(it) },
                  onSliderValueChange = { glassDrags["frost"] = it },
                )
                GlassCustomizationPreference(
                  title = stringResource(R.string.settings_appearance_refraction_strength), summary = stringResource(R.string.settings_appearance_refraction_strength_summary),
                  value = GlassCustomizationPolicy.strength(glassDrags["refraction"] ?: refractionStrength),
                  enabled = liquidGlassSurfaces && (!frostedFastGlass || RuntimeShaderSupport.available()),
                  onValueChange = { glassDrags.remove("refraction"); preferences.glassRefractionStrength.set(it) },
                  onSliderValueChange = { glassDrags["refraction"] = it },
                )
                GlassCustomizationPreference(
                  title = stringResource(R.string.settings_appearance_glass_depth), summary = stringResource(R.string.settings_appearance_glass_depth_summary),
                  value = GlassCustomizationPolicy.strength(glassDrags["depth"] ?: depthStrength),
                  enabled = liquidGlassSurfaces,
                  onValueChange = { glassDrags.remove("depth"); preferences.glassDepthStrength.set(it) },
                  onSliderValueChange = { glassDrags["depth"] = it },
                )
                GlassCustomizationPreference(
                  title = stringResource(R.string.pref_glass_lens_refraction), summary = stringResource(R.string.pref_glass_lens_refraction_summary),
                  value = glassDrags["lens_refraction"] ?: lensRefraction, enabled = lensSlidersEnabled,
                  onValueChange = { glassDrags.remove("lens_refraction"); preferences.lensRefraction.set(it) },
                  onSliderValueChange = { glassDrags["lens_refraction"] = it },
                )
                GlassCustomizationPreference(
                  title = stringResource(R.string.pref_glass_lens_depth), summary = stringResource(R.string.pref_glass_lens_depth_summary),
                  value = glassDrags["lens_depth"] ?: lensDepth, enabled = lensSlidersEnabled,
                  onValueChange = { glassDrags.remove("lens_depth"); preferences.lensDepth.set(it) },
                  onSliderValueChange = { glassDrags["lens_depth"] = it },
                )
                SwitchPreference(value = colourEdge, onValueChange = preferences.colourEdge::set,
                  title = { Text(stringResource(R.string.pref_glass_colour_edge)) },
                  summary = { Text(stringResource(R.string.pref_glass_colour_edge_summary)) }, enabled = lensSlidersEnabled)
                GlassCustomizationPreference(
                  title = stringResource(R.string.settings_appearance_glass_motion), summary = stringResource(R.string.settings_appearance_glass_motion_summary),
                  value = GlassCustomizationPolicy.motion(glassDrags["motion"] ?: motionIntensity), maximum = 1f,
                  enabled = liquidGlassSurfaces,
                  onValueChange = { glassDrags.remove("motion"); preferences.glassMotionIntensity.set(it) },
                  onSliderValueChange = { glassDrags["motion"] = it },
                )
                SliderPreference(value = glassRimStrength, onValueChange = { glassDrags.remove("rim_strength"); preferences.glassRimStrength.set(it) },
                  sliderValue = glassRimStrength, onSliderValueChange = { glassDrags["rim_strength"] = it }, title = { Text(stringResource(R.string.pref_glass_rim_strength)) },
                  summary = { Text(stringResource(R.string.pref_glass_rim_strength_summary)) }, valueRange = 0f..2f, enabled = liquidGlassSurfaces)
                SliderPreference(value = glassRimWidth, onValueChange = { glassDrags.remove("rim_width"); preferences.glassRimWidth.set(it) },
                  sliderValue = glassRimWidth, onSliderValueChange = { glassDrags["rim_width"] = it }, title = { Text(stringResource(R.string.pref_glass_rim_width)) },
                  summary = { Text(stringResource(R.string.pref_glass_rim_width_summary)) }, valueRange = 0.5f..3f, enabled = liquidGlassSurfaces)
                SliderPreference(value = glassRimSoftness, onValueChange = { glassDrags.remove("rim_softness"); preferences.glassRimSoftness.set(it) },
                  sliderValue = glassRimSoftness, onSliderValueChange = { glassDrags["rim_softness"] = it }, title = { Text(stringResource(R.string.pref_glass_rim_softness)) },
                  summary = { Text(stringResource(R.string.pref_glass_rim_softness_summary)) }, valueRange = 0f..1f, enabled = liquidGlassSurfaces)
                SliderPreference(
                  value = GlassSurfacePolicy.opacity(glassOpacity),
                  onValueChange = { glassDrags.remove("opacity"); preferences.glassSurfaceOpacity.set(GlassSurfacePolicy.opacity(it)) },
                  sliderValue = GlassSurfacePolicy.opacity(glassOpacity),
                  onSliderValueChange = { glassDrags["opacity"] = it },
                  title = { Text(stringResource(R.string.settings_appearance_surface_opacity)) },
                  summary = { app.infinity.mpvz.ui.components.SliderValueSummary("${(GlassSurfacePolicy.opacity(glassDrags["opacity"] ?: glassOpacity) * 100).toInt()}%",
                    "${(GlassSurfacePolicy.MinOpacity * 100).toInt()}%", "${(GlassSurfacePolicy.MaxOpacity * 100).toInt()}%", stringResource(R.string.pref_glass_opacity_summary)) },
                  valueRange = GlassSurfacePolicy.MinOpacity..GlassSurfacePolicy.MaxOpacity,
                  enabled = liquidGlassSurfaces,
                )
                SliderPreference(
                  value = GlassSurfacePolicy.highlight(glassHighlight),
                  onValueChange = { glassDrags.remove("highlight"); preferences.glassSurfaceHighlight.set(GlassSurfacePolicy.highlight(it)) },
                  sliderValue = GlassSurfacePolicy.highlight(glassHighlight),
                  onSliderValueChange = { glassDrags["highlight"] = it },
                  title = { Text(stringResource(R.string.settings_appearance_highlight_strength)) },
                  summary = { app.infinity.mpvz.ui.components.SliderValueSummary("${(GlassSurfacePolicy.highlight(glassDrags["highlight"] ?: glassHighlight) * 100).toInt()}%",
                    "${(GlassSurfacePolicy.MinHighlight * 100).toInt()}%", "${(GlassSurfacePolicy.MaxHighlight * 100).toInt()}%", stringResource(R.string.pref_glass_highlight_summary)) },
                  valueRange = GlassSurfacePolicy.MinHighlight..GlassSurfacePolicy.MaxHighlight,
                  enabled = liquidGlassSurfaces,
                )
              }
            }
          }
        }
      }
    }
  }

  /** The preview's glass values, straight from the preferences the sliders below write, with any
   *  value a slider is currently dragging taking precedence (the app theme snapshot lags a drag
   *  until release). Lens strengths combine with the global ones exactly as the theme does. */
  @Composable
  private fun previewGlassCustomization(drags: Map<String, Float>): GlassCustomization {
    val preferences = koinInject<AppearancePreferences>()
    val frost by preferences.glassFrostStrength.collectAsState()
    val refraction by preferences.glassRefractionStrength.collectAsState()
    val depth by preferences.glassDepthStrength.collectAsState()
    val motion by preferences.glassMotionIntensity.collectAsState()
    val rimStrength by preferences.glassRimStrength.collectAsState()
    val rimWidth by preferences.glassRimWidth.collectAsState()
    val rimSoftness by preferences.glassRimSoftness.collectAsState()
    val lensRefraction by preferences.lensRefraction.collectAsState()
    val lensDepth by preferences.lensDepth.collectAsState()
    val colourEdge by preferences.colourEdge.collectAsState()
    val liquidGlassSurfaces by preferences.liquidGlassSurfaces.collectAsState()
    val frostedFastGlass by preferences.frostedFastGlass.collectAsState()
    BetterGlassProfile.updateRuntime(
      active = liquidGlassSurfaces && !frostedFastGlass,
      density = LocalDensity.current.density,
    )
    val opacity by preferences.glassSurfaceOpacity.collectAsState()
    val highlight by preferences.glassSurfaceHighlight.collectAsState()
    val glassRefraction = drags["refraction"] ?: refraction
    val glassDepth = drags["depth"] ?: depth
    return GlassCustomization(
      frost = GlassCustomizationPolicy.strength(drags["frost"] ?: frost),
      refraction = GlassCustomizationPolicy.strength(glassRefraction),
      depth = GlassCustomizationPolicy.strength(glassDepth),
      motion = GlassCustomizationPolicy.motion(drags["motion"] ?: motion),
      opacity = GlassSurfacePolicy.opacity(drags["opacity"] ?: opacity),
      highlight = GlassSurfacePolicy.highlight(drags["highlight"] ?: highlight),
      rimStrength = GlassRimLightPolicy.strength(drags["rim_strength"] ?: rimStrength),
      rimWidthDp = GlassRimLightPolicy.widthDp(drags["rim_width"] ?: rimWidth),
      rimSoftness = GlassRimLightPolicy.softness(drags["rim_softness"] ?: rimSoftness),
      lensRefraction = glassRefraction.coerceIn(0f, 2f) * (drags["lens_refraction"] ?: lensRefraction).coerceIn(0f, 2f),
      lensDepth = glassDepth.coerceIn(0f, 2f) * (drags["lens_depth"] ?: lensDepth).coerceIn(0f, 2f),
      colourEdge = colourEdge,
      betterOptics = liquidGlassSurfaces && !frostedFastGlass,
      frostedFast = frostedFastGlass,
    )
  }
}
