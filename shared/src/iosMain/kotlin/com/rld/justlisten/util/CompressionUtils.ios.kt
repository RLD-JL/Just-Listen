package com.rld.justlisten.util

import platform.Foundation.*
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.BetaInteropApi

/**
 * Standard RFC 1952 GZIP compression on iOS wrapping Apple's raw-deflate
 * [NSDataCompressionAlgorithmZlib] so shared playlist links are 100%
 * interoperable between iOS and Android (`GZIPOutputStream` / `GZIPInputStream`).
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
actual fun gzipCompress(bytes: ByteArray): ByteArray {
    if (bytes.isEmpty()) return ByteArray(0)
    val nsData = bytes.usePinned { pinned ->
        NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong())
    }
    val rawDeflate = nsData.compressedDataUsingAlgorithm(NSDataCompressionAlgorithmZlib, error = null)
        ?.toByteArray()
        ?: return ByteArray(0)

    val crc = computeCrc32(bytes)
    val isize = bytes.size
    val out = ByteArray(10 + rawDeflate.size + 8)
    // Standard 10-byte GZIP header (ID1, ID2, CM=deflate, FLG=0, MTIME=0, XFL=0, OS=unknown)
    out[0] = 0x1F.toByte()
    out[1] = 0x8B.toByte()
    out[2] = 0x08.toByte()
    out[9] = 0xFF.toByte()
    rawDeflate.copyInto(out, destinationOffset = 10)

    // 8-byte little-endian CRC32 + ISIZE trailer
    val trailerOffset = 10 + rawDeflate.size
    out[trailerOffset] = (crc and 0xFFu).toByte()
    out[trailerOffset + 1] = ((crc shr 8) and 0xFFu).toByte()
    out[trailerOffset + 2] = ((crc shr 16) and 0xFFu).toByte()
    out[trailerOffset + 3] = ((crc shr 24) and 0xFFu).toByte()
    out[trailerOffset + 4] = (isize and 0xFF).toByte()
    out[trailerOffset + 5] = ((isize ushr 8) and 0xFF).toByte()
    out[trailerOffset + 6] = ((isize ushr 16) and 0xFF).toByte()
    out[trailerOffset + 7] = ((isize ushr 24) and 0xFF).toByte()
    return out
}

private const val MAX_DECOMPRESSED_BYTES = 128 * 1024

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
actual fun gzipDecompress(bytes: ByteArray): ByteArray {
    if (bytes.isEmpty()) return ByteArray(0)

    val deflatePayload = if (
        bytes.size >= 18 &&
        bytes[0] == 0x1F.toByte() &&
        bytes[1] == 0x8B.toByte()
    ) {
        val headerEnd = parseGzipHeaderEnd(bytes) ?: return ByteArray(0)
        if (headerEnd >= bytes.size - 8) return ByteArray(0)
        // Check little-endian ISIZE trailer before decompressing to reject obvious GZIP bombs early.
        val t = bytes.size - 4
        val declaredSize = ((bytes[t].toLong() and 0xFFL)) or
            ((bytes[t + 1].toLong() and 0xFFL) shl 8) or
            ((bytes[t + 2].toLong() and 0xFFL) shl 16) or
            ((bytes[t + 3].toLong() and 0xFFL) shl 24)
        if (declaredSize > MAX_DECOMPRESSED_BYTES) {
            throw IllegalArgumentException("Decompressed payload exceeds $MAX_DECOMPRESSED_BYTES bytes")
        }
        bytes.copyOfRange(headerEnd, bytes.size - 8)
    } else {
        // Legacy fallback for links exported before the RFC 1952 GZIP wrapper was added
        bytes
    }

    val nsData = deflatePayload.usePinned { pinned ->
        NSData.create(bytes = pinned.addressOf(0), length = deflatePayload.size.toULong())
    }
    val decompressed = nsData.decompressedDataUsingAlgorithm(NSDataCompressionAlgorithmZlib, error = null)
        ?: return ByteArray(0)
    if (decompressed.length > MAX_DECOMPRESSED_BYTES.toULong()) {
        throw IllegalArgumentException("Decompressed payload exceeds $MAX_DECOMPRESSED_BYTES bytes")
    }
    return decompressed.toByteArray()
}

private fun parseGzipHeaderEnd(bytes: ByteArray): Int? {
    if (bytes.size < 10) return null
    val flags = bytes[3].toInt() and 0xFF
    var pos = 10
    // FEXTRA
    if ((flags and 0x04) != 0) {
        if (pos + 2 > bytes.size) return null
        val xlen = (bytes[pos].toInt() and 0xFF) or ((bytes[pos + 1].toInt() and 0xFF) shl 8)
        pos += 2 + xlen
    }
    // FNAME (null-terminated)
    if ((flags and 0x08) != 0) {
        while (pos < bytes.size && bytes[pos] != 0.toByte()) pos++
        pos++
    }
    // FCOMMENT (null-terminated)
    if ((flags and 0x10) != 0) {
        while (pos < bytes.size && bytes[pos] != 0.toByte()) pos++
        pos++
    }
    // FHCRC
    if ((flags and 0x02) != 0) {
        pos += 2
    }
    return if (pos <= bytes.size) pos else null
}

private fun computeCrc32(bytes: ByteArray): UInt {
    var crc = 0xFFFFFFFFu
    for (b in bytes) {
        crc = crc xor (b.toUInt() and 0xFFu)
        repeat(8) {
            crc = if ((crc and 1u) != 0u) {
                (crc shr 1) xor 0xEDB88320u
            } else {
                crc shr 1
            }
        }
    }
    return crc xor 0xFFFFFFFFu
}

@OptIn(ExperimentalForeignApi::class)
fun NSData.toByteArray(): ByteArray {
    val size = this.length.toInt()
    val byteArray = ByteArray(size)
    if (size > 0) {
        byteArray.usePinned { pinned ->
            platform.posix.memcpy(pinned.addressOf(0), this.bytes, this.length)
        }
    }
    return byteArray
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
actual fun base64UrlEncode(bytes: ByteArray): String {
    if (bytes.isEmpty()) return ""
    @OptIn(ExperimentalForeignApi::class)
    val nsData = bytes.usePinned { pinned ->
        NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong())
    }
    val base64String = nsData.base64EncodedStringWithOptions(0UL)
    return base64String
        .replace("+", "-")
        .replace("/", "_")
        .replace("=", "")
        .trim()
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
actual fun base64UrlDecode(str: String): ByteArray {
    if (str.isEmpty()) return ByteArray(0)
    var base64 = str.replace("-", "+").replace("_", "/")
    while (base64.length % 4 != 0) {
        base64 += "="
    }
    val nsData = NSData.create(base64EncodedString = base64, options = 0UL) ?: return ByteArray(0)
    return nsData.toByteArray()
}
