package app.infinity.mpvz.ui.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mkv.EbmlProcessor
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.text.SubtitleParser
import io.github.peerless2012.ass.media.AssHandler
import io.github.peerless2012.ass.media.type.AssRenderType
import java.lang.reflect.Field
import java.util.Locale
import java.util.regex.Pattern

/**
 * Peerless ass-media Matroska extractor with safe attachment handling.
 *
 * The upstream 0.6.0-rc01 extractor reads every attachment into a byte array before checking
 * whether it is a font. This version reads only font attachments and skips all other data,
 * while keeping the newer MIME and extension font detection used for ASS style fonts.
 */
@UnstableApi
internal class PeerlessAssMatroskaExtractor(
  subtitleParserFactory: SubtitleParser.Factory,
  private val assHandler: AssHandler,
) : MatroskaExtractor(subtitleParserFactory) {
  private var attachmentName: String? = null
  private var attachmentMime: String? = null
  private val subtitleSample = subtitleSampleField.get(this) as ParsableByteArray

  override fun getElementType(id: Int): Int = when (id) {
    ID_ATTACHMENTS, ID_ATTACHED_FILE -> EbmlProcessor.ELEMENT_TYPE_MASTER
    ID_FILE_NAME, ID_FILE_MIME_TYPE -> EbmlProcessor.ELEMENT_TYPE_STRING
    ID_FILE_DATA -> EbmlProcessor.ELEMENT_TYPE_BINARY
    else -> super.getElementType(id)
  }

  override fun isLevel1Element(id: Int): Boolean =
    super.isLevel1Element(id) || id == ID_ATTACHMENTS

  override fun startMasterElement(id: Int, contentPosition: Long, contentSize: Long) {
    when (id) {
      ID_EBML -> {
        if (assHandler.renderType != AssRenderType.CUES) {
          val current = extractorOutputField.get(this) as? ExtractorOutput
          if (current != null && current !is PeerlessAssOutput) {
            extractorOutputField.set(this, PeerlessAssOutput(current, assHandler, this))
          }
        }
        super.startMasterElement(id, contentPosition, contentSize)
      }
      ID_ATTACHED_FILE -> clearAttachment()
      else -> super.startMasterElement(id, contentPosition, contentSize)
    }
  }

  override fun endMasterElement(id: Int) {
    when (id) {
      ID_VIDEO -> {
        val track = getCurrentTrack(id)
        assHandler.setVideoSize(track.width, track.height)
        super.endMasterElement(id)
      }
      ID_ATTACHED_FILE -> {
        clearAttachment()
        super.endMasterElement(id)
      }
      else -> super.endMasterElement(id)
    }
  }

  override fun stringElement(id: Int, value: String) {
    when (id) {
      ID_FILE_NAME -> attachmentName = value
      ID_FILE_MIME_TYPE -> attachmentMime = value
      else -> super.stringElement(id, value)
    }
  }

  override fun binaryElement(id: Int, contentSize: Int, input: ExtractorInput) {
    if (id != ID_FILE_DATA) {
      super.binaryElement(id, contentSize, input)
      return
    }
    val name = attachmentName.orEmpty()
    val mime = attachmentMime.orEmpty().lowercase(Locale.ROOT)
    val isFont = mime in FONT_MIME_TYPES ||
      ((mime == "application/octet-stream" || mime.isEmpty()) &&
        FONT_EXTENSIONS.any { name.lowercase(Locale.ROOT).endsWith(it) })
    if (isFont) {
      val bytes = ByteArray(contentSize)
      input.readFully(bytes, 0, contentSize)
      assHandler.addFont(name.ifEmpty { "attached-font" }, bytes)
    } else {
      input.skipFully(contentSize)
    }
  }

  private fun clearAttachment() {
    attachmentName = null
    attachmentMime = null
  }

  internal fun subtitleSampleData(): ParsableByteArray = subtitleSample

  companion object {
    private const val ID_EBML = 0x1A45DFA3
    private const val ID_VIDEO = 0xE0
    private const val ID_ATTACHMENTS = 0x1941A469
    private const val ID_ATTACHED_FILE = 0x61A7
    private const val ID_FILE_NAME = 0x466E
    private const val ID_FILE_MIME_TYPE = 0x4660
    private const val ID_FILE_DATA = 0x465C
    private val FONT_MIME_TYPES = setOf(
      "font/collection",
      "font/ttf",
      "font/otf",
      "font/sfnt",
      "font/woff",
      "font/woff2",
      "application/font-sfnt",
      "application/font-woff",
      "application/x-truetype-font",
      "application/vnd.ms-opentype",
      "application/x-font",
      "application/x-font-ttf",
      "application/x-font-otf",
    )
    private val FONT_EXTENSIONS = listOf(".ttf", ".otf", ".ttc", ".otc")
    private val extractorOutputField: Field = MatroskaExtractor::class.java
      .getDeclaredField("extractorOutput").apply { isAccessible = true }
    private val subtitleSampleField: Field = MatroskaExtractor::class.java
      .getDeclaredField("subtitleSample").apply { isAccessible = true }
  }
}

