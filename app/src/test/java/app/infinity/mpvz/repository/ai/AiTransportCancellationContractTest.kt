/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */
package app.infinity.mpvz.repository.ai

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the LeakCanary fix on the player's AI paths: none of these calls may block an OkHttp call on
 * a dispatcher worker. `execute()` cannot be cancelled, so a translation or transcription still in
 * flight after `ViewModel#onCleared()` kept the whole PlayerViewModel reachable from the worker's
 * stack until the server answered.
 */
class AiTransportCancellationContractTest {
  private val root =
    generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
      .first { File(it, "app/src/main/java").isDirectory }

  private val aiSources = File(root, "app/src/main/java/app/infinity/mpvz/repository/ai").listFiles()
    .orEmpty()
    .filter { it.extension == "kt" }

  private fun code(text: String) =
    text.lines()
      .filterNot { it.trimStart().startsWith("//") }
      .filterNot { it.trimStart().startsWith("*") }
      .joinToString("\n")

  @Test
  fun aiClientsNeverRunABlockingHttpCall() {
    assertTrue("no AI sources found", aiSources.isNotEmpty())
    val blocking = aiSources.filter { code(it.readText()).contains(".execute()") }.map { it.name }
    assertTrue("blocking execute() in $blocking", blocking.isEmpty())
  }

  @Test
  fun transcriptionAndModelListingUseTheCancellableCall() {
    for (name in listOf("GroqSpeechClient", "OpenRouterSpeechClient", "RealtimeSubtitleService", "SubtitleGenerationService")) {
      val text = code(File(root, "app/src/main/java/app/infinity/mpvz/repository/ai/$name.kt").readText())
      assertTrue("$name uses awaitText()", text.contains(".awaitText()"))
      assertFalse("$name reads the body from a live response", text.contains("response.body.string()"))
    }
    for (client in listOf("OpenAi", "Anthropic", "OpenRouter", "Groq", "Together", "OpenCode")) {
      val text = code(File(root, "app/src/main/java/app/infinity/mpvz/repository/ai/${client}Client.kt").readText())
      assertTrue("$client uses awaitText()", text.contains(".awaitText()"))
      assertFalse("$client reads the body from a live response", text.contains("response.body.string()"))
    }
  }

  /**
   * A key check only needs the status line: reading the success body cost the whole model catalog,
   * and a transfer that broke after a 200 turned an accepted key into "Invalid API key".
   */
  @Test
  fun keyVerificationReadsTheStatusOnly() {
    for (client in listOf("OpenAi", "Anthropic", "OpenRouter", "Groq", "Together")) {
      val text =
        code(File(root, "app/src/main/java/app/infinity/mpvz/repository/ai/${client}Client.kt").readText())
      val start = text.indexOf("fun verifyKey")
      assertTrue("$client has verifyKey", start >= 0)
      val end = text.indexOf("verified successfully", start)
      assertTrue("$client reports a verified key", end > start)
      val check = text.substring(start, end)
      assertTrue("$client verifies with awaitStatus()", check.contains(".awaitStatus()"))
      assertFalse("$client buffers the verified body", check.contains(".awaitText()"))
    }
  }
}
