/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 */
package app.infinity.mpvz.ui.player.controls.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import app.infinity.mpvz.preferences.AppearancePreferences
import app.infinity.mpvz.preferences.preference.collectAsState
import app.infinity.mpvz.ui.player.NativeMediaMetadata
import app.infinity.mpvz.ui.player.PlaybackSession
import app.infinity.mpvz.ui.player.controls.AudioBadgeStyle
import app.infinity.mpvz.ui.player.controls.MediaBadgeImage
import app.infinity.mpvz.utils.media.MediaBadge
import app.infinity.mpvz.utils.media.MediaBadges
import app.infinity.mpvz.utils.media.RemoteBadgePacks
import coil3.compose.AsyncImage
import org.koin.compose.koinInject

/**
 * Video-player badge strip. With "Text pill" selected it renders the built-in
 * asset badges; with any image pack selected it renders EVERY badge of that
 * pack (resolution, bit depth, HDR/DV, video/audio codecs, editions, ...) that
 * matches the release tags of the title plus the live mpv stream properties —
 * the pack's own pattern list decides what appears. Pack art is downloaded and
 * cached once (RemoteBadgePacks) and rendered at 24 dp height.
 */
@Composable
fun MediaBadgesRow(
  mediaTitle: String?,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val preferences = koinInject<AppearancePreferences>()
  val showMediaBadges by preferences.showMediaBadges.collectAsState()
  val liquidGlassSurfaces by preferences.liquidGlassSurfaces.collectAsState()
  val videoBadgeStyle by preferences.videoBadgeStyle.collectAsState()
  val badgeStyle = AudioBadgeStyle.fromId(videoBadgeStyle)

  val rawMediaTitle by PlaybackSession.propString["media-title"].collectAsState()
  val videoHeightProp by PlaybackSession.propInt["video-params/h"].collectAsState()
  val videoWidthProp by PlaybackSession.propInt["video-params/w"].collectAsState()
  val videoCodecProp by PlaybackSession.propString["video-codec"].collectAsState()
  val audioCodecProp by PlaybackSession.propString["audio-codec-name"].collectAsState()
  val channelCountProp by PlaybackSession.propInt["audio-params/channel-count"].collectAsState()
  // Native (Media3) engine never publishes mpv properties; without this fallback the badge row
  // shows nothing after switching engines.
  val nativeMetadata by NativeMediaMetadata.snapshot.collectAsState()
  val mediaPath by PlaybackSession.propString["path"].collectAsState()
  val videoHeight = videoHeightProp ?: nativeMetadata.videoHeight
  val videoWidth = videoWidthProp ?: nativeMetadata.videoWidth
  val videoCodec = videoCodecProp ?: nativeMetadata.videoCodec
  val audioCodec = audioCodecProp ?: nativeMetadata.audioCodec
  val pixFmt by PlaybackSession.propString["video-params/pixelformat"].collectAsState()
  val gamma by PlaybackSession.propString["video-params/gamma"].collectAsState()
  val channelCount = channelCountProp ?: nativeMetadata.channelCount
  val resolutionTier = standardResolutionTier(videoHeight, videoWidth)
  val bitDepth = nativeMetadata.videoBitDepth
  val nativeDynamicRange = nativeMetadata.videoDynamicRange

  // One match string per source, exactly as the release-tag matcher expects.
  val derived =
    remember(resolutionTier, videoCodec, audioCodec, pixFmt, gamma, channelCount, bitDepth, nativeDynamicRange) {
      buildString {
        resolutionTier?.let { append("${it}p ") }
        if (bitDepth != null && bitDepth >= 10) append("10bit ")
        videoCodec?.let { append("$it ") }
        audioCodec?.let { append("$it ") }
        when (channelCount) {
          6 -> append("5.1 ")
          8 -> append("7.1 ")
        }
        pixFmt?.lowercase()?.let {
          // p010/p016 are 10-bit containers even though the name has no "10" in it.
          if ("10" in it || it.startsWith("p01") || it.startsWith("p2")) append("10bit ")
        }
        // HDR is about the transfer curve (PQ/HLG), not the color gamut —
        // a BT.2020-primaries SDR stream must not be labeled HDR.
        gamma?.lowercase()?.let { if ("pq" in it || "hlg" in it) append("hdr ") }
        nativeDynamicRange?.lowercase()?.let { append("$it ") }
      }
    }

  var badges by remember { mutableStateOf<List<MediaBadge>>(emptyList()) }
  LaunchedEffect(mediaTitle, rawMediaTitle, mediaPath, derived, showMediaBadges, badgeStyle.id) {
    if (!showMediaBadges) {
      badges = emptyList()
      return@LaunchedEffect
    }
    badges =
      if (badgeStyle == AudioBadgeStyle.Text) {
        listOf(mediaTitle, rawMediaTitle, mediaPath, derived).flatMap { source ->
          MediaBadges.matchTitle(context, source)
        }.distinctBy { it.id }
      } else {
        // Full pack: match every badge in the selected pack's JSON.
        val pack = RemoteBadgePacks.load(context, badgeStyle.id)
        pack.filter { badge ->
          listOf(mediaTitle, rawMediaTitle, mediaPath, derived).any { source -> badge.matches(source) }
        }
      }
  }

  if (badges.isEmpty()) return
  // Badge height: 24 dp.
  val badgeHeight = 24.dp
  val badgeGap = 6.dp
  // The strip can be wider than the top-bar column it lives in (sized to the
  // title pill), so it scrolls horizontally instead of shrinking — one line,
  // full size, never cut off. A plain Row (no SubcomposeLayout) keeps the
  // intrinsic-measurement crash of the player controls ConstraintLayout away.
  val badgeScroll = rememberScrollState()
  val autoScrollBadges by preferences.autoScrollMediaBadges.collectAsState()
  val badgeKey = remember(badges) { badges.joinToString("|") { it.id } }
  // Auto-scroll walks the strip to its end and back so badges clipped by the
  // title pill become visible without a swipe; off leaves it where the user left it.
  LaunchedEffect(autoScrollBadges, badgeKey) {
    if (!autoScrollBadges) return@LaunchedEffect
    while (isActive) {
      val end = badgeScroll.maxValue
      if (end <= 0) {
        delay(500)
        continue
      }
      try {
        badgeScroll.animateScrollTo(end, tween(durationMillis = 3500, easing = LinearEasing))
        delay(1200)
        badgeScroll.animateScrollTo(0, tween(durationMillis = 2500, easing = LinearEasing))
        delay(1200)
      } catch (e: CancellationException) {
        // A swipe cancels the running animation, not the walk itself; pause briefly so the
        // gesture wins, then resume instead of ending auto-scroll for the rest of the item.
        if (!isActive) throw e
        delay(1500)
      }
    }
  }
  Row(
    modifier =
      modifier
        .padding(start = 14.dp, top = 8.dp)
        .height(badgeHeight)
        .horizontalScroll(badgeScroll),
    horizontalArrangement = Arrangement.spacedBy(badgeGap),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (badgeStyle == AudioBadgeStyle.Text) {
      badges.forEach { badge ->
        AsyncImage(
          model = "file:///android_asset/${badge.assetPath}", // assetPath already includes "badges/"
          contentDescription = badge.name,
          contentScale = ContentScale.FillHeight,
          modifier = Modifier.fillMaxHeight(),
        )
      }
    } else {
      badges.forEach { badge ->
        MediaBadgeImage(
          badge = app.infinity.mpvz.ui.player.controls.MediaBadgeProxy(badge),
          liquidGlass = liquidGlassSurfaces,
          modifier = Modifier.height(badgeHeight),
        )
      }
    }
  }
}

/**
 * Source height with the release-name resolution it belongs to. mpv reports the display height
 * after cropping, so a 3840x1600 letterboxed film says 1600p and matched no resolution badge;
 * when the height is not a standard tier, the width (which is not cropped) names the tier.
 */
private val RESOLUTION_TIERS = listOf(4320 to 7680, 2160 to 3840, 1440 to 2560, 1080 to 1920, 720 to 1280, 576 to 1024, 480 to 854, 360 to 640)

internal fun standardResolutionTier(height: Int?, width: Int?): Int? {
  val h = height?.takeIf { it > 0 } ?: return null
  val w = width?.takeIf { it > 0 }
  // A portrait source (1080x1920) reports its long side as the height, which matches no tier;
  // tiers name pixels of the shorter side, so compare the short/long pair either way round.
  val short = if (w != null) kotlin.math.min(h, w) else h
  val long = if (w != null) kotlin.math.max(h, w) else h
  RESOLUTION_TIERS.firstOrNull { kotlin.math.abs(it.first - short) <= it.first / 12 }?.let { return it.first }
  return RESOLUTION_TIERS.firstOrNull { long >= it.second }?.first ?: short
}
