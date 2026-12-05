package com.doujiao.remote.session

import android.app.Application
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.edit
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import com.doujiao.remote.account.*
import com.doujiao.remote.identity.DeviceIdentity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.AndroidViewModel
import com.doujiao.remote.normalizeDeviceCode
import com.doujiao.remote.media.RemotePeer
import com.doujiao.remote.media.VideoProfile
import com.doujiao.remote.input.InputSender
import com.doujiao.remote.input.inputEnabled
import com.doujiao.remote.signal.SignalClient
import com.doujiao.remote.signal.SignalService
import com.doujiao.remote.signal.TurnConfig
import com.doujiao.remote.validateForm
import com.google.gson.JsonObject

class RemoteModel(app: Application) : AndroidViewModel(app) {
    private val settings = app.getSharedPreferences("endpoint", 0)
    val savedUrl get() = settings.getString("address", "").orEmpty()
    private val history = RecentConnections(settings.getString("recent", "").orEmpty())
    internal var recent by mutableStateOf(history.entries)
        private set

    private fun saveHistory() {
        recent = history.entries
        settings.edit { putString("recent", history.encode()) }
    }

    internal fun forget(item: RecentComputer) {
        history.remove(item)
        saveHistory()
    }

    internal fun clearHistory() {
        history.clear()
        saveHistory()
    }
    var localCode by mutableStateOf("")
        private set
    var status by mutableStateOf("")
        private set
    var registering by mutableStateOf(false)
        private set
    var waiting by mutableStateOf(false)
        private set
    private val handler = Handler(Looper.getMainLooper())
    private var client: SignalClient? = null
    private var generation = 0
    private val trustedRequests = TrustedRequestLifecycle()
    private class LiveLease(val api: AccountApi, val token: String, val id: String, val sessionId: String, val guard: LeaseGuard)
    private var lease: LiveLease? = null
    private val foreground get() = trustedRequests.foreground
    var videoAllowed by mutableStateOf(false)
        private set
    var videoGeneration by mutableStateOf(0)
        private set
    private var turn: TurnConfig? = null
    var videoProfile by mutableStateOf(VideoProfile.fromId(settings.getString("video_profile", VideoProfile.P1080.id)))
        private set
    var videoFps by mutableStateOf(VideoProfile.normalizeFps(settings.getInt("video_fps", 60)))
        private set
    var profileSwitching by mutableStateOf(false)
        private set

    fun setVideoQuality(profile: VideoProfile, fps: Int) {
        val cleanFps = VideoProfile.normalizeFps(fps)
        videoProfile = profile
        videoFps = cleanFps
        settings.edit {
            putString("video_profile", profile.id)
            putInt("video_fps", cleanFps)
        }
        val activePeer = peer
        if (activePeer != null) {
            profileSwitching = true
            activePeer.setVideoProfile(profile, cleanFps)
        }
    }

    var unicodeInput by mutableStateOf(false)
        private set
    var keyboardOpen by mutableStateOf(false)
        private set
    fun keyboard(open: Boolean) { keyboardOpen = open && allowInput }
    private var cancelDisplayTimeout: (() -> Unit)? = null
    var peer by mutableStateOf<RemotePeer?>(null)
        private set
    var frame by mutableStateOf(0 to 0)
        private set
    var ready by mutableStateOf(false)
        private set
    var route by mutableStateOf("")
        private set
    var display by mutableStateOf<String?>(null)
        private set
    var controlling by mutableStateOf(false)
        private set
    private var focused by mutableStateOf(false)
    var input by mutableStateOf<InputSender?>(null)
        private set
    val allowInput get() = (lease?.guard?.allowsMedia != false) && inputEnabled(controlling, peer != null && session.active != null,
        focused, display != null && frame.first > 0 && frame.second > 0, ready)

    fun focus(active: Boolean) {
        if (!active) {
            keyboardOpen = false
            input?.release()
        }
        focused = active
    }

    private fun schedule(delay: Long, block: () -> Unit): () -> Unit {
        val task = Runnable(block)
        handler.postDelayed(task, delay)
        return { handler.removeCallbacks(task) }
    }

    private val session = SessionCoordinator(
        send = { type, to, payload -> client?.send(type, to, payload) },
        schedule = ::schedule,
        approved = ::approved,
        ended = ::onEnded,
        media = { type, payload -> peer?.accept(type, payload) },
        beforeEnd = { input?.close() },
        canRetryTrusted = { req -> foreground && lease?.let {
            it.sessionId == req.id && it.id == req.accountLeaseId && it.guard.allowsMedia
        } == true }
    )

