package com.doujiao.remote.account

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal object TokenCipher {
    fun encrypt(key: SecretKey, origin: String, token: String): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(origin.toByteArray())
        require(cipher.iv.size == 12)
        return cipher.iv + cipher.doFinal(token.toByteArray())
    }
    fun decrypt(key: SecretKey, origin: String, data: ByteArray): String {
        require(data.size in 29..8192)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, 12))
        cipher.updateAAD(origin.toByteArray())
        return cipher.doFinal(data, 12, data.size - 12).decodeToString()
    }
}

internal class AccountVault(private val context: Context) {
    private val alias = "doujiao.account.v1"
    private fun file(origin: String): AtomicFile {
        val suffix = MessageDigest.getInstance("SHA-256").digest(origin.toByteArray()).joinToString("") { "%02x".format(it) }
        return AtomicFile(File(context.noBackupFilesDir, "$alias-$suffix"))
    }
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return store.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
            generateKey()
        }
    }
    fun read(origin: String): String? = synchronized(lock) {
        val data = try { file(origin).readFully() } catch (_: FileNotFoundException) { return@synchronized null }
        TokenCipher.decrypt(key(), origin, data)
    }
    fun save(origin: String, token: String) = synchronized(lock) {
        val data = TokenCipher.encrypt(key(), origin, token)
        val file = file(origin)
        val out = file.startWrite()
        try {
            out.write(data)
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }
    fun forget(origin: String) = synchronized(lock) { file(origin).delete() }
    private companion object { val lock = Any() }
}
