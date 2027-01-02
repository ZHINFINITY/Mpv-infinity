/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player.controls

import androidx.compose.foundation.layout.heightIn
import app.infinity.mpvz.ui.components.GlassChip

import app.infinity.mpvz.ui.player.StatsLuaOverlay
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import app.infinity.mpvz.ui.player.PlaybackSession
import app.infinity.mpvz.ui.player.EmbeddedMotionArtwork
import app.infinity.mpvz.ui.player.MotionArtworkImage
import app.infinity.mpvz.ui.player.rememberMotionArtworkDrawable
import app.infinity.mpvz.ui.player.AudioPlayerSheetState
import app.infinity.mpvz.ui.player.MediaPlaybackService
import app.infinity.mpvz.ui.player.BrowserMusicSheetState
import app.infinity.mpvz.ui.player.InAppMusicSheetState
import app.infinity.mpvz.ui.player.browserMusicSheetDrag
import app.infinity.mpvz.ui.player.inAppMusicSheetDrag

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.ripple
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import androidx.palette.graphics.Palette
import app.infinity.mpvz.database.repository.PlaylistRepository
import app.infinity.mpvz.repository.JellyfinRepository
import app.infinity.mpvz.domain.media.model.Video
import app.infinity.mpvz.ui.browser.dialogs.AddToPlaylistDialog
import app.infinity.mpvz.ui.player.resolveUri
import app.infinity.mpvz.ui.player.isDefinitelyAudioOnly
import app.infinity.mpvz.ui.player.controls.components.MiniAudioVisualizer
import app.infinity.mpvz.ui.player.controls.components.sheets.PlaylistItem
import sh.calvin.reorderable.ReorderableCollectionItemScope
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.IntOffset
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import kotlin.math.abs
import kotlin.math.roundToInt
import app.infinity.mpvz.R
import app.infinity.mpvz.domain.thumbnail.EmbeddedArtworkResolver
import app.infinity.mpvz.domain.thumbnail.MusicArtworkPolicy
import app.infinity.mpvz.presentation.components.RemoteImage
import app.infinity.mpvz.presentation.components.RemoteImageLoader
import app.infinity.mpvz.preferences.AppearancePreferences
import app.infinity.mpvz.preferences.AudioPreferences
import app.infinity.mpvz.preferences.AudioVisualizerStyle
import app.infinity.mpvz.preferences.GesturePreferences
import app.infinity.mpvz.preferences.PlayerPreferences
import app.infinity.mpvz.preferences.preference.collectAsState
import app.infinity.mpvz.ui.icons.AppIcon
import app.infinity.mpvz.ui.icons.Icon
import app.infinity.mpvz.ui.icons.Icons
import app.infinity.mpvz.ui.player.Panels
import app.infinity.mpvz.ui.player.AudiobookPlayback
import app.infinity.mpvz.ui.player.PlayerActivity
import app.infinity.mpvz.ui.player.RadioMetadataPolicy
import app.infinity.mpvz.ui.player.NativePlaybackSnapshot
import app.infinity.mpvz.ui.player.PlayerViewModel
import app.infinity.mpvz.ui.player.RepeatMode
import app.infinity.mpvz.ui.player.Sheets
import app.infinity.mpvz.ui.player.controls.components.AbLoopIcon
import app.infinity.mpvz.ui.player.controls.components.SeekbarWithTimers
import app.infinity.mpvz.ui.player.visualizer.AudioFeatures
import app.infinity.mpvz.ui.player.visualizer.AudioSpectrumAnalyzer
import app.infinity.mpvz.ui.player.visualizer.BlobOverlay
import app.infinity.mpvz.ui.player.visualizer.CuboidOverlay
import app.infinity.mpvz.ui.player.visualizer.GalaxyOverlay
import app.infinity.mpvz.ui.player.visualizer.ParticleOverlay
import app.infinity.mpvz.ui.player.visualizer.VisualizerPalette
import app.infinity.mpvz.ui.player.visualizer.rememberAudioVisualizerFeatures
import app.infinity.mpvz.ui.theme.fontFamilyForText
import app.infinity.mpvz.ui.theme.AppMotion
import app.infinity.mpvz.ui.theme.appPressFeedback
import app.infinity.mpvz.ui.player.controls.components.rememberTvInitialFocusRequester
import app.infinity.mpvz.ui.player.controls.components.tvFocusHighlight
import app.infinity.mpvz.ui.player.controls.components.playerGlassPane
import app.infinity.mpvz.ui.utils.isMpvOptionOwnedByConfig

import app.infinity.mpvz.utils.media.fileExtension
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.koin.compose.koinInject
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

private data class AudioPresentationMetadata(
  val artwork: Bitmap?,
  val artist: String?,
  val motionArtwork: ByteArray? = null,
  val isSharedFallback: Boolean = false,
)

/**
 * One bounded native-metadata pipeline for the current song, swipe previews, and queue rows.
 *
 * Previously each consumer created its own MediaMetadataRetriever (and the current track created a
 * second retriever just for artist fallback), so entering Now Playing could parse the same file
 * several times and hold several native retrievers concurrently. The cache is byte-sized by
 * decoded bitmap and compressed motion-art bytes; metadata-only/missing-art entries still consume
 * a small fixed weight, and the mutex intentionally serializes misses to cap decoder pressure.
 */
private object AudioPresentationMetadataCache {
  private const val MAX_CACHE_KB = 16 * 1024
  private const val METADATA_ONLY_WEIGHT_KB = 64
  private val loadMutex = Mutex()
  private val cache =
    object : LruCache<String, AudioPresentationMetadata>(MAX_CACHE_KB) {
      override fun sizeOf(
        key: String,
        value: AudioPresentationMetadata,
      ): Int {
        val encodedAndDecodedBytes =
          (value.artwork?.byteCount ?: 0).toLong() + (value.motionArtwork?.size ?: 0).toLong()
        val kilobytes = (encodedAndDecodedBytes + 1023L) / 1024L
        return maxOf(METADATA_ONLY_WEIGHT_KB.toLong(), kilobytes)
          .coerceAtMost(Int.MAX_VALUE.toLong())
          .toInt()
      }
    }

  private fun cacheKey(
    pathOrUri: String,
    artworkUri: String?,
  ): String = "$pathOrUri\u0000${artworkUri.orEmpty()}"

  fun peek(
    pathOrUri: String?,
    artworkUri: String?,
  ): AudioPresentationMetadata? {
    if (pathOrUri.isNullOrBlank()) return null
    return synchronized(cache) { cache.get(cacheKey(pathOrUri, artworkUri)) }
  }

  suspend fun resolve(
    context: android.content.Context,
    httpClient: OkHttpClient,
    pathOrUri: String,
    artworkUri: String?,
    fallbackTrackPath: String? = null,
  ): AudioPresentationMetadata =
    withContext(Dispatchers.IO) {
      val key = cacheKey(pathOrUri, artworkUri)
      synchronized(cache) { cache.get(key) }?.let { return@withContext it }

      loadMutex.withLock {
        synchronized(cache) { cache.get(key) }?.let { return@withLock it }

        val durableSource = MusicArtworkPolicy.selectDurableTrackSource(pathOrUri, fallbackTrackPath)
        val parsedTrackUri =
          durableSource?.takeIf { !MusicArtworkPolicy.isRemoteArtworkUrl(it) }?.let {
            runCatching { Uri.parse(it) }.getOrNull()
          }
        val cleanPath =
          fallbackTrackPath?.takeIf {
            it.isNotBlank() &&
              !MusicArtworkPolicy.isEphemeralFdUri(it) &&
              !MusicArtworkPolicy.isRemoteArtworkUrl(it) &&
              !it.startsWith("content://", ignoreCase = true)
          } ?: when {
            durableSource == null -> null
            durableSource.startsWith("file://", ignoreCase = true) ->
              Uri.parse(durableSource).path ?: durableSource.removePrefix("file://")
            durableSource.startsWith("content://", ignoreCase = true) -> {
              val uri = Uri.parse(durableSource)
              uri.resolveUri(context, allowFdFallback = false)
            }
            MusicArtworkPolicy.isRemoteArtworkUrl(durableSource) -> null
            else -> durableSource
          }
        val isNetworkStream = MusicArtworkPolicy.isRemoteArtworkUrl(durableSource ?: pathOrUri)
        val hasTrackSource = !isNetworkStream && (!cleanPath.isNullOrBlank() || parsedTrackUri != null)
        val preferEmbeddedFirst =
          MusicArtworkPolicy.shouldPrioritizeEmbeddedArtwork(
            artworkUri = artworkUri,
            hasTrackSource = hasTrackSource,
          )
        val explicitArtworkBytes =
          if (!preferEmbeddedFirst) {
            artworkUri?.let {
              RemoteImageLoader.loadEncodedBytes(context, httpClient, it, EmbeddedMotionArtwork.MaxEncodedBytes)
            }
          } else {
            null
          }
        val explicitArtwork =
          if (!preferEmbeddedFirst) {
            explicitArtworkBytes?.let(EmbeddedArtworkResolver::decodeArtworkBytes)
              ?: EmbeddedArtworkResolver.decodeArtworkUri(context, artworkUri)
          } else {
            null
          }
        val explicitArtworkSelected = explicitArtwork != null || EmbeddedMotionArtwork.animatedBytes(explicitArtworkBytes) != null
        val retriever = if (hasTrackSource) MediaMetadataRetriever() else null
        var dataSourceReady = false
        var allowSharedFallback = !hasTrackSource
        val loaded =
          try {
            if (retriever != null) {
              dataSourceReady =
                EmbeddedArtworkResolver.setRetrieverDataSource(
                  context = context,
                  retriever = retriever,
                  trackPath = cleanPath,
                  trackUri = parsedTrackUri,
                )
            }

            val retrieverAlbum =
              if (dataSourceReady) retriever?.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM) else null
            allowSharedFallback =
              !hasTrackSource ||
                !dataSourceReady ||
                MusicArtworkPolicy.shouldAllowSharedAlbumArtFallback(
                  albumTitle = retrieverAlbum,
                  parentFolderName = MusicArtworkPolicy.parentFolderName(cleanPath ?: durableSource),
                )
            val pictureBytes =
              (if (dataSourceReady) retriever?.embeddedPicture else null)?.takeIf { it.isNotEmpty() }
                ?: if (hasTrackSource) {
                  EmbeddedArtworkResolver.extractDirectEmbeddedPicture(
                    context = context,
                    trackPath = cleanPath,
                    trackUri = parsedTrackUri,
                  )
                } else {
                  null
                }
            val embeddedArtwork =
              if (retriever != null && (dataSourceReady || pictureBytes != null || !cleanPath.isNullOrBlank())) {
                EmbeddedArtworkResolver.resolveEmbeddedArtwork(
                  videoPath = cleanPath ?: durableSource,
                  retriever = retriever,
                  embeddedPicture = pictureBytes,
                  allowFolderSidecar = true,
                )
              } else {
                null
              }
            val sharedAlbumArtFallback =
              if (preferEmbeddedFirst && embeddedArtwork?.bitmap == null && allowSharedFallback) {
                EmbeddedArtworkResolver.decodeArtworkUri(context, artworkUri)
                  ?: EmbeddedArtworkResolver.decodeTrackArtwork(
                    context = context,
                    trackUri = parsedTrackUri,
                    trackPath = cleanPath,
                    fallbackAlbumArtUri = artworkUri?.let { runCatching { Uri.parse(it) }.getOrNull() },
                    albumTitle = retrieverAlbum,
                  )
              } else {
                null
              }
            val primaryArtwork = explicitArtwork ?: embeddedArtwork?.bitmap
            AudioPresentationMetadata(
              artwork = primaryArtwork ?: sharedAlbumArtFallback,
              artist = if (dataSourceReady) {
                retriever?.let {
                  it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?: it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                    ?: it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_AUTHOR)
                    ?: it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COMPOSER)
                }
              } else {
                null
              },
              motionArtwork = EmbeddedMotionArtwork.selectedAnimatedBytes(
                explicitArtworkSelected = explicitArtworkSelected,
                explicitArtworkBytes = explicitArtworkBytes,
                embeddedPictureBytes = embeddedArtwork?.embeddedPictureBytes,
                sidecarPath = embeddedArtwork?.sidecarPath,
              ),
              isSharedFallback = primaryArtwork == null && sharedAlbumArtFallback != null,
            )
          } catch (_: Exception) {
            val directBytes =
              if (hasTrackSource) {
                EmbeddedArtworkResolver.extractDirectEmbeddedPicture(
                  context = context,
                  trackPath = cleanPath,
                  trackUri = parsedTrackUri,
                )
              } else {
                null
              }
            val perTrackArtwork =
              explicitArtwork
                ?: directBytes?.let(EmbeddedArtworkResolver::decodeArtworkBytes)
                ?: if (cleanPath != null && !isNetworkStream) {
                  EmbeddedArtworkResolver.decodeSidecar(cleanPath, allowFolderSidecar = true)
                } else {
                  null
                }
            val sharedFallbackArtwork =
              if (perTrackArtwork == null && preferEmbeddedFirst && allowSharedFallback) {
                EmbeddedArtworkResolver.decodeArtworkUri(context, artworkUri)
              } else {
                null
              }
            AudioPresentationMetadata(
              artwork = perTrackArtwork ?: sharedFallbackArtwork,
              artist = null,
              motionArtwork = EmbeddedMotionArtwork.selectedAnimatedBytes(
                explicitArtworkSelected = explicitArtworkSelected,
                explicitArtworkBytes = explicitArtworkBytes,
                embeddedPictureBytes = directBytes,
                sidecarPath = null,
              ),
              isSharedFallback = perTrackArtwork == null && sharedFallbackArtwork != null,
            )
          } finally {
            runCatching { retriever?.release() }
          }

        if (loaded.artwork != null || loaded.artist != null || loaded.motionArtwork != null || dataSourceReady) {
          synchronized(cache) { cache.put(key, loaded) }
        }
        loaded
      }
    }
}

@Composable
private fun rememberAudioPresentationMetadata(
  pathOrUri: String?,
  artworkUri: String? = null,
  fallbackTrackPath: String? = null,
): AudioPresentationMetadata? {
  val context = LocalContext.current
  val httpClient = koinInject<OkHttpClient>()
  var metadata by remember(pathOrUri, artworkUri, fallbackTrackPath) {
    mutableStateOf(AudioPresentationMetadataCache.peek(pathOrUri, artworkUri))
  }
  LaunchedEffect(pathOrUri, artworkUri, fallbackTrackPath) {
    metadata =
      if (pathOrUri.isNullOrBlank()) {
        null
      } else {
        AudioPresentationMetadataCache.resolve(
          context = context,
          httpClient = httpClient,
          pathOrUri = pathOrUri,
          artworkUri = artworkUri,
          fallbackTrackPath = fallbackTrackPath,
        )
      }
  }
  return metadata
}

@Composable
private fun rememberAudioAlbumArt(
  pathOrUri: String?,
  artworkUri: String? = null,
): Bitmap? = rememberAudioPresentationMetadata(pathOrUri, artworkUri)?.artwork

private fun ribbonPaletteFromAccent(
  materialPalette: VisualizerPalette,
  accentArgb: Int,
): VisualizerPalette {
  val hsv = FloatArray(3)
  AndroidColor.colorToHSV(accentArgb, hsv)
  val saturation = hsv[1].coerceAtLeast(0.24f)

  fun shade(
    saturationScale: Float,
    value: Float,
  ): Int =
    AndroidColor.HSVToColor(
      floatArrayOf(
        hsv[0],
        (saturation * saturationScale).coerceIn(0f, 1f),
        value.coerceIn(0f, 1f),
      ),
    )

  return materialPalette.copy(
    secondary =
      shade(
        saturationScale = 1.05f,
        value = (hsv[2] * 0.72f).coerceIn(0.24f, 0.68f),
      ),
    tertiary =
      shade(
        saturationScale = 0.88f,
        value = (hsv[2] + (1f - hsv[2]) * 0.18f).coerceIn(0.48f, 0.88f),
      ),
  )
}

private fun artworkVisualizerPalette(
  bitmap: Bitmap,
  materialPalette: VisualizerPalette,
): VisualizerPalette {
  val extracted = Palette.from(bitmap).maximumColorCount(20).generate()
  val maximumPopulation = extracted.swatches.maxOfOrNull { it.population }?.coerceAtLeast(1) ?: 1
  val accent =
    extracted.swatches
      .asSequence()
      .filter { swatch -> swatch.hsl[1] >= 0.18f && swatch.hsl[2] in 0.12f..0.88f }
      .maxByOrNull { swatch ->
        val population = swatch.population.toFloat() / maximumPopulation
        val centeredLightness = 1f - abs(swatch.hsl[2] - 0.52f)
        swatch.hsl[1] * 0.58f + population * 0.27f + centeredLightness * 0.15f
      }?.rgb
      ?: materialPalette.primary
  val artworkTones = ribbonPaletteFromAccent(materialPalette, accent)
  return VisualizerPalette(
    // Keep a restrained album-art tint behind the renderer so the visualizer blends with the
    // player instead of falling back to a black or flat grey surface.
    background = ColorUtils.blendARGB(materialPalette.background, accent, 0.20f),
    primary = ColorUtils.blendARGB(materialPalette.primary, accent, 0.48f),
    secondary = ColorUtils.blendARGB(materialPalette.secondary, artworkTones.secondary, 0.62f),
    tertiary = ColorUtils.blendARGB(materialPalette.tertiary, artworkTones.tertiary, 0.58f),
  )
}

private fun Modifier.audioMarqueeFade(): Modifier =
  graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithCache {
      val edgeFade = Brush.horizontalGradient(
        0f to Color.Transparent,
        0.06f to Color.White,
        0.94f to Color.White,
        1f to Color.Transparent,
      )
      onDrawWithContent {
        drawContent()
        drawRect(brush = edgeFade, blendMode = BlendMode.DstIn)
      }
    }

/** Palette extraction is background work and returns only immutable ARGB colors. */
private object AudioVisualizerPaletteCache {
  private const val MAX_ENTRIES = 12
  private val values = LinkedHashMap<String, VisualizerPalette>(MAX_ENTRIES, 0.75f, true)

  @Synchronized fun get(key: String): VisualizerPalette? = values[key]
  @Synchronized fun put(key: String, value: VisualizerPalette) {
    values[key] = value
    while (values.size > MAX_ENTRIES) values.remove(values.entries.first().key)
  }
}

@Composable
private fun AudioVisualizerViewport(
  style: AudioVisualizerStyle,
  palette: VisualizerPalette,
  isPlaying: Boolean,
  isSheetOpen: Boolean,
  volumeScale: Float,
  features: AudioFeatures,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  BoxWithConstraints(
    modifier =
      modifier
        .combinedClickable(
          interactionSource = remember { MutableInteractionSource() },
          indication = null,
          onClick = onClick,
          onLongClick = onLongClick,
        ),
    contentAlignment = Alignment.Center,
  ) {
    val rendererModifier =
      Modifier
        .fillMaxSize()
        // Bias the blob below the header area instead of centering on the full-height
        // region that runs to the top edge of the screen.
        .offset(y = maxHeight * 0.06f)
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
          val bottomFade =
            Brush.verticalGradient(
              0f to Color.White,
              0.78f to Color.White,
              1f to Color.Transparent,
              startY = 0f,
              endY = size.height,
            )
          onDrawWithContent {
            drawContent()
            drawRect(brush = bottomFade, blendMode = BlendMode.DstIn)
          }
        }

    when (style) {
      AudioVisualizerStyle.Galaxy ->
        GalaxyOverlay(
          palette = palette,
          isSheetOpen = isSheetOpen,
          volumeScale = volumeScale,
          features = features,
          modifier = rendererModifier,
        )
      AudioVisualizerStyle.Blob ->
        BlobOverlay(
          palette = palette,
          isSheetOpen = isSheetOpen,
          volumeScale = volumeScale,
          features = features,
          modifier = rendererModifier,
        )
      AudioVisualizerStyle.Cuboid ->
        CuboidOverlay(
          isPlaying = isPlaying,
          palette = palette,
          isSheetOpen = isSheetOpen,
          volumeScale = volumeScale,
          features = features,
          modifier = rendererModifier,
        )
      AudioVisualizerStyle.Particle ->
        ParticleOverlay(
          palette = palette,
          isSheetOpen = isSheetOpen,
          volumeScale = volumeScale,
          features = features,
          modifier = rendererModifier,
        )
    }
  }
}

