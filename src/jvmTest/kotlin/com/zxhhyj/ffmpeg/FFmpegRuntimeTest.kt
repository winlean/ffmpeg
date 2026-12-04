package com.zxhhyj.ffmpeg

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FFmpegRuntimeTest {
    @Test
    fun pathAndMemoryHaveTheSameMetadata() {
        val directory = Files.createTempDirectory("ffmpeg-test-")
        val path = directory.resolve("音乐 🎵.wav")
        try {
            Files.write(path, AudioFixtures.wav)
            FFmpeg.openInput(path.toString()).use { file ->
                FFmpeg.openInput(AudioFixtures.wav).use { memory ->
                    assertEquals(memory.formatName, file.formatName)
                    assertEquals(memory.metadata, file.metadata)
                    assertEquals(memory.durationUs, file.durationUs)
                    assertEquals(memory.stream(0).codecParameters, file.stream(0).codecParameters)
                    file.openAudioDecoder().use { decoder -> assertTrue(decoder.read(FloatArray(128)) > 0) }
                }
            }
        } finally {
            Files.deleteIfExists(path)
            Files.deleteIfExists(directory)
        }
    }

    @Test
    fun bundledResourceSelectionSupportsOnlyBuiltPlatforms() {
        assertEquals("/natives/linux-x86_64/libffmpeg_bridge_jni.so", jniResourcePath("Linux", "amd64"))
        assertEquals("/natives/windows-x86_64/ffmpeg_bridge_jni.dll", jniResourcePath("Windows 11", "x86_64"))
        assertFailsWith<UnsatisfiedLinkError> { jniResourcePath("Linux", "aarch64") }
        assertFailsWith<UnsatisfiedLinkError> { jniResourcePath("Mac OS X", "aarch64") }
        assertNotNull(FFmpeg.version)
    }
}