@UnstableApi
private class PeerlessAssOutput(
  private val delegate: ExtractorOutput,
  private val assHandler: AssHandler,
  private val extractor: PeerlessAssMatroskaExtractor,
) : ExtractorOutput {
  override fun track(id: Int, type: Int): TrackOutput {
    val output = delegate.track(id, type)
    return if (type == C.TRACK_TYPE_TEXT && assHandler.renderType != AssRenderType.CUES) {
      PeerlessAssTrackOutput(output, assHandler, extractor)
    } else {
      output
    }
  }

  override fun endTracks() = delegate.endTracks()

  override fun seekMap(seekMap: androidx.media3.extractor.SeekMap) = delegate.seekMap(seekMap)
}

@UnstableApi
private class PeerlessAssTrackOutput(
  private val delegate: TrackOutput,
  private val assHandler: AssHandler,
  private val extractor: PeerlessAssMatroskaExtractor,
) : TrackOutput by delegate {
  private var isAss = false
  private var trackId: String? = null

  override fun format(format: Format) {
    val mime = format.sampleMimeType.orEmpty().lowercase(Locale.ROOT)
    val codecs = format.codecs.orEmpty().lowercase(Locale.ROOT)
    isAss = mime.contains("ass") || mime.contains("ssa") ||
      codecs.contains("ass") || codecs.contains("ssa")
    trackId = format.id ?: "embedded-ass-track"
    delegate.format(format)
  }

  override fun sampleMetadata(
    timeUs: Long,
    flags: Int,
    size: Int,
    offset: Int,
    cryptoData: TrackOutput.CryptoData?,
  ) {
    if (isAss && timeUs != C.TIME_UNSET) {
      val sample = extractor.subtitleSampleData()
      val limit = sample.limit().coerceAtMost(sample.data.size)
      val durationStart = findTokenIndex(sample.data, limit, 1)
      val dialogueStart = findTokenIndex(sample.data, limit, 2)
      if (durationStart > 0 && dialogueStart > durationStart && dialogueStart <= limit) {
        val rawDuration = sample.data.decodeToString(durationStart, dialogueStart - 1)
        val durationUs = parseTimecodeUs(rawDuration)
        if (durationUs != C.TIME_UNSET) {
          assHandler.readTrackDialogue(
            trackId = trackId,
            start = timeUs / 1000,
            duration = durationUs / 1000,
            data = sample.data,
            offset = dialogueStart,
            length = limit - dialogueStart,
          )
        }
      }
    }
    delegate.sampleMetadata(timeUs, flags, size, offset, cryptoData)
  }

  private fun findTokenIndex(array: ByteArray, limit: Int, tokenNumber: Int): Int {
    var tokensFound = 0
    for (index in 0 until limit) {
      if (array[index] == COMMA && ++tokensFound == tokenNumber) return index + 1
    }
    return 0
  }

  private fun parseTimecodeUs(timeString: String): Long {
    val matcher = SSA_TIMECODE_PATTERN.matcher(timeString.trim()) 
    if (!matcher.matches()) return C.TIME_UNSET
    val hours = matcher.group(1)?.toLongOrNull() ?: 0L
    val minutes = matcher.group(2)?.toLongOrNull() ?: return C.TIME_UNSET
    val seconds = matcher.group(3)?.toLongOrNull() ?: return C.TIME_UNSET
    val centiseconds = matcher.group(4)?.toLongOrNull() ?: return C.TIME_UNSET
    return hours * 60 * 60 * C.MICROS_PER_SECOND +
      minutes * 60 * C.MICROS_PER_SECOND +
      seconds * C.MICROS_PER_SECOND +
      centiseconds * 10000
  }

  private companion object {
    val SSA_TIMECODE_PATTERN: Pattern =
      Pattern.compile("""(?:(\d+):)?(\d+):(\d+)[:.](\d+)""")
    const val COMMA = ','.code.toByte()
  }
}