    private fun approved(request: Request, control: Boolean) {
        if (lease?.guard?.allowsMedia == false) { session.end("当前设备授权已失效"); return }
        waiting = false
        controlling = control
        status = "电脑已批准，正在等待首帧…"
        val started = SystemClock.elapsedRealtime()
        var first = true
        val listener = object : RemotePeer.Listener {
            override fun onLocalSignal(type: String, payload: JsonObject) {
                if (session.active !== request) return
                payload.addProperty("sessionId", request.id)
                client?.send(type, request.peer, payload)
            }
            override fun onVideoSize(width: Int, height: Int) { frame = width to height }
            override fun onReady() {
                if (session.active !== request) return
                if (first && com.doujiao.remote.BuildConfig.DEBUG) {
                    android.util.Log.i("DoujiaoRTC", "readyMs=" + (SystemClock.elapsedRealtime() - started))
                }
                if (first) {
                    history.record(savedUrl, request.peer, System.currentTimeMillis())
                    saveHistory()
                    first = false
                }
                ready = true
            }
            override fun onDetached() { input?.release(); ready = false }
            override fun onDisplay(id: String) {
                cancelDisplayTimeout?.invoke()
                cancelDisplayTimeout = null
                display = id
            }
            override fun onRoute(route: String) { this@RemoteModel.route = route }
            override fun onImeSupport(supported: Boolean) {
                if (session.active === request) unicodeInput = supported
            }
            override fun onKeyboardFocus(seq: Long, editable: Boolean) {
                if (session.active === request && allowInput && input?.acceptFocusHint(seq) == true) keyboard(editable)
            }
            override fun onProfileResult(profile: VideoProfile, fps: Int, status: String) {
                if (session.active === request) {
                    profileSwitching = false
                    if (status == "applied") {
                        videoProfile = profile
                        videoFps = fps
                    }
                }
            }
            override fun onFailure(reason: String) {
                if (session.active === request) session.end(reason)
            }
        }
        val next = RemotePeer(getApplication<Application>(), turn, listener, control, videoProfile, videoFps)
        peer = next
        if (control) input = InputSender(
            enabled = { session.active === request && peer === next && allowInput },
            display = { display },
            send = next::sendInput,
            schedule = ::schedule,
            failedRelease = {
                handler.post {
                    if (session.active === request) session.end("键鼠通道异常，已断开协助")
                }
            }
        )
        if (control) cancelDisplayTimeout = schedule(30_000) {
            if (session.active === request && display == null) session.end("未收到共享屏幕编号，请重新请求")
        }
        next.setVisible(videoAllowed)
        next.start()
    }

    private fun onEnded(reason: String) {
        dropLease()
        client?.expectPeer(null, null)
        cancelDisplayTimeout?.invoke()
        cancelDisplayTimeout = null
        input?.close()
        input = null
        peer?.close()
        peer = null
        unicodeInput = false
        keyboardOpen = false
        profileSwitching = false
        waiting = false
        controlling = false
        ready = false
        frame = 0 to 0
        route = ""
        display = null
        status = reason
    }

    fun register(url: String) {
        if (client != null) return
        val address = publicAddress(url) ?: run { status = "请输入有效的 wss:// 信令地址"; return }
        val epoch = ++generation
        registering = true
        status = "正在验证信令服务…"
        // Start from the explicit connect action while the app is visible, before the async handshake.
        val keepAlive = SignalService.start(getApplication())
        val listener = object : SignalClient.Listener {
            override fun onRegistered(code: String, turn: TurnConfig?) {
                if (generation != epoch) return
                settings.edit { putString("address", address) }
                localCode = code
                registering = false
                this@RemoteModel.turn = turn
                status = if (keepAlive) "信令已连接" else "信令已连接，系统限制后台运行，切换应用后可能离线"
            }

            override fun onSignal(type: String, from: String, payload: JsonObject) {
                if (generation == epoch) session.receive(type, from, payload)
            }

            override fun onFailure(reason: String) {
                if (generation == epoch) shutdown(reason, false)
            }

            override fun onLeaseRevoked(leaseId: String, sessionId: String) {
                val live = lease
                if (generation == epoch && live?.id == leaseId && live.sessionId == sessionId)
                    disconnectWithReason(LeaseFailure.SessionEnded.message(waiting))
            }

            override fun onTurn(turn: TurnConfig) {
                if (generation != epoch) return
                this@RemoteModel.turn = turn
                peer?.updateTurn(turn)
            }
        }
        val socket = SignalClient(getApplication<Application>(), listener)
        client = socket
        socket.connect(url.trim())
    }

    fun request(device: String, pairing: String, control: Boolean, expectedPublicKey: String? = null) {
        if (localCode.isEmpty() || waiting || session.active != null || validateForm(device, pairing) != null) return
        if (normalizeDeviceCode(device) == normalizeDeviceCode(localCode)) {
            status = "请填写电脑设备码，不能连接本机"
            return
        }
        waiting = true
        status = "等待电脑确认，请在电脑上选择共享屏幕"
        client?.expectPeer(device, expectedPublicKey)
        session.request(localCode, device, pairing.trim(), control)
    }

