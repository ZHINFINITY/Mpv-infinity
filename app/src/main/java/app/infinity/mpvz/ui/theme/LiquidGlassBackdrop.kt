/* Copyright (c) 2026 ZHINFINITY. See LICENSE for project-specific terms.
 * Independently implemented for Mpv Infinity; no third-party glass source is included.
 */
package app.infinity.mpvz.ui.theme

import android.app.ActivityManager
import android.app.UiModeManager
import android.view.accessibility.AccessibilityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Paint as AndroidPaint
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.graphics.Rect as AndroidRect
import android.view.PixelCopy
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import app.infinity.mpvz.ui.theme.lens.LocalLensGlassEnabled
import app.infinity.mpvz.ui.theme.lens.LocalPageBackdrop
import app.infinity.mpvz.ui.theme.lens.LensGlassPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

private val glassPixelCopyHandler = Handler(Looper.getMainLooper())

/** Immutable frame snapshot: window coordinates prevent every control showing the entire frame. */
/** [underlayLuma] is the frosted sample's bright-percentile sRGB luma (1 = assume a white backdrop). */
data class LiquidGlassFrame(
  val image: ImageBitmap,
  val boundsInWindow: Rect,
  val refractionEnabled: Boolean = true,
  val underlayLuma: Float = 1f,
)

// State is read in the draw phase, not propagated as a new composition tree at sample cadence.
val LocalLiquidGlassBackdrop = compositionLocalOf<State<LiquidGlassFrame?>?> { null }

/**
 * One sampler for the entire player, not one sampler per control. SurfaceView is a separate
 * compositor layer, so ordinary Compose blur cannot sample it. Never requests window copies,
 * changes decoder settings, invokes screenshots, or reads HDR/protected video into a UI texture.
 */
