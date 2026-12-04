package com.doujiao.remote.wire

import com.google.gson.JsonArray
import com.google.gson.JsonObject

internal object WireCodec {
    fun registrationMessage(code: String, timestamp: Long, challenge: String) =
        JsonArray().apply {
            add("doujiao-register-v2")
            add(code)
            add(timestamp)
            add(challenge)
        }.toString()

    fun peerMessage(envelope: JsonObject): String {
        val serialized = JsonArray().apply {
            add("doujiao-peer-v2")
            add(envelope["v"])
            add(envelope["type"])
            add(envelope["from"])
            add(envelope["to"])
            add(envelope["timestamp"])
            add(envelope["payload"])
        }.toString()
        // JSON.stringify leaves line/paragraph separators unescaped. A doubled backslash
        // represents literal text, so replacing every "\u2028" would change signed SDP.
        return separators.replace(serialized) { match ->
            when (match.value.last()) {
                '8' -> "\u2028"
                '9' -> "\u2029"
                else -> match.value
            }
        }
    }

    private val separators = Regex("""\\(?:\\|u202[89])""")
}
