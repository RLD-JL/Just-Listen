package com.rld.justlisten.datalayer.offline

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import co.touchlab.kermit.Logger
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Manages the 256-bit AES data encryption key (DEK) used for app-private offline audio files.
 *
 * The raw 32-byte DEK is generated once via [SecureRandom], encrypted (wrapped) with a hardware-backed
 * AndroidKeyStore AES-256-GCM master key, and stored in MODE_PRIVATE SharedPreferences.
 * The unwrapped DEK lives strictly in RAM and is never written to disk in plaintext.
 */
class AndroidOfflineCrypto(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val keyStore: KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    private val lock = Any()

    @Volatile
    private var cachedDataKey: ByteArray? = null

    /**
     * Returns a defensive copy of the 32-byte AES-256 data key for Media3
     * [androidx.media3.datasource.AesCipherDataSink] and
     * [androidx.media3.datasource.AesCipherDataSource].
     */
    fun getOrCreateDataKey(): ByteArray {
        cachedDataKey?.let { return it.copyOf() }

        synchronized(lock) {
            cachedDataKey?.let { return it.copyOf() }

            val existing = unwrapStoredDataKey()
            if (existing != null && existing.size == DATA_KEY_BYTES) {
                cachedDataKey = existing
                return existing.copyOf()
            }

            val freshKey = generateAndPersistDataKey()
            cachedDataKey = freshKey
            return freshKey.copyOf()
        }
    }

    fun sha256FileName(trackId: String): String {
        return OfflineRepository.hashedFileNameForTrack(trackId)
    }

    private fun unwrapStoredDataKey(): ByteArray? {
        val wrappedBase64 = prefs.getString(KEY_WRAPPED_DEK, null) ?: return null
        val ivBase64 = prefs.getString(KEY_WRAPPED_DEK_IV, null) ?: return null
        return try {
            val wrapped = Base64.decode(wrappedBase64, Base64.NO_WRAP)
            val iv = Base64.decode(ivBase64, Base64.NO_WRAP)
            val masterKey = getOrCreateMasterKey()
            val cipher = Cipher.getInstance(GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, masterKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.doFinal(wrapped)
        } catch (e: AEADBadTagException) {
            Logger.w(e) { "AndroidOfflineCrypto: Wrapped DEK failed GCM authentication; regenerating key" }
            resetMasterKeyAndWrappedKey()
            null
        } catch (e: KeyPermanentlyInvalidatedException) {
            Logger.w(e) { "AndroidOfflineCrypto: Master key permanently invalidated; regenerating key" }
            resetMasterKeyAndWrappedKey()
            null
        } catch (e: GeneralSecurityException) {
            Logger.w(e) { "AndroidOfflineCrypto: Failed to unwrap offline DEK; regenerating key" }
            resetMasterKeyAndWrappedKey()
            null
        } catch (e: IllegalArgumentException) {
            Logger.w(e) { "AndroidOfflineCrypto: Corrupted Base64 wrapped DEK; regenerating key" }
            resetMasterKeyAndWrappedKey()
            null
        }
    }

    private fun generateAndPersistDataKey(): ByteArray {
        val rawKey = ByteArray(DATA_KEY_BYTES)
        SecureRandom().nextBytes(rawKey)

        try {
            wrapAndStoreDataKey(rawKey, getOrCreateMasterKey())
        } catch (e: GeneralSecurityException) {
            Logger.w(e) { "AndroidOfflineCrypto: Master key wrap failed; rotating master key and retrying" }
            resetMasterKeyAndWrappedKey()
            wrapAndStoreDataKey(rawKey, getOrCreateMasterKey())
        }
        return rawKey
    }

    private fun wrapAndStoreDataKey(rawKey: ByteArray, masterKey: SecretKey) {
        val cipher = Cipher.getInstance(GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, masterKey)
        val wrapped = cipher.doFinal(rawKey)
        val iv = cipher.iv

        prefs.edit()
            .putString(KEY_WRAPPED_DEK, Base64.encodeToString(wrapped, Base64.NO_WRAP))
            .putString(KEY_WRAPPED_DEK_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
            .commit()
    }

    private fun getOrCreateMasterKey(): SecretKey {
        val existingEntry = try {
            if (keyStore.containsAlias(MASTER_KEY_ALIAS)) {
                keyStore.getEntry(MASTER_KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
            } else {
                null
            }
        } catch (e: Exception) {
            Logger.w(e) { "AndroidOfflineCrypto: Unable to read existing master key entry" }
            null
        }
        if (existingEntry != null) {
            return existingEntry.secretKey
        }

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            MASTER_KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun resetMasterKeyAndWrappedKey() {
        cachedDataKey = null
        try {
            if (keyStore.containsAlias(MASTER_KEY_ALIAS)) {
                keyStore.deleteEntry(MASTER_KEY_ALIAS)
            }
        } catch (e: Exception) {
            Logger.w(e) { "AndroidOfflineCrypto: Failed deleting old master key entry" }
        }
        prefs.edit().clear().commit()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val MASTER_KEY_ALIAS = "JustListenOfflineMasterKey"
        private const val PREFS_NAME = "offline_crypto_prefs"
        private const val KEY_WRAPPED_DEK = "wrapped_dek_v1"
        private const val KEY_WRAPPED_DEK_IV = "wrapped_dek_iv_v1"
        private const val GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val DATA_KEY_BYTES = 32 // 256-bit AES key
    }
}