/** Compose Canvas visualizers need scoped spectrum capture outside VisualizerOverlay. */
@Composable
private fun CanvasSpectrumCaptureEffect(
  enabled: Boolean,
  features: AudioFeatures,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val analyzerActive = remember(features) { AtomicBoolean(false) }
  var hasRecordPermission by remember {
    mutableStateOf(
      ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED,
    )
  }
  val recordPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      hasRecordPermission = granted
    }

  LaunchedEffect(enabled, hasRecordPermission) {
    if (enabled && !hasRecordPermission) {
      recordPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }
  }

  DisposableEffect(enabled, hasRecordPermission, features) {
    val analyzer = if (enabled && hasRecordPermission) AudioSpectrumAnalyzer(features) else null
    val job =
      scope.launch(Dispatchers.Default) {
        while (isActive && analyzer != null) {
          val captureFresh = features.active && features.hasRecentCapture(1_500_000_000L)
          if (!analyzerActive.get() || !captureFresh) {
            analyzerActive.set(analyzer.start(0).isSuccess)
          }
          kotlinx.coroutines.delay(if (analyzerActive.get()) 1_500L else 400L)
        }
      }
    onDispose {
      job.cancel()
      analyzerActive.set(false)
      analyzer?.stop(resetFeatures = false)
    }
  }
}

/**
 * Immersive layer (ported from the upstream player): full-bleed artwork behind
 * the entire portrait music scene,
 * fading into the page near the bottom (vertical DstIn mask) and sliding with the
 * cover-carousel drag, revealing the neighbouring cover art mid-swipe.
 */
@Composable
private fun ImmersiveArtworkBackground(
  bitmap: Bitmap?,
  artworkUrl: String?,
  motionArtwork: ByteArray?,
  isPlaying: Boolean,
  swipeOffset: androidx.compose.runtime.State<Float>,
  previousBitmap: Bitmap?,
  nextBitmap: Bitmap?,
  hasPrevious: Boolean,
  hasNext: Boolean,
) {
  val reducedMotion = AppMotion.playerReducedMotion()
  val direction by remember(swipeOffset) {
    derivedStateOf {
      when {
        swipeOffset.value > 0f -> 1
        swipeOffset.value < 0f -> -1
        else -> 0
      }
    }
  }
  BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
    // Upstream: the art layer is capped at 64% of the scene height (max 1.7x width) and
    // top-aligned, so the bottom of the screen always fades into the page background.
    val artworkHeight = minOf(maxHeight * 0.64f, maxWidth * 1.7f)
    val viewportWidth = constraints.maxWidth.toFloat()
    Box(
      Modifier
        .fillMaxWidth()
        .height(artworkHeight)
        .align(Alignment.TopCenter)
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
          val artworkMask =
            Brush.verticalGradient(
              0f to Color.White,
              0.48f to Color.White,
              1f to Color.Transparent,
            )
          onDrawWithContent {
            drawContent()
            drawRect(artworkMask, blendMode = BlendMode.DstIn)
          }
        },
    ) {
      if (direction > 0 && hasPrevious) {
        Box(
          Modifier
            .fillMaxSize()
            .graphicsLayer {
              translationX = -viewportWidth + swipeOffset.value.coerceIn(0f, viewportWidth)
            },
        ) {
          CoverArtCardImage(bitmap = previousBitmap)
        }
      }
      if (direction < 0 && hasNext) {
        Box(
          Modifier
            .fillMaxSize()
            .graphicsLayer {
              translationX = viewportWidth + swipeOffset.value.coerceIn(-viewportWidth, 0f)
            },
        ) {
          CoverArtCardImage(bitmap = nextBitmap)
        }
      }
      Box(
        Modifier
          .fillMaxSize()
          .graphicsLayer {
            translationX = swipeOffset.value.coerceIn(
              if (hasNext) -viewportWidth else 0f,
              if (hasPrevious) viewportWidth else 0f,
            )
          },
      ) {
        CoverArtCardImage(
          bitmap = bitmap,
          artworkUrl = artworkUrl,
          motionArtwork = motionArtwork?.takeUnless { reducedMotion },
          isPlaying = isPlaying && !reducedMotion,
        )
      }
    }
  }
}

@Composable
private fun CoverArtCardImage(
  bitmap: Bitmap?,
  artworkUrl: String? = null,
  motionArtwork: ByteArray? = null,
  isPlaying: Boolean = false,
) {
  val animatedDrawable = rememberMotionArtworkDrawable(motionArtwork)
  val imageBitmap = remember(bitmap) { bitmap?.asImageBitmap() }
  if (animatedDrawable != null) {
    MotionArtworkImage(animatedDrawable, isPlaying, modifier = Modifier.fillMaxSize())
  } else if (imageBitmap != null) {
    Image(
      bitmap = imageBitmap,
      contentDescription = null,
      contentScale = ContentScale.Crop,
      modifier = Modifier.fillMaxSize(),
    )
  } else if (!artworkUrl.isNullOrBlank() && (artworkUrl.startsWith("http://", ignoreCase = true) || artworkUrl.startsWith("https://", ignoreCase = true))) {
    RemoteImage(
      url = artworkUrl,
      contentDescription = null,
      contentScale = ContentScale.Crop,
      modifier = Modifier.fillMaxSize(),
    )
  } else {
    Box(
      modifier = Modifier.fillMaxSize(),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = Icons.RoundedFilled.Audiotrack,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(64.dp),
      )
    }
  }
}

