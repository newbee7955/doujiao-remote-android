package com.doujiao.remote.media

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.core.app.ActivityScenario
import com.doujiao.remote.MainActivity
import com.doujiao.remote.input.ImeView
import com.doujiao.remote.input.InputSender
import android.widget.FrameLayout
import java.nio.ByteBuffer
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
    @Test fun returningToAStaticDesktopDrawsAgainBeforeClicksCanReachTheSamePeer() = negotiate(deliver = true, resume = true)

    private fun negotiate(deliver: Boolean, resume: Boolean = false) {
        val offers = LinkedBlockingQueue<JsonObject>()
        val phoneCandidates = LinkedBlockingQueue<IceCandidate>()
        val desktopCandidates = LinkedBlockingQueue<IceCandidate>()
        val route = CompletableFuture<String>()
        val ready = LinkedBlockingQueue<Boolean>()
        val messages = LinkedBlockingQueue<String>()
        val imeSupported = CompletableFuture<Boolean>()
        val received = LinkedBlockingQueue<DataChannel>()
        val scenario = if (resume) ActivityScenario.launch(MainActivity::class.java) else null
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
            override fun onReady() { ready.add(true) }
            override fun onDetached() {}
            override fun onDisplay(id: String) {}
            override fun onImeSupport(supported: Boolean) { imeSupported.complete(supported) }
            override fun onKeyboardFocus(seq: Long, editable: Boolean) {}
        }, control = resume)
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
            override fun onDataChannel(channel: DataChannel) {
                if (resume && channel.label() == "doujiao-input") {
                    channel.registerObserver(object : DataChannel.Observer {
                        override fun onStateChange() {}
                        override fun onBufferedAmountChange(previous: Long) {}
                        override fun onMessage(buffer: DataChannel.Buffer) { messages.add(Charsets.UTF_8.decode(buffer.data).toString()) }
                    })
                    received.add(channel)
                }
            }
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
                if (scenario != null) {
                    val ch = requireNotNull(received.poll(3,TimeUnit.SECONDS))
                    fun send(s: String) = ch.send(DataChannel.Buffer(ByteBuffer.wrap(s.toByteArray()),false))
                    assertTrue(send("""{"kind":"control","action":"display","displayId":"42","imeText":true}"""))
                    assertTrue(imeSupported.get(3, TimeUnit.SECONDS))
                    val click = """{"type":"pointer-button","button":"left","pressed":true,"seq":0,"displayId":"42"}"""
                    fun mount() = scenario.onActivity { act ->
                        val host = act.findViewById<FrameLayout>(android.R.id.content)
                        val v = VideoTexture(act)
                        host.addView(v,FrameLayout.LayoutParams(160,120))
                        phone.attach(v)
                    }
                    fun sample(initial: Boolean = false) {
                        // Cold MediaCodec startup on the emulator may take several seconds.
                        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(if (initial) 20 else 8)
                        do {
                            val frame = VideoFrame(JavaI420Buffer.allocate(160,120),0,System.nanoTime())
                            try { source.capturerObserver.onFrameCaptured(frame) } finally { frame.release() }
                            if (ready.poll(150,TimeUnit.MILLISECONDS) == true) return
                        } while (System.nanoTime() < deadline)
                        fail(if (initial) "Decoder did not draw the initial desktop" else "No fresh draw on return")
                    }
                    source.capturerObserver.onCapturerStarted(true)
                    mount(); sample(initial = true)
                    main {
                        phone.setVisible(false)
                        assertFalse(phone.sendInput(click,false))
                    }
                    scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
                    ready.clear(); messages.clear()
                    scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
                    main { phone.setVisible(true); assertFalse(phone.sendInput(click,false)) }
                    mount()
                    val msg = requireNotNull(messages.poll(4,TimeUnit.SECONDS)) { "No refresh request for static desktop on resume" }
                    val request = com.google.gson.JsonParser.parseString(msg).asJsonObject
                    assertEquals("request-frame",request["action"].asString)
                    assertEquals("42",request["displayId"].asString)
                    sample()
                    main { assertTrue(phone.sendInput(click,false)) }
                    val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(4)
                    var event: String?
                    do { event=messages.poll(200,TimeUnit.MILLISECONDS) } while (event!=click && System.nanoTime()<end)
                    assertEquals(click,event)
                    val sender = InputSender({ true }, { "42" }, phone::sendInput, { _, _ -> {} })
                    lateinit var editor: ImeView
                    scenario.onActivity { act ->
                        editor = ImeView(act, sender, true) { fail("IME send failed") }
                        act.findViewById<FrameLayout>(android.R.id.content).addView(editor, FrameLayout.LayoutParams(3,3))
                        assertTrue(editor.requestFocus())
                    }
                    instrument.waitForIdleSync()
                    instrument.sendStringSync("a3Z9")
                    main {
                        assertTrue(editor.hasFocus())
                        val ic = editor.onCreateInputConnection(android.view.inputmethod.EditorInfo())
                        ic.setComposingText("zhong", 1)
                        if (android.os.Build.VERSION.SDK_INT >= 34) assertTrue(ic.replaceText(0, 5, "中文🙂", 1, null))
                        else assertTrue(ic.commitText("中文🙂", 1))
                        assertTrue(ic.finishComposingText())
                    }
                    val expected = "a3Z9中文🙂"
                    val typed = StringBuilder()
                    val frames = mutableListOf<String>()
                    val textDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                    var seq = 0L
                    while (typed.length < expected.length && System.nanoTime() < textDeadline) {
                        val raw = messages.poll(200, TimeUnit.MILLISECONDS) ?: continue
                        val msg = com.google.gson.JsonParser.parseString(raw).asJsonObject
                        if (msg["type"]?.asString != "text") continue
                        assertEquals("42", msg["displayId"].asString)
                        assertTrue(msg["seq"].asLong > seq)
                        seq = msg["seq"].asLong
                        typed.append(msg["text"].asString)
                        frames.add(raw)
                    }
                    assertEquals(expected, typed.toString())
                    // Optional interop fixture, written only after verifying our synthetic test input.
                    if (InstrumentationRegistry.getArguments().getString("exportSyntheticFrames") == "true") {
                        java.io.File(instrument.targetContext.cacheDir, "interop-ime.jsonl").writeText(frames.joinToString("\n"))
                    }
                    assertTrue(offers.isEmpty())
                }
            } else {
                val fallback = requireNotNull(offers.poll(14, TimeUnit.SECONDS)) { "No fallback after direct deadline" }
                assertEquals(1, fallback["iceGeneration"].asInt)
                assertEquals("relay-fallback", fallback["icePhase"].asString)
            }
        } finally {
            main { phone.close() }
            scenario?.close()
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
