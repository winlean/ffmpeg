@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.zxhhyj.ffmpeg

import cnames.structs.ffmpeg_context
import com.zxhhyj.ffmpeg.cinterop.*
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.StableRef
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.asStableRef
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.posix.memcpy

internal actual class NativeHandle(internal val pointer: CPointer<ffmpeg_context>)

internal actual object NativeFfmpeg {
    private const val INVALID_ARGUMENT = -22

    actual fun version(): String = ffmpeg_version()!!.toKString()

    actual fun openPath(path: String): NativeOpenResult {
        if ('\u0000' in path) return NativeOpenResult(null, INVALID_ARGUMENT)
        return open { ffmpeg_open_path(path, it) }
    }

    actual fun openMemory(bytes: ByteArray): NativeOpenResult {
        if (bytes.isEmpty()) return NativeOpenResult(null, INVALID_ARGUMENT)
        return bytes.usePinned { pinned ->
            open { ffmpeg_open_memory(pinned.addressOf(0).reinterpret(), bytes.size, it) }
        }
    }

    // Kotlin/Native 边界捕获所有 Throwable 并交回 Kotlin 调用方重抛。
    // Kotlin/Native boundary catches every Throwable and returns it to the Kotlin caller for rethrowing.
    @Suppress("level:noCatchThrowable")
    actual fun openStream(source: AVDataSource, hint: String?): NativeOpenResult {
        if (hint != null && '\u0000' in hint) {
            source.close()
            return NativeOpenResult(null, INVALID_ARGUMENT)
        }
        val bridge = AVDataSourceBridge(source)
        val seekable = try {
            source.seekable
        } catch (error: Throwable) {
            bridge.close()
            return NativeOpenResult(null, STREAM_IO_ERROR) { error }
        }
        val ref = StableRef.create(bridge)
        val result = open { out ->
            ffmpeg_open_stream(
                streamReadCallback,
                streamSizeCallback,
                streamCloseCallback,
                if (seekable) 1 else 0,
                ref.asCPointer(),
                hint,
                out,
            )
        }
        return result.copy(takeError = bridge::takeError)
    }

    private val streamReadCallback = staticCFunction {
            opaque: COpaquePointer?,
            offset: Long,
            destination: CPointer<kotlinx.cinterop.UByteVar>?,
            bufferSize: Int,
        ->
        val bridge = opaque?.asStableRef<AVDataSourceBridge>()?.get()
            ?: return@staticCFunction INVALID_ARGUMENT
        if (destination == null || bufferSize <= 0) return@staticCFunction INVALID_ARGUMENT
        val read = bridge.readAt(offset, bufferSize)
        if (read > 0) {
            bridge.buffer.usePinned { pinned ->
                memcpy(destination, pinned.addressOf(0), read.convert())
            }
        }
        read
    }

    private val streamSizeCallback = staticCFunction { opaque: COpaquePointer? ->
        opaque?.asStableRef<AVDataSourceBridge>()?.get()?.size() ?: -1L
    }

    private val streamCloseCallback = staticCFunction { opaque: COpaquePointer? ->
        val ref = opaque?.asStableRef<AVDataSourceBridge>() ?: return@staticCFunction
        try {
            ref.get().close()
        } finally {
            ref.dispose()
        }
    }

    private inline fun open(call: (CPointer<CPointerVar<ffmpeg_context>>) -> Int): NativeOpenResult = memScoped {
        val out = alloc<CPointerVar<ffmpeg_context>>()
        out.value = null
        val error = call(out.ptr)
        if (error < 0) return@memScoped NativeOpenResult(null, error)
        val pointer = out.value ?: return@memScoped NativeOpenResult(null, INVALID_ARGUMENT)
        NativeOpenResult(NativeHandle(pointer), error)
    }

    actual fun close(handle: NativeHandle) = ffmpeg_close(handle.pointer)

    actual fun formatName(handle: NativeHandle): String? = ffmpeg_format_name(handle.pointer)?.toKString()

    actual fun streamCount(handle: NativeHandle): Int = ffmpeg_stream_count(handle.pointer)

    actual fun bestAudioStream(handle: NativeHandle): Int = ffmpeg_find_best_audio_stream(handle.pointer)

    actual fun durationUs(handle: NativeHandle, stream: Int): Long = ffmpeg_duration_us(handle.pointer, stream)

    actual fun bitRate(handle: NativeHandle, stream: Int): Long = ffmpeg_bit_rate(handle.pointer, stream)

    actual fun streamType(handle: NativeHandle, stream: Int): Int = ffmpeg_stream_type(handle.pointer, stream)

    actual fun codecName(handle: NativeHandle, stream: Int): String? =
        ffmpeg_stream_codec_name(handle.pointer, stream)?.toKString()

    actual fun sampleRate(handle: NativeHandle, stream: Int): Int = ffmpeg_stream_sample_rate(handle.pointer, stream)

    actual fun channels(handle: NativeHandle, stream: Int): Int = ffmpeg_stream_channels(handle.pointer, stream)

    actual fun bitsPerSample(handle: NativeHandle, stream: Int): Int =
        ffmpeg_stream_bits_per_sample(handle.pointer, stream)

    actual fun metadata(handle: NativeHandle, stream: Int): Map<String, String> = buildMap {
        val count = ffmpeg_metadata_count(handle.pointer, stream)
        for (index in 0 until count) {
            val key = ffmpeg_metadata_key(handle.pointer, stream, index)?.toKString() ?: continue
            val value = ffmpeg_metadata_value(handle.pointer, stream, index)?.toKString() ?: continue
            put(key, value)
        }
    }

    actual fun attachedPicture(handle: NativeHandle, stream: Int): ByteArray? {
        val size = ffmpeg_attached_picture_size(handle.pointer, stream)
        if (size <= 0) return null
        return ffmpeg_attached_picture_data(handle.pointer, stream)?.reinterpret<ByteVar>()?.readBytes(size)
    }

    actual fun attachedPictureMime(handle: NativeHandle, stream: Int): String? =
        ffmpeg_attached_picture_mime(handle.pointer, stream)?.toKString()

    actual fun decoderOpen(handle: NativeHandle, stream: Int, sampleRate: Int, channels: Int): Int =
        ffmpeg_decoder_open(handle.pointer, stream, sampleRate, channels)

    actual fun decoderSampleRate(handle: NativeHandle): Int = ffmpeg_decoder_output_sample_rate(handle.pointer)

    actual fun decoderChannels(handle: NativeHandle): Int = ffmpeg_decoder_output_channels(handle.pointer)

    actual fun decoderRead(handle: NativeHandle, output: FloatArray, maxFrames: Int): Int {
        val channels = decoderChannels(handle)
        if (channels <= 0 || maxFrames < 0 || maxFrames > output.size / channels) return INVALID_ARGUMENT
        if (maxFrames == 0) return 0
        return output.usePinned { pinned ->
            ffmpeg_decoder_read(handle.pointer, pinned.addressOf(0), maxFrames)
        }
    }

    actual fun decoderSeek(handle: NativeHandle, positionUs: Long): Int = ffmpeg_decoder_seek(handle.pointer, positionUs)

    actual fun decoderClose(handle: NativeHandle) = ffmpeg_decoder_close(handle.pointer)

    actual fun errorMessage(code: Int): String = memScoped {
        val size = 256
        val buffer = allocArray<ByteVar>(size)
        ffmpeg_error_message(code, buffer, size)
        buffer.toKString()
    }
}
