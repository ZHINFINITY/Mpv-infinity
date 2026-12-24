/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.preferences

import app.infinity.mpvz.ui.components.GlassOptionSheet
import app.infinity.mpvz.ui.preferences.components.settingsGlassContainerColor

import app.infinity.mpvz.ui.preferences.components.settingsGlassSurface

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import app.infinity.mpvz.ui.preferences.components.SettingsScaffold as Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import app.infinity.mpvz.ui.preferences.components.SettingsTopAppBar as TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import app.infinity.mpvz.R
import app.infinity.mpvz.preferences.AdvancedPreferences
import app.infinity.mpvz.preferences.AudioPreferences
import app.infinity.mpvz.preferences.IntroSegmentProvider
import app.infinity.mpvz.preferences.PlayerPreferences
import app.infinity.mpvz.preferences.preference.collectAsState
import app.infinity.mpvz.domain.playbackstate.repository.PlaybackStateRepository
import app.infinity.mpvz.presentation.Screen
import app.infinity.mpvz.ui.icons.Icon
import app.infinity.mpvz.ui.icons.Icons
import app.infinity.mpvz.ui.player.NotificationStyle
import app.infinity.mpvz.ui.player.PlayerOrientation
import app.infinity.mpvz.ui.player.screenshot.ScreenshotFormat
import app.infinity.mpvz.ui.preferences.components.SwitchPreference
import app.infinity.mpvz.ui.utils.LocalBackStack
import app.infinity.mpvz.ui.utils.LocalShowSettingsBackArrow
import app.infinity.mpvz.ui.utils.currentMpvConfigOverrideOptions
import app.infinity.mpvz.ui.utils.popSafely
import kotlinx.serialization.Serializable
import app.infinity.mpvz.ui.preferences.components.ListPreference
import app.infinity.mpvz.ui.preferences.components.Preference
import me.zhanghai.compose.preference.ProvidePreferenceLocals
import app.infinity.mpvz.ui.preferences.components.SliderPreference
import app.infinity.mpvz.ui.preferences.components.TextFieldPreference
import org.koin.compose.koinInject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Serializable
object PlayerPreferencesScreen : Screen {
  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  override fun Content() {
    val backstack = LocalBackStack.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val preferences = koinInject<PlayerPreferences>()
    val playbackStateRepository = koinInject<PlaybackStateRepository>()
    val scope = rememberCoroutineScope()
    val configOwnedOptions = currentMpvConfigOverrideOptions()
    val audioPreferences = koinInject<AudioPreferences>()
    val advancedPreferences = koinInject<AdvancedPreferences>()
    val notificationPermissionLauncher =
      rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
      ) { _ -> }
    var showTemplateDialog by remember { mutableStateOf(false) }
    var templateDraft by remember { mutableStateOf("") }
    var showVideoMiniPlayerDependencyDialog by remember { mutableStateOf(false) }
    val screenshotFolderUri by preferences.screenshotFolderUri.collectAsState()
    val screenshotFolderTreeName by produceState<String?>(initialValue = null, key1 = screenshotFolderUri) {
      value = null
      if (screenshotFolderUri.isNotBlank()) {
        val lookupContext = context.applicationContext ?: context
        value =
          withContext(Dispatchers.IO) {
            runCatching {
              DocumentFile.fromTreeUri(lookupContext, Uri.parse(screenshotFolderUri))?.name
            }.getOrNull()
          }
      }
    }
    val screenshotFolderPicker = rememberLauncherForActivityResult(
      ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
      if (uri != null) {
        runCatching {
          context.contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
          )
        }
        preferences.screenshotFolderUri.set(uri.toString())
      }
    }
    Scaffold(
      topBar = {
        TopAppBar(
          title = {
            Text(
              text = stringResource(id = R.string.pref_player),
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
          rememberSettingsSearchList(PlayerPreferencesScreen, MaterialTheme.colorScheme.primary)
        LazyColumn(
          state = settingsListState,
          modifier =
            Modifier
              .fillMaxSize()
              .padding(padding)
              .then(settingsHighlight),
        ) {
          // ── General ───────────────────────────────────────────────────────
          item {
            PreferenceSectionHeader(
              title = stringResource(R.string.pref_section_general),
              modifier = Modifier.settingsSearchTarget(R.string.pref_player),
            )
          }
          item {
            PreferenceCard {
              val orientation by preferences.orientation.collectAsState()
              ListPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_player_orientation),
                value = orientation,
                onValueChange = preferences.orientation::set,
                values = PlayerOrientation.entries,
                valueToText = { AnnotatedString(resources.getString(it.titleRes)) },
                title = { Text(stringResource(R.string.pref_player_orientation)) },
                summary = { Text(stringResource(orientation.titleRes), color = MaterialTheme.colorScheme.outline) },
              )

              PreferenceDivider()

              val savePositionOnQuit by preferences.savePositionOnQuit.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_player_save_position_on_quit),
                value = savePositionOnQuit,
                onValueChange = preferences.savePositionOnQuit::set,
                title = { Text(stringResource(R.string.pref_player_save_position_on_quit)) },
              )

              PreferenceDivider()

              val rememberVideoAspectPerVideo by preferences.rememberVideoAspectPerVideo.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_player_remember_video_aspect_per_video_title),
                value = rememberVideoAspectPerVideo,
                onValueChange = { enabled ->
                  if (enabled) {
                    // Older builds persisted the global aspect into every video record. Clear
                    // only those aspect fields so stale Crop/Stretch values cannot reappear after
                    // the new per-video setting is enabled; positions and subtitle state remain.
                    scope.launch {
                      playbackStateRepository.resetAllVideoAspectSettings()
                      preferences.videoAspectStateMigrationVersion.set(2)
                    }
                  }
                  preferences.rememberVideoAspectPerVideo.set(enabled)
                },
                title = { Text(stringResource(R.string.pref_player_remember_video_aspect_per_video_title)) },
                summary = {
                  Text(
                    stringResource(R.string.pref_player_remember_video_aspect_per_video_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val closeAfterEndOfVideo by preferences.closeAfterReachingEndOfVideo.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_player_close_after_eof),
                value = closeAfterEndOfVideo,
                onValueChange = preferences.closeAfterReachingEndOfVideo::set,
                title = { Text(stringResource(R.string.pref_player_close_after_eof)) },
              )

              PreferenceDivider()

              val videoBackgroundPlayback by audioPreferences.backgroundPlayback.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_video_background_playback_title),
                value = videoBackgroundPlayback,
                onValueChange = { enabled ->
                  audioPreferences.backgroundPlayback.set(enabled)
                  if (!enabled) {
                    preferences.enableVideoMiniPlayer.set(false)
                    showVideoMiniPlayerDependencyDialog = false
                  }
                  if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
                  ) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                  }
                },
                title = { Text(stringResource(R.string.pref_video_background_playback_title)) },
                summary = {
                  Text(
                    stringResource(R.string.pref_video_background_playback_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val notificationStyle by advancedPreferences.notificationStyle.collectAsState()
              val supportedNotificationStyles =
                remember {
                  NotificationStyle.entries.filter { it.isSupportedOn(Build.VERSION.SDK_INT) }
                }
              val selectedNotificationStyle =
                notificationStyle.takeIf { it.isSupportedOn(Build.VERSION.SDK_INT) }
                  ?: NotificationStyle.Media
              ListPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_advanced_notification_style),
                value = selectedNotificationStyle,
                onValueChange = advancedPreferences.notificationStyle::set,
                values = supportedNotificationStyles,
                valueToText = { AnnotatedString(it.displayName) },
                title = { Text(text = stringResource(R.string.pref_advanced_notification_style)) },
                summary = {
                  Text(
                    text = selectedNotificationStyle.displayName,
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val autoplayNextVideo by preferences.autoplayNextVideo.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_autoplay_next_video_title),
                value = autoplayNextVideo,
                onValueChange = preferences.autoplayNextVideo::set,
                title = { Text(stringResource(R.string.pref_autoplay_next_video_title)) },
                summary = {
                  Text(
                    if (autoplayNextVideo) {
                      stringResource(R.string.pref_autoplay_next_video_summary)
                    } else {
                      stringResource(R.string.pref_autoplay_next_video_summary_disabled)
                    },
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val autoplayNextAudio by preferences.autoplayNextAudio.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_autoplay_next_audio_title),
                value = autoplayNextAudio,
                onValueChange = preferences.autoplayNextAudio::set,
                title = { Text(stringResource(R.string.pref_autoplay_next_audio_title)) },
                summary = {
                  Text(
                    if (autoplayNextAudio) {
                      stringResource(R.string.pref_autoplay_next_audio_summary)
                    } else {
                      stringResource(R.string.pref_autoplay_next_audio_summary_disabled)
                    },
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val playlistMode by preferences.playlistMode.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_playlist_mode_title),
                value = playlistMode,
                onValueChange = preferences.playlistMode::set,
                title = { Text(stringResource(R.string.pref_playlist_mode_title)) },
                summary = {
                  Text(
                    if (playlistMode) {
                      stringResource(R.string.pref_playlist_mode_summary)
                    } else {
                      stringResource(R.string.pref_playlist_mode_summary_disabled)
                    },
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val openRadioM3uInMusic by preferences.openRadioM3uInMusic.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_open_radio_m3u_in_music_title),
                value = openRadioM3uInMusic,
                onValueChange = preferences.openRadioM3uInMusic::set,
                title = { Text(stringResource(R.string.pref_open_radio_m3u_in_music_title)) },
                summary = { Text(stringResource(R.string.pref_open_radio_m3u_in_music_summary), color = MaterialTheme.colorScheme.outline) },
              )

              PreferenceDivider()

              val rememberBrightness by preferences.rememberBrightness.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_player_remember_brightness),
                value = rememberBrightness,
                onValueChange = preferences.rememberBrightness::set,
                title = { Text(stringResource(R.string.pref_player_remember_brightness)) },
              )

              PreferenceDivider()

              val autoPiPOnNavigation by preferences.autoPiPOnNavigation.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_auto_pip_title),
                value = autoPiPOnNavigation,
                onValueChange = preferences.autoPiPOnNavigation::set,
                title = { Text(stringResource(R.string.pref_auto_pip_title)) },
                summary = {
                  Text(
                    stringResource(R.string.pref_auto_pip_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val pipOnHomeGestureOnly by preferences.pipOnHomeGestureOnly.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_auto_pip_home_only_title),
                value = pipOnHomeGestureOnly,
                onValueChange = preferences.pipOnHomeGestureOnly::set,
                enabled = autoPiPOnNavigation,
                title = { Text(stringResource(R.string.pref_auto_pip_home_only_title)) },
                summary = {
                  Text(
                    stringResource(R.string.pref_auto_pip_home_only_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val enableVideoMiniPlayer by preferences.enableVideoMiniPlayer.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_enable_video_mini_player_title),
                value = enableVideoMiniPlayer,
                onValueChange = { enabled ->
                  when {
                    !enabled -> preferences.enableVideoMiniPlayer.set(false)
                    videoBackgroundPlayback -> preferences.enableVideoMiniPlayer.set(true)
                    else -> {
                      preferences.enableVideoMiniPlayer.set(false)
                      showVideoMiniPlayerDependencyDialog = true
                    }
                  }
                },
                title = { Text(stringResource(R.string.pref_enable_video_mini_player_title)) },
                summary = {
                  Text(
                    stringResource(R.string.pref_enable_video_mini_player_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val keepScreenOnWhenPaused by preferences.keepScreenOnWhenPaused.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_player_keep_screen_on_when_paused_title),
                value = keepScreenOnWhenPaused,
                onValueChange = preferences.keepScreenOnWhenPaused::set,
                title = { Text(stringResource(R.string.pref_player_keep_screen_on_when_paused_title)) },
                summary = {
                  Text(
                    if (keepScreenOnWhenPaused) {
                      stringResource(R.string.pref_player_keep_screen_on_when_paused_summary)
                    } else {
                      stringResource(R.string.pref_player_keep_screen_on_when_paused_summary_disabled)
                    },
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val autoplayAfterScreenUnlock by preferences.autoplayAfterScreenUnlock.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_player_autoplay_after_screen_unlock_title),
                value = autoplayAfterScreenUnlock,
                onValueChange = preferences.autoplayAfterScreenUnlock::set,
                title = { Text(stringResource(R.string.pref_player_autoplay_after_screen_unlock_title)) },
                summary = {
                  Text(
                    if (autoplayAfterScreenUnlock) {
                      stringResource(R.string.pref_player_autoplay_after_screen_unlock_summary)
                    } else {
                      stringResource(R.string.pref_player_autoplay_after_screen_unlock_summary_disabled)
                    },
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val enableMediaInfoIntent by preferences.enableMediaInfoIntent.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.ui_show_media_info_in_chooser),
                value = enableMediaInfoIntent,
                onValueChange = { enabled ->
                  preferences.enableMediaInfoIntent.set(enabled)
                  val componentName = ComponentName(context, "app.infinity.mpvz.ui.mediainfo.MediaInfoActivityAlias")
                  val newState =
                    if (enabled) {
                      PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    } else {
                      PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    }
                  try {
                    context.packageManager.setComponentEnabledSetting(
                      componentName,
                      newState,
                      PackageManager.DONT_KILL_APP,
                    )
                  } catch (e: Exception) {
                    android.util.Log.e("PlayerPreferencesScreen", "Failed to set alias state", e)
                  }
                },
                title = {
                  Text(
                    androidx.compose.ui.res
                      .stringResource(app.infinity.mpvz.R.string.ui_show_media_info_in_chooser),
                  )
                },
                summary = {
                  Text(
                    androidx.compose.ui.res
                      .stringResource(app.infinity.mpvz.R.string.ui_show_media_info_in_system),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val enableWebStreamLinkIntents by preferences.enableWebStreamLinkIntents.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_player_web_stream_links_title),
                value = enableWebStreamLinkIntents,
                onValueChange = { enabled ->
                  preferences.enableWebStreamLinkIntents.set(enabled)
                  val componentName = ComponentName(context, "app.infinity.mpvz.ui.player.WebStreamLinksActivityAlias")
                  val newState =
                    if (enabled) {
                      PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    } else {
                      PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    }
                  try {
                    context.packageManager.setComponentEnabledSetting(
                      componentName,
                      newState,
                      PackageManager.DONT_KILL_APP,
                    )
                  } catch (e: Exception) {
                    android.util.Log.e("PlayerPreferencesScreen", "Failed to set alias state", e)
                  }
                },
                title = { Text(stringResource(R.string.pref_player_web_stream_links_title)) },
                summary = {
                  Text(
                    stringResource(R.string.pref_player_web_stream_links_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )
            }
          }

          // ── Seeking ───────────────────────────────────────────────────────
          item { PreferenceSectionHeader(title = stringResource(R.string.pref_player_seeking_title)) }
          item {
            PreferenceCard {
              val showDoubleTapOvals by preferences.showDoubleTapOvals.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.show_splash_ovals_on_double_tap_to_seek),
                value = showDoubleTapOvals,
                onValueChange = preferences.showDoubleTapOvals::set,
                title = { Text(stringResource(R.string.show_splash_ovals_on_double_tap_to_seek)) },
              )

              PreferenceDivider()

              val showSeekTimeWhileSeeking by preferences.showSeekTimeWhileSeeking.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.show_time_on_double_tap_to_seek),
                value = showSeekTimeWhileSeeking,
                onValueChange = preferences.showSeekTimeWhileSeeking::set,
                title = { Text(stringResource(R.string.show_time_on_double_tap_to_seek)) },
              )

              PreferenceDivider()

              val showBufferedRange by preferences.showBufferedRange.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_player_show_buffered_range_title),
                value = showBufferedRange,
                onValueChange = preferences.showBufferedRange::set,
                title = { Text(stringResource(R.string.pref_player_show_buffered_range_title)) },
                summary = {
                  Text(
                    stringResource(R.string.pref_player_show_buffered_range_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val showChapterIndicators by preferences.showChapterIndicators.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_player_show_chapter_indicators_title),
                value = showChapterIndicators,
                onValueChange = preferences.showChapterIndicators::set,
                title = { Text(stringResource(R.string.pref_player_show_chapter_indicators_title)) },
                summary = {
                  Text(
                    stringResource(R.string.pref_player_show_chapter_indicators_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val usePreciseSeeking by preferences.usePreciseSeeking.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_player_use_precise_seeking),
                value = usePreciseSeeking,
                enabled = setOf("hr-seek", "hr-seek-framedrop").none(configOwnedOptions::contains),
                onValueChange = preferences.usePreciseSeeking::set,
                title = { Text(stringResource(R.string.pref_player_use_precise_seeking)) },
              )

              PreferenceDivider()

              val customSkipDuration by preferences.customSkipDuration.collectAsState()
              SliderPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_player_custom_skip_duration_title),
                value = customSkipDuration.toFloat(),
                onValueChange = { preferences.customSkipDuration.set(it.roundToInt()) },
                title = { Text(stringResource(R.string.pref_player_custom_skip_duration_title)) },
                valueRange = 5f..180f,
                summary = {
                  Text(
                    "${stringResource(R.string.pref_player_custom_skip_duration_summary)} ($customSkipDuration s)",
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
                onSliderValueChange = { preferences.customSkipDuration.set(it.roundToInt()) },
                sliderValue = customSkipDuration.toFloat(),
              )

              PreferenceDivider()

              val enableIntroDb by preferences.enableIntroDb.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_online_skip_markers_title),
                value = enableIntroDb,
                onValueChange = preferences.enableIntroDb::set,
                title = { Text(stringResource(R.string.pref_online_skip_markers_title)) },
                summary = {
                  Text(
                    stringResource(R.string.pref_online_skip_markers_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              if (enableIntroDb) {
                PreferenceDivider()

                val introSegmentProvider by preferences.introSegmentProvider.collectAsState()
                ListPreference(
                  modifier = Modifier.settingsSearchTarget(R.string.pref_marker_provider_title),
                  value = introSegmentProvider,
                  onValueChange = preferences.introSegmentProvider::set,
                  values = IntroSegmentProvider.entries,
                  valueToText = { AnnotatedString(it.displayName) },
                  title = { Text(stringResource(R.string.pref_marker_provider_title)) },
                  summary = {
                    Text(
                      stringResource(R.string.pref_marker_provider_summary),
                      color = MaterialTheme.colorScheme.outline,
                    )
                  },
                )
              }

              PreferenceDivider()

              val detectFromChapters by preferences.detectIntroOutroFromChapters.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_chapter_detect_title),
                value = detectFromChapters,
                onValueChange = preferences.detectIntroOutroFromChapters::set,
                title = { Text(stringResource(R.string.pref_chapter_detect_title)) },
                summary = {
                  Text(
                    stringResource(R.string.pref_chapter_detect_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              if (detectFromChapters) {
                PreferenceDivider()

                val customIntroKeywordsEnabled by preferences.customIntroKeywordsEnabled.collectAsState()
                SwitchPreference(
                  value = customIntroKeywordsEnabled,
                  onValueChange = preferences.customIntroKeywordsEnabled::set,
                  title = { Text(stringResource(R.string.pref_custom_intro_keywords_enabled)) },
                  summary = {
                    Text(
                      stringResource(R.string.pref_custom_intro_keywords_summary),
                      color = MaterialTheme.colorScheme.outline,
                    )
                  },
                )

                if (customIntroKeywordsEnabled) {
                  PreferenceDivider()

                  val customIntroKeywords by preferences.customIntroKeywords.collectAsState()
                  TextFieldPreference(
                    value = customIntroKeywords,
                    onValueChange = preferences.customIntroKeywords::set,
                    textToValue = { it },
                    title = { Text(stringResource(R.string.pref_custom_intro_keywords_title)) },
                    summary = {
                      Text(
                        customIntroKeywords.ifBlank { "Not set" },
                        color = MaterialTheme.colorScheme.outline,
                      )
                    },
                    textField = { value, onValueChange, _ ->
                      Column {
                        Text(stringResource(R.string.pref_custom_intro_keywords_dialog_desc))
                        TextField(
                          value = value,
                          onValueChange = onValueChange,
                          modifier = Modifier.fillMaxWidth(),
                          placeholder = {
                            Text(
                              androidx.compose.ui.res
                                .stringResource(app.infinity.mpvz.R.string.ui_e_g_intro_opening_op),
                            )
                          },
                          singleLine = true,
                        )
                      }
                    },
                  )
                }

                PreferenceDivider()

                val customOutroKeywordsEnabled by preferences.customOutroKeywordsEnabled.collectAsState()
                SwitchPreference(
                  value = customOutroKeywordsEnabled,
                  onValueChange = preferences.customOutroKeywordsEnabled::set,
                  title = { Text(stringResource(R.string.pref_custom_outro_keywords_enabled)) },
                  summary = {
                    Text(
                      stringResource(R.string.pref_custom_outro_keywords_summary),
                      color = MaterialTheme.colorScheme.outline,
                    )
                  },
                )

                if (customOutroKeywordsEnabled) {
                  PreferenceDivider()

                  val customOutroKeywords by preferences.customOutroKeywords.collectAsState()
                  TextFieldPreference(
                    value = customOutroKeywords,
                    onValueChange = preferences.customOutroKeywords::set,
                    textToValue = { it },
                    title = { Text(stringResource(R.string.pref_custom_outro_keywords_title)) },
                    summary = {
                      Text(
                        customOutroKeywords.ifBlank { "Not set" },
                        color = MaterialTheme.colorScheme.outline,
                      )
                    },
                    textField = { value, onValueChange, _ ->
                      Column {
                        Text(stringResource(R.string.pref_custom_outro_keywords_dialog_desc))
                        TextField(
                          value = value,
                          onValueChange = onValueChange,
                          modifier = Modifier.fillMaxWidth(),
                          placeholder = {
                            Text(
                              androidx.compose.ui.res
                                .stringResource(app.infinity.mpvz.R.string.ui_e_g_outro_ending_ed),
                            )
                          },
                          singleLine = true,
                        )
                      }
                    },
                  )
                }
              }

              PreferenceDivider()

              val autoSkipIntro by preferences.autoSkipIntro.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_auto_skip_intro_title),
                value = autoSkipIntro,
                onValueChange = preferences.autoSkipIntro::set,
                title = { Text(stringResource(R.string.pref_auto_skip_intro_title)) },
                summary = {
                  Text(
                    stringResource(R.string.pref_auto_skip_intro_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val autoSkipOutro by preferences.autoSkipOutro.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_auto_skip_outro_title),
                value = autoSkipOutro,
                onValueChange = preferences.autoSkipOutro::set,
                title = { Text(stringResource(R.string.pref_auto_skip_outro_title)) },
                summary = {
                  Text(
                    stringResource(R.string.pref_auto_skip_outro_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )
            }
          }

          // ── Display & Controls ────────────────────────────────────────────
          item { PreferenceSectionHeader(title = stringResource(R.string.pref_section_display_controls)) }
          item {
            PreferenceCard {
              val showControlsDrawer by preferences.showControlsDrawer.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_player_controls_drawer_title),
                value = showControlsDrawer,
                onValueChange = preferences.showControlsDrawer::set,
                title = { Text(stringResource(R.string.pref_player_controls_drawer_title)) },
                summary = {
                  Text(
                    stringResource(R.string.pref_player_controls_drawer_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val showSystemStatusBar by preferences.showSystemStatusBar.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_player_display_show_status_bar),
                value = showSystemStatusBar,
                onValueChange = preferences.showSystemStatusBar::set,
                title = { Text(stringResource(R.string.pref_player_display_show_status_bar)) },
              )

              PreferenceDivider()

              val showSystemNavigationBar by preferences.showSystemNavigationBar.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_nav_bar_title),
                value = showSystemNavigationBar,
                onValueChange = preferences.showSystemNavigationBar::set,
                title = { Text(stringResource(R.string.pref_nav_bar_title)) },
                summary = {
                  Text(
                    stringResource(R.string.pref_nav_bar_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val safeAreaWindow by preferences.safeAreaWindow.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_player_safe_area_window_title),
                value = safeAreaWindow,
                onValueChange = preferences.safeAreaWindow::set,
                title = { Text(stringResource(R.string.pref_player_safe_area_window_title)) },
                summary = {
                  Text(
                    stringResource(R.string.pref_player_safe_area_window_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val reduceMotion by preferences.reduceMotion.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_player_display_reduce_player_animation),
                value = reduceMotion,
                onValueChange = preferences.reduceMotion::set,
                title = { Text(stringResource(R.string.pref_player_display_reduce_player_animation)) },
              )

              PreferenceDivider()

              val showLoadingCircle by preferences.showLoadingCircle.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_player_controls_show_loading_circle),
                value = showLoadingCircle,
                onValueChange = preferences.showLoadingCircle::set,
                title = { Text(stringResource(R.string.pref_player_controls_show_loading_circle)) },
              )

              PreferenceDivider()

              val allowGesturesInPanels by preferences.allowGesturesInPanels.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_player_controls_allow_gestures_in_panels),
                value = allowGesturesInPanels,
                onValueChange = preferences.allowGesturesInPanels::set,
                title = { Text(stringResource(R.string.pref_player_controls_allow_gestures_in_panels)) },
              )

              PreferenceDivider()

              val swapVolumeAndBrightness by preferences.swapVolumeAndBrightness.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.swap_the_volume_and_brightness_slider),
                value = swapVolumeAndBrightness,
                onValueChange = preferences.swapVolumeAndBrightness::set,
                title = { Text(stringResource(R.string.swap_the_volume_and_brightness_slider)) },
              )
            }
          }

          // ── Screenshots ─────────────────────────────────────────────────
          item { PreferenceSectionHeader(title = stringResource(R.string.pref_screenshots_section)) }
          item {
            PreferenceCard {
              val screenshotFormat by preferences.screenshotFormat.collectAsState()
              ListPreference(
                modifier = Modifier.settingsSearchTarget(R.string.ui_image_format),
                value = screenshotFormat,
                onValueChange = preferences.screenshotFormat::set,
                values = ScreenshotFormat.entries,
                valueToText = { AnnotatedString(it.title) },
                title = {
                  Text(
                    androidx.compose.ui.res
                      .stringResource(app.infinity.mpvz.R.string.ui_image_format),
                  )
                },
                summary = {
                  Text(
                    "${screenshotFormat.title} .${screenshotFormat.extension}",
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val includeSubtitles by preferences.includeSubtitlesInSnapshot.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.ui_include_subtitles_in_screenshots),
                value = includeSubtitles,
                onValueChange = preferences.includeSubtitlesInSnapshot::set,
                title = {
                  Text(
                    androidx.compose.ui.res.stringResource(
                      app.infinity.mpvz.R.string.ui_include_subtitles_in_screenshots,
                    ),
                  )
                },
              )

              PreferenceDivider()

              Preference(
                title = { Text(stringResource(R.string.settings_player_screenshot_folder)) },
                summary = {
                  Text(
                    if (screenshotFolderUri.isBlank()) {
                      "Pictures/mpvSnaps (default)"
                    } else {
                      app.infinity.mpvz.ui.player.screenshot.ScreenshotSaver
                        .formatFolderDisplayLabel(
                          folderUri = screenshotFolderUri,
                          treeDisplayName = screenshotFolderTreeName,
                        )
                    },
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
                onClick = { screenshotFolderPicker.launch(null) },
              )

              if (screenshotFolderUri.isNotBlank()) {
                TextButton(onClick = { preferences.screenshotFolderUri.set("") }) {
                  Text(stringResource(R.string.settings_player_screenshot_default_folder))
                }
              }

              PreferenceDivider()

              val screenshotTemplate by preferences.screenshotTemplate.collectAsState()
              Preference(
                modifier = Modifier.settingsSearchTarget(R.string.ui_filename_template),
                title = {
                  Text(
                    androidx.compose.ui.res
                      .stringResource(app.infinity.mpvz.R.string.ui_filename_template),
                  )
                },
                summary = { Text(screenshotTemplate, color = MaterialTheme.colorScheme.outline) },
                onClick = {
                  templateDraft = screenshotTemplate
                  showTemplateDialog = true
                },
              )

              PreferenceDivider()

              val screenshotQuality by preferences.screenshotQuality.collectAsState()
              SliderPreference(
                modifier = Modifier.settingsSearchTarget(R.string.ui_jpeg_webp_quality),
                value = screenshotQuality.toFloat(),
                onValueChange = { preferences.screenshotQuality.set(it.roundToInt().coerceIn(1, 100)) },
                title = {
                  Text(
                    androidx.compose.ui.res
                      .stringResource(app.infinity.mpvz.R.string.ui_jpeg_webp_quality),
                  )
                },
                valueRange = 1f..100f,
                summary = { Text("$screenshotQuality", color = MaterialTheme.colorScheme.outline) },
                onSliderValueChange = { preferences.screenshotQuality.set(it.roundToInt().coerceIn(1, 100)) },
                sliderValue = screenshotQuality.toFloat(),
              )

              PreferenceDivider()

              val pngCompression by preferences.screenshotPngCompression.collectAsState()
              SliderPreference(
                modifier = Modifier.settingsSearchTarget(R.string.ui_png_compression),
                value = pngCompression.toFloat(),
                onValueChange = { preferences.screenshotPngCompression.set(it.roundToInt().coerceIn(0, 9)) },
                title = {
                  Text(
                    androidx.compose.ui.res
                      .stringResource(app.infinity.mpvz.R.string.ui_png_compression),
                  )
                },
                valueRange = 0f..9f,
                summary = { Text("$pngCompression", color = MaterialTheme.colorScheme.outline) },
                onSliderValueChange = { preferences.screenshotPngCompression.set(it.roundToInt().coerceIn(0, 9)) },
                sliderValue = pngCompression.toFloat(),
              )

              if (screenshotFormat == ScreenshotFormat.WEBP) {
                PreferenceDivider()

                val webpLossless by preferences.screenshotWebpLossless.collectAsState()
                SwitchPreference(
                  value = webpLossless,
                  onValueChange = preferences.screenshotWebpLossless::set,
                  title = {
                    Text(
                      androidx.compose.ui.res
                        .stringResource(app.infinity.mpvz.R.string.ui_webp_lossless),
                    )
                  },
                  summary = {
                    Text(
                      androidx.compose.ui.res.stringResource(
                        app.infinity.mpvz.R.string.ui_uses_mpv_native_lossless_output_android_fallback_uses_lossless_o,
                      ),
                      color = MaterialTheme.colorScheme.outline,
                    )
                  },
                )
              }
            }
          }

          // ── Overlays ─────────────────────────────────────────────────────
          item { PreferenceSectionHeader(title = stringResource(R.string.pref_section_overlays)) }
          item {
            PreferenceCard {
              val showVolumeGestureOverlay by preferences.showVolumeGestureOverlay.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_volume_overlay_title),
                value = showVolumeGestureOverlay,
                onValueChange = preferences.showVolumeGestureOverlay::set,
                title = { Text(stringResource(R.string.pref_volume_overlay_title)) },
                summary = {
                  Text(
                    stringResource(R.string.pref_volume_overlay_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val showBrightnessGestureOverlay by preferences.showBrightnessGestureOverlay.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_brightness_overlay_title),
                value = showBrightnessGestureOverlay,
                onValueChange = preferences.showBrightnessGestureOverlay::set,
                title = { Text(stringResource(R.string.pref_brightness_overlay_title)) },
                summary = {
                  Text(
                    stringResource(R.string.pref_brightness_overlay_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val showHoldSpeedOverlay by preferences.showHoldSpeedOverlay.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_hold_speed_overlay_pref_title),
                value = showHoldSpeedOverlay,
                onValueChange = preferences.showHoldSpeedOverlay::set,
                title = { Text(stringResource(R.string.pref_hold_speed_overlay_pref_title)) },
                summary = {
                  Text(
                    stringResource(R.string.pref_hold_speed_overlay_pref_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val showAspectRatioOverlay by preferences.showAspectRatioOverlay.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_aspect_ratio_overlay_title),
                value = showAspectRatioOverlay,
                onValueChange = preferences.showAspectRatioOverlay::set,
                title = { Text(stringResource(R.string.pref_aspect_ratio_overlay_title)) },
                summary = {
                  Text(
                    stringResource(R.string.pref_aspect_ratio_overlay_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val showZoomLevelOverlay by preferences.showZoomLevelOverlay.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_zoom_overlay_title),
                value = showZoomLevelOverlay,
                onValueChange = preferences.showZoomLevelOverlay::set,
                title = { Text(stringResource(R.string.pref_zoom_overlay_title)) },
                summary = {
                  Text(
                    stringResource(R.string.pref_zoom_overlay_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val showRepeatShuffleOverlay by preferences.showRepeatShuffleOverlay.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_repeat_shuffle_overlay_title),
                value = showRepeatShuffleOverlay,
                onValueChange = preferences.showRepeatShuffleOverlay::set,
                title = { Text(stringResource(R.string.pref_repeat_shuffle_overlay_title)) },
                summary = {
                  Text(
                    stringResource(R.string.pref_repeat_shuffle_overlay_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val showActionFeedbackOverlay by preferences.showActionFeedbackOverlay.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_action_feedback_overlay_title),
                value = showActionFeedbackOverlay,
                onValueChange = preferences.showActionFeedbackOverlay::set,
                title = { Text(stringResource(R.string.pref_action_feedback_overlay_title)) },
                summary = {
                  Text(
                    stringResource(R.string.pref_action_feedback_overlay_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )

              PreferenceDivider()

              val showProviderStatusOverlay by preferences.showProviderStatusOverlay.collectAsState()
              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_provider_status_overlay_title),
                value = showProviderStatusOverlay,
                onValueChange = preferences.showProviderStatusOverlay::set,
                title = { Text(stringResource(R.string.pref_provider_status_overlay_title)) },
                summary = {
                  Text(
                    stringResource(R.string.pref_provider_status_overlay_summary),
                    color = MaterialTheme.colorScheme.outline,
                  )
                },
              )
            }
          }
        }
      }
    }
    if (showVideoMiniPlayerDependencyDialog) {
      AlertDialog(
      containerColor = settingsGlassContainerColor(androidx.compose.material3.AlertDialogDefaults.containerColor),
      modifier = androidx.compose.ui.Modifier.settingsGlassSurface(cornerRadius = 28.dp, independent = true),
        onDismissRequest = { showVideoMiniPlayerDependencyDialog = false },
        title = { Text(stringResource(R.string.pref_video_mini_player_dependency_title)) },
        text = { Text(stringResource(R.string.pref_video_mini_player_dependency_message)) },
        confirmButton = {
          TextButton(
            onClick = {
              audioPreferences.backgroundPlayback.set(true)
              preferences.enableVideoMiniPlayer.set(true)
              showVideoMiniPlayerDependencyDialog = false
              if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
              ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
              }
            },
          ) {
            Text(stringResource(R.string.pref_video_mini_player_dependency_confirm))
          }
        },
        dismissButton = {
          TextButton(
            onClick = {
              preferences.enableVideoMiniPlayer.set(false)
              showVideoMiniPlayerDependencyDialog = false
            },
          ) {
            Text(stringResource(R.string.generic_cancel))
          }
        },
      )
    }
    if (showTemplateDialog) {
      GlassOptionSheet(
      containerColor = settingsGlassContainerColor(androidx.compose.material3.AlertDialogDefaults.containerColor),
      modifier = androidx.compose.ui.Modifier.settingsGlassSurface(cornerRadius = 28.dp, independent = true),
        onDismissRequest = { showTemplateDialog = false },
        title = {
          Text(
            androidx.compose.ui.res
              .stringResource(app.infinity.mpvz.R.string.ui_filename_template),
          )
        },
        content = {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
              value = templateDraft,
              onValueChange = { templateDraft = it },
              label = {
                Text(
                  androidx.compose.ui.res
                    .stringResource(app.infinity.mpvz.R.string.ui_template),
                )
              },
              modifier = Modifier.fillMaxWidth(),
            )
            Text(
              text =
                androidx.compose.ui.res.stringResource(
                  app.infinity.mpvz.R.string.ui_use_placeholders_to_customize_the_screenshot_filename_n,
                ) +
                  "• %f — Video title or filename\n" +
                  "• %F — Video title or filename without extension\n" +
                  "• %p — Playback position (HH:MM:SS)\n" +
                  "• %P — Playback position (HH:MM:SS.mmm)\n" +
                  "• %Y, %m, %d — Year, Month, Day\n" +
                  "• %H, %M, %S — Wall-clock time (hour, minute, second)\n" +
                  "• %wH, %wM, %wS, %wT — Playback position (hour, min, sec, ms)\n" +
                  "• %{media-title} — Media title",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        },
        confirmButton = {
          TextButton(
            onClick = {
              preferences.screenshotTemplate.set(templateDraft)
              showTemplateDialog = false
            },
          ) {
            Text(
              androidx.compose.ui.res
                .stringResource(app.infinity.mpvz.R.string.ui_save),
            )
          }
        },
        dismissButton = {
          TextButton(onClick = { showTemplateDialog = false }) {
            Text(
              androidx.compose.ui.res
                .stringResource(app.infinity.mpvz.R.string.generic_cancel),
            )
          }
        },)
    }
  }
}
