package app.infinity.mpvz.preferences

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.infinity.mpvz.domain.thumbnail.ThumbnailDecodePolicy
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
data class CustomThemeData(
  val id: String = UUID.randomUUID().toString(),
  val name: String,
  val mediaPath: String,
  val isVideo: Boolean,
  // Custom media is the theme background; do not add a dim layer by default.
  val overlay: Float = 0f,
  val blur: Float = 0f,
  val brightness: Float = 1f,
  val saturation: Float = 1f,
  val visibility: Float = 1f,
  /** Opacity of app panels/surfaces drawn over the custom media backdrop. */
  val surfaceOpacity: Float = 0.94f,
  val scale: Float = 1f,
  val offsetX: Float = 0f,
  val offsetY: Float = 0f,
  val fitMode: String = "crop",
  val aspectMode: String = "screen",
  val darkText: Boolean = false,
  val loopVideo: Boolean = true,
  val muted: Boolean = true,
  val mediaAspectRatio: Float = 1f,
  val primaryArgb: Int = Color(0xFF6750A4).toArgb(),
  val backgroundArgb: Int = Color(0xFF1C1B1F).toArgb(),
  /** Foreground colour used for text and icons on custom-theme surfaces. */
  val onBackgroundArgb: Int = Color.White.toArgb(),
)

object CustomThemeCodec {
  private val json = Json { ignoreUnknownKeys = true }
  fun encode(value: List<CustomThemeData>): String = json.encodeToString(value)
  fun decode(value: String): List<CustomThemeData> = runCatching {
    json.decodeFromString<List<CustomThemeData>>(value)
  }.getOrDefault(emptyList())
}

fun CustomThemeData.mediaFile(): File = File(mediaPath)

fun copyThemeMedia(context: Context, source: android.net.Uri, isVideo: Boolean): File {
  val directory = File(context.filesDir, "custom-themes").apply { mkdirs() }
  val extension = if (isVideo) ".mp4" else ".jpg"
  val target = File(directory, "${UUID.randomUUID()}$extension")
  context.contentResolver.openInputStream(source).use { input ->
    requireNotNull(input) { "Unable to open selected media" }
    target.outputStream().use { output -> input.copyTo(output) }
  }
  return target
}

fun decodeSampledThemeBitmap(
  mediaPath: String,
  isVideo: Boolean,
  maxEdgePx: Int = 1920,
): Bitmap? {
  if (mediaPath.isBlank()) return null
  val file = File(mediaPath)
  if (!file.isFile || !file.canRead()) return null
  return if (isVideo) {
    val retriever = MediaMetadataRetriever()
    try {
      retriever.setDataSource(file.absolutePath)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 && maxEdgePx > 0) {
        retriever.getScaledFrameAtTime(
          0L,
          MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
          maxEdgePx,
          maxEdgePx,
        )
      } else {
        retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
      }
    } catch (_: Exception) {
      null
    } finally {
      runCatching { retriever.release() }
    }
  } else {
    runCatching {
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeFile(file.absolutePath, bounds)
      if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
      val options = BitmapFactory.Options().apply {
        inSampleSize = ThumbnailDecodePolicy.sampleSize(bounds.outWidth, bounds.outHeight, maxEdgePx)
      }
      BitmapFactory.decodeFile(file.absolutePath, options)
    }.getOrNull()
  }
}

fun sampleThemeColors(file: File, isVideo: Boolean): Triple<Int, Int, Int> {
  val bitmap: Bitmap? = decodeSampledThemeBitmap(file.absolutePath, isVideo, maxEdgePx = 128)
  if (bitmap == null) return Triple(Color(0xFF6750A4).toArgb(), Color(0xFF1C1B1F).toArgb(), Color.White.toArgb())
  val scaled = Bitmap.createScaledBitmap(bitmap, 1, 1, true)
  val color = scaled.getPixel(0, 0)
  if (scaled !== bitmap) scaled.recycle()
  if (!bitmap.isRecycled) bitmap.recycle()
  val red = android.graphics.Color.red(color)
  val green = android.graphics.Color.green(color)
  val blue = android.graphics.Color.blue(color)
  val luminance = (red * 299 + green * 587 + blue * 114) / 1000
  val background = android.graphics.Color.rgb(
    (red * 0.32f).toInt().coerceIn(0, 255),
    (green * 0.32f).toInt().coerceIn(0, 255),
    (blue * 0.32f).toInt().coerceIn(0, 255),
  )
  val primary = android.graphics.Color.rgb(red, green, blue)
  return Triple(primary, background, if (luminance > 150) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
}

fun sampleMediaAspectRatio(file: File, isVideo: Boolean): Float {
  if (isVideo) {
    val retriever = MediaMetadataRetriever()
    return try {
      retriever.setDataSource(file.absolutePath)
      val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toFloatOrNull() ?: 1f
      val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toFloatOrNull() ?: 1f
      val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
      val (displayW, displayH) = if (rotation == 90 || rotation == 270) height to width else width to height
      (displayW / displayH.coerceAtLeast(1f)).coerceIn(0.05f, 20f)
    } catch (_: Exception) {
      1f
    } finally {
      runCatching { retriever.release() }
    }
  }
  val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
  BitmapFactory.decodeFile(file.absolutePath, bounds)
  if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return 1f
  return (bounds.outWidth.toFloat() / bounds.outHeight.coerceAtLeast(1)).coerceIn(0.05f, 20f)
}