@Composable
fun LiquidGlassBackdropHost(
  surfaceView: SurfaceView?,
  enabled: Boolean,
  visible: Boolean,
  audioOnly: Boolean,
  hdr: Boolean,
  generation: Any?,
  isReady: () -> Boolean,
  isPlaying: () -> Boolean,
  sampleAspect: () -> Double? = { null },
  // Changes when a sheet/panel opens or closes: sampling pauses briefly so the open
  // animation does not compete with PixelCopy, frost and pane redraws.
  transitionKey: Any? = null,
  // Sampling refreshes only the backdrop image; sheet animation and input remain display-driven.
  // Large sheets retain 15 fps video refresh; small controls use the existing 10 fps cadence.
  largeSurfaceVisible: Boolean = true,
  content: @Composable () -> Unit,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val lowRam = remember(context) {
    context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true
  }
  val power = remember(context) { context.applicationContext.getSystemService(PowerManager::class.java) }
  var thermal by remember { mutableStateOf(0) }
  DisposableEffect(enabled, power) {
    if (enabled && power != null && Build.VERSION.SDK_INT >= 29) {
      thermal = power.currentThermalStatus
      val candidate = PowerManager.OnThermalStatusChangedListener { thermal = it }
      val registered = try { power.addThermalStatusListener(candidate); true }
        catch (_: RuntimeException) { thermal = PowerManager.THERMAL_STATUS_SEVERE; false }
      onDispose {
        if (registered) try { power.removeThermalStatusListener(candidate) } catch (_: RuntimeException) { }
      }
    } else {
      onDispose { }
    }
  }
  val eligible = GlassSamplingPolicy.canSample(enabled && GlassDeviceSupport.allowsGlass(context), true, audioOnly, hdr, lowRam, thermal)
  val allowed = eligible && visible
  GlassStartupWatch(active = allowed)
  val tuning = LocalGlassCustomization.current
  val sampledFrost = GlassCustomizationPolicy.sampledFrostStrength(tuning.frost, largeSurfaceVisible)
  val frostPasses = GlassCustomizationPolicy.frostPasses(sampledFrost)
  val frame = remember { mutableStateOf<LiquidGlassFrame?>(null) }
  val captureBuffers = remember { GlassCaptureBuffers() }
  DisposableEffect(Unit) { onDispose { captureBuffers.recycle() } }
  val ready by rememberUpdatedState(isReady)
  val playing by rememberUpdatedState(isPlaying)
  val currentFrost by rememberUpdatedState(sampledFrost)
  val aspect by rememberUpdatedState(sampleAspect)
  val thermalNow by rememberUpdatedState(thermal)
  val largeSurface by rememberUpdatedState(largeSurfaceVisible)
  val settleUntil = remember { longArrayOf(0L) }
  LaunchedEffect(transitionKey) {
    settleUntil[0] = SystemClock.uptimeMillis() + GlassSamplingPolicy.TransitionSettleMs
  }
  // Warm the shared optics program before the first sheet opens (idle, after first frame).
  LaunchedEffect(enabled) {
    if (enabled && RuntimeShaderSupport.available()) {
      delay(GlassSamplingPolicy.ShaderWarmupDelayMs)
      RuntimeShaderSupport.glassOpticsOrNull()
    }
  }
  // Visibility changes stop work, but do not flash the last good scene to black during sheet handoff.
  // Destroy and ineligible still discard. Background stop keeps the last frost so
  // resume is not a clear pane for a second.
  DisposableEffect(surfaceView, generation, eligible, lifecycleOwner) {
    if (!eligible) frame.value = null
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_DESTROY) frame.value = null
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
      // New generation/surface: drop the previous source frost. Background ON_STOP
      // does not dispose this effect, so resume can keep the last frosted frame.
      frame.value = null
    }
  }
  LaunchedEffect(surfaceView, allowed, generation, lifecycleOwner, frostPasses) {
    val source = surfaceView ?: return@LaunchedEffect
    if (!allowed) return@LaunchedEffect
    lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
      var failures = 0
      var unavailableSince: Long? = null
      fun transientFailure() {
        val now = SystemClock.uptimeMillis()
        val first = unavailableSince ?: now.also { unavailableSince = it }
        // Keep the last frosted sample during ambience/interpolation hiccups.
        if (!GlassScenePolicy.retainTransientFrame(now - first) &&
          !GlassScenePolicy.shouldKeepLastFrostedFrame(
            lifecycleStopped = false,
            sourceChanged = false,
            ineligible = !eligible,
          )
        ) frame.value = null
      }
      val screenLocation = IntArray(2)
      while (currentCoroutineContext().isActive) {
        if (!ready() || !source.isAttachedToWindow || !source.holder.surface.isValid) {
          transientFailure()
          delay(if (frame.value != null) GlassScenePolicy.TransientGraceMs else GlassSamplingPolicy.RetryIntervalMs)
          continue
        }
        val settleLeft = GlassSamplingPolicy.settleDelay(SystemClock.uptimeMillis(), settleUntil[0], frame.value != null)
        if (settleLeft > 0L) {
          delay(settleLeft)
          continue
        }
        val sampleStarted = SystemClock.uptimeMillis()
        val crop = GlassScenePolicy.sourceRect(source.width, source.height, aspect())
        val dimensions = crop?.let { GlassSamplingPolicy.sampleSize(it.width, it.height) }
        if (crop == null || dimensions == null) {
          transientFailure()
          delay(GlassSamplingPolicy.RetryIntervalMs)
          continue
        }
        // Only the tiny UI copy is cropped/frosted. The actual video surface remains untouched.
        val frostStrength = currentFrost
        val sampled = withContext(Dispatchers.Default) {
          captureBuffers.sampleMutex.withLock {
            val target = captureBuffers.acquire(dimensions.first, dimensions.second)
            if (target == null) null
            else try {
              val copied = copyGlassFrame(source, crop, target, captureBuffers)
              val frosted = copied?.let { copiedBitmap ->
                frostGlassFrame(
                  copiedBitmap,
                  frostStrength,
                  captureBuffers.pixels,
                  captureBuffers.frostOutput,
                  captureBuffers.frostScratch,
                  captureBuffers.lumaBins,
                )
              }
              if (frosted != null && captureBuffers.markPublished(target)) frosted else null
            } finally {
              captureBuffers.release(target)
            }
          }
        }
        val bitmap = sampled?.first
        if (sampled == null || bitmap == null) {
          transientFailure()
          failures = (failures + 1).coerceAtMost(GlassSamplingPolicy.FailureLimit)
        } else {
          failures = 0
          unavailableSince = null
          source.getLocationOnScreen(screenLocation)
          frame.value = LiquidGlassFrame(bitmap.asImageBitmap(), Rect(
            (screenLocation[0] + crop.left).toFloat(), (screenLocation[1] + crop.top).toFloat(),
            (screenLocation[0] + crop.left + crop.width).toFloat(),
            (screenLocation[1] + crop.top + crop.height).toFloat()),
            underlayLuma = sampled.second)
        }
        // Recover after transient failures instead of permanently disabling glass after three errors.
        delay(if (failures > 0 && frame.value != null) GlassScenePolicy.TransientGraceMs
          else GlassSamplingPolicy.remainingDelay(
            GlassSamplingPolicy.interval(playing(), failures, thermalNow, largeSurface),
            SystemClock.uptimeMillis() - sampleStarted,
          ))
      }
    }
  }
  CompositionLocalProvider(LocalLiquidGlassBackdrop provides frame.takeIf { eligible }, content = content)
}

