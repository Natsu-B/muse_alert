package dev.musealert.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SenderAuthenticationTest {
    private val ai = "muse@ai.example.com"

    /** Gmail が付ける形 (折り返しとコメントを含む)。 */
    private val gmail = """
        mx.google.com;
               dkim=pass header.i=@ai.example.com header.s=s1 header.b=AbCd;
               spf=pass (google.com: domain of muse@ai.example.com designates 192.0.2.1 as permitted sender) smtp.mailfrom=muse@ai.example.com;
               dmarc=pass (p=REJECT sp=REJECT dis=NONE) header.from=ai.example.com
    """.trimIndent()

    @Test
    fun `accepts dmarc or aligned dkim from the receiving server`() {
        assertTrue(SenderAuthentication.isAuthentic(gmail, ai))
        assertTrue(SenderAuthentication.isAuthentic("mx.google.com; dmarc=pass header.from=AI.example.com", "Muse@ai.example.com"))
        assertTrue(SenderAuthentication.isAuthentic("mx.google.com; dkim=pass (2048-bit key) header.d=ai.example.com", ai))
        assertTrue(SenderAuthentication.isAuthentic("mx.google.com; dkim=pass header.i=muse@ai.example.com", ai))
    }

    @Test
    fun `rejects failures and other domains`() {
        assertFalse(SenderAuthentication.isAuthentic(null, ai))
        assertFalse(SenderAuthentication.isAuthentic("mx.google.com; dkim=fail header.i=@ai.example.com; dmarc=fail header.from=ai.example.com", ai))
        // 送信者のドメインで署名されていても、From のドメインと違えば認めない。
        assertFalse(SenderAuthentication.isAuthentic("mx.google.com; dkim=pass header.i=@attacker.example; dmarc=fail header.from=ai.example.com", ai))
        assertFalse(SenderAuthentication.isAuthentic("mx.google.com; dkim=pass header.i=@sub.ai.example.com", ai))
        // SPF だけでは From を確かめられない。
        assertFalse(SenderAuthentication.isAuthentic("mx.google.com; spf=pass smtp.mailfrom=muse@ai.example.com", ai))
        assertFalse(SenderAuthentication.isAuthentic("mx.google.com; dmarc=pass header.from=ai.example.com", "not-an-address"))
    }

    @Test
    fun `rejects results written by someone other than the receiving server`() {
        assertFalse(SenderAuthentication.isAuthentic("evil.example; dmarc=pass header.from=ai.example.com", ai))
        assertFalse(SenderAuthentication.isAuthentic("mx.google.com.evil.example; dmarc=pass header.from=ai.example.com", ai))
    }
}
