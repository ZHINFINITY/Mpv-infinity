/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.domain.syncplay

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncplayClientTest {
  @Test
  fun connectSendAndDisconnectClosesResourcesCleanly() = runBlocking {
    ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
      server.soTimeout = 5_000
      val receivedLine =
        async(Dispatchers.IO) {
          server.accept().use { peer ->
            peer.soTimeout = 5_000
            BufferedReader(InputStreamReader(peer.inputStream, StandardCharsets.UTF_8)).readLine()
          }
        }

      val client = SyncplayClient()
      try {
        assertTrue(client.connect("127.0.0.1", server.localPort))
        assertTrue(client.isConnected())

        val payload = """{"Hello":{}}"""
        assertTrue(client.sendRawMessage(payload))
        assertEquals(payload, receivedLine.await())
      } finally {
        client.disconnect()
      }

      assertFalse(client.isConnected())
      assertFalse(client.sendRawMessage("""{"Ping":{}}"""))
    }
  }

  @Test
  fun listenReturnsCleanlyOnPeerEofAndDisconnects() = runBlocking {
    ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
      server.soTimeout = 5_000
      val acceptor =
        async(Dispatchers.IO) {
          server.accept().use { /* immediately close to trigger clean EOF */ }
        }

      val client = SyncplayClient()
      try {
        assertTrue(client.connect("127.0.0.1", server.localPort))
        assertTrue(client.isConnected())
        acceptor.await()
        client.listen()
        assertFalse(client.isConnected())
      } finally {
        client.disconnect()
      }
    }
  }
}
