package com.rld.justlisten.util

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import co.touchlab.kermit.Logger
import java.security.GeneralSecurityException
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class AndroidSecureStorage(private val context: Context) : SecureStorage {

    private val sharedPreferences = context.getSharedPreferences("secure_prefs", Context.MODE_PRIVATE)
    private val keyAlias = "JustListenSecureKey"
    private val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private val lock = Any()

    init {
        synchronized(lock) {
            ensureKeyExists()
        }
    }

    private fun ensureKeyExists() {
        if (!keyStore.containsAlias(keyAlias)) {
            generateKey()
        }
    }

    private fun generateKey(): SecretKey {
        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            "AndroidKeyStore"
        )
        keyGenerator.init(
            KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return keyGenerator.generateKey()
    }

    private fun regenerateKeyAndClearCorruptedEntries(): SecretKey {
        try {
            if (keyStore.containsAlias(keyAlias)) {
                keyStore.deleteEntry(keyAlias)
            }
        } catch (e: Exception) {
            Logger.w(e) { "AndroidSecureStorage: Failed to delete invalidated keystore entry" }
        }
        sharedPreferences.edit().clear().commit()
        return generateKey()
    }

    private fun getSecretKey(): SecretKey {
        ensureKeyExists()
        val entry = keyStore.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry
        return entry?.secretKey ?: regenerateKeyAndClearCorruptedEntries()
    }

    private fun encryptAndCommit(key: String, value: String, secretKey: SecretKey) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val encryptedBytes = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv

        val base64Encrypted = Base64.encodeToString(encryptedBytes, Base64.NO_WRAP)
        val base64Iv = Base64.encodeToString(iv, Base64.NO_WRAP)

        val committed = sharedPreferences.edit()
            .putString(key, base64Encrypted)
            .putString("${key}_iv", base64Iv)
            .commit()
        if (!committed) {
            Logger.e { "AndroidSecureStorage: Failed to commit encrypted value for key=$key" }
        }
    }

    override fun saveToken(key: String, value: String) {
        synchronized(lock) {
            try {
                encryptAndCommit(key, value, getSecretKey())
            } catch (e: KeyPermanentlyInvalidatedException) {
                Logger.w(e) { "AndroidSecureStorage: Keystore key permanently invalidated; regenerating" }
                recoverAndSave(key, value)
            } catch (e: InvalidKeyException) {
                Logger.w(e) { "AndroidSecureStorage: Invalid keystore key; regenerating" }
                recoverAndSave(key, value)
            } catch (e: UnrecoverableKeyException) {
                Logger.w(e) { "AndroidSecureStorage: Unrecoverable keystore key; regenerating" }
                recoverAndSave(key, value)
            } catch (e: GeneralSecurityException) {
                Logger.w(e) { "AndroidSecureStorage: Encryption failure for key=$key; regenerating key" }
                recoverAndSave(key, value)
            } catch (e: Exception) {
                Logger.e(e) { "AndroidSecureStorage: Unexpected error saving key=$key" }
            }
        }
    }

    private fun recoverAndSave(key: String, value: String) {
        try {
            val freshKey = regenerateKeyAndClearCorruptedEntries()
            encryptAndCommit(key, value, freshKey)
        } catch (retryError: Exception) {
            Logger.e(retryError) { "AndroidSecureStorage: Recovery save failed for key=$key" }
        }
    }

    override fun getToken(key: String): String? {
        synchronized(lock) {
            try {
                val base64Encrypted = sharedPreferences.getString(key, null) ?: return null
                val base64Iv = sharedPreferences.getString("${key}_iv", null) ?: return null

                val encryptedBytes = Base64.decode(base64Encrypted, Base64.DEFAULT)
                val iv = Base64.decode(base64Iv, Base64.DEFAULT)

                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                val spec = GCMParameterSpec(128, iv)
                cipher.init(Cipher.DECRYPT_MODE, getSecretKey(), spec)

                val decryptedBytes = cipher.doFinal(encryptedBytes)
                return String(decryptedBytes, Charsets.UTF_8)
            } catch (e: AEADBadTagException) {
                Logger.w(e) { "AndroidSecureStorage: GCM tag verification failed for key=$key; clearing corrupted entry" }
                removeEntry(key)
                return null
            } catch (e: KeyPermanentlyInvalidatedException) {
                Logger.w(e) { "AndroidSecureStorage: Keystore key permanently invalidated on read; regenerating" }
                regenerateKeyAndClearCorruptedEntries()
                return null
            } catch (e: InvalidKeyException) {
                Logger.w(e) { "AndroidSecureStorage: Invalid keystore key on read; regenerating" }
                regenerateKeyAndClearCorruptedEntries()
                return null
            } catch (e: UnrecoverableKeyException) {
                Logger.w(e) { "AndroidSecureStorage: Unrecoverable keystore key on read; regenerating" }
                regenerateKeyAndClearCorruptedEntries()
                return null
            } catch (e: IllegalArgumentException) {
                Logger.w(e) { "AndroidSecureStorage: Malformed stored ciphertext/IV for key=$key; clearing entry" }
                removeEntry(key)
                return null
            } catch (e: Exception) {
                Logger.e(e) { "AndroidSecureStorage: Error reading key=$key" }
                return null
            }
        }
    }

    private fun removeEntry(key: String) {
        sharedPreferences.edit()
            .remove(key)
            .remove("${key}_iv")
            .commit()
    }

    override fun clear() {
        synchronized(lock) {
            sharedPreferences.edit().clear().commit()
        }
    }
}
