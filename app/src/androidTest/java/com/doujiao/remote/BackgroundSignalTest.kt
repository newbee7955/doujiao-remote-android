package com.doujiao.remote

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import com.doujiao.remote.session.RemoteModel
import java.net.InetAddress
import java.net.ServerSocket
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundSignalTest {
    @Test fun stoppingActivityKeepsPendingSignalUntilExplicitDisconnect() {
        // Hold the local handshake open. No TLS trust override or external address is needed.
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var model: RemoteModel
                scenario.onActivity {
                    model = ViewModelProvider(it)[RemoteModel::class.java]
                    model.register("wss://127.0.0.1:${server.localPort}")
                    assertTrue(model.registering)
                }
                scenario.moveToState(Lifecycle.State.CREATED)
                scenario.moveToState(Lifecycle.State.RESUMED)
                scenario.onActivity {
                    assertSame(model, ViewModelProvider(it)[RemoteModel::class.java])
                    assertTrue("onStop cancelled the signal handshake", model.registering)
                    assertFalse(model.allowInput)
                    model.shutdown()
                    assertFalse(model.registering)
                    assertTrue(model.localCode.isEmpty())
                }
            }
        }
    }
}
