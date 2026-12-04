package com.doujiao.remote.identity

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer

internal class DeviceIdentity private constructor(private val key: Ed25519PrivateKeyParameters) {
    val publicKey: String = encode(spkiPrefix + key.generatePublicKey().encoded)
    val code: String = codeOf(publicKey)

    fun sign(message: String): String {
        val signer = Ed25519Signer()
        signer.init(true, key)
        val bytes = message.toByteArray()
        signer.update(bytes, 0, bytes.size)
        return encode(signer.generateSignature())
    }

    fun wrap(wrappingKey: SecretKey): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey)
        check(cipher.iv.size == IV_SIZE)
        val seed = key.encoded
        return try {
            cipher.iv + cipher.doFinal(seed)
        } finally {
            seed.fill(0)
        }
    }

    companion object {
        private const val ALIAS = "doujiao.device.v1"
        private const val IV_SIZE = 12
        // RFC 8410 SubjectPublicKeyInfo for an Ed25519 key, followed by 32 public bytes.
        private val spkiPrefix = byteArrayOf(0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0)
        private fun encode(data: ByteArray) = Base64.getEncoder().encodeToString(data)

        fun generate() = DeviceIdentity(Ed25519PrivateKeyParameters(SecureRandom()))

        fun codeOf(publicKey: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(Base64.getDecoder().decode(publicKey))
            var prefix = 0L
            for (i in 0..5) prefix = (prefix shl 8) or (digest[i].toLong() and 255)
            return (prefix % 900_000_000 + 100_000_000).toString().chunked(3).joinToString(" ")
        }

        fun verify(publicKey: String, message: String, signature: String): Boolean {
            if (publicKey.length != 60 || signature.length != 88) return false
            return try {
                val der = Base64.getDecoder().decode(publicKey)
                val sig = Base64.getDecoder().decode(signature)
                if (der.size != 44 || sig.size != 64 || publicKey != encode(der) ||
                    signature != encode(sig) || !der.copyOfRange(0, spkiPrefix.size).contentEquals(spkiPrefix)
                ) return false
                val verifier = Ed25519Signer()
                verifier.init(false, Ed25519PublicKeyParameters(der, spkiPrefix.size))
                val bytes = message.toByteArray()
                verifier.update(bytes, 0, bytes.size)
                verifier.verifySignature(sig)
            } catch (_: IllegalArgumentException) {
                false
            }
        }

        fun unwrap(wrappingKey: SecretKey, protectedSeed: ByteArray): DeviceIdentity {
            require(protectedSeed.size == IV_SIZE + 32 + 16)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, wrappingKey, GCMParameterSpec(128, protectedSeed, 0, IV_SIZE))
            val seed = cipher.doFinal(protectedSeed, IV_SIZE, protectedSeed.size - IV_SIZE)
            return try {
                DeviceIdentity(Ed25519PrivateKeyParameters(seed, 0))
            } finally {
                seed.fill(0)
            }
        }

        @Synchronized
        fun load(context: Context): DeviceIdentity {
            val file = AtomicFile(File(context.noBackupFilesDir, ALIAS))
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val existing = store.getKey(ALIAS, null) as? SecretKey
            if (file.baseFile.exists()) return unwrap(checkNotNull(existing), file.readFully())

            val wrappingKey = existing ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
                init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build())
                generateKey()
            }
            val wrapped = generate().wrap(wrappingKey)
            val out = file.startWrite()
            try {
                out.write(wrapped)
                file.finishWrite(out)
            } catch (e: Exception) {
                file.failWrite(out)
                throw e
            }
            return unwrap(wrappingKey, file.readFully())
        }
    }
}
