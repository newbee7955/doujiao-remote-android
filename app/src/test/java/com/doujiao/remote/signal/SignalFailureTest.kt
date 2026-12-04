package com.doujiao.remote.signal

import java.io.IOException
import java.net.ProtocolException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import org.junit.Assert.*
import org.junit.Test

class SignalFailureTest {
    @Test fun distinguishesCertificateUpgradeAndConnectivityWithoutExceptionText() {
        val untrusted = connectionFailure(SSLHandshakeException("private"), null)
        val mismatch = connectionFailure(SSLPeerUnverifiedException("private"), null)
        val denied = connectionFailure(ProtocolException("private"), 403)
        val badUpgrade = connectionFailure(ProtocolException("private"), null)
        val offline = connectionFailure(IOException("private"), null)
        assertTrue(untrusted.contains("证书"))
        assertTrue(mismatch.contains("证书"))
        assertTrue(denied.contains("HTTP 403"))
        assertTrue(badUpgrade.contains("握手"))
        assertTrue(offline.contains("网络"))
        for (message in listOf(untrusted, mismatch, denied, badUpgrade, offline)) {
            assertFalse(message.contains("private"))
        }
    }
}