private enum class CoverSwipeDirection {
  NEXT,
  PREV,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioPlayerControls(
  viewModel: PlayerViewModel,
  mediaTitle: String?,
  onBackPress: () -> Unit,
  onOpenSheet: (Sheets) -> Unit,
  onOpenPanel: (Panels) -> Unit,
  modifier: Modifier = Modifier,
  onGlassPaletteChanged: (Int, Int) -> Unit = { _, _ -> },
  inAppSheet: AudioPlayerSheetState? = null,
) {
  val speedConfigOwned = isMpvOptionOwnedByConfig("speed")
  val audioFiltersConfigOwned = isMpvOptionOwnedByConfig("af")
  val gesturePreferences = koinInject<GesturePreferences>()
  val audioSeekDuration by gesturePreferences.doubleTapToSeekDuration.collectAsState()
  val paused by PlaybackSession.propBoolean["pause"].collectAsState()
  val playerActivity = LocalActivity.current as? PlayerActivity
  val nativePlaybackSnapshot by playerActivity?.nativePlaybackSnapshot?.collectAsState()
    ?: remember { mutableStateOf(NativePlaybackSnapshot()) }
  val nativeEngineActive = playerActivity?.isNativeEngineActive() == true
  var optimisticIsPlaying by remember { mutableStateOf<Boolean?>(null) }
  LaunchedEffect(paused) {
    if (paused != null) optimisticIsPlaying = null
  }
  val duration by PlaybackSession.propInt["duration"].collectAsState()
  val preciseDuration by viewModel.preciseDuration.collectAsState()
  val playbackState by PlaybackSession.state.collectAsStateWithLifecycle()
  val queueState by PlaybackSession.queue.collectAsStateWithLifecycle()
  val currentItem = playbackState.currentItem ?: queueState.currentItem
  val isRadio = RadioMetadataPolicy.isRadio(
    queueIsM3u = queueState.isM3u,
    itemIsAudio = currentItem?.isDefinitelyAudioOnly() == true,
    streamUri = currentItem?.originalUri ?: currentItem?.playableUri,
    durationSeconds = duration ?: currentItem?.durationSeconds,
  )
  val activeBook by AudiobookPlayback.book.collectAsStateWithLifecycle()
  val audiobookChapters by AudiobookPlayback.chapters.collectAsStateWithLifecycle()
  val audiobook = activeBook?.takeIf { it.book.id == currentItem?.audiobook?.bookId }
  val isAudiobook = currentItem?.audiobook != null
  fun isTransientTransportTitle(value: String?): Boolean {
    val normalized = value?.trim()?.uppercase(Locale.ROOT).orEmpty()
    return normalized.isBlank() || normalized.contains("/API/") || normalized.contains("/ITEMS/") ||
      normalized.contains("/FILE/") || normalized.startsWith("DEV/") || normalized.contains("AUDIOBOOKSHELF") && normalized.contains("HTTP")
  }
  // Stats are video-only. Hide them if a previous video left them up; a bare toggle here would
  // turn them ON for a fresh music session (the stats page seen over a FLAC mid-minimize).
  LaunchedEffect(currentItem?.stableId, currentItem?.isDefinitelyAudioOnly()) {
    if (currentItem?.isDefinitelyAudioOnly() == true) StatsLuaOverlay.hide()
  }
  val playlistItems by viewModel.playlistItems.collectAsState()
  val filteredPlaylist =
    remember(playlistItems) {
      playlistItems.filter { it.isAudio }
    }

  var showInPlaceLyrics by rememberSaveable { mutableStateOf(false) }
  var wasLyricsActiveBeforeLandscape by rememberSaveable { mutableStateOf(false) }
  var isStandbyActive by remember { mutableStateOf(false) }
  var isLyricsFullscreen by remember { mutableStateOf(false) }
  var lastUserInteractionTime by remember { mutableLongStateOf(System.currentTimeMillis()) }

  val resetInactivityTimer = {
    lastUserInteractionTime = System.currentTimeMillis()
    isStandbyActive = false
    isLyricsFullscreen = false
  }

  BackHandler(enabled = isStandbyActive || isLyricsFullscreen) {
    if (isLyricsFullscreen) {
      showInPlaceLyrics = false
    }
    resetInactivityTimer()
  }

  val currentPath by PlaybackSession.propString["path"].collectAsState()
  val currentStreamFilename by PlaybackSession.propString["stream-open-filename"].collectAsState()
  val mediaPath = currentPath?.takeIf { it.isNotBlank() } ?: currentStreamFilename
  val currentMediaSource =
    currentItem?.originalUri?.takeIf { it.isNotBlank() }
      ?: currentItem?.playableUri?.takeIf { it.isNotBlank() }
      ?: mediaPath

  val audioCodec by PlaybackSession.propString["audio-codec-name"].collectAsState()
  val sampleRate by PlaybackSession.propInt["audio-params/samplerate"].collectAsState()
  val audioFormat by PlaybackSession.propString["audio-params/format"].collectAsState()
  val bitsPerSample by PlaybackSession.propString["metadata/by-key/BITS_PER_SAMPLE"].collectAsState()
  val bitsPerSampleAlt by PlaybackSession.propString["metadata/by-key/bits_per_sample"].collectAsState()
  // mpvrx also checks bits_per_raw_sample / bit_depth / bitdepth tags before trusting decoder output.
  val trackBitDepthTags = listOf(
    PlaybackSession.propString["metadata/by-key/BITS_PER_RAW_SAMPLE"],
    PlaybackSession.propString["metadata/by-key/bits_per_raw_sample"],
    PlaybackSession.propString["metadata/by-key/BIT_DEPTH"],
    PlaybackSession.propString["metadata/by-key/bitdepth"],
  ).map { it.collectAsState().value.orEmpty() }
  val audioBitrateProp by PlaybackSession.propInt["audio-bitrate"].collectAsState()
  val generalBitrateProp by PlaybackSession.propInt["bitrate"].collectAsState()
  val playbackSpeed by PlaybackSession.propFloat["speed"].collectAsState()

  val cleanCodecName =
    remember(audioCodec, mediaPath) {
      val codec = audioCodec?.lowercase().orEmpty()
      val ext = mediaPath?.fileExtension().orEmpty().uppercase()
      when {
        codec.contains("flac") -> "FLAC"
        codec.contains("alac") -> "ALAC"
        codec.contains("mp3") -> "MP3"
        codec.contains("aac") -> "AAC"
        codec.contains("opus") -> "OPUS"
        codec.contains("vorbis") -> "VORBIS"
        codec.contains("wavpack") -> "WAVPACK"
        codec.contains("ape") -> "APE"
        codec.contains("dsd") -> "DSD"
        codec.contains("pcm") -> if (ext in setOf("WAV", "AIFF", "AIF")) ext else "PCM"
        codec.contains("wma") -> "WMA"
        codec.isNotBlank() && codec.length <= 10 && !codec.contains("/") && !codec.contains(":") -> codec.uppercase()
        ext.isNotBlank() -> ext
        else -> ""
      }
    }

  val isLosslessCodecOrExt =
    remember(audioCodec, mediaPath) {
      val codec = audioCodec?.lowercase().orEmpty()
      val ext = mediaPath?.fileExtension().orEmpty()
      codec.contains("flac") ||
        codec.contains("alac") ||
        codec.contains("pcm") ||
        codec.contains("wavpack") ||
        codec.contains("ape") ||
        codec.contains("dsd") ||
        codec.contains("tak") ||
        ext in setOf("flac", "wav", "aiff", "aif", "alac", "ape", "dsf", "dff")
    }

  val isHiRes =
    remember(sampleRate, isLosslessCodecOrExt) {
      isLosslessCodecOrExt && (sampleRate ?: 0) >= 88200
    }

  var showLosslessDetails by remember { mutableStateOf(false) }

  LaunchedEffect(currentItem?.stableId, mediaPath) {
    showLosslessDetails = false
  }

  val fullLosslessDetailString =
    remember(isHiRes, sampleRate, audioFormat, bitsPerSample, bitsPerSampleAlt, trackBitDepthTags, audioCodec, audioBitrateProp, generalBitrateProp, cleanCodecName, isLosslessCodecOrExt) {
      val baseLabel = if (isHiRes) "HI-RES LOSSLESS" else "LOSSLESS"
      val sr = sampleRate ?: 0
      val khzStr =
        if (sr > 0) {
          val khz = sr / 1000f
          if (sr % 1000 == 0) "${sr / 1000} kHz" else String.format(java.util.Locale.US, "%.1f kHz", khz)
        } else {
          ""
        }

      // mpvrx: audio-params/format (s32/flt) is decoder storage, not source depth — never
      // present it as bit depth. Only a real per-track tag (BITS_PER_SAMPLE etc.) counts.
      val bps = bitsPerSample?.takeIf { it.isNotBlank() } ?: bitsPerSampleAlt?.takeIf { it.isNotBlank() }
      val bitrate = audioBitrateProp?.takeIf { it > 0 } ?: generalBitrateProp?.takeIf { it > 0 }
      val kbpsStr = bitrate?.let { "${it / 1000} kbps" }.orEmpty()
      val taggedBitDepth =
        bps?.trim()?.toIntOrNull()?.takeIf { it in 1..64 }
          ?: trackBitDepthTags.firstNotNullOfOrNull { it.trim().toIntOrNull()?.takeIf { d -> d in 1..64 } }
      val bitStr =
        when {
          taggedBitDepth != null -> "$taggedBitDepth-bit"
          isHiRes -> "24-bit"
          isLosslessCodecOrExt -> "16-bit"
          else -> ""
        }

      val specsStr =
        when {
          bitStr.isNotBlank() && khzStr.isNotBlank() -> "$bitStr/$khzStr"
          khzStr.isNotBlank() -> khzStr
          bitStr.isNotBlank() -> bitStr
          else -> ""
        }

      val codecName = audioCodec?.uppercase().orEmpty()
      if (isLosslessCodecOrExt) {
        buildString {
          append(baseLabel)
          if (specsStr.isNotBlank()) append(" - ").append(specsStr)
          if (codecName.isNotBlank()) append(" ").append(codecName)
        }
      } else {
        val baseLabel = cleanCodecName.ifBlank { "AUDIO" }
        if (kbpsStr.isNotBlank() && khzStr.isNotBlank()) "$baseLabel - $kbpsStr/${khzStr}"
        else if (kbpsStr.isNotBlank()) "$baseLabel - $kbpsStr"
        else if (khzStr.isNotBlank()) "$baseLabel - $khzStr"
        else baseLabel
      }
    }

  val collapsedAudioBadgeLabel =
    remember(isAudiobook, audiobook?.book?.id, isHiRes, isLosslessCodecOrExt, cleanCodecName) {
      if (isAudiobook && audiobook == null) {
        ""
      } else {
        when {
          isHiRes -> "HI-RES LOSSLESS"
          isLosslessCodecOrExt -> "LOSSLESS"
          cleanCodecName.isNotBlank() && !isTransientTransportTitle(cleanCodecName) -> cleanCodecName
          else -> ""
        }
      }
    }

  val stationHeaderState by PlaybackSession.radioHeaders.collectAsStateWithLifecycle()
  val stationHeaders = stationHeaderState?.takeIf { it.first == currentItem?.stableId }?.second
  val rawIcyName by PlaybackSession.propString["metadata/by-key/icy-name"].collectAsState()
  val rawIcyLogo by PlaybackSession.propString["metadata/by-key/icy-logo"].collectAsState()
  val rawStreamTitle by PlaybackSession.propString["metadata/by-key/Title"].collectAsState()
  val rawStreamTitleAlt by PlaybackSession.propString["metadata/by-key/TITLE"].collectAsState()
  val rawStreamTitleLower by PlaybackSession.propString["metadata/by-key/title"].collectAsState()
  val rawIcyTitle by PlaybackSession.propString["metadata/by-key/icy-title"].collectAsState()
  val rawIcyTitleAlt by PlaybackSession.propString["metadata/icy-title"].collectAsState()
  val rawRadioArtist by PlaybackSession.propString["metadata/by-key/Artist"].collectAsState()
  val rawRadioArtistUpper by PlaybackSession.propString["metadata/by-key/ARTIST"].collectAsState()
  val rawRadioArtistLower by PlaybackSession.propString["metadata/by-key/artist"].collectAsState()
  val rawStreamArtwork by PlaybackSession.propString["metadata/by-key/Artwork"].collectAsState()
  val rawStreamArtworkAlt by PlaybackSession.propString["metadata/by-key/artwork"].collectAsState()
  val streamPicture by PlaybackSession.propString["metadata/by-key/METADATA_BLOCK_PICTURE"].collectAsState()
  val streamPictureAlt by PlaybackSession.propString["metadata/by-key/metadata_block_picture"].collectAsState()
  val encodedPicture = streamPicture?.takeIf { it.isNotBlank() } ?: streamPictureAlt?.takeIf { it.isNotBlank() }
  val decodedStreamCover by produceState<Pair<String, Bitmap>?>(null, encodedPicture) {
    value = null
    if (!encodedPicture.isNullOrBlank()) {
      value = withContext(Dispatchers.IO) {
        app.infinity.mpvz.ui.player.RadioArtworkDecoder.decode(encodedPicture)?.let { encodedPicture to it }
      }
    }
  }
  val streamCover = decodedStreamCover?.takeIf { it.first == encodedPicture }?.second

  val sourceArtworkUri =
    audiobook?.book?.coverUri?.takeIf { it.isNotBlank() }
      ?: currentItem?.artworkUri?.takeIf { it.isNotBlank() }
      ?: filteredPlaylist.firstOrNull { it.isPlaying || it.path == mediaPath || it.uri.toString() == mediaPath }?.tvgLogo?.takeIf { it.isNotBlank() }
      ?: (rawIcyLogo ?: stationHeaders?.icyLogo).takeIf { isRadio && RadioMetadataPolicy.isHttpUrl(it) }
  val radioPresentation = RadioMetadataPolicy.presentation(
    stationTitle = rawIcyName ?: stationHeaders?.icyName ?: currentItem?.title,
    streamTitle = rawStreamTitle?.takeIf { it.isNotBlank() } ?: rawStreamTitleAlt?.takeIf { it.isNotBlank() }
      ?: rawStreamTitleLower?.takeIf { it.isNotBlank() }
      ?: RadioMetadataPolicy.trackFromMediaTitle(mediaTitle, rawIcyName ?: stationHeaders?.icyName ?: currentItem?.title),
    streamArtist = rawRadioArtist ?: rawRadioArtistUpper ?: rawRadioArtistLower,
    icyTitle = rawIcyTitle ?: rawIcyTitleAlt,
    explicitArtwork = sourceArtworkUri,
    metadataArtwork = rawStreamArtwork ?: rawStreamArtworkAlt ?: rawIcyLogo ?: stationHeaders?.icyLogo,
  )

  val currentArtworkUri = if (isRadio) radioPresentation.artworkUri else sourceArtworkUri
  // mpv reports descriptor-loaded local files as fd:// or fdclose://, which no retriever can
  // reopen; prefer the queue item's content:// or file:// source for embedded artwork instead.
  val durableAudioSource =
    MusicArtworkPolicy.selectDurableTrackSource(
      currentMediaSource?.takeIf { isAudiobook },
      currentItem?.originalUri,
      currentItem?.favoritePath,
      mediaPath,
      currentMediaSource,
    )
  val currentAudioPresentation =
    rememberAudioPresentationMetadata(
      pathOrUri = durableAudioSource,
      artworkUri = currentArtworkUri,
      fallbackTrackPath = currentItem?.favoritePath,
    )
  val albumArtBitmap =
    when {
      isRadio -> streamCover ?: currentAudioPresentation?.artwork
      currentAudioPresentation?.isSharedFallback == true -> streamCover ?: currentAudioPresentation.artwork
      else -> currentAudioPresentation?.artwork ?: streamCover
    }

  fun cleanSongTitle(
    title: String,
    artist: String?,
  ): String {
    val titleWithoutExt = title.stripAudioExtension()
    if (!artist.isNullOrBlank() && artist != "Unknown Artist") {
      val prefixes = listOf("$artist - ", "$artist – ", "$artist — ", "$artist- ", "$artist : ")
      for (prefix in prefixes) {
        if (titleWithoutExt.startsWith(prefix, ignoreCase = true)) {
          return titleWithoutExt.substring(prefix.length).trim()
        }
      }
      val suffixes = listOf(" - $artist", " – $artist", " — $artist", " -$artist")
      for (suffix in suffixes) {
        if (titleWithoutExt.endsWith(suffix, ignoreCase = true)) {
          return titleWithoutExt.substring(0, titleWithoutExt.length - suffix.length).trim()
        }
      }
    }
    return titleWithoutExt
  }

  var lastValidTitle by remember(currentItem?.stableId) {
    mutableStateOf(
      currentItem?.title?.takeIf { it.isNotBlank() }?.stripAudioExtension()
        ?: mediaTitle?.takeIf { it.isNotBlank() }?.stripAudioExtension()
        ?: "Audio Track",
    )
  }
  LaunchedEffect(currentItem?.stableId, currentItem?.title, mediaTitle, isRadio, stationHeaders, rawIcyName, rawStreamTitle, rawStreamTitleAlt, rawStreamTitleLower, rawIcyTitle, rawIcyTitleAlt, rawRadioArtist, rawRadioArtistUpper, rawRadioArtistLower) {
    val updatedTitle = if (isRadio) {
      radioPresentation.title
    } else if (currentItem?.audiobook != null) {
      currentItem.title?.takeUnless(::isTransientTransportTitle)
    } else {
      currentItem?.title?.takeUnless(::isTransientTransportTitle)
        ?: mediaTitle?.takeUnless(::isTransientTransportTitle)
    }
    if (!updatedTitle.isNullOrBlank()) {
      lastValidTitle = updatedTitle.stripAudioExtension()
    }
  }

  val context = LocalContext.current
  val rawArtist by PlaybackSession.propString["metadata/by-key/Artist"].collectAsState()
  val rawArtistUpper by PlaybackSession.propString["metadata/by-key/ARTIST"].collectAsState()
  val rawArtistLower by PlaybackSession.propString["metadata/by-key/artist"].collectAsState()
  val rawArtistAlt by PlaybackSession.propString["metadata/artist"].collectAsState()
  val rawAlbumArtist by PlaybackSession.propString["metadata/by-key/album_artist"].collectAsState()
  val rawPerformer by PlaybackSession.propString["metadata/by-key/PERFORMER"].collectAsState()
  val retrievedArtist = currentAudioPresentation?.artist
  // Tapping the artist line opens this artist's songs right here, over the player.
  var showArtistSongs by remember { mutableStateOf(false) }

  val displayArtist =
    remember(isRadio, radioPresentation, stationHeaders, rawIcyName, audiobook?.book?.author, currentItem?.title, currentItem?.artist, rawArtist, rawArtistUpper, rawArtistLower, rawArtistAlt, rawAlbumArtist, rawPerformer, retrievedArtist) {
      if (isRadio) {
        // A playlist description is not a song artist. Show only stream-supplied artists;
        // the station name or an honest live label is the fallback when none is supplied.
        val station = rawIcyName ?: stationHeaders?.icyName ?: currentItem?.title
        radioPresentation.artist ?: station?.takeIf { it != radioPresentation.title }
          ?: "No track details provided by this station"
      } else {
        sequenceOf(audiobook?.book?.author, currentItem?.artist, rawArtist, rawArtistUpper, rawArtistLower, rawArtistAlt, rawAlbumArtist, rawPerformer, retrievedArtist)
          .filterNotNull().firstOrNull { it.isNotBlank() } ?: "Unknown Artist"
      }
    }

  val audioPreferences = koinInject<AudioPreferences>()
  val appearancePreferences = koinInject<AppearancePreferences>()
  val audioVisualizerStyle by audioPreferences.audioVisualizerStyle.collectAsState()
  val audioWavySeekbar by audioPreferences.audioWavySeekbar.collectAsState()
  val audioPaletteBackground by audioPreferences.audioPaletteBackground.collectAsState()
  val audioStandbyMode by audioPreferences.audioStandbyMode.collectAsState()
  val backgroundPlaybackEnabled by audioPreferences.audioBackgroundPlayback.collectAsState()
  fun toggleAudioBackgroundPlayback() {
    val activity = context as? PlayerActivity
    if (activity != null) {
      activity.toggleAudioBackgroundPlayback()
    } else {
      val enabled = !backgroundPlaybackEnabled
      if (!MediaPlaybackService.setAudioBackgroundPlaybackPreference(enabled)) {
        audioPreferences.audioBackgroundPlayback.set(enabled)
      }
    }
  }
  val playerControlsTheme by appearancePreferences.playerControlsTheme.collectAsState()
  val liquidGlassSurfaces by appearancePreferences.liquidGlassSurfaces.collectAsState()
  val glassSurfaceOpacity by appearancePreferences.glassSurfaceOpacity.collectAsState()
  val glassSurfaceHighlight by appearancePreferences.glassSurfaceHighlight.collectAsState()
  val customThemes by appearancePreferences.customThemes.collectAsState()
  val activeCustomThemeId by appearancePreferences.activeCustomThemeId.collectAsState()
  val colorScheme = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val shapes = MaterialTheme.shapes
  fun contrastRatio(foreground: Color, background: Color): Float {
    val lighter = maxOf(foreground.luminance(), background.luminance())
    val darker = minOf(foreground.luminance(), background.luminance())
    return (lighter + 0.05f) / (darker + 0.05f)
  }
  val musicPlayerColorScheme =
    if (customThemes.any { it.id == activeCustomThemeId } &&
      contrastRatio(colorScheme.primary, colorScheme.inverseSurface) >= 4.5f
    ) {
      colorScheme.copy(
        onSurface = colorScheme.primary,
        onSurfaceVariant = colorScheme.primary,
      )
    } else {
      colorScheme
    }
  val palette =
    remember(colorScheme) {
      VisualizerPalette(
        background = colorScheme.surface.toArgb(),
        primary = colorScheme.primary.toArgb(),
        secondary = colorScheme.secondary.toArgb(),
        tertiary = colorScheme.tertiary.toArgb(),
      )
    }
  val visualizerPalette by produceState(
    initialValue = palette,
    key1 = albumArtBitmap,
    key2 = palette,
  ) {
    val artwork = albumArtBitmap
    val artworkVariant =
      when {
        artwork == null -> null
        artwork === streamCover && !encodedPicture.isNullOrBlank() -> "stream:${encodedPicture.hashCode()}"
        currentAudioPresentation?.isSharedFallback == true -> "shared"
        else -> "primary"
      }
    val basePaletteKey = AudioPalettePolicy.cacheIdentity(
      pathOrUri = durableAudioSource,
      artworkUri = currentArtworkUri,
    )
    val paletteKey = if (basePaletteKey != null && artworkVariant != null) "$basePaletteKey#$artworkVariant" else null
    value =
      if (artwork == null || paletteKey == null) {
        palette
      } else {
        withContext(Dispatchers.Default) {
          // Music glass consumes only these true-color tints; artwork never enters
          // the glass scene or shader.
          AudioVisualizerPaletteCache.get(paletteKey)
            ?: runCatching { artworkVisualizerPalette(artwork, palette) }
              .getOrDefault(palette)
              .also { AudioVisualizerPaletteCache.put(paletteKey, it) }
        }
      }
  }
  LaunchedEffect(visualizerPalette.primary, visualizerPalette.secondary) {
    onGlassPaletteChanged(visualizerPalette.primary, visualizerPalette.secondary)
  }

   // MPV's pause property is not authoritative after a native Media3 handoff. Use the native
   // snapshot while that engine owns the item, otherwise fall back to MPV's transport state.
   val isPlaying = if (nativeEngineActive) nativePlaybackSnapshot.isPlaying else optimisticIsPlaying ?: (paused == false)
   // An audiobook is one logical item. MPV still switches its source file at chapter
   // boundaries, but the seekbar must represent the complete book rather than the active file.
   val currentDurSec = if (isRadio) {
     0f
   } else if (isAudiobook && audiobook != null) {
     (audiobook.durationMs / 1000f).takeIf { it > 0f } ?: preciseDuration.takeIf { it > 0f } ?: duration?.toFloat() ?: 0f
   } else if (preciseDuration > 0f) preciseDuration else duration?.toFloat() ?: 0f
   val currentVolumePercent by viewModel.currentVolumePercent.collectAsState()
   val volumeScale = currentVolumePercent / 100f
   val visualizerFeatures = rememberAudioVisualizerFeatures(isPlaying, volumeScale)

  // Hardware buttons, Bluetooth devices and system panels can change STREAM_MUSIC without
  // going through the player's volume callbacks. Keep the visualizer's gain synchronized.
  LaunchedEffect(viewModel, isPlaying) {
    viewModel.syncCurrentVolumeState()
    while (isPlaying && isActive) {
      kotlinx.coroutines.delay(200L)
      viewModel.syncCurrentVolumeState()
    }
  }

  val repeatMode by viewModel.repeatMode.collectAsState()
  val shuffleEnabled by viewModel.shuffleEnabled.collectAsState()
  val playlistModeEnabled = viewModel.hasPlaylistSupport()
  val showVisualizer by viewModel.showVisualizerInAudioPlayer.collectAsState()
  val audioImmersiveArtwork by audioPreferences.audioImmersiveArtwork.collectAsState()
  val sheetShown by viewModel.sheetShown.collectAsState()
  val isSheetOpen = sheetShown != Sheets.None

  CanvasSpectrumCaptureEffect(
    enabled =
      showVisualizer &&
        !showInPlaceLyrics &&
        !isSheetOpen &&
        audioVisualizerStyle == AudioVisualizerStyle.Cuboid,
    features = visualizerFeatures,
  )

  val abLoop by viewModel.abLoopState.collectAsState()
  val abLoopA = abLoop.a
  val abLoopB = abLoop.b

  var addToPlaylistDialogOpen by rememberSaveable { mutableStateOf(false) }

  val playerPreferences = koinInject<PlayerPreferences>()
  val playlistRepository = koinInject<PlaylistRepository>()
  val jellyfinRepository = koinInject<JellyfinRepository>()
  val jellyfinServers by jellyfinRepository.allServers.collectAsState(initial = emptyList())
  val coroutineScope = rememberCoroutineScope()
  val activeTrackPath = mediaPath?.takeIf { it.isNotBlank() } ?: currentMediaSource

  val jellyfinInfo = remember(activeTrackPath, mediaPath) {
    val path = mediaPath?.takeIf { it.isNotBlank() } ?: activeTrackPath
    if (path.isNullOrBlank()) null
    else {
      val uri = runCatching { Uri.parse(path) }.getOrNull()
      if (uri == null) null
      else {
        val pathSegments = uri.pathSegments
        val mediaIndex = pathSegments.indexOfFirst {
          it.equals("Videos", ignoreCase = true) ||
            it.equals("Audio", ignoreCase = true) ||
            it.equals("Items", ignoreCase = true)
        }
        if (mediaIndex != -1 && mediaIndex + 1 < pathSegments.size) {
          val itemId = pathSegments[mediaIndex + 1]
          val apiKey = uri.getQueryParameter("api_key") ?: uri.getQueryParameter("ApiKey")
          val scheme = uri.scheme ?: "http"
          val authority = uri.encodedAuthority
          val subPathSegments = pathSegments.subList(0, mediaIndex)
          val baseUrl = if (authority != null) {
            if (subPathSegments.isEmpty()) "$scheme://$authority"
            else "$scheme://$authority/" + subPathSegments.joinToString("/")
          } else null
          if (itemId.isNotBlank() && baseUrl != null) {
            Triple(baseUrl, itemId, apiKey)
          } else null
        } else null
      }
    }
  }

  val activeJellyfinServer = remember(jellyfinServers, jellyfinInfo) {
    if (jellyfinInfo == null) null
    else {
      jellyfinServers.firstOrNull { s ->
        s.serverUrl.contains(runCatching { Uri.parse(jellyfinInfo.first).host.orEmpty() }.getOrDefault("")) ||
          (!jellyfinInfo.third.isNullOrBlank() && s.accessToken == jellyfinInfo.third)
      } ?: jellyfinServers.firstOrNull()
    }
  }

  var jellyfinFavoriteOverride by remember(activeTrackPath, mediaPath) { mutableStateOf<Boolean?>(null) }

  LaunchedEffect(activeJellyfinServer, jellyfinInfo?.second) {
    val server = activeJellyfinServer
    val itemId = jellyfinInfo?.second
    if (server != null && !itemId.isNullOrBlank()) {
      val item = withContext(Dispatchers.IO) {
        jellyfinRepository.getItem(server, itemId).getOrNull()
      }
      if (item != null) {
        jellyfinFavoriteOverride = item.isFavorite
      }
    }
  }

  // Favourites must be keyed the same way everywhere: the notification heart stores the queue
  // item's stable library path (favoritePath), while mpv's "path" for music is the content://
  // playback URI. Using favoritePath here keeps both hearts on one liked-songs entry.
  val favoriteTrackPath =
    remember(activeTrackPath, mediaPath) {
      PlaybackSession.queue.value.currentItem?.favoritePath?.takeIf { it.isNotBlank() }
        ?: mediaPath?.takeIf { it.isNotBlank() }
        ?: activeTrackPath.orEmpty()
    }

  val isCurrentTrackFavoriteLocal by remember(favoriteTrackPath) {
    playlistRepository.observeIsFavorite(favoriteTrackPath, isAudio = true)
  }.collectAsState(initial = false)

  val isCurrentTrackFavorite = jellyfinFavoriteOverride ?: isCurrentTrackFavoriteLocal

  val seekbarStyle by appearancePreferences.seekbarStyle.collectAsState()
  val invertDuration by playerPreferences.invertDuration.collectAsState()
  val showChapterIndicators by playerPreferences.showChapterIndicators.collectAsState()
  val chapters by viewModel.chapters.collectAsState()
  val seekbarChapters =
    remember(chapters, showChapterIndicators) {
      if (showChapterIndicators) chapters.toImmutableList() else persistentListOf()
    }

  LaunchedEffect(Unit) {
    viewModel.refreshPlaylistItems()
  }

  val isAudioOnly by viewModel.isAudioOnly.collectAsState()

  val configuration = LocalConfiguration.current
  val isPortrait = configuration.orientation == Configuration.ORIENTATION_PORTRAIT
  val isTablet = configuration.smallestScreenWidthDp >= 600
  val isTabletLandscape = !isPortrait && isTablet
  // mpvrx's compact-landscape rule: short display heights shrink the transport row.
  val isCompactLandscape = !isPortrait && configuration.screenHeightDp < 480
  val isTabletPortrait = isPortrait && (isTablet || configuration.screenWidthDp >= 600)
  val hostPlayerView = androidx.compose.ui.platform.LocalView.current
  val transitionViewportWidthPx = with(LocalDensity.current) { configuration.screenWidthDp.dp.toPx() }
  val miniArtworkSizePx = with(LocalDensity.current) { 48.dp.toPx() }
  val audioStandbyDelaySeconds by audioPreferences.audioStandbyDelaySeconds.collectAsState()

  LaunchedEffect(audioStandbyMode, audioStandbyDelaySeconds, isPlaying, isPortrait, lastUserInteractionTime) {
    isStandbyActive = false
    if (audioStandbyMode && isPlaying) {
      kotlinx.coroutines.delay(audioStandbyDelaySeconds.coerceIn(1, 60) * 1000L)
      isStandbyActive = true
    }
  }

  // In-place lyrics go fullscreen after 5 s without input, even when standby is off.
  LaunchedEffect(showInPlaceLyrics, isPlaying, isTabletLandscape, lastUserInteractionTime) {
    if (showInPlaceLyrics && !isTabletLandscape && isPlaying) {
      kotlinx.coroutines.delay(5_000L)
      isLyricsFullscreen = true
    } else {
      isLyricsFullscreen = false
    }
  }

  val ambientModeEnabled by audioPreferences.audioAmbientMode.collectAsState()
  val ambientSatBoost by viewModel.ambientSatBoost.collectAsState()
  val ambientWarmth by viewModel.ambientWarmth.collectAsState()

  val ambientColors by produceState<Pair<Color, Color>?>(
    initialValue = null,
    key1 = albumArtBitmap,
    key2 = listOf(ambientModeEnabled, audioPaletteBackground, showVisualizer, showInPlaceLyrics, ambientSatBoost, ambientWarmth),
  ) {
    if (!audioPaletteBackground || !ambientModeEnabled || albumArtBitmap == null) {
      value = null
      return@produceState
    }
    // The AmbientSheet's colour controls drive the mpv video shader, which never runs for
    // audio-only items. Apply the same saturation/warmth here so the music player's palette
    // responds to them too.
    fun applyMusicAmbientTweaks(color: Color): Color {
      val hsv = FloatArray(3)
      android.graphics.Color.colorToHSV(color.copy(alpha = 1f).toArgb(), hsv)
      hsv[1] = (hsv[1] * ambientSatBoost).coerceIn(0f, 1f)
      if (ambientWarmth > 0f) {
        hsv[0] = (hsv[0] + 12f * ambientWarmth) % 360f
        hsv[2] = (hsv[2] * (1f + 0.15f * ambientWarmth)).coerceIn(0f, 1f)
      } else if (ambientWarmth < 0f) {
        hsv[0] = (hsv[0] + 360f + 14f * ambientWarmth) % 360f
        hsv[2] = (hsv[2] * (1f + 0.10f * ambientWarmth)).coerceIn(0f, 1f)
      }
      return Color(android.graphics.Color.HSVToColor(hsv)).copy(alpha = color.alpha)
    }
    withContext(Dispatchers.Default) {
      runCatching {
        val palette = Palette.from(albumArtBitmap).maximumColorCount(16).generate()
        val dominant = palette.getDominantColor(0)
        val muted = palette.getMutedColor(0)
        val darkMuted = palette.getDarkMutedColor(0)
        val vibrant = palette.getVibrantColor(0)
        val darkVibrant = palette.getDarkVibrantColor(0)
        val base = vibrant.takeIf { it != 0 } ?: dominant.takeIf { it != 0 } ?: muted
        val accent = darkVibrant.takeIf { it != 0 }
          ?: muted.takeIf { it != 0 }
          ?: darkMuted.takeIf { it != 0 }
          ?: base
        if (base == 0 && accent == 0) return@runCatching null

        // Keep the extracted colors visibly present over the surface while retaining enough
        // transparency for foreground controls and artwork to remain readable.
        fun neutralizeYellowCast(c: Color): Color {
          val hsv = FloatArray(3)
          android.graphics.Color.colorToHSV(c.copy(alpha = 1f).toArgb(), hsv)
          if (hsv[0] in 34f..78f) {
            hsv[1] = (hsv[1] * 0.35f).coerceAtMost(0.28f)
            hsv[2] = (hsv[2] * 0.72f).coerceAtMost(0.65f)
          }
          return Color(android.graphics.Color.HSVToColor(hsv)).copy(alpha = c.alpha)
        }
        val topColor = neutralizeYellowCast(applyMusicAmbientTweaks(Color(if (base != 0) base else accent))).copy(alpha = 0.34f)
        val bottomColor = neutralizeYellowCast(applyMusicAmbientTweaks(Color(if (accent != 0) accent else base))).copy(alpha = 0.22f)
        Pair(topColor, bottomColor)
      }.onSuccess { colors ->
        value = colors
      }.onFailure {
        value = null
      }
    }
  }

  val targetTopColor = ambientColors?.first ?: Color.Transparent
  val targetBottomColor = ambientColors?.second ?: Color.Transparent

  val animatedAmbientTop: Color by animateColorAsState(
    targetValue = targetTopColor,
    animationSpec = tween(durationMillis = 800),
    label = "ambient_top_color",
  )

  val animatedAmbientBottom: Color by animateColorAsState(
    targetValue = targetBottomColor,
    animationSpec = tween(durationMillis = 800),
    label = "ambient_bottom_color",
  )
  val edgeToEdgeVisualizer = isPortrait && showVisualizer && !showInPlaceLyrics && !isStandbyActive
  // Immersive layer (ported from upstream player): full-bleed artwork behind the whole
  // portrait scene while the live visualizer / lyrics are off. Same gate as upstream.
  val showImmersiveArtwork =
    isPortrait &&
      audioImmersiveArtwork &&
      !showVisualizer &&
      !showInPlaceLyrics &&
      !isStandbyActive &&
      (albumArtBitmap != null || MusicArtworkPolicy.isRemoteArtworkUrl(currentArtworkUri) || currentAudioPresentation?.motionArtwork != null)
  val isDarkPlayerSurface = MaterialTheme.colorScheme.background.luminance() < 0.5f
  val immersiveHeaderContentColor = if (isDarkPlayerSurface) Color.White else MaterialTheme.colorScheme.onSurface
  val standbyVisualizerBoundary = isStandbyActive && isPortrait && showVisualizer
  val visualizerUsesFullTopAndSides = edgeToEdgeVisualizer || standbyVisualizerBoundary
  val controlsSidePadding = if (edgeToEdgeVisualizer) 16.dp else 0.dp
  // Full player and browser mini-player are separate Activity surfaces. Keep the
  // gesture presentation-only and hand off through the existing back path after
  // the settled animation; PlaybackSession owns audio, queue, artwork and item.
  // A pending open-from-mini request starts minimized, so the zero-animation launch never
  // shows one full-size frame before the expansion.
  var miniGesture by remember {
    mutableStateOf(
      if ((playerActivity?.audioOpenFromMiniRequest?.intValue ?: 0) > 0) MiniPlayerGestureState(1f, MiniPlayerSettle.Mini)
      else MiniPlayerGestureState(),
    )
  }
  var settleTarget by remember { mutableStateOf<Float?>(null) }
  var settleStart by remember { mutableStateOf(0f) }
  var settleGeneration by remember { mutableIntStateOf(0) }
  var playerOrigin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
  val settleAnimation = remember { Animatable(0f) }
  val currentOnBackPress by androidx.compose.runtime.rememberUpdatedState(onBackPress)
  var playerHeightPx by remember { mutableFloatStateOf(0f) }
  var playerWidthPx by remember { mutableFloatStateOf(0f) }
  var fullArtworkBounds by remember { mutableStateOf<MiniPlayerArtworkTarget?>(null) }
  // Mornye-style handoff state: programmatic runs (minimize button, open from the mini
  // player) ease over 300/400 ms; finger releases keep the linear mapping and settle fast.
  var settleProgrammatic by remember { mutableStateOf(false) }
  BackHandler(enabled = !isStandbyActive && !isLyricsFullscreen && inAppSheet == null) {
    if (settleTarget == null) {
      settleStart = miniGesture.progress.coerceIn(0f, 1f)
      settleProgrammatic = true
      settleTarget = 1f
      settleGeneration++
    } else {
      currentOnBackPress()
    }
  }
  var transitionTranslucent by remember { mutableStateOf(false) }
  var lastDragDownward by remember { mutableStateOf(false) }
  // Finger velocity at release (px/s, down positive); the settle spring starts from it.
  var settleReleaseVelocityY by remember { mutableFloatStateOf(0f) }
  // The single flying cover is drawn only while the real cover is on screen (not the visualizer).
  var coverShown by remember { mutableStateOf(false) }
  val pageContentCoordinates = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
  var coverLocalBounds by remember { mutableStateOf<MusicMinimizeTransitionPolicy.Rect?>(null) }
  // Finger-locked travel: the page's top edge moves exactly as far as the finger.
  val morphTravelPx: () -> Float = {
    MusicMinimizeTransitionPolicy.dragTravelPx(
      pageTop = playerOrigin.y,
      miniTop = MusicMinimizeTransitionPolicy.currentAnchor(
        hostPlayerView.width.toFloat(), hostPlayerView.width.toFloat(), hostPlayerView.height.toFloat())?.top,
      pageHeight = playerHeightPx,
    )
  }
  val releaseToTarget: (Float) -> Unit = { velocityY ->
    settleReleaseVelocityY = velocityY
    val target = MusicMinimizeTransitionPolicy.releaseTargetMiniProgress(
      miniProgress = miniGesture.progress,
      velocityYPxPerSecond = velocityY,
      pageHeightPx = playerHeightPx,
      movingDown = velocityY > 0f || (velocityY == 0f && lastDragDownward),
    )
    settleStart = miniGesture.progress
    miniGesture = miniGesture.copy(settled = if (target >= 1f) MiniPlayerSettle.Mini else MiniPlayerSettle.Full)
    settleProgrammatic = false
    settleTarget = target
    settleGeneration++
  }
  val releaseWatchdogScope = rememberCoroutineScope()
  var releaseWatchdogJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
  val nestedGestureController = remember {
    MiniPlayerDragController(
      state = { miniGesture },
      setState = { next ->
        if (!transitionTranslucent) {
          transitionTranslucent = playerActivity?.setAudioTransitionTranslucent(true) == true
        }
        lastDragDownward = next.progress >= miniGesture.progress
        miniGesture = next
      },
      extentPx = { morphTravelPx() },
      settle = { velocityY ->
        releaseWatchdogJob?.cancel()
        releaseWatchdogJob = null
        releaseToTarget(velocityY)
      },
    )
  }
  val liveSheetDrag =
    when (val sheet = inAppSheet) {
      is BrowserMusicSheetState -> {
        // Hosted in the browser sheet: the sheet itself slides with the finger, so this page
        // stays untransformed (no scale, so the artwork is never stretched).
        Modifier.browserMusicSheetDrag(
          state = sheet,
          fromMiniPlayer = false,
          enabled = !isSheetOpen && !showInPlaceLyrics,
        )
      }
      is InAppMusicSheetState ->
        Modifier.inAppMusicSheetDrag(
          state = sheet,
          collapsing = true,
          enabled = sheet.isSettledOpen,
        )
      null -> Modifier.nestedScroll(nestedGestureController.nestedScrollConnection)
      else -> Modifier
    }
  // The input root is never transformed (the page layer below is), so its bounds are stable
  // mid-flight in both the Activity and the in-app sheet.
  val morphMeasure = Modifier.onGloballyPositioned {
    playerHeightPx = it.size.height.toFloat()
    playerWidthPx = it.size.width.toFloat()
    if (inAppSheet != null || (settleTarget == null && miniGesture.progress == 0f)) {
      val bounds = it.miniPlayerScreenBounds(hostPlayerView)
      playerOrigin = androidx.compose.ui.geometry.Offset(bounds.left, bounds.top)
    }
  }
  val activityMinimizeDrag =
    if (inAppSheet != null) {
      Modifier
    } else {
      Modifier
        .pointerInput(Unit) {
          // Release watchdog: observes (never consumes) every gesture. When the last finger
          // lifts and neither the root drag nor a nested child started a settle, the page
          // would stay frozen part-way (owner screenshot). Give the regular paths two frames
          // to dispatch, then settle from the current progress.
          awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            releaseWatchdogJob?.cancel()
            releaseWatchdogJob = null
            do {
              val event = awaitPointerEvent(PointerEventPass.Initial)
            } while (event.changes.any { it.pressed })
            releaseWatchdogJob = releaseWatchdogScope.launch {
              withFrameNanos { }
              withFrameNanos { }
              val progress = miniGesture.progress
              if (MusicMinimizeTransitionPolicy.needsReleaseSettle(settleTarget != null, progress) &&
                nestedGestureController.claimReleaseSettle()
              ) {
                releaseToTarget(0f)
              }
            }
          }
        }
        .pointerInput(Unit) {
          val velocityTracker = VelocityTracker()
          detectVerticalDragGestures(
            onDragStart = {
              releaseWatchdogJob?.cancel()
              releaseWatchdogJob = null
              velocityTracker.resetTracking()
              transitionTranslucent = playerActivity?.setAudioTransitionTranslucent(true) == true
              nestedGestureController.onRootDragStart()
              val progress = if (settleTarget != null) settleAnimation.value else miniGesture.progress
              settleTarget = null
              settleGeneration++
              miniGesture = miniGesture.copy(progress = progress)
            },
            onVerticalDrag = { change, dragAmount ->
              velocityTracker.addPosition(change.uptimeMillis, change.position)
              if (dragAmount > 0f || miniGesture.progress > 0f) {
                change.consume()
                if (dragAmount != 0f) lastDragDownward = dragAmount > 0f
                miniGesture = MiniPlayerGesturePolicy.drag(miniGesture, dragAmount, morphTravelPx())
              }
            },
            onDragEnd = {
              releaseWatchdogJob?.cancel()
              releaseWatchdogJob = null
              val velocityY = runCatching {
                velocityTracker.calculateVelocity().y
              }.getOrDefault(0f)
              releaseToTarget(velocityY)
            },
            onDragCancel = {
              if (nestedGestureController.onRootDragCancel()) {
                settleStart = miniGesture.progress
                settleProgrammatic = false
                settleTarget = 0f
                settleGeneration++
              }
            },
          )
        }
    }
  val gestureInputModifier = modifier
    .fillMaxSize()
    .then(morphMeasure)
    .then(liveSheetDrag)
    .then(activityMinimizeDrag)
  // The live page transform is applied by AudioPaletteGlassScene's modifier below
  // (pageTransitionLayer), never to this input-only root.
  LaunchedEffect(settleGeneration) {
    val generation = settleGeneration
    val target = settleTarget ?: return@LaunchedEffect
    if (!transitionTranslucent) {
      transitionTranslucent = playerActivity?.setAudioTransitionTranslucent(true) == true
    }
    settleAnimation.updateBounds(0f, 1f)
    settleAnimation.snapTo(settleStart)
    // One critically damped spring for every settle. A release continues at the finger's own
    // speed; a tap/Back/minimize-button run gets a kick so it moves on its first frame. The
    // 0..1 bounds stop it exactly on the mini rect or full screen, never past them.
    settleAnimation.animateTo(target,
      animationSpec = androidx.compose.animation.core.spring(
        dampingRatio = MusicMinimizeTransitionPolicy.SETTLE_DAMPING_RATIO,
        stiffness = MusicMinimizeTransitionPolicy.SETTLE_STIFFNESS,
      ),
      initialVelocity = MusicMinimizeTransitionPolicy.settleInitialVelocity(
        start = settleStart,
        target = target,
        programmatic = settleProgrammatic,
        releaseVelocityYPxPerSecond = settleReleaseVelocityY,
        travelPx = morphTravelPx(),
      ),
    )
    if (settleGeneration == generation && settleTarget == target) {
      miniGesture = if (target == 0f) MiniPlayerGesturePolicy.cancel()
        else MiniPlayerGestureState(1f, MiniPlayerSettle.Mini)
      if (target == 1f) {
        playerActivity?.onAudioMinimizePresentationComplete()
        currentOnBackPress()
      }
      // Settled fully open: stay translucent. Converting back to opaque and then translucent
      // again on the next drag is what showed black on the first frame and cost a binder
      // round trip mid-gesture. The opaque page still covers everything below.
      settleTarget = null
      settleProgrammatic = false
    }
  }
  // Arm window translucency once the music page has drawn, not on the first drag frame. The
  // conversion and the library redrawing underneath take a few frames; doing it mid-gesture is
  // what painted the first minimize black. Two frames keep it off the launch's first draw.
  LaunchedEffect(inAppSheet == null) {
    if (inAppSheet != null || transitionTranslucent) return@LaunchedEffect
    androidx.compose.runtime.withFrameNanos { }
    androidx.compose.runtime.withFrameNanos { }
    if (!transitionTranslucent) {
      transitionTranslucent = playerActivity?.setAudioTransitionTranslucent(true) == true
    }
  }
  // Leaving the music page inside the same Activity (e.g. the queue moved on to a video):
  // make the window opaque again so video never composites over the library.
  DisposableEffect(Unit) {
    onDispose {
      if (inAppSheet == null && playerActivity?.isFinishing == false) {
        playerActivity.setAudioTransitionTranslucent(false)
      }
    }
  }
  // PlayerActivity-hosted minimize: let the library show the real mini player under the fading
  // page from the first frame, so the morph lands on it instead of vanishing first.
  if (inAppSheet == null) {
    val activityMinimizing = miniGesture.progress > 0f
    LaunchedEffect(activityMinimizing) {
      app.infinity.mpvz.ui.browser.components.MusicMiniPlayerHandoff.onActivityMinimizeProgress(activityMinimizing)
    }
    DisposableEffect(Unit) {
      onDispose { app.infinity.mpvz.ui.browser.components.MusicMiniPlayerHandoff.onActivityPageDisposed() }
    }
  }
  // Back landed the page on the mini rect but the Activity stayed (a sheet or panel took Back,
  // or the background handoff failed): grow back to full rather than staying parked there.
  val minimizeAbortRequest = playerActivity?.audioMinimizeAbortRequest?.intValue ?: 0
  LaunchedEffect(minimizeAbortRequest) {
    if (minimizeAbortRequest == 0 || settleTarget != null || miniGesture.progress <= 0f) return@LaunchedEffect
    settleStart = miniGesture.progress
    settleProgrammatic = true
    settleTarget = 0f
    settleGeneration++
  }
  // Opened from the browser mini player: expand from the live mini rect over 400 ms.
  val openFromMiniRequest = playerActivity?.audioOpenFromMiniRequest?.intValue ?: 0
  var handledOpenFromMiniRequest by remember { mutableIntStateOf(0) }
  LaunchedEffect(openFromMiniRequest) {
    if (openFromMiniRequest == 0 || openFromMiniRequest == handledOpenFromMiniRequest) return@LaunchedEffect
    handledOpenFromMiniRequest = openFromMiniRequest
    val anchor = MusicMinimizeTransitionPolicy.currentAnchor(
      hostPlayerView.width.toFloat(), hostPlayerView.width.toFloat(), hostPlayerView.height.toFloat())
    if (anchor == null) {
      playerActivity?.setAudioTransitionTranslucent(false)
      transitionTranslucent = false
      return@LaunchedEffect
    }
    transitionTranslucent = true
    miniGesture = MiniPlayerGestureState(1f, MiniPlayerSettle.Mini)
    settleStart = 1f
    settleProgrammatic = true
    settleTarget = 0f
    settleGeneration++
  }
  // One frame of the handoff, or null for the plain slide fallback (no live anchor,
  // stale window geometry, or translucency unavailable).
  // 0 = full player, 1 = mini player. Read only from draw-phase lambdas, never in composition.
  val currentMiniProgress: () -> Float = {
    (if (inAppSheet != null) 1f - inAppSheet.progress
      else if (settleTarget == null) miniGesture.progress
      else if (settleAnimation.isRunning) settleAnimation.value else settleStart).coerceIn(0f, 1f)
  }
  val currentTransitionFrame: (Float, Float) -> MusicMinimizeTransitionPolicy.Frame? = { pageWidth, pageHeight ->
    val miniProgress = currentMiniProgress()
    val windowWidth = hostPlayerView.width.toFloat()
    val windowHeight = hostPlayerView.height.toFloat()
    val anchor = MusicMinimizeTransitionPolicy.currentAnchor(windowWidth, windowWidth, windowHeight)
    if (miniProgress <= 0f || pageWidth <= 0f || pageHeight <= 0f ||
      // The in-app sheet shares the browser's window, so the library is always behind it.
      MusicMinimizeTransitionPolicy.useSlideFallback(anchor, windowWidth, windowHeight, inAppSheet != null || transitionTranslucent)) {
      null
    } else {
      val a = anchor!!
      val mini = MusicMinimizeTransitionPolicy.Rect(a.left, a.top, a.width, a.height)
      val miniArt = a.artwork?.let { MusicMinimizeTransitionPolicy.Rect(it.left, it.top, it.width, it.height) } ?: mini
      val cover = coverLocalBounds?.let {
        MusicMinimizeTransitionPolicy.Rect(playerOrigin.x + it.left, playerOrigin.y + it.top, it.width, it.height)
      } ?: miniArt
      MusicMinimizeTransitionPolicy.frame(
        minimizeProgress = miniProgress,
        screen = MusicMinimizeTransitionPolicy.Rect(playerOrigin.x, playerOrigin.y, pageWidth, pageHeight),
        mini = mini,
        fullArtwork = cover,
        miniArtwork = miniArt,
      )
    }
  }
  var activeCoverOverride by remember { mutableStateOf<Bitmap?>(null) }
  // Shared with the cover carousel drag so the immersive background slides with the art.
  val animatableOffsetX = remember { Animatable(0f) }
    val nextItem = remember(filteredPlaylist, mediaPath) {
      val idx = filteredPlaylist.indexOfFirst { it.isPlaying || it.path == mediaPath || it.uri.toString() == mediaPath }
      if (idx in 0 until filteredPlaylist.lastIndex) filteredPlaylist[idx + 1] else null
    }

