package com.zxhhyj.ffmpeg

internal expect class NativeHandle

internal data class NativeOpenResult(
    val handle: NativeHandle?,
    val error: Int,
    val takeError: (() -> Throwable?)? = null,
)

internal const val STREAM_IO_BUFFER_SIZE: Int = 32 * 1024
internal const val STREAM_IO_ERROR: Int = -5

/** 桥接 Kotlin [AVDataSource] 与 C / JNI 回调；保证 [close] 幂等并保留首个异常。 */
internal class AVDataSourceBridge(
    private val source: AVDataSource,
    val buffer: ByteArray = ByteArray(STREAM_IO_BUFFER_SIZE),
) {
    private var pendingError: Throwable? = null
    private var closed = false

    // FFI 回调边界必须捕获所有 Throwable 并留存后交由 Kotlin 调用方重抛，不能让异常跨越原生栈帧。
    // The FFI callback boundary must catch every Throwable and rethrow it to the Kotlin caller; exceptions must not cross native frames.
    @Suppress("level:noCatchThrowable")
    fun readAt(offset: Long, length: Int): Int {
        if (closed) return STREAM_IO_ERROR
        val limit = length.coerceAtMost(buffer.size)
        if (limit <= 0) return 0
        return try {
            val read = source.readAt(offset, buffer, limit)
            when {
                read <= 0 -> 0
                read > limit -> error("AVDataSource.readAt returned $read > $limit")
                else -> read
            }
        } catch (error: Throwable) {
            pendingError = error
            STREAM_IO_ERROR
        }
    }

    @Suppress("level:noCatchThrowable")
    fun size(): Long {
        if (closed) return -1L
        return try {
            source.size?.takeIf { it >= 0L } ?: -1L
        } catch (error: Throwable) {
            pendingError = error
            -1L
        }
    }

    @Suppress("level:noCatchThrowable")
    fun close() {
        if (closed) return
        closed = true
        try {
            source.close()
        } catch (error: Throwable) {
            if (pendingError == null) pendingError = error
        }
    }

    fun takeError(): Throwable? = pendingError.also { pendingError = null }
}

internal expect object NativeFfmpeg {
    fun version(): String
    fun openPath(path: String): NativeOpenResult
    fun openMemory(bytes: ByteArray): NativeOpenResult
    fun openStream(source: AVDataSource, hint: String?): NativeOpenResult
    fun close(handle: NativeHandle)
    fun formatName(handle: NativeHandle): String?
    fun streamCount(handle: NativeHandle): Int
    fun bestAudioStream(handle: NativeHandle): Int
    fun durationUs(handle: NativeHandle, stream: Int): Long
    fun bitRate(handle: NativeHandle, stream: Int): Long
    fun streamType(handle: NativeHandle, stream: Int): Int
    fun codecName(handle: NativeHandle, stream: Int): String?
    fun sampleRate(handle: NativeHandle, stream: Int): Int
    fun channels(handle: NativeHandle, stream: Int): Int
    fun bitsPerSample(handle: NativeHandle, stream: Int): Int
    fun metadata(handle: NativeHandle, stream: Int): Map<String, String>
    fun attachedPicture(handle: NativeHandle, stream: Int): ByteArray?
    fun attachedPictureMime(handle: NativeHandle, stream: Int): String?
    fun decoderOpen(handle: NativeHandle, stream: Int, sampleRate: Int, channels: Int): Int
    fun decoderSampleRate(handle: NativeHandle): Int
    fun decoderChannels(handle: NativeHandle): Int
    fun decoderRead(handle: NativeHandle, output: FloatArray, maxFrames: Int): Int
    fun decoderSeek(handle: NativeHandle, positionUs: Long): Int
    fun decoderClose(handle: NativeHandle)
    fun errorMessage(code: Int): String
}