internal class GlassCaptureBuffers {
  private var first: Bitmap? = null
  private var second: Bitmap? = null
  // Retired scratch buffers survive only while an asynchronous PixelCopy lease still uses them.
  private val retired = ArrayList<Bitmap>(2)
  private val inFlight = IdentityHashMap<Bitmap, Int>()
  private var disposed = false
  private var nextFirst = true
  private var published: Bitmap? = null
  internal val sampleMutex = Mutex()
  var pixels: IntArray = IntArray(0)
    private set
  var frostOutput: IntArray = IntArray(0)
    private set
  var frostScratch: IntArray = IntArray(0)
    private set
  val lumaBins = IntArray(64)
  @get:Synchronized
  val retiredBitmapCount: Int get() = retired.size

  @Synchronized
  fun acquire(width: Int, height: Int): Bitmap? {
    if (disposed) return null
    if (width <= 0 || height <= 0) return null
    if (first?.width != width || first?.height != height) {
      val active = listOfNotNull(first, second)
      val pendingRetirements = active.count { (inFlight[it] ?: 0) > 0 }
      if (retired.size + pendingRetirements > MaxRetiredBitmapCount) return null
      first = null; second = null; published = null
      active.forEach(::retireOrRecycle)
      first = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
      second = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
      pixels = IntArray(width * height)
      frostOutput = IntArray(width * height)
      frostScratch = IntArray(width * height)
      nextFirst = true
    }
    // Compose receives a separate immutable snapshot; keep the latest scratch buffer out of
    // immediate reuse while its sample is being published.
    val preferred = if (nextFirst) first else second
    val alternate = if (preferred === first) second else first
    val result = when {
      preferred != null && preferred !== published && (inFlight[preferred] ?: 0) == 0 -> preferred
      alternate != null && alternate !== published && (inFlight[alternate] ?: 0) == 0 -> alternate
      else -> null
    }
    nextFirst = !nextFirst
    if (result != null) inFlight[result] = (inFlight[result] ?: 0) + 1
    return result
  }

  @Synchronized
  fun retain(bitmap: Bitmap): Boolean {
    if (disposed || bitmap.isRecycled) return false
    inFlight[bitmap] = (inFlight[bitmap] ?: 0) + 1
    return true
  }

  @Synchronized
  fun release(bitmap: Bitmap) {
    val leases = inFlight[bitmap] ?: return
    if (leases > 1) {
      inFlight[bitmap] = leases - 1
      return
    }
    inFlight.remove(bitmap)
    val retiredIndex = retired.indexOfFirst { it === bitmap }
    if (retiredIndex >= 0) {
      retired.removeAt(retiredIndex)
      if (!bitmap.isRecycled) bitmap.recycle()
    } else if (disposed && (bitmap === first || bitmap === second) && !bitmap.isRecycled) {
      bitmap.recycle()
    }
  }

  @Synchronized
  fun markPublished(bitmap: Bitmap): Boolean {
    if (disposed || bitmap.isRecycled || (bitmap !== first && bitmap !== second)) return false
    published = bitmap
    return true
  }

  @Synchronized
  fun recycle() {
    if (disposed) return
    disposed = true
    val active = listOfNotNull(first, second)
    first = null; second = null
    published = null
    pixels = IntArray(0)
    frostOutput = IntArray(0)
    frostScratch = IntArray(0)
    // Teardown is terminal: at most the final active pair may join the four-buffer resize
    // cap while its PixelCopy leases drain. No further allocations are accepted after this.
    active.forEach(::retireOrRecycle)
  }

  private fun retireOrRecycle(bitmap: Bitmap) {
    if (bitmap.isRecycled) return
    if ((inFlight[bitmap] ?: 0) > 0) {
      if (retired.none { it === bitmap }) retired += bitmap
    } else {
      bitmap.recycle()
    }
  }

  companion object {
    const val MaxRetiredBitmapCount = 4
    const val MaxRetiredBitmapCountOnDispose = MaxRetiredBitmapCount + 2
  }
}