    val prevItem = remember(filteredPlaylist, mediaPath) {
      val idx = filteredPlaylist.indexOfFirst { it.isPlaying || it.path == mediaPath || it.uri.toString() == mediaPath }
      if (idx > 0) filteredPlaylist[idx - 1] else null
    }

    val nextCoverBitmap =
      rememberAudioAlbumArt(
        pathOrUri = nextItem?.let { it.path.ifBlank { it.uri.toString() } },
        artworkUri = nextItem?.tvgLogo,
      )
    val prevCoverBitmap =
      rememberAudioAlbumArt(
        pathOrUri = prevItem?.let { it.path.ifBlank { it.uri.toString() } },
        artworkUri = prevItem?.tvgLogo,
      )

  Box(modifier = Modifier.fillMaxSize()) {
  AudioPaletteGlassScene(
    topArgb = visualizerPalette.primary,
    bottomArgb = visualizerPalette.secondary,
    enabled = liquidGlassSurfaces,
    immersiveArtwork = {
      if (showImmersiveArtwork) {
        ImmersiveArtworkBackground(
          bitmap = activeCoverOverride ?: albumArtBitmap,
          artworkUrl = currentArtworkUri,
          motionArtwork = currentAudioPresentation?.motionArtwork,
          isPlaying = isPlaying,
          swipeOffset = animatableOffsetX.asState(),
          previousBitmap = prevCoverBitmap,
          nextBitmap = nextCoverBitmap,
          hasPrevious = prevItem != null,
          hasNext = nextItem != null,
        )
        // mpvrx's header vignette: strong shade over the top inset + 54dp, easing to
        // transparent; plus the same shading at the bottom of the art so the metadata
        // text stays legible over bright covers.
        val topInset = with(LocalDensity.current) { WindowInsets.safeDrawing.getTop(this).toDp() }
        val protectedHeight = topInset + 54.dp
        val vignetteHeight = protectedHeight + if (isPortrait) 112.dp else 72.dp
        val fadeStart = protectedHeight / vignetteHeight
        val isDarkHeaderBackdrop = MaterialTheme.colorScheme.surface.luminance() < 0.5f
        val shadeColor = if (isDarkHeaderBackdrop) Color.Black else MaterialTheme.colorScheme.surface
        val vignette = remember(fadeStart, isDarkHeaderBackdrop, shadeColor) {
          if (isDarkHeaderBackdrop) {
            Brush.verticalGradient(
              0f to shadeColor.copy(alpha = 0.88f),
              fadeStart to shadeColor.copy(alpha = 0.72f),
              (fadeStart + (1f - fadeStart) * 0.5f) to shadeColor.copy(alpha = 0.28f),
              1f to shadeColor.copy(alpha = 0f),
            )
          } else {
            Brush.verticalGradient(
              0f to shadeColor.copy(alpha = 0.90f),
              fadeStart to shadeColor.copy(alpha = 0.68f),
              (fadeStart + (1f - fadeStart) * 0.5f) to shadeColor.copy(alpha = 0.26f),
              1f to shadeColor.copy(alpha = 0f),
            )
          }
        }
        Box(Modifier.fillMaxWidth().height(vignetteHeight).background(vignette))
      }
    },
    modifier =
      gestureInputModifier
        .then(Modifier.graphicsLayer {
          // pageTransitionLayer: the whole page lerps into the live mini-player rect,
          // scaled uniformly from the top-left and clipped to the animated rounded rect.
          // The in-app sheet uses the very same morph, so opening and closing match.
          val frame = currentTransitionFrame(size.width, size.height)
          transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
          if (frame != null) {
            val layer = MusicMinimizeTransitionPolicy.pageLayer(frame, playerOrigin.x, playerOrigin.y)
            translationX = layer.translationX
            translationY = layer.translationY
            scaleX = layer.scaleX
            scaleY = layer.scaleY
            shape = MusicPageClipShape(frame.clipWidth, frame.clipHeight, frame.clipCornerRadiusDp.dp.toPx())
            clip = true
            // The palette card stays solid until the last quarter (text fades earlier, below).
            alpha = MusicMinimizeTransitionPolicy.surfaceAlpha(currentMiniProgress())
          } else {
            translationX = 0f
            translationY = size.height * currentMiniProgress()
            scaleX = 1f
            scaleY = 1f
            clip = false
            alpha = 1f
          }
        })
        .onGloballyPositioned { pageContentCoordinates[0] = it }
        .background(
          // Opaque base: the browser under the sheet stops drawing once the sheet covers it,
          // so a transparent page would read as black. Liquid glass still frosts on top.
          MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 1f),
        )
        .drawWithCache {
          if (audioPaletteBackground && ambientModeEnabled &&
            (animatedAmbientTop != Color.Transparent || animatedAmbientBottom != Color.Transparent)) {
            val topColor = animatedAmbientTop
            val bottomColor = animatedAmbientBottom
            val radialGradient = Brush.radialGradient(
              colors = listOf(
                topColor,
                bottomColor,
                Color.Transparent,
              ),
              center = Offset(size.width * 0.5f, size.height * 0.25f),
              radius = size.width * 1.3f,
            )
            val linearGradient = Brush.verticalGradient(
              colors = listOf(
                topColor.copy(alpha = topColor.alpha * 0.82f),
                bottomColor.copy(alpha = bottomColor.alpha * 0.62f),
                Color.Transparent,
              ),
              startY = 0f,
              endY = size.height * 0.80f,
            )
            onDrawBehind {
              drawRect(radialGradient)
              drawRect(linearGradient)
            }
          } else {
            onDrawBehind {}
          }
        }
        .graphicsLayer {
          // Text, buttons and seek bar fade out early in the morph; the background above is
          // outside this layer and keeps its own, later fade. ModulateAlpha avoids a second
          // offscreen buffer per frame.
          compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
          alpha = if (currentTransitionFrame(size.width, size.height) == null) 1f
            else MusicMinimizeTransitionPolicy.chromeAlpha(currentMiniProgress())
        },
      // Upstream mounts the immersive artwork before any insets or gutters; the padding
      // belongs to the controls column (contentModifier), not to the scene root.
      contentModifier = Modifier.windowInsetsPadding(
        if (visualizerUsesFullTopAndSides) {
          WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
        } else {
          WindowInsets.safeDrawing
        },
      )
        .padding(horizontal = if (visualizerUsesFullTopAndSides) 0.dp else 16.dp)
        .padding(top = if (visualizerUsesFullTopAndSides) 0.dp else 6.dp, bottom = 12.dp),
  ) {
    val headerBar = @Composable {
      Box(modifier = Modifier.fillMaxWidth()) {
        ReactiveIconButton(
          onClick = {
            if (inAppSheet?.collapse() != true) {
              settleStart = (if (settleTarget == null) miniGesture.progress
                else if (settleAnimation.isRunning) settleAnimation.value else settleStart).coerceIn(0f, 1f)
              settleProgrammatic = true
              settleTarget = 1f
              settleGeneration++
            }
          },
          modifier = Modifier.align(Alignment.CenterStart),
        ) {
          Icon(
            imageVector = Icons.RoundedFilled.ExpandMore,
            contentDescription = stringResource(R.string.ui_close),
            tint = if (showImmersiveArtwork) immersiveHeaderContentColor else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(32.dp),
          )
        }

        Text(
          text = stringResource(R.string.ui_now_playing),
          style = MaterialTheme.typography.labelSmall,
          color = if (showImmersiveArtwork) immersiveHeaderContentColor.copy(alpha = 0.92f) else MaterialTheme.colorScheme.onSurfaceVariant,
          letterSpacing = 2.sp,
          modifier = Modifier.align(Alignment.Center),
        )

        Row(
          modifier = Modifier.align(Alignment.CenterEnd),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          ReactiveIconButton(onClick = { onOpenSheet(Sheets.AudioProperties) }) {
            Icon(
              imageVector = Icons.RoundedFilled.Info,
              contentDescription = stringResource(R.string.player_sheets_more_title),
              tint = if (showImmersiveArtwork) immersiveHeaderContentColor else MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.size(28.dp),
            )
          }
          if (!isPortrait) {
            ReactiveIconButton(
              onClick = {
                showInPlaceLyrics = !showInPlaceLyrics
                resetInactivityTimer()
              },
            ) {
              Icon(
                imageVector = Icons.RoundedFilled.Lyrics,
                contentDescription = stringResource(R.string.player_lyrics_title),
                tint = if (showInPlaceLyrics) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(28.dp),
              )
            }
          }
        }
      }
    }

    val losslessBadge = @Composable {
      if (collapsedAudioBadgeLabel.isNotBlank()) {
        // mpvrx-style: the ∞ mark only appears when the file is actually lossless;
        // lossy songs show just the codec/label chip.
        val badgeFill = if (liquidGlassSurfaces) {
          MaterialTheme.colorScheme.primary.copy(alpha = if (isDarkPlayerSurface) 0.22f else 0.14f)
        } else {
          MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
        }
        val badgeBorder = if (liquidGlassSurfaces) {
          BorderStroke(
            0.85.dp,
            Brush.verticalGradient(
              listOf(
                Color.White.copy(alpha = if (isDarkPlayerSurface) 0.34f else 0.65f),
                MaterialTheme.colorScheme.primary.copy(alpha = if (isDarkPlayerSurface) 0.28f else 0.24f),
              ),
            ),
          )
        } else {
          BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
        Surface(
          shape = RoundedCornerShape(8.dp),
          color = badgeFill,
          border = badgeBorder,
          modifier =
            Modifier
              .playerGlassPane(enabled = liquidGlassSurfaces, cornerRadius = 8.dp)
              .clickable(
              interactionSource = remember { MutableInteractionSource() },
              indication = null,
            ) {
              showLosslessDetails = !showLosslessDetails
            },
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
          ) {
            val badgeContentColor = if (isDarkPlayerSurface) Color.White else MaterialTheme.colorScheme.onSurface
            if (isHiRes || isLosslessCodecOrExt) {
              Text(
                text = "∞",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = badgeContentColor,
                modifier = Modifier.padding(end = 4.dp),
              )
            }
            Text(
              text =
                if (showLosslessDetails && fullLosslessDetailString.isNotBlank()) {
                  fullLosslessDetailString
                } else {
                  collapsedAudioBadgeLabel
                },
              style =
                MaterialTheme.typography.labelSmall.copy(
                  fontWeight = FontWeight.Bold,
                  fontSize = 8.5.sp,
                  letterSpacing = 0.8.sp,
                ),
              color = badgeContentColor,
            )
          }
        }
      }
    }

    val coroutineScope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    LaunchedEffect(currentItem?.stableId, mediaPath, currentArtworkUri, albumArtBitmap) {
      activeCoverOverride = null
    }


    @OptIn(ExperimentalFoundationApi::class)
    val centerVisualizerView: @Composable (Modifier, Boolean) -> Unit = { visualizerModifier, forceArtwork ->
      BoxWithConstraints(
        modifier =
          visualizerModifier
            .then(if (visualizerUsesFullTopAndSides) Modifier else Modifier.clipToBounds())
            .then(
              if (showVisualizer || showInPlaceLyrics) {
                Modifier
              } else {
                Modifier.combinedClickable(
                  interactionSource = remember { MutableInteractionSource() },
                  indication = null,
                  onClick = { viewModel.toggleAudioVisualizer() },
                  onLongClick = { onOpenSheet(Sheets.VisualizerStyle) },
                )
              },
            ),
        contentAlignment = Alignment.Center,
      ) {
        val containerWidthPx = constraints.maxWidth.toFloat()
        val currentOffset = animatableOffsetX.value

        if (showInPlaceLyrics && !forceArtwork) {
          app.infinity.mpvz.ui.player.controls.components.LyricsView(
            viewModel = viewModel,
            modifier = Modifier.fillMaxSize(),
            isLyricsFullscreen = isStandbyActive || isLyricsFullscreen,
            onTap = resetInactivityTimer,
          )
        } else {
          AnimatedContent(
            targetState = showVisualizer && !forceArtwork,
            transitionSpec = {
              if (targetState) {
                (fadeIn(animationSpec = tween(350, easing = FastOutSlowInEasing)) +
                  scaleIn(animationSpec = tween(350, easing = FastOutSlowInEasing), initialScale = 0.90f))
                  .togetherWith(
                    fadeOut(animationSpec = tween(280)) +
                      scaleOut(animationSpec = tween(280), targetScale = 1.06f),
                  )
              } else {
                (fadeIn(animationSpec = tween(350, easing = FastOutSlowInEasing)) +
                  scaleIn(animationSpec = spring(dampingRatio = 0.72f, stiffness = 400f), initialScale = 0.88f))
                  .togetherWith(
                    fadeOut(animationSpec = tween(280)) +
                      scaleOut(animationSpec = tween(280), targetScale = 1.06f),
                  )
              }
              .using(
                SizeTransform(clip = false),
              )
            },
            label = "visualizer_toggle",
            modifier = Modifier.fillMaxHeight().fillMaxWidth(
              if (isTabletPortrait && !showVisualizer && !showInPlaceLyrics) 0.65f else 1.0f,
            ),
          ) { isVisualizerActive ->
          if (isVisualizerActive) {
            AudioVisualizerViewport(
              style = audioVisualizerStyle,
              palette = visualizerPalette,
              isPlaying = isPlaying,
              isSheetOpen = isSheetOpen,
              volumeScale = volumeScale,
              features = visualizerFeatures,
              onClick = viewModel::toggleAudioVisualizer,
              onLongClick = { onOpenSheet(Sheets.VisualizerStyle) },
              modifier = Modifier.fillMaxSize(),
            )
          } else {
            val coverShape = RoundedCornerShape(MusicMinimizeTransitionPolicy.FULL_COVER_RADIUS_DP.dp)
            DisposableEffect(Unit) {
              coverShown = true
              onDispose { coverShown = false }
            }
            val density = LocalDensity.current
            val gap = with(density) { 24.dp.toPx() }
            val stride = containerWidthPx + gap

            Box(
              modifier = Modifier
                .fillMaxSize()
                .pointerInput(showVisualizer, containerWidthPx) {
                  if (showVisualizer || containerWidthPx <= 0f) return@pointerInput
                  detectHorizontalDragGestures(
                    onDragStart = {
                      coroutineScope.launch { animatableOffsetX.snapTo(0f) }
                    },
                    onDragEnd = {
                      val threshold = containerWidthPx * 0.25f
                      val dragVal = animatableOffsetX.value
                      coroutineScope.launch {
                        if (dragVal < -threshold) {
                          haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                          animatableOffsetX.animateTo(
                            targetValue = -stride,
                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.85f),
                          )
                          activeCoverOverride = nextCoverBitmap ?: albumArtBitmap
                          animatableOffsetX.snapTo(0f)
                          if (viewModel.hasPlaylistSupport()) {
                            viewModel.playNext()
                          } else {
                            runCatching { PlaybackSession.command("playlist-next") }
                          }
                        } else if (dragVal > threshold) {
                          haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                          animatableOffsetX.animateTo(
                            targetValue = stride,
                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.85f),
                          )
                          activeCoverOverride = prevCoverBitmap ?: albumArtBitmap
                          animatableOffsetX.snapTo(0f)
                          if (viewModel.hasPlaylistSupport()) {
                            viewModel.playPrevious()
                          } else {
                            runCatching { PlaybackSession.command("playlist-prev") }
                          }
                        } else {
                          animatableOffsetX.animateTo(
                            targetValue = 0f,
                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.85f),
                          )
                        }
                      }
                    },
                    onDragCancel = {
                      coroutineScope.launch {
                        animatableOffsetX.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.85f))
                      }
                    },
                    onHorizontalDrag = { change, dragAmount ->
                      change.consume()
                      coroutineScope.launch {
                        animatableOffsetX.snapTo(animatableOffsetX.value + dragAmount)
                      }
                    }
                  )
                },
              contentAlignment = Alignment.Center,
            ) {
              // 1. Previous Cover Art Card (Visible when dragging right -> currentOffset > 0)
              if (currentOffset > 0f && !showImmersiveArtwork) {
                Surface(
                  modifier = Modifier
                    .aspectRatio(1f)
                    .offset { IntOffset((-stride + currentOffset).roundToInt(), 0) }
                    .clip(coverShape),
                  shape = coverShape,
                  color = Color.Transparent,
                ) {
                  CoverArtCardImage(bitmap = prevCoverBitmap, artworkUrl = prevItem?.tvgLogo?.takeIf { it.isNotBlank() })
                }
              }

              // 2. Next Cover Art Card (Visible when dragging left -> currentOffset < 0)
              if (currentOffset < 0f && !showImmersiveArtwork) {
                Surface(
                  modifier = Modifier
                    .aspectRatio(1f)
                    .offset { IntOffset((stride + currentOffset).roundToInt(), 0) }
                    .clip(coverShape),
                  shape = coverShape,
                  color = Color.Transparent,
                ) {
                  CoverArtCardImage(bitmap = nextCoverBitmap, artworkUrl = nextItem?.tvgLogo?.takeIf { it.isNotBlank() })
                }
              }

              // 3. Current Cover Art Card
              Surface(
                modifier = Modifier
                  .aspectRatio(1f)
                  .offset { IntOffset(currentOffset.roundToInt(), 0) }
                  .onGloballyPositioned { coordinates ->
                    // Measure the cover inside the page layer (pre-transform), so the
                    // rectangle stays correct mid-transition and when opening from mini.
                    val page = pageContentCoordinates[0]
                    if (page != null && page.isAttached && coordinates.isAttached &&
                      coordinates.size.width > 0 && coordinates.size.height > 0) {
                      val local = page.localPositionOf(coordinates, Offset.Zero)
                      coverLocalBounds = MusicMinimizeTransitionPolicy.Rect(
                        local.x, local.y, coordinates.size.width.toFloat(), coordinates.size.height.toFloat())
                    }
                  }
                  .graphicsLayer {
                    // While the page morphs, the one visible cover is the flying overlay drawn
                    // above the page (see FlyingCover below); this copy hides so there is never
                    // a duplicate or a cover warped by the page's scale.
                    alpha = if (coverShown && currentTransitionFrame(
                        playerWidthPx.takeIf { it > 0f } ?: transitionViewportWidthPx, playerHeightPx) != null) 0f else 1f
                  }
                  .clip(coverShape),
                shape = coverShape,
                color = Color.Transparent,
              ) {
                // Upstream behavior: when the immersive full-bleed layer is showing, the
                // in-column cover card draws nothing — the background IS the artwork.
                if (!showImmersiveArtwork) {
                  CoverArtCardImage(
                    bitmap = activeCoverOverride ?: albumArtBitmap,
                    artworkUrl = currentArtworkUri,
                    motionArtwork = currentAudioPresentation?.motionArtwork?.takeIf { activeCoverOverride == null && !(isRadio && streamCover != null) },
                    isPlaying = paused != true && !coverShown,
                  )
                }
              }
            }
          }
        }
      }
    }
    }

    val lyricsPanel = @Composable { panelModifier: Modifier ->
      app.infinity.mpvz.ui.player.controls.components.LyricsView(
        viewModel = viewModel,
        modifier = panelModifier.padding(12.dp),
        showTitleHeader = false,
        isLyricsFullscreen = !isPortrait,
        onTap = resetInactivityTimer,
      )
    }

    val trackMetadataView = @Composable {
      Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.Start,
      ) {
        val displayTitle =
          if (isAudiobook) audiobook?.book?.title?.takeUnless(::isTransientTransportTitle).orEmpty()
          else cleanSongTitle(lastValidTitle, displayArtist).takeUnless { title ->
            title.contains("/API/", ignoreCase = true) || title.contains("/ITEMS/", ignoreCase = true) || title.contains("/FILE/", ignoreCase = true)
          }.orEmpty()

        // 1. Song Title Only — mpvrx tints metadata with the immersive content color so it
        // stays readable over bright artwork (theme onSurface can be dark over a light cover).
        Text(
          text = displayTitle,
          style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.ExtraBold),
          fontFamily = fontFamilyForText(displayTitle),
          color = if (showImmersiveArtwork) immersiveHeaderContentColor else MaterialTheme.colorScheme.onSurface,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.audioMarqueeFade().basicMarquee(iterations = Int.MAX_VALUE),
        )
        Spacer(modifier = Modifier.height(2.dp))

        // 2. Singer / Artist Name — tapping it opens the artist's song list in the library.
        Text(
          text = displayArtist,
          style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
          fontFamily = fontFamilyForText(displayArtist),
          color = if (showImmersiveArtwork) immersiveHeaderContentColor.copy(alpha = 0.92f) else MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier =
            Modifier
              .audioMarqueeFade()
              .basicMarquee(iterations = Int.MAX_VALUE)
              .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
              ) { showArtistSongs = true },
        )
        if (showArtistSongs) {
          app.infinity.mpvz.ui.player.controls.components.sheets.ArtistSongsSheet(
            artist = displayArtist,
            onDismissRequest = { showArtistSongs = false },
          )
        }
        Spacer(modifier = Modifier.height(2.dp))

        // 3. Track Info | A-B Loop Control
        val playlistInfo = viewModel.getPlaylistInfo()
        val audiobookChapter = if (isAudiobook) AudiobookPlayback.currentChapter() else null
        val audiobookChapterNumber = audiobookChapter?.let { chapter ->
          audiobookChapters.indexOf(chapter).takeIf { it >= 0 }?.plus(1)
        }
        val trackText = when {
          audiobookChapterNumber != null -> "Chapter $audiobookChapterNumber/${audiobookChapters.size}"
          isAudiobook -> "Audiobook"
          playlistInfo != null -> if (isRadio) "Station $playlistInfo" else "Track $playlistInfo"
          else -> "Audio Media"
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              text = trackText,
              style = MaterialTheme.typography.labelLarge,
              color = if (showImmersiveArtwork) immersiveHeaderContentColor.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.clickable(
                enabled = isAudiobook && audiobookChapterNumber != null,
                onClick = { onOpenSheet(Sheets.Chapters) },
              ),
            )
            Text(
              text = "|",
              style = MaterialTheme.typography.labelLarge,
              color = if (showImmersiveArtwork) immersiveHeaderContentColor.copy(alpha = 0.6f) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            )

            // 4. Playback Speed (left of A-B Loop)
            Surface(
              shape = CircleShape,
              color = Color.Transparent,
              modifier =
                Modifier
                  .height(30.dp)
                  .clip(CircleShape)
                  .clickable(enabled = !speedConfigOwned, onClick = { onOpenSheet(Sheets.PlaybackSpeed) }),
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(horizontal = 10.dp),
              ) {
                Icon(
                  imageVector = Icons.RoundedFilled.Speed,
                  contentDescription = stringResource(R.string.ui_playback_speed),
                  tint =
                    (if (showImmersiveArtwork) immersiveHeaderContentColor else MaterialTheme.colorScheme.onSurfaceVariant)
                      .copy(alpha = if (speedConfigOwned) 0.38f else 1f),
                  modifier = Modifier.size(16.dp),
                )
                Text(
                  text = String.format("%.2fx", playbackSpeed ?: 1f),
                  style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                  color =
                    (if (showImmersiveArtwork) immersiveHeaderContentColor else MaterialTheme.colorScheme.onSurfaceVariant)
                      .copy(alpha = if (speedConfigOwned) 0.38f else 1f),
                )
              }
            }

            AnimatedContent(
              targetState = abLoop.isExpanded,
              transitionSpec = {
                (fadeIn(animationSpec = tween(200)) + expandHorizontally(animationSpec = tween(250)))
                  .togetherWith(fadeOut(animationSpec = tween(200)) + shrinkHorizontally(animationSpec = tween(250)))
              },
              label = "AudioABLoopExpand",
            ) { expanded ->
              if (expanded) {
                Row(
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Surface(
                    shape = CircleShape,
                    color =
                      if (abLoopA !=
                        null
                      ) {
                        MaterialTheme.colorScheme.primaryContainer
                      } else {
                        MaterialTheme.colorScheme.surfaceVariant
                      },
                    modifier = Modifier.height(30.dp).clip(CircleShape).clickable(onClick = { viewModel.setLoopA() }),
                  ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp)) {
                      Text(
                        text = if (abLoopA != null) formatSec(abLoopA.toLong()) else "A",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color =
                          if (abLoopA !=
                            null
                          ) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                          } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                          },
                      )
                    }
                  }
                  Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier =
                      Modifier.size(30.dp).clip(CircleShape).clickable(onClick = {
                        viewModel.clearABLoop()
                        viewModel.toggleABLoopExpanded()
                      }),
                  ) {
                    Box(contentAlignment = Alignment.Center) {
                      Icon(
                        imageVector = Icons.RoundedFilled.Close,
                        contentDescription = "Clear A-B Loop",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                      )
                    }
                  }
                  Surface(
                    shape = CircleShape,
                    color =
                      if (abLoopB !=
                        null
                      ) {
                        MaterialTheme.colorScheme.primaryContainer
                      } else {
                        MaterialTheme.colorScheme.surfaceVariant
                      },
                    modifier = Modifier.height(30.dp).clip(CircleShape).clickable(onClick = { viewModel.setLoopB() }),
                  ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp)) {
                      Text(
                        text = if (abLoopB != null) formatSec(abLoopB.toLong()) else "B",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color =
                          if (abLoopB !=
                            null
                          ) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                          } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                          },
                      )
                    }
                  }
                }
              } else {
                Surface(
                  shape = CircleShape,
                  color = Color.Transparent,
                  modifier = Modifier.clip(CircleShape).clickable(onClick = viewModel::toggleABLoopExpanded),
                ) {
                  AbLoopIcon(
                    modifier = Modifier.size(30.dp),
                    tint =
                      if (abLoopA != null ||
                        abLoopB != null
                      ) {
                        MaterialTheme.colorScheme.primary
                      } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                      },
                    isASet = abLoopA != null,
                    isBSet = abLoopB != null,
                  )
                }
              }
            }
          }

          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            // Favorite Button (right before Add to Playlist)
            ReactiveIconButton(
              onClick = {
                val path = favoriteTrackPath.takeIf { it.isNotBlank() } ?: return@ReactiveIconButton
                val server = activeJellyfinServer
                val itemId = jellyfinInfo?.second
                val newFavState = !isCurrentTrackFavorite

                coroutineScope.launch {
                  // Toggle local Room favorite state
                  playlistRepository.toggleFavorite(filePath = path, fileName = displayTitle, isAudio = true)
                  // Toggle Jellyfin server favorite status via API if playing from Jellyfin
                  if (server != null && !itemId.isNullOrBlank()) {
                    jellyfinFavoriteOverride = newFavState
                    withContext(Dispatchers.IO) {
                      jellyfinRepository.toggleFavorite(server = server, itemId = itemId, isFavorite = newFavState)
                    }
                  }
                }
              },
              modifier = Modifier.size(48.dp),
            ) {
              val prefReduceMotion by playerPreferences.reduceMotion.collectAsState()
              val favReduceMotion =
                app.infinity.mpvz.ui.theme.LocalMotionPolicy.current.reduceMotion || prefReduceMotion
              app.infinity.mpvz.ui.icons.AnimatedFavoriteIcon(
                isFavorite = isCurrentTrackFavorite,
                contentDescription = if (isCurrentTrackFavorite) "Remove from Favorites" else "Add to Favorites",
                activeTint = if (isDarkPlayerSurface) Color.White else MaterialTheme.colorScheme.primary,
                inactiveTint = MaterialTheme.colorScheme.onSurface,
                size = 30.dp,
                reduceMotion = favReduceMotion,
              )
            }

            ReactiveIconButton(
              onClick = { addToPlaylistDialogOpen = true },
              modifier = Modifier.size(48.dp),
            ) {
              Icon(
                imageVector = Icons.RoundedFilled.PlaylistAdd,
                contentDescription = stringResource(R.string.ui_add_to_playlist),
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(32.dp),
              )
            }
          }
        }
      }
    }

    val seekbarView = @Composable {
      val position by PlaybackSession.propInt["time-pos"].collectAsStateWithLifecycle()
      val remaining  by PlaybackSession.propFloat["playtime-remaining"].collectAsState()
      val precisePosition by viewModel.precisePosition.collectAsStateWithLifecycle()
      val chapterPositionSec = if (precisePosition > 0f) precisePosition else position?.toFloat() ?: 0f
      val currentPosSec = if (isAudiobook && audiobook != null) {
        currentItem?.audiobook?.trackId?.let { trackId ->
          audiobook.positionInBook(trackId, (chapterPositionSec * 1000f).toLong()) / 1000f
        } ?: chapterPositionSec
      } else chapterPositionSec
      val bookOffset = audiobook?.let { book ->
        currentItem?.audiobook?.let { info -> book.positionInBook(info.trackId, 0) }
      }?.div(1000f) ?: 0f
      val timelinePosition = if (audiobook != null) {
        (bookOffset + chapterPositionSec).coerceIn(0f, audiobook.durationMs / 1000f)
      } else currentPosSec
      val timelineDuration = audiobook?.durationMs?.div(1000f) ?: currentDurSec
      val effectiveRemaining = if (audiobook != null) {
        (timelineDuration - timelinePosition).coerceAtLeast(0f) / (playbackSpeed ?: 1f).coerceAtLeast(0.1f)
      } else {
        (remaining ?: 0f).takeIf { it > 0f } ?: (currentDurSec - currentPosSec).coerceAtLeast(0f)
      }
      val isPaused = paused ?: false

      if (isRadio) {
        // Radio has no truthful finite duration; do not expose mpv's live clock as a timeline.
        Box(
          modifier = Modifier.fillMaxWidth().height(32.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = "LIVE",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      } else SeekbarWithTimers(
        position = timelinePosition,
        committedPosition = timelinePosition,
        duration = timelineDuration.coerceAtLeast(1f),
        remaining = effectiveRemaining,
        onValueChange = { value -> viewModel.seekPreviewTo(value) },
        onValueChangeFinished = viewModel::seekAudioTo,
        timersInverted = Pair(false, invertDuration),
        durationTimerOnCLick = { playerPreferences.invertDuration.set(!invertDuration) },
        positionTimerOnClick = {},
        chapters = seekbarChapters,
        skipSegments = persistentListOf(),
        paused = isPaused,
        seekbarStyle = seekbarStyle,
        glassTrackEnabled = false,
        showWavyVisualizer = audioWavySeekbar,
        waveFeatures = if (audioWavySeekbar) visualizerFeatures else null,
        wavePalette = visualizerPalette,
        waveVolumeScale = volumeScale,
        waveSheetOpen = isSheetOpen,
        loopStart = abLoopA?.toFloat(),
        loopEnd = abLoopB?.toFloat(),
        isPortrait = isPortrait,
        applyHorizontalPadding = false,
        modifier = Modifier.fillMaxWidth(),
      )
    }

    val currentLyricStripView = @Composable {
      // mpvrx's one-line lyric strip: the active synced line (or intro/instrumental label)
      // next to a music note, tapping it opens the full lyrics view.
      val lyricsState by viewModel.lyricsUiState.collectAsState()
      val syncedLines = lyricsState.lyrics?.synced
      val activeIndex = lyricsState.activeLineIndex
      val hasSyncedLyrics = !syncedLines.isNullOrEmpty()
      val currentLine = syncedLines?.getOrNull(activeIndex)
      val isInstrumentalGap =
        hasSyncedLyrics &&
          (currentLine == null || currentLine.line.isBlank() ||
            currentLine.line.trim().equals("[instrumental]", ignoreCase = true) ||
            currentLine.line.trim().equals("instrumental", ignoreCase = true))

      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable {
              // Toggle: tap once to open lyrics, tap again to return to the album art.
              showInPlaceLyrics = !showInPlaceLyrics
              resetInactivityTimer()
            }
            .padding(horizontal = 4.dp, vertical = 4.dp),
      ) {
        Icon(
          imageVector = Icons.RoundedFilled.Audiotrack,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        val stripText =
          when {
            lyricsState.isLoading -> stringResource(R.string.pref_folders_loading)
            hasSyncedLyrics && isInstrumentalGap -> stringResource(R.string.instrumental)
            hasSyncedLyrics -> currentLine?.line?.trim().orEmpty()
            else -> stringResource(R.string.instrumental)
          }
        Text(
          text = stripText,
          style = MaterialTheme.typography.titleMedium.copy(
            fontSize = 18.sp,
            fontWeight = FontWeight.Medium,
          ),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          textAlign = TextAlign.Start,
        )
        Spacer(Modifier.width(4.dp))
        Icon(
          imageVector = Icons.RoundedFilled.ChevronRight,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.size(18.dp),
        )
      }
    }

    val playbackControlsRow = @Composable {
      // mpvrx sizing ladder: portrait/tablet 64dp sides + 72dp play; compact/short landscape
      // shrinks; seek buttons appear only for audiobooks (music row is prev / play / next).
      val sideSize =
        when {
          isCompactLandscape || isAudiobook -> 48.dp
          isPortrait || isTablet -> 64.dp
          else -> 56.dp
        }
      val playHeight =
        when {
          isCompactLandscape -> 52.dp
          isPortrait || isTablet -> 72.dp
          else -> 60.dp
        }
      val sideIconSize = if (isCompactLandscape || isAudiobook) 24.dp else 28.dp
      val controlSpacing = if (isCompactLandscape || isAudiobook) 10.dp else 18.dp
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = if (isPortrait || isTablet) 8.dp else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(controlSpacing),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        ExpressiveTransportSideButton(
          onClick = { if (isAudiobook) viewModel.stepPlaybackChapter(-1) else viewModel.playPrevious() },
          size = sideSize,
          enabled = if (isAudiobook) AudiobookPlayback.currentChapter() != null else playlistModeEnabled,
        ) {
          Icon(
            imageVector = Icons.RoundedFilled.SkipPrevious,
            contentDescription = if (isAudiobook) stringResource(R.string.audiobook_previous_chapter) else null,
            tint =
              (if (isDarkPlayerSurface) Color.White else MaterialTheme.colorScheme.onSurface).copy(
                alpha = if (isAudiobook || playlistModeEnabled) 1f else 0.38f,
              ),
            modifier = Modifier.size(sideIconSize),
          )
        }
        if (isAudiobook) {
          AudioSeekButton(
            forward = false,
            seconds = 30,
            enabled = true,
            modifier = Modifier.size(sideSize),
            onClick = { viewModel.seekBy(-30) },
          )
        }
        ExpressivePlayPauseButton(
          isPlaying = isPlaying,
          height = playHeight,
          compact = isCompactLandscape,
          onClick = {
            optimisticIsPlaying = !isPlaying
            viewModel.pauseUnpause()
          },
          modifier = Modifier.weight(1f),
        ) {
          AnimatedIcon(
            imageVector = if (isPlaying) Icons.RoundedFilled.Pause else Icons.RoundedFilled.PlayArrow,
            contentDescription = stringResource(if (isPlaying) R.string.audiobook_pause else R.string.ui_play),
            tint = if (liquidGlassSurfaces) LocalContentColor.current else MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(if (isPortrait || isTablet) 34.dp else 28.dp),
          )
        }
        if (isAudiobook) {
          AudioSeekButton(
            forward = true,
            seconds = 30,
            enabled = true,
            modifier = Modifier.size(sideSize),
            onClick = { viewModel.seekBy(30) },
          )
        }
        ExpressiveTransportSideButton(
          onClick = { if (isAudiobook) viewModel.stepPlaybackChapter(1) else viewModel.playNext() },
          size = sideSize,
          enabled = if (isAudiobook) true else playlistModeEnabled,
        ) {
          Icon(
            imageVector = Icons.RoundedFilled.SkipNext,
            contentDescription = if (isAudiobook) stringResource(R.string.audiobook_next_chapter) else null,
            tint =
              (if (isDarkPlayerSurface) Color.White else MaterialTheme.colorScheme.onSurface).copy(
                alpha = if (isAudiobook || playlistModeEnabled) 1f else 0.38f,
              ),
            modifier = Modifier.size(sideIconSize),
          )
        }
      }
    }

    // Landscape always keeps the complete five-control transport row. Seeking is
    // disabled for live radio, rather than removing a control and changing the row.
    val landscapePlaybackControlsRow = @Composable {
      // mpvrx landscape: same button set as portrait (seek buttons only for audiobooks),
      // compact sizes for short displays.
      val sideSize = if (isCompactLandscape || isAudiobook) 48.dp else 56.dp
      val sideIconSize = if (isCompactLandscape || isAudiobook) 24.dp else 28.dp
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(if (isCompactLandscape || isAudiobook) 10.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        ExpressiveTransportSideButton(
          onClick = { if (isAudiobook) viewModel.stepPlaybackChapter(-1) else viewModel.playPrevious() },
          size = sideSize,
          enabled = if (isAudiobook) AudiobookPlayback.currentChapter() != null else playlistModeEnabled,
        ) {
          Icon(
            imageVector = Icons.RoundedFilled.SkipPrevious,
            contentDescription = if (isAudiobook) stringResource(R.string.audiobook_previous_chapter) else null,
            tint = (if (isDarkPlayerSurface) Color.White else MaterialTheme.colorScheme.onSurface).copy(alpha = if (isAudiobook || playlistModeEnabled) 1f else 0.38f),
            modifier = Modifier.size(sideIconSize),
          )
        }
        if (isAudiobook) {
          AudioSeekButton(
            forward = false,
            seconds = 30,
            enabled = true,
            modifier = Modifier.size(sideSize),
            onClick = { viewModel.seekBy(-30) },
          )
        }
        ExpressivePlayPauseButton(
          isPlaying = isPlaying,
          height = if (isCompactLandscape) 52.dp else 60.dp,
          compact = true,
          onClick = { optimisticIsPlaying = !isPlaying; viewModel.pauseUnpause() },
          modifier = Modifier.weight(1f),
        ) {
          AnimatedIcon(
            imageVector = if (isPlaying) Icons.RoundedFilled.Pause else Icons.RoundedFilled.PlayArrow,
            contentDescription = stringResource(if (isPlaying) R.string.audiobook_pause else R.string.ui_play),
            tint = if (liquidGlassSurfaces) LocalContentColor.current else MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(28.dp),
          )
        }
        if (isAudiobook) {
          AudioSeekButton(
            forward = true,
            seconds = 30,
            enabled = true,
            modifier = Modifier.size(sideSize),
            onClick = { viewModel.seekBy(30) },
          )
        }
        ExpressiveTransportSideButton(
          onClick = { if (isAudiobook) viewModel.stepPlaybackChapter(1) else viewModel.playNext() },
          size = sideSize,
          enabled = if (isAudiobook) true else playlistModeEnabled,
        ) {
          Icon(
            imageVector = Icons.RoundedFilled.SkipNext,
            contentDescription = if (isAudiobook) stringResource(R.string.audiobook_next_chapter) else null,
            tint = (if (isDarkPlayerSurface) Color.White else MaterialTheme.colorScheme.onSurface).copy(alpha = if (isAudiobook || playlistModeEnabled) 1f else 0.38f),
            modifier = Modifier.size(sideIconSize),
          )
        }
      }
    }

    val audiobookModeButtons = @Composable {
      ReactiveIconButton(
        onClick = { onOpenSheet(Sheets.AudiobookSleepTimer) },
        modifier = Modifier.size(48.dp),
      ) {
        Icon(
          imageVector = Icons.RoundedFilled.Timer,
          contentDescription = stringResource(R.string.audiobook_sleep_timer),
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      ReactiveIconButton(
        onClick = { onOpenSheet(Sheets.Chapters) },
        modifier = Modifier.size(48.dp),
      ) {
        Icon(
          imageVector = Icons.RoundedFilled.MenuBook,
          contentDescription = stringResource(R.string.audiobook_chapters),
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }

    val bottomActionRow = @Composable {
      val equalizerState by viewModel.equalizerState.collectAsState()
      val isQueueActive = !isTablet && sheetShown == Sheets.Playlist
      // The bar picks up the album art's dominant color (ambient mode), so it stays visible
      // over any cover; fall back to the surface tone when no art/palette is available.
      val bottomBarAmbient =
        if (ambientModeEnabled && animatedAmbientBottom != Color.Transparent) {
          animatedAmbientBottom.copy(alpha = 0.85f)
        } else {
          MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f)
        }
      val barHeight = if (isCompactLandscape) 42.dp else 50.dp
      val centerCount = if (isAudiobook) 3 else 4
      BoxWithConstraints(Modifier.fillMaxWidth()) {
        val showPlaylistButton = !isTablet
        val endWidth = minOf(barHeight, maxWidth * 0.15f)
        val outerSpacing = if (maxWidth < 280.dp) 4.dp else 8.dp
        val centerSpacing = if (maxWidth < 320.dp) 2.dp else 4.dp
        val centerWidth =
          if (showPlaylistButton) {
            (maxWidth - endWidth * 2f - outerSpacing * 2f).coerceAtLeast(0.dp)
          } else {
            (maxWidth - endWidth - outerSpacing).coerceAtLeast(0.dp)
          }
        val centerCellWidth =
          ((centerWidth - centerSpacing * (centerCount - 1).toFloat()) / centerCount.toFloat()).coerceAtLeast(0.dp)
        val iconSize = minOf(if (isCompactLandscape) 20.dp else 22.dp, centerCellWidth * 0.72f)
        val endIconSize = minOf(if (isCompactLandscape) 20.dp else 22.dp, endWidth * 0.72f)
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(outerSpacing),
        ) {
          ExpressiveTransportSideButton(
            onClick = { onOpenSheet(Sheets.Equalizer) },
            size = barHeight,
            modifier = Modifier.width(endWidth),
            enabled = !audioFiltersConfigOwned,
            active = equalizerState.isEnabled && !audioFiltersConfigOwned,
          ) {
            Icon(
              imageVector = Icons.RoundedFilled.Equalizer,
              contentDescription = stringResource(R.string.btn_label_equalizer),
              tint =
                when {
                  audioFiltersConfigOwned -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                  liquidGlassSurfaces && equalizerState.isEnabled ->
                    if (isDarkPlayerSurface) Color.White else MaterialTheme.colorScheme.primary
                  liquidGlassSurfaces ->
                    if (isDarkPlayerSurface) Color.White.copy(alpha = 0.90f) else MaterialTheme.colorScheme.onSurface
                  equalizerState.isEnabled -> MaterialTheme.colorScheme.onPrimaryContainer
                  else -> MaterialTheme.colorScheme.onSecondaryContainer
                },
              modifier = Modifier.size(endIconSize),
            )
          }
          Row(
            modifier = Modifier.weight(1f).height(barHeight),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(centerSpacing),
          ) {
            if (isAudiobook) {
              audiobookModeButtons()
            } else {
              ExpressiveConnectedBarButton(
                index = 0, itemCount = centerCount, height = barHeight, selected = shuffleEnabled,
                ambientContainer = bottomBarAmbient,
                enabled = playlistModeEnabled,
                onClick = { viewModel.toggleShuffle() },
              ) { tint ->
                AnimatedIcon(
                  imageVector = if (shuffleEnabled) Icons.RoundedFilled.ShuffleOn else Icons.RoundedFilled.Shuffle,
                  contentDescription = null,
                  tint = tint,
                  modifier = Modifier.size(iconSize),
                )
              }
              ExpressiveConnectedBarButton(
                index = 1, itemCount = centerCount, height = barHeight, selected = repeatMode != RepeatMode.OFF,
                ambientContainer = bottomBarAmbient,
                onClick = { viewModel.cycleRepeatMode() },
              ) { tint ->
                AnimatedIcon(
                  imageVector = when (repeatMode) {
                    RepeatMode.OFF -> Icons.RoundedFilled.Repeat
                    RepeatMode.ONE -> Icons.RoundedFilled.RepeatOne
                    RepeatMode.ALL -> Icons.RoundedFilled.RepeatOn
                  },
                  contentDescription = null,
                  tint = tint,
                  modifier = Modifier.size(iconSize),
                )
              }
            }
            ExpressiveConnectedBarButton(
              index = if (isAudiobook) 2 else 2, itemCount = centerCount, height = barHeight, selected = showVisualizer,
              ambientContainer = bottomBarAmbient,
              onClick = { viewModel.toggleAudioVisualizer() },
              onLongClick = { onOpenSheet(Sheets.VisualizerStyle) },
            ) { tint ->
              AnimatedIcon(
                imageVector = Icons.RoundedFilled.AutoAwesome,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(iconSize),
              )
            }
            if (!isAudiobook) {
              ExpressiveConnectedBarButton(
                index = 3, itemCount = centerCount, height = barHeight, selected = sheetShown == Sheets.AudioOutput,
                ambientContainer = bottomBarAmbient,
                onClick = { onOpenSheet(Sheets.AudioOutput) },
              ) { tint ->
                Icon(
                  imageVector = Icons.RoundedFilled.Speaker,
                  contentDescription = "Audio output",
                  tint = tint,
                  modifier = Modifier.size(iconSize),
                )
              }
            }
          }
          if (showPlaylistButton) {
            ExpressiveTransportSideButton(
              size = barHeight,
              modifier = Modifier.width(endWidth),
              active = isQueueActive,
              onClick = { onOpenSheet(if (isAudiobook) Sheets.Chapters else Sheets.Playlist) },
            ) {
              Icon(
                Icons.RoundedFilled.QueueMusic,
                contentDescription = if (isAudiobook) stringResource(R.string.audiobook_chapters) else "Playlist",
                tint = if (isQueueActive) {
                  if (isDarkPlayerSurface) Color.White else MaterialTheme.colorScheme.primary
                } else {
                  if (isDarkPlayerSurface) Color.White else MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.size(endIconSize),
              )
            }
          }
        }
      }
    }
    val isTabletPortrait = isPortrait && (isTablet || configuration.screenWidthDp >= 600)

    MaterialTheme(
      colorScheme = musicPlayerColorScheme,
      typography = typography,
      shapes = shapes,
    ) {
    if (isPortrait) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .clickable(
            enabled = showInPlaceLyrics,
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
          ) { resetInactivityTimer() },
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        if (edgeToEdgeVisualizer) {
          Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            centerVisualizerView(
              Modifier.fillMaxSize(),
              false,
            )
            Column(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                  .padding(horizontal = controlsSidePadding)
                  .padding(top = 6.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
            ) {
              headerBar()
            }
          }
        } else {
          androidx.compose.animation.AnimatedVisibility(
            visible = !isStandbyActive && !isLyricsFullscreen,
            enter = fadeIn(animationSpec = tween(300)) + androidx.compose.animation.expandVertically(animationSpec = tween(300)),
            exit = fadeOut(animationSpec = tween(300)) + androidx.compose.animation.shrinkVertically(animationSpec = tween(300)),
          ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
              headerBar()
              Spacer(modifier = Modifier.height(16.dp))
            }
          }
          centerVisualizerView(Modifier.weight(1f).fillMaxWidth(), false)
        }
        if (isStandbyActive || isLyricsFullscreen) {
          seekbarView()
        }

        androidx.compose.animation.AnimatedVisibility(
          visible = !isStandbyActive && !isLyricsFullscreen,
          enter = fadeIn(animationSpec = tween(300)) + androidx.compose.animation.expandVertically(animationSpec = tween(300)),
          exit = fadeOut(animationSpec = tween(300)) + androidx.compose.animation.shrinkVertically(animationSpec = tween(300)),
        ) {
          Column(
            modifier = Modifier.padding(horizontal = controlsSidePadding),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Spacer(modifier = Modifier.height(4.dp))
            trackMetadataView()
            Spacer(modifier = Modifier.height(4.dp))
            currentLyricStripView()
            Spacer(modifier = Modifier.height(4.dp))
            seekbarView()
            // Fixed-height slot (fits the single-row badge): fades in without
            // reflowing the column when metadata arrives after a song change.
            Box(modifier = Modifier.height(26.dp), contentAlignment = Alignment.Center) {
              androidx.compose.animation.Crossfade(
                targetState = collapsedAudioBadgeLabel.isNotBlank(),
                animationSpec = tween(250),
                label = "lossless_badge",
              ) { visible ->
                if (visible) losslessBadge()
              }
            }
            Spacer(modifier = Modifier.height(12.dp))
            playbackControlsRow()
            Spacer(modifier = Modifier.height(10.dp))
            bottomActionRow()
          }
        }
      }
    } else {
      // WindowInsets.safeDrawing is consumed by the page modifier above. BoxWithConstraints
      // therefore measures the actual safe height, including a landscape cutout/gesture edge.
      BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val landscapeMetrics = AudioLandscapeLayoutPolicy.measure(
          availableHeightDp = maxHeight.value,
          availableWidthDp = maxWidth.value,
        )
        Row(
          modifier = Modifier.fillMaxSize(),
          horizontalArrangement = Arrangement.spacedBy(12.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Box(
            modifier = Modifier
              .weight(0.9f)
              .fillMaxHeight()
              .pointerInput(showVisualizer, showInPlaceLyrics) {
                if (!showVisualizer || showInPlaceLyrics) return@pointerInput
                val threshold = 72.dp.toPx()
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                  val down = awaitFirstDown(
                    requireUnconsumed = false,
                    pass = PointerEventPass.Initial,
                  )
                  var dragX = 0f
                  var dragY = 0f
                  var axis = 0 // 0 = undecided, 1 = horizontal, -1 = vertical, 2 = cancelled
                  while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.none { it.pressed }) break
                    if (axis == 2) continue
                    if (event.changes.size > 1) {
                      // A second finger joined: pinch or multi-touch, not a track swipe.
                      axis = 2
                      continue
                    }
                    val change = event.changes.firstOrNull { it.id == down.id } ?: continue
                    val delta = change.positionChange()
                    if (axis == 0) {
                      dragX += delta.x
                      dragY += delta.y
                      if (abs(dragX) > touchSlop || abs(dragY) > touchSlop) {
                        axis = if (abs(dragX) > abs(dragY)) 1 else -1
                      }
                    } else if (axis == 1) {
                      dragX += delta.x
                    }
                  }
                  if (axis != 1) return@awaitEachGesture
                  if (dragX > threshold) {
                    if (viewModel.hasPlaylistSupport()) {
                      viewModel.playPrevious()
                    } else {
                      runCatching { PlaybackSession.command("playlist-prev") }
                    }
                  } else if (dragX < -threshold) {
                    if (viewModel.hasPlaylistSupport()) {
                      viewModel.playNext()
                    } else {
                      runCatching { PlaybackSession.command("playlist-next") }
                    }
                  }
                }
              },
            contentAlignment = Alignment.Center,
          ) {
            if (showInPlaceLyrics) {
              lyricsPanel(Modifier.fillMaxSize())
            } else {
              centerVisualizerView(
                if (showVisualizer) Modifier.fillMaxSize()
                else Modifier.size(landscapeMetrics.artworkDp.dp),
                false,
              )
            }
          }
          Column(
            modifier = Modifier.weight(1.1f).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(landscapeMetrics.gapDp.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Box(modifier = Modifier.fillMaxWidth().height(landscapeMetrics.headerDp.dp)) {
              headerBar()
            }
            if (!showInPlaceLyrics) {
              Box(modifier = Modifier.fillMaxWidth().height(landscapeMetrics.metadataDp.dp)) {
                trackMetadataView()
              }
            }
            Box(modifier = Modifier.fillMaxWidth().height(landscapeMetrics.seekbarDp.dp)) {
              Column {
                seekbarView()
                losslessBadge()
              }
            }
            Box(modifier = Modifier.fillMaxWidth().height(landscapeMetrics.mainRowDp.dp)) {
              landscapePlaybackControlsRow()
            }
            Box(modifier = Modifier.fillMaxWidth().height(landscapeMetrics.extrasRowDp.dp)) {
              bottomActionRow()
            }
          }
        }
      }
    }
    if (addToPlaylistDialogOpen && !mediaPath.isNullOrBlank()) {
      val displayTitle = remember(lastValidTitle, displayArtist) {
        cleanSongTitle(lastValidTitle, displayArtist)
      }
      val videoForPlaylist =
        remember(mediaPath, displayTitle) {
          Video(
            id = mediaPath.hashCode().toLong(),
            title = displayTitle,
            displayName = displayTitle,
            path = mediaPath,
            uri = Uri.parse(mediaPath),
            duration = duration?.toLong() ?: 0L,
            durationFormatted = "",
            size = 0L,
            sizeFormatted = "",
            dateModified = 0L,
            dateAdded = 0L,
            mimeType = "audio/*",
            bucketId = "",
            bucketDisplayName = "",
            width = 0,
            height = 0,
            fps = 0f,
            resolution = "",
            isAudio = true,
          )
        }

      val isJellyfinMedia = remember(mediaPath) {
        !mediaPath.isNullOrBlank() &&
          (mediaPath.contains("api_key=", ignoreCase = true) ||
            mediaPath.contains("/Items/", ignoreCase = true) ||
            mediaPath.contains("/Audio/", ignoreCase = true) ||
            mediaPath.contains("jellyfin", ignoreCase = true))
      }

      AddToPlaylistDialog(
        isOpen = true,
        videos = listOf(videoForPlaylist),
        onDismiss = { addToPlaylistDialogOpen = false },
        onSuccess = { addToPlaylistDialogOpen = false },
        isJellyfin = isJellyfinMedia,
      )
    }
    }
  }
  // FlyingCover: while the page morphs, the cover is drawn once, here, above the page's scaled
  // layer, flying from its full-player rectangle to the mini player's artwork. Size and place
  // are read in the layout phase and the transform in the draw phase, so neither a cover swipe
  // nor a morph frame recomposes the page.
  Box(
    modifier = Modifier
      .layout { measurable, _ ->
        val local = coverLocalBounds
        val w = local?.width?.roundToInt()?.coerceAtLeast(0) ?: 0
        val h = local?.height?.roundToInt()?.coerceAtLeast(0) ?: 0
        val placeable = measurable.measure(androidx.compose.ui.unit.Constraints.fixed(w, h))
        layout(w, h) { placeable.place(local?.left?.roundToInt() ?: 0, local?.top?.roundToInt() ?: 0) }
      }
      .graphicsLayer {
        val local = coverLocalBounds
        // With the immersive background on, the background itself lands in the mini player;
        // flying the small in-column cover would show a duplicate album art mid-morph.
        val frame = if (coverShown && local != null && !showImmersiveArtwork) currentTransitionFrame(
          playerWidthPx.takeIf { it > 0f } ?: transitionViewportWidthPx, playerHeightPx) else null
        if (frame == null || local == null) {
          alpha = 0f
          return@graphicsLayer
        }
        val layer = MusicMinimizeTransitionPolicy.flyingCoverLayer(
          frame,
          MusicMinimizeTransitionPolicy.Rect(playerOrigin.x + local.left, playerOrigin.y + local.top, local.width, local.height),
        )
        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
        translationX = layer.translationX
        translationY = layer.translationY
        scaleX = layer.scaleX
        scaleY = layer.scaleY
        // Radius is given pre-scale, so divide to get the intended on-screen corner.
        val radiusPx = MusicMinimizeTransitionPolicy.coverRadiusDp(currentMiniProgress()).dp.toPx() /
          layer.scaleX.coerceAtLeast(.01f)
        shape = RoundedCornerShape(radiusPx)
        clip = true
        alpha = 1f
      },
  ) {
    CoverArtCardImage(bitmap = activeCoverOverride ?: albumArtBitmap, artworkUrl = currentArtworkUri)
  }
  }
}

