package app.infinity.mpvz.network

import org.junit.Assert.assertEquals
import org.junit.Test

class UserAgentSanitizerTest {
  @Test
  fun keepsPlainUserAgent() {
    assertEquals(
      "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36",
      UserAgentSanitizer.sanitize(
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36",
      ),
    )
  }

  @Test
  fun extractsUserAgentFromPastedHeaderBlock() {
    val raw =
      "User-Agent: Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 Chrome/159.0.0.0 Mobile Safari/537.36\r\n" +
        "Accept-Language: en-US\r\n" +
        "sec-ch-ua: \"Chromium\";v=\"159\""
    assertEquals(
      "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 Chrome/159.0.0.0 Mobile Safari/537.36",
      UserAgentSanitizer.sanitize(raw),
    )
  }

  @Test
  fun fallsBackToFirstLineAndStripsControlCharacters() {
    val raw = "\n  Mozilla/5.0\tTest\u0000  Build  \nAccept-Language: en-US\n"
    assertEquals("Mozilla/5.0 Test Build", UserAgentSanitizer.sanitize(raw))
  }

  @Test
  fun blankInputReturnsEmpty() {
    assertEquals("", UserAgentSanitizer.sanitize(null))
    assertEquals("", UserAgentSanitizer.sanitize("  \n\r\n "))
  }
}
