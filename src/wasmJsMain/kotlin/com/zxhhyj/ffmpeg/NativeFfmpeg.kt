package com.zxhhyj.ffmpeg

internal actual class NativeHandle

private fun unavailable(): Nothing = throw UnsupportedOperationException("FFmpeg has no Wasm browser backend")

internal actual object NativeFfmpeg {
    actual fun version(): String = unavailable()
    actual fun openPath(path: String): NativeOpenResult = unavailable()
    actual fun openMemory(bytes: ByteArray): NativeOpenResult = unavailable()
    actual fun openStream(source: AVDataSource, hint: String?): NativeOpenResult = unavailable()
    actual fun close(handle: NativeHandle): Unit = unavailable()
    actual fun formatName(handle: NativeHandle): String? = unavailable()
    actual fun streamCount(handle: NativeHandle): Int = unavailable()
    actual fun bestAudioStream(handle: NativeHandle): Int = unavailable()
    actual fun durationUs(handle: NativeHandle, stream: Int): Long = unavailable()
    actual fun bitRate(handle: NativeHandle, stream: Int): Long = unavailable()
    actual fun streamType(handle: NativeHandle, stream: Int): Int = unavailable()
    actual fun codecName(handle: NativeHandle, stream: Int): String? = unavailable()
    actual fun sampleRate(handle: NativeHandle, stream: Int): Int = unavailable()
    actual fun channels(handle: NativeHandle, stream: Int): Int = unavailable()
    actual fun bitsPerSample(handle: NativeHandle, stream: Int): Int = unavailable()
    actual fun metadata(handle: NativeHandle, stream: Int): Map<String, String> = unavailable()
    actual fun attachedPicture(handle: NativeHandle, stream: Int): ByteArray? = unavailable()
    actual fun attachedPictureMime(handle: NativeHandle, stream: Int): String? = unavailable()
    actual fun decoderOpen(handle: NativeHandle, stream: Int, sampleRate: Int, channels: Int): Int = unavailable()
    actual fun decoderSampleRate(handle: NativeHandle): Int = unavailable()
    actual fun decoderChannels(handle: NativeHandle): Int = unavailable()
    actual fun decoderRead(handle: NativeHandle, output: FloatArray, maxFrames: Int): Int = unavailable()
    actual fun decoderSeek(handle: NativeHandle, positionUs: Long): Int = unavailable()
    actual fun decoderClose(handle: NativeHandle): Unit = unavailable()
    actual fun errorMessage(code: Int): String = unavailable()
}
