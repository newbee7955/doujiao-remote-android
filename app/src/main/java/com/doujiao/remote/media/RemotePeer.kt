package com.doujiao.remote.media

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.doujiao.remote.signal.TurnConfig
import com.google.gson.JsonObject
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RendererCommon
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack
import java.nio.ByteBuffer

/** Owned by one approved session. Public calls and listener events run on the main thread. */
class RemotePeer(context: Context, turn: TurnConfig?, val listener: Listener, private val control: Boolean) {
    interface Listener {
        fun onLocalSignal(type: String, payload: JsonObject)
        fun onVideoSize(width: Int, height: Int)
        fun onReady()
        fun onDetached()
        fun onDisplay(id: String)
        fun onFailure(reason: String)
        fun onRoute(route: String)
        fun onImeSupport(supported: Boolean)
        fun onKeyboardFocus(seq: Long, editable: Boolean)
    }

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var turnConfig = turn
    private var egl: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var peer: PeerConnection? = null
    private var video: VideoTrack? = null
    private var view: SurfaceViewRenderer? = null
    private var reliable: DataChannel? = null
    private var pointer: DataChannel? = null
    private var visible = true
    private var renderGeneration = 0
    private var closed = false
    private var offered = false
    private var answering = false
    private var channelOpen = false
    private var hasFrame = false
    private var displayId: String? = null
    private var route: String? = null
    private val remoteIce = RemoteIce { peer?.addIceCandidate(it) }
    private val timeout = Runnable { fail("未能在 30 秒内接收到桌面画面和控制通道，请重新请求") }

