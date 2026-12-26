package app.infinity.mpvz.ui.player

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import androidx.media3.ui.PlayerView

internal val PlaybackSessionState.readyForCrop: Boolean
  get() = generation > 0L && generation == activeGeneration && currentItem != null &&
    (phase == PlaybackPhase.READY || phase == PlaybackPhase.BACKGROUND)

// time-pos notifications can coalesce while the main thread is busy, especially at 4x.
internal fun cropClockJump(deltaSeconds: Double, elapsedMs: Long, speed: Double?, paused: Boolean): Boolean {
  val rate = speed?.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
  val expected = if (paused) 0.0 else elapsedMs.coerceAtLeast(0L) * rate / 1000.0
  return deltaSeconds < -0.1 || deltaSeconds > expected + 0.5
}

/** Keep the media baseline across a pause, but exclude paused time from expected playback. */
internal class CropPlaybackClock {
  private var lastTime: Double? = null
  private var lastUpdate = 0L
  private var paused = false

  fun onPauseChanged(value: Boolean, now: Long) {
    if (paused && !value) lastUpdate = now
    paused = value
  }

  fun advanced(seconds: Double, now: Long, speed: Double?): Boolean {
    val delta = seconds - (lastTime ?: seconds)
    val jump = cropClockJump(delta, now - lastUpdate, speed, paused)
    lastUpdate = now
    lastTime = seconds
    return jump
  }
}

// Even on a paused image a new format needs up to three agreeing samples.
// Drive confirmations from copy completion, never a polling loop.
internal class CropConfirmation {
  private var remaining = 0
  private var streak = 0
  private var lastInset: Int? = null

  fun reset() {
    remaining = 9
    streak = 0
    lastInset = null
  }

  fun needsAnother(inset: Int?): Boolean {
    if (remaining <= 0 || streak >= 3) return false
    // A paused seek can still return the old buffer on the first read.
    streak = when {
      inset == null -> 0
      inset == lastInset -> streak + 1
      else -> 1
    }
    lastInset = inset
    remaining--
    return remaining > 0 && streak < 3
  }
}

/** Main-thread timing of surface reads. A retry never schedules a second retry. */
internal class CropReadSchedule(
  private val eligible: () -> Boolean,
  private val postAt: (Long, () -> Unit) -> Unit,
  private val retry: () -> Unit,
) {
  private var deadline = 0L
  private var failures = 0
  private var revision = 0L

  fun reset() {
    revision++
    deadline = 0L
    failures = 0
  }

  fun ready(now: Long) = now >= deadline && eligible()

  fun started(now: Long) {
    revision++
    deadline = now + 25L
  }

  fun succeeded() {
    failures = 0
  }

  fun failed(now: Long, allowRetry: Boolean) {
    deadline = now + (64L shl failures).coerceAtMost(1000L)
    failures = (failures + 1).coerceAtMost(4)
    if (!allowRetry) return
    val token = revision
    postAt(deadline) {
      // Both a seek and a detach reset this schedule. A normal read can also win the race.
      if (revision == token && eligible()) retry()
    }
  }
}

/**
 * No frame goes through this object on the way to the display. PixelCopy reads a
 * downscaled sample of the most recently queued buffer. Only the Android surface's
 * geometry can change. Direct output therefore trades exact cut timing for HDR fidelity.
 */
