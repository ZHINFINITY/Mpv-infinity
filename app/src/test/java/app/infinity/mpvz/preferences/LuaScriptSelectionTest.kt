/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code. See LICENSE for terms.
 */
package app.infinity.mpvz.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LuaScriptSelectionTest {
  private val available = listOf("a.lua", "b.lua")

  @Test
  fun emptyStoredSelectionLoadsAllAvailableScripts() {
    assertEquals(setOf("a.lua", "b.lua"), LuaScriptSelection.effectiveNames(available, emptySet()))
    assertFalse(LuaScriptSelection.isExplicitNone(emptySet()))
  }

  @Test
  fun turningOffTheLastEnabledScriptEncodesNoneInsteadOfAll() {
    val stored = LuaScriptSelection.encode(emptySet())
    assertTrue(LuaScriptSelection.isExplicitNone(stored))
    assertEquals(emptySet<String>(), LuaScriptSelection.explicitNames(stored))
    assertEquals(emptySet<String>(), LuaScriptSelection.effectiveNames(available, stored))
  }

  @Test
  fun pruningTheOnlySelectedScriptFallsBackToNone() {
    val stored = LuaScriptSelection.encode(listOf("a.lua"))
    val remaining = LuaScriptSelection.explicitNames(stored).filterTo(linkedSetOf()) { it in listOf("b.lua") }
    val pruned = LuaScriptSelection.encode(remaining)
    assertTrue(LuaScriptSelection.isExplicitNone(pruned))
    assertEquals(emptySet<String>(), LuaScriptSelection.effectiveNames(available, pruned))
  }

  @Test
  fun explicitSelectionRoundTripsAndNeverStoresTheSentinelAsAScript() {
    val stored = LuaScriptSelection.encode(listOf("a.lua", LuaScriptSelection.NONE))
    assertEquals(setOf("a.lua"), stored)
    assertEquals(setOf("a.lua"), LuaScriptSelection.explicitNames(stored))
    assertEquals(setOf("a.lua"), LuaScriptSelection.effectiveNames(available, stored))
  }
}
