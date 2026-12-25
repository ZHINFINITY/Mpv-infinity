/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.utils.permission

import android.system.OsConstants

/**
 * Atomic no-overwrite rename through renameat2(RENAME_NOREPLACE).
 *
 * Paths are passed as standard UTF-8 bytes, not modified UTF-8. [renameNoReplace] returns 0 on
 * success or a positive errno value. When the native library is unavailable it returns ENOSYS so
 * callers fail closed.
 */
internal object StorageRenameNative {
  private val available: Boolean by lazy {
    runCatching { System.loadLibrary("storagerename") }.isSuccess
  }

  fun renameNoReplace(oldPath: String, newPath: String): Int {
    if (!available) return OsConstants.ENOSYS
    val oldBytes = oldPath.toByteArray(Charsets.UTF_8)
    val newBytes = newPath.toByteArray(Charsets.UTF_8)
    val result =
      runCatching { nativeRenameNoReplace(oldBytes, newBytes) }.getOrElse { -1 }
    return if (result < 0) -result else result
  }

  @JvmStatic
  private external fun nativeRenameNoReplace(oldPath: ByteArray, newPath: ByteArray): Int
}
