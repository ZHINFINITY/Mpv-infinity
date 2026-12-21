/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */
package app.infinity.mpvz.repository.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class TtmlDocumentPolicyTest {
  @Test
  fun selfClosingParagraphIsSkippedBeforeTimedNonEmptyParagraph() {
    val doc =
      """<tt xmlns="http://www.w3.org/ns/ttml"><body><div>
        |<p begin="00:00:00.000" end="00:00:01.000"/>
        |<p begin="00:00:01.000" end="00:00:02.000">Hello</p>
        |</div></body></tt>""".trimMargin()
    val paragraphs = TtmlDocumentPolicy.findParagraphs(doc)
    assertEquals(1, paragraphs.size)
    assertEquals("""<p begin="00:00:01.000" end="00:00:02.000">Hello</p>""", paragraphs[0].value)
  }

  @Test
  fun namespaceQualifiedParagraphsAreMatchedAndReplaced() {
    val doc =
      """<tt:tt xmlns:tt="http://www.w3.org/ns/ttml"><tt:body><tt:div>
        |<tt:p xml:id="p1" begin="0s" end="1s">One</tt:p>
        |<tt:p begin="1s" end="2s">Two</tt:p>
        |</tt:div></tt:body></tt:tt>""".trimMargin()
    val paragraphs = TtmlDocumentPolicy.findParagraphs(doc)
    assertEquals(2, paragraphs.size)
    val rebuilt =
      TtmlDocumentPolicy.rebuild(
        doc,
        paragraphs,
        listOf(
          TtmlDocumentPolicy.replacementFor(paragraphs[0], "Uno"),
          TtmlDocumentPolicy.replacementFor(paragraphs[1], "Dos"),
        ),
      )
    assertEquals(doc.replace("One", "Uno").replace("Two", "Dos"), rebuilt)
  }

  @Test
  fun plainTextReplyIsXmlEscapedAndKeepsOriginalWrapper() {
    val doc = """<p begin="0s" end="1s">A &amp; B</p>"""
    val paragraphs = TtmlDocumentPolicy.findParagraphs(doc)
    val replacement = TtmlDocumentPolicy.replacementFor(paragraphs[0], "1 < 2 & 3 > 2")
    assertEquals("""<p begin="0s" end="1s">1 &lt; 2 &amp; 3 &gt; 2</p>""", replacement)
  }

  @Test
  fun wrappedReplyUsesOriginalTimingAndInnerContent() {
    val doc = """<p begin="0s" end="1s">Hello</p>"""
    val paragraphs = TtmlDocumentPolicy.findParagraphs(doc)
    val replacement =
      TtmlDocumentPolicy.replacementFor(paragraphs[0], """<p begin="9s" end="10s">Hola</p>""")
    assertEquals("""<p begin="0s" end="1s">Hola</p>""", replacement)
  }

  @Test
  fun validInlineMarkupIsPreserved() {
    val doc = """<p begin="0s" end="1s">Hello <span ttm:role="x">world</span></p>"""
    val paragraphs = TtmlDocumentPolicy.findParagraphs(doc)
    val replacement =
      TtmlDocumentPolicy.replacementFor(paragraphs[0], """Hola <span>mundo</span>""")
    assertEquals("""<p begin="0s" end="1s">Hola <span>mundo</span></p>""", replacement)
  }

  @Test
  fun malformedOrStrayParagraphMarkupKeepsOriginalParagraph() {
    val doc = """<p begin="0s" end="1s">Keep</p>"""
    val paragraphs = TtmlDocumentPolicy.findParagraphs(doc)
    assertEquals(
      paragraphs[0].value,
      TtmlDocumentPolicy.replacementFor(paragraphs[0], "<span>broken"),
    )
    assertEquals(
      paragraphs[0].value,
      TtmlDocumentPolicy.replacementFor(paragraphs[0], "<p>a</p><p>b</p>"),
    )
    assertEquals(
      paragraphs[0].value,
      TtmlDocumentPolicy.replacementFor(paragraphs[0], "ok <span>stray</span> <p>x</p>"),
    )
  }

  @Test
  fun longAttributeRunInParagraphOpenTagDoesNotOverflow() {
    val doc = "<p" + " ".repeat(3000) + ">Hello</p>"
    val paragraphs = TtmlDocumentPolicy.findParagraphs(doc)
    assertEquals(1, paragraphs.size)
    assertEquals(doc, paragraphs[0].value)
    assertEquals(
      "<p" + " ".repeat(3000) + ">Hola</p>",
      TtmlDocumentPolicy.replacementFor(paragraphs[0], "Hola"),
    )
    val quoted = """<p begin="0s" end="1s" title="a>b">Hello</p>"""
    val quotedParagraphs = TtmlDocumentPolicy.findParagraphs(quoted)
    assertEquals(1, quotedParagraphs.size)
    assertEquals(quoted, quotedParagraphs[0].value)
    assertEquals(0, TtmlDocumentPolicy.findParagraphs("""<p title="a>Hello</p>""").size)
  }

  @Test
  fun wrappedReplyPreservesInnerWhitespace() {
    val doc = """<p xml:space="preserve" begin="0s" end="1s">Hello</p>"""
    val paragraphs = TtmlDocumentPolicy.findParagraphs(doc)
    assertEquals(
      """<p xml:space="preserve" begin="0s" end="1s"> Hola </p>""",
      TtmlDocumentPolicy.replacementFor(paragraphs[0], "<p> Hola </p>"),
    )
  }

  @Test
  fun blankWrappedReplyKeepsOriginalParagraph() {
    val doc = """<p begin="0s" end="1s">Keep</p>"""
    val paragraphs = TtmlDocumentPolicy.findParagraphs(doc)
    assertEquals(paragraphs[0].value, TtmlDocumentPolicy.replacementFor(paragraphs[0], "<p></p>"))
    assertEquals(paragraphs[0].value, TtmlDocumentPolicy.replacementFor(paragraphs[0], "<p>   </p>"))
  }

  @Test
  fun cdataEntitiesArePreservedWhilePlainEntitiesAreNormalized() {
    val doc = """<p begin="0s" end="1s">Keep</p>"""
    val paragraphs = TtmlDocumentPolicy.findParagraphs(doc)
    assertEquals(
      """<p begin="0s" end="1s">A &amp; B <![CDATA[C & D]]></p>""",
      TtmlDocumentPolicy.replacementFor(paragraphs[0], "<p>A & B <![CDATA[C & D]]></p>"),
    )
  }

  @Test
  fun cdataOnlyMarkupReplyIsAcceptedAndUnterminatedCdataFallsBack() {
    val doc = """<p begin="0s" end="1s">Keep</p>"""
    val paragraphs = TtmlDocumentPolicy.findParagraphs(doc)
    assertEquals(
      """<p begin="0s" end="1s"><![CDATA[Hola]]></p>""",
      TtmlDocumentPolicy.replacementFor(paragraphs[0], "<p><![CDATA[Hola]]></p>"),
    )
    assertEquals(
      paragraphs[0].value,
      TtmlDocumentPolicy.replacementFor(paragraphs[0], "<p><![CDATA[broken</p>"),
    )
  }

  @Test
  fun preserveSpaceKeepsBoundaryWhitespaceForUnwrappedReplies() {
    val doc = """<p xml:space="preserve" begin="0s" end="1s">Hello</p>"""
    val paragraphs = TtmlDocumentPolicy.findParagraphs(doc)
    val open = """<p xml:space="preserve" begin="0s" end="1s">"""
    assertEquals("${open} Hola </p>", TtmlDocumentPolicy.replacementFor(paragraphs[0], " Hola "))
    assertEquals(
      "${open} Hola <span>mundo</span> </p>",
      TtmlDocumentPolicy.replacementFor(paragraphs[0], " Hola <span>mundo</span> "),
    )
    val plainDoc = """<p begin="0s" end="1s">Hello</p>"""
    val plainParagraphs = TtmlDocumentPolicy.findParagraphs(plainDoc)
    assertEquals(
      """<p begin="0s" end="1s">Hola</p>""",
      TtmlDocumentPolicy.replacementFor(plainParagraphs[0], " Hola "),
    )
  }

  @Test
  fun emptyCdataOnlyReplyKeepsOriginalParagraph() {
    val doc = """<p begin="0s" end="1s">Keep</p>"""
    val paragraphs = TtmlDocumentPolicy.findParagraphs(doc)
    assertEquals(paragraphs[0].value, TtmlDocumentPolicy.replacementFor(paragraphs[0], "<p><![CDATA[]]></p>"))
    assertEquals(
      paragraphs[0].value,
      TtmlDocumentPolicy.replacementFor(paragraphs[0], "<p><![CDATA[   ]]></p>"),
    )
    assertEquals(
      """<p begin="0s" end="1s">Hello<![CDATA[]]></p>""",
      TtmlDocumentPolicy.replacementFor(paragraphs[0], "<p>Hello<![CDATA[]]></p>"),
    )
  }

  @Test
  fun strayCdataTerminatorOutsideCdataIsRejected() {
    val doc = """<p begin="0s" end="1s">Keep</p>"""
    val paragraphs = TtmlDocumentPolicy.findParagraphs(doc)
    assertEquals(
      paragraphs[0].value,
      TtmlDocumentPolicy.replacementFor(paragraphs[0], "<p><![CDATA[Hola]]>]]></p>"),
    )
    assertEquals(
      """<p begin="0s" end="1s">A ]]&gt; B</p>""",
      TtmlDocumentPolicy.replacementFor(paragraphs[0], "A ]]> B"),
    )
  }

  @Test
  fun delimiterIsChosenAbsentFromChunks() {
    val chunks = listOf("a\u2016b", "c")
    val delimiter = TtmlDocumentPolicy.chooseDelimiter(chunks)
    assertNotEquals("\u2016", delimiter)
    assertEquals(false, chunks.any { it.contains(delimiter) })
  }

  @Test
  fun paragraphReplacementsFallBackWhenReplySeparatorsAreMissing() {
    val doc = "<p>One</p><p>Two</p><p>Three</p>"
    val paragraphs = TtmlDocumentPolicy.findParagraphs(doc)
    val delimiter = TtmlDocumentPolicy.chooseDelimiter(paragraphs.map { it.value })
    val replacements =
      TtmlDocumentPolicy.paragraphReplacements(
        paragraphs = paragraphs,
        translatedChunks = listOf("Uno", null),
        chunkSize = 2,
        delimiter = delimiter,
      )
    assertEquals(listOf("<p>One</p>", "<p>Two</p>", "<p>Three</p>"), replacements)
  }

  @Test
  fun paragraphReplacementsApplyDelimitedReplies() {
    val doc = "<p>One</p><p>Two</p><p>Three</p>"
    val paragraphs = TtmlDocumentPolicy.findParagraphs(doc)
    val delimiter = TtmlDocumentPolicy.chooseDelimiter(paragraphs.map { it.value })
    val replacements =
      TtmlDocumentPolicy.paragraphReplacements(
        paragraphs = paragraphs,
        translatedChunks = listOf("Uno${delimiter}Dos", "Tres"),
        chunkSize = 2,
        delimiter = delimiter,
      )
    assertEquals(listOf("<p>Uno</p>", "<p>Dos</p>", "<p>Tres</p>"), replacements)
    assertEquals(
      "<p>Uno</p><p>Dos</p><p>Tres</p>",
      TtmlDocumentPolicy.rebuild(doc, paragraphs, replacements),
    )
  }
}
