/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.utils.media

import android.util.Log
import app.infinity.mpvz.domain.network.NetworkPath
import app.infinity.mpvz.preferences.MpvConfigControlledFeatures
import app.infinity.mpvz.preferences.MpvConfigOverridePolicy
import app.infinity.mpvz.repository.NetworkRepository
import app.infinity.mpvz.ui.player.PlaybackSession
import app.infinity.mpvz.utils.storage.FileTypeUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File
import java.util.Locale

/**
 * Simple utility for automatically loading subtitle files
 * Finds subtitles in the same directory that match the video filename
 */
object SubtitleOps : KoinComponent {
  private const val TAG = "SubtitleOps"
  private val networkRepository: NetworkRepository by inject()

  suspend fun autoloadSubtitles(
    videoFilePath: String,
    videoFileName: String,
    networkConnectionId: Long = -1L,
    expectedGeneration: Long? = null,
    selectFirst: Boolean = true,
  ) = withContext(Dispatchers.IO) {
    try {
      if (!isGenerationCurrent(expectedGeneration)) return@withContext

      // PlayerActivity is singleTask and its original launch Intent can outlive several queue
      // selections. For a network queue, PlaybackSession is the authoritative source for the item
      // that actually reached FILE_LOADED. Prefer that source so next/previous never reuses the
      // first WebDAV/SMB/FTP item's cached path while discovering external subtitles.
      val activeNetworkSource =
        if (networkConnectionId != -1L) {
          PlaybackSession.queue.value.currentItem?.networkSource
        } else {
          null
        }
      val effectiveVideoFilePath = activeNetworkSource?.relativePath ?: videoFilePath
      val effectiveNetworkConnectionId = activeNetworkSource?.connectionId ?: networkConnectionId
      if (activeNetworkSource != null &&
        (effectiveVideoFilePath != videoFilePath || effectiveNetworkConnectionId != networkConnectionId)
      ) {
        Log.d(TAG, "Using active queue network source for subtitle discovery: $effectiveVideoFilePath")
      }

      // Skip file descriptor URIs (these don't have a parent directory concept)
      if (effectiveVideoFilePath.startsWith("fd://")) return@withContext

      // For content:// URIs, we can't autoload (no access to parent directory)
      if (effectiveVideoFilePath.startsWith("content://")) return@withContext

      // Check if this is a network file with connection ID (SMB/FTP/WebDAV via proxy)
      if (effectiveNetworkConnectionId != -1L) {
        // For network files, scan the directory using network client
        autoloadNetworkFileSubtitles(
          effectiveVideoFilePath,
          videoFileName,
          effectiveNetworkConnectionId,
          expectedGeneration,
          selectFirst,
        )
        return@withContext
      }

      if (MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.SUBTITLE_DISCOVERY)) return@withContext

      // Check if this is a network stream (http, https, ftp, ftps, smb, webdav, etc.)
      val isNetworkStream = effectiveVideoFilePath.matches(Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://.*"))

      if (isNetworkStream) {
        Log.d(TAG, "Skipping direct network subtitle autoload for: $effectiveVideoFilePath")
        return@withContext
      } else {
        // For local files, scan the directory
        autoloadLocalSubtitles(effectiveVideoFilePath, videoFileName, expectedGeneration, selectFirst)
      }
    } catch (cancellation: CancellationException) {
      throw cancellation
    } catch (e: Exception) {
      Log.e(TAG, "Error loading subtitles", e)
    }
  }

