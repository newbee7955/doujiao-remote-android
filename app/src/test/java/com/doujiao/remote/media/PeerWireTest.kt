package com.doujiao.remote.media

import com.doujiao.remote.signal.TurnConfig
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.webrtc.IceCandidate
import org.webrtc.RTCStats

class PeerWireTest {
    @Test fun onlyExplicitImeAndTypedClickFeedbackAreAccepted() {
        val old = """{"kind":"control","action":"display","displayId":"42"}"""
        assertFalse((PeerWire.notice(old) as PeerNotice.Display).imeText)
        val hint = """{"kind":"control","action":"keyboard-focus","displayId":"42","seq":3,"editable":true}"""
        val focus = PeerWire.notice(hint) as PeerNotice.Focus
        assertTrue(focus.editable)
        assertEquals(3L, focus.seq)
        assertNull(PeerWire.notice(hint.replace("true", "\"true\"")))
        assertNull(PeerWire.notice(hint.replace(":3", ":-1")))
        assertNull(PeerWire.notice(hint.replace("42", "invalid")))
    }
    private fun json(raw: String) = JsonParser.parseString(raw).asJsonObject

    @Test fun directFirstThenExactlyOneGenerationWithTurn() {
        val turn = TurnConfig(listOf("turn:example.net:3478?transport=udp"), "demo", "fake")
        val attempt = IceAttempt(relayOnly = false)
        assertEquals(listOf("stun:example.net:3478"), attempt.configuration(turn).iceServers.flatMap { it.urls })
        assertEquals("direct", attempt.phase)
        val old = PeerWire.candidate(IceCandidate("0", 0, "candidate:1"), attempt)
        assertTrue(attempt.fallback(turn))
        assertFalse(attempt.fallback(turn))
        assertEquals(1, attempt.generation)
        assertTrue(attempt.configuration(turn).iceServers.any { it.urls.any { url -> url.startsWith("turn:") } })
        assertNull(PeerWire.readCandidate(old, attempt))
        assertNull(PeerWire.answer(json("""{"iceGeneration":0,"sdp":{"type":"answer","sdp":"late"}}"""), attempt))
        val offer = PeerWire.offer("sdp", attempt)
        assertEquals("relay-fallback", offer["icePhase"].asString)
        assertEquals(1, offer["iceGeneration"].asInt)
        assertEquals("v=0", PeerWire.answer(json("""{"iceGeneration":1,"sdp":{"type":"answer","sdp":"v=0"}}"""), attempt))
        assertFalse(IceAttempt(false).fallback(null))
        assertFalse(IceAttempt(true).fallback(turn))
    }

    @Test fun desktopOfferAndTrickleEnvelopes() {
        val offer = PeerWire.offer("v=0\r\n")
        assertEquals(json("""{"iceGeneration":0,"icePhase":"direct","sdp":{"type":"offer","sdp":"v=0\r\n"}}"""), offer)
        val ice = IceCandidate("0", 0, "candidate:1 1 UDP 1 192.0.2.1 12345 typ host")
        assertEquals(ice, PeerWire.readCandidate(PeerWire.candidate(ice)))
        val end = PeerWire.candidate(null)
        assertEquals(json("""{"iceGeneration":0,"icePhase":"direct","candidate":null}"""), end)
        assertNull(PeerWire.readCandidate(end))
        assertTrue(PeerWire.endOfCandidates(end, IceAttempt(false)))
        assertFalse(PeerWire.endOfCandidates(json("{}"), IceAttempt(false)))
        assertFalse(PeerWire.endOfCandidates(json("""{"iceGeneration":1,"candidate":null}"""), IceAttempt(false)))
    }

    @Test fun onlyOurGenerationAndAnswerAreAccepted() {
        val payload = json("""{"sdp":{"type":"answer","sdp":"v=0"}}""")
        assertEquals("v=0", PeerWire.answer(payload))
        payload.addProperty("iceGeneration", 1)
        assertNull(PeerWire.answer(payload))
        payload.addProperty("iceGeneration", "0")
        assertNull(PeerWire.answer(payload))
        assertNull(PeerWire.answer(PeerWire.offer("v=0")))
        assertNull(PeerWire.answer(json("""{"sdp":false}""")))
        assertNull(PeerWire.readCandidate(json("""{"candidate":{"candidate":"bad","sdpMLineIndex":-1}}""")))
    }

    @Test fun earlyIceWaitsForSetRemoteDescriptionSuccess() {
        val received = mutableListOf<IceCandidate>()
        val pending = RemoteIce { received.add(it) }
        val ice = IceCandidate("0", 0, "candidate:1")
        pending.add(ice)
        assertEquals(emptyList<IceCandidate>(), received)
        pending.descriptionSet()
        pending.descriptionSet()
        assertEquals(listOf(ice), received)
        pending.add(IceCandidate("1", 1, "candidate:2"))
        assertEquals(2, received.size)
    }

