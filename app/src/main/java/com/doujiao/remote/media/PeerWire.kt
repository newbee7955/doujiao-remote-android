package com.doujiao.remote.media

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.webrtc.IceCandidate
import org.webrtc.RTCStats
import kotlin.math.roundToInt

enum class VideoProfile(val id: String, val label: String) {
    Native("native", "原画"),
    P1080("1080p", "1080p"),
    P720("720p", "720p"),
    P540("540p", "540p");

    companion object {
        val ALLOWED_FPS = listOf(15, 30, 60)
        fun fromId(id: String?): VideoProfile = entries.firstOrNull { it.id == id } ?: P1080
        fun normalizeFps(fps: Int): Int = fps.takeIf { it in ALLOWED_FPS } ?: 60
    }
}

internal data class ProfileAck(val requestId: Int, val profileId: String, val targetFps: Int, val status: String)

internal sealed class PeerNotice(val displayId: String) {
    class Display(id: String, val imeText: Boolean) : PeerNotice(id)
    class Focus(id: String, val seq: Long, val editable: Boolean) : PeerNotice(id)
}

internal object PeerWire {
    private val displayId = Regex("-?[0-9]{1,15}")

    private fun JsonObject.text(key: String) = get(key)?.takeIf {
        it.isJsonPrimitive && it.asJsonPrimitive.isString
    }?.asString

    private fun JsonObject.number(key: String) = get(key)?.takeIf {
        it.isJsonPrimitive && it.asJsonPrimitive.isNumber
    }?.asString?.toIntOrNull()

    private fun JsonObject.current(attempt: IceAttempt) =
        if (has("iceGeneration")) number("iceGeneration") == attempt.generation else attempt.generation == 0

    private fun envelope(attempt: IceAttempt) = JsonObject().apply {
        addProperty("iceGeneration", attempt.generation)
        addProperty("icePhase", attempt.phase)
    }

    fun offer(sdp: String, attempt: IceAttempt = IceAttempt(false)) = envelope(attempt).apply {
        add("sdp", JsonObject().apply {
            addProperty("type", "offer")
            addProperty("sdp", sdp)
        })
    }

    fun candidate(ice: IceCandidate?, attempt: IceAttempt = IceAttempt(false)) = envelope(attempt).apply {
        add("candidate", ice?.let {
            JsonObject().apply {
                addProperty("candidate", it.sdp)
                addProperty("sdpMid", it.sdpMid)
                addProperty("sdpMLineIndex", it.sdpMLineIndex)
            }
        })
    }

    fun answer(payload: JsonObject, attempt: IceAttempt = IceAttempt(false)): String? {
        if (!payload.current(attempt)) return null
        val sdp = payload["sdp"]?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        return sdp.text("sdp")?.takeIf { sdp.text("type") == "answer" && it.isNotBlank() }
    }

    fun readCandidate(payload: JsonObject, attempt: IceAttempt = IceAttempt(false)): IceCandidate? {
        if (!payload.current(attempt)) return null
        // The null end marker has no candidate to pass to libwebrtc's Android API.
        val ice = payload["candidate"]?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val line = ice.text("candidate")?.takeIf { it.startsWith("candidate:") } ?: return null
        val index = ice.number("sdpMLineIndex")?.takeIf { it >= 0 } ?: return null
        return IceCandidate(ice.text("sdpMid") ?: "", index, line)
    }

    fun endOfCandidates(payload: JsonObject, attempt: IceAttempt) =
        payload.current(attempt) && payload["candidate"]?.isJsonNull == true

    fun display(json: String) = (notice(json) as? PeerNotice.Display)?.displayId

    fun setProfile(requestId: Int, profile: VideoProfile, targetFps: Int): String = JsonObject().apply {
        addProperty("kind", "control")
        addProperty("action", "set-profile")
        addProperty("requestId", requestId)
        addProperty("profileId", profile.id)
        addProperty("targetFps", VideoProfile.normalizeFps(targetFps))
    }.toString()