  /**
   * Autoload subtitles for network files (SMB/FTP/WebDAV)
   * Lists files in the same directory and loads matching subtitle files via proxy
   */
  private suspend fun autoloadNetworkFileSubtitles(
    videoFilePath: String,
    videoFileName: String,
    networkConnectionId: Long,
    expectedGeneration: Long?,
    selectFirst: Boolean,
  ) {
    try {
      Log.d(TAG, "Autoloading subtitles for network file: $videoFilePath")

      // Get the network connection
      val connection = networkRepository.getConnectionById(networkConnectionId)
      if (connection == null) {
        Log.w(TAG, "Network connection not found: $networkConnectionId")
        return
      }

      // Get the directory path (parent of the video file)
      val normalizedVideoPath = NetworkPath.from(videoFilePath)
      val directoryPath = NetworkPath.from(normalizedVideoPath.segments.dropLast(1).joinToString("/")).value

      Log.d(TAG, "Scanning directory: $directoryPath")

      // Keep the complete video filename so matching can read season/episode markers.
      val currentVideoName = normalizedVideoPath.segments.lastOrNull() ?: videoFileName
      val baseName = currentVideoName.substringBeforeLast('.')

      // List files in the directory
      val filesResult = networkRepository.listFiles(connection, directoryPath)
      if (filesResult.isFailure) {
        Log.w(TAG, "Failed to list network directory: ${filesResult.exceptionOrNull()?.message}")
        return
      }

      val files = filesResult.getOrNull() ?: emptyList()
      if (!isGenerationCurrent(expectedGeneration)) return

      val folderVideoNames =
        files
          .filter { file ->
            !file.isDirectory &&
              FileTypeUtils.VIDEO_EXTENSIONS.contains(
                file.name.substringAfterLast('.', "").lowercase(Locale.ROOT),
              )
          }
          .map { it.name.substringAfterLast('/').substringAfterLast('\\') }
          .let { names ->
            if (names.none { it.equals(currentVideoName, ignoreCase = true) }) {
              names + currentVideoName
            } else {
              names
            }
          }

      // Filter for subtitle files owned by this video.
      val subtitles =
        files.filter { file ->
          val subtitleName = file.name.substringAfterLast('/').substringAfterLast('\\')
          !file.isDirectory &&
            isSubtitleFile(subtitleName) &&
            SubtitleFilenameMatcher.matchesInFolder(
              subtitleName,
              currentVideoName,
              folderVideoNames,
            )
        }

      if (subtitles.isEmpty()) {
        Log.d(TAG, "No matching subtitle files found for: $baseName")
        return
      }

      Log.d(TAG, "Found ${subtitles.size} subtitle file(s)")

      // Load subtitles via proxy
      // Dispatch JNI calls to the Main thread to prevent concurrent JNI usage/crashes.
      withContext(Dispatchers.Main) {
        subtitles.forEachIndexed { index, subtitle ->
          var registeredProxyUrl: String? = null
          try {
            if (!isGenerationCurrent(expectedGeneration)) return@forEachIndexed
            // Extract just the filename without path for display
            // Handle both forward slashes and backslashes
            val displayName =
              subtitle.name
                .substringAfterLast('/')
                .substringAfterLast('\\')
                .takeIf { it.isNotBlank() } ?: subtitle.name

            Log.d(
              TAG,
              "Processing subtitle - name: '${subtitle.name}', displayName: '$displayName', path: '${subtitle.path}'",
            )

            val proxyUrl =
              PlaybackSession.registerAuxiliaryNetworkStream(
                connectionId = connection.id,
                filePath = subtitle.path,
                fileSize = subtitle.size,
                mimeType = "text/plain",
                expectedGeneration = expectedGeneration,
              ) ?: return@forEachIndexed
            registeredProxyUrl = proxyUrl

            // Keep tracks available while respecting the user's current subtitle-off state.
            val flag = if (index == 0 && selectFirst) "select" else "auto"
            val added =
              expectedGeneration?.let { generation ->
                PlaybackSession.commandForGeneration(generation, "sub-add", proxyUrl, flag, displayName)
              } ?: run {
                PlaybackSession.command("sub-add", proxyUrl, flag, displayName)
                true
              }
            if (!added) {
              PlaybackSession.unregisterAuxiliaryNetworkStream(proxyUrl)
              registeredProxyUrl = null
              return@forEachIndexed
            }
            Log.d(TAG, "Loaded network subtitle: '$displayName' via proxy (flag=$flag)")
            registeredProxyUrl = null
          } catch (cancellation: CancellationException) {
            registeredProxyUrl?.let(PlaybackSession::unregisterAuxiliaryNetworkStream)
            throw cancellation
          } catch (e: Exception) {
            registeredProxyUrl?.let(PlaybackSession::unregisterAuxiliaryNetworkStream)
            Log.e(TAG, "Failed to load subtitle ${subtitle.name}: ${e.message}", e)
          }
        }
      }
    } catch (cancellation: CancellationException) {
      throw cancellation
    } catch (e: Exception) {
      Log.e(TAG, "Error autoloading network subtitles", e)
    }
  }

