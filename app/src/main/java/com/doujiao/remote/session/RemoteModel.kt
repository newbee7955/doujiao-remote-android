package com.doujiao.remote.session

import android.app.Application
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import com.doujiao.remote.normalizeDeviceCode
import com.doujiao.remote.signal.SignalClient
import com.doujiao.remote.signal.TurnConfig
import com.doujiao.remote.validateForm
import com.google.gson.JsonObject

class RemoteModel(app: Application) : AndroidViewModel(app) {
    private val settings = app.getSharedPreferences("endpoint", 0)
    val savedUrl get() = settings.getString("address", "").orEmpty()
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
    private var turn: TurnConfig? = null

    private fun schedule(delay: Long, block: () -> Unit): () -> Unit {
        val task = Runnable(block)
        handler.postDelayed(task, delay)
        return { handler.removeCallbacks(task) }
    }

    private val session = SessionCoordinator(
        send = { type, to, payload -> client?.send(type, to, payload) },
        schedule = ::schedule,
        approved = ::approved,
        ended = { reason -> waiting = false; status = reason }
    )

    private fun approved(request: Request, control: Boolean) {
        val mode = if (control) "键鼠控制" else "仅查看"
        session.end("电脑已批准「$mode」。本阶段仅验证授权，已结束测试。")
    }

    fun register(url: String) {
        if (client != null) return
        val address = publicAddress(url) ?: run { status = "请输入有效的 wss:// 信令地址"; return }
        val epoch = ++generation
        registering = true
        status = "正在验证信令服务…"
        val listener = object : SignalClient.Listener {
            override fun onRegistered(code: String, turn: TurnConfig?) {
                if (generation != epoch) return
                settings.edit().putString("address", address).apply()
                localCode = code
                registering = false
                this@RemoteModel.turn = turn
                status = "信令已连接"
            }

            override fun onSignal(type: String, from: String, payload: JsonObject) {
                if (generation == epoch) session.receive(type, from, payload)
            }

            override fun onFailure(reason: String) {
                if (generation == epoch) shutdown(reason, false)
            }

            override fun onTurn(turn: TurnConfig) {
                if (generation == epoch) this@RemoteModel.turn = turn
            }
        }
        val socket = SignalClient(getApplication<Application>(), listener)
        client = socket
        socket.connect(url.trim())
    }

    fun request(device: String, pairing: String, control: Boolean) {
        if (localCode.isEmpty() || session.active != null || validateForm(device, pairing) != null) return
        if (normalizeDeviceCode(device) == normalizeDeviceCode(localCode)) {
            status = "请填写电脑设备码，不能连接本机"
            return
        }
        waiting = true
        status = "等待电脑确认，请在电脑上选择共享屏幕"
        session.request(localCode, device, pairing.trim(), control)
    }

    fun disconnect() = session.end("本次协助已结束")

    fun shutdown(reason: String = "信令已断开", notifyPeer: Boolean = true) {
        if (client == null) return
        ++generation
        session.end(reason, notifyPeer)
        client?.close()
        client = null
        turn = null
        registering = false
        localCode = ""
        status = reason
    }

    override fun onCleared() = shutdown()
}
