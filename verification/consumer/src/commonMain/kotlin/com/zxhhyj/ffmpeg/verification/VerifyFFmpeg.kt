package com.zxhhyj.ffmpeg.verification

import com.zxhhyj.ffmpeg.AVCodecParameters
import com.zxhhyj.ffmpeg.AVMediaType
import com.zxhhyj.ffmpeg.AudioDecoder
import com.zxhhyj.ffmpeg.FFmpeg
import kotlin.math.abs

private const val SOURCE_RATE = 16_000
private const val RESAMPLED_RATE = 8_000
private const val DURATION_US = 1_000_000L

fun verifyNativeFFmpeg() {
    check(FFmpeg.CORE_VERSION == "9.1")
    check(FFmpeg.available && FFmpeg.version.removePrefix("n") == FFmpeg.CORE_VERSION)
    FFmpeg.openInput(verificationWav()).use { format ->
        check(format.formatName == "wav")
        check(format.durationUs == DURATION_US)
        check(format.bitRate > 0)
        check(format.metadata["title"] == "Title")
        check(format.streamCount == 1 && format.bestAudioStream == 0)
        val stream = format.streams.single()
        check(stream.index == 0 && stream == format.stream(0))
        check(stream.codecParameters == AVCodecParameters(
            codecType = AVMediaType.AUDIO,
            codecName = "pcm_s16le",
            sampleRate = SOURCE_RATE,
            channels = 1,
            bitsPerSample = 16,
            bitRate = SOURCE_RATE * 16L,
        ))
        check(stream.durationUs == DURATION_US)
        check(stream.metadata.isEmpty() && stream.attachedPicture == null)

        format.openAudioDecoder(sampleRate = SOURCE_RATE, channels = 1).use { decoder ->
            check(decoder.sampleRate == SOURCE_RATE && decoder.channels == 1)
            val samples = decoder.readAll(SOURCE_RATE)
            check(samples.take(SOURCE_RATE / 2).all { it == 0.5f })
            check(samples.drop(SOURCE_RATE / 2).all { it == -0.25f })
            val buffer = FloatArray(257)
            decoder.seek(750_000L)
            check(decoder.read(buffer) == buffer.size && buffer.all { it == -0.25f })
            decoder.seek(0)
            check(decoder.read(buffer) == buffer.size && buffer.all { it == 0.5f })
        }

        format.openAudioDecoder(sampleRate = RESAMPLED_RATE, channels = 1).use { decoder ->
            check(decoder.sampleRate == RESAMPLED_RATE && decoder.channels == 1)
            decoder.seek(0)
            val samples = decoder.readAll(RESAMPLED_RATE)
            check(samples.all { it.isFinite() })
            check((100 until RESAMPLED_RATE / 2 - 100).all { abs(samples[it] - 0.5f) < 0.001f })
            check((RESAMPLED_RATE / 2 + 100 until RESAMPLED_RATE - 100).all { abs(samples[it] + 0.25f) < 0.001f })
        }
    }
}

private fun AudioDecoder.readAll(expectedFrames: Int): FloatArray {
    val samples = FloatArray(expectedFrames * channels)
    val buffer = FloatArray(257 * channels)
    check(read(buffer, maxFrames = 0) == 0)
    var total = 0
    while (true) {
        val frames = read(buffer)
        if (frames == 0) break
        check(total + frames <= expectedFrames)
        buffer.copyInto(samples, total * channels, endIndex = frames * channels)
        total += frames
    }
    check(total == expectedFrames) { "Expected $expectedFrames decoded frames, got $total" }
    check(read(buffer) == 0)
    return samples
}

private fun verificationWav(): ByteArray {
    val pcm = ByteArray(SOURCE_RATE * 2)
    repeat(SOURCE_RATE) { frame ->
        val sample = if (frame < SOURCE_RATE / 2) 16_384 else -8_192
        pcm[frame * 2] = sample.toByte()
        pcm[frame * 2 + 1] = (sample shr 8).toByte()
    }
    val title = "Title\u0000".encodeToByteArray()
    val info = "INFOINAM".encodeToByteArray() + le32(title.size) + title
    val body = "WAVEfmt ".encodeToByteArray() + le32(16) + le16(1) + le16(1) +
        le32(SOURCE_RATE) + le32(SOURCE_RATE * 2) + le16(2) + le16(16) +
        "LIST".encodeToByteArray() + le32(info.size) + info +
        "data".encodeToByteArray() + le32(pcm.size) + pcm
    return "RIFF".encodeToByteArray() + le32(body.size) + body
}

private fun le16(value: Int) = byteArrayOf(value.toByte(), (value shr 8).toByte())
private fun le32(value: Int) = byteArrayOf(value.toByte(), (value shr 8).toByte(), (value shr 16).toByte(), (value shr 24).toByte())
