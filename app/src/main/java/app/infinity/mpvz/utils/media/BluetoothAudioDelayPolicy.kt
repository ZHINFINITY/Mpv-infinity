/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */
package app.infinity.mpvz.utils.media

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Persists per-Bluetooth-device audio delay offsets (in milliseconds) keyed by normalized
 * device identifier (MAC address or stable device name) so each headset automatically restores
 * its calibrated A/V sync offset on connect.
 */
object BluetoothAudioDelayPolicy {
  const val MinDelayMs = -2000
  const val MaxDelayMs = 2000
  private const val MaxStoredDevices = 32

  private val json = Json { ignoreUnknownKeys = true }

  fun normalizeDeviceKey(rawKey: String?): String? =
    rawKey?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

  fun clampDelayMs(delayMs: Int): Int = delayMs.coerceIn(MinDelayMs, MaxDelayMs)

  fun parse(serialized: String): Map<String, Int> {
    if (serialized.isBlank()) return emptyMap()
    return runCatching {
      json.decodeFromString<Map<String, Int>>(serialized)
        .mapNotNull { (k, v) -> normalizeDeviceKey(k)?.let { it to clampDelayMs(v) } }
        .toMap()
    }.getOrDefault(emptyMap())
  }

  fun serialize(offsets: Map<String, Int>): String {
    val sanitized = linkedMapOf<String, Int>()
    offsets.entries.forEach { (k, v) ->
      val key = normalizeDeviceKey(k) ?: return@forEach
      sanitized[key] = clampDelayMs(v)
    }
    while (sanitized.size > MaxStoredDevices) {
      val oldest = sanitized.keys.firstOrNull() ?: break
      sanitized.remove(oldest)
    }
    return json.encodeToString(sanitized)
  }

  fun putDelay(serialized: String, deviceKey: String?, delayMs: Int): String {
    val key = normalizeDeviceKey(deviceKey) ?: return serialized
    val updated = LinkedHashMap(parse(serialized))
    updated.remove(key)
    updated[key] = clampDelayMs(delayMs)
    return serialize(updated)
  }

  fun resolveDelayMs(serialized: String, deviceKey: String?, fallbackDelayMs: Int): Int {
    val key = normalizeDeviceKey(deviceKey) ?: return clampDelayMs(fallbackDelayMs)
    return parse(serialized)[key] ?: clampDelayMs(fallbackDelayMs)
  }
}
