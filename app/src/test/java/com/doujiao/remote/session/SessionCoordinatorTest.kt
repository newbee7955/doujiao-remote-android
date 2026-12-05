package com.doujiao.remote.session

import com.google.gson.JsonObject
import org.junit.Assert.*
import org.junit.Test

class SessionCoordinatorTest {
    @Test fun retiredOrUnverifiedTrustedRequestCannotResend() {
        val callbacks = mutableListOf<() -> Unit>()
        var valid = true
        val sent = mutableListOf<String>()
        val s = SessionCoordinator({ kind, _, body -> if (kind == "session-request") sent += body["sessionId"].asString },
            { delay, cb -> if (delay < 45_000L) callbacks += cb; {} }, { _, _ -> }, {}, canRetryTrusted = { valid })
        s.request("123456789","987654321","",true,"old","lease1")
        assertEquals(2, callbacks.size)
        s.end("exit")
        s.request("123456789","987654321","",true,"new","lease2")
        callbacks.take(2).forEach { it() }
        valid = false
        callbacks.drop(2).forEach { it() }
        assertEquals(listOf("old","new"),sent)
        assertEquals("new",s.active?.id)
    }
    @Test fun trustedRequestLostDuringReconnectCanBeRetriedOnlyWhileStillWaitingForThatSession() {
        val tasks = mutableListOf<Pair<Long, () -> Unit>>()
        val requests = mutableListOf<JsonObject>()
        val s = SessionCoordinator({ kind, _, p -> if (kind == "session-request") requests.add(p.deepCopy()) },
            { delay, cb -> tasks.add(delay to cb); { tasks.remove(delay to cb); Unit } }, { _, _ -> }, {}, canRetryTrusted = { true })
        s.request("123456789", "987654321", "", true, "first", "lease-one")
        s.end("finished")
        s.request("123456789", "987654321", "", true, "second", "lease-two")
        s.receive("session-response", "987654321", JsonObject().apply {
            addProperty("sessionId","second");addProperty("accepted",false)
            addProperty("reason","peer-finishing");addProperty("accountLeaseId","lease-two")
        })
        val retry = tasks.firstOrNull { it.first in 1..10_000 }?.second
        assertNotNull("No re-send before the trusted handshake deadline", retry)
        retry!!.invoke()
        assertEquals(listOf("first","second","second"), requests.map { it["sessionId"].asString })
        assertEquals("lease-two", requests.last()["accountLeaseId"].asString)
        assertEquals(requests[1]["permission"], requests.last()["permission"])
        s.receive("session-response", "987654321", JsonObject().apply {
            addProperty("sessionId","second");addProperty("accepted",true)
            addProperty("permission","control");addProperty("accountLeaseId","lease-two")
        })
        retry()
        assertEquals(3,requests.size)
    }
    private val peer = "987 654 321"
    private val local = "123 456 789"
    private val outgoing = mutableListOf<Pair<String,JsonObject>>()
    private val grants = mutableListOf<Boolean>()
    private val ends = mutableListOf<String>()
    private val mediaEvents = mutableListOf<String>()
    private val order = mutableListOf<String>()
    private var timeout: () -> Unit = {}
    private val session = SessionCoordinator(
        send = { type, to, body -> assertEquals(peer, to); outgoing += type to body; order += type },
        schedule = { delay, task ->
            assertEquals(45_000L, delay)
            timeout = task
            val cancel: () -> Unit = { timeout = {} }
            cancel
        },
        approved = { _, control -> grants += control },
        ended = { ends += it; order += "closed" },
        media = { type, _ -> mediaEvents += type },
        beforeEnd = { order += "release" }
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

    @Test fun leaseIdentifierIsAttachedOnlyToTheChosenSession() {
        session.request(local,peer,"",false,"s_reserved","lease1")
        val req = outgoing.single().second
        assertEquals("s_reserved",req["sessionId"].asString)
        assertEquals("lease1",req["accountLeaseId"].asString)
        session.end("end")
        request()
        assertFalse(outgoing.last().second.has("accountLeaseId"))
    }

    @Test fun trustedAcceptanceMustEchoTheSameLeaseAndRequestedPermission() {
        fun attempt(echo: String?, permission: String) {
            session.request(local,peer,"",false,"s_reserved","lease1")
            session.receive("session-response",peer,JsonObject().apply {
                addProperty("sessionId","s_reserved"); addProperty("permission",permission); addProperty("accepted",true)
                if (echo != null) addProperty("accountLeaseId",echo)
            })
        }
        attempt(null,"view")
        assertNull(session.active)
        attempt("old-lease","view")
        assertNull(session.active)
        attempt("lease1","control")
        assertNull(session.active)
        assertTrue(grants.isEmpty())
        attempt("lease1","view")
        assertNotNull(session.active)
        assertEquals(listOf(false),grants)
    }

    @Test fun displayOnlyKnownDesktopDisconnectReasons() {
        for (reason in listOf("local-override", "input-helper-unavailable", "arbitrary remote text")) {
            val grant = request()
            session.receive("session-response", peer, grant)
            session.receive("disconnect", peer, grant.apply { addProperty("reason", reason) })
        }
        assertTrue(ends.first().contains("本地"))
        assertTrue(ends[1].contains("输入"))
        assertEquals("电脑已断开连接", ends.last())
    }

    @Test fun backgroundCancelsOnlyPendingRequestsAndHonorsDesktopDisconnect() {
        val pending = request()
        session.onBackground()
        session.receive("session-response", peer, pending)
        assertNull(session.active)
        assertTrue(grants.isEmpty())
        val approved = request()
        session.receive("session-response", peer, approved)
        val same = session.active
        session.onBackground()
        session.onBackground()
        assertNotNull(same)
        assertSame(same, session.active)
        assertEquals(listOf("session-request", "disconnect", "session-request"), outgoing.map { it.first })
        session.receive("disconnect", peer, approved)
        assertNull(session.active)
        assertEquals(2, ends.size)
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

    @Test fun aBusyComputerAndAnUnavailableTrustGrantHaveDistinctReplies() {
        for (reason in listOf("peer-busy","trusted-unavailable")) {
            session.request(local,peer,"",true,"s_test",if(reason=="peer-busy") null else "lease")
            session.receive("session-response",peer,JsonObject().apply {
                addProperty("sessionId","s_test"); addProperty("accepted",false); addProperty("reason",reason)
            })
        }
        assertTrue(ends[0].contains("忙"));assertTrue(ends[1].contains("免确认"));assertTrue(grants.isEmpty())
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

    @Test fun releasePrecedesDisconnectAndRunsExactlyOnce() {
        val reply = request()
        session.receive("session-response", peer, reply)
        session.end("background")
        session.end("late close")
        assertEquals(listOf("session-request", "release", "disconnect", "closed"), order)
    }

    @Test fun mediaOnlyDuringApprovedSessionAndNeverAcrossReconnects() {
        val first = request()
        session.receive("answer", peer, first)
        session.receive("session-response", peer, first)
        session.receive("ice-candidate", peer, first)
        session.receive("disconnect", peer, first)
        session.receive("answer", peer, first)
        val second = request()
        session.receive("session-response", peer, second)
        session.receive("answer", peer, first)
        session.receive("disconnect", peer, first)
        session.receive("answer", peer, second)
        assertEquals(listOf("ice-candidate", "answer"), mediaEvents)
        assertEquals(second["sessionId"].asString, session.active?.id)
    }

    @Test fun peerOfflineEndsOnlyMatchingRequest() {
        val payload = request().apply { addProperty("code", "PEER_OFFLINE") }
        session.receive("error", local, payload)
        assertNotNull(session.active)
        session.receive("error", peer, payload)
        assertNull(session.active)
        assertEquals(listOf("session-request", "closed"), order)
    }
}
