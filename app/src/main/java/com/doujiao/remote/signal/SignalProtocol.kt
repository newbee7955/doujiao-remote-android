package com.doujiao.remote.signal

import com.doujiao.remote.identity.DeviceIdentity
import com.doujiao.remote.normalizeDeviceCode
import com.doujiao.remote.wire.WireCodec
import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.Strictness

data class TurnConfig(val urls: List<String>, val username: String, val credential: String) {
    override fun toString() = "TurnConfig(redacted)"
}

private fun JsonObject.string(key: String) =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

private fun JsonObject.number(key: String) =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asString?.toLongOrNull()

private fun String?.grouped() = this?.let(::normalizeDeviceCode)?.chunked(3)?.joinToString(" ")

private fun JsonElement.shallow(depth: Int = 0): Boolean = when {
    depth > 24 -> false
    isJsonObject -> asJsonObject.entrySet().all { it.value.shallow(depth + 1) }
    isJsonArray -> asJsonArray.all { it.shallow(depth + 1) }
    else -> true
}

/** One authenticated transport. No pending or replayed sends after a reconnect. */
internal class SignalProtocol(
    private val identity: DeviceIdentity,
    private val listener: SignalClient.Listener,
    private val write: (String) -> Unit
) {
    private val gson = GsonBuilder().setStrictness(Strictness.STRICT).create()
    private val peerKeys = mutableMapOf<String, String>()
    private val seen = linkedMapOf<String, Long>()
    private var expected: Pair<String?, String?>? = null
    fun expectPeer(code: String?, key: String?) {
        expected = if (code != null && key != null) code.grouped() to key else null
    }
    private var challenged = false
    private var registered = false
    private var lastResponse = 0L
    private var turnExpiry: Long? = null

    fun receive(text: String, now: Long) {
        if (text.length > MAX_FRAME_BYTES || text.toByteArray().size > MAX_FRAME_BYTES) return
        val msg = try {
            gson.fromJson(text, JsonObject::class.java) ?: return
        } catch (_: JsonParseException) {
            return
        }
        if (msg.number("v") != 1L || !msg.shallow()) return
        val timestamp = msg.number("timestamp") ?: return
        val type = msg.string("type") ?: return
        val from = msg.string("from") ?: return
        val payload = msg["payload"]?.takeIf { it.isJsonObject }?.asJsonObject
        if (from == "server") {
            if (timestamp !in (now - 600_000)..(now + 300_000)) return
            if (type == "challenge" && !challenged) {
                val challenge = payload?.string("challenge") ?: return
                if (!challenge.matches(Regex("[0-9a-f]{64}"))) return
                challenged = true
                val register = envelope("register", now)
                register.addProperty("sig", identity.sign(WireCodec.registrationMessage(identity.code, now, challenge)))
                register.add("payload", JsonObject().apply {
                    addProperty("publicKey", identity.publicKey)
                    addProperty("challenge", challenge)
                    addProperty("displayName", "豆角 Android")
                })
                write(register.toString())
            } else if (challenged && msg.string("to").grouped() == identity.code) {
                when (type) {
                    "registered" -> if (payload != null && payload.string("deviceCode").grouped() == identity.code) {
                        lastResponse = now
                        val turn = parseTurn(payload["turn"], now)
                        turnExpiry = turn?.username?.substringBefore(':')?.toLongOrNull()
                        if (!registered) {
                            registered = true
                            listener.onRegistered(identity.code, turn)
                        } else if (turn != null) {
                            listener.onTurn(turn)
                        }
                    }
                    "pong" -> if (registered) lastResponse = now
                    "account-lease-revoked" -> if (registered && payload != null) {
                        val lease = payload.string("leaseId") ?: return
                        val session = payload.string("sessionId") ?: return
                        if (lease.length in 1..160 && session.length in 1..160) listener.onLeaseRevoked(lease, session)
                    }
                    "error" -> serverError(payload)
                }
            }
            return
        }
        if (!registered || payload == null || type !in PEER_TYPES || timestamp !in (now - 60_000)..(now + 60_000)) return
        val peer = from.grouped() ?: return
        if (peer == identity.code || msg.string("to").grouped() != identity.code) return
        val key = msg.string("publicKey") ?: return
        if (expected?.let { it.first == peer && it.second != key } == true) return
        val sig = msg.string("sig") ?: return
        if (!DeviceIdentity.verify(key, WireCodec.peerMessage(msg), sig) || DeviceIdentity.codeOf(key) != peer) return
        val pinned = peerKeys[peer]
        if (pinned != null && pinned != key || pinned == null && peerKeys.size >= 4096) return
        peerKeys[peer] = key
        val iterator = seen.entries.iterator()
        while (iterator.hasNext() && iterator.next().value <= now) iterator.remove()
        if (sig in seen || seen.size >= 8192) return
        seen[sig] = now + 120_000
        lastResponse = now
        listener.onSignal(type, peer, payload)
    }

    private fun serverError(payload: JsonObject?) {
        if (registered && payload?.string("code") == "PEER_OFFLINE") {
            val peer = payload.string("peerDeviceCode").grouped() ?: return
            val session = payload.string("sessionId") ?: return
            listener.onSignal("error", peer, JsonObject().apply {
                addProperty("code", "PEER_OFFLINE")
                addProperty("peerDeviceCode", peer)
                addProperty("sessionId", session)
            })
        } else {
            listener.onFailure("信令服务拒绝了请求，请检查地址和系统时间")
        }
    }

    fun send(type: String, to: String, payload: JsonObject, now: Long) {
        val peer = to.grouped() ?: return
        if (!registered || type !in PEER_TYPES || peer == identity.code) return
        val msg = envelope(type, now)
        msg.addProperty("to", peer)
        msg.add("payload", payload)
        msg.addProperty("sig", identity.sign(WireCodec.peerMessage(msg)))
        write(msg.toString())
    }

    fun heartbeat(now: Long) {
        if (!registered) return
        if (now - lastResponse >= 75_000) {
            listener.onFailure("信令连接超时，请重新连接")
            return
        }
        write(envelope("ping", now).toString())
        if ((turnExpiry ?: return) <= now / 1000 + 60) {
            turnExpiry = null
            write(envelope("turn-refresh", now).apply { addProperty("to", "server") }.toString())
        }
    }

    private fun envelope(type: String, now: Long) = JsonObject().apply {
        addProperty("v", 1)
        addProperty("type", type)
        addProperty("from", identity.code)
        addProperty("timestamp", now)
    }

    private fun parseTurn(value: JsonElement?, now: Long): TurnConfig? {
        val turn = value?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val username = turn.string("username") ?: return null
        val expiry = username.substringBefore(':').toLongOrNull() ?: return null
        if (expiry <= now / 1000) return null
        val credential = turn.string("credential")?.takeIf { it.isNotBlank() } ?: return null
        val urls = turn["urls"]?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
        if (urls.size() !in 1..12) return null
        return TurnConfig(urls.map {
            if (!it.isJsonPrimitive || !it.asJsonPrimitive.isString || !TURN_URL.matches(it.asString)) return null
            it.asString
        }, username, credential)
    }

    companion object {
        const val MAX_FRAME_BYTES = 512 * 1024
        private val PEER_TYPES = setOf("session-request", "session-response", "offer", "answer", "ice-candidate", "disconnect")
        private val TURN_URL = Regex("""turns?:(?:[a-z0-9.-]+|\[[a-f0-9:]+])(?::[0-9]{1,5})?(?:\?transport=(?:udp|tcp))?""", RegexOption.IGNORE_CASE)
    }
}
