package com.zxhhyj.ffmpeg

internal expect fun loadFfmpegNative()

internal actual class NativeHandle internal constructor(internal val pointer: Long)

internal actual object NativeFfmpeg {
    actual fun version(): String = NativeFfmpegBindings.versionNative().decodeToString()

    actual fun openPath(path: String): NativeOpenResult {
        val pointer = LongArray(1)
        val error = NativeFfmpegBindings.openPathNative(path.encodeToByteArray(), pointer)
        return NativeOpenResult(pointer[0].takeIf { it != 0L }?.let(::NativeHandle), error)
    }

    actual fun openMemory(bytes: ByteArray): NativeOpenResult {
        val pointer = LongArray(1)
        val error = NativeFfmpegBindings.openMemoryNative(bytes, pointer)
        return NativeOpenResult(pointer[0].takeIf { it != 0L }?.let(::NativeHandle), error)
    }

    // JNI 边界捕获所有 Throwable 并交回 Kotlin 调用方重抛。
    // JNI boundary catches every Throwable and returns it to the Kotlin caller for rethrowing.
    @Suppress("level:noCatchThrowable")
    actual fun openStream(source: AVDataSource, hint: String?): NativeOpenResult {
        val bridge = AVDataSourceBridge(source)
        val seekable = try {
            source.seekable
        } catch (error: Throwable) {
            bridge.close()
            return NativeOpenResult(null, STREAM_IO_ERROR) { error }
        }
        val pointer = LongArray(1)
        val hintBytes = hint?.takeIf { it.isNotEmpty() }?.encodeToByteArray()
        val error = NativeFfmpegBindings.openStreamNative(bridge, bridge.buffer, seekable, hintBytes, pointer)
        if (pointer[0] == 0L) bridge.close()
        return NativeOpenResult(pointer[0].takeIf { it != 0L }?.let(::NativeHandle), error, bridge::takeError)
    }

    actual fun close(handle: NativeHandle) = NativeFfmpegBindings.closeNative(handle.pointer)

    actual fun formatName(handle: NativeHandle): String? =
        NativeFfmpegBindings.formatNameNative(handle.pointer)?.decodeToString()

    actual fun streamCount(handle: NativeHandle): Int = NativeFfmpegBindings.streamCountNative(handle.pointer)

    actual fun bestAudioStream(handle: NativeHandle): Int = NativeFfmpegBindings.bestAudioStreamNative(handle.pointer)

    actual fun durationUs(handle: NativeHandle, stream: Int): Long =
        NativeFfmpegBindings.durationUsNative(handle.pointer, stream)

    actual fun bitRate(handle: NativeHandle, stream: Int): Long =
        NativeFfmpegBindings.bitRateNative(handle.pointer, stream)

    actual fun streamType(handle: NativeHandle, stream: Int): Int =
        NativeFfmpegBindings.streamTypeNative(handle.pointer, stream)

    actual fun codecName(handle: NativeHandle, stream: Int): String? =
        NativeFfmpegBindings.codecNameNative(handle.pointer, stream)?.decodeToString()

    actual fun sampleRate(handle: NativeHandle, stream: Int): Int =
        NativeFfmpegBindings.sampleRateNative(handle.pointer, stream)

    actual fun channels(handle: NativeHandle, stream: Int): Int =
        NativeFfmpegBindings.channelsNative(handle.pointer, stream)

    actual fun bitsPerSample(handle: NativeHandle, stream: Int): Int =
        NativeFfmpegBindings.bitsPerSampleNative(handle.pointer, stream)

    actual fun metadata(handle: NativeHandle, stream: Int): Map<String, String> = buildMap {
        val count = NativeFfmpegBindings.metadataCountNative(handle.pointer, stream)
        for (index in 0 until count) {
            val key = NativeFfmpegBindings.metadataKeyNative(handle.pointer, stream, index)?.decodeToString() ?: continue
            val value = NativeFfmpegBindings.metadataValueNative(handle.pointer, stream, index)?.decodeToString() ?: continue
            put(key, value)
        }
    }

    actual fun attachedPicture(handle: NativeHandle, stream: Int): ByteArray? =
        NativeFfmpegBindings.attachedPictureNative(handle.pointer, stream)

    actual fun attachedPictureMime(handle: NativeHandle, stream: Int): String? =
        NativeFfmpegBindings.attachedPictureMimeNative(handle.pointer, stream)?.decodeToString()

    actual fun decoderOpen(handle: NativeHandle, stream: Int, sampleRate: Int, channels: Int): Int =
        NativeFfmpegBindings.decoderOpenNative(handle.pointer, stream, sampleRate, channels)

    actual fun decoderSampleRate(handle: NativeHandle): Int =
        NativeFfmpegBindings.decoderSampleRateNative(handle.pointer)

    actual fun decoderChannels(handle: NativeHandle): Int =
        NativeFfmpegBindings.decoderChannelsNative(handle.pointer)

    actual fun decoderRead(handle: NativeHandle, output: FloatArray, maxFrames: Int): Int =
        NativeFfmpegBindings.decoderReadNative(handle.pointer, output, maxFrames)

    actual fun decoderSeek(handle: NativeHandle, positionUs: Long): Int =
        NativeFfmpegBindings.decoderSeekNative(handle.pointer, positionUs)

    actual fun decoderClose(handle: NativeHandle) = NativeFfmpegBindings.decoderCloseNative(handle.pointer)

    actual fun errorMessage(code: Int): String =
        NativeFfmpegBindings.errorMessageNative(code)?.decodeToString() ?: "FFmpeg error $code"
}

