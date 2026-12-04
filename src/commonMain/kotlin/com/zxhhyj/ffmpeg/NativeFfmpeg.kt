package com.zxhhyj.ffmpeg

internal expect class NativeHandle

internal data class NativeOpenResult(val handle: NativeHandle?, val error: Int)

internal expect object NativeFfmpeg {
    fun version(): String
    fun openPath(path: String): NativeOpenResult
    fun openMemory(bytes: ByteArray): NativeOpenResult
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
