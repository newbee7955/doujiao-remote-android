package com.doujiao.remote.account

import com.doujiao.remote.identity.DeviceIdentity
import com.doujiao.remote.signal.SignalClient
import com.doujiao.remote.signal.SignalProtocol
import com.doujiao.remote.signal.TurnConfig
import com.google.gson.JsonObject
import okhttp3.*
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Run via the desktop repository's services/remote-assist-signal/tests/android-interop.test.mjs, never against production. */
class AndroidAccountInteropTest {
    @Test fun windowsAndAndroidShareOnlyTheApprovedLease() {
        val port = System.getenv("DOUJIAO_INTEROP_PORT")?.toIntOrNull()
        assumeTrue(port != null && port in 1..65535)
        val url = "ws://127.0.0.1:$port/v1/signal"
        val api = AccountApi(url, true)
        val phone = DeviceIdentity.generate()
        val token = api.login("interop@example.invalid", System.getenv("DOUJIAO_INTEROP_PASSWORD")).token
        api.bind(token, phone, "Android interop")
        val target = api.devices(token).single { it.name == "Windows interop" && it.availableComputer }
        val registered = CountDownLatch(1)
        val revoked = CountDownLatch(1)
        val sid = "s_" + UUID.randomUUID()
        var expectedLease = ""
        val stack = OkHttpClient()
        lateinit var protocol: SignalProtocol
        val listener = object : SignalClient.Listener {
            override fun onRegistered(code:String,turn:TurnConfig?) { registered.countDown() }
            override fun onSignal(type:String,from:String,payload:JsonObject) {}
            override fun onFailure(reason:String) {}
            override fun onTurn(turn:TurnConfig) {}
            override fun onLeaseRevoked(leaseId:String,sessionId:String) { if(leaseId==expectedLease && sessionId==sid) revoked.countDown() }
        }
        val socket=stack.newWebSocket(Request.Builder().url(url).build(),object: WebSocketListener(){
            override fun onOpen(ws:WebSocket,response:Response){protocol=SignalProtocol(phone,listener){ws.send(it)}}
            override fun onMessage(ws:WebSocket,text:String){synchronized(listener){protocol.receive(text,System.currentTimeMillis())}}
        })
        try {
            assertTrue("phone presence",registered.await(10,TimeUnit.SECONDS))
            val deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(12)
            var g=api.grants(token).firstOrNull { it.allows(phone.publicKey,target.publicKey,"view") }
            while(g==null && System.nanoTime()<deadline){Thread.sleep(100);g=api.grants(token).firstOrNull { it.allows(phone.publicKey,target.publicKey,"view") }}
            val grant=requireNotNull(g)
            val lease=api.openLease(token,grant.id,sid,"view")
            assertEquals(target.publicKey,api.checkLease(token,lease.id,sid).targetKey)
            synchronized(listener){
                expectedLease=lease.id
                protocol.expectPeer(target.deviceCode,target.publicKey)
                protocol.send("session-request",target.deviceCode,json("sessionId" to sid,"nonce" to UUID.randomUUID().toString(),"permission" to "view","accountLeaseId" to lease.id),System.currentTimeMillis())
            }
            assertTrue("received matching revocation on actual WSS protocol",revoked.await(10,TimeUnit.SECONDS))
            val error=runCatching { api.checkLease(token,lease.id,sid) }.exceptionOrNull()
            assertTrue(error is AccountFailure && error.status==403)
        } finally {socket.cancel();stack.dispatcher.executorService.shutdown();stack.connectionPool.evictAll();api.logout(token)}
    }
}