    fun start() {
        if (closed || peer != null) return
        try {
            initialize(app)
            val root = EglBase.create().also { egl = it }
            val rtc = PeerConnectionFactory.builder()
                .setVideoEncoderFactory(DefaultVideoEncoderFactory(root.eglBaseContext, true, true))
                .setVideoDecoderFactory(DefaultVideoDecoderFactory(root.eglBaseContext))
                .createPeerConnectionFactory().also { factory = it }
            val pc = checkNotNull(rtc.createPeerConnection(iceConfiguration(turnConfig), observer))
            peer = pc
            val type = MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO
            val transceiver = pc.addTransceiver(
                type, RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY)
            )
            // This receiver belongs to the peer, unlike the temporary onTrack callback wrapper.
            video = transceiver.receiver.track() as VideoTrack
            reliable = checkNotNull(pc.createDataChannel("doujiao-input", DataChannel.Init()))
            reliable?.registerObserver(channelObserver)
            pointer = pc.createDataChannel("doujiao-pointer", DataChannel.Init().apply {
                ordered = false
                maxRetransmits = 0
            })
            main.postDelayed(timeout, 30_000L)
            pc.createOffer(Sdp(created = { offer ->
                pc.setLocalDescription(Sdp(applied = {
                    offered = true
                    listener.onLocalSignal("offer", PeerWire.offer(pc.localDescription.description))
                }), offer)
            }), MediaConstraints())
        } catch (_: RuntimeException) {
            fail("无法建立视频连接，请检查设备和中继配置")
        } catch (_: LinkageError) {
            fail("此设备无法加载视频组件")
        }
    }

    /** The coordinator has already authenticated the peer and matched the live session ID. */
    fun accept(type: String, payload: JsonObject) {
        val pc = peer ?: return
        when (type) {
            "answer" -> {
                if (!offered || answering) return
                val sdp = PeerWire.answer(payload) ?: return
                answering = true
                pc.setRemoteDescription(Sdp(applied = remoteIce::descriptionSet),
                    SessionDescription(SessionDescription.Type.ANSWER, sdp))
            }
            "ice-candidate" -> PeerWire.readCandidate(payload)?.let(remoteIce::add)
        }
    }

    fun updateTurn(turn: TurnConfig) {
        if (closed) return
        turnConfig = turn
        val pc = peer ?: return
        if (!runCatching { pc.setConfiguration(iceConfiguration(turn)) }.getOrDefault(false)) {
            fail("中继配置更新失败，请重新请求")
        }
    }

    fun attach(renderer: SurfaceViewRenderer) {
        if (closed || view === renderer) return
        val root = egl ?: return
        view?.let(::detach)
        view = renderer
        try {
            renderer.init(root.eglBaseContext, object : RendererCommon.RendererEvents {
                override fun onFirstFrameRendered() = Unit

                override fun onFrameResolutionChanged(width: Int, height: Int, rotation: Int) = post {
                    if (view !== renderer || width <= 0 || height <= 0) return@post
                    if (rotation % 180 == 0) listener.onVideoSize(width, height)
                    else listener.onVideoSize(height, width)
                }
            })
            renderer.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
            if (visible) startRendering(renderer)
        } catch (_: RuntimeException) {
            fail("无法显示桌面画面")
        }
    }

    private fun startRendering(renderer: SurfaceViewRenderer) {
        val current = ++renderGeneration
        main.removeCallbacks(timeout)
        main.postDelayed(timeout, 30_000L)
        // Resume input only after an actual draw for this foreground interval.
        renderer.addFrameListener({
            post {
                if (view !== renderer || !visible || renderGeneration != current) return@post
                hasFrame = true
                checkConnected()
            }
        }, 0f)
        video?.addSink(renderer)
    }

    fun setVisible(active: Boolean) {
        if (closed || visible == active) return
        visible = active
        if (!active) {
            ++renderGeneration
            main.removeCallbacks(timeout)
            listener.onDetached()
            hasFrame = false
            view?.let { video?.removeSink(it) }
        } else {
            view?.let(::startRendering)
        }
    }

    fun detach(renderer: SurfaceViewRenderer) {
        if (view !== renderer) return
        if (!closed) listener.onDetached()
        view = null
        hasFrame = false
        if (visible) video?.removeSink(renderer)
        renderer.release()
    }

    /** Called only for approved, gated input. Never replay motion after a blocked send. */
    fun sendInput(json: String, motion: Boolean): Boolean {
        if (closed || !channelOpen || !hasFrame || displayId == null) return false
        val input = reliable ?: return false
        if (input.state() != DataChannel.State.OPEN) return false
        val channel = pointer?.takeIf { motion && it.state() == DataChannel.State.OPEN } ?: input
        if (motion && channel.bufferedAmount() >= 16 * 1024L) return false
        return channel.send(DataChannel.Buffer(ByteBuffer.wrap(json.toByteArray(Charsets.UTF_8)), false))
    }

    private fun checkConnected() {
        if (hasFrame && channelOpen) {
            main.removeCallbacks(timeout)
            listener.onReady()
        }
    }

    private val channelObserver = object : DataChannel.Observer {
        override fun onBufferedAmountChange(previous: Long) = Unit

        override fun onStateChange() = post {
            when (reliable?.state()) {
                DataChannel.State.OPEN -> if (!channelOpen) {
                    channelOpen = true
                    checkConnected()
                }
                DataChannel.State.CLOSING, DataChannel.State.CLOSED -> fail("电脑已关闭协助通道")
                else -> Unit
            }
        }

        override fun onMessage(buffer: DataChannel.Buffer) {
            // The native buffer is valid only until this callback returns.
            if (buffer.binary || buffer.data.remaining() !in 1..4096) return
            val notice = PeerWire.notice(Charsets.UTF_8.decode(buffer.data).toString()) ?: return
            val id = notice.displayId
            post {
                if (notice is PeerNotice.Focus) {
                    if (control && id == displayId && visible && hasFrame) listener.onKeyboardFocus(notice.seq, notice.editable)
                    return@post
                }
                if (displayId == null) {
                    listener.onImeSupport(control && notice is PeerNotice.Display && notice.imeText)
                    displayId = id
                    listener.onDisplay(id)
                } else if (displayId != id) {
                    fail("共享屏幕已更改，请重新请求")
                }
            }
        }
    }

    private val observer = object : PeerConnection.Observer {
        override fun onIceCandidate(ice: IceCandidate) = post {
            listener.onLocalSignal("ice-candidate", PeerWire.candidate(ice))
        }

        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {
            if (state == PeerConnection.IceGatheringState.COMPLETE) post {
                listener.onLocalSignal("ice-candidate", PeerWire.candidate(null))
            }
        }

        override fun onConnectionChange(state: PeerConnection.PeerConnectionState) = post {
            when (state) {
                PeerConnection.PeerConnectionState.CONNECTED -> {
                    main.removeCallbacks(pollStats)
                    pollStats.run()
                }
                PeerConnection.PeerConnectionState.DISCONNECTED,
                PeerConnection.PeerConnectionState.FAILED,
                PeerConnection.PeerConnectionState.CLOSED -> fail("视频连接已断开，请重新请求")
                else -> Unit
            }
        }

        override fun onDataChannel(channel: DataChannel) {
            // Only our locally negotiated channels participate in this session.
            main.post { channel.close(); channel.dispose() }
        }

        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) = Unit
        override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
        override fun onAddStream(stream: MediaStream) = Unit
        override fun onRemoveStream(stream: MediaStream) = Unit
        override fun onRenegotiationNeeded() = Unit
    }

    private val pollStats = object : Runnable {
        override fun run() {
            val pc = peer ?: return
            pc.getStats { report ->
                val selected = PeerWire.summary(report.statsMap) ?: return@getStats
                post {
                    if (selected != route) {
                        route = selected
                        listener.onRoute(selected)
                    }
                }
            }
            main.postDelayed(this, 3_000L)
        }
    }

    private inner class Sdp(
        private val created: (SessionDescription) -> Unit = {},
        private val applied: () -> Unit = {}
    ) : SdpObserver {
        override fun onCreateSuccess(description: SessionDescription) = post { created(description) }
        override fun onSetSuccess() = post(applied)
        override fun onCreateFailure(reason: String) = post { fail("无法发起视频协商") }
        override fun onSetFailure(reason: String) = post { fail("视频协商失败，请重新请求") }
    }

    // Native observers must return before we dispose a peer or touch its UI.
    private fun post(block: () -> Unit) {
        main.post { if (!closed) block() }
    }

    private fun fail(reason: String) {
        if (closed) return
        // Give the coordinator a chance to release any pressed input before channel disposal.
        try {
            listener.onFailure(reason)
        } finally {
            close()
        }
    }

    fun close() {
        if (closed) return
        closed = true
        main.removeCallbacks(timeout)
        main.removeCallbacks(pollStats)
        view?.let(::detach)
        reliable?.unregisterObserver()
        listOfNotNull(pointer, reliable).forEach { it.close(); it.dispose() }
        reliable = null
        pointer = null
        video = null
        peer?.dispose()
        peer = null
        factory?.dispose()
        factory = null
        egl?.release()
        egl = null
        turnConfig = null
    }

    private companion object {
        private var initialized = false

        @Synchronized
        fun initialize(context: Context) {
            if (initialized) return
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(context).createInitializationOptions()
            )
            initialized = true
        }
    }
}

