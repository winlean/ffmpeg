package com.zxhhyj.ffmpeg.verification

import android.app.Activity
import android.os.Bundle
import android.widget.TextView
import com.zxhhyj.ffmpeg.FFmpeg

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            text = runCatching {
                verifyNativeFFmpeg()
                "FFmpeg ${FFmpeg.version}: WAV metadata and audio decoding verified"
            }.getOrElse { "FFmpeg verification failed: $it" }
        })
    }
}
