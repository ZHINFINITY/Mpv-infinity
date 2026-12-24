/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.utils.media

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.util.Locale

/**
 * Best-effort HDR/Dolby Vision detection for local files whose name carries no HDR marker.
 * PQ (ST2084) covers HDR10, HDR10+ and the Dolby Vision base layer; HLG is its own transfer.
 */
object LocalHdrProbe {
  private val HDR_TRANSFERS = setOf(MediaFormat.COLOR_TRANSFER_ST2084, MediaFormat.COLOR_TRANSFER_HLG)
  private const val MIME_DOLBY_VISION = MediaFormat.MIMETYPE_VIDEO_DOLBY_VISION

  fun isHdr(context: Context, uri: Uri): Boolean {
    val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
    if (scheme != "content" && scheme != "file") return false
    return runCatching {
      val extractor = MediaExtractor()
      try {
        extractor.setDataSource(context, uri, null)
        for (index in 0 until extractor.trackCount) {
          val format = extractor.getTrackFormat(index)
          val mime = format.getString(MediaFormat.KEY_MIME)?.lowercase(Locale.ROOT) ?: continue
          if (!mime.startsWith("video/")) continue
          if (mime == MIME_DOLBY_VISION) return true
          // Wide gamut alone (BT.2020) can carry SDR content; require an HDR transfer curve or
          // explicit HDR static metadata (which some MKVs populate without KEY_COLOR_TRANSFER).
          if (format.intOrNull(MediaFormat.KEY_COLOR_TRANSFER) in HDR_TRANSFERS) return true
          if (format.hasNonEmptyByteBuffer(MediaFormat.KEY_HDR_STATIC_INFO)) return true
        }
        false
      } finally {
        extractor.release()
      }
    }.getOrDefault(false)
  }

  private fun MediaFormat.intOrNull(key: String): Int? =
    runCatching { if (containsKey(key)) getInteger(key) else null }.getOrNull()

  private fun MediaFormat.hasNonEmptyByteBuffer(key: String): Boolean =
    runCatching {
      if (!containsKey(key)) return false
      val buffer = getByteBuffer(key) ?: return false
      buffer.remaining() > 0
    }.getOrDefault(false)
}
