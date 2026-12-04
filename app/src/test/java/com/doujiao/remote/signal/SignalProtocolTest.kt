package com.doujiao.remote.signal

import com.doujiao.remote.identity.DeviceIdentity
import com.doujiao.remote.wire.WireCodec
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class SignalProtocolTest : SignalClient.Listener {
    private val me = DeviceIdentity.generate()
    private val peer = DeviceIdentity.generate()
    private val sent = mutableListOf<JsonObject>()
    private val received = mutableListOf<Triple<String, String, JsonObject>>()
    private val registrations = mutableListOf<String>()
    private val turns = mutableListOf<TurnConfig>()
    private val failures = mutableListOf<String>()
    private val protocol = SignalProtocol(me, this) { sent.add(JsonParser.parseString(it).asJsonObject) }
    private val now = 1_700_000_000_000L
    private val challenge = "a".repeat(64)
    override fun onRegistered(code: String, turn: TurnConfig?) {
        registrations += code
        if (turn != null) turns += turn
    }
    override fun onSignal(type: String, from: String, payload: JsonObject) {
        received += Triple(type, from, payload)
    }
    override fun onTurn(turn: TurnConfig) { turns += turn }
    override fun onFailure(reason: String) { failures += reason }

    private fun server(type: String, body: String, target: String = me.code) {
        val message = JsonObject().apply {
            addProperty("v", 1)
            addProperty("type", type)
            addProperty("from", "server")
            if (type != "challenge") addProperty("to", target)
            addProperty("timestamp", now)
            add("payload", JsonParser.parseString(body))
        }
        protocol.receive(message.toString(), now)
    }
    private fun register() {
        server("challenge", """{"challenge":"$challenge"}""")
        server("registered", """{"deviceCode":"${me.code}"}""")
    }

    @Test fun challengeIsSingleUseAndRegistrationIsBoundToIdentity() {
        server("registered", """{"deviceCode":"${me.code}"}""")
        server("challenge", """{"challenge":"bad"}""")
        assertTrue(sent.isEmpty())
        assertTrue(registrations.isEmpty())
        server("challenge", """{"challenge":"$challenge"}""")
        server("challenge", """{"challenge":"$challenge"}""")
        val register = sent.single()
        assertEquals("register", register["type"].asString)
        assertEquals(me.publicKey, register.getAsJsonObject("payload")["publicKey"].asString)
        assertTrue(DeviceIdentity.verify(me.publicKey, WireCodec.registrationMessage(me.code, now, challenge), register["sig"].asString))
        server("registered", """{"deviceCode":"${peer.code}"}""")
        server("registered", """{"deviceCode":"${me.code}"}""", peer.code)
        assertTrue(registrations.isEmpty())
        server("registered", """{"deviceCode":"${me.code}"}""")
        assertEquals(listOf(me.code), registrations)
    }

    private fun signed(at: Long = now, from: String = peer.code, to: String = me.code) =
        JsonObject().apply {
            addProperty("v", 1)
            addProperty("type", "session-response")
            addProperty("from", from)
            addProperty("to", to)
            addProperty("timestamp", at)
            add("payload", JsonParser.parseString("""{"sessionId":"s_test","accepted":true}"""))
            addProperty("publicKey", peer.publicKey)
            addProperty("sig", peer.sign(WireCodec.peerMessage(this)))
        }

    @Test fun dropsUnregisteredForgedExpiredAndReplayedMessages() {
        val valid = signed().toString()
        protocol.receive(valid, now)
        register()
        val modified = signed().apply { getAsJsonObject("payload").addProperty("permission", "control") }
        val wrongFrom = DeviceIdentity.generate().code
        for (bad in listOf(signed(now - 60_001), signed(now + 60_001), signed(from = wrongFrom),
            signed(to = peer.code), modified, signed().apply { remove("sig") },
            signed().apply { addProperty("timestamp", now.toString()) })) {
            protocol.receive(bad.toString(), now)
        }
        protocol.receive("not-json", now)
        assertTrue(received.isEmpty())
        protocol.receive(valid, now)
        protocol.receive(valid, now)
        assertEquals("session-response", received.single().first)
        assertEquals(peer.code, received.single().second)
    }

    @Test fun accountRequestRequiresThePublicKeyFromItsDeviceListing() {
        register()
        protocol.expectPeer(peer.code, DeviceIdentity.generate().publicKey)
        protocol.receive(signed().toString(), now)
        assertTrue(received.isEmpty())
        protocol.expectPeer(peer.code, peer.publicKey)
        protocol.receive(signed().toString(), now)
        assertEquals(1, received.size)
    }

    private val revoked = mutableListOf<Pair<String,String>>()
    override fun onLeaseRevoked(leaseId: String, sessionId: String) { revoked += leaseId to sessionId }
    @Test fun serverRevocationIsDeliveredOnlyAfterRegistrationAndForThisPhone() {
        val body = """{"leaseId":"lease_token","sessionId":"s_one"}"""
        server("account-lease-revoked", body)
        register()
        server("account-lease-revoked", body, peer.code)
        server("account-lease-revoked", """{"leaseId":"one"}""")
        assertTrue(revoked.isEmpty())
        server("account-lease-revoked", body)
        assertEquals(listOf("lease_token" to "s_one"),revoked)
    }

    @Test fun outboundOnlyAfterRegistrationAndNeverToSelf() {
        protocol.send("session-request", peer.code, JsonObject(), now)
        assertTrue(sent.isEmpty())
        register()
        protocol.send("session-request", me.code, JsonObject(), now)
        protocol.send("session-request", peer.code.replace(" ", ""), JsonObject(), now)
        assertEquals(2, sent.size)
        val message = sent.last()
        assertEquals(peer.code, message["to"].asString)
        assertTrue(DeviceIdentity.verify(me.publicKey, WireCodec.peerMessage(message), message["sig"].asString))
    }

    @Test fun turnRefreshDoesNotTriggerAnotherRegistrationAndRejectsInvalidUrls() {
        server("challenge", """{"challenge":"$challenge"}""")
        fun turn(url: String, expires: Long) = server("registered",
            """{"deviceCode":"${me.code}","turn":{"username":"$expires:test","credential":"fixture","urls":["$url"]}}""")
        turn("turn:example.org:3478?transport=udp", now / 1000 + 75)
        assertEquals(1, turns.size)
        protocol.heartbeat(now + 25_000)
        assertEquals(listOf("register", "ping", "turn-refresh"), sent.map { it["type"].asString })
        turn("https://example.org", now / 1000 + 300)
        turn("turns:example.org", now / 1000 - 1)
        assertEquals(1, turns.size)
        turn("turns:example.org", now / 1000 + 300)
        assertEquals(2, turns.size)
        assertEquals(1, registrations.size)
        assertFalse(turns.last().toString().contains("fixture"))
    }

    @Test fun scopesOfflineToPeerAndSessionAndNeverForwardsServerText() {
        register()
        val offline = """{"code":"PEER_OFFLINE","peerDeviceCode":"${peer.code}","sessionId":"s_test","message":"private"}"""
        server("error", offline, peer.code)
        assertTrue(received.isEmpty())
        server("error", offline)
        val (type, from, payload) = received.single()
        assertEquals("error", type)
        assertEquals(peer.code, from)
        assertEquals("s_test", payload["sessionId"].asString)
        assertFalse(payload.has("message"))
        server("error", """{"code":"IDENTITY_MISMATCH","message":"private"}""")
        assertFalse(failures.single().contains("private"))
    }
}
