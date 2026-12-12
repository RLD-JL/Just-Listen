@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlinx.cinterop.BetaInteropApi::class,
)

package com.rld.justlisten.datalayer.offline

import co.touchlab.kermit.Logger
import com.rld.justlisten.util.SessionLock
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreCrypto.CCCryptorCreateWithMode
import platform.CoreCrypto.CCCryptorRefVar
import platform.CoreCrypto.CCCryptorRelease
import platform.CoreCrypto.CCCryptorUpdate
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
import platform.CoreCrypto.ccNoPadding
import platform.CoreCrypto.kCCAlgorithmAES
import platform.CoreCrypto.kCCBlockSizeAES128
import platform.CoreCrypto.kCCDecrypt
import platform.CoreCrypto.kCCEncrypt
import platform.CoreCrypto.kCCKeySizeAES256
import platform.CoreCrypto.kCCModeCTR
import platform.CoreCrypto.kCCModeOptionCTR_BE
import platform.CoreCrypto.kCCSuccess
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanTrue
import platform.Foundation.*
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.SecItemUpdate
import platform.Security.SecRandomCopyBytes
import platform.Security.errSecDuplicateItem
import platform.Security.errSecItemNotFound
import platform.Security.errSecParam
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecRandomDefault
import platform.Security.kSecReturnData
import platform.Security.kSecValueData
import platform.posix.memcpy

/**
 * App-private AES-256-CTR encryption engine for iOS offline audio blobs.
 *
 * - Symmetric 256-bit key is generated with `SecRandomCopyBytes` and persisted
 *   exclusively in iOS Keychain under `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`
 *   (dedicated service separate from auth tokens so logout never invalidates downloads).
 * - Each encrypted file has a random 16-byte IV prepended as a header followed
 *   by AES-256-CTR big-endian ciphertext.
 * - Supports O(1) arbitrary byte-range decryption directly in memory so AVFoundation
 *   never sees plaintext audio files on disk.
 */
