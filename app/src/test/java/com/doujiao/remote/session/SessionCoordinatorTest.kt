package com.doujiao.remote.session

import com.google.gson.JsonObject
import org.junit.Assert.*
import org.junit.Test

class SessionCoordinatorTest {
    private val peer = "987 654 321"
    private val local = "123 456 789"
    private val outgoing = mutableListOf<Pair<String,JsonObject>>()
    private val grants = mutableListOf<Boolean>()
    private val ends = mutableListOf<String>()
    private var timeout: () -> Unit = {}
    private val session = SessionCoordinator(
        send = { type, to, body -> assertEquals(peer, to); outgoing += type to body },
        schedule = { delay, task ->
            assertEquals(45_000L, delay)
            timeout = task
            val cancel: () -> Unit = { timeout = {} }
            cancel
        },
        approved = { _, control -> grants += control }, ended = ends::add
    )

    private fun request(control: Boolean = true): JsonObject {
        session.request(local, peer, "678912", control)
        val body = outgoing.last().second
        assertFalse(body.has("safetyCode"))
        assertEquals(64, body["pairingProof"].asString.length)
        return JsonObject().apply {
            add("sessionId", body["sessionId"])
            addProperty("accepted", true)
            addProperty("permission", "control")
        }
    }

    @Test fun declineAndCancelIgnoreLateApproval() {
        val cancelled = request()
        session.end("cancel")
        session.receive("session-response", peer, cancelled)
        val denied = request().apply { addProperty("accepted", false) }
        session.receive("session-response", peer, denied)
        assertTrue(grants.isEmpty())
        assertEquals(2, ends.size)
        assertNull(session.active)
    }

    @Test fun oldTimeoutAndResponsesCannotAffectNewRequest() {
        val old = request()
        val deadline = timeout
        deadline()
        val current = request(false)
        deadline()
        session.receive("session-response", peer, old)
        session.receive("session-response", local, current)
        assertTrue(grants.isEmpty())
        session.receive("session-response", peer, current)
        session.receive("session-response", peer, current)
        assertEquals(listOf(false), grants)
        assertEquals(1, ends.size)
    }

    @Test fun exactlyOneGrantAndDisconnect() {
        val accepted = request().apply { addProperty("permission", "view") }
        session.receive("session-response", peer, accepted)
        timeout()
        session.end("end")
        session.end("repeat")
        assertEquals(listOf(false), grants)
        assertEquals(listOf("session-request", "disconnect"), outgoing.map { it.first })
    }

    @Test fun malformedResponseDoesNotApprove() {
        val malformed = request().apply { addProperty("accepted", "true") }
        session.receive("session-response", peer, malformed)
        assertTrue(grants.isEmpty())
        assertNull(session.active)
    }
}
