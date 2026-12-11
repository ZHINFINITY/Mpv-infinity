/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player.screenshot

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import androidx.documentfile.provider.DocumentFile
import app.infinity.mpvz.preferences.PlayerPreferences
import app.infinity.mpvz.ui.player.PlaybackSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class ScreenshotFormat(
  val title: String,
  val mpvValue: String,
  val extension: String,
  val mimeType: String,
  val androidFallback: Boolean,
) {
  PNG("PNG", "png", "png", "image/png", true),
  JPG("JPG", "jpg", "jpg", "image/jpeg", true),
  JPEG("JPEG", "jpeg", "jpeg", "image/jpeg", true),
  WEBP("WebP", "webp", "webp", "image/webp", true),
}

data class ScreenshotSettings(
  val format: ScreenshotFormat = ScreenshotFormat.PNG,
  val template: String = "mpv_snapshot_%Y%m%d_%H%M%S",
  val quality: Int = 90,
  val pngCompression: Int = 7,
  val webpLossless: Boolean = false,
  val folderUri: String = "",
) {
  companion object {
    fun fromPreferences(preferences: PlayerPreferences): ScreenshotSettings =
      ScreenshotSettings(
        format = preferences.screenshotFormat.get(),
        template = preferences.screenshotTemplate.get(),
        quality = preferences.screenshotQuality.get(),
        pngCompression = preferences.screenshotPngCompression.get(),
        webpLossless = preferences.screenshotWebpLossless.get(),
        folderUri = preferences.screenshotFolderUri.get(),
      )
  }
}

data class ScreenshotMetadata(
  val filename: String? = null,
  val filenameNoExt: String? = null,
  val mediaTitle: String? = null,
  val path: String? = null,
  val positionSeconds: Double = 0.0,
)

data class ScreenshotSaveResult(
  val displayName: String,
  val uri: Uri?,
  val file: File?,
)

object ScreenshotSaver {
  private const val SNAPSHOT_FOLDER = "mpvSnaps"
  private const val WEBP_LOSSLESS_ANDROID_QUALITY = 75
  private const val SKIA_DEFAULT_PNG_COMPRESSION_LEVEL = 6

  /** Set by PlayerActivity so native (Media3) snapshots can PixelCopy the visible surface. */
  @Volatile
  var nativeSurfaceProvider: (() -> SurfaceView?)? = null

  /** Optional Media3 SubtitleView provider for compositing SRT/VTT/PGS cues onto native captures. */
  @Volatile
  var nativeSubtitleViewProvider: (() -> View?)? = null

  /** Optional LibassSubtitleSurfaceView provider for compositing ASS/SSA cues onto native captures. */
  @Volatile
  var nativeLibassOverlayProvider: (() -> TextureView?)? = null

  suspend fun save(
    context: Context,
    settings: ScreenshotSettings,
    includeSubtitles: Boolean,
    useNativeCapture: Boolean = false,
    metadata: ScreenshotMetadata? = null,
  ): Result<ScreenshotSaveResult> =
    withContext(Dispatchers.IO) {
      runCatching {
        val resolvedMetadata =
          if (useNativeCapture) {
            metadata ?: fallbackMetadataFromQueue()
          } else {
            metadata ?: captureMetadataFromMpv()
          }
        val displayName =
          ScreenshotTemplate.buildFileName(
            template = settings.template,
            extension = settings.format.extension,
            filename = resolvedMetadata.filename,
            filenameNoExt = resolvedMetadata.filenameNoExt,
            mediaTitle = resolvedMetadata.mediaTitle,
            path = resolvedMetadata.path,
            positionSeconds = resolvedMetadata.positionSeconds,
          )
        val tempFile =
          if (useNativeCapture) {
            captureFromNativeSurface(context, settings, includeSubtitles)
              ?: error("Native video surface is not ready for screenshot")
          } else {
            captureFromMpv(context, settings, includeSubtitles)
              ?: error("mpv does not support ${settings.format.title} format on this device")
          }
        try {
          saveToPictures(context, tempFile, displayName, settings.format, settings.folderUri)
        } finally {
          tempFile.delete()
        }
      }
    }

  fun applyMpvScreenshotOptions(settings: ScreenshotSettings) {
    PlaybackSession.setOptionString("screenshot-format", settings.format.mpvValue)
    PlaybackSession.setOptionString("screenshot-template", settings.template)
    PlaybackSession.setOptionString("screenshot-jpeg-quality", settings.quality.coerceIn(1, 100).toString())
    PlaybackSession.setOptionString("screenshot-webp-quality", settings.quality.coerceIn(1, 100).toString())
    PlaybackSession.setOptionString("screenshot-png-compression", settings.pngCompression.coerceIn(0, 9).toString())
    PlaybackSession.setOptionString("screenshot-webp-lossless", if (settings.webpLossless) "yes" else "no")
    PlaybackSession.setOptionString("screenshot-webp-compression", "0")
  }

