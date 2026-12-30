package com.zxhhyj.ffmpeg

/**
 * 供 FFmpeg 按需读取的随机访问输入源；与 [AVFormatContext] 一样，同一实例在同一时刻只能由一个调用方使用。
 * 所有权在调用 [FFmpeg.openInput] 时移交给 FFmpeg（打开失败时也会调用 [close]）。
 * Pull-based random-access input for FFmpeg; confined to one caller at a time like [AVFormatContext].
 */
public interface AVDataSource : AutoCloseable {
    /** 总字节长度（未知时返回 null；获取 Content-Length 后也可动态返回）。 */
    public val size: Long? get() = null

    /** 是否支持随机定位（Range 缓存场景为 true）。 */
    public val seekable: Boolean get() = size != null

    /**
     * 从文件偏移 [offset] 读取最多 [length] 字节写入 [buffer]（从下标 0 开始）。
     * 返回实际读取字节数；到达文件尾返回 0 或 -1；抛出异常时会中断当前调用并向 Kotlin 原样重抛。
     */
    public fun readAt(offset: Long, buffer: ByteArray, length: Int): Int

    public override fun close() {}
}

public object FFmpeg {
    public const val CORE_VERSION: String = "9.1"
    public val version: String get() = NativeFfmpeg.version()
    // 原生库可能缺失或加载失败（LinkageError / UnsatisfiedLinkError），可用性探测必须兜住所有 Throwable。
    // Native libraries may be missing or fail to load with LinkageError / UnsatisfiedLinkError; availability probing catches every Throwable.
    @get:Suppress("level:noCatchThrowable")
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

    /** [hint] 可选，用于辅助格式探测（如 "song.flac"）。 / Optional filename hint for container probing. */
    public fun openInput(source: AVDataSource, hint: String? = null): AVFormatContext {
        if (hint != null && '\u0000' in hint) {
            source.close()
            throw IllegalArgumentException("Input hint must not contain NUL bytes")
        }
        return open(NativeFfmpeg.openStream(source, hint))
    }

    private fun open(result: NativeOpenResult): AVFormatContext {
        if (result.error < 0) {
            result.takeError?.invoke()?.let { throw it }
            checkResult(result.error)
        }
        return AVFormatContext(checkNotNull(result.handle), result.takeError)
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
public class AVFormatContext internal constructor(
    private var handle: NativeHandle?,
    private val takeStreamError: (() -> Throwable?)? = null,
) : AutoCloseable {
    private var decoder: AudioDecoder? = null

    internal fun checkStreamResult(result: Int): Int {
        if (result < 0) {
            takeStreamError?.invoke()?.let { throw it }
            checkResult(result)
        }
        return result
    }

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
        return owner.checkStreamResult(NativeFfmpeg.decoderRead(native, output, maxFrames))
    }

    /** 向后定位到最近的解复用器定位点，位置相对于输入起点。 / Seeks backward to the closest demuxer seek point, with position relative to input start. */
    public fun seek(positionUs: Long) {
        val native = owner.requireDecoder(this)
        require(positionUs >= 0)
        owner.checkStreamResult(NativeFfmpeg.decoderSeek(native, positionUs))
    }

    public override fun close(): Unit = owner.closeDecoder(this)
}

private fun Long.knownDuration(): Long? = takeUnless { it == Long.MIN_VALUE }
