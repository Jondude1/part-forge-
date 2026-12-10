package com.jondude.partforge

import com.jondude.partforge.coach.BrainErrors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrainErrorsTest {
    private fun nexus(code: Int?, body: String = "", ex: String = "HttpError", msg: String = "") =
        BrainErrors.explain("Nexus", code, body, ex, msg).plain
    private fun claude(code: Int?, body: String = "", ex: String = "HttpError", msg: String = "") =
        BrainErrors.explain("Claude", code, body, ex, msg).plain

    @Test fun jonsPhotoReadsAsPlainWords() {
        val n = BrainErrors.explain("Nexus", 502, """{"detail":"hermes unreachable: TimeoutError"}""", "HttpError", "")
        val c = BrainErrors.explain("Claude", 400,
            """{"type":"error","error":{"type":"invalid_request_error","message":"Your credit balance is too low to access the Anthropic API."}}""", "HttpError", "")
        assertEquals("Nexus is up, but Hermes on it ran out of time before it answered.", n.plain)
        assertEquals("Your Claude API account is out of credit. Add credit in the Claude Console under Billing.", c.plain)
        val e = BrainErrors.summary(listOf(n, c), claudeSetUp = true, nexusSetUp = true)
        assertFalse(e.message!!.contains("{"))
        assertTrue(e.message!!.startsWith("The coach couldn't get an answer."))
        assertTrue(e.details.contains("HTTP 502") && e.details.contains("credit balance"))
    }

    @Test fun nexusCases() {
        assertEquals("Nexus is up, but Hermes on it isn't answering.", nexus(502, """{"detail":"Hermes isn't installed on this node."}"""))
        assertEquals("Nexus is up, but Hermes on it ran out of time before it answered.", nexus(502, """{"detail":"Hermes didn't answer in time."}"""))
        assertTrue(nexus(401).contains("Nexus token"))
        assertTrue(nexus(404).contains("ATLAS on Nexus may need updating"))
        assertEquals("Nexus had a problem answering (error 500).", nexus(500, "oops"))
        assertTrue(nexus(null, ex = "ConnectException", msg = "Failed to connect").contains("Tailscale"))
        assertTrue(nexus(null, ex = "SocketTimeoutException", msg = "failed to connect to /100.65.202.81 (port 8765) after 10000ms").contains("Tailscale"))
        assertEquals("Nexus didn't answer within 5 minutes.", nexus(null, ex = "SocketTimeoutException", msg = "timeout"))
    }

    @Test fun claudeCases() {
        assertTrue(claude(401, """{"error":{"type":"authentication_error"}}""").contains("API key"))
        assertTrue(claude(404, """{"error":{"type":"not_found_error","message":"model: x"}}""").contains("model"))
        assertTrue(claude(429).contains("Wait a minute"))
        assertTrue(claude(529, """{"error":{"type":"overloaded_error"}}""").contains("overloaded"))
        assertTrue(claude(500).contains("error 500"))
        assertTrue(claude(null, ex = "UnknownHostException", msg = "api.anthropic.com").contains("internet"))
        assertEquals("Claude declined this request", claude(null, ex = "IllegalStateException", msg = "Claude declined this request"))
    }

    @Test fun fallbackHints() {
        val n = BrainErrors.explain("Nexus", 502, "hermes unreachable", "HttpError", "")
        val e = BrainErrors.summary(listOf(n), claudeSetUp = false, nexusSetUp = true)
        assertTrue(e.message!!.contains("no Claude API key"))
        assertFalse(e.message!!.contains("•"))
    }

    @Test fun waitLabelTicksAfterAWhile() {
        assertEquals("Thinking", BrainErrors.waitLabel("Thinking", 5, "Nexus"))
        assertEquals("Thinking, 1:05. Waiting on Nexus, which can take up to 5 minutes", BrainErrors.waitLabel("Thinking", 65, "Nexus"))
        assertTrue(BrainErrors.waitLabel("Thinking", 20, "").contains("the AI"))
        assertEquals(300_000, BrainErrors.WAIT_MS)
    }
}