@Composable
private fun DualPaneSidePanel(
  viewModel: PlayerViewModel,
  playlist: List<PlaylistItem>,
  initialLyricsActive: Boolean = false,
) {
  var selectedTab by remember(initialLyricsActive) { mutableIntStateOf(if (initialLyricsActive) 1 else 0) }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(16.dp),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(bottom = 12.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      GlassChip(
        selected = selectedTab == 0,
        onClick = { selectedTab = 0 },
        label = { Text(stringResource(R.string.player_up_next_title), fontWeight = FontWeight.Bold) },
        colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
          selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
          selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
        glassContainerColor = if (selectedTab == 0) MaterialTheme.colorScheme.primaryContainer else null,
        glassContentColor = if (selectedTab == 0) MaterialTheme.colorScheme.onPrimaryContainer else null,
      )
      GlassChip(
        selected = selectedTab == 1,
        onClick = { selectedTab = 1 },
        label = { Text(stringResource(R.string.player_lyrics_title), fontWeight = FontWeight.Bold) },
        colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
          selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
          selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
        glassContainerColor = if (selectedTab == 1) MaterialTheme.colorScheme.primaryContainer else null,
        glassContentColor = if (selectedTab == 1) MaterialTheme.colorScheme.onPrimaryContainer else null,
      )
    }

    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
      if (selectedTab == 0) {
        UpNextPlaylistContent(
          viewModel = viewModel,
          playlist = playlist,
        )
      } else {
        app.infinity.mpvz.ui.player.controls.components.LyricsView(
          viewModel = viewModel,
          showTitleHeader = false,
        )
      }
    }
  }
}

