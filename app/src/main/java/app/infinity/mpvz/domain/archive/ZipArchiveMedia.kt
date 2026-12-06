package app.infinity.mpvz.domain.archive

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.text.format.Formatter
import app.infinity.mpvz.domain.media.model.Video
import app.infinity.mpvz.utils.storage.FileTypeUtils
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.GregorianCalendar
import java.util.Locale
import java.util.zip.ZipException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Media inside ZIP archives, read in place through mpv's `archive://` protocol.
 *
 * The archive is never copied into app storage: the central directory is read from the picked
 * source (a plain path or a SAF content:// descriptor), and each playable entry becomes a queue
 * item whose URI is `archive://<source>|<entry>`. mpv opens that with its libarchive demuxer, so
 * every entry in the archive is playable instead of only the first one.
 */
object ZipArchiveMedia {
  private const val PLAYBACK_SCHEME = "archive"

  private val ARCHIVE_EXTENSIONS = setOf("zip", "cbz")

  private const val MAX_ENTRIES = 100_000
  private const val MAX_CENTRAL_DIRECTORY_BYTES = 64L * 1024L * 1024L
  private const val EOCD_SIGNATURE = 0x06054b50
  private const val EOCD_LENGTH = 22
  private const val ZIP64_LOCATOR_SIGNATURE = 0x07064b50
  private const val ZIP64_LOCATOR_LENGTH = 20
  private const val ZIP64_EOCD_SIGNATURE = 0x06064b50
  private const val ZIP64_EOCD_LENGTH = 56
  private const val CENTRAL_HEADER_SIGNATURE = 0x02014b50
  private const val CENTRAL_HEADER_LENGTH = 46

  internal class ArchiveEntry(
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val time: Long,
  )

  private data class PlaybackLocation(
    val archivePath: String,
    val entryPath: String,
  )

  data class OpenedPlayback(
    val uri: String,
    val descriptor: ParcelFileDescriptor? = null,
  )

  /**
   * Lists every playable entry in [uri] as a playable [Video], in archive order, without copying
   * the archive. Descriptor and directory reads run off the calling thread.
   */
  suspend fun playlistContent(
    context: Context,
    uri: Uri,
  ): List<Video> =
    withContext(Dispatchers.IO) {
      val source = resolveArchiveSource(uri) ?: throw IOException("Unsupported ZIP source")
      val videos = allMedia(context, source, includeAudio = true).getOrThrow().distinctBy(Video::path)
      currentCoroutineContext().ensureActive()
      require(videos.isNotEmpty()) { "ZIP archive contains no playable media" }
      videos
    }

  fun isArchive(path: String?): Boolean =
    path?.substringAfterLast('.', "")?.lowercase(Locale.ROOT) in ARCHIVE_EXTENSIONS

  /** The archive a picked SAF or file URI points at, without copying it. */
  private fun resolveArchiveSource(uri: Uri): String? =
    when (uri.scheme?.lowercase(Locale.ROOT)) {
      // Content URIs stay content URIs: the descriptor is read directly, because re-opening the
      // backing file by path is denied without broad storage access.
      "content" -> uri.toString()
      "file" ->
        uri.path
          ?.let(::File)
          ?.takeIf { it.isFile && it.canRead() }
          ?.absolutePath
      else -> null
    }

  private fun normalizeArchiveSource(source: String): String? =
    when {
      source.startsWith("content://") -> source
      source.startsWith("file://") -> Uri.parse(source).path?.takeIf { File(it).isAbsolute }
      File(source).isAbsolute -> File(source).absolutePath
      else -> null
    }

  fun playbackUri(
    archivePath: String,
    entryPath: String,
  ): String {
    val entry = normalizeEntryPath(entryPath) ?: error("Unsafe ZIP entry path")
    require(entry.isNotEmpty()) { "ZIP entry path is empty" }
    val escapedArchivePath = archivePath.replace("%", "%25").replace("|", "%7C")
    return "$PLAYBACK_SCHEME://$escapedArchivePath|$entry"
  }

  fun isPlaybackUri(value: String): Boolean = parsePlaybackLocation(value) != null

  fun sourceOf(value: String): String? = parsePlaybackLocation(value)?.archivePath

  fun entryPathOf(value: String): String? = parsePlaybackLocation(value)?.entryPath

  private fun parsePlaybackLocation(value: String): PlaybackLocation? {
    val prefix = "$PLAYBACK_SCHEME://"
    if (!value.startsWith(prefix, ignoreCase = true)) return null
    val encodedLocation = value.substring(prefix.length)
    val separator = encodedLocation.indexOf('|')
    if (separator <= 0 || separator == encodedLocation.lastIndex) return null

    val archivePath =
      percentDecode(encodedLocation.substring(0, separator))
        ?.let(::normalizeArchiveSource) ?: return null
    val entryPath =
      normalizeEntryPath(encodedLocation.substring(separator + 1))?.takeIf(String::isNotEmpty) ?: return null
    return PlaybackLocation(archivePath, entryPath)
  }

  private fun percentDecode(value: String): String? {
    if ('%' !in value) return value
    val out = java.io.ByteArrayOutputStream(value.length)
    var index = 0
    while (index < value.length) {
      val character = value[index]
      if (character == '%') {
        if (index + 2 >= value.length) return null
        val byte = value.substring(index + 1, index + 3).toIntOrNull(16) ?: return null
        out.write(byte)
        index += 3
      } else {
        out.write(character.toString().toByteArray(Charsets.UTF_8))
        index += 1
      }
    }
    return String(out.toByteArray(), Charsets.UTF_8)
  }

  /**
   * Resolves an archive playback URI to something mpv can open. Plain paths are handed to mpv
   * directly; SAF sources are exposed through a held `fd://` descriptor that the caller must keep
   * alive and close once playback moves on.
   */
  fun openPlayback(
    context: Context,
    value: String,
  ): OpenedPlayback {
    val location = parsePlaybackLocation(value) ?: throw IOException("Invalid ZIP entry")
    if (!location.archivePath.startsWith("content://")) {
      val file = File(location.archivePath)
      if (!file.isFile || !file.canRead()) throw IOException("ZIP source is unavailable")
      return OpenedPlayback(playbackUri(location.archivePath, location.entryPath))
    }
    val descriptor = openDescriptor(context, Uri.parse(location.archivePath))
    return try {
      // mpv reads the held descriptor through fd:// (not closed by mpv); the session closes it.
      OpenedPlayback("$PLAYBACK_SCHEME://fd://${descriptor.fd}|${location.entryPath}", descriptor)
    } catch (error: Exception) {
      descriptor.close()
      throw error
    }
  }

  fun allMedia(
    context: Context,
    source: String,
    includeAudio: Boolean,
  ): Result<List<Video>> =
    runCatching {
      val archiveSource = normalizeArchiveSource(source) ?: throw IOException("Unsupported ZIP source")
      val archiveFile = File(archiveSource)
      val archiveName = archiveDisplayName(context, Uri.parse(archiveSource), archiveFile.takeIf(File::isAbsolute))
      val archiveModified = archiveModifiedMillis(context, archiveSource, archiveFile)
      readEntries(context, archiveSource).mapNotNull { entry ->
        val fullPath = normalizedEntryName(entry) ?: return@mapNotNull null
        if (entry.isDirectory || !isPlayable(fullPath, includeAudio)) return@mapNotNull null
        videoItem(context, archiveSource, archiveName, archiveModified, entry, fullPath)
      }
    }

  fun sourceAvailable(
    context: Context,
    source: String,
  ): Boolean =
    runCatching {
      if (source.startsWith("content://")) {
        openDescriptor(context, Uri.parse(source)).use { true }
      } else {
        File(source).let { it.isFile && it.canRead() }
      }
    }.getOrDefault(false)

  fun sourceDeleted(
    context: Context,
    source: String,
  ): Boolean {
    if (source.startsWith("content://")) return !sourceAvailable(context, source)
    val file = File(source)
    val appOwned = file.absolutePath.startsWith(context.filesDir.absolutePath + File.separator)
    if (!appOwned && !file.exists()) return true
    return try {
      Os.stat(file.absolutePath)
      false
    } catch (error: ErrnoException) {
      error.errno == OsConstants.ENOENT
    }
  }

  private fun openDescriptor(
    context: Context,
    uri: Uri,
  ): ParcelFileDescriptor {
    val descriptor =
      context.contentResolver.openFileDescriptor(uri, "r") ?: throw IOException("ZIP source is unavailable")
    try {
      Os.lseek(descriptor.fileDescriptor, 0L, OsConstants.SEEK_SET)
      return descriptor
    } catch (error: Exception) {
      descriptor.close()
      throw IOException("ZIP source must support seekable access", error)
    }
  }

  private fun readEntries(
    context: Context,
    source: String,
  ): List<ArchiveEntry> {
    if (source.startsWith("content://")) {
      return ParcelFileDescriptor.AutoCloseInputStream(openDescriptor(context, Uri.parse(source))).use { stream ->
        readCentralDirectory(stream.channel)
      }
    }
    return RandomAccessFile(source, "r").use { file -> readCentralDirectory(file.channel) }
  }

  private fun readFully(
    channel: FileChannel,
    position: Long,
    length: Int,
  ): ByteBuffer {
    val buffer = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN)
    var offset = position
    while (buffer.hasRemaining()) {
      val read = channel.read(buffer, offset)
      if (read < 0) throw EOFException("Truncated ZIP archive")
      offset += read
    }
    buffer.flip()
    return buffer
  }

  private fun ByteBuffer.u16(index: Int): Int = getShort(index).toInt() and 0xFFFF

  private fun ByteBuffer.u32(index: Int): Long = getInt(index).toLong() and 0xFFFFFFFFL

  /** Lists entries from the central directory using positional reads only (no path re-open). */
  internal fun readCentralDirectory(channel: FileChannel): List<ArchiveEntry> {
    val fileSize = channel.size()
    if (fileSize < EOCD_LENGTH) throw ZipException("Not a ZIP archive")
    val tailLength = minOf(fileSize, EOCD_LENGTH + 0xFFFFL).toInt()
    val tailStart = fileSize - tailLength
    val tail = readFully(channel, tailStart, tailLength)
    val eocd =
      (tailLength - EOCD_LENGTH downTo 0).firstOrNull { index ->
        tail.getInt(index) == EOCD_SIGNATURE && index + EOCD_LENGTH + tail.u16(index + 20) <= tailLength
      } ?: throw ZipException("Not a ZIP archive")

    var entryCount = tail.u16(eocd + 10).toLong()
    var directorySize = tail.u32(eocd + 12)
    var directoryOffset = tail.u32(eocd + 16)
    var directoryEnd = tailStart + eocd
    if (entryCount == 0xFFFFL || directorySize == 0xFFFFFFFFL || directoryOffset == 0xFFFFFFFFL) {
      val locatorPosition = directoryEnd - ZIP64_LOCATOR_LENGTH
      if (locatorPosition >= 0L) {
        val locator = readFully(channel, locatorPosition, ZIP64_LOCATOR_LENGTH)
        if (locator.getInt(0) == ZIP64_LOCATOR_SIGNATURE) {
          val zip64Position = locator.getLong(8)
          if (zip64Position !in 0L..(locatorPosition - ZIP64_EOCD_LENGTH)) throw ZipException("Invalid ZIP64 directory")
          val zip64 = readFully(channel, zip64Position, ZIP64_EOCD_LENGTH)
          if (zip64.getInt(0) != ZIP64_EOCD_SIGNATURE) throw ZipException("Invalid ZIP64 directory")
          entryCount = zip64.getLong(32)
          directorySize = zip64.getLong(40)
          directoryOffset = zip64.getLong(48)
          directoryEnd = zip64Position
        }
      }
    }
    if (entryCount !in 0L..MAX_ENTRIES.toLong()) throw IOException("ZIP archive has too many entries")
    if (directorySize !in 0L..minOf(directoryEnd, MAX_CENTRAL_DIRECTORY_BYTES)) {
      throw ZipException("Invalid ZIP central directory")
    }

    // The directory immediately precedes its end record; this also tolerates prefixed archives.
    val directory = readFully(channel, directoryEnd - directorySize, directorySize.toInt())
    val bytes = directory.array()
    val entries = ArrayList<ArchiveEntry>(entryCount.toInt())
    var position = 0
    while (position + CENTRAL_HEADER_LENGTH <= directory.limit() &&
      directory.getInt(position) == CENTRAL_HEADER_SIGNATURE
    ) {
      if (entries.size >= MAX_ENTRIES) throw IOException("ZIP archive has too many entries")
      val nameLength = directory.u16(position + 28)
      val extraLength = directory.u16(position + 30)
      val commentLength = directory.u16(position + 32)
      val nameStart = position + CENTRAL_HEADER_LENGTH
      val next = nameStart + nameLength + extraLength + commentLength
      if (next > directory.limit()) throw ZipException("Truncated ZIP central directory")

      val name = String(bytes, nameStart, nameLength, Charsets.UTF_8)
      var size = directory.u32(position + 24)
      if (size == 0xFFFFFFFFL) {
        var extra = nameStart + nameLength
        val extraEnd = extra + extraLength
        while (extra + 4 <= extraEnd) {
          val id = directory.u16(extra)
          val length = directory.u16(extra + 2)
          if (id == 0x0001) {
            // ZIP64 lists only the overflowed fields, in this order: uncompressed, compressed, offset.
            val field = extra + 4
            if (field + 8 <= minOf(field + length, extraEnd)) size = directory.getLong(field)
            break
          }
          extra += 4 + length
        }
      }
      entries +=
        ArchiveEntry(
          name = name,
          isDirectory = name.endsWith('/') || name.endsWith('\\'),
          size = size,
          time = dosToJavaTime(directory.u16(position + 14), directory.u16(position + 12)),
        )
      position = next
    }
    if (entries.size < entryCount) throw ZipException("Invalid ZIP central directory")
    return entries
  }

  private fun dosToJavaTime(
    date: Int,
    time: Int,
  ): Long {
    if (date == 0) return -1L
    return GregorianCalendar(
      ((date shr 9) and 0x7F) + 1980,
      ((date shr 5) and 0x0F) - 1,
      date and 0x1F,
      (time shr 11) and 0x1F,
      (time shr 5) and 0x3F,
      (time and 0x1F) * 2,
    ).timeInMillis
  }

  private fun archiveModifiedMillis(
    context: Context,
    source: String,
    localFile: File,
  ): Long {
    if (!source.startsWith("content://")) return localFile.lastModified().coerceAtLeast(0L)
    return runCatching {
      context.contentResolver.query(
        Uri.parse(source),
        arrayOf(android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED),
        null,
        null,
        null,
      )?.use { cursor ->
        val column = cursor.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED)
        if (column >= 0 && cursor.moveToFirst() && !cursor.isNull(column)) cursor.getLong(column) else null
      }
    }.getOrNull()?.coerceAtLeast(0L) ?: 0L
  }

  private fun archiveDisplayName(
    context: Context,
    uri: Uri,
    localFile: File?,
  ): String {
    val providerName =
      runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
          val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
          if (nameColumn >= 0 && cursor.moveToFirst()) cursor.getString(nameColumn) else null
        }
      }.getOrNull()
    val safeName =
      (providerName ?: localFile?.name)
        ?.substringAfterLast('/')
        ?.substringAfterLast('\\')
        ?.trim()
        ?.replace(Regex("[\\u0000-\\u001f\\u007f]"), "_")
        ?.take(120)
        ?.takeIf { it.isNotEmpty() && it != "." && it != ".." }
        ?: "archive"
    return if (safeName.endsWith(".zip", ignoreCase = true)) safeName else "$safeName.zip"
  }

  private fun videoItem(
    context: Context,
    archiveSource: String,
    archiveName: String,
    archiveModified: Long,
    entry: ArchiveEntry,
    entryPath: String,
  ): Video {
    val displayName = entryPath.substringAfterLast('/')
    val extension = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val size = entry.size.coerceAtLeast(0L)
    val uri = Uri.parse(playbackUri(archiveSource, entryPath))
    val modifiedMillis = entry.time.takeIf { it >= 0L } ?: archiveModified
    val isAudio = extension in FileTypeUtils.AUDIO_EXTENSIONS
    return Video(
      id = "$archiveSource\u0000$entryPath".hashCode().toLong(),
      title = displayName.substringBeforeLast('.', displayName),
      displayName = displayName,
      path = uri.toString(),
      uri = uri,
      duration = 0L,
      durationFormatted = "",
      size = size,
      sizeFormatted = if (size > 0L) Formatter.formatFileSize(context, size) else "",
      dateModified = modifiedMillis / 1000L,
      dateAdded = archiveModified / 1000L,
      mimeType = FileTypeUtils.getMimeTypeFromExtension(extension),
      bucketId = archiveSource,
      bucketDisplayName = archiveName,
      width = 0,
      height = 0,
      fps = 0f,
      resolution = "--",
      isAudio = isAudio,
    )
  }

  private fun normalizedEntryName(entry: ArchiveEntry): String? {
    val normalized = normalizeEntryPath(entry.name) ?: return null
    if (normalized.isEmpty()) return null
    val segments = normalized.split('/')
    if (segments.firstOrNull().equals("__MACOSX", ignoreCase = true) || segments.lastOrNull() == ".DS_Store") {
      return null
    }
    return normalized
  }

  private fun normalizeEntryPath(value: String): String? {
    if ('\u0000' in value ||
      value.startsWith('/') ||
      value.startsWith('\\') ||
      Regex("^[A-Za-z]:").containsMatchIn(value)
    ) {
      return null
    }
    val segments =
      value
        .replace('\\', '/')
        .trim('/')
        .split('/')
        .filter { it.isNotEmpty() && it != "." }
    if (segments.any { it == ".." }) return null
    return segments.joinToString("/")
  }

  private fun isPlayable(
    path: String,
    includeAudio: Boolean,
  ): Boolean {
    val extension = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return extension in FileTypeUtils.VIDEO_EXTENSIONS || includeAudio && extension in FileTypeUtils.AUDIO_EXTENSIONS
  }

  /**
   * A readable location for an archive entry: the archive name plus the entry's
   * folder path inside it, e.g. `Manga vol 1 › chapter 03`. Returns null when
   * [source] is not an archive entry.
   */
  fun displayPath(source: String?): String? {
    if (source == null) return null
    val playback = parsePlaybackLocation(source)
    if (playback != null) {
      val archive =
        File(playback.archivePath).nameWithoutExtension.ifBlank { playback.archivePath.substringAfterLast('/') }
      return joinDisplayPath(archive, playback.entryPath)
    }
    val separator = "!/"
    val idx = source.indexOf(separator)
    if (idx < 0) return null
    val archive = File(source.take(idx)).nameWithoutExtension
    return joinDisplayPath(archive, source.substring(idx + separator.length))
  }

  private fun joinDisplayPath(
    archive: String,
    rawEntry: String,
  ): String {
    val entry = rawEntry.trim('/')
    val entryFolder = entry.substringBeforeLast('/', "")
    val fileName = entry.substringAfterLast('/')
    return buildList {
      add(archive)
      if (entryFolder.isNotBlank()) addAll(entryFolder.split('/').filter { it.isNotBlank() })
      add(File(fileName).nameWithoutExtension)
    }.joinToString(" › ")
  }
}
