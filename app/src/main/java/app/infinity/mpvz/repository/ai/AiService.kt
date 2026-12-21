/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.repository.ai

import android.content.Context
import android.util.Log
import app.infinity.mpvz.preferences.AiPreferences
import app.infinity.mpvz.preferences.AiProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.security.MessageDigest
import java.util.Locale

class AiService(
  private val context: Context,
  private val preferences: AiPreferences,
  private val openCodeClient: AiClient,
  private val groqClient: AiClient,
  private val openAiClient: AiClient,
  private val anthropicClient: AiClient,
  private val openRouterClient: AiClient,
  private val togetherClient: AiClient,
  private val json: Json,
  /** Dedicated subtitle translation providers (Google, DeepL, Gemini, OpenAI-compatible). */
  private val subtitleTranslator: EmbeddedSubtitleTranslator? = null,
) {
  companion object {
    private const val TAG = "AiService"

    /**
     * Concurrent requests used when translating a whole subtitle file. A strictly sequential loop
     * made one HTTP round-trip per cue, which took minutes on a feature film; a bounded pool keeps
     * the free Google endpoints from rate-limiting while cutting the wait to a fraction.
     */
    private const val TRANSLATION_CONCURRENCY = 4
    private val NEWLINE_RUN_REGEX = Regex("[\\r\\n]+")
    private val PARAGRAPH_SPLIT_REGEX = Regex("\n[ \\t]*\n(?:[ \\t]*\n)*")
    private val TTML_PARAGRAPH_REGEX = Regex("<p\\b[^>]*>.*?</p>", RegexOption.DOT_MATCHES_ALL)
    private val INVALID_FILENAME_CHARS_REGEX = Regex("[\\u0000-\\u001F\\u007F/\\\\:*?\"<>|]")
    private val WHITESPACE_RUN_REGEX = Regex("\\s+")
    private val THINK_BLOCK_REGEX = Regex("<think>.*?</think>", RegexOption.DOT_MATCHES_ALL)
    private val ASS_LEADING_TAGS_REGEX = Regex("^(\\{[^}]*\\})+")
  }

  private val clients: Map<AiProvider, AiClient> =
    mapOf(
      AiProvider.OPENCODE to openCodeClient,
      AiProvider.GROQ to groqClient,
      AiProvider.OPENAI to openAiClient,
      AiProvider.ANTHROPIC to anthropicClient,
      AiProvider.OPENROUTER to openRouterClient,
      AiProvider.TOGETHER to togetherClient,
    )

  @Serializable
  private data class SubtitleTranslationCache(
    val key: String,
    val translatedChunks: List<String?>,
    val updatedAtMs: Long,
  )

  data class SubtitleTranslationProgress(
    val progress: Float,
    val completedChunks: Int,
    val totalChunks: Int,
    val isResuming: Boolean = false,
  )

  suspend fun fetchModels(): Result<List<AiModelInfo>> =
    withContext(Dispatchers.IO) {
      val provider = preferences.provider.get()
      fetchModelsForProvider(provider)
    }

  suspend fun fetchModelsForProvider(provider: AiProvider): Result<List<AiModelInfo>> =
    withContext(Dispatchers.IO) {
      val apiKey = getApiKey(provider)

      if (apiKey.isBlank()) {
        return@withContext Result.failure(Exception("API key not configured for $provider"))
      }

      val client = clients[provider] ?: return@withContext Result.failure(Exception("Unknown provider: $provider"))
      client.fetchModels(apiKey)
    }

  fun fetchSpeechModelsForProvider(provider: AiProvider): Result<List<AiModelInfo>> =
    when (provider) {
      AiProvider.GROQ ->
        Result.success(
          listOf(
            AiModelInfo("whisper-large-v3-turbo", "Whisper Large V3 Turbo"),
            AiModelInfo("whisper-large-v3", "Whisper Large V3"),
          ),
        )
      AiProvider.OPENAI ->
        Result.success(
          listOf(
            AiModelInfo("whisper-1", "Whisper"),
          ),
        )
      AiProvider.OPENROUTER ->
        Result.success(
          listOf(
            AiModelInfo("openai/whisper-large-v3-turbo", "Whisper Large V3 Turbo"),
            AiModelInfo("openai/whisper-large-v3", "Whisper Large V3"),
          ),
        )
      else -> Result.failure(IllegalArgumentException("$provider does not provide speech-to-text in Mpv∞"))
    }

  suspend fun verifyKey(): Result<String> =
    withContext(Dispatchers.IO) {
      val provider = preferences.provider.get()

      val apiKey = getApiKey(provider)
      if (apiKey.isBlank()) {
        return@withContext Result.failure(Exception("API key not configured for $provider"))
      }

      val client = clients[provider] ?: return@withContext Result.failure(Exception("Unknown provider: $provider"))
      client.verifyKey(apiKey)
    }

  suspend fun generateWithAi(
    userInput: String,
    task: AiTask,
    extraInstruction: String? = null,
  ): Result<String> =
    withContext(Dispatchers.IO) {
      val provider = preferences.provider.get()
      val model = preferences.selectedModelFor(provider).get()
      val apiKey = getApiKey(provider)

      if (userInput.isBlank()) {
        return@withContext Result.failure(Exception("Empty input provided to AI"))
      }
      val customPromptEnabled = preferences.customPromptEnabled.get()
      val customPrompt = preferences.customPrompt.get()
      val customRenamePrompt = preferences.customRenamePrompt.get()
      val customSubtitleTranslationPrompt = preferences.customSubtitleTranslationPrompt.get()
      val customSubtitleFormatPrompt = preferences.customSubtitleFormatPrompt.get()

      if (apiKey.isBlank()) {
        return@withContext Result.failure(Exception("API key not configured for $provider"))
      }
      if (model.isBlank()) {
        return@withContext Result.failure(Exception("No AI model selected"))
      }

      var instruction =
        AiPrompts.resolveInstruction(
          task,
          customPromptEnabled,
          customPrompt,
          customRenamePrompt,
          customSubtitleTranslationPrompt,
          customSubtitleFormatPrompt,
        )
      if (extraInstruction != null) {
        instruction = "$instruction\n\n$extraInstruction"
      }

      val client =
        clients[provider]
          ?: return@withContext Result.failure(Exception("Unknown provider: $provider"))
      val options = generationOptionsFor(task)

      client.generateContent(apiKey, model, instruction, userInput, options).map { it.text }
    }

  private fun generationOptionsFor(task: AiTask): AiGenerationOptions =
    when (task) {
      AiTask.RENAME -> AiGenerationOptions(maxTokens = 1024, temperature = 0.1)
      AiTask.SUBTITLE_FORMAT -> AiGenerationOptions(maxTokens = 1024, temperature = 0.1)
      AiTask.TRANSLATE -> AiGenerationOptions(maxTokens = 2048, temperature = 0.2)
    }

  suspend fun renameWithAi(
    currentName: String,
    extension: String?,
  ): Result<String> =
    withContext(Dispatchers.IO) {
      val result = generateWithAi(currentName, AiTask.RENAME)
      result.mapCatching { aiName ->
        val candidate = extractTaskValue(aiName, listOf("filename", "name", "title", "output"))
        val normalizedExtension = extension.orEmpty()
        val withoutExtension =
          if (
            normalizedExtension.isNotBlank() && candidate.endsWith(normalizedExtension, ignoreCase = true)
          ) {
            candidate.dropLast(normalizedExtension.length)
          } else {
            candidate
          }
        val clean = sanitizeFileName(withoutExtension)
        if (clean.isBlank()) throw IllegalStateException("AI returned an empty filename")
        "$clean$normalizedExtension"
      }
    }

  suspend fun formatTitleForSubtitleSearch(fileTitle: String): Result<String> =
    withContext(Dispatchers.IO) {
      val result = generateWithAi(fileTitle, AiTask.SUBTITLE_FORMAT)
      result.mapCatching {
        extractTaskValue(it, listOf("query", "title", "name", "output"))
          .replace(NEWLINE_RUN_REGEX, " ")
          .trim()
          .ifBlank { throw IllegalStateException("AI returned an empty search title") }
      }
    }

  suspend fun verifyModel(): Result<String> =
    withContext(Dispatchers.IO) {
      val provider = preferences.provider.get()

      val model = preferences.selectedModelFor(provider).get()
      if (model.isBlank()) return@withContext Result.failure(Exception("No model selected"))

      val apiKey = getApiKey(provider)
      if (apiKey.isBlank()) return@withContext Result.failure(Exception("API key not configured"))

      val stored = preferences.availableModelsFor(provider).get()
      val knownModels =
        if (stored.isNotBlank()) {
          runCatching {
            json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(AiModelInfo.serializer()), stored)
          }.getOrDefault(emptyList())
        } else {
          emptyList()
        }
      val modelInfo = knownModels.firstOrNull { it.id == model }

      val sb = StringBuilder()
      if (modelInfo != null) {
        sb.appendLine("Available")
        sb.appendLine(if (modelInfo.isFree) "Free model" else "Paid model")
      }
      val client = clients[provider] ?: return@withContext Result.failure(Exception("Unknown provider"))
      val testResult =
        client.generateContent(
          apiKey,
          model,
          "Return only the word OK.",
          "Connectivity check",
          AiGenerationOptions(maxTokens = 512, temperature = 0.0),
        )
      if (testResult.isSuccess) {
        sb.append("API access working")
      } else {
        val msg = testResult.exceptionOrNull()?.message ?: "unknown error"
        when {
          msg.contains("quota", ignoreCase = true) ||
            msg.contains("rate limit", ignoreCase = true) ||
            msg.contains("insufficient_quota", ignoreCase = true) ->
            sb.append("Quota exceeded / rate limited")
          msg.contains("not found", ignoreCase = true) ||
            msg.contains("not available", ignoreCase = true) ||
            msg.contains("model_not_found", ignoreCase = true) ->
            sb.append("Model not available")
          msg.contains("billing", ignoreCase = true) ||
            msg.contains("payment", ignoreCase = true) ||
            msg.contains("credit", ignoreCase = true) ||
            msg.contains("insufficient", ignoreCase = true) ->
            sb.append("Paid model \u2014 billing required")
          else ->
            sb.append("Access error: ${testResult.exceptionOrNull()?.message?.take(100)}")
        }
      }
      Result.success(sb.toString())
    }

  suspend fun isConfigured(): Boolean {
    val provider = preferences.provider.get()
    val apiKey = getApiKey(provider)
    return preferences.enabled.get() && apiKey.isNotBlank() && preferences.selectedModelFor(provider).get().isNotBlank()
  }

  fun getApiKey(provider: AiProvider): String =
    when (provider) {
      AiProvider.OPENCODE -> preferences.openCodeApiKey.get()
      AiProvider.GROQ -> preferences.groqApiKey.get()
      AiProvider.OPENAI -> preferences.openaiApiKey.get()
      AiProvider.ANTHROPIC -> preferences.anthropicApiKey.get()
      AiProvider.OPENROUTER -> preferences.openrouterApiKey.get()
      AiProvider.TOGETHER -> preferences.togetherApiKey.get()
    }

  suspend fun translateSubtitle(
    content: String,
    targetLanguage: String,
    subtitleFormat: String? = null,
    onProgress: (SubtitleTranslationProgress) -> Unit = {},
  ): Result<String> =
    withContext(Dispatchers.IO) {
      try {
        val fmt = subtitleFormat?.lowercase(Locale.ROOT)
        val normalizedContent = content.replace("\r\n", "\n").replace("\r", "\n")

        val translator = subtitleTranslator
        if (translator != null && !translator.usesAssistantFallback()) {
          return@withContext translateWithProvider(
            translator,
            normalizedContent,
            targetLanguage,
            fmt,
            onProgress,
          )
        }

        // ASS/SSA: header must be preserved verbatim; only Dialogue: lines translated
        if (fmt == "ass" || fmt == "ssa") {
          return@withContext translateAssContent(normalizedContent, targetLanguage, onProgress)
        }

        val ttmlParagraphs =
          if (fmt in setOf("ttml", "dfxp", "itt", "imsc")) {
            TTML_PARAGRAPH_REGEX.findAll(normalizedContent).toList()
          } else {
            null
          }
        val chunks =
          when {
            ttmlParagraphs != null -> ttmlParagraphs.map { it.value }
            fmt in setOf("srt", "vtt", "sbv", "srv1", "srv2", "srv3") ->
              normalizedContent.split(PARAGRAPH_SPLIT_REGEX).map(String::trim).filter { it.isNotBlank() }
            else ->
              normalizedContent.lines().filter { it.isNotBlank() }
          }

        if (chunks.isEmpty()) return@withContext Result.success(content)

        val ttmlDelimiter = "\u2016"
        val chunkSize = 15
        val totalChunks = (chunks.size + chunkSize - 1) / chunkSize
        val cacheFormat = if (ttmlParagraphs != null) "${fmt.orEmpty()}-paragraphs" else fmt
        val cacheKey = translationCacheKey(normalizedContent, targetLanguage, cacheFormat)
        val cacheFile = translationCacheFile(cacheKey)
        val cachedChunks = loadTranslationCache(cacheKey, totalChunks)
        val translatedChunks = MutableList<String?>(totalChunks) { index -> cachedChunks.getOrNull(index) }
        val cachedCount = translatedChunks.count { it != null }
        if (cachedCount > 0) {
          onProgress(
            SubtitleTranslationProgress(
              progress = cachedCount.toFloat() / totalChunks,
              completedChunks = cachedCount,
              totalChunks = totalChunks,
              isResuming = true,
            ),
          )
        }

        for (i in 0 until totalChunks) {
          if (translatedChunks[i] != null) {
            continue
          }
          val start = i * chunkSize
          val end = minOf(start + chunkSize, chunks.size)
          val chunk =
            if (ttmlParagraphs != null) {
              chunks.subList(start, end).joinToString(ttmlDelimiter)
            } else {
              chunks.subList(start, end).joinToString("\n\n")
            }

          val extra =
            buildString {
              append("TARGET LANGUAGE: $targetLanguage\n")
              if (ttmlParagraphs != null) {
                append(
                  "OUTPUT FORMAT: Return ONLY the translated paragraphs in the same order separated by '$ttmlDelimiter'. " +
                    "Preserve ALL TTML tags such as <p>, <span> and <br/> with their attributes exactly. " +
                    "Do NOT add or remove any '$ttmlDelimiter' separators.",
                )
              } else {
                append("OUTPUT FORMAT: keep the exact subtitle format and structure of the original file.")
              }
              subtitleFormat?.let { append("\nSOURCE FORMAT: .$it") }
            }

          val result = generateWithAi(chunk, AiTask.TRANSLATE, extra)
          result
            .onSuccess {
              val clean = it.replace(THINK_BLOCK_REGEX, "").trim()
              translatedChunks[i] = clean
              saveTranslationCache(cacheFile, cacheKey, translatedChunks)
            }.onFailure { return@withContext Result.failure(it) }

          onProgress(
            SubtitleTranslationProgress(
              progress = translatedChunks.count { it != null }.toFloat() / totalChunks,
              completedChunks = translatedChunks.count { it != null },
              totalChunks = totalChunks,
              isResuming = cachedCount > 0,
            ),
          )
        }

        cacheFile.delete()
        if (ttmlParagraphs != null) {
          Result.success(
            rebuildTtmlDocument(
              document = normalizedContent,
              paragraphs = ttmlParagraphs,
              replacements =
                ttmlParagraphReplacements(
                  paragraphs = ttmlParagraphs,
                  translatedChunks = translatedChunks,
                  chunkSize = chunkSize,
                  delimiter = ttmlDelimiter,
                ),
            ),
          )
        } else {
          Result.success(translatedChunks.filterNotNull().joinToString("\n\n"))
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Subtitle translation failed", e)
        Result.failure(e)
      }
    }

  private suspend fun translateWithProvider(
    translator: EmbeddedSubtitleTranslator,
    content: String,
    targetLanguage: String,
    fmt: String?,
    onProgress: (SubtitleTranslationProgress) -> Unit,
  ): Result<String> =
    try {
      if (fmt == "ass" || fmt == "ssa") {
        translateAssWithProvider(translator, content, targetLanguage, onProgress)
      } else if (fmt in setOf("ttml", "dfxp", "itt", "imsc")) {
        val paragraphs = TTML_PARAGRAPH_REGEX.findAll(content).toList()
        if (paragraphs.isEmpty()) {
          Result.success(content)
        } else {
          val translated =
            translateInParallel(paragraphs, onProgress) { paragraph ->
              translateProviderText(translator, paragraph.value, targetLanguage)
            }
          Result.success(
            rebuildTtmlDocument(
              document = content,
              paragraphs = paragraphs,
              replacements =
                translated.mapIndexed { index, text ->
                  text.trim().takeIf { it.isNotBlank() } ?: paragraphs[index].value
                },
            ),
          )
        }
      } else {
        val chunks =
          when (fmt) {
            "srt", "vtt", "sbv", "srv1", "srv2", "srv3" ->
              content.split(PARAGRAPH_SPLIT_REGEX).map(String::trim).filter { it.isNotBlank() }
            else -> content.lines().filter { it.isNotBlank() }
          }
        if (chunks.isEmpty()) {
          Result.success(content)
        } else {
          val translated =
            translateInParallel(chunks, onProgress) { chunk ->
              translateProviderChunk(translator, chunk, targetLanguage, fmt)
            }
          Result.success(
            if (fmt in setOf("srt", "vtt", "sbv", "srv1", "srv2", "srv3")) translated.joinToString("\n\n") else translated.joinToString("\n"),
          )
        }
      }
    } catch (e: kotlin.coroutines.cancellation.CancellationException) {
      throw e
    } catch (e: Exception) {
      // Translator messages are key-free; never log request URLs or headers.
      Log.w(TAG, "Subtitle translation failed: ${e.message}")
      Result.failure(e)
    }

  private suspend fun translateProviderChunk(
    translator: EmbeddedSubtitleTranslator,
    chunk: String,
    targetLanguage: String,
    fmt: String?,
  ): String {
    if (fmt == "vtt" && chunk.trim().equals("WEBVTT", ignoreCase = true)) return chunk
    val lines = chunk.lines()
    val timingIndex = lines.indexOfFirst { it.contains("-->") }
    if (fmt in setOf("srt", "vtt", "sbv", "srv1", "srv2", "srv3") && timingIndex >= 0) {
      val firstText = timingIndex + 1
      if (firstText >= lines.size) return chunk
      val translated = translateProviderText(translator, lines.drop(firstText).joinToString("\n"), targetLanguage)
      return (lines.take(firstText) + translated.lines()).joinToString("\n")
    }
    return translateProviderText(translator, chunk, targetLanguage)
  }

  private suspend fun translateProviderText(
    translator: EmbeddedSubtitleTranslator,
    text: String,
    targetLanguage: String,
  ): String = if (text.isBlank()) text else translator.translate(text, targetLanguage).getOrThrow()

  /** ASS/SSA with a translation API: headers stay verbatim; only Dialogue text is sent, tags kept. */
  private suspend fun translateAssWithProvider(
    translator: EmbeddedSubtitleTranslator,
    content: String,
    targetLanguage: String,
    onProgress: (SubtitleTranslationProgress) -> Unit,
  ): Result<String> {
    data class DialogueLine(
      val lineIdx: Int,
      val prefix: String,
      val leadingTags: String,
      val body: String,
    )

    val lines = content.lines().toMutableList()
    val dialogue = mutableListOf<DialogueLine>()
    lines.forEachIndexed { index, line ->
      if (!line.startsWith("Dialogue:", ignoreCase = true)) return@forEachIndexed
      var pos = -1
      var count = 0
      while (count < 9) {
        pos = line.indexOf(',', pos + 1)
        if (pos == -1) break
        count++
      }
      if (pos != -1 && pos + 1 < line.length) {
        val text = line.substring(pos + 1)
        val leadingTags = ASS_LEADING_TAGS_REGEX.find(text)?.value.orEmpty()
        val body = text.removePrefix(leadingTags)
        if (body.isNotBlank()) {
          dialogue.add(DialogueLine(index, line.substring(0, pos + 1), leadingTags, body))
        }
      }
    }
    if (dialogue.isEmpty()) return Result.success(content)
    val translated =
      translateInParallel(dialogue, onProgress) { line ->
        translateProviderText(translator, line.body.replace("\\N", "\n"), targetLanguage).trim().replace("\n", "\\N")
      }
    dialogue.forEachIndexed { n, line ->
      lines[line.lineIdx] = line.prefix + line.leadingTags + translated[n]
    }
    return Result.success(lines.joinToString("\n"))
  }

  /**
   * Translates [items] with up to [TRANSLATION_CONCURRENCY] requests in flight, preserving item
   * order in the result and reporting progress by completed count. The first failure cancels the
   * remaining requests and rethrows, matching the previous sequential behaviour.
   */
  private suspend fun <T> translateInParallel(
    items: List<T>,
    onProgress: (SubtitleTranslationProgress) -> Unit,
    translate: suspend (T) -> String,
  ): List<String> {
    if (items.isEmpty()) return emptyList()
    val semaphore = Semaphore(TRANSLATION_CONCURRENCY)
    val mutex = Mutex()
    var completed = 0
    return coroutineScope {
      items
        .map { item ->
          async {
            semaphore.withPermit {
              val value = translate(item)
              mutex.withLock {
                ++completed
                onProgress(SubtitleTranslationProgress(completed.toFloat() / items.size, completed, items.size))
              }
              value
            }
          }
        }.awaitAll()
    }
  }

  /**
   * ASS/SSA translation strategy:
   * - All header/style sections are kept verbatim (never sent to AI).
   * - Only the free-text field of each `Dialogue:` line is translated.
   * - A batch delimiter allows one AI call per 30 dialogue lines instead of N calls.
   */
  private suspend fun translateAssContent(
    content: String,
    targetLanguage: String,
    onProgress: (SubtitleTranslationProgress) -> Unit,
  ): Result<String> {
    data class DLine(
      val lineIdx: Int,
      val prefix: String,
      val text: String,
    )

    val lines = content.lines()
    val dialogueLines = mutableListOf<DLine>()

    lines.forEachIndexed { idx, line ->
      if (line.startsWith("Dialogue:", ignoreCase = true)) {
        // ASS has 10 comma-separated fields; text starts after the 9th comma
        var pos = -1
        var count = 0
        while (count < 9) {
          pos = line.indexOf(',', pos + 1)
          if (pos == -1) break
          count++
        }
        if (pos != -1 && pos + 1 < line.length) {
          dialogueLines.add(DLine(idx, line.substring(0, pos + 1), line.substring(pos + 1)))
        }
      }
    }

    if (dialogueLines.isEmpty()) return Result.success(content)

    val delimiter = "\u2016" // double vertical line, unlikely to appear in subtitles
    val chunks = dialogueLines.chunked(15)
    val translatedTextByIdx = mutableMapOf<Int, String>()
    val cacheKey = translationCacheKey(content, targetLanguage, "ass")
    val cacheFile = translationCacheFile(cacheKey)
    val cachedChunks = loadTranslationCache(cacheKey, chunks.size)
    val translatedChunkTexts = MutableList<String?>(chunks.size) { index -> cachedChunks.getOrNull(index) }
    val cachedCount = translatedChunkTexts.count { it != null }

    chunks.forEachIndexed { chunkIdx, chunk ->
      translatedChunkTexts[chunkIdx]?.let { cached ->
        cached.split(delimiter).forEachIndexed { partIdx, text ->
          if (partIdx < chunk.size) translatedTextByIdx[chunk[partIdx].lineIdx] = text.trim()
        }
        onProgress(
          SubtitleTranslationProgress(
            progress = translatedChunkTexts.count { it != null }.toFloat() / chunks.size,
            completedChunks = translatedChunkTexts.count { it != null },
            totalChunks = chunks.size,
            isResuming = cachedCount > 0,
          ),
        )
        return@forEachIndexed
      }

      val batchInput = chunk.joinToString(delimiter) { it.text }
      val extra =
        "TARGET LANGUAGE: $targetLanguage\n" +
          "OUTPUT FORMAT: Return ONLY the translated segments in the same order separated by '$delimiter'. " +
          "Preserve ALL ASS override tags like {\\an8}, {\\pos()}, {\\i1}, {\\b1} exactly. " +
          "Do NOT add or remove any '$delimiter' separators."

      val result = generateWithAi(batchInput, AiTask.TRANSLATE, extra)
      result
        .onSuccess { translated ->
          translatedChunkTexts[chunkIdx] = translated
          saveTranslationCache(cacheFile, cacheKey, translatedChunkTexts)
          val parts = translated.split(delimiter)
          parts.forEachIndexed { partIdx, text ->
            if (partIdx < chunk.size) translatedTextByIdx[chunk[partIdx].lineIdx] = text.trim()
          }
        }.onFailure { return Result.failure(it) }

      onProgress(
        SubtitleTranslationProgress(
          progress = translatedChunkTexts.count { it != null }.toFloat() / chunks.size,
          completedChunks = translatedChunkTexts.count { it != null },
          totalChunks = chunks.size,
          isResuming = cachedCount > 0,
        ),
      )
    }

    val dialogueByIdx = dialogueLines.associateBy { it.lineIdx }
    val resultLines =
      lines.mapIndexed { idx, line ->
        val dl = dialogueByIdx[idx]
        if (dl != null) "${dl.prefix}${translatedTextByIdx[idx] ?: dl.text}" else line
      }
    cacheFile.delete()
    return Result.success(resultLines.joinToString("\n"))
  }

  private fun ttmlParagraphReplacements(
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
        val clean = part.trim()
        if (clean.isNotBlank()) translated[start + partIdx] = clean
      }
    }
    return translated
  }

  private fun rebuildTtmlDocument(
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

  private fun translationCacheKey(
    content: String,
    targetLanguage: String,
    format: String?,
  ): String {
    val provider = preferences.provider.get()
    val model = preferences.selectedModelFor(provider).get()
    val input = listOf(content, targetLanguage, format.orEmpty(), provider.name, model).joinToString("\u001f")
    val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
    return digest.joinToString("") { "%02x".format(it) }
  }

  private fun translationCacheFile(key: String): File =
    File(context.filesDir, "ai_translation_cache").also { it.mkdirs() }.resolve("$key.json")

  private fun loadTranslationCache(
    key: String,
    totalChunks: Int,
  ): List<String?> {
    val file = translationCacheFile(key)
    if (!file.exists()) return emptyList()
    return runCatching {
      val cache = json.decodeFromString(SubtitleTranslationCache.serializer(), file.readText())
      if (cache.key == key && cache.translatedChunks.size == totalChunks) {
        cache.translatedChunks
      } else {
        emptyList()
      }
    }.getOrDefault(emptyList())
  }

  private fun saveTranslationCache(
    file: File,
    key: String,
    chunks: List<String?>,
  ) {
    runCatching {
      file.writeText(
        json.encodeToString(
          SubtitleTranslationCache.serializer(),
          SubtitleTranslationCache(
            key = key,
            translatedChunks = chunks,
            updatedAtMs = System.currentTimeMillis(),
          ),
        ),
      )
    }.onFailure {
      Log.w(TAG, "Could not save translation cache", it)
    }
  }

  private fun extractTaskValue(
    raw: String,
    keys: List<String>,
  ): String {
    val sanitized =
      AiOutputSanitizer
        .splitReasoning(raw)
        .finalText
        .trim()
        .removeSurrounding("\"")
        .removeSurrounding("'")
    if (sanitized.isBlank()) return ""
    val objectValue =
      runCatching {
        val parsed = json.parseToJsonElement(AiOutputSanitizer.stripCodeFence(sanitized)) as? JsonObject
        keys.firstNotNullOfOrNull { key ->
          (parsed?.get(key) as? JsonPrimitive)?.contentOrNull
        }
      }.getOrNull()
    val value = objectValue ?: sanitized
    return AiOutputSanitizer
      .stripCodeFence(value)
      .lineSequence()
      .firstOrNull { it.isNotBlank() }
      .orEmpty()
      .trim()
      .removeSurrounding("\"")
      .removeSurrounding("'")
  }

  private fun sanitizeFileName(value: String): String =
    value
      .replace(INVALID_FILENAME_CHARS_REGEX, " ")
      .replace(WHITESPACE_RUN_REGEX, " ")
      .trim(' ', '.')
      .take(180)
      .trimEnd(' ', '.')
}
