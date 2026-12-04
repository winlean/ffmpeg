package com.zxhhyj.ffmpeg

import java.nio.file.Files
import java.nio.file.Paths

internal actual fun loadFfmpegNative() {
    val resourcePath = jniResourcePath(System.getProperty("os.name", ""), System.getProperty("os.arch", ""))
    val fileName = resourcePath.substringAfterLast('/')
    val resource = NativeFfmpegBindings::class.java.getResource(resourcePath)
    if (resource != null) {
        val directory = Files.createTempDirectory("ffmpeg-")
        directory.toFile().deleteOnExit()
        val library = directory.resolve(fileName)
        library.toFile().deleteOnExit()
        resource.openStream().use { Files.copy(it, library) }
        System.load(library.toAbsolutePath().toString())
        return
    }

    val developmentDirectory = System.getProperty("ffmpegNativeDir")?.takeIf { it.isNotBlank() }
        ?: throw UnsatisfiedLinkError("Missing bundled FFmpeg JNI library $resourcePath")
    System.load(Paths.get(developmentDirectory).resolve(fileName).toAbsolutePath().toString())
}

internal fun jniResourcePath(osName: String, osArch: String): String {
    if (osArch.equals("amd64", ignoreCase = true) || osArch.equals("x86_64", ignoreCase = true)) {
        if (osName.equals("Linux", ignoreCase = true)) {
            return "/natives/linux-x86_64/libffmpeg_bridge_jni.so"
        }
        if (osName.startsWith("Windows", ignoreCase = true)) {
            return "/natives/windows-x86_64/ffmpeg_bridge_jni.dll"
        }
    }
    throw UnsatisfiedLinkError("Unsupported FFmpeg JVM platform: $osName ($osArch). Supported platforms: Linux x86_64, Windows x86_64")
}
