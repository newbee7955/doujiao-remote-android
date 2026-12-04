package com.doujiao.remote.media

import androidx.test.platform.app.InstrumentationRegistry
import com.doujiao.remote.signal.TurnConfig
import com.google.gson.JsonObject
import org.junit.Assert.*
import org.junit.Test
import org.webrtc.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Both native peers belong to this test process. No signaling service, credentials or screen capture. */
class DirectIceInteropTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()
    private fun main(f: () -> Unit) = instrument.runOnMainSync(f)

    @Test fun lateHostCandidatesConnectWithoutRestartingIce() = negotiate(deliver = true)
    @Test fun missingHostCandidatesStillTriggerOneBoundedTurnFallback() = negotiate(deliver = false)

    private fun negotiate(deliver: Boolean) {
        val offers = LinkedBlockingQueue<JsonObject>()
        val phoneCandidates = LinkedBlockingQueue<IceCandidate>()
        val desktopCandidates = LinkedBlockingQueue<IceCandidate>()
        val route = CompletableFuture<String>()
        val turn = TurnConfig(listOf("turn:127.0.0.1:9?transport=udp"), "test", "test")
        val phone = RemotePeer(instrument.targetContext, turn, object : RemotePeer.Listener {
            override fun onLocalSignal(type: String, payload: JsonObject) {
                if (type == "offer") offers.add(payload)
                else PeerWire.readCandidate(payload)?.let(phoneCandidates::add)
            }
            override fun onRoute(value: String) {
                if (value.startsWith("P2P 直连") || value.startsWith("TURN 中继")) route.complete(value)
            }
            override fun onFailure(reason: String) { route.completeExceptionally(AssertionError(reason)) }
            override fun onVideoSize(width: Int, height: Int) {}
            override fun onReady() {}
            override fun onDetached() {}
            override fun onDisplay(id: String) {}
            override fun onImeSupport(supported: Boolean) {}
            override fun onKeyboardFocus(seq: Long, editable: Boolean) {}
        }, control = false)
        main { phone.start() }
        val egl = EglBase.create()
        val factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
        val answerer = requireNotNull(factory.createPeerConnection(iceConfiguration(null), object : PeerConnection.Observer {
            override fun onIceCandidate(ice: IceCandidate) { desktopCandidates.add(ice) }
            override fun onSignalingChange(state: PeerConnection.SignalingState) {}
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {}
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {}
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) {}
            override fun onAddStream(stream: MediaStream) {}
            override fun onRemoveStream(stream: MediaStream) {}
            override fun onDataChannel(channel: DataChannel) {}
            override fun onRenegotiationNeeded() {}
        }))
        val source = factory.createVideoSource(false)
        val track = factory.createVideoTrack("test-video", source)
        answerer.addTrack(track)
        try {
            val initial = requireNotNull(offers.poll(6, TimeUnit.SECONDS)) { "No initial offer" }
            assertEquals(0, initial["iceGeneration"].asInt)
            // Withhold both directions so peer-reflexive checks cannot find a route before release.
            fun withoutCandidates(sdp: String) = sdp.lineSequence()
                .filterNot { it.isEmpty() || it.startsWith("a=candidate:") || it == "a=end-of-candidates" }
                .joinToString("\r\n", postfix = "\r\n")
            val offer = SessionDescription(SessionDescription.Type.OFFER, withoutCandidates(initial["sdp"].asJsonObject["sdp"].asString))
            waitSdp { answerer.setRemoteDescription(it, offer) }
            val answer = requireNotNull(waitSdp { answerer.createAnswer(it, MediaConstraints()) })
            waitSdp { answerer.setLocalDescription(it, answer) }
            val payload = JsonObject().apply {
                addProperty("iceGeneration", 0)
                add("sdp", JsonObject().apply {
                    addProperty("type", "answer")
                    addProperty("sdp", withoutCandidates(answer.description))
                })
            }
            main { phone.accept("answer", payload) }
            if (deliver) {
                assertTrue("Restarted ICE while remote host candidates were still in transit",
                    offers.poll(6, TimeUnit.SECONDS) == null)
                assertTrue(phoneCandidates.any { " typ host" in it.sdp })
                assertTrue(desktopCandidates.any { " typ host" in it.sdp })
                for (candidate in phoneCandidates) assertTrue(answerer.addIceCandidate(candidate))
                main { for (ice in desktopCandidates) phone.accept("ice-candidate", PeerWire.candidate(ice)) }
                val selected = route.get(8, TimeUnit.SECONDS)
                assertTrue(selected, selected.startsWith("P2P 直连"))
                assertTrue(selected, Regex("手机 (host|prflx) / 电脑 (host|prflx)").containsMatchIn(selected))
                assertTrue(offers.isEmpty())
            } else {
                val fallback = requireNotNull(offers.poll(14, TimeUnit.SECONDS)) { "No fallback after direct deadline" }
                assertEquals(1, fallback["iceGeneration"].asInt)
                assertEquals("relay-fallback", fallback["icePhase"].asString)
            }
        } finally {
            main { phone.close() }
            answerer.dispose()
            track.dispose()
            source.dispose()
            factory.dispose()
            egl.release()
        }
    }

    private fun waitSdp(start: (SdpObserver) -> Unit): SessionDescription? {
        val result = CompletableFuture<SessionDescription?>()
        start(object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription) { result.complete(sdp) }
            override fun onSetSuccess() { result.complete(null) }
            override fun onCreateFailure(reason: String) { result.completeExceptionally(AssertionError(reason)) }
            override fun onSetFailure(reason: String) { result.completeExceptionally(AssertionError(reason)) }
        })
        return result.get(6, TimeUnit.SECONDS)
    }
}
