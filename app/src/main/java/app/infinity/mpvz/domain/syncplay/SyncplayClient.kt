/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.domain.syncplay

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets

class SyncplayClient {
  private val tag = "SyncplayClient"
  private val json =
    Json {
      ignoreUnknownKeys = true
      explicitNulls = false
    }
  @Volatile private var socket: Socket? = null
  @Volatile private var reader: BufferedReader? = null
  @Volatile private var writer: BufferedWriter? = null
  private val writeMutex = Mutex()

  private val _messages = MutableSharedFlow<SyncplayMessage>(extraBufferCapacity = 64)
  val messages: SharedFlow<SyncplayMessage> = _messages.asSharedFlow()

  suspend fun connect(
    host: String,
    port: Int,
  ): Boolean =
    withContext(Dispatchers.IO) {
      disconnect()
      val newSocket = Socket()
      try {
        socket = newSocket
        newSocket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
        newSocket.keepAlive = true
        newSocket.soTimeout = 0
        reader = BufferedReader(InputStreamReader(newSocket.inputStream, StandardCharsets.UTF_8))
        writer = BufferedWriter(OutputStreamWriter(newSocket.outputStream, StandardCharsets.UTF_8))
        true
      } catch (e: CancellationException) {
        disconnect()
        throw e
      } catch (e: Exception) {
        logError("Connection failed", e)
        disconnect()
        false
      }
    }

  suspend fun listen() =
    withContext(Dispatchers.IO) {
      val listeningSocket = socket
      val listeningReader = reader
      try {
        while (true) {
          val line = listeningReader?.readLine() ?: break
          if (line.isBlank()) continue

          try {
            val message = json.decodeFromString<SyncplayMessage>(line)
            _messages.emit(message)
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            logError("Failed to parse message: $line", e)
          }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        if (socket === listeningSocket) {
          logError("Listen error", e)
        }
      } finally {
        if (socket === listeningSocket) {
          disconnect()
        }
      }
    }

  suspend fun sendMessage(message: SyncplayMessage): Boolean = sendRawMessage(json.encodeToString(message))

  suspend fun sendRawMessage(json: String): Boolean =
    withContext(Dispatchers.IO) {
      try {
        writeMutex.withLock {
          val activeWriter = writer ?: return@withLock false
          activeWriter.write(json)
          activeWriter.write("\r\n")
          activeWriter.flush()
          true
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        logError("Send error", e)
        disconnect()
        false
      }
    }

  fun disconnect() {
    val activeSocket = socket
    val activeWriter = writer
    val activeReader = reader
    socket = null
    writer = null
    reader = null
    // Close the socket first so any listen() call blocked in readLine() unblocks immediately
    // and releases the BufferedReader lock before we close the wrappers.
    try {
      activeSocket?.close()
    } catch (e: Exception) {
      logError("Close error", e)
    }
    runCatching { activeWriter?.close() }
    runCatching { activeReader?.close() }
  }

  fun isConnected(): Boolean {
    val activeSocket = socket ?: return false
    return activeSocket.isConnected && !activeSocket.isClosed
  }

  private fun logError(message: String, error: Throwable) {
    runCatching { Log.e(tag, message, error) }
  }

  private companion object {
    const val CONNECT_TIMEOUT_MS = 10_000
  }
}
