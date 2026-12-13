@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.rld.justlisten.media

import com.rld.justlisten.datalayer.offline.IosOfflineCrypto
import kotlinx.cinterop.*
import platform.CoreAudioTypes.*
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AudioEqualizerTest {

    private fun generateSineWave(
        frequency: Float,
        sampleRate: Float,
        numSamples: Int,
        amplitude: Float = 0.2f,
    ): FloatArray {
        val signal = FloatArray(numSamples)
        for (i in 0 until numSamples) {
            val t = i.toFloat() / sampleRate
            signal[i] = amplitude * sin(2.0f * PI.toFloat() * frequency * t)
        }
        return signal
    }

    private fun calculateRMS(samples: FloatArray, start: Int = 0): Float {
        var sum = 0.0
        for (i in start until samples.size) {
            val s = samples[i].toDouble()
            sum += s * s
        }
        return sqrt(sum / (samples.size - start)).toFloat()
    }

    private fun processWithNativeEq(
        input: FloatArray,
        sampleRate: Double,
        enabled: Boolean,
        gains: List<Float>,
        normalizeVolume: Boolean,
    ): FloatArray = memScoped {
        val frameCount = input.size
        val processor = NativeAudioUnitEqProcessor()
        val processorRef = StableRef.create(processor)
        try {
            val format = alloc<AudioStreamBasicDescription>()
            format.mSampleRate = sampleRate
            format.mFormatID = AUDIO_FORMAT_LINEAR_PCM
            format.mFormatFlags = AUDIO_FORMAT_FLAG_IS_FLOAT or 8u // packed
            format.mBytesPerPacket = 4u
            format.mFramesPerPacket = 1u
            format.mBytesPerFrame = 4u
            format.mChannelsPerFrame = 1u
            format.mBitsPerChannel = 32u
            format.mReserved = 0u

            processor.update(
                enabled = enabled,
                gains = gains,
                normalizeVolume = normalizeVolume,
            )
            assertTrue(processor.prepare(processorRef.asCPointer(), frameCount.toLong(), format.ptr))

            val samples = allocArray<FloatVar>(frameCount)
            for (i in 0 until frameCount) {
                samples[i] = input[i]
            }
            val bufferList = alloc<AudioBufferList>()
            bufferList.mNumberBuffers = 1u
            bufferList.mBuffers[0].mNumberChannels = 1u
            bufferList.mBuffers[0].mDataByteSize = (frameCount * Float.SIZE_BYTES).toUInt()
            bufferList.mBuffers[0].mData = samples

            assertEquals(0, processor.process(bufferList.ptr, frameCount.toLong()))
            FloatArray(frameCount) { samples[it] }
        } finally {
            processor.unprepare()
            processorRef.dispose()
        }
    }

    @Test
    fun testBypassWhenDisabled() {
        val sampleRate = 48_000f
        val numSamples = 4096
        val inputSignal = generateSineWave(910f, sampleRate, numSamples, amplitude = 0.2f)

        val output = processWithNativeEq(
            input = inputSignal,
            sampleRate = sampleRate.toDouble(),
            enabled = false,
            gains = listOf(0f, 0f, 12f, 0f, 0f),
            normalizeVolume = false,
        )

        val inputRms = calculateRMS(inputSignal, numSamples / 2)
        val outputRms = calculateRMS(output, numSamples / 2)
        assertEquals(inputRms, outputRms, 1e-3f)
    }

    @Test
    fun testEqBoostAndCut() {
        val sampleRate = 48_000f
        val numSamples = 8192
        val inputSignal = generateSineWave(910f, sampleRate, numSamples, amplitude = 0.15f)
        val inputRms = calculateRMS(inputSignal, numSamples / 2)

        val boosted = processWithNativeEq(
            input = inputSignal,
            sampleRate = sampleRate.toDouble(),
            enabled = true,
            gains = listOf(0f, 0f, 12f, 0f, 0f),
            normalizeVolume = false,
        )
        val boostedRms = calculateRMS(boosted, numSamples / 2)
        assertTrue(boostedRms > inputRms * 1.5f, "Expected +12dB boost: input=$inputRms boosted=$boostedRms")

        val cut = processWithNativeEq(
            input = inputSignal,
            sampleRate = sampleRate.toDouble(),
            enabled = true,
            gains = listOf(0f, 0f, -12f, 0f, 0f),
            normalizeVolume = false,
        )
        val cutRms = calculateRMS(cut, numSamples / 2)
        assertTrue(cutRms < inputRms * 0.7f, "Expected -12dB cut: input=$inputRms cut=$cutRms")
    }

    @Test
    fun testLowSampleRatePresetsRemainFiniteAndAudible() {
        val sampleRate = 22_050f
        val numSamples = 4096
        val inputSignal = generateSineWave(1000f, sampleRate, numSamples, amplitude = 0.15f)
        val presets = mapOf(
            "Flat" to listOf(0f, 0f, 0f, 0f, 0f),
            "Bass Booster" to listOf(6f, 4f, 0f, 0f, 0f),
            "Rock" to listOf(4f, 2f, -2f, 2f, 5f),
            "Pop" to listOf(-2f, 1f, 4f, 2f, -2f),
            "Classical" to listOf(4f, 2f, 0f, 3f, 4f),
            "Vocal Booster" to listOf(-3f, 0f, 5f, 4f, -1f),
        )

        presets.forEach { (name, bands) ->
            val output = processWithNativeEq(
                input = inputSignal,
                sampleRate = sampleRate.toDouble(),
                enabled = true,
                gains = bands,
                normalizeVolume = true,
            )
            assertTrue(output.all { it.isFinite() }, "$name produced non-finite samples")
            assertTrue(calculateRMS(output, numSamples / 2) > 0.01f, "$name unexpectedly muted signal")
            assertTrue(
                output.all { abs(it) <= SOFT_KNEE_CEILING + 1e-5f },
                "$name exceeded soft-knee ceiling $SOFT_KNEE_CEILING",
            )
        }
    }

    @Test
    fun testSoftKneeLimiterMath() {
        // Exact unity below threshold (0.7f)
        assertEquals(0.0f, applySoftKneeLimiter(0.0f), 1e-6f)
        assertEquals(0.5f, applySoftKneeLimiter(0.5f), 1e-6f)
        assertEquals(-0.5f, applySoftKneeLimiter(-0.5f), 1e-6f)
        assertEquals(SOFT_KNEE_THRESHOLD, applySoftKneeLimiter(SOFT_KNEE_THRESHOLD), 1e-6f)
        assertEquals(-SOFT_KNEE_THRESHOLD, applySoftKneeLimiter(-SOFT_KNEE_THRESHOLD), 1e-6f)

        // Smooth monotonic compression above 0.7f, strictly bounded by 0.95f
        val sample08 = applySoftKneeLimiter(0.8f)
        val sample10 = applySoftKneeLimiter(1.0f)
        val sample20 = applySoftKneeLimiter(2.0f)
        val sample100 = applySoftKneeLimiter(10.0f)

        assertTrue(sample08 > SOFT_KNEE_THRESHOLD && sample08 < 0.8f, "0.8f should compress gently: $sample08")
        assertTrue(sample10 > sample08 && sample10 < SOFT_KNEE_CEILING, "1.0f should be monotonic: $sample10")
        assertTrue(sample20 > sample10 && sample20 < SOFT_KNEE_CEILING, "2.0f should be monotonic: $sample20")
        assertTrue(sample100 <= SOFT_KNEE_CEILING, "10.0f must not exceed ceiling: $sample100")

        // Odd symmetry
        assertEquals(-sample10, applySoftKneeLimiter(-1.0f), 1e-6f)
        assertEquals(-sample20, applySoftKneeLimiter(-2.0f), 1e-6f)

        // Non-finite inputs safely zeroed
        assertEquals(0.0f, applySoftKneeLimiter(Float.NaN), 1e-6f)
        assertEquals(0.0f, applySoftKneeLimiter(Float.POSITIVE_INFINITY), 1e-6f)
        assertEquals(0.0f, applySoftKneeLimiter(Float.NEGATIVE_INFINITY), 1e-6f)
    }

    @Test
    fun testTapFormatValidation() {
        assertTrue(
            isSupportedFloat32PcmFormat(
                formatId = AUDIO_FORMAT_LINEAR_PCM,
                formatFlags = AUDIO_FORMAT_FLAG_IS_FLOAT,
                bitsPerChannel = 32u,
                bytesPerFrame = 8u,
                channelsPerFrame = 2u,
            ),
        )
        assertTrue(
            isSupportedFloat32PcmFormat(
                formatId = AUDIO_FORMAT_LINEAR_PCM,
                formatFlags = AUDIO_FORMAT_FLAG_IS_FLOAT or AUDIO_FORMAT_FLAG_IS_NON_INTERLEAVED,
                bitsPerChannel = 32u,
                bytesPerFrame = 4u,
                channelsPerFrame = 2u,
            ),
        )
        assertFalse(
            isSupportedFloat32PcmFormat(
                formatId = AUDIO_FORMAT_LINEAR_PCM,
                formatFlags = 0u,
                bitsPerChannel = 16u,
                bytesPerFrame = 4u,
                channelsPerFrame = 2u,
            ),
        )
        assertFalse(
            isSupportedFloat32PcmFormat(
                formatId = AUDIO_FORMAT_LINEAR_PCM,
                formatFlags = AUDIO_FORMAT_FLAG_IS_FLOAT or AUDIO_FORMAT_FLAG_IS_BIG_ENDIAN,
                bitsPerChannel = 32u,
                bytesPerFrame = 8u,
                channelsPerFrame = 2u,
            ),
        )
    }

    @Test
    fun testShuffleOrderPreservedOnRemoveAddMove() {
        // Remove index 1 from [3, 1, 0, 2] -> [2, 0, 1] (relative order 3->2, 0->0, 2->1 preserved)
        assertEquals(
            listOf(2, 0, 1),
            adjustShuffleIndicesOnRemove(listOf(3, 1, 0, 2), removedIndex = 1),
        )

        // Add 2 items (oldSize=4, newSize=6): prefix [3, 1, 0, 2] stays intact, 4 & 5 appended
        val afterAdd = adjustShuffleIndicesOnAdd(listOf(3, 1, 0, 2), oldSize = 4, newSize = 6)
        assertEquals(listOf(3, 1, 0, 2), afterAdd.take(4))
        assertEquals(setOf(4, 5), afterAdd.drop(4).toSet())

        // Move index 1 -> 3 in [3, 1, 0, 2]: item 1 becomes 3, items 2..3 shift down by 1 -> [2, 3, 0, 1]
        assertEquals(
            listOf(2, 3, 0, 1),
            adjustShuffleIndicesOnMove(listOf(3, 1, 0, 2), fromIndex = 1, toIndex = 3),
        )
    }

    @Test
    fun testAes256CtrRandomAccessDecryptionAndCounterCarry() {
        val iv = ByteArray(16) { 0 }
        iv[14] = 0x01
        iv[15] = 0xFE.toByte()
        val incremented = IosOfflineCrypto.addBigEndianCounter(iv, 0x0105L)
        assertEquals(0x03.toByte(), incremented[14])
        assertEquals(0x03.toByte(), incremented[15])

        val key = ByteArray(32) { (it * 7 + 3).toByte() }
        val plaintext = ByteArray(1024) { (it % 251).toByte() }
        val encrypted = IosOfflineCrypto.encryptBytesWithKey(plaintext, key)
        assertEquals(IosOfflineCrypto.HEADER_SIZE + plaintext.size, encrypted.size)

        // Full decrypt
        val full = IosOfflineCrypto.decryptRangeFromBytesWithKey(encrypted, 0L, plaintext.size, key)
        assertNotNull(full)
        assertContentEquals(plaintext, full)

        // Unaligned arbitrary byte range spanning multiple 16-byte AES blocks
        val sliceOffset = 37
        val sliceLength = 219
        val slice = IosOfflineCrypto.decryptRangeFromBytesWithKey(
            encrypted = encrypted,
            offset = sliceOffset.toLong(),
            length = sliceLength,
            key = key,
        )
        assertNotNull(slice)
        assertContentEquals(
            plaintext.copyOfRange(sliceOffset, sliceOffset + sliceLength),
            slice,
        )
    }
}
