package com.doujiao.remote.media

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import java.nio.ByteBuffer

enum class TextState { OFF, READY, SENDING, DELIVERED, UNCONFIRMED }

/** A send-only client for the desktop's ordered doujiao-data transfer protocol. */
internal class TextTransfer(
    private val write: (ByteArray) -> Boolean,
    private val report: (TextState) -> Unit
) {
    private var opened = false
    private var allowed = false
    private var pending = false
    private var state = TextState.OFF
    private fun update(next: TextState) {
        state = next
        report(next)
    }

    fun open() {
        if (opened) return
        // Explicitly decline all incoming transfers, including clipboard synchronization.
        opened = write(frame(JsonObject().apply {
            addProperty("t", "receive-policy")
            addProperty("receiveFiles", false)
            add("clipboard", JsonObject().apply {
                for (name in listOf("text", "image", "file")) addProperty(name, false)
            })
        }))
    }

    fun receive(bytes: ByteArray) {
        if (!opened || bytes.size !in 6..1024) return
        val buffer = ByteBuffer.wrap(bytes)
        if (buffer.get().toInt() != 1 || buffer.int != bytes.size - 5) return
        val json = runCatching {
            JsonParser.parseString(Charsets.UTF_8.newDecoder().decode(buffer).toString()).asJsonObject
        }.getOrNull() ?: return
        when (json["t"]) {
            JsonPrimitive("receive-policy") -> {
                val flags = json["clipboard"]?.takeIf { it.isJsonObject }?.asJsonObject
                val granted = flags?.get("text") == JsonPrimitive(true)
                if (granted == allowed) return
                allowed = granted
                update(when {
                    !granted -> TextState.OFF
                    pending -> TextState.UNCONFIRMED
                    else -> TextState.READY
                })
            }
            JsonPrimitive("pong") -> if (pending) {
                pending = false
                // Ordered pong only confirms receipt. It cannot confirm a successful OS clipboard write.
                if (allowed) update(if (state == TextState.SENDING) TextState.DELIVERED else TextState.READY)
            }
        }
    }

    fun send(value: String): Boolean {
        if (!opened || !allowed || pending || value.isEmpty() || value.length > MAX_TEXT ||
            '\u0000' in value || !Charsets.UTF_8.newEncoder().canEncode(value)) return false
        val text = frame(JsonObject().apply {
            addProperty("t", "clip-text")
            addProperty("text", value)
        })
        if (!write(text)) return false
        pending = true
        if (write(frame(JsonObject().apply { addProperty("t", "ping") }))) {
            update(TextState.SENDING)
        } else update(TextState.UNCONFIRMED)
        return true
    }

    fun timeout() {
        if (state == TextState.SENDING) update(TextState.UNCONFIRMED)
    }

    fun close() {
        opened = false
        allowed = false
        pending = false
        update(TextState.OFF)
    }

    private fun frame(json: JsonObject): ByteArray {
        val body = json.toString().toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(body.size + 5).put(1).putInt(body.size).put(body).array()
    }

    companion object { const val MAX_TEXT = 2048 }
}
