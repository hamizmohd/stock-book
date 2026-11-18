package com.stockbook.app.util

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** AES-256-GCM sealing for the shop's data file. Every sealed piece gets its own random nonce. */
object DataCrypto {
    fun newKey(): ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) }

    /**
     * [plain] sealed with [key] as one line of text (base64 of nonce + ciphertext). [label] says what it is
     * ("snapshot", "journal", ...), so one kind of piece can't be passed off as another.
     */
    fun seal(key: ByteArray, plain: ByteArray, label: String): String {
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        c.updateAAD(label.toByteArray())
        return Base64.getEncoder().encodeToString(nonce + c.doFinal(plain))
    }

    /** The plain bytes, or null if [sealed] is damaged, cut short, or was sealed with another key or label. */
    fun open(key: ByteArray, sealed: String, label: String): ByteArray? = runCatching {
        val b = Base64.getDecoder().decode(sealed.trim())
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, b, 0, 12))
        c.updateAAD(label.toByteArray())
        c.doFinal(b, 12, b.size - 12)
    }.getOrNull()
}

/**
 * A key that never leaves this phone, used to lock the data file's key so the app opens without a password every
 * day. On another phone (after a Google restore or a phone transfer) [unwrap] returns null and the owner types the
 * backup password once instead.
 */
interface DeviceKey {
    fun wrap(secret: ByteArray): ByteArray

    fun unwrap(wrapped: ByteArray): ByteArray?
}

/** The phone's Android Keystore: the key is made inside it and can't be read out or copied to another phone. */
class KeystoreDeviceKey(private val alias: String = "stockbook-data") : DeviceKey {
    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun existing(): SecretKey? = (keyStore().getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.secretKey

    private fun key(): SecretKey =
        existing() ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply {
                init(
                    KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build(),
                )
            }.generateKey()

    override fun wrap(secret: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        return c.iv + c.doFinal(secret)
    }

    override fun unwrap(wrapped: ByteArray): ByteArray? = runCatching {
        val k = existing() ?: return null
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, wrapped, 0, 12))
        c.doFinal(wrapped, 12, wrapped.size - 12)
    }.getOrNull()
}

/** A device key held in memory: for tests, which run without Android Keystore. Two instances act as two phones. */
class MemoryDeviceKey(private val key: ByteArray = DataCrypto.newKey()) : DeviceKey {
    override fun wrap(secret: ByteArray) = DataCrypto.seal(key, secret, "device").toByteArray()

    override fun unwrap(wrapped: ByteArray) = DataCrypto.open(key, String(wrapped), "device")
}