internal fun iceConfiguration(turn: TurnConfig?, relayOnly: Boolean = com.doujiao.remote.BuildConfig.RELAY_TEST_ONLY): PeerConnection.RTCConfiguration {
    val servers = mutableListOf<PeerConnection.IceServer>()
    if (turn != null) {
        val urls = turn.urls.map { it.trim().lowercase() }.distinct()
        val stun = urls.filter { it.startsWith("stun:") }.toMutableSet()
        val relay = urls.filter { it.startsWith("turn:") || it.startsWith("turns:") }
        // Reuse the deployment's UDP endpoint for STUN, as the desktop client does.
        for (url in relay) {
            if (url.startsWith("turn:") && !url.contains("transport=tcp", ignoreCase = true)) {
                stun.add("stun:" + url.substringAfter(':').substringBefore('?'))
            }
        }
        if (stun.isNotEmpty()) servers.add(PeerConnection.IceServer.builder(stun.toList()).createIceServer())
        if (relay.isNotEmpty()) servers.add(PeerConnection.IceServer.builder(relay)
            .setUsername(turn.username).setPassword(turn.credential).createIceServer())
    }
    return PeerConnection.RTCConfiguration(servers).apply {
        if (relayOnly) iceTransportsType = PeerConnection.IceTransportsType.RELAY
        sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
    }
}