class IosOfflineCrypto(
    private val keychainService: String = KEYCHAIN_SERVICE,
    private val keychainAccount: String = KEYCHAIN_ACCOUNT,
) {
    private val lock = SessionLock()
    private var cachedKey: ByteArray? = null

    fun hashTrackId(trackId: String): String {
        val inputBytes = trackId.encodeToByteArray()
        val digest = ByteArray(CC_SHA256_DIGEST_LENGTH)
        digest.usePinned { digestPinned ->
            if (inputBytes.isEmpty()) {
                CC_SHA256(null, 0u, digestPinned.addressOf(0).reinterpret())
            } else {
                inputBytes.usePinned { inputPinned ->
                    CC_SHA256(
                        inputPinned.addressOf(0),
                        inputBytes.size.toUInt(),
                        digestPinned.addressOf(0).reinterpret(),
                    )
                }
            }
        }
        return buildString(digest.size * 2) {
            for (byte in digest) {
                val value = byte.toInt() and 0xFF
                append(HEX_CHARS[value ushr 4])
                append(HEX_CHARS[value and 0x0F])
            }
        }
    }

    fun getOrCreateKey(): ByteArray = lock.withLock {
        cachedKey?.let { return@withLock it.copyOf() }

        val existing = loadKeyFromKeychain()
        if (existing != null && existing.size == AES_KEY_SIZE) {
            cachedKey = existing.copyOf()
            return@withLock existing
        }

        val generated = generateRandomBytes(AES_KEY_SIZE)
        saveKeyToKeychain(generated)
        cachedKey = generated.copyOf()
        generated
    }

    fun encryptBytes(plaintext: ByteArray): ByteArray {
        val key = getOrCreateKey()
        return encryptBytesWithKey(plaintext, key)
    }

    fun decryptRangeFromBytes(encrypted: ByteArray, offset: Long, length: Int): ByteArray? {
        val key = getOrCreateKey()
        return decryptRangeFromBytesWithKey(encrypted, offset, length, key)
    }

    /**
     * Streams plaintext from [sourceUrl], encrypts it with AES-256-CTR using a fresh
     * random 16-byte IV, and writes `[IV][ciphertext]` atomically to [destUrl].
     *
     * Returns the encrypted file size in bytes (plaintext size + 16-byte IV header),
     * or throws on failure.
     */
    fun encryptFileToFile(sourceUrl: NSURL, destUrl: NSURL): Long {
        val sourcePath = sourceUrl.path ?: error("Source URL has no path")
        val destPath = destUrl.path ?: error("Destination URL has no path")
        val tempPath = "$destPath.tmp"
        val tempUrl = NSURL.fileURLWithPath(tempPath)
        val fileManager = NSFileManager.defaultManager

        val key = getOrCreateKey()
        val iv = generateRandomBytes(AES_BLOCK_SIZE)

        if (fileManager.fileExistsAtPath(tempPath)) {
            fileManager.removeItemAtPath(tempPath, error = null)
        }
        val created = fileManager.createFileAtPath(
            path = tempPath,
            contents = null,
            attributes = mapOf(
                NSFileProtectionKey to NSFileProtectionCompleteUntilFirstUserAuthentication,
            ),
        )
        if (!created) {
            error("Failed to create temporary encrypted file at $tempPath")
        }

        val reader = NSFileHandle.fileHandleForReadingAtPath(sourcePath)
            ?: run {
                fileManager.removeItemAtPath(tempPath, error = null)
                error("Unable to open source file for encryption: $sourcePath")
            }
        val writer = NSFileHandle.fileHandleForWritingAtPath(tempPath)
            ?: run {
                reader.closeFile()
                fileManager.removeItemAtPath(tempPath, error = null)
                error("Unable to open destination file for encryption: $tempPath")
            }

        var totalWritten = 0L
        try {
            // Write 16-byte random IV header first
            memScoped {
                val writeErr = alloc<ObjCObjectVar<NSError?>>()
                val ivData = iv.toNSData()
                if (!writer.writeData(ivData, error = writeErr.ptr)) {
                    error("Failed writing IV header: ${writeErr.value?.localizedDescription}")
                }
                totalWritten += iv.size.toLong()
            }

            memScoped {
                val cryptorRef = alloc<CCCryptorRefVar>()
                val createStatus = key.usePinned { keyPinned ->
                    iv.usePinned { ivPinned ->
                        CCCryptorCreateWithMode(
                            op = kCCEncrypt,
                            mode = kCCModeCTR,
                            alg = kCCAlgorithmAES,
                            padding = ccNoPadding,
                            iv = ivPinned.addressOf(0),
                            key = keyPinned.addressOf(0),
                            keyLength = AES_KEY_SIZE.toULong(),
                            tweak = null,
                            tweakLength = 0uL,
                            numRounds = 0,
                            options = kCCModeOptionCTR_BE,
                            cryptorRef = cryptorRef.ptr,
                        )
                    }
                }
                if (createStatus != kCCSuccess) {
                    error("CCCryptorCreateWithMode(encrypt) failed with status $createStatus")
                }

                val cryptor = cryptorRef.value
                try {
                    val outBuffer = ByteArray(STREAM_CHUNK_SIZE)
                    val outMoved = alloc<ULongVar>()
                    while (true) {
                        val readErr = alloc<ObjCObjectVar<NSError?>>()
                        val chunkData = reader.readDataUpToLength(
                            length = STREAM_CHUNK_SIZE.toULong(),
                            error = readErr.ptr,
                        )
                        if (readErr.value != null) {
                            error("Error reading source audio chunk: ${readErr.value?.localizedDescription}")
                        }
                        if (chunkData == null || chunkData.length == 0uL) break

                        val chunkLen = chunkData.length.toInt()
                        val inputPtr = chunkData.bytes ?: break
                        val updateStatus = outBuffer.usePinned { outPinned ->
                            CCCryptorUpdate(
                                cryptorRef = cryptor,
                                dataIn = inputPtr,
                                dataInLength = chunkLen.toULong(),
                                dataOut = outPinned.addressOf(0),
                                dataOutAvailable = outBuffer.size.toULong(),
                                dataOutMoved = outMoved.ptr,
                            )
                        }
                        if (updateStatus != kCCSuccess) {
                            error("CCCryptorUpdate(encrypt) failed with status $updateStatus")
                        }
                        val produced = outMoved.value.toInt()
                        if (produced > 0) {
                            val writeErr = alloc<ObjCObjectVar<NSError?>>()
                            val encryptedNsData = outBuffer.toNSData(produced)
                            if (!writer.writeData(encryptedNsData, error = writeErr.ptr)) {
                                error("Failed writing encrypted chunk: ${writeErr.value?.localizedDescription}")
                            }
                            totalWritten += produced.toLong()
                        }
                    }
                } finally {
                    CCCryptorRelease(cryptor)
                }
            }
        } catch (t: Throwable) {
            reader.closeFile()
            writer.closeFile()
            fileManager.removeItemAtPath(tempPath, error = null)
            throw t
        }

        reader.closeFile()
        writer.closeFile()

        // Exclude from iCloud / Finder backups before moving into final path
        tempUrl.setResourceValue(
            value = NSNumber(bool = true),
            forKey = NSURLIsExcludedFromBackupKey,
            error = null,
        )

        if (fileManager.fileExistsAtPath(destPath)) {
            fileManager.removeItemAtPath(destPath, error = null)
        }
        memScoped {
            val moveErr = alloc<ObjCObjectVar<NSError?>>()
            if (!fileManager.moveItemAtURL(tempUrl, toURL = destUrl, error = moveErr.ptr)) {
                fileManager.removeItemAtPath(tempPath, error = null)
                error("Failed moving encrypted file into place: ${moveErr.value?.localizedDescription}")
            }
        }
        destUrl.setResourceValue(
            value = NSNumber(bool = true),
            forKey = NSURLIsExcludedFromBackupKey,
            error = null,
        )
        return totalWritten
    }

    /**
     * Decrypts arbitrary plaintext range `[offset, offset + length)` in O(1) directly
     * from an encrypted `.bin` file without writing any plaintext bytes to disk.
     */
    fun decryptRangeFromFile(filePath: String, offset: Long, length: Int): ByteArray? {
        if (offset < 0L || length < 0) return null
        if (length == 0) return ByteArray(0)

        val key = getOrCreateKey()
        val handle = NSFileHandle.fileHandleForReadingAtPath(filePath) ?: return null
        return try {
            val iv = memScoped {
                val err = alloc<ObjCObjectVar<NSError?>>()
                val headerData = handle.readDataUpToLength(HEADER_SIZE.toULong(), error = err.ptr)
                if (err.value != null || headerData == null || headerData.length.toInt() != HEADER_SIZE) {
                    return null
                }
                headerData.toByteArray()
            }

            val blockIndex = offset / AES_BLOCK_SIZE.toLong()
            val intraBlockOffset = (offset % AES_BLOCK_SIZE.toLong()).toInt()
            val alignedFileOffset = HEADER_SIZE.toLong() + blockIndex * AES_BLOCK_SIZE.toLong()
            val readLength = intraBlockOffset + length

            val ciphertext = memScoped {
                val seekErr = alloc<ObjCObjectVar<NSError?>>()
                if (!handle.seekToOffset(alignedFileOffset.toULong(), error = seekErr.ptr)) {
                    return null
                }
                val readErr = alloc<ObjCObjectVar<NSError?>>()
                val data = handle.readDataUpToLength(readLength.toULong(), error = readErr.ptr)
                if (readErr.value != null || data == null) return null
                data.toByteArray()
            }

            if (ciphertext.size <= intraBlockOffset) {
                return ByteArray(0)
            }

            val counterIv = addBigEndianCounter(iv, blockIndex)
            val decryptedAligned = cryptCtrChunk(
                operation = kCCDecrypt,
                input = ciphertext,
                key = key,
                iv = counterIv,
            ) ?: return null

            val available = (decryptedAligned.size - intraBlockOffset).coerceAtMost(length)
            if (available <= 0) ByteArray(0)
            else decryptedAligned.copyOfRange(intraBlockOffset, intraBlockOffset + available)
        } catch (e: Exception) {
            Logger.e(e) { "IosOfflineCrypto: decryptRangeFromFile failed for $filePath" }
            null
        } finally {
            handle.closeFile()
        }
    }

    fun getPlaintextSize(filePath: String): Long? {
        val attributes = NSFileManager.defaultManager.attributesOfItemAtPath(filePath, error = null)
            ?: return null
        val fileSize = (attributes[NSFileSize] as? NSNumber)?.longLongValue() ?: return null
        if (fileSize < HEADER_SIZE) return null
        return fileSize - HEADER_SIZE
    }

    private fun loadKeyFromKeychain(): ByteArray? {
        val nsKey = NSString.create(string = keychainAccount)
        val nsService = NSString.create(string = keychainService)
        return memScoped {
            val cfKey = CFBridgingRetain(nsKey)
            val cfService = CFBridgingRetain(nsService)
            try {
                val query = CFDictionaryCreateMutable(null, 5, null, null)
                try {
                    CFDictionaryAddValue(query, kSecClass, kSecClassGenericPassword)
                    CFDictionaryAddValue(query, kSecAttrService, cfService)
                    CFDictionaryAddValue(query, kSecAttrAccount, cfKey)
                    CFDictionaryAddValue(query, kSecReturnData, kCFBooleanTrue)
                    CFDictionaryAddValue(query, kSecMatchLimit, kSecMatchLimitOne)

                    val resultRef = alloc<CFTypeRefVar>()
                    val status = SecItemCopyMatching(query, resultRef.ptr)
                    if (status == errSecSuccess) {
                        val retained = resultRef.value ?: return@memScoped null
                        val data = CFBridgingRelease(retained) as? NSData ?: return@memScoped null
                        data.toByteArray()
                    } else {
                        if (status != errSecItemNotFound) {
                            Logger.e { "IosOfflineCrypto: Keychain read error status=$status" }
                        }
                        null
                    }
                } finally {
                    CFRelease(query)
                }
            } finally {
                CFRelease(cfKey)
                CFRelease(cfService)
            }
        }
    }

    private fun saveKeyToKeychain(keyBytes: ByteArray) {
        val nsKey = NSString.create(string = keychainAccount)
        val nsService = NSString.create(string = keychainService)
        val valueData = keyBytes.toNSData()

        memScoped {
            val cfKey = CFBridgingRetain(nsKey)
            val cfService = CFBridgingRetain(nsService)
            val cfData = CFBridgingRetain(valueData)
            try {
                val query = CFDictionaryCreateMutable(null, 3, null, null)
                val attributes = CFDictionaryCreateMutable(null, 5, null, null)
                try {
                    CFDictionaryAddValue(query, kSecClass, kSecClassGenericPassword)
                    CFDictionaryAddValue(query, kSecAttrService, cfService)
                    CFDictionaryAddValue(query, kSecAttrAccount, cfKey)

                    CFDictionaryAddValue(attributes, kSecValueData, cfData)
                    CFDictionaryAddValue(
                        attributes,
                        kSecAttrAccessible,
                        kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
                    )

                    var status = SecItemUpdate(query, attributes)
                    if (status == errSecItemNotFound) {
                        CFDictionaryAddValue(attributes, kSecClass, kSecClassGenericPassword)
                        CFDictionaryAddValue(attributes, kSecAttrService, cfService)
                        CFDictionaryAddValue(attributes, kSecAttrAccount, cfKey)
                        status = SecItemAdd(attributes, null)
                    } else if (status == errSecDuplicateItem || status == errSecParam) {
                        SecItemDelete(query)
                        CFDictionaryAddValue(attributes, kSecClass, kSecClassGenericPassword)
                        CFDictionaryAddValue(attributes, kSecAttrService, cfService)
                        CFDictionaryAddValue(attributes, kSecAttrAccount, cfKey)
                        status = SecItemAdd(attributes, null)
                    }
                    if (status != errSecSuccess) {
                        Logger.e { "IosOfflineCrypto: Keychain save error status=$status" }
                        error("Unable to persist offline encryption key (OSStatus $status)")
                    }
                } finally {
                    CFRelease(query)
                    CFRelease(attributes)
                }
            } finally {
                CFRelease(cfKey)
                CFRelease(cfService)
                CFRelease(cfData)
            }
        }
    }

    companion object {
        const val KEYCHAIN_SERVICE = "com.rld.justlisten.offline.crypto"
        const val KEYCHAIN_ACCOUNT = "offline_media_key_v1"
        val AES_KEY_SIZE: Int = kCCKeySizeAES256.toInt() // 32 bytes
        val AES_BLOCK_SIZE: Int = kCCBlockSizeAES128.toInt() // 16 bytes
        val HEADER_SIZE: Int = AES_BLOCK_SIZE // 16-byte IV prefix
        private const val STREAM_CHUNK_SIZE = 64 * 1024
        private val HEX_CHARS = "0123456789abcdef".toCharArray()

        internal fun generateRandomBytes(length: Int): ByteArray {
            val bytes = ByteArray(length)
            val status = bytes.usePinned { pinned ->
                SecRandomCopyBytes(kSecRandomDefault, length.toULong(), pinned.addressOf(0))
            }
            if (status != errSecSuccess) {
                error("SecRandomCopyBytes failed with OSStatus $status")
            }
            return bytes
        }

        /**
         * Adds a non-negative 64-bit [blockIncrement] to a 128-bit big-endian IV/counter.
         */
        internal fun addBigEndianCounter(iv: ByteArray, blockIncrement: Long): ByteArray {
            require(iv.size == AES_BLOCK_SIZE) { "IV must be $AES_BLOCK_SIZE bytes" }
            require(blockIncrement >= 0L) { "blockIncrement must be non-negative" }
            val result = iv.copyOf()
            var carry = blockIncrement.toULong()
            var index = AES_BLOCK_SIZE - 1
            while (index >= 0 && carry > 0uL) {
                val sum = result[index].toUByte().toULong() + (carry and 0xFFuL)
                result[index] = (sum and 0xFFuL).toByte()
                carry = (carry shr 8) + (sum shr 8)
                index--
            }
            return result
        }

        internal fun encryptBytesWithKey(plaintext: ByteArray, key: ByteArray): ByteArray {
            require(key.size == AES_KEY_SIZE) { "AES-256 key must be $AES_KEY_SIZE bytes" }
            val iv = generateRandomBytes(AES_BLOCK_SIZE)
            if (plaintext.isEmpty()) return iv
            val cipher = cryptCtrChunk(kCCEncrypt, plaintext, key, iv)
                ?: error("AES-256-CTR encryption failed")
            return ByteArray(HEADER_SIZE + cipher.size).apply {
                iv.copyInto(this, destinationOffset = 0)
                cipher.copyInto(this, destinationOffset = HEADER_SIZE)
            }
        }

        internal fun decryptRangeFromBytesWithKey(
            encrypted: ByteArray,
            offset: Long,
            length: Int,
            key: ByteArray,
        ): ByteArray? {
            if (encrypted.size < HEADER_SIZE || offset < 0L || length < 0) return null
            if (length == 0) return ByteArray(0)
            val plaintextSize = (encrypted.size - HEADER_SIZE).toLong()
            if (offset >= plaintextSize) return ByteArray(0)

            val iv = encrypted.copyOfRange(0, HEADER_SIZE)
            val blockIndex = offset / AES_BLOCK_SIZE.toLong()
            val intraBlockOffset = (offset % AES_BLOCK_SIZE.toLong()).toInt()
            val alignedStart = HEADER_SIZE + (blockIndex * AES_BLOCK_SIZE.toLong()).toInt()
            val alignedEnd = minOf(encrypted.size, alignedStart + intraBlockOffset + length)
            if (alignedEnd <= alignedStart + intraBlockOffset) return ByteArray(0)

            val slice = encrypted.copyOfRange(alignedStart, alignedEnd)
            val counterIv = addBigEndianCounter(iv, blockIndex)
            val decrypted = cryptCtrChunk(kCCDecrypt, slice, key, counterIv) ?: return null
            val available = (decrypted.size - intraBlockOffset).coerceAtMost(length)
            return if (available <= 0) ByteArray(0)
            else decrypted.copyOfRange(intraBlockOffset, intraBlockOffset + available)
        }

        internal fun cryptCtrChunk(
            operation: UInt,
            input: ByteArray,
            key: ByteArray,
            iv: ByteArray,
        ): ByteArray? {
            if (input.isEmpty()) return ByteArray(0)
            val output = ByteArray(input.size)
            return memScoped {
                val cryptorRef = alloc<CCCryptorRefVar>()
                val createStatus = key.usePinned { keyPinned ->
                    iv.usePinned { ivPinned ->
                        CCCryptorCreateWithMode(
                            op = operation,
                            mode = kCCModeCTR,
                            alg = kCCAlgorithmAES,
                            padding = ccNoPadding,
                            iv = ivPinned.addressOf(0),
                            key = keyPinned.addressOf(0),
                            keyLength = AES_KEY_SIZE.toULong(),
                            tweak = null,
                            tweakLength = 0uL,
                            numRounds = 0,
                            options = kCCModeOptionCTR_BE,
                            cryptorRef = cryptorRef.ptr,
                        )
                    }
                }
                if (createStatus != kCCSuccess) {
                    Logger.e { "IosOfflineCrypto: CCCryptorCreateWithMode failed status=$createStatus" }
                    return@memScoped null
                }
                val cryptor = cryptorRef.value
                try {
                    val outMoved = alloc<ULongVar>()
                    val updateStatus = input.usePinned { inPinned ->
                        output.usePinned { outPinned ->
                            CCCryptorUpdate(
                                cryptorRef = cryptor,
                                dataIn = inPinned.addressOf(0),
                                dataInLength = input.size.toULong(),
                                dataOut = outPinned.addressOf(0),
                                dataOutAvailable = output.size.toULong(),
                                dataOutMoved = outMoved.ptr,
                            )
                        }
                    }
                    if (updateStatus != kCCSuccess) {
                        Logger.e { "IosOfflineCrypto: CCCryptorUpdate failed status=$updateStatus" }
                        return@memScoped null
                    }
                    val produced = outMoved.value.toInt()
                    if (produced == output.size) output else output.copyOf(produced)
                } finally {
                    CCCryptorRelease(cryptor)
                }
            }
        }
    }
}

internal fun ByteArray.toNSData(length: Int = this.size): NSData {
    if (length == 0) return NSData()
    return usePinned { pinned ->
        NSData.create(bytes = pinned.addressOf(0), length = length.toULong())
    }
}

internal fun NSData.toByteArray(): ByteArray {
    val size = this.length.toInt()
    if (size <= 0) return ByteArray(0)
    val bytes = ByteArray(size)
    val src = this.bytes ?: return ByteArray(0)
    bytes.usePinned { pinned ->
        memcpy(pinned.addressOf(0), src, size.toULong())
    }
    return bytes
}
