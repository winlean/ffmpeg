# ffmpeg

基于 Kotlin Multiplatform 的 FFmpeg 9.1 音频封装（`FFmpeg.CORE_VERSION`）：提供音频解复用、解码与重采样，覆盖 Android、JVM、Linux x86_64、Windows x86_64 与 OpenHarmony arm64（Wasm 保留相同 API 契约并报告后端缺失）。原生后端为纯本地音频裁剪构建，不包含 GPL / nonfree、网络、编码器与滤波器。

## 示例

`AVFormatContext` 与 `AudioDecoder` 均实现 `AutoCloseable`，支持文件路径与内存字节两种输入（见 [FFmpeg.kt](src/commonMain/kotlin/com/zxhhyj/ffmpeg/FFmpeg.kt)）：

```kotlin
import com.zxhhyj.ffmpeg.FFmpeg

// 读取容器、音轨与编码信息（同样支持 FFmpeg.openInput(path)）
fun printInfo(bytes: ByteArray) {
    FFmpeg.openInput(bytes).use { format ->
        println("${format.formatName}, ${format.durationUs} us, ${format.bitRate} bit/s")
        for (stream in format.streams) {
            val codec = stream.codecParameters
            println("${stream.index}: ${codec.codecName}, ${codec.sampleRate} Hz, ${codec.channels} ch")
        }
    }
}

// 解码并重采样为交织浮点 PCM（sampleRate / channels 传 0 则沿用输入流参数）
fun decodeToPcm(path: String): FloatArray {
    FFmpeg.openInput(path).use { format ->
        format.openAudioDecoder(sampleRate = 44_100, channels = 2).use { decoder ->
            val buffer = FloatArray(decoder.channels * 1024)
            val output = ArrayList<Float>()
            while (true) {
                val frames = decoder.read(buffer)
                if (frames == 0) break
                for (i in 0 until frames * decoder.channels) output.add(buffer[i])
            }
            return output.toFloatArray()
        }
    }
}
```

> [!NOTE]
> 同一个 `AVFormatContext` / `AudioDecoder` 实例同一时刻仅限单调用方使用；原生错误包装为 `FFmpegException`，已关闭后继续调用抛出 `IllegalStateException`。

## 接入

快照版本从 https://winlean.github.io/maven-repo 获取，正式版本见 [Releases](https://github.com/winlean/ffmpeg/releases)：

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        maven("https://winlean.github.io/maven-repo")
        mavenCentral()
    }
}
```

```kotlin
// build.gradle.kts
kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation("com.zxhhyj:ffmpeg:0.1.0-SNAPSHOT")
        }
    }
}
```

Android 会自动传递引入含四架构 `.so` 的 JNI AAR，JVM jar 内置 Linux 与 Windows JNI 库；OpenHarmony `ohosArm64` 改用 `com.zxhhyj:ffmpeg-ohos`。

## 许可证

基于 [MIT License](LICENSE) 开源。
