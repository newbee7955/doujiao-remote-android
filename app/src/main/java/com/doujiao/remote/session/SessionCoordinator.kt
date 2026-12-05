package com.doujiao.remote.session

import com.doujiao.remote.normalizeDeviceCode
import com.doujiao.remote.signal.pairingProof
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import java.security.SecureRandom
import java.util.UUID

/** All calls are serialized on the main thread. A request can be approved only once. */
class SessionCoordinator(
    private val send: (String, String, JsonObject) -> Unit,
    private val schedule: (Long, () -> Unit) -> () -> Unit,
    private val approved: (Request, Boolean) -> Unit,
    private val ended: (String) -> Unit,
    private val media: (String, JsonObject) -> Unit = { _, _ -> },
    private val beforeEnd: () -> Unit = {},
    private val canRetryTrusted: (Request) -> Boolean = { false }
) {
    var active: Request? = null
        private set
    private var waiting = false
    private var ending = false
    private var cancelTimer: (() -> Unit)? = null
    private val cancelRetries = mutableListOf<() -> Unit>()
    private fun cancelWait() {
        cancelTimer?.invoke()
        cancelTimer = null
        cancelRetries.forEach { it() }
        cancelRetries.clear()
    }

    fun request(own: String, device: String, pairing: String, control: Boolean,
                sessionId: String = "s_" + UUID.randomUUID(), leaseId: String? = null) {
        check(active == null)
        val digits = requireNotNull(normalizeDeviceCode(device))
        require(digits != normalizeDeviceCode(own))
        val peer = digits.chunked(3).joinToString(" ")
        val request = Request(sessionId, peer, if (control) "control" else "view", leaseId)
        val nonce = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val payload = JsonObject().apply {
            addProperty("sessionId", request.id)
            if (leaseId != null) addProperty("accountLeaseId", leaseId)
            addProperty("fromDisplayName", "豆角 Android")
            addProperty("permission", request.permission)
            if (pairing.isNotEmpty()) {
                addProperty("pairingProof", pairingProof(pairing, own, peer, request.id, nonce))
            }
            addProperty("nonce", nonce)
            addProperty("timestamp", System.currentTimeMillis())
        }
        active = request
        waiting = true
        cancelTimer = schedule(45_000L) {
            if (active === request && waiting) end("电脑未在 45 秒内确认，请重新请求")
        }
        if (leaseId != null && canRetryTrusted(request)) {
            for (delay in listOf(4_000L, 10_000L)) cancelRetries += schedule(delay) {
                if (active === request && waiting && canRetryTrusted(request)) {
                    send("session-request", peer, payload.deepCopy().apply {
                        addProperty("nonce", UUID.randomUUID().toString())
                        addProperty("timestamp", System.currentTimeMillis())
                    })
                }
            }
        }
        send("session-request", peer, payload)
    }

    fun receive(type: String, from: String, payload: JsonObject) {
        if (ending) return
        val request = active ?: return
        if (!request.matches(from, payload.string("sessionId"))) return
        when (type) {
            "answer", "ice-candidate" -> if (!waiting) media(type, payload)
            "error" -> if (payload.string("code") == "PEER_OFFLINE") end("电脑不在线，请检查设备码和信令地址", false)
            "disconnect" -> end(when (payload.string("reason")) {
                "local-override" -> "电脑检测到本地鼠标操作，已结束协助"
                "input-helper-unavailable" -> "电脑端输入助手不可用，已结束协助"
                "approved-display-changed" -> "电脑共享的屏幕已变化，请重新请求"
                "screen-capture-failed" -> "电脑端屏幕采集失败"
                "connection-failed", "ice-restart-failed" -> "电脑端视频连接中断"
                "emergency-shortcut", "indicator-clicked", "tray-clicked", "user-clicked" -> "电脑使用者已结束协助"
                else -> "电脑已断开连接"
            }, false)
            "session-response" -> {
                if (!waiting) return
                if (payload.get("accepted") == JsonPrimitive(false) && payload.string("reason") == "peer-finishing" &&
                    request.accountLeaseId != null && request.accountLeaseId == payload.string("accountLeaseId") && canRetryTrusted(request)) return
                waiting = false
                cancelWait()
                if (payload.get("accepted") != JsonPrimitive(true)) {
                    val message = when (payload.string("reason")) {
                        "peer-busy" -> "电脑正忙，已有协助请求或会话，请稍后重试"
                        "trusted-unavailable" -> "电脑暂不能接受免确认连接，请检查电脑是否解锁、共享屏幕和设备授权是否仍可用"
                        else -> if (request.accountLeaseId != null) "电脑未接受免确认连接，请检查电脑上的设备授权"
                            else "电脑未批准请求，请核对配对码或联系对方"
                    }
                    end(message, false)
                    return
                }
                if (request.accountLeaseId != null && (payload.string("accountLeaseId") != request.accountLeaseId ||
                    payload.string("permission") != request.permission)) {
                    end("电脑未确认同一授权会话，连接已关闭")
                    return
                }
                approved(request, canControl(request.permission, payload.string("permission")))
            }
        }
    }

    fun onBackground() {
        if (waiting) end("已切到后台，协助请求已取消")
    }

    fun end(message: String, notifyPeer: Boolean = true) {
        val request = active ?: return
        if (ending) return
        ending = true
        // Release while the old session is still the only authorized input destination.
        if (!waiting) beforeEnd()
        active = null
        waiting = false
        cancelWait()
        if (notifyPeer) send("disconnect", request.peer, JsonObject().apply { addProperty("sessionId", request.id) })
        ended(message)
        ending = false
    }

    private fun JsonObject.string(key: String) =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
}