@UnstableApi
internal class SurfaceCropController(
  private val player: ExoPlayer? = null,
  private val eligible: () -> Boolean = { true },
  private val paused: () -> Boolean = { player?.isPlaying == false },
  private val applyScale: (Float) -> Unit,
) {
  private val main = Handler(Looper.getMainLooper())
  private val thread = HandlerThread("dynamic-crop")
  private val worker by lazy {
    thread.start()
    Handler(thread.looper)
  }
  private val detector = LetterboxDetector()
  private val tracker = LetterboxTracker(directNative = player != null)
  @Volatile private var sampleEpoch = 0L
  private val confirmation = CropConfirmation()
  private val reads = CropReadSchedule(
    eligible,
    postAt = { deadline, retry -> main.postAtTime({ retry() }, deadline) },
    retry = { requestSample(allowRetry = false) },
  )
  private val pixels by lazy { IntArray(LetterboxDetector.WIDTH * LetterboxDetector.HEIGHT) }
  private val bitmap by lazy {
    Bitmap.createBitmap(LetterboxDetector.WIDTH, LetterboxDetector.HEIGHT, Bitmap.Config.ARGB_8888)
  }
  private var view: View? = null
  // mpv renders its own side bars into the output buffer. Media3's SurfaceView
  // already has the source aspect, and is centered by its parent.
  private var fittedAspect: Double? = null
  private var surface: SurfaceView? = null
  private var listener: VideoFrameMetadataListener? = null
  private var generation = 0L
  private var pending = false
  private var scale = 1f
  private var released = false
  private val layout = View.OnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
    if (r - l != oldR - oldL || b - t != oldB - oldT) {
      // Layout is not evidence that the video switched aspect ratio.
      resize()
      onSeek()
      sample()
    }
  }

  private fun pictureWidth(output: SurfaceView): Int =
    fittedAspect?.let { fittedVideoWidth(output.width, output.height, it) } ?: output.width

  private fun resize() {
    val width = view?.width ?: return
    val output = surface ?: return
    if (width > 0 && output.width > 0 && output.height > 0) {
      updateScale(tracker.scale(width, pictureWidth(output)))
    }
  }

  fun attachMpv(output: SurfaceView, displayAspect: Double) {
    check(player == null)
    if (released) return
    detach()
    fittedAspect = displayAspect
    view = output
    surface = output
    output.addOnLayoutChangeListener(layout)
    sample()
  }

  fun onSeek() {
    sampleEpoch++
    confirmation.reset()
    reads.reset()
    tracker.interrupt()
  }

  fun attach(target: PlayerView) {
    val player = checkNotNull(player)
    if (released) return
    val output = target.videoSurfaceView as? SurfaceView ?: return detach()
    if (view === target && surface === output) {
      sample()
      return
    }
    detach()
    view = target
    surface = output
    output.addOnLayoutChangeListener(layout)
    target.addOnLayoutChangeListener(layout)
    val token = generation
    val afterRender = Handler(player.playbackLooper)
    val callback = VideoFrameMetadataListener { _, _, _, _ ->
      val epoch = sampleEpoch
      // Media3 notifies before releasing the buffer. Let the render call
      // return, then give the producer a short head start on queueing it.
      // PixelCopy has no presentation timestamp, so cut timing is best effort.
      afterRender.post {
        main.postDelayed({
          if (token == generation && epoch == sampleEpoch) sample()
        }, 3L)
      }
    }
    listener = callback
    player.setVideoFrameMetadataListener(callback)
    sample()
  }

  fun detach() {
    generation++
    listener?.let { player?.clearVideoFrameMetadataListener(it) }
    listener = null
    surface?.removeOnLayoutChangeListener(layout)
    view?.removeOnLayoutChangeListener(layout)
    fittedAspect = null
    view = null
    surface = null
    onSeek()
    tracker.reset()
    updateScale(1f)
  }

  fun release() {
    detach()
    released = true
    if (thread.isAlive) thread.quitSafely()
  }

  private fun updateScale(value: Float) {
    if (scale == value) return
    scale = value
    applyScale(value)
  }

  // True only when a read was accepted. At most one readback can be in flight.
  fun sample(): Boolean = requestSample(allowRetry = true)

  private fun requestSample(allowRetry: Boolean): Boolean {
    val target = view ?: return false
    val output = surface ?: return false
    val now = SystemClock.uptimeMillis()
    if (pending || !reads.ready(now) || !output.isShown) return false
    val w = pictureWidth(output)
    val h = output.height
    val maxWidth = target.width
    val source = output.holder.surface
    if (w <= 0 || h <= 0 || maxWidth <= w || !source.isValid) return false
    // PixelCopy reads the original buffer, independently of the applied View scale.
    // Avoid feeding either the pillarboxes or the previous zoom back to detection.
    val rect = if (fittedAspect != null) {
      val frame = output.holder.surfaceFrame
      val bufferWidth = frame.width()
      val bufferHeight = frame.height()
      if (bufferWidth <= 0 || bufferHeight <= 0) return false
      val side = ((output.width - w).toLong() * bufferWidth / (2L * output.width)).toInt()
      Rect(side, 0, bufferWidth - side, bufferHeight)
    } else null
    val token = generation
    val epoch = sampleEpoch
    pending = true
    reads.started(now)
    worker.post {
      fun finish(result: LetterboxDetector.Evidence?, failed: Boolean = false) {
        main.post {
          pending = false
          if (token != generation || epoch != sampleEpoch ||
            w != pictureWidth(output) || h != output.height || maxWidth != target.width
          ) {
            // A paused seek may have delivered its only frame while this copy was pending.
            reads.reset()
            sample()
          } else if (eligible()) {
            // A pinch may also have started while PixelCopy was in flight.
            val pausedRead = paused()
            val confirm = pausedRead && confirmation.needsAnother(result?.inset)
            if (failed) reads.failed(SystemClock.uptimeMillis(), allowRetry && (!pausedRead || confirm))
            else reads.succeeded()
            tracker.observe(result, failed = failed)
            resize()
            if (confirm && !failed) {
              main.postDelayed({
                if (epoch == sampleEpoch && paused()) sample()
              }, 128L)
            }
          }
        }
      }
      try {
        PixelCopy.request(source, rect, bitmap, { status ->
          if (status == PixelCopy.SUCCESS) {
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            finish(if (player != null) detector.measureDirect(pixels) else detector.measure(pixels))
          } else {
            finish(null, failed = true)
          }
        }, worker)
      } catch (_: IllegalArgumentException) {
        // Surface destroyed between checking isValid and requesting the copy.
        finish(null, failed = true)
      }
    }
    return true
  }
}
