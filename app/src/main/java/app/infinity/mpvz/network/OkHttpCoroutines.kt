/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.network

import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException

internal suspend fun Call.awaitResponse(): Response =
  suspendCancellableCoroutine { continuation ->
    val pending = java.util.concurrent.atomic.AtomicReference(continuation)
    continuation.invokeOnCancellation {
      pending.set(null)
      cancel()
    }
    enqueue(
      object : Callback {
        override fun onFailure(
          call: Call,
          e: IOException,
        ) {
          pending.getAndSet(null)?.resumeWith(Result.failure(e))
        }

        override fun onResponse(
          call: Call,
          response: Response,
        ) {
          val activeContinuation = pending.getAndSet(null)
          if (activeContinuation == null) {
            response.close()
          } else {
            activeContinuation.resume(response) { _, rejectedResponse, _ -> rejectedResponse.close() }
          }
        }
      },
    )
  }
/** Status and fully read body of a response; the connection is already released. */
internal class HttpTextResponse(
  val code: Int,
  val bodyText: String,
) {
  val isSuccessful: Boolean get() = code in 200..299
}

/**
 * Runs [block] on the response inside OkHttp's callback while the caller stays suspended,
 * so cancelling the coroutine cancels the call even while the body is still being read.
 *
 * Unlike `execute()`, a cancelled caller is released immediately: the callback drops its
 * continuation on cancellation, so neither a dispatcher worker nor an OkHttp thread keeps
 * the caller (for example a ViewModel captured by a coroutine lambda) reachable.
 */
internal suspend fun <T> Call.awaitUse(block: (Response) -> T): T =
  suspendCancellableCoroutine { continuation ->
    val pending = java.util.concurrent.atomic.AtomicReference(continuation)
    continuation.invokeOnCancellation {
      pending.set(null)
      cancel()
    }
    enqueue(
      object : Callback {
        override fun onFailure(
          call: Call,
          e: IOException,
        ) {
          pending.getAndSet(null)?.resumeWith(Result.failure(e))
        }

        override fun onResponse(
          call: Call,
          response: Response,
        ) {
          if (pending.get() == null) {
            response.close()
            return
          }
          val result = runCatching { response.use(block) }
          pending.getAndSet(null)?.resumeWith(result)
        }
      },
    )
  }

/** [awaitUse] that reads the whole body as text. */
internal suspend fun Call.awaitText(): HttpTextResponse = awaitUse { response -> HttpTextResponse(response.code, response.body.string()) }

/**
 * [awaitUse] for a status-only check: the body is read only when the call failed, so a large or
 * slow success payload (a full model catalog) costs nothing and a transfer that breaks after the
 * status line cannot turn an accepted answer into a failure.
 */
internal suspend fun Call.awaitStatus(): HttpTextResponse =
  awaitUse { response ->
    HttpTextResponse(response.code, if (response.isSuccessful) "" else response.rejectionText())
  }

/** Best effort: a rejection whose body breaks off still reports the status the server sent. */
private fun Response.rejectionText(): String =
  try {
    body.string()
  } catch (_: IOException) {
    ""
  }

/** Transient server or network failures worth retrying: timeouts, throttling and 5xx. */
private fun isTransientStatus(code: Int): Boolean = code == 408 || code == 429 || code in 500..599

/**
 * [awaitResponse] with bounded retries and a short linear backoff. A Jellyfin server on a
 * flaky link (or restarting) answers 5xx/429 for a moment; retrying beats showing the user
 * an error page for a hiccup. Only GET-style idempotent work should use this.
 */
internal suspend fun Call.awaitResponseRetrying(
  maxAttempts: Int = 3,
  baseDelayMs: Long = 250,
): Response {
  var attempt = 0
  while (true) {
    attempt++
    try {
      val response = awaitResponse()
      if (!isTransientStatus(response.code) || attempt >= maxAttempts) return response
      response.close()
    } catch (error: IOException) {
      if (attempt >= maxAttempts) throw error
    }
    delay(baseDelayMs * attempt)
  }
}
