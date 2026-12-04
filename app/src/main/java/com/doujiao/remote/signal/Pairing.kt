package com.doujiao.remote.signal

import com.doujiao.remote.normalizeDeviceCode
import com.google.gson.JsonArray
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

fun pairingProof(code: String, from: String, to: String, sessionId: String, nonce: String): String {
    require(code.matches(Regex("[0-9]{6}")))
    val message = JsonArray().apply {
        add("pair-v2")
        add(requireNotNull(normalizeDeviceCode(from)))
        add(requireNotNull(normalizeDeviceCode(to)))
        add(sessionId)
        add(nonce)
    }
    val mac = Mac.getInstance("HmacSHA256")
    val bytes = code.toByteArray()
    try {
        mac.init(SecretKeySpec(bytes, "HmacSHA256"))
    } finally {
        bytes.fill(0)
    }
    return mac.doFinal(message.toString().toByteArray()).joinToString("") { "%02x".format(it) }
}
