package com.doujiao.remote.account

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class ManagementTest {
    @Test fun highRiskLoginUsesKnownOriginAndFreshVoucherOnlyInRequestBody() {
        val voucher = "0123456789abcdef01234567"
        val sent = mutableListOf<Pair<String,String>>()
        val server = LoopbackServer { _, path, _, raw ->
            sent += path to raw
            val supplied = JsonParser.parseString(raw).asJsonObject["humanProof"]?.asString
            if (supplied == voucher) HttpReply(200,"""{"email":"owner@example.invalid","token":"token"}""")
            else HttpReply(428,"""{"error":"HUMAN_REQUIRED","url":"https://untrusted.invalid/other"}""")
        }
        try {
            val api = AccountApi("ws://127.0.0.1:${server.port}/signal?secret=1", true)
            val failure = assertThrows(AccountFailure::class.java) { api.login("me@example.invalid","test") }
            assertTrue(failure.needsHuman)
            assertEquals("http://127.0.0.1:${server.port}/v1/account/human?purpose=login", api.humanUrl(HumanPurpose.Login))
            assertEquals("token",api.login("me@example.invalid","test",voucher).token)
            api.sendCode("me@example.invalid",false,"invite",voucher)
            api.sendCode("me@example.invalid",true,"",voucher)
            assertTrue(sent.none { voucher in it.first })
            assertFalse(sent.first().second.contains("humanProof"))
            assertTrue(sent.drop(1).all { JsonParser.parseString(it.second).asJsonObject["humanProof"].asString == voucher })
            assertFalse(AccountFailure(429,"HUMAN_REQUIRED").needsHuman)
            assertFalse(AccountFailure(428,"OTHER").needsHuman)
            assertThrows(IllegalArgumentException::class.java) { api.login("me@example.invalid","test","https://untrusted.invalid") }
        } finally { server.close() }
    }
    @Test fun freshLoginOnlyReprovesAnAlreadyOwnedAndroidFullKey() {
        val phone = com.doujiao.remote.identity.DeviceIdentity.generate()
        val existingOnly = mutableListOf<Boolean>()
        var reject = false
        val server = LoopbackServer { _, path, _, raw -> when (path.substringAfterLast('/')) {
            "challenge" -> HttpReply(200,"""{"challenge":"0123456789abcdef0123456789abcdef"}""")
            "bind" -> {
                val proof = JsonParser.parseString(raw).asJsonObject
                val restore = proof["existingOnly"]?.asBoolean == true
                val signed = com.google.gson.JsonArray().apply {
                    add(if (restore) "doujiao-account-reprove-v1" else "doujiao-account-bind-v1")
                    add(proof["challenge"]); add(proof["deviceCode"]); add("android")
                }
                assertTrue(com.doujiao.remote.identity.DeviceIdentity.verify(phone.publicKey,signed.toString(),proof["signature"].asString))
                existingOnly += restore
                if (reject) HttpReply(409,"""{"error":"DEVICE_UNAVAILABLE"}""") else HttpReply(200,"{}")
            }
            else -> HttpReply(404,"{}")
        } }
        try {
            val api = AccountApi("ws://127.0.0.1:${server.port}/signal",true)
            val listed = AccountDevice(phone.code,phone.publicKey,"旧手机","android",false,null)
            assertFalse(api.resumeBinding("test",phone,listOf(listed.copy(publicKey = "different"))))
            assertFalse(api.resumeBinding("test",phone,listOf(listed.copy(kind = "windows"))))
            assertTrue(existingOnly.isEmpty())
            assertTrue(api.resumeBinding("test",phone,listOf(listed)))
            assertEquals(listOf(true),existingOnly)
            reject = true
            val conflict = assertThrows(AccountFailure::class.java) { api.resumeBinding("test",phone,listOf(listed)) }
            assertEquals("DEVICE_UNAVAILABLE",conflict.apiCode)
            assertEquals(listOf(true,true),existingOnly)
            reject = false
            api.bind("test",phone,"explicit")
            assertEquals(listOf(true,true,false),existingOnly)
        } finally { server.close() }
    }

    @Test fun memberManagementSendsOnlySelectedIdentifiersWithBearer() {
        val sent = mutableListOf<Triple<String,String?,String>>()
        val server = LoopbackServer { _, path, auth, raw -> sent += Triple(path,auth,raw); HttpReply(200,"{}") }
        try {
            val api = AccountApi("ws://127.0.0.1:${server.port}/signal", true)
            api.unbind("test-token","full-public-key"); api.revoke("test-token","grant-id")
            assertEquals(listOf("/v1/account/devices/unbind","/v1/account/grants/revoke"),sent.map { it.first })
            assertTrue(sent.all { it.second == "Bearer test-token" })
            assertEquals("full-public-key",JsonParser.parseString(sent[0].third).asJsonObject["publicKey"].asString)
            assertEquals("grant-id",JsonParser.parseString(sent[1].third).asJsonObject["grantId"].asString)
        } finally { server.close() }
    }
}
