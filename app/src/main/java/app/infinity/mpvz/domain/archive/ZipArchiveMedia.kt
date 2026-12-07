package app.infinity.mpvz.domain.archive

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.text.format.Formatter
import app.infinity.mpvz.domain.browser.FileSystemItem
import app.infinity.mpvz.domain.browser.PathComponent
import app.infinity.mpvz.domain.media.model.Video
import app.infinity.mpvz.utils.storage.FileTypeUtils
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.security.MessageDigest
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
 * The archive is read in place, not copied: the central directory comes from the picked source (a
 * plain path or a SAF descriptor), and each playable entry becomes a queue item whose URI is
 * `archive://<source>|<entry>`. mpv opens that with its libarchive demuxer, so every entry in the
 * archive is playable instead of only the first one. A SAF archive is handed to mpv as
 * `/proc/self/fd/N` with the descriptor held open for the life of the entry; only a provider that
 * returns an unseekable pipe is staged into the app cache.
 */
object ZipArchiveMedia {
  private const val PLAYBACK_SCHEME = "archive"
  private const val BROWSER_SCHEME = "zip"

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
  private const val STAGING_DIRECTORY = "zip-archive-staging"
  private const val STAGED_ARCHIVE_LIMIT = 3
  private const val STAGED_ARCHIVE_MAX_AGE_MS = 3L * 24L * 60L * 60L * 1000L
  private const val COPY_BUFFER_BYTES = 64 * 1024

  internal class ArchiveEntry(
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val time: Long,
    val compressedSize: Long = 0L,
    val compressionMethod: Int = 0,
    val localHeaderOffset: Long = -1L,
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
   * Lists every playable entry in [uri] as a playable [Video], in archive order. The archive is read
   * in place; only a provider that cannot seek is staged once in the app cache. Descriptor and
   * directory reads run off the calling thread.
   */
  suspend fun playlistContent(
    context: Context,
    uri: Uri,
  ): List<Video> =
    withContext(Dispatchers.IO) {
      val picked = resolveArchiveSource(uri) ?: throw IOException("Unsupported ZIP source")
      // The archive is never copied: the OpenDocument grant is persisted and every later read, list
      // or playback goes back to the picked source (mpvRx does the same).
      retainReadPermission(context, uri)
      val source = picked
      val videos = allMedia(context, source, includeAudio = true).getOrThrow()
      currentCoroutineContext().ensureActive()
      require(videos.isNotEmpty()) { "ZIP archive contains no playable media" }
      videos
    }


  /**
   * Keeps the picked archive readable after the process restarts: a SAF grant is per-process
   * unless it is taken as persistable, which is why an old playlist used to stop playing until the
   * ZIP was added again.
   */
  private fun retainReadPermission(
    context: Context,
    uri: Uri,
  ): Boolean {
    if (!uri.scheme.equals("content", ignoreCase = true)) return true
    return runCatching {
      context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }.isSuccess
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
    val entry = playbackEntryPath(entryPath) ?: error("Unsafe ZIP entry path")
    require(entry.isNotEmpty()) { "ZIP entry path is empty" }
    return "$PLAYBACK_SCHEME://${escapePlaybackPart(archivePath)}|${escapePlaybackPart(entry)}"
  }

  /**
   * mpv percent-decodes an `archive://` URL and splits it at the first `|`, so both halves have to
   * be escaped or an entry named `100% (1).mkv` decodes to a different name and never opens.
   */
  private fun escapePlaybackPart(value: String): String = value.replace("%", "%25").replace("|", "%7C")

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
      percentDecode(encodedLocation.substring(separator + 1))
        ?.let(::playbackEntryPath) ?: return null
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
    val archivePath = location.archivePath
    if (!archivePath.startsWith("content://")) {
      val file = File(archivePath)
      if (!file.isFile || !file.canRead()) throw IOException("ZIP source is unavailable")
      return OpenedPlayback(playbackUri(file.absolutePath, location.entryPath))
    }

    val uri = Uri.parse(archivePath)
    retainReadPermission(context, uri)
    // mpv's libarchive stream re-opens the archive by path, so hand it an alias of the live
    // descriptor (`/proc/self/fd/N`) and keep that descriptor until the entry is released. Copying
    // the whole archive into the cache first started playback seconds late on large ZIPs and broke
    // once the copy was pruned. Providers that hand out unseekable pipes still get a staged copy.
    val descriptor = runCatching { openDescriptor(context, uri) }.getOrNull()
      ?: return OpenedPlayback(playbackUri(stageArchive(context, uri).absolutePath, location.entryPath))
    return try {
      OpenedPlayback(playbackUri("/proc/self/fd/${descriptor.fd}", location.entryPath), descriptor)
    } catch (error: Exception) {
      descriptor.close()
      throw error
    }
  }

