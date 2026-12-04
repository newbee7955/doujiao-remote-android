package com.doujiao.remote.signal

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.doujiao.remote.identity.DeviceIdentity
import com.doujiao.remote.session.publicAddress
import com.google.gson.JsonObject
import java.net.ProtocolException
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit.SECONDS
import javax.net.ssl.SSLException
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

internal fun connectionFailure(cause: Throwable, status: Int?): String = when {
    cause is SSLException -> "TLS 验证失败，请检查服务器证书、域名和系统时间"
    status != null && status != 101 -> "WebSocket 握手失败（HTTP $status），请检查信令地址和访问权限"
    cause is ProtocolException || status == 101 -> "WebSocket 握手失败，请检查信令路径和代理配置"
    else -> "信令连接失败，请检查网络和服务器地址"
}

class SignalClient(context: Context, private val listener: Listener) {
    interface Listener {
        fun onRegistered(code: String, turn: TurnConfig?)
        fun onSignal(type: String, from: String, payload: JsonObject)
        fun onFailure(reason: String)
        fun onLeaseRevoked(leaseId: String, sessionId: String) {}
        fun onTurn(turn: TurnConfig)
    }

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var current: Connection? = null

    fun connect(url: String) {
        close()
        val connection = Connection()
        current = connection
        connection.dispatch { connection.open(url.trim()) }
    }

    fun expectPeer(code: String?, key: String?) {
        val connection = current ?: return
        connection.dispatch { connection.protocol.expectPeer(code, key) }
    }

    fun send(type: String, to: String, payload: JsonObject) {
        val connection = current ?: return
        val copy = payload.deepCopy()
        connection.dispatch { connection.protocol.send(type, to, copy, System.currentTimeMillis()) }
    }

    fun close() {
        val connection = current ?: return
        // Reject stale callbacks immediately, but keep the disconnect ahead of the close frame.
        current = null
        worker.execute { connection.stop() }
    }

    private inner class Connection : WebSocketListener(), Listener {
        lateinit var protocol: SignalProtocol
        private var socket: WebSocket? = null
        private var timer: ScheduledFuture<*>? = null
        private var stopped = false

        fun dispatch(block: () -> Unit) {
            worker.execute {
                if (!stopped) {
                    try {
                        block()
                    } catch (_: Exception) {
                        onFailure("无法处理信令，请重新连接")
                    }
                }
            }
        }

        fun open(url: String) {
            if (current !== this) return
            if (publicAddress(url) == null) return onFailure("请输入有效的 wss:// 信令地址")
            val identity = try {
                DeviceIdentity.load(app)
            } catch (_: Exception) {
                return onFailure("无法读取设备身份，请检查系统密钥存储")
            }
            if (current !== this) return
            protocol = SignalProtocol(identity, this) { text ->
                if (text.toByteArray().size > SignalProtocol.MAX_FRAME_BYTES || socket?.send(text) != true) {
                    onFailure("信令发送失败，请重新连接")
                }
            }
            socket = http.newWebSocket(Request.Builder().url(url).build(), this)
            timer = worker.schedule({ onFailure("信令注册超时，请检查地址和网络") }, 15, SECONDS)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (current === this) dispatch { protocol.receive(text, System.currentTimeMillis()) }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) =
            dispatch { onFailure("信令连接已关闭") }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
            dispatch { onFailure(connectionFailure(t, response?.code)) }

        private fun notifyMain(block: () -> Unit) {
            main.post { if (current === this) block() }
        }

        override fun onRegistered(code: String, turn: TurnConfig?) {
            timer?.cancel(false)
            timer = worker.scheduleWithFixedDelay({
                dispatch { protocol.heartbeat(System.currentTimeMillis()) }
            }, 25, 25, SECONDS)
            notifyMain { listener.onRegistered(code, turn) }
        }

        override fun onSignal(type: String, from: String, payload: JsonObject) =
            notifyMain { listener.onSignal(type, from, payload) }

        override fun onLeaseRevoked(leaseId: String, sessionId: String) =
            notifyMain { listener.onLeaseRevoked(leaseId, sessionId) }

        override fun onTurn(turn: TurnConfig) = notifyMain { listener.onTurn(turn) }

        override fun onFailure(reason: String) {
            if (stopped) return
            stop()
            notifyMain {
                current = null
                listener.onFailure(reason)
            }
        }

        fun stop() {
            if (stopped) return
            stopped = true
            timer?.cancel(false)
            socket?.close(1000, null)
            socket = null
        }
    }

    private companion object {
        val worker = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }
        // Preserve the platform trust manager and hostname verification. Never follow a redirect
        // to a different address, or retry an attended session without another explicit action.
        val http = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
    }
}
