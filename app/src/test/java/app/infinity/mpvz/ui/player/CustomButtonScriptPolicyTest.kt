/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */
package app.infinity.mpvz.ui.player

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomButtonScriptPolicyTest {
  private fun synchronizedBodies(source: String): List<String> {
    val marker = "synchronized(customButtonScriptsLock) {"
    val bodies = mutableListOf<String>()
    var searchFrom = 0
    while (true) {
      val markerStart = source.indexOf(marker, searchFrom)
      if (markerStart < 0) return bodies
      var index = markerStart + marker.length
      var depth = 1
      var inString = false
      var inChar = false
      var escaped = false
      while (index < source.length && depth > 0) {
        val character = source[index]
        if (escaped) {
          escaped = false
        } else if ((inString || inChar) && character == '\\') {
          escaped = true
        } else if (!inChar && character == '"') {
          inString = !inString
        } else if (!inString && character == '\'') {
          inChar = !inChar
        } else if (!inString && !inChar && character == '{') {
          depth++
        } else if (!inString && !inChar && character == '}') {
          depth--
        }
        index++
      }
      check(depth == 0) { "Unterminated synchronized(customButtonScriptsLock) block" }
      bodies += source.substring(markerStart + marker.length, index - 1)
      searchFrom = index
    }
  }

  @Test
  fun cleanupMatchesOnlyKnownTargetsAndGeneratedNames() {
    val targets = setOf("custombuttons.lua", "custombuttons.js")

    assertTrue(CustomButtonScriptFilePolicy.isManaged("custombuttons.lua", targets))
    assertTrue(
      CustomButtonScriptFilePolicy.isManaged(
        "custombuttons-lua-7-550e8400-e29b-41d4-a716-446655440000.lua",
        targets,
      ),
    )
    assertTrue(
      CustomButtonScriptFilePolicy.isManaged(
        "custombuttons-js-8-550e8400-e29b-41d4-a716-446655440000.js.tmp",
        targets,
      ),
    )
    assertFalse(CustomButtonScriptFilePolicy.isManaged("custombuttons-tools.lua", targets))
    assertFalse(CustomButtonScriptFilePolicy.isManaged("custombuttons-lua-7-not-a-uuid.lua", targets))
  }

  @Test
  fun unchangedButtonContentReusesTheLoadedScriptInstanceAcrossSessions() {
    val root = File("src/main/java").takeIf { it.exists() } ?: File("app/src/main/java")
    val viewModel = File(root, "app/infinity/mpvz/ui/player/PlayerViewModel.kt").readText()
    val setup = viewModel.substringAfter("private fun setupCustomButtons() {")
      .substringBefore("private fun isCurrentCustomButtonSetup")
    val setupLocks = synchronizedBodies(setup)
    val generationLock = setupLocks.first { it.contains("customButtonsSetupComplete = false") }
    assertFalse(generationLock.contains("val jsonString"))
    val completionLock = setupLocks.first { it.contains("customButtonsSetupComplete = true") }
    assertTrue(completionLock.contains("if (!isCurrentCustomButtonSetup(generation)) throw CancellationException"))
    assertFalse(completionLock.contains("catch (cancelled: CancellationException)"))
    // The core is reused across sessions and keeps loaded scripts alive, so the version is the
    // content hash: an unchanged script is not reloaded and a changed one supersedes the old.
    assertTrue(viewModel.contains("val scriptVersion = rawScriptContent.md5()"))
    assertFalse(viewModel.contains("CustomButtonScriptInstancePolicy"))
    assertTrue(viewModel.contains("isCustomButtonsScriptActiveInCore(target, version)"))
    assertTrue(viewModel.contains("activeVersion.startsWith(\"\$version:\")"))
    assertTrue(viewModel.contains("PlaybackSession.getPropertyString(target.loadedFlagProperty) == \"1\""))
    assertTrue(viewModel.contains("val scriptFile = File(scriptsDir, target.fileName)"))
    // Each loaded script client claims a unique token, so a reloaded or stale client can never
    // become active again alongside the current one.
    assertTrue(viewModel.contains("local instance_token = instance_version .. ':' .. tostring({})"))
    assertTrue(viewModel.contains("mp.set_property_native(version_property, instance_token)"))
    assertTrue(viewModel.contains("return mp.get_property_native(version_property) == instance_token"))
    assertTrue(viewModel.contains("instanceToken = instanceVersion + ':' + Math.random()"))
    assertTrue(viewModel.contains("return mp.get_property_native(versionProperty) === instanceToken"))
    assertTrue(viewModel.contains("if not is_active_instance() then return end"))
    assertTrue(viewModel.contains("if (!isActiveInstance()) return;"))
  }

  @Test
  fun wrappedLuaCallbacksKeepIdentitySoUnobservePropertyRemovesTheObserver() {
    val root = File("src/main/java").takeIf { it.exists() } ?: File("app/src/main/java")
    val viewModel = File(root, "app/infinity/mpvz/ui/player/PlayerViewModel.kt").readText()

    assertTrue(viewModel.contains("local __mpvz_wrapped_callbacks = setmetatable({}, { __mode = 'k' })"))
    assertTrue(viewModel.contains("local __mpvz_wrapped = __mpvz_wrapped_callbacks[__mpvz_callback]"))
    assertTrue(viewModel.contains("__mpvz_wrapped_callbacks[__mpvz_callback] = __mpvz_wrapped"))
    assertTrue(viewModel.contains("__mpvz_original_unobserve_property(__mpvz_wrapped_callbacks[__mpvz_callback] or __mpvz_callback)"))
  }

  @Test
  fun equalizerAfUpdatePreservesFiltersAddedByCustomScripts() {
    val appFilters = listOf("lavfi=[equalizer=f=1000:t=q:w=1:g=3]", "dynaudnorm")
    val scriptFilter = "lavfi=[silencedetect=noise=-30dB:d=0.5]"

    val first = AudioFilterMergePolicy.merge(
      appFilters,
      currentAf = "$scriptFilter,lavfi=[equalizer=f=1000:t=q:w=1:g=3]",
      lastAppliedAppFilters = emptyList(),
    )
    assertTrue(first.contains(scriptFilter))
    assertTrue(first.contains("dynaudnorm"))

    val second = AudioFilterMergePolicy.merge(
      appFilters = listOf("dynaudnorm", "volume=volume=2.00dB"),
      currentAf = "dynaudnorm,$scriptFilter,lavfi=[equalizer=f=1000:t=q:w=1:g=3]",
      lastAppliedAppFilters = appFilters,
    )
    assertTrue(second.contains("volume=volume=2.00dB"))
    assertTrue(second.contains(scriptFilter))
    assertFalse(second.contains("lavfi=[equalizer=f=1000:t=q:w=1:g=3]"))

    assertTrue(AudioFilterMergePolicy.splitFilters("lavfi=[a,b,c],pan=[stereo|c0=c1|c1=c0]").size == 2)
    assertTrue(AudioFilterMergePolicy.merge(emptyList(), null, emptyList()).isEmpty())
  }
}
