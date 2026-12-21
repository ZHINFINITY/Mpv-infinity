/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import java.net.URI
import java.net.URLDecoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

data class JellyfinSkipTarget(
  val baseUrl: String,
  val itemId: String,
  val token: String,
)

/** Pure, on-device parsers for optional skip-marker sources (SponsorBlock, Jellyfin Intro Skipper). */
object ExtraSkipParsers {
  const val SOURCE_SPONSORBLOCK = "sponsorblock"
  const val SOURCE_JELLYFIN = "jellyfin"

  private val SPONSORBLOCK_CATEGORIES =
    setOf("intro", "outro", "preview", "endcards", "credits", "sponsor", "selfpromo", "interaction", "music_offtopic", "filler", "poi_highlight", "hook")

  fun parseSponsorBlock(json: String): List<SkipSegment> {
    val root =
      runCatching { Json.parseToJsonElement(json) }.getOrNull() as? JsonArray ?: return emptyList()
    return root.mapNotNull { element ->
      val obj = element as? JsonObject ?: return@mapNotNull null
      val category = obj.stringValue("category")?.trim()?.lowercase() ?: return@mapNotNull null
      if (category !in SPONSORBLOCK_CATEGORIES) return@mapNotNull null
      val range = obj["segment"] as? JsonArray ?: return@mapNotNull null
      val start = (range.getOrNull(0) as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
      val end = (range.getOrNull(1) as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
      if (!start.isFinite() || !end.isFinite() || end <= start) return@mapNotNull null
      SkipSegment(
        type = sponsorBlockType(category),
        startSeconds = start.coerceAtLeast(0.0),
        endSeconds = end,
        source = SOURCE_SPONSORBLOCK,
      )
    }
  }

  private fun sponsorBlockType(category: String): SkipSegmentType =
    when (category) {
      "intro", "hook" -> SkipSegmentType.INTRO
      "outro", "endcards" -> SkipSegmentType.OUTRO
      "credits" -> SkipSegmentType.CREDITS
      "preview" -> SkipSegmentType.PREVIEW
      else -> SkipSegmentType.SPONSOR
    }

  /**
   * Parses the JSON returned by the Jellyfin Intro Skipper plugin across its versions:
   * nested `{"Introduction":{"Start":..,"End":..},"Credits":{..}}`, flat `IntroStart`/`IntroEnd`
   * keys, and segment lists `[{"type":"intro","start":..,"end":..}]`.
   */
  fun parseIntroSkipper(json: String): List<SkipSegment> {
    val root = runCatching { Json.parseToJsonElement(json) }.getOrNull() ?: return emptyList()
    val out = mutableListOf<SkipSegment>()
    collectIntroSkipper(root, parentHint = null, out = out)
    return SkipMarkerResolver.merge(out).filter { it.startSeconds >= 0.0 && it.endSeconds > it.startSeconds }
  }

  private fun collectIntroSkipper(
    element: JsonElement,
    parentHint: String?,
    out: MutableList<SkipSegment>,
  ) {
    when (element) {
      is JsonArray -> element.forEach { collectIntroSkipper(it, parentHint, out) }
      is JsonObject -> {
        val explicitStart = element.doubleValue("startSeconds") ?: element.doubleValue("start") ?: element.doubleValue("Start")
        val explicitEnd = element.doubleValue("endSeconds") ?: element.doubleValue("end") ?: element.doubleValue("End")
        val typeHint =
          element.stringValue("type")
            ?: element.stringValue("category")
            ?: element.stringValue("kind")
            ?: element.stringValue("label")
            ?: parentHint
        if (explicitStart != null && explicitEnd != null) {
          val type = introSkipperType(typeHint)
          if (type != null && explicitEnd > explicitStart) {
            out += SkipSegment(type, explicitStart.coerceAtLeast(0.0), explicitEnd, SOURCE_JELLYFIN)
          }
        }
        // Flat pair keys: IntroStart/IntroEnd, IntroEndSeconds, CreditsStart/CreditsEnd, OutroStart...
        val flatPairs =
          listOf(
            "intro" to SkipSegmentType.INTRO,
            "recap" to SkipSegmentType.RECAP,
            "credits" to SkipSegmentType.CREDITS,
            "outro" to SkipSegmentType.OUTRO,
            "preview" to SkipSegmentType.PREVIEW,
            "sponsor" to SkipSegmentType.SPONSOR,
          )
        flatPairs.forEach { (name, type) ->
          val start =
            element.doubleValue("${name}Start") ?: element.doubleValue("${name}StartSeconds")
              ?: element.doubleValue("${name}_start")
          val end =
            element.doubleValue("${name}End") ?: element.doubleValue("${name}EndSeconds")
              ?: element.doubleValue("${name}_end")
          if (start != null && end != null && end > start) {
            out += SkipSegment(type, start.coerceAtLeast(0.0), end, SOURCE_JELLYFIN)
          }
        }
        element.entries.forEach { (key, value) ->
          val normalizedKey = key.lowercase()
          val childHint =
            when {
              normalizedKey.startsWith("intro") && !normalizedKey.contains("skip") -> "intro"
              normalizedKey.startsWith("credit") -> "credits"
              normalizedKey.startsWith("outro") -> "outro"
              normalizedKey.startsWith("recap") -> "recap"
              normalizedKey.startsWith("preview") -> "preview"
              normalizedKey.startsWith("sponsor") -> "sponsor"
              else -> key
            }
          if (value is JsonObject || value is JsonArray) {
            // A nested Introduction/Credits block carries valid metadata; its Start/End are still
            // read by the explicit pair check on the child object itself.
            if (normalizedKey in setOf("introduction", "intro", "credits", "outro", "recap", "preview", "sponsor") || value is JsonArray) {
              collectIntroSkipper(value, childHint, out)
            }
          }
        }
      }
      else -> Unit
    }
  }

  private fun introSkipperType(hint: String?): SkipSegmentType? {
    val lowered = hint?.lowercase()?.trim() ?: return null
    return when {
      lowered.contains("intro") -> SkipSegmentType.INTRO
      lowered.contains("recap") || lowered.contains("summary") -> SkipSegmentType.RECAP
      lowered.contains("credit") -> SkipSegmentType.CREDITS
      lowered.contains("outro") || lowered.contains("ending") -> SkipSegmentType.OUTRO
      lowered.contains("preview") || lowered.contains("next") -> SkipSegmentType.PREVIEW
      lowered.contains("sponsor") -> SkipSegmentType.SPONSOR
      else -> null
    }
  }

  fun youtubeVideoId(url: String): String? {
    val trimmed = url.trim()
    if (trimmed.isEmpty()) return null
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
    val host = uri.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: return null
    val path = uri.path.orEmpty()
    return when {
      host == "youtu.be" -> path.trim('/').takeIf { it.matches(Regex("""[A-Za-z0-9_-]{11}""")) }
      host == "youtube.com" || host.endsWith(".youtube.com") ||
        host == "youtube-nocookie.com" || host.endsWith(".youtube-nocookie.com") -> {
        val query = parseQuery(uri.rawQuery)
        query["v"]?.takeIf { it.matches(Regex("""[A-Za-z0-9_-]{11}""")) }
          ?: Regex("""/(?:shorts|embed|live|v)/([A-Za-z0-9_-]{11})""").find(path)?.groupValues?.getOrNull(1)
      }
      else -> null
    }
  }

  /** Extracts the Jellyfin server base URL, item id and API token from a direct stream URL. */
  fun jellyfinSkipTarget(streamUrl: String): JellyfinSkipTarget? {
    val trimmed = streamUrl.trim()
    if (trimmed.isEmpty()) return null
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
    val raw = uri.rawPath.orEmpty()
    val match = Regex("""^(.*?/)(?:Videos|Audio)/([A-Za-z0-9-]{8,})(?:/|$)""").find(raw) ?: return null
    val basePath = match.groupValues[1].removeSuffix("/")
    val itemId = match.groupValues[2]
    val token = parseQuery(uri.rawQuery)["api_key"]?.takeIf { it.isNotBlank() } ?: return null
    val baseUrl =
      buildString {
        append(uri.scheme ?: "http")
        append("://")
        append(uri.authority ?: return null)
        append(basePath)
      }
    return JellyfinSkipTarget(baseUrl = baseUrl, itemId = itemId, token = token)
  }

  private fun parseQuery(rawQuery: String?): Map<String, String> {
    if (rawQuery.isNullOrBlank()) return emptyMap()
    return rawQuery
      .split('&')
      .mapNotNull { part ->
        val idx = part.indexOf('=')
        if (idx <= 0) return@mapNotNull null
        val key = runCatching { URLDecoder.decode(part.substring(0, idx), "UTF-8") }.getOrNull() ?: return@mapNotNull null
        val value = runCatching { URLDecoder.decode(part.substring(idx + 1), "UTF-8") }.getOrNull() ?: return@mapNotNull null
        key to value
      }.toMap()
  }

  private fun JsonObject.entryValue(key: String): JsonPrimitive? {
    this[key]?.let { return it as? JsonPrimitive }
    return entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value as? JsonPrimitive
  }

  private fun JsonObject.stringValue(key: String): String? =
    entryValue(key)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

  private fun JsonObject.doubleValue(key: String): Double? =
    entryValue(key)?.doubleOrNull?.takeIf { it.isFinite() }

}
