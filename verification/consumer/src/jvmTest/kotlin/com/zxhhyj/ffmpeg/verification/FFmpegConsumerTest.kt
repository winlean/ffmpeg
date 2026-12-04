package com.zxhhyj.ffmpeg.verification

import kotlin.test.Test
import kotlin.test.assertNull

class FFmpegConsumerTest {
    @Test
    fun packagedNativeLibraryWorksWithoutExternalLibraryPath() {
        assertNull(System.getProperty("ffmpegNativeDir"))
        verifyNativeFFmpeg()
    }
}