    fun profileResult(json: String): ProfileAck? {
        val msg = runCatching { JsonParser.parseString(json).asJsonObject }.getOrNull() ?: return null
        if (msg.text("kind") != "control" || msg.text("action") != "profile-result") return null
        val reqId = msg.number("requestId")?.takeIf { it > 0 } ?: return null
        val profileId = msg.text("profileId")?.takeIf { id -> VideoProfile.entries.any { it.id == id } } ?: return null
        val fps = msg.number("targetFps")?.takeIf { it in VideoProfile.ALLOWED_FPS } ?: return null
        val status = msg.text("status")?.takeIf { it in setOf("applied", "failed", "timeout") } ?: return null
        return ProfileAck(reqId, profileId, fps, status)
    }

    fun notice(json: String): PeerNotice? {
        val msg = runCatching { JsonParser.parseString(json).asJsonObject }.getOrNull() ?: return null
        if (msg.text("kind") != "control") return null
        val id = msg.text("displayId")?.takeIf(displayId::matches) ?: return null
        fun flag(name: String) = msg[name]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean
        return when (msg.text("action")) {
            "display" -> PeerNotice.Display(id, flag("imeText") == true)
            "keyboard-focus" -> {
                val seq = msg["seq"]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                    ?.asString?.toLongOrNull()?.takeIf { it > 0 } ?: return null
                PeerNotice.Focus(id, seq, flag("editable") ?: return null)
            }
            else -> null
        }
    }

    private fun selectedPair(reports: Map<String, RTCStats>): RTCStats? {
        val selected = reports.values.firstNotNullOfOrNull {
            if (it.type == "transport") it.members["selectedCandidatePairId"] as? String else null
        } ?: return null
        return reports[selected]?.takeIf { it.type == "candidate-pair" }
    }

    fun summary(reports: Map<String, RTCStats>): String? {
        val pair = selectedPair(reports) ?: return null
        val candidates = candidateTypes(pair, reports) ?: return null
        val rtt = pair.members["currentRoundTripTime"] as? Number
        val video = reports.values.firstOrNull { it.type == "inbound-rtp" && it.members["kind"] == "video" }
        val fps = video?.members?.get("framesPerSecond") as? Number
        return listOfNotNull(routeLabel(candidates),
            rtt?.toDouble()?.takeIf { it.isFinite() && it >= 0 }?.let { (it * 1000).roundToInt().toString() + " ms" },
            fps?.toDouble()?.takeIf { it.isFinite() && it >= 0 }?.let { it.roundToInt().toString() + " fps" },
            "手机 ${candidates.first} / 电脑 ${candidates.second}"
        ).joinToString(" · ")
    }

    private val iceTypes = setOf("host", "srflx", "prflx", "relay")
    private fun candidateTypes(pair: RTCStats, reports: Map<String, RTCStats>): Pair<String, String>? {
        fun type(key: String) = (pair.members[key] as? String)?.let { reports[it]?.members?.get("candidateType") as? String }
            ?.takeIf { it in iceTypes }
        return (type("localCandidateId") ?: return null) to (type("remoteCandidateId") ?: return null)
    }

    private fun routeLabel(types: Pair<String, String>) =
        if (types.first == "relay" || types.second == "relay") "TURN 中继" else "P2P 直连"

    fun route(reports: Map<String, RTCStats>) = selectedPair(reports)?.let { candidateTypes(it, reports) }?.let(::routeLabel)
}

/** setRemoteDescription is asynchronous even when a valid answer has already arrived. */
internal class RemoteIce(private val submit: (IceCandidate) -> Unit) {
    private val early = mutableListOf<IceCandidate>()
    private var ready = false

    fun add(candidate: IceCandidate) {
        if (ready) submit(candidate) else if (early.size < 256) early.add(candidate)
    }

    fun descriptionSet() {
        ready = true
        early.forEach(submit)
        early.clear()
    }
}
