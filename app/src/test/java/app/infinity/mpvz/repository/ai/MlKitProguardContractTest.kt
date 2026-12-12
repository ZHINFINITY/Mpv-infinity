/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */
package app.infinity.mpvz.repository.ai

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class MlKitProguardContractTest {
  private val root =
    generateSequence(File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
      .first { File(it, "app/proguard-rules.pro").isFile }

  @Test
  fun proguardKeepsComponentRegistrarZeroArgConstructorsForMlKitDiscovery() {
    val rules = File(root, "app/proguard-rules.pro").readText()
    val registrarRule =
      Regex(
        """-keep\s+class\s+\*\s+implements\s+com\.google\.firebase\.components\.ComponentRegistrar\s*\{[^}]*<init>\(\);[^}]*\}""",
      )

    assertTrue(
      "app/proguard-rules.pro must keep <init>() on ComponentRegistrar implementations for R8 full mode",
      registrarRule.containsMatchIn(rules),
    )
  }
}
