/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.domain.audiobook

import java.io.ByteArrayInputStream
import java.io.InputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudiobookCoverFetcherTest {
  @Test
  fun readBytesBoundedReturnsNullForEmptyStream() {
    assertNull(AudiobookCoverFetcher.readBytesBounded(ByteArrayInputStream(ByteArray(0)), maxBytes = 64))
  }

  @Test
  fun readBytesBoundedReturnsExactBytesUpToLimit() {
    val payload = ByteArray(128) { it.toByte() }
    val result = AudiobookCoverFetcher.readBytesBounded(ByteArrayInputStream(payload), maxBytes = 128)
    assertArrayEquals(payload, result)
  }

  @Test
  fun readBytesBoundedReturnsNullWhenOneByteOverLimit() {
    val payload = ByteArray(129) { it.toByte() }
    assertNull(AudiobookCoverFetcher.readBytesBounded(ByteArrayInputStream(payload), maxBytes = 128))
  }

  @Test
  fun readBytesBoundedStopsEarlyWhenStreamExceedsLimit() {
    var totalDelivered = 0
    val endlessStream =
      object : InputStream() {
        override fun read(): Int {
          totalDelivered++
          return 0x42
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
          b.fill(0x42, off, off + len)
          totalDelivered += len
          return len
        }
      }

    val result = AudiobookCoverFetcher.readBytesBounded(endlessStream, maxBytes = 1024)
    assertNull(result)
    assertTrue("Expected bounded read to stop shortly after limit, read $totalDelivered bytes", totalDelivered <= 2048)
  }

  @Test
  fun readBytesBoundedRejectsNonPositiveLimit() {
    assertNull(AudiobookCoverFetcher.readBytesBounded(ByteArrayInputStream(byteArrayOf(1, 2, 3)), maxBytes = 0))
    assertNull(AudiobookCoverFetcher.readBytesBounded(ByteArrayInputStream(byteArrayOf(1, 2, 3)), maxBytes = -1))
  }
}
