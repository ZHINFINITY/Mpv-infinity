/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.preferences

/**
 * Stored form of the Lua script selection.
 *
 * An empty stored set keeps its historical meaning of "load every script in scripts/". An
 * explicit "no scripts" selection is stored as a single [NONE] entry so turning off the last
 * enabled script, or pruning a deleted script, does not fall back to enabling all scripts.
 */
object LuaScriptSelection {
  const val NONE = "__mpv_infinity_no_scripts__"

  fun isExplicitNone(stored: Set<String>): Boolean = NONE in stored

  fun explicitNames(stored: Set<String>): Set<String> =
    if (isExplicitNone(stored)) emptySet() else stored.filterTo(linkedSetOf()) { it != NONE }

  fun effectiveNames(available: Collection<String>, stored: Set<String>): Set<String> =
    when {
      isExplicitNone(stored) -> emptySet()
      stored.isEmpty() -> available.toSet()
      else -> stored
    }

  fun encode(selection: Collection<String>): Set<String> {
    val names = selection.filterTo(linkedSetOf()) { it.isNotBlank() && it != NONE }
    return if (names.isEmpty()) setOf(NONE) else names
  }
}
