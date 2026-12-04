package com.doujiao.remote.account

import com.doujiao.remote.identity.DeviceIdentity
import com.doujiao.remote.session.SessionCoordinator
import com.doujiao.remote.signal.SignalClient
import com.doujiao.remote.signal.SignalProtocol
import com.doujiao.remote.signal.TurnConfig
import com.google.gson.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Launched by the Windows repository's android-interop.test.mjs against its disposable loopback account service. */
class AndroidAccountInteropTest {
    @Test fun manualConsentAndTrustedPermissionsReachTheWindowsSessionHandler() {
        val port = System.getenv("DOUJIAO_INTEROP_PORT")?.toIntOrNull()
        assumeTrue(port != null && port in 1..65535)
        val url = "ws://127.0.0.1:$port/v1/signal"
        val api = AccountApi(url, true)
        val phone = DeviceIdentity.generate()
        val token = api.login("interop@example.invalid", requireNotNull(System.getenv("DOUJIAO_INTEROP_PASSWORD"))).token
        api.bind(token, phone, "Android interop")
        val target = api.devices(token).single { it.name == "Windows interop" && it.availableComputer }
        val lock = Any()
        val registered = CountDownLatch(1)
        var otherRequest: String? = null
        val idleAgain = CountDownLatch(1)
        val revoked = LinkedBlockingQueue<Pair<String, String>>()
        val approved = LinkedBlockingQueue<Pair<com.doujiao.remote.session.Request, Boolean>>()
        val ended = LinkedBlockingQueue<String>()
        val failures = LinkedBlockingQueue<String>()
        val stack = OkHttpClient()
        val timer = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }
        val schedule: (Long, () -> Unit) -> () -> Unit = { ms, callback ->
            val task = timer.schedule({ synchronized(lock) { callback() } }, ms, TimeUnit.MILLISECONDS)
            val cancel: () -> Unit = { task.cancel(false) }
            cancel
        }
        val elapsed = { TimeUnit.NANOSECONDS.toMillis(System.nanoTime()) }
        lateinit var protocol: SignalProtocol
        val session = SessionCoordinator(
            { type, peer, body -> protocol.send(type, peer, body, System.currentTimeMillis()) }, schedule,
            { request, control -> approved.add(request to control) }, { ended.add(it) }
        )
        val listener = object : SignalClient.Listener {
            override fun onRegistered(code: String, turn: TurnConfig?) { registered.countDown() }
            override fun onSignal(type: String, from: String, payload: JsonObject) {
                if (type == "session-request") otherRequest = payload["sessionId"].asString
                if (type == "disconnect" && otherRequest == payload["sessionId"].asString) idleAgain.countDown()
                session.receive(type, from, payload)
            }
            override fun onFailure(reason: String) { failures.add(reason) }
            override fun onTurn(turn: TurnConfig) {}
            override fun onLeaseRevoked(leaseId: String, sessionId: String) {
                val active = session.active
                if (active?.accountLeaseId == leaseId && active.id == sessionId) session.end("revoked", false)
                revoked.add(leaseId to sessionId)
            }
        }
        val socket = stack.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                synchronized(lock) { protocol = SignalProtocol(phone, listener) { ws.send(it) } }
            }
            override fun onMessage(ws: WebSocket, text: String) {
                synchronized(lock) { protocol.receive(text, System.currentTimeMillis()) }
            }
        })
        var guard: LeaseGuard? = null
        fun sid() = "s_" + UUID.randomUUID()
        fun waitForGrant(permission: String): AccountGrant {
            val deadline = elapsed() + 10_000
            do {
                api.grants(token).find { it.permission == permission && it.allows(phone.publicKey, target.publicKey, permission) }
                    ?.let { return it }
                Thread.sleep(50)
            } while (elapsed() < deadline)
            error("explicit Windows $permission grant missing")
        }
        try {
            assertTrue("phone presence", registered.await(10, TimeUnit.SECONDS))
            // This is the same Android request code used by the manual connection form.
            synchronized(lock) { session.request(phone.code, target.deviceCode, "", false) }
            assertTrue("manual denial returned from Windows", ended.poll(10, TimeUnit.SECONDS)?.contains("未批准") == true)
            assertTrue(approved.isEmpty())
            val manual = sid()
            synchronized(lock) {
                session.request(phone.code, target.deviceCode, requireNotNull(System.getenv("DOUJIAO_INTEROP_PAIRING")), false, manual)
            }
            val paired = requireNotNull(approved.poll(10, TimeUnit.SECONDS)) { "paired response missing" }
            assertEquals(manual, paired.first.id)
            assertNull(paired.first.accountLeaseId)
            assertFalse(paired.second)
            synchronized(lock) { session.end("manual finished") }
            assertEquals("manual finished", ended.poll(1, TimeUnit.SECONDS))
            val view = waitForGrant("view")
            val escalation = runCatching { api.openLease(token, view.id, sid(), "control") }.exceptionOrNull()
            assertTrue("view grant cannot open a control lease", escalation is AccountFailure && escalation.status == 403)
            val busySession = sid()
            val busy = api.openLease(token, view.id, busySession, "view")
            synchronized(lock) {
                protocol.expectPeer(target.deviceCode, target.publicKey)
                session.request(phone.code, target.deviceCode, "", false, busySession, busy.id)
            }
            val refusal = ended.poll(5, TimeUnit.SECONDS)
            assertTrue("Windows must report busy before lease expiry (received: $refusal)", refusal?.contains("电脑正忙") == true)
            assertTrue(System.currentTimeMillis() < busy.expiresAt)
            assertTrue(approved.isEmpty())
            api.endLease(token, busy.id)
            assertEquals(busy.id to busySession, revoked.poll(5, TimeUnit.SECONDS))
            assertTrue("prior Windows session ended", idleAgain.await(5, TimeUnit.SECONDS))
            for (permission in listOf("view", "control")) {
                val grant = if (permission == "view") view else waitForGrant(permission)
                val control = permission == "control"
                val trusted = sid()
                val lease = api.openLease(token, grant.id, trusted, permission)
                val started = elapsed()
                val status = api.checkLease(token, lease.id, trusted)
                val gate = LeaseGuard(grant, trusted, permission, System::currentTimeMillis, elapsed, schedule,
                    { reply -> reply(runCatching { api.checkLease(token, lease.id, trusted) }.getOrNull()) },
                    { failures.add("lease expired before acceptance") }, {})
                guard = gate
                synchronized(lock) {
                    gate.start(status, started)
                    assertTrue(gate.allowsMedia)
                    protocol.expectPeer(target.deviceCode, target.publicKey)
                    session.request(phone.code, target.deviceCode, "", control, trusted, lease.id)
                }
                val trustedReply = requireNotNull(approved.poll(10, TimeUnit.SECONDS)) { "trusted $permission response missing" }
                assertEquals(trusted, trustedReply.first.id)
                assertEquals(lease.id, trustedReply.first.accountLeaseId)
                assertEquals(permission, trustedReply.first.permission)
                assertEquals(control, trustedReply.second)
                assertTrue("signed approval arrived within the original lease", System.currentTimeMillis() < lease.expiresAt)
                synchronized(lock) { assertTrue(gate.allowsMedia); gate.close() }
                assertTrue(failures.toString(), failures.isEmpty())
                // Revoking through account management must notify both signed sockets.
                api.revoke(token, grant.id)
                assertEquals(lease.id to trusted, revoked.poll(10, TimeUnit.SECONDS))
                val after = runCatching { api.checkLease(token, lease.id, trusted) }.exceptionOrNull()
                assertTrue(after is AccountFailure && after.status == 403)
            }
        } finally {
            synchronized(lock) { guard?.close() }
            socket.cancel()
            timer.shutdownNow()
            stack.dispatcher.executorService.shutdown()
            stack.connectionPool.evictAll()
            api.logout(token)
        }
    }
}
