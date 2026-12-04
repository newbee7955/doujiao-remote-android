package com.doujiao.remote.account

import com.doujiao.remote.identity.DeviceIdentity
import com.doujiao.remote.normalizeDeviceCode
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** The account service lives at the origin. Never copy signaling credentials, path or query to HTTP. */
internal fun accountOrigin(signal: String, debugLoopback: Boolean = false): String? = runCatching {
    val uri = URI(signal.trim())
    require(uri.rawUserInfo == null && uri.rawFragment == null && !uri.host.isNullOrEmpty())
    require(uri.port == -1 || uri.port in 1..65535)
    val scheme = when {
        uri.scheme == "wss" -> "https"
        debugLoopback && uri.scheme == "ws" && uri.host.lowercase() in setOf("localhost", "127.0.0.1", "[::1]") -> "http"
        else -> error("unsupported signal scheme")
    }
    val parsed = "$scheme://${uri.rawAuthority}/".toHttpUrl()
    parsed.toString().removeSuffix("/")
}.getOrNull()

internal class AccountLogin(val token: String, val email: String)
internal data class AccountDevice(val deviceCode: String, val publicKey: String, val name: String,
                                  val kind: String, val online: Boolean, val lastSeenAt: Long?) {
    val availableComputer get() = kind == "windows" && online
}
internal class AccountFailure(val status: Int, val apiCode: String = "") : IOException("Account request failed ($status)") {
    val needsHuman get() = status == 428 && apiCode == "HUMAN_REQUIRED"
}
internal enum class HumanPurpose(val route: String) { Login("login"), Register("register"), Reset("reset") }
internal fun validVoucher(text: String) = text.trim().matches(Regex("[a-fA-F0-9]{24}"))
private fun JsonObject.withProof(proof: String?): JsonObject = apply {
    if (proof != null) {
        require(validVoucher(proof))
        addProperty("humanProof", proof.trim().lowercase())
    }
}
internal fun json(vararg fields: Pair<String,String>) = JsonObject().apply {
    fields.forEach { (key, value) -> addProperty(key, value) }
}

internal class AccountApi(signal: String, debugLoopback: Boolean = false) {
    val origin = requireNotNull(accountOrigin(signal, debugLoopback))
    fun humanUrl(purpose: HumanPurpose) = "$origin/v1/account/human?purpose=${purpose.route}"
    private companion object {
        val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(15, TimeUnit.SECONDS)
            .connectTimeout(6, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
        val jsonType = "application/json; charset=utf-8".toMediaType()
    }

    internal fun call(path: String, token: String? = null, body: JsonObject? = null): JsonObject {
        require(path.matches(Regex("[a-z0-9/-]+")))
        val req = Request.Builder().url("$origin/v1/account/$path").header("Cache-Control", "no-store")
        if (token != null) req.header("Authorization", "Bearer $token")
        if (body != null) req.post(body.toString().toRequestBody(jsonType))
        return http.newCall(req.build()).execute().use { response ->
            val source = response.body?.source()
            if (source?.request(1024L * 1024 + 1) == true) throw AccountFailure(response.code)
            val raw = source?.readUtf8().orEmpty()
            if (!response.isSuccessful) {
                val code = runCatching { JsonParser.parseString(raw).asJsonObject["error"].asString }.getOrNull()
                throw AccountFailure(response.code, code.orEmpty().take(64))
            }
            if (raw.isBlank()) JsonObject() else JsonParser.parseString(raw).asJsonObject
        }
    }

    fun sendCode(email: String, reset: Boolean, invite: String, humanProof: String? = null) {
        val body = json("email" to email.trim()).withProof(humanProof)
        if (!reset && invite.isNotBlank()) body.addProperty("invite", invite.trim())
        call((if (reset) "reset" else "register") + "/code", body = body)
    }
    fun complete(email: String, code: String, password: String, reset: Boolean) {
        call((if (reset) "reset" else "register") + "/complete", body = json(
            "email" to email.trim(), "code" to code.trim(), "password" to password))
    }
    fun login(email: String, password: String, humanProof: String? = null): AccountLogin {
        val res = call("login", body = json("email" to email.trim(), "password" to password).withProof(humanProof))
        val token = res["token"].asString
        require(token.isNotBlank() && token.length <= 4096)
        return AccountLogin(token, res["email"].asString)
    }
    fun me(token: String) = call("me", token)["email"].asString
    fun unbind(token: String, publicKey: String) { call("devices/unbind", token, json("publicKey" to publicKey)) }
    fun revoke(token: String, grantId: String) { call("grants/revoke", token, json("grantId" to grantId)) }
    fun logout(token: String) { call("logout", token, JsonObject()) }
    fun devices(token: String): List<AccountDevice> = call("devices", token)["devices"].asJsonArray.mapNotNull {
        val device = it.asJsonObject
        val code = normalizeDeviceCode(device["deviceCode"].asString) ?: return@mapNotNull null
        val publicKey = device["publicKey"].asString
        if (publicKey.length != 60 || runCatching { normalizeDeviceCode(DeviceIdentity.codeOf(publicKey)) }.getOrNull() != code) return@mapNotNull null
        AccountDevice(code, publicKey, device["name"].asString.take(80), device["kind"].asString,
            device["online"].asBoolean, device["lastSeenAt"]?.takeUnless { it.isJsonNull }?.asLong)
    }
    fun resumeBinding(token: String, phone: DeviceIdentity, owned: List<AccountDevice>): Boolean {
        val existing = owned.firstOrNull { it.kind == "android" && it.publicKey == phone.publicKey } ?: return false
        bindDevice(token, phone, existing.name, existingOnly = true)
        return true
    }
    fun bind(token: String, phone: DeviceIdentity, name: String) = bindDevice(token, phone, name, existingOnly = false)
    private fun bindDevice(token: String, phone: DeviceIdentity, name: String, existingOnly: Boolean) {
        val challenge = call("devices/challenge", token, JsonObject())["challenge"].asString
        require(challenge.matches(Regex("[a-zA-Z0-9_=-]{16,256}")))
        val code = requireNotNull(normalizeDeviceCode(phone.code))
        val purpose = if (existingOnly) "doujiao-account-reprove-v1" else "doujiao-account-bind-v1"
        val signed = JsonArray().apply { listOf(purpose, challenge, code, "android").forEach(::add) }
        call("devices/bind", token, json("challenge" to challenge, "deviceCode" to code, "publicKey" to phone.publicKey,
            "signature" to phone.sign(signed.toString()), "kind" to "android", "name" to name).apply {
                if (existingOnly) addProperty("existingOnly", true)
            })
    }
}