@Composable
private fun UpNextPlaylistContent(
  viewModel: PlayerViewModel,
  playlist: List<PlaylistItem>,
) {
  val lazyListState = rememberLazyListState()
  val isM3U = viewModel.isPlaylistM3U()

  var displayPlaylist by remember(playlist) { mutableStateOf(playlist) }
  LaunchedEffect(playlist) {
    displayPlaylist = playlist
  }

  val showDragHandle = !isM3U && displayPlaylist.size > 1

  val playingItemIndex by remember(displayPlaylist) {
    derivedStateOf { displayPlaylist.indexOfFirst { it.isPlaying } }
  }

  LaunchedEffect(playingItemIndex) {
    if (playingItemIndex >= 0) {
      lazyListState.animateScrollToItem(playingItemIndex)
    }
  }

  var dragStartIndex by remember { mutableIntStateOf(-1) }
  var dragEndIndex by remember { mutableIntStateOf(-1) }

  val reorderableLazyListState = rememberReorderableLazyListState(lazyListState) { from, to ->
    if (showDragHandle) {
      if (dragStartIndex == -1) {
        dragStartIndex = from.index
      }
      dragEndIndex = to.index
      displayPlaylist = displayPlaylist.toMutableList().apply {
        add(to.index, removeAt(from.index))
      }
    }
  }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(bottom = 12.dp, start = 4.dp, end = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = "Coming up next",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
      ) {
        Text(
          text = "${displayPlaylist.size} tracks",
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onSecondaryContainer,
          modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
      }
    }

    if (displayPlaylist.isEmpty()) {
      Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = "No songs in queue",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    } else {
      LazyColumn(
        state = lazyListState,
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        // A queue can contain the same URI more than once.
        items(displayPlaylist.size, key = { index -> displayPlaylist[index].index }) { index ->
          val item = displayPlaylist[index]
          if (showDragHandle) {
            ReorderableItem(reorderableLazyListState, key = item.index) { isDragging ->
              val isDraggingPrev = remember { mutableStateOf(false) }
              LaunchedEffect(isDragging) {
                if (isDraggingPrev.value && !isDragging) {
                  if (dragStartIndex != -1 && dragEndIndex != -1 && dragStartIndex != dragEndIndex) {
                    viewModel.reorderPlaylistItem(dragStartIndex, dragEndIndex)
                  }
                  dragStartIndex = -1
                  dragEndIndex = -1
                }
                isDraggingPrev.value = isDragging
              }

              UpNextPlaylistItemRow(
                item = item,
                isPlaying = item.isPlaying,
                onClick = { viewModel.playPlaylistItem(item.index) },
                scope = this,
              )
            }
          } else {
            UpNextPlaylistItemRow(
              item = item,
              isPlaying = item.isPlaying,
              onClick = { viewModel.playPlaylistItem(item.index) },
              scope = null,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun UpNextPlaylistItemRow(
  item: PlaylistItem,
  isPlaying: Boolean,
  onClick: () -> Unit,
  scope: ReorderableCollectionItemScope?,
) {
  val bgColor = if (isPlaying) {
    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
  } else {
    MaterialTheme.colorScheme.surfaceContainer
  }

  val itemCoverArt =
    rememberAudioAlbumArt(
      pathOrUri = item.path.ifBlank { item.uri.toString() },
      artworkUri = item.tvgLogo,
    )

  Surface(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .clickable(onClick = onClick),
    shape = RoundedCornerShape(16.dp),
    color = bgColor,
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (scope != null) {
        Icon(
          imageVector = Icons.RoundedFilled.DragHandle,
          contentDescription = "Reorder",
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = with(scope) {
            Modifier
              .size(24.dp)
              .draggableHandle()
          },
        )
        Spacer(modifier = Modifier.width(8.dp))
      }

      Surface(
        modifier = Modifier.size(44.dp),
        shape = RoundedCornerShape(10.dp),
        color = if (isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
      ) {
        val itemImageBitmap = remember(itemCoverArt) { itemCoverArt?.asImageBitmap() }
        val hasRemoteImage = item.tvgLogo.isNotBlank() && (item.tvgLogo.startsWith("http://", ignoreCase = true) || item.tvgLogo.startsWith("https://", ignoreCase = true))
        if (itemImageBitmap != null || hasRemoteImage) {
          if (itemImageBitmap != null) {
            Image(
              bitmap = itemImageBitmap,
              contentDescription = null,
              contentScale = ContentScale.Crop,
              modifier = Modifier.fillMaxSize(),
            )
          } else {
            RemoteImage(
              url = item.tvgLogo,
              contentDescription = null,
              contentScale = ContentScale.Crop,
              modifier = Modifier.fillMaxSize(),
            )
          }
          if (isPlaying) {
            val paused by PlaybackSession.propBoolean["pause"].collectAsState()
            val isPlaybackActive = paused != true
            Box(
              modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f)),
              contentAlignment = Alignment.Center,
            ) {
              MiniAudioVisualizer(
                isPlaying = isPlaybackActive,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(width = 18.dp, height = 16.dp),
              )
            }
          }
        } else {
          if (isPlaying) {
            val paused by PlaybackSession.propBoolean["pause"].collectAsState()
            val isPlaybackActive = paused != true
            Box(
              modifier = Modifier.fillMaxSize(),
              contentAlignment = Alignment.Center,
            ) {
              MiniAudioVisualizer(
                isPlaying = isPlaybackActive,
                color = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(width = 18.dp, height = 16.dp),
              )
            }
          } else {
            Icon(
              imageVector = Icons.RoundedFilled.Audiotrack,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(20.dp),
            )
          }
        }
      }

      Spacer(modifier = Modifier.width(12.dp))

      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = item.title.stripAudioExtension(),
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = if (isPlaying) FontWeight.Bold else FontWeight.SemiBold,
          color = if (isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (item.duration.isNotBlank()) {
          Text(
            text = item.duration,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}



private fun formatSec(totalSeconds: Long): String {
  val secs = totalSeconds.coerceAtLeast(0L)
  val hours = secs / 3600
  val minutes = (secs % 3600) / 60
  val remainingSecs = secs % 60
  return if (hours > 0) {
    String.format(Locale.US, "%d:%02d:%02d", hours, minutes, remainingSecs)
  } else {
    String.format(Locale.US, "%d:%02d", minutes, remainingSecs)
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReactiveIconButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  onLongClick: (() -> Unit)? = null,
  enabled: Boolean = true,
  content: @Composable () -> Unit,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()
  val haptic = LocalHapticFeedback.current
  val appearance = koinInject<AppearancePreferences>()
  val liquidGlassSurfaces by appearance.liquidGlassSurfaces.collectAsState()
  val isDarkGlass = MaterialTheme.colorScheme.background.luminance() < 0.5f
  val accentTint = app.infinity.mpvz.ui.theme.CleanFrostedGlassPolicy.vibrantAccent(MaterialTheme.colorScheme.primary, isDarkGlass)
  val lightGlassModifier = if (liquidGlassSurfaces) {
    Modifier
      .clip(CircleShape)
      .background(accentTint.copy(alpha = if (isDarkGlass) 0.28f else 0.24f), CircleShape)
      .border(
        0.95.dp,
        Brush.verticalGradient(
          listOf(
            Color.White.copy(alpha = if (isDarkGlass) 0.44f else 0.78f),
            accentTint.copy(alpha = if (isDarkGlass) 0.36f else 0.38f),
          ),
        ),
        CircleShape,
      )
  } else {
    Modifier.playerGlassPane(enabled = false, cornerRadius = 999.dp)
  }
  val reducedMotion = AppMotion.playerReducedMotion()

  val scale by animateFloatAsState(
    targetValue = if (isPressed) 0.96f else 1f,
    animationSpec = if (isPressed) AppMotion.Spatial.Press else AppMotion.Spatial.Release,
    label = "reactive_icon_button_scale",
  )

  if (onLongClick != null) {
    Box(
      modifier =
        modifier
          .tvFocusHighlight(CircleShape, enabled = enabled, focusedScale = 1.08f)
          .appPressFeedback(interactionSource, enabled, pressedScale = 0.96f, reduceMotion = reducedMotion)
          .graphicsLayer {
            scaleX = scale.coerceAtMost(1f)
            scaleY = scale.coerceAtMost(1f)
          }
          .then(lightGlassModifier)
          .clip(CircleShape)
          .combinedClickable(
            interactionSource = interactionSource,
            indication = ripple(bounded = false, radius = 24.dp),
            enabled = enabled,
            onClick = {
              haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              onClick()
            },
            onLongClick = {
              haptic.performHapticFeedback(HapticFeedbackType.LongPress)
              onLongClick()
            },
          )
          .padding(8.dp),
      contentAlignment = Alignment.Center,
    ) {
      content()
    }
  } else {
    IconButton(
      onClick = {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onClick()
      },
      enabled = enabled,
      interactionSource = interactionSource,
      modifier =
        modifier
          .tvFocusHighlight(CircleShape, enabled = enabled, focusedScale = 1.08f)
          .appPressFeedback(interactionSource, enabled, pressedScale = 0.96f)
          .graphicsLayer {
            scaleX = scale.coerceAtMost(1f)
            scaleY = scale.coerceAtMost(1f)
          }
          .then(lightGlassModifier),
    ) {
      content()
    }
  }
}

@Composable
private fun ReactiveSurfaceButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  shape: Shape = CircleShape,
  color: Color = MaterialTheme.colorScheme.primary,
  shadowElevation: Dp = 0.dp,
  enabled: Boolean = true,
  content: @Composable () -> Unit,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()
  val haptic = LocalHapticFeedback.current
  val appearance = koinInject<AppearancePreferences>()
  val liquidGlassSurfaces by appearance.liquidGlassSurfaces.collectAsState()

  val scale by animateFloatAsState(
    targetValue = if (isPressed) 0.88f else 1f,
    animationSpec = spring(dampingRatio = 0.55f, stiffness = 900f),
    label = "reactive_surface_button_scale",
  )

  Surface(
    onClick = {
      haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
      onClick()
    },
    shape = shape,
    // One material owner: a second translucent elevated Surface can rasterize a
    // faceted backing inside the palette-glass circle on device GPUs.
    color = if (liquidGlassSurfaces) Color.Transparent else color,
    tonalElevation = 0.dp,
    shadowElevation = if (liquidGlassSurfaces) 0.dp else shadowElevation,
    enabled = enabled,
    interactionSource = interactionSource,
    modifier =
      modifier.graphicsLayer {
        scaleX = scale.coerceAtMost(1f)
        scaleY = scale.coerceAtMost(1f)
      }.playerGlassPane(enabled = liquidGlassSurfaces, cornerRadius = 999.dp),
  ) {
    content()
  }
}

private fun String.stripAudioExtension(): String {
  val dotIndex = lastIndexOf('.')
  if (dotIndex <= 0) return this
  val ext = substring(dotIndex + 1)
  return if (ext.length in 2..5 && ext.none { it.isWhitespace() }) substring(0, dotIndex) else this
}

/** Rounded clip in the page layer's own coordinates; after the layer's scale it is the live page rect. */
private class MusicPageClipShape(
  private val width: Float,
  private val height: Float,
  private val cornerRadiusPx: Float,
) : androidx.compose.ui.graphics.Shape {
  override fun createOutline(
    size: androidx.compose.ui.geometry.Size,
    layoutDirection: androidx.compose.ui.unit.LayoutDirection,
    density: androidx.compose.ui.unit.Density,
  ): androidx.compose.ui.graphics.Outline = androidx.compose.ui.graphics.Outline.Rounded(
    androidx.compose.ui.geometry.RoundRect(
      0f, 0f, width.coerceAtMost(size.width), height.coerceAtMost(size.height),
      androidx.compose.ui.geometry.CornerRadius(cornerRadiusPx),
    ),
  )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AudioSeekButton(
  forward: Boolean,
  seconds: Int,
  enabled: Boolean,
  modifier: Modifier = Modifier.size(48.dp),
  onClick: () -> Unit,
) {
  val duration = pluralStringResource(R.plurals.seconds, seconds, seconds)
  val label = stringResource(if (forward) R.string.player_seek_forward else R.string.player_seek_backward, duration)
  val tint =
    if (enabled) {
      MaterialTheme.colorScheme.onSurface
    } else {
      MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    }
  TooltipBox(
    positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
    tooltip = { PlainTooltip { Text(label) } },
    state = rememberTooltipState(),
  ) {
    ReactiveIconButton(onClick = onClick, enabled = enabled, modifier = modifier) {
      Icon(
        imageVector = if (forward) Icons.RoundedFilled.FastForward else Icons.RoundedFilled.FastRewind,
        contentDescription = label,
        tint = tint,
        modifier = Modifier.size(28.dp),
      )
    }
  }
}

@Composable
private fun ExpressiveTransportSideButton(
  onClick: () -> Unit,
  size: Dp,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  active: Boolean = false,
  content: @Composable () -> Unit,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val reducedMotion = AppMotion.playerReducedMotion()
  val glassPreferences = koinInject<AppearancePreferences>()
  val liquidGlassSurfaces by glassPreferences.liquidGlassSurfaces.collectAsState()
  val cornerSpec = if (reducedMotion) AppMotion.ReducedDp else AppMotion.Spatial.SnappyDp
  val cornerRadius by animateDpAsState(
    targetValue = if (pressed || active) 16.dp else size / 2,
    animationSpec = cornerSpec,
    label = "transportSideCorner",
  )
  val isDarkGlass = MaterialTheme.colorScheme.background.luminance() < 0.5f
  val containerColor by animateColorAsState(
    targetValue =
      if (liquidGlassSurfaces) {
        when {
          !enabled -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.16f)
          active -> MaterialTheme.colorScheme.primary.copy(alpha = if (isDarkGlass) 0.38f else 0.24f)
          pressed -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = if (isDarkGlass) 0.44f else 0.54f)
          else -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = if (isDarkGlass) 0.28f else 0.38f)
        }
      } else {
        when {
          // A disabled button dims as a whole, not just its icon.
          !enabled -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.38f)
          active -> MaterialTheme.colorScheme.primaryContainer
          pressed -> MaterialTheme.colorScheme.secondaryContainer
          else -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f)
        }
      },
    animationSpec = if (reducedMotion) snap() else AppMotion.Effect.Color,
    label = "transportSideColor",
  )
  val shape = RoundedCornerShape(cornerRadius)
  val glassBorder = if (liquidGlassSurfaces) {
    BorderStroke(
      0.85.dp,
      Brush.verticalGradient(
        listOf(
          Color.White.copy(alpha = if (isDarkGlass) (if (active) 0.42f else 0.26f) else 0.72f),
          if (isDarkGlass) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.10f),
        ),
      ),
    )
  } else null

  Surface(
    onClick = onClick,
    shape = shape,
    color = containerColor,
    border = glassBorder,
    enabled = enabled,
    interactionSource = interactionSource,
    modifier =
      modifier
        .size(size)
        .tvFocusHighlight(shape, enabled = enabled, focusedScale = 1.08f)
        .appPressFeedback(interactionSource, enabled, pressedScale = 0.90f, reduceMotion = reducedMotion)
        .playerGlassPane(enabled = liquidGlassSurfaces, cornerRadius = cornerRadius),
  ) {
    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
      content()
    }
  }
}

@Composable
private fun ExpressivePlayPauseButton(
  isPlaying: Boolean,
  height: Dp,
  compact: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  content: @Composable () -> Unit,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val reducedMotion = AppMotion.playerReducedMotion()
  val playGlassPreferences = koinInject<AppearancePreferences>()
  val playLiquidGlass by playGlassPreferences.liquidGlassSurfaces.collectAsState()
  val cornerSpec = if (reducedMotion) AppMotion.ReducedDp else AppMotion.Spatial.SnappyDp
  val cornerRadius by animateDpAsState(
    targetValue =
      when {
        pressed -> 14.dp
        isPlaying -> if (compact) 18.dp else 22.dp
        else -> height / 2
      },
    animationSpec = cornerSpec,
    label = "playPauseCorner",
  )
  val shape = RoundedCornerShape(cornerRadius)

  val isDarkPlayGlass = MaterialTheme.colorScheme.background.luminance() < 0.5f
  val accentGlass = app.infinity.mpvz.ui.theme.CleanFrostedGlassPolicy.vibrantAccent(
    MaterialTheme.colorScheme.primary,
    isDarkPlayGlass,
  )
  val playContainerColor = if (playLiquidGlass) {
    accentGlass.copy(alpha = if (isDarkPlayGlass) 0.56f else 0.46f)
  } else {
    MaterialTheme.colorScheme.primary
  }
  val playBorder = if (playLiquidGlass) {
    BorderStroke(
      1.dp,
      Brush.verticalGradient(
        listOf(
          Color.White.copy(alpha = if (isDarkPlayGlass) 0.50f else 0.78f),
          accentGlass.copy(alpha = if (isDarkPlayGlass) 0.38f else 0.42f),
        ),
      ),
    )
  } else null
  val playContentTint = if (playLiquidGlass) {
    if (isDarkPlayGlass) Color.White else MaterialTheme.colorScheme.onSurface
  } else {
    MaterialTheme.colorScheme.onPrimary
  }

  Surface(
    onClick = onClick,
    shape = shape,
    color = playContainerColor,
    contentColor = playContentTint,
    border = playBorder,
    tonalElevation = 0.dp,
    shadowElevation = if (playLiquidGlass) 0.dp else 6.dp,
    interactionSource = interactionSource,
    modifier =
      modifier
        .height(height)
        .tvFocusHighlight(shape, enabled = true, focusedScale = 1.05f)
        .appPressFeedback(interactionSource, enabled = true, pressedScale = 0.94f, reduceMotion = reducedMotion)
        .clip(shape),
  ) {
    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
      content()
    }
  }
}

/** Cross-fades + scales icon changes the mpvrx way; no-op under reduced motion. */
@Composable
private fun AnimatedIcon(
  imageVector: AppIcon,
  contentDescription: String?,
  modifier: Modifier = Modifier,
  tint: Color = LocalContentColor.current,
) {
  val reducedMotion = AppMotion.playerReducedMotion()
  AnimatedContent(
    targetState = imageVector,
    transitionSpec = { AppMotion.iconChange(reducedMotion) },
    label = "animatedIcon",
  ) { icon ->
    Icon(imageVector = icon, contentDescription = contentDescription, tint = tint, modifier = modifier)
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RowScope.ExpressiveConnectedBarButton(
  index: Int,
  itemCount: Int,
  height: Dp,
  selected: Boolean,
  onClick: () -> Unit,
  enabled: Boolean = true,
  onLongClick: (() -> Unit)? = null,
  onLongClickLabel: String? = null,
  ambientContainer: Color = Color.Unspecified,
  content: @Composable (Color) -> Unit,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val reducedMotion = AppMotion.playerReducedMotion()
  val cornerSpec = if (reducedMotion) AppMotion.ReducedDp else AppMotion.Spatial.SnappyDp
  val weightSpec = if (reducedMotion) AppMotion.ReducedAlpha else AppMotion.Spatial.ExpressiveFast
  val startCorner by animateDpAsState(
    targetValue =
      when {
        index == 0 -> if (pressed) 16.dp else height / 2
        pressed || selected -> 14.dp
        else -> 6.dp
      },
    animationSpec = cornerSpec,
    label = "connectedStartCorner",
  )
  val endCorner by animateDpAsState(
    targetValue =
      when {
        index == itemCount - 1 -> if (pressed) 16.dp else height / 2
        pressed || selected -> 14.dp
        else -> 6.dp
      },
    animationSpec = cornerSpec,
    label = "connectedEndCorner",
  )
  val weight by animateFloatAsState(
    targetValue =
      when {
        pressed -> 1.15f
        selected -> 1.06f
        else -> 1f
      },
    animationSpec = weightSpec,
    label = "connectedWeight",
  )
  val connGlassPrefs = koinInject<AppearancePreferences>()
  val connLiquidGlass by connGlassPrefs.liquidGlassSurfaces.collectAsState()
  val isDarkConnGlass = MaterialTheme.colorScheme.background.luminance() < 0.5f
  val containerColor by animateColorAsState(
    targetValue =
      if (connLiquidGlass) {
        when {
          !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.14f)
          selected -> MaterialTheme.colorScheme.primary.copy(alpha = if (isDarkConnGlass) 0.38f else 0.24f)
          else -> ambientContainer.copy(alpha = if (isDarkConnGlass) 0.30f else 0.36f)
        }
      } else {
        when {
          !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
          selected -> MaterialTheme.colorScheme.secondaryContainer
          else -> ambientContainer
        }
      },
    animationSpec = if (reducedMotion) androidx.compose.animation.core.snap() else AppMotion.Effect.Color,
    label = "connectedContainerColor",
  )
  val contentColor by animateColorAsState(
    targetValue =
      when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
        connLiquidGlass && selected -> if (isDarkConnGlass) Color.White else MaterialTheme.colorScheme.primary
        selected -> MaterialTheme.colorScheme.onSecondaryContainer
        connLiquidGlass -> if (isDarkConnGlass) Color.White.copy(alpha = 0.88f) else MaterialTheme.colorScheme.onSurface
        else -> MaterialTheme.colorScheme.onSurfaceVariant
      },
    animationSpec = if (reducedMotion) androidx.compose.animation.core.snap() else AppMotion.Effect.Color,
    label = "connectedContentColor",
  )
  val shape =
    RoundedCornerShape(
      topStart = startCorner,
      bottomStart = startCorner,
      topEnd = endCorner,
      bottomEnd = endCorner,
    )

  Box(
    modifier =
      Modifier
        .weight(weight)
        .height(height)
        .tvFocusHighlight(shape, enabled = enabled, focusedScale = 1.06f)
        .appPressFeedback(interactionSource, enabled, pressedScale = 0.92f, reduceMotion = reducedMotion)
        .clip(shape)
        .playerGlassPane(enabled = connLiquidGlass, cornerRadius = 14.dp)
        .background(containerColor)
        .then(
          if (connLiquidGlass) {
            Modifier.border(
              0.85.dp,
              Brush.verticalGradient(
                listOf(
                  Color.White.copy(alpha = if (isDarkConnGlass) (if (selected) 0.42f else 0.24f) else 0.70f),
                  if (isDarkConnGlass) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.10f),
                ),
              ),
              shape,
            )
          } else Modifier,
        )
        .then(
          if (onLongClick != null) {
            Modifier.combinedClickable(
              interactionSource = interactionSource,
              indication = ripple(bounded = true),
              enabled = enabled,
              onClick = onClick,
              onLongClick = onLongClick,
              onLongClickLabel = onLongClickLabel,
            )
          } else {
            Modifier.clickable(
              interactionSource = interactionSource,
              indication = ripple(bounded = true),
              enabled = enabled,
              onClick = onClick,
            )
          },
        ),
    contentAlignment = Alignment.Center,
  ) {
    content(contentColor)
  }
}
