package com.rld.justlisten.util

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

@OptIn(ExperimentalEncodingApi::class)
private val urlSafeNoPadBase64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

@OptIn(ExperimentalEncodingApi::class)
private val urlSafeFlexibleBase64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)

actual fun gzipCompress(bytes: ByteArray): ByteArray {
    val bos = ByteArrayOutputStream()
    GZIPOutputStream(bos).use { it.write(bytes) }
    return bos.toByteArray()
}

private const val MAX_DECOMPRESSED_BYTES = 128 * 1024

actual fun gzipDecompress(bytes: ByteArray): ByteArray {
    val bis = ByteArrayInputStream(bytes)
    val bos = ByteArrayOutputStream()
    val buffer = ByteArray(4096)
    var total = 0
    GZIPInputStream(bis).use { gzip ->
        while (true) {
            val read = gzip.read(buffer)
            if (read == -1) break
            total += read
            if (total > MAX_DECOMPRESSED_BYTES) {
                throw IllegalArgumentException("Decompressed payload exceeds $MAX_DECOMPRESSED_BYTES bytes")
            }
            bos.write(buffer, 0, read)
        }
    }
    return bos.toByteArray()
}

@OptIn(ExperimentalEncodingApi::class)
actual fun base64UrlEncode(bytes: ByteArray): String {
    return urlSafeNoPadBase64.encode(bytes)
}

@OptIn(ExperimentalEncodingApi::class)
actual fun base64UrlDecode(str: String): ByteArray {
    return urlSafeFlexibleBase64.decode(str)
}
