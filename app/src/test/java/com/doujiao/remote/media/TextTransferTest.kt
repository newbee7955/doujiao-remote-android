package com.doujiao.remote.media

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class TextTransferTest {
    private val sent = mutableListOf<ByteArray>()
    private var state = TextState.OFF
    private val link = TextTransfer({ sent.add(it) }, { state = it })
    private fun policy(enabled: String) = frame("""{"t":"receive-policy","clipboard":{"text":$enabled}}""")
    private fun frame(json: String): ByteArray {
        val body = json.toByteArray()
        return ByteBuffer.allocate(5 + body.size).put(1).putInt(body.size).put(body).array()
    }
    private fun read(bytes: ByteArray): JsonObject {
        val b = ByteBuffer.wrap(bytes)
        assertEquals(1, b.get().toInt())
        assertEquals(bytes.size - 5, b.int)
        return JsonParser.parseString(String(bytes, 5, bytes.size - 5, Charsets.UTF_8)).asJsonObject
    }

    @Test fun phoneDeclinesInboundClipboardAndRequiresLiteralTextGrant() {
        link.open()
        val hello = read(sent.single())
        assertEquals("receive-policy", hello["t"].asString)
        assertFalse(hello["receiveFiles"].asBoolean)
        assertTrue(hello["clipboard"].asJsonObject.entrySet().all { !it.value.asBoolean })
        for (grant in listOf("false", "1", "\"true\"", "null")) {
            link.receive(policy(grant))
            assertFalse(link.send("你好"))
        }
        assertEquals(1, sent.size)
    }

    @Test fun exactUnicodeAndNewlinesNeedExplicitPaste() {
        link.open()
        link.receive(policy("true"))
        assertEquals(TextState.READY, state)
        val value = " 手机中文🙂 你好！\nA\tB，世界！" + "字".repeat(128)
        assertTrue(link.send(value))
        assertEquals(value, read(sent[1])["text"].asString)
        assertEquals("clip-text", read(sent[1])["t"].asString)
        assertEquals("ping", read(sent[2])["t"].asString)
        assertEquals(TextState.SENDING, state)
        assertFalse(link.send(value))
        link.receive(frame("""{"t":"pong"}"""))
        assertEquals(TextState.DELIVERED, state)
        assertEquals(3, sent.size)
        link.receive(policy("false"))
        assertEquals(TextState.OFF, state)
        assertFalse(link.send(value))
    }

    @Test fun rejectsBadFramesOversizedTextAndStaleAcks() {
        link.open()
        val ok = policy("true")
        link.receive(ok.copyOf(4))
        link.receive(ok + 0)
        link.receive(ok.clone().apply { this[0] = 2 })
        link.receive(frame("""{"t":"clip-text","text":"ignored"}"""))
        assertEquals(TextState.OFF, state)
        link.receive(ok)
        assertFalse(link.send(""))
        assertFalse(link.send("a".repeat(2049)))
        assertFalse(link.send("a\u0000b"))
        assertFalse(link.send("\uD800"))
        assertEquals(1, sent.size)
        assertTrue(link.send("中文"))
        link.close()
        link.receive(frame("""{"t":"pong"}"""))
        link.receive(ok)
        assertEquals(TextState.OFF, state)
        assertFalse(link.send("stale"))
    }

    @Test fun timeoutOrRevocationInvalidatesDelayedPong() {
        link.open()
        link.receive(policy("true"))
        assertTrue(link.send("第一段"))
        link.timeout()
        assertEquals(TextState.UNCONFIRMED, state)
        assertFalse(link.send("第二段"))
        link.receive(frame("""{"t":"pong"}"""))
        assertEquals(TextState.READY, state)
        assertTrue(link.send("第二段"))
        link.receive(policy("false"))
        link.receive(policy("true"))
        link.receive(frame("""{"t":"pong"}"""))
        assertEquals(TextState.READY, state)
    }

    @Test fun transportFailureNeverSignalsDelivery() {
        val failed = TextTransfer({ false }, { state = it })
        failed.open()
        failed.receive(policy("true"))
        assertFalse(failed.send("失败"))
        assertNotEquals(TextState.DELIVERED, state)
    }
}
