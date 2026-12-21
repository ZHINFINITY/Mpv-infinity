/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */
package app.infinity.mpvz.repository.ai

/** Preserves a TTML document while replacing only its timed paragraph elements. */
internal object TtmlDocumentPolicy {
  private val PARAGRAPH_REGEX =
    Regex(
      "<((?:[A-Za-z_][\\w.-]*:)?p)\\b((?:[^>\"']++|\"[^\"]*+\"|'[^']*+')*+)(?<!/)>(.*?)</\\1\\s*>",
      RegexOption.DOT_MATCHES_ALL,
    )
  private val STRAY_PARAGRAPH_REGEX = Regex("<\\/?\\s*(?:[A-Za-z_][\\w.-]*:)?p\\b")
  private val MARKUP_START_REGEX = Regex("<\\/?\\s*[A-Za-z_!?]")
  private val XML_NAME_REGEX = Regex("[A-Za-z_][\\w.-]*(?::[A-Za-z_][\\w.-]*)?")
  private val XML_ENTITY_REGEX = Regex("&(?:[A-Za-z_][\\w.-]*|#\\d+|#x[0-9A-Fa-f]+);")
  private val XML_SPACE_PRESERVE_REGEX = Regex("\\bxml:space\\s*=\\s*([\"'])preserve\\1")

  fun findParagraphs(document: String): List<MatchResult> = PARAGRAPH_REGEX.findAll(document).toList()

  fun chooseDelimiter(chunks: List<String>): String {
    val candidates = listOf("\u2016", "\u241F", "\u2063", "\u2021", "\u00A7\u00A7")
    candidates.firstOrNull { candidate -> chunks.none { it.contains(candidate) } }?.let { return it }
    var code = 0xE000
    while (chunks.any { it.contains(code.toChar()) }) code++
    return code.toChar().toString()
  }

  fun paragraphReplacements(
    paragraphs: List<MatchResult>,
    translatedChunks: List<String?>,
    chunkSize: Int,
    delimiter: String,
  ): List<String> {
    val translated = paragraphs.map { it.value }.toMutableList()
    translatedChunks.forEachIndexed { chunkIdx, chunk ->
      if (chunk == null) return@forEachIndexed
      val start = chunkIdx * chunkSize
      val expected = minOf(start + chunkSize, paragraphs.size) - start
      if (expected <= 0) return@forEachIndexed
      val parts = chunk.split(delimiter)
      if (parts.size != expected) return@forEachIndexed
      parts.forEachIndexed { partIdx, part ->
        translated[start + partIdx] = replacementFor(paragraphs[start + partIdx], part)
      }
    }
    return translated
  }

  fun replacementFor(original: MatchResult, reply: String): String {
    val tag = original.groupValues[1]
    val attributes = original.groupValues[2]
    val raw = reply.trim()
    if (raw.isEmpty()) return original.value
    val open = "<$tag$attributes>"
    val close = "</$tag>"
    val preserveSpace = XML_SPACE_PRESERVE_REGEX.containsMatchIn(attributes)
    if (!MARKUP_START_REGEX.containsMatchIn(raw)) {
      return open + escapeText(if (preserveSpace) reply else raw) + close
    }
    val wrapped = PARAGRAPH_REGEX.matchEntire(raw)
    val fragment =
      when {
        wrapped != null -> wrapped.groupValues[3]
        preserveSpace -> reply
        else -> raw
      }
    if (fragment.isBlank() || isBlankCdataMarkup(fragment)) return original.value
    if (!MARKUP_START_REGEX.containsMatchIn(fragment)) {
      return open + escapeText(fragment) + close
    }
    val normalized = normalizeEntities(fragment)
    if (STRAY_PARAGRAPH_REGEX.containsMatchIn(normalized)) return original.value
    if (!isWellFormedMarkup(normalized)) return original.value
    return open + normalized + close
  }

  fun rebuild(
    document: String,
    paragraphs: List<MatchResult>,
    replacements: List<String>,
  ): String {
    val out = StringBuilder(document.length)
    var cursor = 0
    paragraphs.forEachIndexed { index, paragraph ->
      out.append(document, cursor, paragraph.range.first)
      out.append(replacements.getOrElse(index) { paragraph.value })
      cursor = paragraph.range.last + 1
    }
    out.append(document, cursor, document.length)
    return out.toString()
  }