  fun allMedia(
    context: Context,
    source: String,
    includeAudio: Boolean,
    withMetadata: Boolean = false,
  ): Result<List<Video>> =
    runCatching {
      val requestedSource = normalizeArchiveSource(source) ?: throw IOException("Unsupported ZIP source")
      val requestedFile = File(requestedSource)
      val archiveName = archiveDisplayName(context, Uri.parse(requestedSource), requestedFile.takeIf(File::isAbsolute))
      val archiveModified = archiveModifiedMillis(context, requestedSource, requestedFile)
      // Providers that hand out pipes cannot be seeked, so they are staged into the app cache; the
      // reported archive identity stays the picked URI so rescans and "deleted" detection still work.
      val archiveSource = readableSource(context, requestedSource)
      val videos =
        readEntries(context, archiveSource).mapIndexedNotNull { index, entry ->
          val fullPath = normalizedEntryName(entry) ?: return@mapIndexedNotNull null
          if (entry.isDirectory || !isPlayable(fullPath, includeAudio)) return@mapIndexedNotNull null
          val selector = playbackEntryPath(entry.name) ?: return@mapIndexedNotNull null
          videoItem(context, requestedSource, archiveName, archiveModified, entry, fullPath, selector, index)
        }
      if (!withMetadata) return@runCatching videos
      val metadata = ZipEntryMediaMetadata.probeArchive(context, archiveSource, videos)
      videos.map { video ->
        val entryMetadata = entryPathOf(video.path)?.let { metadata[it] }
        if (entryMetadata != null) video.withZipMetadata(entryMetadata) else video
      }
    }

  private fun Video.withZipMetadata(metadata: ZipEntryMetadata): Video {
    if (metadata.durationMs <= 0L && metadata.width <= 0 && metadata.height <= 0) return this
    val duration = metadata.durationMs.takeIf { it > 0L } ?: duration
    val width = metadata.width.takeIf { it > 0 } ?: width
    val height = metadata.height.takeIf { it > 0 } ?: height
    return copy(
      duration = duration,
      durationFormatted = if (duration > 0L) formatArchiveDuration(duration) else durationFormatted,
      width = width,
      height = height,
      resolution = if (height > 0) "${height}p" else resolution,
    )
  }

