package com.zxhhyj.ffmpeg

internal actual fun loadFfmpegNative() {
    System.loadLibrary("ffmpeg_bridge_jni")
}
