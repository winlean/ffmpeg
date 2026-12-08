package com.zxhhyj.ffmpeg

public object FFmpeg {
    public const val CORE_VERSION: String = "9.1"
    public val version: String get() = NativeFfmpeg.version()
    public val available: Boolean get() = try {
        version.removePrefix("n") == CORE_VERSION
    } catch (_: Throwable) {
        false
    }

    public fun openInput(path: String): AVFormatContext {
        require(path.isNotEmpty() && '\u0000' !in path)
        return open(NativeFfmpeg.openPath(path))
    }

    public fun openInput(bytes: ByteArray): AVFormatContext {
        require(bytes.isNotEmpty())
        return open(NativeFfmpeg.openMemory(bytes))
    }

    private fun open(result: NativeOpenResult): AVFormatContext {
        checkResult(result.error)
        return AVFormatContext(checkNotNull(result.handle))
    }
}

public class FFmpegException(public val errorCode: Int, message: String) : IllegalStateException(message)

internal fun checkResult(result: Int): Int {
    if (result < 0) throw FFmpegException(result, NativeFfmpeg.errorMessage(result))
    return result
}

public enum class AVMediaType(public val nativeValue: Int) {
    UNKNOWN(-1), VIDEO(0), AUDIO(1), DATA(2), SUBTITLE(3), ATTACHMENT(4);

    public companion object {
        internal fun fromNative(value: Int) = entries.firstOrNull { it.nativeValue == value } ?: UNKNOWN
    }
}

public data class AVCodecParameters(
    val codecType: AVMediaType,
    val codecName: String?,
    val sampleRate: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val bitRate: Long,
)

public data class AVAttachedPicture(val bytes: ByteArray, val mimeType: String?)

public data class AVStream(
    val index: Int,
    val codecParameters: AVCodecParameters,
    val durationUs: Long?,
    val metadata: Map<String, String>,
    val attachedPicture: AVAttachedPicture?,
)

/** 与 FFmpeg 的格式上下文和编解码上下文一样，同一实例在同一时刻只能由一个调用方使用。 / Like FFmpeg's format and codec contexts, an instance must be confined to one caller at a time. */
public class AVFormatContext internal constructor(private var handle: NativeHandle?) : AutoCloseable {
    private var decoder: AudioDecoder? = null

    internal fun requireHandle(): NativeHandle = checkNotNull(handle) { "FFmpeg format context is closed" }

    public val formatName: String? get() = NativeFfmpeg.formatName(requireHandle())
    public val durationUs: Long? get() = NativeFfmpeg.durationUs(requireHandle(), -1).knownDuration()
    public val bitRate: Long get() = NativeFfmpeg.bitRate(requireHandle(), -1)
    public val metadata: Map<String, String> get() = NativeFfmpeg.metadata(requireHandle(), -1)
    public val streamCount: Int get() = NativeFfmpeg.streamCount(requireHandle())
    public val streams: List<AVStream> get() = List(streamCount, ::stream)
    public val bestAudioStream: Int? get() = NativeFfmpeg.bestAudioStream(requireHandle()).takeIf { it >= 0 }

    public fun stream(index: Int): AVStream {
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

    /** 输出采样率或声道数为零时取输入流的对应值。 / Zero output rate or channels selects the input stream's corresponding value. */
    public fun openAudioDecoder(streamIndex: Int = bestAudioStream ?: error("No audio stream"), sampleRate: Int = 0, channels: Int = 0): AudioDecoder {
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

    public override fun close() {
        val native = handle ?: return
        decoder = null
        handle = null
        NativeFfmpeg.close(native)
    }
}

public class AudioDecoder internal constructor(private val owner: AVFormatContext, public val sampleRate: Int, public val channels: Int) : AutoCloseable {
    /** 读取交织的浮点 PCM，返回帧数；输入结束时返回零。 / Reads interleaved float PCM, returning the number of frames, or zero at end of input. */
    public fun read(output: FloatArray, maxFrames: Int = output.size / channels): Int {
        val native = owner.requireDecoder(this)
        require(maxFrames >= 0 && maxFrames <= output.size / channels)
        if (maxFrames == 0) return 0
        return checkResult(NativeFfmpeg.decoderRead(native, output, maxFrames))
    }

    /** 向后定位到最近的解复用器定位点，位置相对于输入起点。 / Seeks backward to the closest demuxer seek point, with position relative to input start. */
    public fun seek(positionUs: Long) {
        val native = owner.requireDecoder(this)
        require(positionUs >= 0)
        checkResult(NativeFfmpeg.decoderSeek(native, positionUs))
    }

    public override fun close(): Unit = owner.closeDecoder(this)
}

private fun Long.knownDuration(): Long? = takeUnless { it == Long.MIN_VALUE }
