package com.doujiao.remote.session

import org.junit.Assert.*
import org.junit.Test

class RecentConnectionsTest {
    @Test fun lastSuccessfulConnectionWinsPerServiceAndNeverPersistsQueries() {
        val history = RecentConnections()
        history.record("wss://first/v1/signal?secret=private", "123 456 789", 1)
        history.record("wss://second", "123456789", 2)
        history.record("wss://first/v1/signal", "123456789", 3)
        assertFalse(history.encode().contains("private"))
        val restored = RecentConnections(history.encode())
        assertEquals(listOf(3L, 2L), restored.entries.map { it.time })
        assertEquals("123456789", restored.entries.first().device)
        restored.remove(restored.entries.first())
        assertEquals("wss://second", restored.entries.single().address)
        restored.clear()
        assertTrue(RecentConnections(restored.encode()).entries.isEmpty())
    }

    @Test fun boundedAndMalformedEntriesIgnored() {
        val history = RecentConnections("{broken")
        history.record("wss://user:pass@server", "123456789", 1)
        history.record("wss://server", "bad", 2)
        assertTrue(history.entries.isEmpty())
        repeat(25) { history.record("wss://server", (100000000 + it).toString(), it + 10L) }
        assertEquals(20, history.entries.size)
        assertEquals("100000024", history.entries.first().device)
        assertEquals(history.entries, RecentConnections(history.encode()).entries)
    }
}
