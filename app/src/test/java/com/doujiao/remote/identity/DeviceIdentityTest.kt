package com.doujiao.remote.identity

import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.KeyGenerator
import org.junit.Assert.*
import org.junit.Test

class DeviceIdentityTest {
    @Test fun generatedSignaturesVerifyUsingStandardSpkiAndJdkEd25519() {
        val identity = DeviceIdentity.generate()
        val key = KeyFactory.getInstance("Ed25519").generatePublic(
            X509EncodedKeySpec(Base64.getDecoder().decode(identity.publicKey))
        )
        val verifier = Signature.getInstance("Ed25519")
        verifier.initVerify(key)
        verifier.update("豆角".toByteArray())
        assertTrue(verifier.verify(Base64.getDecoder().decode(identity.sign("豆角"))))
        assertTrue(identity.code.matches(Regex("[1-9][0-9]{2} [0-9]{3} [0-9]{3}")))
        assertNotEquals(identity.publicKey, DeviceIdentity.generate().publicKey)
    }

    @Test fun protectedSeedSurvivesRestartAndRejectsCorruption() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val identity = DeviceIdentity.generate()
        val wrapped = identity.wrap(key)
        assertFalse(wrapped.contentEquals(identity.wrap(key)))
        assertEquals(identity.publicKey, DeviceIdentity.unwrap(key, wrapped).publicKey)
        wrapped[15] = (wrapped[15].toInt() xor 1).toByte()
        assertThrows(java.security.GeneralSecurityException::class.java) { DeviceIdentity.unwrap(key, wrapped) }
    }

    @Test fun rejectsInvalidKeyOrSignatureEncoding() {
        val identity = DeviceIdentity.generate()
        val sig = identity.sign("message")
        assertFalse(DeviceIdentity.verify("A" + identity.publicKey.drop(1), "message", sig))
        assertFalse(DeviceIdentity.verify(identity.publicKey, "message", "x".repeat(88)))
        assertFalse(DeviceIdentity.verify(identity.publicKey, "message", sig.dropLast(2)))
    }
}