  private fun formatArchiveDuration(durationMs: Long): String {
    val totalSeconds = durationMs / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
      String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
      String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
    }
  }

  fun sourceAvailable(
    context: Context,
    source: String,
  ): Boolean =
    runCatching {
      if (source.startsWith("content://")) {
        // Availability only, so this must not require seeking: a pipe-backed provider fails
        // openDescriptor's lseek and used to be reported as a deleted archive.
        val uri = Uri.parse(source)
        context.contentResolver.openFileDescriptor(uri, "r")?.use { true }
          ?: context.contentResolver.openInputStream(uri)?.use { true }
          ?: false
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

  /**
   * A source that supports positional reads: the URI itself when the provider allows seeking,
   * otherwise a staged copy in the app cache. Some providers hand out pipes, which cannot be
   * seeked and would make the ZIP central directory unreadable.
   */
  private fun readableSource(
    context: Context,
    source: String,
  ): String {
    if (!source.startsWith("content://")) return source
    val uri = Uri.parse(source)
    if (runCatching { openDescriptor(context, uri).close() }.isSuccess) return source
    return stageArchive(context, uri).absolutePath
  }

  /** Caches a pipe-backed archive so it can be read randomly; repeated picks reuse one copy. */
  private fun stageArchive(
    context: Context,
    uri: Uri,
  ): File {
    val directory = File(context.cacheDir, STAGING_DIRECTORY).apply { mkdirs() }
    pruneStagedArchives(directory)
    val metadata = sourceMetadata(context, uri)
    val size = metadata?.size ?: 0L
    val key = stagingKey(uri, metadata)
    val target = File(directory, "$key.zip")
    // Without a reported size two revisions cannot be told apart, so the copy is refreshed instead
    // of replaying stale entries from a replaced archive.
    if (size > 0L && target.isFile && target.length() == size) {
      target.setLastModified(System.currentTimeMillis())
      return target
    }
    val temporary = File(directory, "$key.part")
    val input = context.contentResolver.openInputStream(uri) ?: throw IOException("ZIP source is unavailable")
    input.use { stream -> temporary.outputStream().use { output -> stream.copyTo(output, COPY_BUFFER_BYTES) } }
    if (!temporary.renameTo(target)) {
      // renameTo does not replace an existing file on every API level; drop the stale copy first.
      target.delete()
      if (!temporary.renameTo(target)) {
        temporary.delete()
        throw IOException("Could not stage ZIP archive")
      }
    }
    return target
  }

  private data class SourceMetadata(
    val size: Long,
    val lastModified: Long,
  )

  /**
   * Identifies the bytes one staged copy holds. SHA-256 rather than [String.hashCode]: a 32-bit
   * hash collides across archives and would hand one archive's copy to another. The reported size
   * and modification time make a replaced archive re-stage instead of replaying the old entries.
   */
  private fun stagingKey(
    uri: Uri,
    metadata: SourceMetadata?,
  ): String {
    val digest = MessageDigest.getInstance("SHA-256")
    digest.update(uri.toString().toByteArray(Charsets.UTF_8))
    if (metadata != null && metadata.size > 0L) {
      digest.update("\u0000${metadata.size}\u0000${metadata.lastModified}".toByteArray(Charsets.UTF_8))
    }
    return digest.digest().joinToString("") { byte -> String.format(Locale.ROOT, "%02x", byte) }.take(32)
  }

  private fun sourceMetadata(
    context: Context,
    uri: Uri,
  ): SourceMetadata? =
    runCatching { queryColumn(context, uri, OpenableColumns.SIZE) ?: 0L }.map { size ->
      val lastModified =
        runCatching { queryColumn(context, uri, DocumentsContract.Document.COLUMN_LAST_MODIFIED) ?: 0L }
          .getOrDefault(0L)
      SourceMetadata(size, lastModified)
    }.getOrNull()

  private fun queryColumn(
    context: Context,
    uri: Uri,
    column: String,
  ): Long? =
    context.contentResolver
      .query(uri, arrayOf(column), null, null, null)
      ?.use { cursor -> if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null }

  private fun pruneStagedArchives(directory: File) {
    val cutoff = System.currentTimeMillis() - STAGED_ARCHIVE_MAX_AGE_MS
    directory.listFiles()?.sortedByDescending { it.lastModified() }?.forEachIndexed { index, file ->
      if (file.lastModified() < cutoff || index >= STAGED_ARCHIVE_LIMIT) file.delete()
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

  /** An open, seekable handle on the archive bytes, for reading entries in place. */
  internal class ArchiveChannel(
    val channel: FileChannel,
    private val handle: java.io.Closeable,
  ) : java.io.Closeable {
    override fun close() {
      runCatching { handle.close() }
      runCatching { channel.close() }
    }
  }

  internal fun openArchiveChannel(
    context: Context,
    source: String,
  ): ArchiveChannel? =
    runCatching {
      val readable = readableSource(context, source)
      if (readable.startsWith("content://")) {
        val stream = ParcelFileDescriptor.AutoCloseInputStream(openDescriptor(context, Uri.parse(readable)))
        ArchiveChannel(stream.channel, stream)
      } else {
        val file = RandomAccessFile(readable, "r")
        ArchiveChannel(file.channel, file)
      }
    }.getOrNull()

  /** A virtual folder inside an archive, addressed as `zip://<archive>/<directory>`. */
  data class BrowserLocation(
    val archivePath: String,
    val directory: String,
  )

  fun browserPath(
    source: String,
    directory: String = "",
  ): String {
    val trimmed = directory.trim('/')
    val encodedSource = Uri.encode(source)
    return if (trimmed.isEmpty()) {
      "$BROWSER_SCHEME://$encodedSource/"
    } else {
      "$BROWSER_SCHEME://$encodedSource/$trimmed"
    }
  }

  fun parseBrowserPath(value: String): BrowserLocation? {
    if (!value.startsWith("$BROWSER_SCHEME://", ignoreCase = true)) return null
    val rest = value.substring("$BROWSER_SCHEME://".length)
    val separator = rest.indexOf('/')
    val encodedSource = if (separator >= 0) rest.substring(0, separator) else rest
    val directory = if (separator >= 0) Uri.decode(rest.substring(separator + 1)).trim('/') else ""
    val decodedSource = Uri.decode(encodedSource)
    // An archive in internal storage is addressed by its absolute path; only a SAF pick has a
    // content:// URI, and re-opening a plain path needs no grant.
    val source =
      resolveArchiveSource(Uri.parse(decodedSource))
        ?: decodedSource.takeIf { File(it).isAbsolute }
        ?: return null
    return BrowserLocation(source, directory)
  }

  fun isBrowserPath(value: String): Boolean = value.startsWith("$BROWSER_SCHEME://", ignoreCase = true)

  /** True for the folder that stands for the archive itself, not a directory inside it. */
  fun isArchiveRoot(value: String): Boolean = parseBrowserPath(value)?.directory?.isEmpty() == true

  /**
   * The archive folder a ZIP playlist opens in.
   *
   * The playlist stores its root as a `zip://` browser path. Rows created before that was stored
   * carry only their queued `archive://` paths, so the archive is taken from the first of them and
   * the playlist still opens as a folder instead of the flat item list.
   */
  fun browserRootFor(
    m3uSourceUrl: String?,
    entryPaths: List<String>,
  ): String? {
    m3uSourceUrl?.takeIf(::isBrowserPath)?.let { return it }
    val source = entryPaths.firstNotNullOfOrNull { sourceOf(it) } ?: return null
    return browserPath(source)
  }

  /**
   * Breadcrumbs for an archive folder: the archive name, then one entry per directory inside it.
   * Without this the bar showed the raw `zip://<archive>/<dir>` path.
   */
  fun breadcrumbs(
    context: Context,
    value: String,
  ): List<PathComponent> {
    val location = parseBrowserPath(value) ?: return emptyList()
    val archiveFile = File(location.archivePath)
    val archiveName =
      archiveDisplayName(context, Uri.parse(location.archivePath), archiveFile.takeIf(File::isAbsolute))
    return buildList {
      add(PathComponent(archiveName, browserPath(location.archivePath)))
      var directory = ""
      location.directory.split('/').filter(String::isNotEmpty).forEach { segment ->
        directory = if (directory.isEmpty()) segment else "$directory/$segment"
        add(PathComponent(segment, browserPath(location.archivePath, directory)))
      }
    }
  }

  /**
   * Lists one level of an archive as browser entries, so a ZIP opens like a folder instead of
   * landing in the playlist tab. Sub-folders become [FileSystemItem.Folder]s whose path is the
   * archive's virtual path; playable entries become [FileSystemItem.VideoFile]s.
   */
  fun scan(
    context: Context,
    virtualPath: String,
    includeAudio: Boolean,
    withMetadata: Boolean = false,
  ): Result<List<FileSystemItem>> =
    runCatching {
      val location = parseBrowserPath(virtualPath) ?: throw IOException("Invalid ZIP folder")
      val archiveFile = File(location.archivePath)
      val archiveName =
        archiveDisplayName(context, Uri.parse(location.archivePath), archiveFile.takeIf(File::isAbsolute))
      val archiveModified = archiveModifiedMillis(context, location.archivePath, archiveFile)
      val prefix = location.directory.takeIf(String::isNotEmpty)?.plus('/') ?: ""
      val folders = linkedMapOf<String, Triple<Int, Long, Long>>()
      val videos = ArrayList<FileSystemItem.VideoFile>()
      readEntries(context, location.archivePath).forEachIndexed { index, entry ->
        val fullPath = normalizedEntryName(entry) ?: return@forEachIndexed
        if (!fullPath.startsWith(prefix) || fullPath == location.directory) return@forEachIndexed
        val relative = fullPath.removePrefix(prefix)
        if (relative.isEmpty()) return@forEachIndexed
        val separator = relative.indexOf('/')
        if (separator >= 0) {
          val child = relative.substring(0, separator)
          if (child.isEmpty()) return@forEachIndexed
          val playable = !entry.isDirectory && isPlayable(fullPath, includeAudio)
          val current = folders[child] ?: Triple(0, 0L, 0L)
          folders[child] =
            Triple(
              current.first + if (playable) 1 else 0,
              current.second + if (playable) entry.size else 0L,
              maxOf(current.third, entry.time.takeIf { it > 0L } ?: archiveModified),
            )
          return@forEachIndexed
        }
        if (entry.isDirectory || !isPlayable(fullPath, includeAudio)) return@forEachIndexed
        val selector = playbackEntryPath(entry.name) ?: return@forEachIndexed
        val base =
          videoItem(context, location.archivePath, archiveName, archiveModified, entry, fullPath, selector, index)
        // A cached probe costs one small file read, so the folder view shows duration and
        // resolution for entries that were probed before instead of a blank duration.
        val video = ZipEntryMediaMetadata.metadata(context, base)?.let { base.withZipMetadata(it) } ?: base
        videos +=
          FileSystemItem.VideoFile(
            name = fullPath.substringAfterLast('/'),
            path = video.path,
            lastModified = entry.time.takeIf { it > 0L } ?: archiveModified,
            video = video,
          )
      }
      val items =
        buildList {
          folders.forEach { (name, stats) ->
            if (stats.first == 0) return@forEach
            val childDirectory = if (location.directory.isEmpty()) name else "${location.directory}/$name"
            add(
              FileSystemItem.Folder(
                name = name,
                path = browserPath(location.archivePath, childDirectory),
                lastModified = stats.third.takeIf { it > 0L } ?: archiveModified,
                videoCount = stats.first,
                totalSize = stats.second,
              ),
            )
          }
          addAll(videos)
        }
      if (!withMetadata) return@runCatching items
      val probed = ZipEntryMediaMetadata.probeArchive(context, location.archivePath, videos.map { it.video })
      items.map { item ->
        if (item !is FileSystemItem.VideoFile) return@map item
        val entryMetadata = entryPathOf(item.video.path)?.let { probed[it] } ?: return@map item
        item.copy(video = item.video.withZipMetadata(entryMetadata))
      }
    }

  private fun readEntries(
    context: Context,
    source: String,
  ): List<ArchiveEntry> {
    val readable = readableSource(context, source)
    if (readable.startsWith("content://")) {
      return ParcelFileDescriptor.AutoCloseInputStream(openDescriptor(context, Uri.parse(readable))).use { stream ->
        readCentralDirectory(stream.channel)
      }
    }
    return RandomAccessFile(readable, "r").use { file -> readCentralDirectory(file.channel) }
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

      val name = decodeEntryName(bytes, nameStart, nameLength, directory.u16(position + 8))
      val compressionMethod = directory.u16(position + 10)
      var size = directory.u32(position + 24)
      var compressedSize = directory.u32(position + 20)
      var localHeaderOffset = directory.u32(position + 42)
      if (size == 0xFFFFFFFFL || compressedSize == 0xFFFFFFFFL || localHeaderOffset == 0xFFFFFFFFL) {
        var extra = nameStart + nameLength
        val extraEnd = extra + extraLength
        while (extra + 4 <= extraEnd) {
          val id = directory.u16(extra)
          val length = directory.u16(extra + 2)
          if (id == 0x0001) {
            // ZIP64 lists only the overflowed fields, in this order: uncompressed, compressed, offset.
            var field = extra + 4
            val fieldEnd = minOf(field + length, extraEnd)
            if (size == 0xFFFFFFFFL && field + 8 <= fieldEnd) {
              size = directory.getLong(field)
              field += 8
            }
            if (compressedSize == 0xFFFFFFFFL && field + 8 <= fieldEnd) {
              compressedSize = directory.getLong(field)
              field += 8
            }
            if (localHeaderOffset == 0xFFFFFFFFL && field + 8 <= fieldEnd) {
              localHeaderOffset = directory.getLong(field)
            }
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
          compressedSize = compressedSize,
          compressionMethod = compressionMethod,
          localHeaderOffset = localHeaderOffset,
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

  /** ZIP names use UTF-8 only when the general-purpose flag bit 11 is set; else the legacy CP437. */
  private fun decodeEntryName(
    bytes: ByteArray,
    start: Int,
    length: Int,
    generalPurposeFlags: Int,
  ): String {
    if (generalPurposeFlags and 0x0800 != 0) return String(bytes, start, length, Charsets.UTF_8)
    val legacy = runCatching { String(bytes, start, length, java.nio.charset.Charset.forName("IBM437")) }.getOrNull()
    return legacy?.takeIf { '\uFFFD' !in it } ?: String(bytes, start, length, Charsets.UTF_8)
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
    archiveIdentity: String,
    archiveName: String,
    archiveModified: Long,
    entry: ArchiveEntry,
    entryPath: String,
    entrySelector: String,
    ordinal: Int,
  ): Video {
    val displayName = entryPath.substringAfterLast('/')
    val extension = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val size = entry.size.coerceAtLeast(0L)
    // The picked source, never the staged cache copy: the copy is pruned and would leave every
    // queued entry unplayable (and reported deleted). The source is re-staged when it is opened.
    val uri = Uri.parse(playbackUri(archiveIdentity, entrySelector))
    val modifiedMillis = entry.time.takeIf { it >= 0L } ?: archiveModified
    val isAudio = extension in FileTypeUtils.AUDIO_EXTENSIONS
    return Video(
      id = "$archiveIdentity\u0000$entrySelector\u0000$ordinal".hashCode().toLong(),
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
      bucketId = archiveIdentity,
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

  /**
   * The entry name mpv must receive: the exact name stored in the archive. libarchive matches it
   * byte for byte, and members such as `./episode.mkv` and `episode.mkv` are distinct files, so
   * normalizing here would both break the lookup and collapse two queue entries into one.
   * Only unsafe names (absolute, drive-lettered or traversing) are rejected.
   */
  private fun playbackEntryPath(value: String): String? {
    if ('\u0000' in value) return null
    if (value.startsWith('/') ||
      value.startsWith('\\') ||
      Regex("^[A-Za-z]:").containsMatchIn(value)
    ) {
      return null
    }
    val segments = value.replace('\\', '/').split('/').filter { it.isNotEmpty() }
    if (segments.isEmpty() || segments.any { it == ".." }) return null
    return value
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
    val entry = normalizeEntryPath(rawEntry) ?: rawEntry.trim('/')
    val entryFolder = entry.substringBeforeLast('/', "")
    val fileName = entry.substringAfterLast('/')
    return buildList {
      add(archive)
      if (entryFolder.isNotBlank()) addAll(entryFolder.split('/').filter { it.isNotBlank() })
      add(File(fileName).nameWithoutExtension)
    }.joinToString(" › ")
  }
}