  private fun captureMetadataFromMpv(): ScreenshotMetadata =
    ScreenshotMetadata(
      filename = PlaybackSession.getPropertyString("filename"),
      filenameNoExt = PlaybackSession.getPropertyString("filename/no-ext"),
      mediaTitle = PlaybackSession.getPropertyString("media-title"),
      path = PlaybackSession.getPropertyString("path"),
      positionSeconds = PlaybackSession.getPropertyDouble("time-pos") ?: 0.0,
    )

  private fun fallbackMetadataFromQueue(): ScreenshotMetadata {
    val item = PlaybackSession.queue.value.currentItem
    val uriPath = item?.originalUri?.substringBefore('?')?.substringBefore('#')
    val leaf = uriPath?.substringAfterLast('/')?.let { runCatching { Uri.decode(it) }.getOrDefault(it) }
    val resolvedName = leaf?.takeIf { it.isNotBlank() } ?: item?.title?.takeIf { it.isNotBlank() }
    return ScreenshotMetadata(
      filename = resolvedName,
      filenameNoExt = resolvedName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() },
      mediaTitle = item?.title,
      path = uriPath,
      positionSeconds = 0.0,
    )
  }

  private fun createTempScreenshotFile(
    context: Context,
    extension: String,
  ): File = File.createTempFile("mpv_snapshot_", ".${extension.lowercase(Locale.US)}", context.cacheDir)

  private suspend fun captureFromNativeSurface(
    context: Context,
    settings: ScreenshotSettings,
    includeSubtitles: Boolean,
  ): File? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
    val capturedBitmap =
      withContext(Dispatchers.Main) {
        val surfaceView = nativeSurfaceProvider?.invoke() ?: return@withContext null
        val width = surfaceView.width
        val height = surfaceView.height
        val surfaceValid = surfaceView.holder?.surface?.isValid == true
        if (width <= 0 || height <= 0 || !surfaceValid) return@withContext null
        val bitmap =
          suspendCancellableCoroutine<Bitmap?> { continuation ->
            val target = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
              PixelCopy.request(
                surfaceView,
                target,
                { copyResult ->
                  if (copyResult == PixelCopy.SUCCESS && continuation.isActive) {
                    continuation.resume(target)
                  } else {
                    target.recycle()
                    if (continuation.isActive) continuation.resume(null)
                  }
                },
                Handler(Looper.getMainLooper()),
              )
            } catch (_: IllegalArgumentException) {
              target.recycle()
              if (continuation.isActive) continuation.resume(null)
            }
          } ?: return@withContext null
        if (includeSubtitles) {
          compositeNativeSubtitlesOnMain(surfaceView, bitmap)
        }
        bitmap
      } ?: return null

    return try {
      withContext(Dispatchers.Default) {
        encodeBitmapToTempFile(context, capturedBitmap, settings)
      }
    } finally {
      capturedBitmap.recycle()
    }
  }

  private fun compositeNativeSubtitlesOnMain(
    surfaceView: SurfaceView,
    destination: Bitmap,
  ) {
    val surfaceLoc = IntArray(2)
    surfaceView.getLocationInWindow(surfaceLoc)
    val canvas = Canvas(destination)

    nativeSubtitleViewProvider?.invoke()?.let { subtitleView ->
      if (subtitleView.visibility == View.VISIBLE && subtitleView.width > 0 && subtitleView.height > 0) {
        runCatching {
          val subLoc = IntArray(2)
          subtitleView.getLocationInWindow(subLoc)
          canvas.save()
          canvas.translate((subLoc[0] - surfaceLoc[0]).toFloat(), (subLoc[1] - surfaceLoc[1]).toFloat())
          subtitleView.draw(canvas)
          canvas.restore()
        }
      }
    }

    nativeLibassOverlayProvider?.invoke()?.let { libassOverlay ->
      if (
        libassOverlay.visibility == View.VISIBLE &&
        libassOverlay.isAvailable &&
        libassOverlay.width > 0 &&
        libassOverlay.height > 0
      ) {
        runCatching {
          val overlayBitmap = libassOverlay.bitmap ?: return@runCatching
          try {
            val subLoc = IntArray(2)
            libassOverlay.getLocationInWindow(subLoc)
            canvas.save()
            canvas.translate((subLoc[0] - surfaceLoc[0]).toFloat(), (subLoc[1] - surfaceLoc[1]).toFloat())
            canvas.drawBitmap(overlayBitmap, 0f, 0f, null)
            canvas.restore()
          } finally {
            overlayBitmap.recycle()
          }
        }
      }
    }
  }

  private suspend fun captureFromMpv(
    context: Context,
    settings: ScreenshotSettings,
    includeSubtitles: Boolean,
  ): File? {
    val flags = if (includeSubtitles) "subtitles" else "video"
    return when (settings.format) {
      ScreenshotFormat.PNG -> captureMpvPngOffThread(context, settings.pngCompression, flags)
      ScreenshotFormat.WEBP -> captureMpvWebpOffThread(context, settings, flags)
      ScreenshotFormat.JPG,
      ScreenshotFormat.JPEG,
      -> captureMpvJpegWithFallback(context, settings, flags)
    }
  }

  /**
   * Captures an uncompressed (level 0) PNG from libmpv so PlaybackSession.nativeLock and the mpv
   * playloop are held for tens of milliseconds instead of seconds, then re-deflates IDAT chunks
   * off-thread on Dispatchers.Default when pngCompression > 0.
   */
  private suspend fun captureMpvPngOffThread(
    context: Context,
    pngCompression: Int,
    flags: String,
  ): File? {
    val rawPng = captureFastMpvRawPng(context, flags) ?: return null
    val level = pngCompression.coerceIn(0, 9)
    if (level == 0) return rawPng

    val recompressed = createTempScreenshotFile(context, "png")
    val succeeded =
      try {
        withContext(Dispatchers.Default) {
          PngRecompressor.recompress(rawPng, recompressed, level)
        }
      } catch (_: Throwable) {
        false
      }
    if (succeeded && recompressed.exists() && recompressed.length() in 1L..rawPng.length()) {
      rawPng.delete()
      return recompressed
    }
    recompressed.delete()
    return rawPng
  }

  /**
   * Avoids blocking mpv's core thread on slow libwebp lossless/high-effort encoding by capturing
   * a level-0 PNG and encoding WebP on Dispatchers.Default whenever Android supports the requested
   * WebP mode natively.
   */
  private suspend fun captureMpvWebpOffThread(
    context: Context,
    settings: ScreenshotSettings,
    flags: String,
  ): File? {
    val canEncodeOnAndroid = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R || !settings.webpLossless
    if (canEncodeOnAndroid) {
      val rawPng = captureFastMpvRawPng(context, flags)
      if (rawPng != null) {
        try {
          val encoded =
            withContext(Dispatchers.Default) {
              transcodeFileViaAndroidBitmap(context, rawPng, settings)
            }
          if (encoded != null) return encoded
        } finally {
          rawPng.delete()
        }
      }
    }

    // API < 30 lossless WebP (or bitmap decode fallback): use libmpv with compression=0 so
    // nativeLock is not held for seconds.
    val direct = createTempScreenshotFile(context, settings.format.extension)
    PlaybackSession.setOptionString("screenshot-format", "webp")
    PlaybackSession.setOptionString("screenshot-webp-quality", settings.quality.coerceIn(1, 100).toString())
    PlaybackSession.setOptionString("screenshot-webp-lossless", if (settings.webpLossless) "yes" else "no")
    PlaybackSession.setOptionString("screenshot-webp-compression", "0")
    PlaybackSession.command("screenshot-to-file", direct.absolutePath, flags)
    if (direct.exists() && direct.length() > 0L) return direct
    direct.delete()

    val fallbackRaw = captureFastMpvRawPng(context, flags) ?: return null
    return try {
      withContext(Dispatchers.Default) {
        transcodeFileViaAndroidBitmap(context, fallbackRaw, settings)
      }
    } finally {
      fallbackRaw.delete()
    }
  }

  private suspend fun captureMpvJpegWithFallback(
    context: Context,
    settings: ScreenshotSettings,
    flags: String,
  ): File? {
    val direct = createTempScreenshotFile(context, settings.format.extension)
    PlaybackSession.setOptionString("screenshot-format", "jpeg")
    PlaybackSession.setOptionString("screenshot-jpeg-quality", settings.quality.coerceIn(1, 100).toString())
    PlaybackSession.command("screenshot-to-file", direct.absolutePath, flags)
    if (direct.exists() && direct.length() > 0L) return direct
    direct.delete()

    val fallbackRaw = captureFastMpvRawPng(context, flags) ?: return null
    return try {
      withContext(Dispatchers.Default) {
        transcodeFileViaAndroidBitmap(context, fallbackRaw, settings)
      }
    } finally {
      fallbackRaw.delete()
    }
  }

  private fun captureFastMpvRawPng(
    context: Context,
    flags: String,
  ): File? {
    val rawPng = createTempScreenshotFile(context, "png")
    PlaybackSession.setOptionString("screenshot-format", "png")
    PlaybackSession.setOptionString("screenshot-png-compression", "0")
    PlaybackSession.command("screenshot-to-file", rawPng.absolutePath, flags)
    if (rawPng.exists() && rawPng.length() > 0L) return rawPng
    rawPng.delete()
    return null
  }

  private fun transcodeFileViaAndroidBitmap(
    context: Context,
    sourcePng: File,
    settings: ScreenshotSettings,
  ): File? {
    val bitmap = BitmapFactory.decodeFile(sourcePng.absolutePath) ?: return null
    return try {
      encodeBitmapToTempFile(context, bitmap, settings)
    } finally {
      bitmap.recycle()
    }
  }

  private fun encodeBitmapToTempFile(
    context: Context,
    bitmap: Bitmap,
    settings: ScreenshotSettings,
  ): File? {
    val output = createTempScreenshotFile(context, settings.format.extension)
    var success = false
    try {
      output.outputStream().buffered().use { stream ->
        if (!bitmap.compress(settings.compressFormat(), settings.compressQuality(), stream)) {
          error("Image encoder failed for ${settings.format.title}")
        }
      }
      if (output.length() <= 0L) return null
      if (settings.format == ScreenshotFormat.PNG) {
        val level = settings.pngCompression.coerceIn(0, 9)
        if (level > SKIA_DEFAULT_PNG_COMPRESSION_LEVEL) {
          val recompressed = createTempScreenshotFile(context, "png")
          val recompressedOk =
            runCatching { PngRecompressor.recompress(output, recompressed, level) }.getOrDefault(false)
          if (recompressedOk && recompressed.exists() && recompressed.length() in 1L..output.length()) {
            output.delete()
            success = true
            return recompressed
          }
          recompressed.delete()
        }
      }
      success = true
      return output
    } finally {
      if (!success) output.delete()
    }
  }

  @Suppress("DEPRECATION")
  internal fun ScreenshotSettings.compressFormat(): Bitmap.CompressFormat =
    when (format) {
      ScreenshotFormat.JPG,
      ScreenshotFormat.JPEG,
      -> Bitmap.CompressFormat.JPEG
      ScreenshotFormat.WEBP ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && webpLossless) {
          Bitmap.CompressFormat.WEBP_LOSSLESS
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
          Bitmap.CompressFormat.WEBP_LOSSY
        } else {
          Bitmap.CompressFormat.WEBP
        }
      ScreenshotFormat.PNG -> Bitmap.CompressFormat.PNG
    }

  internal fun ScreenshotSettings.compressQuality(): Int =
    when (format) {
      // Android ignores quality for PNG; PngRecompressor applies pngCompression when > 6.
      ScreenshotFormat.PNG -> 100
      ScreenshotFormat.WEBP ->
        if (webpLossless && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
          WEBP_LOSSLESS_ANDROID_QUALITY
        } else {
          quality.coerceIn(1, 100)
        }
      ScreenshotFormat.JPG,
      ScreenshotFormat.JPEG,
      -> quality.coerceIn(1, 100)
    }

  private fun saveToPictures(
    context: Context,
    tempFile: File,
    displayName: String,
    format: ScreenshotFormat,
    folderUri: String,
  ): ScreenshotSaveResult {
    if (folderUri.isNotBlank()) {
      val tree = DocumentFile.fromTreeUri(context, Uri.parse(folderUri))
        ?: error("Selected screenshot folder is unavailable")
      val target = tree.createFile(format.mimeType, displayName)
        ?: error("Cannot create screenshot in selected folder")
      try {
        context.contentResolver.openOutputStream(target.uri)?.use { output ->
          tempFile.inputStream().use { input -> input.copyTo(output) }
        } ?: error("Cannot open selected screenshot folder")
      } catch (error: Throwable) {
        runCatching { target.delete() }
        throw error
      }
      return ScreenshotSaveResult(displayName = displayName, uri = target.uri, file = null)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val values =
        ContentValues().apply {
          put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
          put(MediaStore.Images.Media.MIME_TYPE, format.mimeType)
          put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$SNAPSHOT_FOLDER")
          put(MediaStore.Images.Media.IS_PENDING, 1)
        }
      val resolver = context.contentResolver
      val uri =
        resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
          ?: error("Failed to create MediaStore entry")
      try {
        resolver.openOutputStream(uri)?.use { output ->
          tempFile.inputStream().use { input -> input.copyTo(output) }
        } ?: error("Failed to open MediaStore output")
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
      } catch (error: Throwable) {
        runCatching { resolver.delete(uri, null, null) }
        throw error
      }
      return ScreenshotSaveResult(displayName = displayName, uri = uri, file = null)
    }

    val picturesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
    val snapshotsDir =
      File(picturesDir, SNAPSHOT_FOLDER).apply {
        if (!exists()) mkdirs()
      }
    val destFile = uniqueFile(snapshotsDir, displayName)
    tempFile.copyTo(destFile, overwrite = false)
    MediaScannerConnection.scanFile(
      context,
      arrayOf(destFile.absolutePath),
      arrayOf(format.mimeType),
      null,
    )
    return ScreenshotSaveResult(displayName = destFile.name, uri = null, file = destFile)
  }

  private fun uniqueFile(
    directory: File,
    displayName: String,
  ): File {
    val baseName = displayName.substringBeforeLast('.', displayName)
    val extension = displayName.substringAfterLast('.', "")
    var candidate = File(directory, displayName)
    var index = 1
    while (candidate.exists()) {
      val suffix = if (extension.isBlank()) "_$index" else "_$index.$extension"
      candidate = File(directory, "$baseName$suffix")
      index++
    }
    return candidate
  }
}

