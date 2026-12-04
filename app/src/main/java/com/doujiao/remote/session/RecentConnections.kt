package com.doujiao.remote.session

import com.doujiao.remote.normalizeDeviceCode
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser

internal data class RecentComputer(val address: String, val device: String, val time: Long)

/** Only a public signaling URL, the remote computer's code and the last successful connection time. */
internal class RecentConnections(saved: String = "") {
    var entries: List<RecentComputer> = emptyList()
        private set

    init {
        if (saved.isNotBlank()) {
            val items = runCatching { JsonParser.parseString(saved).asJsonArray }.getOrNull()
            items?.take(20)?.asReversed()?.forEach { item ->
                runCatching {
                    val obj = item.asJsonObject
                    record(obj["address"].asString, obj["device"].asString, obj["time"].asLong)
                }
            }
        }
    }

    fun record(address: String, device: String, time: Long) {
        val url = publicAddress(address) ?: return
        val code = normalizeDeviceCode(device) ?: return
        if (time <= 0) return
        entries = (listOf(RecentComputer(url, code, time)) +
            entries.filterNot { it.address == url && it.device == code }).take(20)
    }

    fun remove(item: RecentComputer) { entries = entries - item }
    fun clear() { entries = emptyList() }

    fun encode() = JsonArray().apply {
        for (item in entries) add(JsonObject().apply {
            addProperty("address", item.address)
            addProperty("device", item.device)
            addProperty("time", item.time)
        })
    }.toString()
}