private suspend fun copyGlassFrame(
  source: SurfaceView,
  crop: GlassScenePolicy.SourceRect,
  bitmap: Bitmap,
  buffers: GlassCaptureBuffers,
): Bitmap? =
  suspendCancellableCoroutine { continuation ->
    if (!buffers.retain(bitmap)) {
      continuation.resume(null)
      return@suspendCancellableCoroutine
    }
    // PixelCopy exposes no cancellation token. A cancelled coroutine may still have a request
    // writing into this bitmap, so keep its lease until the callback confirms completion.
    val requestLeaseReleased = AtomicBoolean(false)
    fun releaseRequestLease() {
      if (requestLeaseReleased.compareAndSet(false, true)) buffers.release(bitmap)
    }
    try {
      PixelCopy.request(source, AndroidRect(crop.left, crop.top, crop.left + crop.width, crop.top + crop.height), bitmap, { result ->
        try {
          if (result == PixelCopy.SUCCESS && continuation.isActive) {
            continuation.resume(bitmap)
          } else if (continuation.isActive) {
            continuation.resume(null)
          }
        } finally {
          releaseRequestLease()
        }
      }, glassPixelCopyHandler)
    } catch (_: RuntimeException) {
      releaseRequestLease()
      if (continuation.isActive) continuation.resume(null)
    }
  }

internal fun immutableGlassSnapshot(bitmap: Bitmap): Bitmap? =
  // Compose/RenderThread may still reference an older frame after state advances. Do not recycle
  // these immutable copies; their native pixels live until the last frame/shader reference drops.
  if (bitmap.isRecycled) null else bitmap.copy(Bitmap.Config.ARGB_8888, false)