object ScreenshotTemplate {
  private val invalidFileChars = Regex("""[\u0000-\u001F\\/:*?"<>|]""")
  private val whitespace = Regex("""\s+""")

  fun buildFileName(
    template: String,
    extension: String,
    now: LocalDateTime = LocalDateTime.now(),
    filename: String? = null,
    filenameNoExt: String? = null,
    mediaTitle: String? = null,
    path: String? = null,
    positionSeconds: Double = 0.0,
  ): String {
    val resolvedFilename =
      filename?.ifBlank { null }
        ?: path?.substringAfterLast('/')?.ifBlank { null }
        ?: mediaTitle?.ifBlank { null }
        ?: "video"

    val resolvedFilenameNoExt =
      filenameNoExt?.ifBlank { null }
        ?: resolvedFilename.substringBeforeLast('.')

    val posSec = positionSeconds.coerceAtLeast(0.0)
    val totalMs = (posSec * 1000.0).toLong()
    val hours = totalMs / 3600000
    val minutes = (totalMs % 3600000) / 60000
    val seconds = (totalMs % 60000) / 1000
    val milliseconds = totalMs % 1000

    val wHStr = String.format(Locale.US, "%02d", hours)
    val wMStr = String.format(Locale.US, "%02d", minutes)
    val wSStr = String.format(Locale.US, "%02d", seconds)
    val wTStr = String.format(Locale.US, "%03d", milliseconds)

    val rendered =
      template
        .ifBlank { "mpv_snapshot_%Y%m%d_%H%M%S" }
        .replace("%wH", wHStr)
        .replace("%wM", wMStr)
        .replace("%wS", wSStr)
        .replace("%wT", wTStr)
        .replace("%Y", now.format(DateTimeFormatter.ofPattern("yyyy")))
        .replace("%m", now.format(DateTimeFormatter.ofPattern("MM")))
        .replace("%d", now.format(DateTimeFormatter.ofPattern("dd")))
        .replace("%H", now.format(DateTimeFormatter.ofPattern("HH")))
        .replace("%M", now.format(DateTimeFormatter.ofPattern("mm")))
        .replace("%S", now.format(DateTimeFormatter.ofPattern("ss")))
        .replace("%f", resolvedFilename)
        .replace("%F", resolvedFilenameNoExt)
        .replace("%P", "$wHStr:$wMStr:$wSStr.$wTStr")
        .replace("%p", "$wHStr:$wMStr:$wSStr")

    val sanitized =
      rendered
        .replace(invalidFileChars, "_")
        .replace(whitespace, " ")
        .trim()
        .trim('.', ' ')
        .ifBlank { "mpv_snapshot" }
        .take(120)
        .trimEnd('.', ' ', '_')
        .ifBlank { "mpv_snapshot" }
    return "${sanitized.lowercaseExtension(extension)}.${extension.lowercase(Locale.US)}"
  }

  private fun String.lowercaseExtension(extension: String): String =
    removeSuffix(".${extension.lowercase(Locale.US)}")
      .removeSuffix(".${extension.uppercase(Locale.US)}")
}