  private suspend fun autoloadLocalSubtitles(
    videoFilePath: String,
    videoFileName: String,
    expectedGeneration: Long?,
    selectFirst: Boolean,
  ) {
    val videoFile = File(videoFilePath)
    val videoDirectory = videoFile.parentFile ?: return
    val currentVideoName = videoFile.name.ifBlank { videoFileName }
    val files = videoDirectory.listFiles() ?: emptyArray()
    val folderVideoNames =
      files
        .filter { file ->
          file.isFile &&
            FileTypeUtils.VIDEO_EXTENSIONS.contains(file.extension.lowercase(Locale.ROOT))
        }
        .map { it.name }
        .let { names ->
          if (names.none { it.equals(currentVideoName, ignoreCase = true) }) {
            names + currentVideoName
          } else {
            names
          }
        }

    val subtitles =
      files.filter { file ->
        file.isFile &&
          isSubtitleFile(file.name) &&
          SubtitleFilenameMatcher.matchesInFolder(
            file.name,
            currentVideoName,
            folderVideoNames,
          )
      }

    if (subtitles.isNotEmpty()) {
      withContext(Dispatchers.Main) {
        subtitles.forEachIndexed { index, subtitle ->
          if (!isGenerationCurrent(expectedGeneration)) return@forEachIndexed
          // MPV command format: sub-add <url> [<flags> [<title>]]
          // Keep tracks available while respecting the user's current subtitle-off state.
          val flag = if (index == 0 && selectFirst) "select" else "auto"
          val added =
            expectedGeneration?.let { generation ->
              PlaybackSession.commandForGeneration(
                generation,
                "sub-add",
                subtitle.absolutePath,
                flag,
                subtitle.name,
              )
            } ?: run {
              PlaybackSession.command("sub-add", subtitle.absolutePath, flag, subtitle.name)
              true
            }
          if (!added) return@forEachIndexed
          Log.d(TAG, "Loaded local subtitle: ${subtitle.name} (flag=$flag)")
        }
      }
    }
  }

  private val AMBIGUOUS_SUBTITLE_EXTENSIONS = setOf("xml", "json", "txt")

  /**
   * True only for subtitle extensions that do not collide with common metadata and text files.
   * Use this before moving files; [isSubtitleFile] stays broad for playback discovery.
   */
  fun isConfirmedSubtitleFile(fileName: String): Boolean {
    val extension = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return isSubtitleFile(fileName) && extension !in AMBIGUOUS_SUBTITLE_EXTENSIONS
  }

  fun isSubtitleFile(fileName: String): Boolean {
    val extension = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return extension in
      setOf(
        // Common & modern
        "srt",
        "vtt",
        "ass",
        "ssa",
        // DVD / Blu-ray
        "sub",
        "idx",
        "sup",
        // Streaming / XML / Professional
        "xml",
        "ttml",
        "dfxp",
        "itt",
        "ebu",
        "imsc",
        "usf",
        // Online platforms
        "sbv",
        "srv1",
        "srv2",
        "srv3",
        "json",
        // Legacy & niche
        "sami",
        "smi",
        "mpl",
        "pjs",
        "stl",
        "rt",
        "psb",
        "cap",
        // Broadcast captions
        "scc",
        "vttx",
        // Karaoke / lyrics
        "lrc",
        "krc",
        // Fallback / raw text
        "txt",
        "pgs",
      )
  }

  private fun isGenerationCurrent(expectedGeneration: Long?): Boolean =
    expectedGeneration == null || PlaybackSession.isCurrentGeneration(expectedGeneration)
}