    private fun releaseRemoteLease(api: AccountApi, auth: String, leaseId: String) {
        // Best effort even if the Activity/model is destroyed. Server expiry remains independent.
        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch { runCatching { api.endLease(auth, leaseId) } }
    }

    private fun dropLease() {
        val old = lease ?: return
        lease = null
        old.guard.close()
        releaseRemoteLease(old.api, old.token, old.id)
    }

    internal fun requestTrusted(api: AccountApi, auth: String, pc: AccountDevice, grant: AccountGrant, control: Boolean) {
        if (!foreground || waiting || session.active != null || localCode.isBlank() || accountOrigin(savedUrl) != api.origin ||
            !pc.availableComputer || pc.deviceCode == normalizeDeviceCode(localCode)) return
        val permission = if (control) "control" else "view"
        val myCode = localCode
        val attempt = trustedRequests.begin() ?: return
        val sessionId = "s_" + java.util.UUID.randomUUID()
        val vault = AccountVault(getApplication())
        waiting = true
        status = "正在验证本机身份和电脑授权…"
        viewModelScope.launch {
            var opened: OpenLease? = null
            try {
                withContext(Dispatchers.IO) {
                    val phone = DeviceIdentity.load(getApplication())
                    check(phone.code == myCode && vault.read(api.origin) == auth)
                    check(grant.allows(phone.publicKey, pc.publicKey, permission))
                }
                if (!trustedRequests.current(attempt)) return@launch
                val ticket = withContext(Dispatchers.IO) { api.openLease(auth,grant.id,sessionId,permission) }
                opened = ticket
                if (!trustedRequests.current(attempt)) return@launch
                check(ticket.id.isNotBlank() && ticket.expiresAt > System.currentTimeMillis())
                val requestedAt = SystemClock.elapsedRealtime()
                val initial = withContext(Dispatchers.IO) { api.checkLease(auth,ticket.id,sessionId) }
                if (!trustedRequests.current(attempt)) return@launch
                val guard = LeaseGuard(grant, sessionId, permission, System::currentTimeMillis, SystemClock::elapsedRealtime,
                    ::schedule, { reply ->
                        viewModelScope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    check(vault.read(api.origin) == auth)
                                    api.checkLease(auth,ticket.id,sessionId)
                                }.getOrNull()
                            }
                            reply(result)
                        }
                    }, { failure -> disconnectWithReason(failure.message(waiting)) },
                    { if (foreground) showVerifiedVideo() })
                lease = LiveLease(api,auth,ticket.id,sessionId,guard)
                opened = null // Ownership transfers to dropLease(), including an invalid first check.
                guard.start(initial, requestedAt)
                if (!guard.allowsMedia || !trustedRequests.current(attempt)) return@launch
                status = "本机授权已验证，正在等待电脑应答…"
                client?.expectPeer(pc.deviceCode, pc.publicKey)
                session.request(localCode,pc.deviceCode,"",control,sessionId,ticket.id)
            } catch (_: Exception) {
                if (trustedRequests.current(attempt)) disconnectWithReason("免确认连接未获授权，请重新验证手机并检查电脑授权和网络")
            } finally {
                trustedRequests.finish(attempt)
                opened?.let { releaseRemoteLease(api,auth,it.id) }
            }
        }
    }

    private fun disconnectWithReason(reason: String) {
        trustedRequests.invalidate()
        if (session.active != null) session.end(reason) else {
            dropLease(); waiting = false; status = reason
        }
    }
    fun disconnect() = disconnectWithReason("本次协助已结束")

    private fun showVerifiedVideo() {
        videoAllowed = true
        peer?.setVisible(true)
    }

    fun pauseTrustedVisibility() {
        // Invalidate on onPause itself, including the async interval before a guard has been created.
        val pending = trustedRequests.pause()
        focus(false)
        lease?.guard?.background()
        if (videoAllowed) ++videoGeneration
        videoAllowed = false
        peer?.setVisible(false)
        if (pending || waiting && lease != null) disconnectWithReason("页面已暂停，免确认连接请求已取消")
    }

    fun onForeground() {
        trustedRequests.resume()
        val guard = lease?.guard
        if (guard == null) showVerifiedVideo() else guard.foreground()
    }

    fun onBackground() {
        pauseTrustedVisibility()
        session.onBackground()
    }
    fun shutdown(reason: String = "信令已断开", notifyPeer: Boolean = true) {
        if (client == null) return
        ++generation
        trustedRequests.invalidate()
        session.end(reason, notifyPeer)
        dropLease()
        waiting = false
        client?.close()
        client = null
        SignalService.stop(getApplication())
        turn = null
        registering = false
        localCode = ""
        status = reason
    }

    override fun onCleared() = shutdown()
}
