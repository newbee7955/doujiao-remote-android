package com.doujiao.remote.account

import org.junit.Assert.*
import org.junit.Test

class LeaseGuardTest {
    private var elapsed = 100L
    private var wall = 1_000_000L
    private var closed = 0
    private var shown = 0
    private val jobs = mutableListOf<Pair<Long, () -> Unit>>()
    private val callbacks = mutableListOf<(LeaseStatus?) -> Unit>()
    private val grant = AccountGrant("grant1", "phone-full-key", "pc-full-key", "control")
    private fun status() = LeaseStatus(grant.id, grant.controllerKey, grant.targetKey, "view", "s_one", wall + 60_000)
    private fun guard() = LeaseGuard(grant, "s_one", "view", { wall }, { elapsed },
        { delay, job ->
            val entry = elapsed + delay to job
            jobs.add(entry)
            val cancel: () -> Unit = { jobs.remove(entry) }; cancel
        }, { callbacks.add(it) }, { closed++ }, { shown++ })
    private fun advance(delta: Long) {
        elapsed += delta; wall += delta
        var job = jobs.firstOrNull { it.first <= elapsed }
        while (job != null) {
            jobs.remove(job); job.second()
            job = jobs.firstOrNull { it.first <= elapsed }
        }
    }
    @Test fun stalledHttpCannotExtendTheIndependentMonotonicDeadline() {
        val guard = guard()
        guard.start(status())
        assertTrue(guard.allowsMedia)
        advance(8_000)
        assertTrue(callbacks.isNotEmpty())
        wall -= 300_000
        advance(22_000)
        callbacks.single()(status())
        assertFalse(guard.allowsMedia)
        assertEquals(1, closed)
    }

    @Test fun waitingForDesktopAndLosingAnEstablishedLeaseHaveDifferentMessages() {
        for (failure in LeaseFailure.entries) {
            assertFalse(failure.message(true).contains("已撤销"))
            assertFalse(failure.message(false).contains("已撤销"))
        }
        assertTrue(LeaseFailure.Deadline.message(true).contains("电脑未应答"))
        assertTrue(LeaseFailure.CheckUnavailable.message(false).contains("重新验证"))
        assertTrue(LeaseFailure.BindingChanged.message(false).contains("不匹配"))
    }
    @Test fun aDelayedReplyCannotAddItsTransitTimeToTheLocalAllowance() {
        val guard = guard()
        guard.start(status())
        advance(7_000) // Periodic verification starts here.
        val reply = status()
        advance(14_000) // Response is delayed; the wall clock also moved backwards.
        wall -= 600_000
        callbacks.first()(reply)
        advance(12_000)
        assertFalse(guard.allowsMedia)
        assertEquals(1,closed)
    }

    @Test fun backgroundSessionStaysAliveButResumeRequiresFreshValidation() {
        val guard = guard()
        guard.start(status())
        guard.background()
        assertFalse(guard.allowsMedia)
        advance(8_000)
        guard.foreground()
        callbacks.first()(status())
        assertFalse(guard.allowsMedia)
        callbacks.last()(status())
        assertTrue(guard.allowsMedia)
        assertEquals(0, closed)
        guard.background()
        guard.foreground()
        callbacks.last()(status().copy(targetKey = "different-key"))
        assertFalse(guard.allowsMedia)
        assertEquals(1, closed)
    }
    @Test fun expiryDuringSleepCannotBeRenewedOnWakeAndRevokedChecksFailClosed() {
        val guard = guard()
        guard.start(status()); guard.background()
        elapsed += 31_000
        guard.foreground()
        assertEquals(1, closed)
        assertFalse(guard.allowsMedia)
        val second = guard()
        second.start(status()); advance(8_000); callbacks.last()(null)
        assertFalse(second.allowsMedia)
        assertEquals(2, closed)
    }
    @Test fun viewOnlyGrantNeverRequestsControlAndBothFullKeysMustMatch() {
        val onlyView = grant.copy(permission = "view")
        assertTrue(onlyView.allows(grant.controllerKey,grant.targetKey,"view"))
        assertFalse(onlyView.allows(grant.controllerKey,grant.targetKey,"control"))
        assertFalse(grant.allows("another-phone",grant.targetKey,"view"))
        assertFalse(grant.allows(grant.controllerKey,"another-pc","view"))
    }
    @Test fun leaseCreationValidationAndEndUseSessionBoundBearerRequests() {
        val sent = mutableListOf<Pair<String,String>>()
        val server = LoopbackServer { _, path, auth, raw ->
            assertEquals("Bearer test",auth)
            sent += path.substringAfter("/v1/account/") to raw
            val details = """{"grantId":"grant1","controllerKey":"phone","targetKey":"pc","permission":"view"}"""
            HttpReply(200,when {
                path.endsWith("/grants") -> """{"grants":[$details]}"""
                path.endsWith("/leases") -> """{"leaseId":"opaque","expiresAt":1001}"""
                path.endsWith("/check") -> details.dropLast(1) + ""","sessionId":"s_one","expiresAt":1001}"""
                else -> "{}"
            })
        }
        try {
            val api = AccountApi("ws://127.0.0.1:${server.port}/signal",true)
            val g = api.grants("test").single()
            val l = api.openLease("test",g.id,"s_one","view")
            val status = api.checkLease("test",l.id,"s_one")
            assertEquals("s_one",status.sessionId)
            api.endLease("test",l.id)
            assertEquals(listOf("grants","leases","leases/check","leases/end"),sent.map { it.first })
            assertTrue(sent[1].second.contains("s_one"))
            assertTrue(sent[2].second.contains("opaque"))
        } finally { server.close() }
    }
}
