package com.doujiao.remote.session

import com.doujiao.remote.normalizeDeviceCode
import java.net.URI

fun canControl(requested: String, granted: String?) = requested == "control" && granted == "control"

data class Request(val id: String, val peer: String, val permission: String, val accountLeaseId: String? = null) {
    fun matches(from: String, session: String?) =
        session == id && normalizeDeviceCode(from) == peer.replace(" ", "")
}

fun publicAddress(input: String): String? = runCatching {
    val uri = URI(input.trim())
    require(uri.scheme == "wss" && !uri.host.isNullOrEmpty() && uri.rawUserInfo == null)
    require(uri.rawFragment == null && (uri.port == -1 || uri.port in 1..65535))
    uri.toASCIIString().substringBefore('?')
}.getOrNull()
