@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlinx.cinterop.BetaInteropApi::class
)
package com.rld.justlisten.util

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
import platform.Foundation.NSASCIIStringEncoding
import platform.Foundation.NSData
import platform.Foundation.NSString
import platform.Foundation.base64EncodedStringWithOptions
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Security.SecRandomCopyBytes
import platform.Security.errSecSuccess
import platform.Security.kSecRandomDefault

class IosPkceCrypto : PkceCrypto {

    override fun generateCodeVerifier(): String {
        val randomBytes = ByteArray(64)
        val status = randomBytes.usePinned { pinned ->
            SecRandomCopyBytes(
                kSecRandomDefault,
                randomBytes.size.toULong(),
                pinned.addressOf(0)
            )
        }
        if (status != errSecSuccess) {
            throw IllegalStateException("SecRandomCopyBytes failed with OSStatus $status")
        }
        val base64String = randomBytes.usePinned { pinned ->
            val data = NSData.create(
                bytes = pinned.addressOf(0),
                length = randomBytes.size.toULong()
            )
            data.base64EncodedStringWithOptions(0UL)
        }
        return base64String
            .replace("+", "-")
            .replace("/", "_")
            .replace("=", "")
            .trim()
    }

    override fun generateCodeChallenge(verifier: String): String {
        require(verifier.isNotEmpty()) { "PKCE verifier must not be empty" }
        val nsString = NSString.create(string = verifier)
        val data = nsString.dataUsingEncoding(NSASCIIStringEncoding)
            ?: throw IllegalStateException("Failed to ASCII-encode PKCE code verifier")
        val inputBytes = data.bytes
            ?: throw IllegalStateException("ASCII-encoded PKCE verifier produced null byte buffer")
        val digest = ByteArray(CC_SHA256_DIGEST_LENGTH)
        val base64String = digest.usePinned { pinned ->
            val hashPtr = CC_SHA256(
                inputBytes,
                data.length.toUInt(),
                pinned.addressOf(0).reinterpret()
            )
            if (hashPtr == null) {
                throw IllegalStateException("CC_SHA256 failed while computing PKCE code challenge")
            }
            val digestData = NSData.create(
                bytes = pinned.addressOf(0),
                length = CC_SHA256_DIGEST_LENGTH.toULong()
            )
            digestData.base64EncodedStringWithOptions(0UL)
        }
        return base64String
            .replace("+", "-")
            .replace("/", "_")
            .replace("=", "")
            .trim()
    }
}
