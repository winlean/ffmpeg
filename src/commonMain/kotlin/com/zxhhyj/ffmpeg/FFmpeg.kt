package com.zxhhyj.ffmpeg

object FFmpeg {
    const val CORE_VERSION = "9.1"
    val version: String get() = NativeFfmpeg.version()
    val available: Boolean get() = try {
        version.removePrefix("n") == CORE_VERSION
    } catch (_: Throwable) {
        false
    }

    fun openInput(path: String): AVFormatContext {
        require(path.isNotEmpty() && '\u0000' !in path)
        return open(NativeFfmpeg.openPath(path))
    }

    fun openInput(bytes: ByteArray): AVFormatContext {
        require(bytes.isNotEmpty())
        return open(NativeFfmpeg.openMemory(bytes))
    }

    private fun open(result: NativeOpenResult): AVFormatContext {
        checkResult(result.error)
        return AVFormatContext(checkNotNull(result.handle))
    }
}

class FFmpegException(val errorCode: Int, message: String) : IllegalStateException(message)

internal fun checkResult(result: Int): Int {
    if (result < 0) throw FFmpegException(result, NativeFfmpeg.errorMessage(result))
    return result
}

enum class AVMediaType(val nativeValue: Int) {
    UNKNOWN(-1), VIDEO(0), AUDIO(1), DATA(2), SUBTITLE(3), ATTACHMENT(4);

    companion object {
        internal fun fromNative(value: Int) = entries.firstOrNull { it.nativeValue == value } ?: UNKNOWN
    }
}

data class AVCodecParameters(
    val codecType: AVMediaType,
    val codecName: String?,
    val sampleRate: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val bitRate: Long,
)

data class AVAttachedPicture(val bytes: ByteArray, val mimeType: String?)

data class AVStream(
    val index: Int,
    val codecParameters: AVCodecParameters,
    val durationUs: Long?,
    val metadata: Map<String, String>,
    val attachedPicture: AVAttachedPicture?,
)

// Like FFmpeg's format and codec contexts, an instance must be confined to one caller at a time.
class AVFormatContext internal constructor(private var handle: NativeHandle?) : AutoCloseable {
    private var decoder: AudioDecoder? = null

    internal fun requireHandle(): NativeHandle = checkNotNull(handle) { "FFmpeg format context is closed" }

    val formatName: String? get() = NativeFfmpeg.formatName(requireHandle())
    val durationUs: Long? get() = NativeFfmpeg.durationUs(requireHandle(), -1).knownDuration()
    val bitRate: Long get() = NativeFfmpeg.bitRate(requireHandle(), -1)
    val metadata: Map<String, String> get() = NativeFfmpeg.metadata(requireHandle(), -1)
    val streamCount: Int get() = NativeFfmpeg.streamCount(requireHandle())
    val streams: List<AVStream> get() = List(streamCount, ::stream)
    val bestAudioStream: Int? get() = NativeFfmpeg.bestAudioStream(requireHandle()).takeIf { it >= 0 }

    fun stream(index: Int): AVStream {
        require(index in 0 until streamCount)
        val native = requireHandle()
        val parameters = AVCodecParameters(
            AVMediaType.fromNative(NativeFfmpeg.streamType(native, index)),
            NativeFfmpeg.codecName(native, index),
            NativeFfmpeg.sampleRate(native, index),
            NativeFfmpeg.channels(native, index),
            NativeFfmpeg.bitsPerSample(native, index),
            NativeFfmpeg.bitRate(native, index),
        )
        return AVStream(
            index, parameters, NativeFfmpeg.durationUs(native, index).knownDuration(),
            NativeFfmpeg.metadata(native, index),
            NativeFfmpeg.attachedPicture(native, index)?.let {
                AVAttachedPicture(it, NativeFfmpeg.attachedPictureMime(native, index))
            },
        )
    }

    /** Zero output rate or channels selects the input stream's corresponding value. */
    fun openAudioDecoder(streamIndex: Int = bestAudioStream ?: error("No audio stream"), sampleRate: Int = 0, channels: Int = 0): AudioDecoder {
        val native = requireHandle()
        check(decoder == null) { "An audio decoder is already open" }
        require(streamIndex in 0 until streamCount)
        require(stream(streamIndex).codecParameters.codecType == AVMediaType.AUDIO)
        require(sampleRate >= 0 && channels >= 0)
        checkResult(NativeFfmpeg.decoderOpen(native, streamIndex, sampleRate, channels))
        return AudioDecoder(this, NativeFfmpeg.decoderSampleRate(native), NativeFfmpeg.decoderChannels(native)).also { decoder = it }
    }

    internal fun requireDecoder(owner: AudioDecoder): NativeHandle {
        check(decoder === owner) { "FFmpeg audio decoder is closed" }
        return requireHandle()
    }

    internal fun closeDecoder(owner: AudioDecoder) {
        if (decoder === owner) {
            NativeFfmpeg.decoderClose(requireHandle())
            decoder = null
        }
    }

    override fun close() {
        val native = handle ?: return
        decoder = null
        handle = null
        NativeFfmpeg.close(native)
    }
}

class AudioDecoder internal constructor(private val owner: AVFormatContext, val sampleRate: Int, val channels: Int) : AutoCloseable {
    /** Reads interleaved float PCM, returning the number of frames, or zero at end of input. */
    fun read(output: FloatArray, maxFrames: Int = output.size / channels): Int {
        val native = owner.requireDecoder(this)
        require(maxFrames >= 0 && maxFrames <= output.size / channels)
        if (maxFrames == 0) return 0
        return checkResult(NativeFfmpeg.decoderRead(native, output, maxFrames))
    }

    /** Seeks backward to the closest demuxer seek point, with position relative to input start. */
    fun seek(positionUs: Long) {
        val native = owner.requireDecoder(this)
        require(positionUs >= 0)
        checkResult(NativeFfmpeg.decoderSeek(native, positionUs))
    }

    override fun close() = owner.closeDecoder(this)
}

private fun Long.knownDuration(): Long? = takeUnless { it == Long.MIN_VALUE }