    @Test fun onlyExplicitDisplayControlMessageSuppliesScreenId() {
        assertEquals("-123", PeerWire.display("""{"kind":"control","action":"display","displayId":"-123"}"""))
        assertNull(PeerWire.display("""{"kind":"control","action":"display","displayId":123}"""))
        assertNull(PeerWire.display("""{"kind":"control","action":"media-stats","displayId":"5"}"""))
        assertNull(PeerWire.display("""{"kind":"control","action":"display","displayId":"1.5"}"""))
        assertNull(PeerWire.display("""{"kind":"control","action":"display","displayId":"1234567890123456"}"""))
        assertNull(PeerWire.display("oops"))
    }

    @Test fun onlyDeploymentUdpTurnEndpointsAreAlsoUsedForStun() {
        val config = TurnConfig(
            listOf("TURN:relay.example:3478?transport=UDP", "turns:secure.example:443", "turn:stream.example?transport=tcp"),
            "test-user", "test-password"
        )
        val servers = iceConfiguration(config).iceServers
        assertEquals(listOf("stun:relay.example:3478"), servers.first().urls)
        assertEquals("", servers.first().username)
        assertEquals(config.urls.map { it.lowercase() }, servers.last().urls)
        assertEquals(config.username, servers.last().username)
        assertEquals(config.credential, servers.last().password)
        assertEquals(0, iceConfiguration(null).iceServers.size)
    }

    @Test fun routeUsesSelectedPairAndChecksBothCandidates() {
        fun stat(id: String, type: String, vararg values: Pair<String, Any>) = RTCStats(1L, type, id, mapOf(*values))
        val reports = listOf(
            stat("t", "transport", "selectedCandidatePairId" to "chosen"),
            stat("unused", "candidate-pair", "state" to "succeeded", "nominated" to true),
            stat("chosen", "candidate-pair", "localCandidateId" to "l", "remoteCandidateId" to "r",
                "currentRoundTripTime" to 0.023),
            stat("video", "inbound-rtp", "kind" to "video", "framesPerSecond" to 29.9),
            stat("l", "local-candidate", "candidateType" to "host"),
            stat("r", "remote-candidate", "candidateType" to "relay")
        ).associateBy { it.id }.toMutableMap()
        assertEquals("TURN 中继", PeerWire.route(reports))
        assertEquals("TURN 中继 · 23 ms · 30 fps · 手机 host / 电脑 relay", PeerWire.summary(reports))
        reports["r"] = stat("r", "remote-candidate", "candidateType" to "host")
        assertEquals("P2P 直连", PeerWire.route(reports))
        assertTrue(PeerWire.summary(reports)!!.endsWith("手机 host / 电脑 host"))
        reports["l"] = stat("l", "local-candidate", "candidateType" to "srflx")
        assertEquals("P2P 直连", PeerWire.route(reports))
        reports.remove("t")
        assertNull(PeerWire.route(reports))
        assertNull(PeerWire.summary(reports))
    }

    @Test fun testRelayPolicyNeverChangesDefault() {
        assertEquals(org.webrtc.PeerConnection.IceTransportsType.RELAY,
            iceConfiguration(null, true).iceTransportsType)
        assertEquals(org.webrtc.PeerConnection.IceTransportsType.ALL,
            iceConfiguration(null, false).iceTransportsType)
    }

    @Test fun videoProfileControlRoundTripAndValidation() {
        assertEquals(VideoProfile.P1080, VideoProfile.fromId(null))
        assertEquals(VideoProfile.P1080, VideoProfile.fromId("unknown"))
        assertEquals(VideoProfile.Native, VideoProfile.fromId("native"))
        assertEquals(VideoProfile.P720, VideoProfile.fromId("720p"))
        assertEquals(VideoProfile.P540, VideoProfile.fromId("540p"))
        assertEquals(60, VideoProfile.normalizeFps(120))
        assertEquals(30, VideoProfile.normalizeFps(30))
        assertEquals(15, VideoProfile.normalizeFps(15))

        val req = json(PeerWire.setProfile(7, VideoProfile.P720, 30))
        assertEquals("control", req["kind"].asString)
        assertEquals("set-profile", req["action"].asString)
        assertEquals(7, req["requestId"].asInt)
        assertEquals("720p", req["profileId"].asString)
        assertEquals(30, req["targetFps"].asInt)

        val ack = PeerWire.profileResult(
            """{"kind":"control","action":"profile-result","requestId":7,"profileId":"720p","targetFps":30,"status":"applied"}"""
        )
        assertEquals(ProfileAck(7, "720p", 30, "applied"), ack)
        assertNull(PeerWire.profileResult("""{"kind":"control","action":"profile-result","requestId":0,"profileId":"720p","targetFps":30,"status":"applied"}"""))
        assertNull(PeerWire.profileResult("""{"kind":"control","action":"profile-result","requestId":7,"profileId":"4k","targetFps":30,"status":"applied"}"""))
        assertNull(PeerWire.profileResult("""{"kind":"control","action":"profile-result","requestId":7,"profileId":"720p","targetFps":24,"status":"applied"}"""))
        assertNull(PeerWire.profileResult("""{"kind":"control","action":"profile-result","requestId":7,"profileId":"720p","targetFps":30,"status":"unknown"}"""))
    }
}