internal object NativeFfmpegBindings {
    init {
        loadFfmpegNative()
    }

    @JvmStatic external fun versionNative(): ByteArray
    @JvmStatic external fun openPathNative(path: ByteArray, out: LongArray): Int
    @JvmStatic external fun openMemoryNative(bytes: ByteArray, out: LongArray): Int
    @JvmStatic external fun openStreamNative(
        bridge: AVDataSourceBridge,
        buffer: ByteArray,
        seekable: Boolean,
        hint: ByteArray?,
        out: LongArray,
    ): Int
    @JvmStatic external fun closeNative(handle: Long)
    @JvmStatic external fun formatNameNative(handle: Long): ByteArray?
    @JvmStatic external fun streamCountNative(handle: Long): Int
    @JvmStatic external fun bestAudioStreamNative(handle: Long): Int
    @JvmStatic external fun durationUsNative(handle: Long, stream: Int): Long
    @JvmStatic external fun bitRateNative(handle: Long, stream: Int): Long
    @JvmStatic external fun streamTypeNative(handle: Long, stream: Int): Int
    @JvmStatic external fun codecNameNative(handle: Long, stream: Int): ByteArray?
    @JvmStatic external fun sampleRateNative(handle: Long, stream: Int): Int
    @JvmStatic external fun channelsNative(handle: Long, stream: Int): Int
    @JvmStatic external fun bitsPerSampleNative(handle: Long, stream: Int): Int
    @JvmStatic external fun metadataCountNative(handle: Long, stream: Int): Int
    @JvmStatic external fun metadataKeyNative(handle: Long, stream: Int, index: Int): ByteArray?
    @JvmStatic external fun metadataValueNative(handle: Long, stream: Int, index: Int): ByteArray?
    @JvmStatic external fun attachedPictureNative(handle: Long, stream: Int): ByteArray?
    @JvmStatic external fun attachedPictureMimeNative(handle: Long, stream: Int): ByteArray?
    @JvmStatic external fun decoderOpenNative(handle: Long, stream: Int, sampleRate: Int, channels: Int): Int
    @JvmStatic external fun decoderSampleRateNative(handle: Long): Int
    @JvmStatic external fun decoderChannelsNative(handle: Long): Int
    @JvmStatic external fun decoderReadNative(handle: Long, output: FloatArray, maxFrames: Int): Int
    @JvmStatic external fun decoderSeekNative(handle: Long, positionUs: Long): Int
    @JvmStatic external fun decoderCloseNative(handle: Long)
    @JvmStatic external fun errorMessageNative(code: Int): ByteArray?
}