  private fun escapeText(text: String): String {
    val out = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
      when (val ch = text[i]) {
        '&' -> {
          val semi = text.indexOf(';', i + 1)
          if (semi > i + 1 && semi - i <= 12 && XML_ENTITY_REGEX.matches(text.substring(i, semi + 1))) {
            out.append(text, i, semi + 1)
            i = semi + 1
          } else {
            out.append("&amp;")
            i++
          }
        }
        '<' -> {
          out.append("&lt;")
          i++
        }
        '>' -> {
          out.append("&gt;")
          i++
        }
        else -> {
          out.append(ch)
          i++
        }
      }
    }
    return out.toString()
  }

  private fun normalizeEntities(text: String): String {
    if ('&' !in text) return text
    val out = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
      if (text[i] == '<' && text.startsWith("<![CDATA[", i)) {
        val end = text.indexOf("]]>", i + 9)
        if (end < 0) {
          out.append(text, i, text.length)
          break
        }
        out.append(text, i, end + 3)
        i = end + 3
        continue
      }
      val ch = text[i]
      if (ch == '&') {
        val semi = text.indexOf(';', i + 1)
        if (semi > i + 1 && semi - i <= 12 && XML_ENTITY_REGEX.matches(text.substring(i, semi + 1))) {
          out.append(text, i, semi + 1)
          i = semi + 1
          continue
        }
        out.append("&amp;")
      } else {
        out.append(ch)
      }
      i++
    }
    return out.toString()
  }

  private fun isWellFormedMarkup(fragment: String): Boolean {
    val stack = ArrayDeque<String>()
    var i = 0
    var sawTag = false
    var sawCdata = false
    while (i < fragment.length) {
      if (fragment[i] != '<') {
        if (fragment.startsWith("]]>", i)) return false
        i++
        continue
      }
      if (i + 1 < fragment.length && fragment[i + 1].isWhitespace()) return false
      if (fragment.startsWith("<!--", i)) {
        val end = fragment.indexOf("-->", i + 4)
        if (end < 0) return false
        i = end + 3
        continue
      }
      if (fragment.startsWith("<![CDATA[", i)) {
        val end = fragment.indexOf("]]>", i + 9)
        if (end < 0) return false
        sawCdata = true
        i = end + 3
        continue
      }
      if (fragment.startsWith("<?", i)) {
        val end = fragment.indexOf("?>", i + 2)
        if (end < 0) return false
        i = end + 2
        continue
      }
      val end = findTagEnd(fragment, i)
      if (end < 0) return false
      val body = fragment.substring(i + 1, end).trim()
      if (body.isEmpty()) return false
      if (body.startsWith("/")) {
        val name = body.substring(1).trim()
        if (!XML_NAME_REGEX.matches(name) || stack.isEmpty() || stack.removeLast() != name) return false
      } else {
        val selfClosing = body.endsWith("/")
        val tagBody = if (selfClosing) body.dropLast(1).trim() else body
        val name = tagBody.takeWhile { !it.isWhitespace() }
        if (!XML_NAME_REGEX.matches(name)) return false
        sawTag = true
        if (!selfClosing) stack.addLast(name)
      }
      i = end + 1
    }
    return (sawTag || sawCdata) && stack.isEmpty()
  }

  private fun isBlankCdataMarkup(fragment: String): Boolean {
    if ("<![CDATA[" !in fragment) return false
    var rest = fragment
    var sawCdata = false
    while (true) {
      val start = rest.indexOf("<![CDATA[")
      if (start < 0) break
      val end = rest.indexOf("]]>", start + 9)
      if (end < 0) return false
      if (rest.substring(start + 9, end).isNotBlank()) return false
      sawCdata = true
      rest = rest.removeRange(start, end + 3)
    }
    return sawCdata && rest.isBlank()
  }

  private fun findTagEnd(text: String, start: Int): Int {
    var quote = '\u0000'
    var i = start + 1
    while (i < text.length) {
      val ch = text[i]
      if (quote != '\u0000') {
        if (ch == quote) quote = '\u0000'
      } else if (ch == '"' || ch == '\'') {
        quote = ch
      } else if (ch == '>') {
        return i
      }
      i++
    }
    return -1
  }
}