// Returns the frosted bitmap and its bright-percentile luma, measured on the same background pass.
private suspend fun frostGlassFrame(
  bitmap: Bitmap,
  strength: Float,
  pixels: IntArray,
  frostOutput: IntArray,
  frostScratch: IntArray,
  lumaBins: IntArray,
): Pair<Bitmap, Float>? = try {
  withContext(Dispatchers.Default) {
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    // Every API level keeps the same CPU frost on this tiny sample: the API 33+ refraction
    // shader and the older paint path both expect an already-frosted input (visual parity).
    val frosted = GlassFrostPolicy.frostArgbInto(
      pixels, bitmap.width, bitmap.height, frostOutput, frostScratch, strength,
    )
    bitmap.setPixels(frosted, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    val snapshot = immutableGlassSnapshot(bitmap) ?: return@withContext null
    snapshot to GlassSurfacePolicy.underlayLuma(frosted, lumaBins)
  }
} catch (cancelled: CancellationException) {
  throw cancelled
} catch (_: RuntimeException) {
  null
}

/**
 * Background-only optics keep text/icons sharp. All video panes reuse one smoothly frosted
 * sample. API 33+ adds bilinear sampled-scene refraction with an original rounded-pane lens.
 * Older Android uses Paint-filtered frost plus readable film, never nearest-neighbour blocks.
 * With no usable scene (HDR, audio, errors, low-RAM or severe heat): transparent film/rim only.
 */
@Composable
fun Modifier.liquidGlassPane(
  enabled: Boolean,
  opacity: Float = 0.88f,
  highlight: Float = 0.18f,
  cornerRadius: Dp = 24.dp,
  drawRim: Boolean = true,
  materialRole: GlassSurfacePolicy.MaterialRole = GlassSurfacePolicy.MaterialRole.Clear,
  thickSurface: Boolean = false,
): Modifier {
  if (!enabled) return this
  val backdrop = LocalLiquidGlassBackdrop.current
  val tuning = LocalGlassCustomization.current
  // Browser/settings routes share the safe app-background producer. Player video
  // and music palette hosts retain their existing, independently sampled source.
  if (backdrop == null && hasBrowserGlassScene()) {
    return browserGlassPane(enabled,
      if (tuning.overrideMaterial) tuning.opacity else opacity,
      if (tuning.overrideMaterial) tuning.highlight else highlight, cornerRadius,
      drawRim = drawRim, materialRole = materialRole, thickSurface = thickSurface)
  }
  // Edge-to-edge top/selection bars outside a browser scene (e.g. settings screens): no
  // white sheen band, rim line or shadow, which read as a glowing bar; page-background film only.
  if (backdrop == null && GlassSurfacePolicy.isEdgeToEdgeChrome(cornerRadius.value)) {
    return this.background(MaterialTheme.colorScheme.background.copy(alpha = GlassSurfacePolicy.EdgeChromeNoSceneFilmAlpha))
  }
  val tint = MaterialTheme.colorScheme.surfaceContainerHigh
  val frostedFast = tuning.frostedFast
  val darkTheme = GlassSurfacePolicy.srgbLuma(MaterialTheme.colorScheme.surface) < 0.5f
  val themedTint = if (materialRole == GlassSurfacePolicy.MaterialRole.Regular)
    GlassSurfacePolicy.regularTintColor(tint, MaterialTheme.colorScheme.onSurface) else tint
  val alpha = GlassSurfacePolicy.opacity(if (tuning.overrideMaterial) tuning.opacity else opacity)
  val material = GlassSurfacePolicy.materialTuning(materialRole)
  val hostView = LocalView.current
  val glow = GlassSurfacePolicy.highlight(if (tuning.overrideMaterial) tuning.highlight else highlight)
  val reducedMotion = AppMotion.shouldReduceMotion()
  val highContrast = remember(hostView) {
    val context = hostView.context
    if (Build.VERSION.SDK_INT >= 37) {
      context.getSystemService(AccessibilityManager::class.java)?.isHighContrastTextEnabled == true
    } else if (Build.VERSION.SDK_INT >= 34) {
      (context.getSystemService(UiModeManager::class.java)?.contrast ?: 0f) >= 0.5f
    } else false
  }
  val optics = GlassSurfacePolicy.depthOptics(tuning.depth, glow, highContrast)
  val contrastRim = MaterialTheme.colorScheme.outline
  // Sheet text is white on dark themes and black on light ones (PlayerSheet contentColor).
  val lightText = GlassSurfacePolicy.srgbLuma(MaterialTheme.colorScheme.onSurface) >= 0.5f
  val textColor = if (lightText) Color.White else Color.Black
  var paneBounds by remember { mutableStateOf(Rect.Zero) }
  // A large dp radius is commonly used for pills. Keep the shape's radius tied to
  // the actual local bounds instead of letting a wide control inherit a giant
  // rectangle-shaped shadow/material layer.
  val shape = remember(cornerRadius) {
    if (cornerRadius.value >= 999f) RoundedCornerShape(50) else RoundedCornerShape(cornerRadius)
  }
  val shader = remember {
    RuntimeShaderSupport.glassOpticsOrNull()
  }
  return this
    .onGloballyPositioned { coordinates ->
      val windowOrigin = coordinates.localToWindow(Offset.Zero)
      val windowLocation = IntArray(2)
      val screenLocation = IntArray(2)
      hostView.getLocationInWindow(windowLocation)
      hostView.getLocationOnScreen(screenLocation)
      val origin = Offset(
        windowOrigin.x + (screenLocation[0] - windowLocation[0]),
        windowOrigin.y + (screenLocation[1] - windowLocation[1]),
      )
      val next = Rect(origin.x, origin.y, origin.x + coordinates.size.width,
        origin.y + coordinates.size.height)
      if (next != paneBounds) paneBounds = next
    }
    // Draw only the exterior contour, before clipping the material. Unlike a
    // translucent elevated Surface, no shadow footprint can show inside the pane.
    .drawWithCache {
      val geometry = GlassSurfacePolicy.geometry(size.width, size.height, cornerRadius.toPx())
      val outline = Path().apply {
        addRoundRect(androidx.compose.ui.geometry.RoundRect(
          Rect(0f, 0f, geometry.width, geometry.height), CornerRadius(geometry.safeRadius),
        ))
      }
      onDrawBehind {
        if (drawRim && !frostedFast && optics.shadowAlpha > 0f) {
          clipPath(outline, ClipOp.Difference) {
            // Three bounded feather bands approximate a soft, lower-right
            // contact shadow without a bitmap blur or another native elevation.
            for (band in 3 downTo 1) {
              val spread = optics.shadowSpreadDp.dp.toPx() * band / 3f
              drawRoundRect(
                Color.Black.copy(alpha = optics.shadowAlpha * (4 - band) / 6f),
                topLeft = Offset(0.6.dp.toPx(), 1.2.dp.toPx()),
                size = size,
                cornerRadius = CornerRadius(geometry.safeRadius),
                style = Stroke(spread * 2f),
              )
            }
          }
        }
      }
    }
    // Build 1910: clip the sampled material to the explicit rounded path before native drawing.
    .clip(shape)
    .drawWithCache {
      val radius = cornerRadius.toPx().coerceAtMost(minOf(size.width, size.height) / 2f)
      val geometry = GlassSurfacePolicy.geometry(size.width, size.height, radius)
      // This is deliberately a canvas clip around the complete material pass. The
      // hardware outline/clip alone did not constrain sampled pixels reliably on
      // affected devices (notably the settings inset panel).
      val panePath = Path().apply {
        addRoundRect(androidx.compose.ui.geometry.RoundRect(
          rect = Rect(0f, 0f, geometry.width, geometry.height),
          cornerRadius = CornerRadius(geometry.safeRadius),
        ))
      }
      val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG)
      val matrix = Matrix()
      var lastImage: ImageBitmap? = null
      var imageShader: BitmapShader? = null
      val light = GlassSurfacePolicy.TopLeftLight
      val depthTop = Brush.verticalGradient(
        listOf(Color.White.copy(alpha = if (thickSurface) optics.bodyHighlight * 0.72f else 0f), Color.Transparent),
        startY = 0f, endY = 10.dp.toPx().coerceAtLeast(1f))
      val depthBottom = Brush.verticalGradient(
        listOf(Color.Transparent, Color.Black.copy(alpha = if (thickSurface) optics.bodyShade * 0.72f else 0f)),
        startY = (size.height - 12.dp.toPx()).coerceAtLeast(0f), endY = size.height)
      val fastScrimColor = if (frostedFast) CleanFrostedGlassPolicy.scrimColor(darkTheme, selected = false, accentTint = tint) else Color.Transparent
      val fastOuterStroke = if (frostedFast) CleanFrostedGlassPolicy.outerStrokeColor(darkTheme) else Color.Transparent
      val fastOuterStrokePx = if (frostedFast) 0.5.dp.toPx() else 0f
      val fastRimTop = if (frostedFast) CleanFrostedGlassPolicy.rimTopAlpha(darkTheme, selected = false, highlight = glow, rimStrength = tuning.rimStrength) else 0f
      val fastRimBottom = if (frostedFast) CleanFrostedGlassPolicy.rimBottomAlpha(darkTheme, tuning.rimStrength) else 0f
      val fastHairlinePx = if (frostedFast) CleanFrostedGlassPolicy.rimWidthDp(tuning.rimWidthDp).dp.toPx() else 0f
      val fastEdge = if (frostedFast) Brush.linearGradient(listOf(
        Color.White.copy(alpha = fastRimTop),
        Color.Transparent,
        Color.White.copy(alpha = fastRimBottom),
      )) else null
      onDrawBehind {
        clipPath(panePath) {
        val scene = backdrop?.value
        if (scene != null && scene.boundsInWindow.width > 0f && scene.boundsInWindow.height > 0f) {
          if (scene.image !== lastImage) {
            lastImage = scene.image
            imageShader = BitmapShader(scene.image.asAndroidBitmap(), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
              .also {
                // A RuntimeShader input defaults to NEAREST even with FILTER_BITMAP_FLAG.
                if (Build.VERSION.SDK_INT >= 33) it.setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
              }
          }
          val sourceShader = imageShader
          if (sourceShader != null) {
            val bevel = GlassBevelPolicy.params(size.width, size.height, radius,
              tuning.depth, tuning.refraction, reducedMotion, highContrast)
            // Keep the bend on normal dialogs and sheets; only very large
            // surfaces are bounded to avoid turning a full-screen layer into
            // a refraction pass.
            val lensAllowed = scene.refractionEnabled &&
              if (materialRole == GlassSurfacePolicy.MaterialRole.Regular) size.maxDimension <= 1024.dp.toPx()
              else size.minDimension <= 128.dp.toPx() && size.maxDimension <= 512.dp.toPx()
            val mapped = if (frostedFast) {
              if (lensAllowed && !reducedMotion && !highContrast &&
                CleanFrostedGlassPolicy.fastRefractionEnabled(
                  sdkInt = Build.VERSION.SDK_INT,
                  deviceAllowsRefraction = scene.refractionEnabled && RuntimeShaderSupport.available(),
                  refractionStrength = tuning.refraction,
                  edgeBar = false,
                )
              ) {
                RuntimeShaderSupport.bindFastPlayerRefractOrNull(
                  sourceShader = sourceShader,
                  paint = paint,
                  paneWidth = size.width,
                  paneHeight = size.height,
                  originX = paneBounds.left,
                  originY = paneBounds.top,
                  sceneLeft = scene.boundsInWindow.left,
                  sceneTop = scene.boundsInWindow.top,
                  sceneWidth = scene.boundsInWindow.width,
                  sceneHeight = scene.boundsInWindow.height,
                  imageWidth = scene.image.width.toFloat(),
                  imageHeight = scene.image.height.toFloat(),
                  radius = radius,
                  density = density,
                  refractionStrength = tuning.refraction,
                )
              } else {
                false
              }
            } else RuntimeShaderSupport.bindGlassOpticsOrNull(
              shader = shader,
              sourceShader = sourceShader,
              paint = paint,
              paneWidth = size.width,
              paneHeight = size.height,
              originX = paneBounds.left,
              originY = paneBounds.top,
              sceneLeft = scene.boundsInWindow.left,
              sceneTop = scene.boundsInWindow.top,
              sceneWidth = scene.boundsInWindow.width,
              sceneHeight = scene.boundsInWindow.height,
              imageWidth = scene.image.width.toFloat(),
              imageHeight = scene.image.height.toFloat(),
              radius = radius,
              bevel = bevel.bevel,
              lightX = bevel.normalX,
              lightY = bevel.normalY,
              specular = bevel.specular,
              fresnel = bevel.fresnel,
              strength = if (lensAllowed) 4.dp.toPx() * material.refractionMultiplier *
                GlassSurfacePolicy.refractionStrength(tuning.refraction, reducedMotion, highContrast) else 0f,
            )
            if (!mapped) {
              matrix.setScale(scene.boundsInWindow.width / scene.image.width,
                scene.boundsInWindow.height / scene.image.height)
              matrix.postTranslate(scene.boundsInWindow.left - paneBounds.left,
                scene.boundsInWindow.top - paneBounds.top)
              sourceShader.setLocalMatrix(matrix)
              paint.shader = sourceShader
            }
            // A color-only music palette is not an opaque image backdrop.
            // Preserve the real view underneath while adding its extracted tint.
            paint.alpha = if (scene.refractionEnabled) 255
              else (255f * GlassSurfacePolicy.browserSampleAlpha(alpha)).toInt()
            drawIntoCanvas { canvas ->
              canvas.nativeCanvas.drawRoundRect(0f, 0f, size.width, size.height, radius, radius, paint)
            }
          }
        }
        // Film guarantees readable controls, even when sampling is intentionally unavailable.
        val filmColor = PlayerAmbientTintPolicy.filmColor(themedTint, PlayerAmbientTint.color,
          isPlayerHost = backdrop != null, lightText = lightText)
        // Regular sheets keep the see-through reference film (opacity * 0.42); only a bright
        // backdrop raises it, bounded at a light RegularMaximumFilmAlpha (never an opaque slab).
        val centerFilm = if (materialRole == GlassSurfacePolicy.MaterialRole.Regular)
          GlassSurfacePolicy.regularAdaptiveFilmAlpha(alpha, scene?.underlayLuma ?: 1f, filmColor, textColor,
            optics.bodyHighlight, optics.bodyShade)
        else (alpha * material.tintAlpha).coerceAtMost(0.72f)
        val filmAlpha = if (materialRole == GlassSurfacePolicy.MaterialRole.Regular) GlassSurfacePolicy.filmAlpha(centerFilm, highContrast)
          else GlassSurfacePolicy.filmAlpha(
            if (scene == null) GlassSurfacePolicy.browserFallbackAlpha(alpha) else centerFilm, highContrast)
        // When video sampling is temporarily unavailable, the ambient video
        // presentation remains underneath this Compose layer. Do not cover it
        // with the theme's dark surface tint (which reads as a black control
        // on devices where SurfaceView sampling is unavailable); keep the
        // fallback to the rim/highlight optics and let the ambient colour show
        // through. A sampled scene still receives the normal glass film.
        // Only player backdrop hosts provide LocalLiquidGlassBackdrop; browser/settings fallbacks
        // (backdrop == null) keep their legibility film.
        if (frostedFast) {
          val isRegular = materialRole == GlassSurfacePolicy.MaterialRole.Regular
          val rawFastAlpha = if (scene != null || backdrop == null) {
            CleanFrostedGlassPolicy.scrimAlpha(
              darkTheme = darkTheme,
              selected = false,
              hasScene = scene != null,
              regular = isRegular,
              opacity = alpha,
            )
          } else {
            CleanFrostedGlassPolicy.playerLiveFallbackAlpha(
              darkTheme = darkTheme,
              regular = isRegular,
              opacity = alpha,
            )
          }
          val fastAlpha = GlassSurfacePolicy.filmAlpha(rawFastAlpha, highContrast)
          drawRoundRect(fastScrimColor.copy(alpha = fastAlpha), cornerRadius = CornerRadius(radius))
          if (drawRim && fastOuterStroke.alpha > 0f) {
            drawRoundRect(fastOuterStroke, cornerRadius = CornerRadius(radius), style = Stroke(fastOuterStrokePx))
          }
          if (drawRim && fastEdge != null && (fastRimTop > 0.002f || fastRimBottom > 0.002f)) {
            drawRoundRect(fastEdge, cornerRadius = CornerRadius(radius), style = Stroke(fastHairlinePx))
          }
        } else {
          if (scene != null || backdrop == null) {
            // Player hosts adopt the ambient glow colour (read here, in draw) instead of the
            // theme's dark surface, so sheets and the chapter pill follow the ambience.
            drawRoundRect(filmColor.copy(alpha = filmAlpha),
              cornerRadius = CornerRadius(radius))
          }
          drawRoundRect(Brush.verticalGradient(listOf(
            Color.White.copy(alpha = optics.bodyHighlight),
            Color.Transparent,
            Color.Black.copy(alpha = optics.bodyShade))), cornerRadius = CornerRadius(radius))
          if (thickSurface) {
            drawRoundRect(depthTop, cornerRadius = CornerRadius(radius))
            drawRoundRect(depthBottom, cornerRadius = CornerRadius(radius))
          }
        }
        }
      }
    }
    // Player panes already render the sampled video through GLASS_OPTICS above.
    // Applying the independent page blur/lens here would refract the same pane twice.
    .then(if (backdrop == null && LocalLensGlassEnabled.current && LocalPageBackdrop.current != null) {
      val pageBackdrop = LocalPageBackdrop.current!!
      Modifier.drawBackdrop(
        backdrop = pageBackdrop,
        shape = { shape },
        effects = {
          // Kyant order is colour filter -> blur -> lens; this surface has no filter.
          val frostBlur = (2.5f * tuning.frost).coerceIn(0f, 8f)
          blur(
            if (materialRole == GlassSurfacePolicy.MaterialRole.Regular) {
              maxOf(GlassSurfacePolicy.RegularMinimumFrostDp, frostBlur)
            } else {
              frostBlur
            },
          )
          val minCornerRadiusPx = cornerRadius.toPx().coerceAtMost(size.minDimension / 2f)
          lens(
            refractionHeight = LensGlassPolicy.refractionHeightPx(24.dp.toPx(), minCornerRadiusPx, tuning.lensDepth),
            refractionAmount = LensGlassPolicy.refractionAmountPx(16.dp.toPx(), size.minDimension, tuning.lensRefraction),
            depthEffect = tuning.lensDepth > 0f,
            chromaticAberration = tuning.colourEdge,
          )
        },
        onDrawSurface = { drawRoundRect(Color.Transparent, cornerRadius = CornerRadius(24.dp.toPx())) },
      )
    } else Modifier)
    .glassRimLight(shape = shape, enabled = drawRim && !frostedFast, ambient = if (backdrop != null) ({ PlayerAmbientTint.color }) else null,
      highContrast = highContrast)
}

// Original analytic edge lens. Only the background shader is distorted; control content is not.
internal const val GLASS_OPTICS = """
uniform shader scene;
uniform float2 pane;
uniform float2 origin;
uniform float2 sceneOrigin;
uniform float2 sceneSize;
uniform float2 imageSize;
uniform float radius;
uniform float bevel;
uniform float2 light;
uniform float specular;
uniform float fresnel;
uniform float strength;
half4 sampleAt(float2 windowPosition) {
  float2 uv = clamp((windowPosition - sceneOrigin) / sceneSize, float2(0.0), float2(1.0));
  // Pixel centres and explicit bilinear filtering avoid a magnified nearest-neighbour grid.
  return scene.eval(clamp(uv * imageSize, float2(0.5), imageSize - float2(0.5)));
}
half4 main(float2 p) {
  float2 center = pane * 0.5;
  float2 delta = p - center;
  float2 core = max(center - radius, float2(0.0));
  float2 nearest = clamp(delta, -core, core);
  float2 radial = delta - nearest;
  float radialLength = length(radial);
  // Rounded-rectangle SDF supplies one coherent body normal at corners and straight edges.
  float2 normal = radial / max(radialLength, 0.001);
  float edgeDistance = radius - radialLength;
  float bevelBand = 1.0 - smoothstep(0.0, max(bevel, 0.001), max(edgeDistance, 0.0));
  float grazing = 1.0 - abs(dot(normal, light));
  float facing = max(dot(normal, light), 0.0);
  float fresnelTerm = pow(clamp(grazing, 0.0, 1.0), 3.0) * fresnel;
  float directionalReflection = (facing * specular + fresnelTerm) * bevelBand;
  float2 bent = origin + p - normal * strength * bevelBand * bevelBand;
  bent += light * strength * 0.35 * directionalReflection;
  // The shared frame is already frosted before publication; a second multi-tap blur here
  // multiplies pane cost without improving the material.
  half4 color = sampleAt(bent);
  return half4(color.rgb + directionalReflection * 0.12, 1.0);
}
"""
