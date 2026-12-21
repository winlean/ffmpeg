package com.zxhhyj.ffmpeg

import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FFmpegAudioTest {
    private fun verifyAudio(bytes: ByteArray, formatName: String, codec: String, frames: Int, hasTags: Boolean, hasCover: Boolean) {
        assertTrue(FFmpeg.available)
        assertEquals(FFmpeg.CORE_VERSION, FFmpeg.version.removePrefix("n"))
        FFmpeg.openInput(bytes).use { input ->
            assertTrue(formatName in assertNotNull(input.formatName).split(','))
            val stream = input.stream(assertNotNull(input.bestAudioStream))
            assertEquals(AVMediaType.AUDIO, stream.codecParameters.codecType)
            assertEquals(codec, stream.codecParameters.codecName)
            assertEquals(AudioFixtures.SAMPLE_RATE, stream.codecParameters.sampleRate)
            assertEquals(AudioFixtures.CHANNELS, stream.codecParameters.channels)
            assertTrue(input.bitRate > 0)
            if (hasTags) {
                assertEquals(AudioFixtures.TITLE, input.metadata["title"])
                assertEquals(AudioFixtures.ARTIST, input.metadata["artist"])
                assertEquals(AudioFixtures.ALBUM, input.metadata["album"])
                assertEquals(AudioFixtures.SOURCE_DURATION_US, input.durationUs)
            } else {
                assertTrue(assertNotNull(input.durationUs) in 500_000L..650_000L)
                assertNull(input.metadata["title"])
            }
            val pictures = input.streams.mapNotNull { it.attachedPicture }
            if (hasCover) {
                assertEquals(1, pictures.size)
                assertEquals("image/png", pictures.single().mimeType)
                assertContentEquals(AudioFixtures.coverPng, pictures.single().bytes)
            } else assertTrue(pictures.isEmpty())
            input.openAudioDecoder().use { decoder ->
                assertEquals(AudioFixtures.SAMPLE_RATE, decoder.sampleRate)
                assertEquals(AudioFixtures.CHANNELS, decoder.channels)
                val buffer = FloatArray(193 * decoder.channels)
                var total = 0
                var power = 0.0
                while (true) {
                    val count = decoder.read(buffer)
                    if (count == 0) break
                    assertTrue(count in 1..193)
                    for (i in 0 until count * decoder.channels) {
                        assertTrue(buffer[i].isFinite())
                        power += buffer[i].toDouble() * buffer[i]
                    }
                    total += count
                    assertTrue(total <= frames)
                }
                assertEquals(frames, total)
                assertTrue(sqrt(power / total) in 0.15..0.35)
                assertEquals(0, decoder.read(buffer))
            }
        }
    }

    @Test fun wav() = verifyAudio(AudioFixtures.wav, "wav", "pcm_s16le", AudioFixtures.SOURCE_FRAMES, true, false)
    @Test fun mp3() = verifyAudio(AudioFixtures.mp3, "mp3", "mp3", AudioFixtures.SOURCE_FRAMES, true, true)
    @Test fun flac() = verifyAudio(AudioFixtures.flac, "flac", "flac", AudioFixtures.SOURCE_FRAMES, true, true)
    @Test fun m4a() = verifyAudio(AudioFixtures.m4a, "m4a", "aac", AudioFixtures.SOURCE_FRAMES, true, true)
    @Test fun adtsAac() = verifyAudio(AudioFixtures.aac, "aac", "aac", AudioFixtures.RAW_AAC_FRAMES, false, false)

    @Test
    fun resamplingDrainsAllFramesAndSeekResetsDecoder() {
        FFmpeg.openInput(AudioFixtures.flac).use { input ->
            input.openAudioDecoder(sampleRate = 8_000, channels = 2).use { decoder ->
                assertEquals(8_000, decoder.sampleRate)
                assertEquals(2, decoder.channels)
                val buffer = FloatArray(79 * decoder.channels)
                var frames = 0
                while (true) {
                    val count = decoder.read(buffer)
                    if (count == 0) break
                    frames += count
                    assertTrue(frames <= 4_000)
                    assertEquals(buffer[0], buffer[1])
                }
                assertEquals(4_000, frames)
                decoder.seek(0)
                assertTrue(decoder.read(buffer) > 0)
                assertEquals(0, decoder.read(buffer, 0))
                assertFailsWith<IllegalArgumentException> { decoder.read(buffer, Int.MAX_VALUE) }
                assertFailsWith<IllegalArgumentException> { decoder.seek(-1) }
            }
        }
    }

    @Test
    fun memoryOwnershipAndCloseAreSafe() {
        val bytes = AudioFixtures.wav
        val input = FFmpeg.openInput(bytes)
        bytes.fill(0)
        assertEquals(AudioFixtures.TITLE, input.metadata["title"])
        val decoder = input.openAudioDecoder()
        assertFailsWith<IllegalStateException> { input.openAudioDecoder() }
        assertTrue(decoder.read(FloatArray(32)) > 0)
        decoder.close()
        decoder.close()
        assertFailsWith<IllegalStateException> { decoder.read(FloatArray(32)) }
        val replacement = input.openAudioDecoder()
        input.close()
        input.close()
        replacement.close()
        assertFailsWith<IllegalStateException> { replacement.read(FloatArray(32)) }
        assertFailsWith<IllegalStateException> { input.streams }
    }

    @Test
    fun invalidInputReturnsAnErrorInsteadOfSilentlyDecoding() {
        assertFailsWith<IllegalArgumentException> { FFmpeg.openInput(ByteArray(0)) }
        assertFailsWith<IllegalArgumentException> { FFmpeg.openInput("invalid\u0000path") }
        val error = assertFailsWith<FFmpegException> { FFmpeg.openInput("not audio".encodeToByteArray()) }
        assertTrue(error.errorCode < 0)
        assertTrue(error.message.orEmpty().isNotEmpty())
    }

    @Test
    fun dataSourceSupportsProbingSeekingAndErrorPropagation() {
        val bytes = AudioFixtures.m4a
        var closeCount = 0
        val source = object : AVDataSource {
            override val size: Long = bytes.size.toLong()
            override val seekable: Boolean = true
            override fun readAt(offset: Long, buffer: ByteArray, length: Int): Int {
                if (offset >= bytes.size) return 0
                val count = minOf(length.toLong(), bytes.size.toLong() - offset).toInt()
                bytes.copyInto(buffer, destinationOffset = 0, startIndex = offset.toInt(), endIndex = offset.toInt() + count)
                return count
            }
            override fun close() { closeCount++ }
        }
        FFmpeg.openInput(source, hint = "sample.m4a").use { input ->
            assertEquals(AudioFixtures.SOURCE_DURATION_US, input.durationUs)
            input.openAudioDecoder().use { decoder ->
                val buffer = FloatArray(256 * decoder.channels)
                assertTrue(decoder.read(buffer) > 0)
                decoder.seek(250_000L)
                assertTrue(decoder.read(buffer) > 0)
            }
        }
        assertEquals(1, closeCount)

        var failedCloseCount = 0
        val sentinel = IllegalStateException("stream failure")
        val failing = object : AVDataSource {
            override val size: Long = 1024L
            override val seekable: Boolean = true
            override fun readAt(offset: Long, buffer: ByteArray, length: Int): Int = throw sentinel
            override fun close() { failedCloseCount++ }
        }
        val thrown = assertFailsWith<IllegalStateException> { FFmpeg.openInput(failing, hint = "broken.wav") }
        assertEquals("stream failure", thrown.message)
        assertEquals(1, failedCloseCount)
    }
}
