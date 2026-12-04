package com.doujiao.remote.account

import com.doujiao.remote.identity.DeviceIdentity
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okio.buffer
import okio.source
import java.net.ServerSocket
import java.net.InetAddress
import javax.crypto.KeyGenerator
import org.junit.Assert.*
import org.junit.Test

class AccountTest {
    @Test fun endpointsAreOriginScopedAndRejectCleartextOrCredentials() {
        assertEquals("https://example.org:9443", accountOrigin("wss://EXAMPLE.org:9443/custom/path?auth=private"))
        assertEquals("https://example.org", accountOrigin("wss://example.org:443/ws"))
        assertNull(accountOrigin("wss://secret@example.org/path"))
        assertNull(accountOrigin("ws://127.0.0.1:9876/path"))
        assertNull(accountOrigin("ws://127.0.0.1.example.org:9876/path", true))
        assertNull(accountOrigin("ws://example.org/ws", true))
        assertEquals("http://127.0.0.1:9876", accountOrigin("ws://127.0.0.1:9876/ws", true))
    }

    @Test fun aSessionEncryptedForOneOriginWillNotDecryptAtAnother() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val sealed = TokenCipher.encrypt(key, "https://one.test", "secret-token")
        assertFalse(sealed.decodeToString().contains("secret-token"))
        assertEquals("secret-token", TokenCipher.decrypt(key, "https://one.test", sealed))
        assertThrows(Exception::class.java) { TokenCipher.decrypt(key, "https://two.test", sealed) }
        sealed[sealed.lastIndex] = (sealed.last().toInt() xor 1).toByte()
        assertThrows(Exception::class.java) { TokenCipher.decrypt(key, "https://one.test", sealed) }
    }

    @Test fun accountWorkflowUsesOnlyRealEndpointsAndSignsExplicitBinding() {
        val phone = DeviceIdentity.generate()
        val pc = DeviceIdentity.generate()
        val received = mutableListOf<Triple<String,String?,JsonObject>>()
        val challenge = "0123456789abcdef0123456789abcdef"
        val server = LoopbackServer { method, path, auth, raw ->
            val body = raw.takeIf { it.isNotBlank() }?.let { JsonParser.parseString(it).asJsonObject } ?: JsonObject()
            received.add(Triple("$method $path", auth, body))
            val response = when (path) {
                "/v1/account/login" -> """{"token":"example-session","email":"user@example.org"}"""
                "/v1/account/me" -> """{"email":"user@example.org"}"""
                "/v1/account/devices/challenge" -> """{"challenge":"$challenge"}"""
                "/v1/account/devices" -> JsonObject().apply { add("devices", JsonArray().apply {
                    for ((id,kind,online) in listOf(Triple(phone,"android",true), Triple(pc,"windows",true))) add(JsonObject().apply {
                        addProperty("deviceCode",id.code.replace(" ", "")); addProperty("publicKey",id.publicKey)
                        addProperty("kind",kind); addProperty("name",kind); addProperty("online",online); addProperty("lastSeenAt",555)
                    })
                }) }.toString()
                else -> "{}"
            }
            HttpReply(200, response)
        }

        try {
            val api = AccountApi("ws://127.0.0.1:${server.port}/signal?ignored=yes", true)
            api.sendCode("user@example.org", false, "invite1")
            api.complete("user@example.org", "123456", "register-pass", false)
            api.sendCode("user@example.org", true, "")
            api.complete("user@example.org", "123456", "reset-pass", true)
            val login = api.login("user@example.org", "reset-pass")
            assertEquals("user@example.org", api.me(login.token))
            assertEquals(listOf("windows"), api.devices(login.token).filter { it.availableComputer }.map { it.kind })
            assertTrue(received.none { "bind" in it.first })
            api.bind(login.token, phone, "我的手机")
            api.logout(login.token)
            assertEquals(listOf("POST register/code","POST register/complete","POST reset/code","POST reset/complete","POST login","GET me","GET devices","POST devices/challenge","POST devices/bind","POST logout"), received.map { it.first.replace("/v1/account/", "") })
            assertTrue(received.take(5).all { it.second == null })
            assertTrue(received.drop(5).all { it.second == "Bearer example-session" })
            assertEquals("invite1", received[0].third["invite"].asString)
            assertEquals("reset-pass", received[3].third["password"].asString)
            val bind = received[8].third
            assertEquals("android", bind["kind"].asString)
            val signedCode = bind["deviceCode"].asString
            assertEquals(phone.code.replace(" ", ""), signedCode.replace(" ", ""))
            assertTrue(DeviceIdentity.verify(phone.publicKey, """["doujiao-account-bind-v1","$challenge","$signedCode","android"]""", bind["signature"].asString))
        } finally { server.close() }
    }

    @Test fun redirectNeverReceivesBearerToken() {
        var destinationReached = false
        val server = LoopbackServer { _, path, _, _ ->
            if (path == "/v1/account/me") HttpReply(307, "", "Location: /redirected\r\n")
            else { destinationReached = true; HttpReply(403, "") }
        }

        try {
            val api = AccountApi("ws://127.0.0.1:${server.port}/signal", true)
            assertThrows(AccountFailure::class.java) { api.me("example-session") }
            assertFalse(destinationReached)
        } finally { server.close() }
    }
}
internal data class HttpReply(val status: Int, val json: String, val headers: String = "")
internal class LoopbackServer(private val reply: (String,String,String?,String) -> HttpReply) : AutoCloseable {
    private val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
    val port = server.localPort
    private val thread = kotlin.concurrent.thread(isDaemon = true) {
        while (!server.isClosed) {
            val socket = try { server.accept() } catch (_: java.net.SocketException) { break }
            socket.use {
                val source = it.getInputStream().source().buffer()
                val (method, path) = source.readUtf8LineStrict().split(' ')
                val headers = mutableMapOf<String,String>()
                while (true) {
                    val line = source.readUtf8LineStrict()
                    if (line.isEmpty()) break
                    headers[line.substringBefore(':').lowercase()] = line.substringAfter(':').trim()
                }
                val result = reply(method, path, headers["authorization"], source.readUtf8(headers["content-length"]?.toLong() ?: 0))
                val bytes = result.json.toByteArray()
                val head = "HTTP/1.1 ${result.status} Reply\r\nConnection: close\r\n${result.headers}Content-Length: ${bytes.size}\r\n\r\n"
                it.getOutputStream().apply { write(head.toByteArray()); write(bytes); flush() }
            }
        }
    }
    override fun close() { server.close(); thread.join(2000) }
}
