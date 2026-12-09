[中文](README.md)

# ffmpeg

A Kotlin Multiplatform wrapper around the official FFmpeg library: audio demuxing, decoding and resampling go through the official FFmpeg 9.1 native library on Android, JVM, Linux x86_64, Windows x86_64 and OpenHarmony arm64, while the Wasm target keeps the same API contract and reports the missing backend explicitly.

## Features

- **An audio-only trimmed build**: the native backend is pinned to FFmpeg 9.1 (`FFmpeg.CORE_VERSION`) and enables only local audio demuxing, decoding and resampling; GPL parts, nonfree parts, networking, external codec libraries, encoders and filters are all disabled.
- **Two kinds of input**: `FFmpeg.openInput(path)` reads a file and `FFmpeg.openInput(bytes)` hands in-memory bytes to the native layer, so modifying the original array afterwards does not affect an already opened context.
- **Container and stream information**: `AVFormatContext` exposes `formatName`, `durationUs`, `bitRate`, `metadata`, `streamCount`, `streams`, `bestAudioStream` and `stream(index)`.
- **Per-stream codec parameters**: `AVStream` provides `AVCodecParameters` (media type, codec name, sample rate, channels, bits per sample, bitrate), the stream duration, that stream's metadata, and the embedded `AVAttachedPicture` (raw bytes plus MIME type).
- **Float PCM decoding**: `openAudioDecoder` returns interleaved `FloatArray` output; `read` returns the number of frames decoded, or zero at end of input.
- **Optional resampling**: passing zero for `sampleRate` and `channels` to `openAudioDecoder` reuses the input stream values; any other value makes FFmpeg resample to the requested parameters.
- **Backward seeking**: `AudioDecoder.seek(positionUs)` seeks back to the closest demuxer seek point, with the position relative to the start of the input.
- **Explicit failure semantics**: native errors are wrapped in `FFmpegException` carrying the FFmpeg error code; empty bytes and paths containing NUL throw `IllegalArgumentException`; using a closed context or decoder throws `IllegalStateException`, and repeated `close()` calls are idempotent.
- **Natives shipped inside the artifacts**: on JVM the Linux and Windows JNI libraries are packed as `natives/` resources, copied to a temporary directory and loaded with `System.load`; on Android the `ffmpeg-jni-android` AAR provides `.so` files for four ABIs.

## Supported platforms

| Target | Gradle target | Native backend | Notes |
| --- | --- | --- | --- |
| Android | `android` (`com.android.kotlin.multiplatform.library`) | JNI; the `ffmpeg-jni-android` AAR contains `armeabi-v7a`, `arm64-v8a`, `x86` and `x86_64` | `namespace` is `com.zxhhyj.ffmpeg`, `minSdk` is 29, JVM target is 17 |
| JVM | `jvm()` | JNI; the jar packages `natives/linux-x86_64/libffmpeg_bridge_jni.so` and `natives/windows-x86_64/ffmpeg_bridge_jni.dll` | JVM target is 17; only Linux and Windows x86_64 hosts are supported |
| Linux x86_64 | `linuxX64()` | Cinterop against the static libraries `libffmpeg_bridge_core.a`, `libavformat.a`, `libavcodec.a`, `libswresample.a` and `libavutil.a` | Statically linked |
| Windows x86_64 | `mingwX64()` | The same static libraries built with MinGW | Off a Windows host the tests can be linked but not run |
| WebAssembly | `wasmJs { browser() }` | None | Keeps the API contract, `available` is `false` and calls fail explicitly |
| OpenHarmony arm64 | `ohosArm64()`, provided by the `ohos/` sub-build | Cinterop against static libraries | Requires the OpenHarmony `Kotlin/Native` distribution |

The Android target is enabled by default and can be turned off with `-PffmpegAndroid=false` so that a JVM-only verification runs on hosts without an Android SDK.

## Dependency coordinates

- group: `com.zxhhyj`
- version: `1.0.0-alpha01`, overridable at build time with `-PffmpegVersion=<version>`
- repository: `https://maven.cnb.cool/zxhhyj.com/maven/-/packages/`

| Artifact | Contents |
| --- | --- |
| `com.zxhhyj:ffmpeg` | Root KMP module; the remaining variants are listed below |
| `com.zxhhyj:ffmpeg-jvm` | JVM variant with the Linux and Windows JNI resources |
| `com.zxhhyj:ffmpeg-android` | Android variant |
| `com.zxhhyj:ffmpeg-jni-android` | AAR with the Android JNI binding, pulled in transitively by `ffmpeg-android` |
| `com.zxhhyj:ffmpeg-linuxx64` | Linux x86_64 variant |
| `com.zxhhyj:ffmpeg-mingwx64` | Windows x86_64 variant |
| `com.zxhhyj:ffmpeg-wasm-js` | Wasm variant |
| `com.zxhhyj:ffmpeg-ohos` | OpenHarmony root KMP module |
| `com.zxhhyj:ffmpeg-ohos-ohosarm64` | OpenHarmony arm64 variant |

A Kotlin Multiplatform project normally needs only the root coordinate:

```kotlin
repositories {
    maven("https://maven.cnb.cool/zxhhyj.com/maven/-/packages/")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation("com.zxhhyj:ffmpeg:1.0.0-alpha01")
        }
    }
}
```

Android needs the same single coordinate; `ffmpeg-jni-android` comes in through `ffmpeg-android` automatically.

## Quick start

The public API lives in the `com.zxhhyj.ffmpeg` package. `AVFormatContext` and `AudioDecoder` are both `AutoCloseable`, so `use` manages their lifetime; like FFmpeg's own format and codec contexts, an instance must be confined to one caller at a time.

### Read container and stream information

```kotlin
import com.zxhhyj.ffmpeg.FFmpeg

fun printInfo(bytes: ByteArray) {
    FFmpeg.openInput(bytes).use { format ->
        println("${format.formatName} - ${format.durationUs} us, ${format.bitRate} bit/s")
        println(format.metadata)
        for (stream in format.streams) {
            val codec = stream.codecParameters
            println("${stream.index}: ${codec.codecType} ${codec.codecName}, ${codec.sampleRate} Hz, ${codec.channels} ch")
        }
        println("best audio stream: ${format.bestAudioStream}")
    }
}
```

To read a file, hand the path to `openInput`:

```kotlin
val format = FFmpeg.openInput("/music/song.flac")
```

### Decode to float PCM

```kotlin
fun decode(bytes: ByteArray): FloatArray {
    FFmpeg.openInput(bytes).use { format ->
        format.openAudioDecoder().use { decoder ->
            val buffer = FloatArray(decoder.channels * 1024)
            val output = ArrayList<Float>()
            while (true) {
                val frames = decoder.read(buffer)
                if (frames == 0) break
                for (index in 0 until frames * decoder.channels) output.add(buffer[index])
            }
            return output.toFloatArray()
        }
    }
}
```

Pass explicit target values when a fixed sample rate or channel count is needed, and FFmpeg performs the resampling:

```kotlin
format.openAudioDecoder(sampleRate = 44_100, channels = 2).use { decoder ->
    println("${decoder.sampleRate} Hz, ${decoder.channels} ch")
}
```

`AudioDecoder.seek(positionUs)` moves the read position back to the closest demuxer seek point, with the position relative to the start of the input.

## Building and verifying

You need JDK 17 or newer and Gradle 9.7.1 (the wrapper is included). Building the Android target additionally needs the Android SDK, NDK and CMake, and building the native targets needs a C toolchain.

Common tasks:

| Task | Purpose |
| --- | --- |
| `:jvmTest` | Runs the 10 JVM tests |
| `:compileKotlinWasmJs` | Compiles the Wasm target to keep the API contract checkable |
| `:linuxX64Test` | Generates the cinterop binding, links and runs the Linux native tests |
| `:linkDebugTestMingwX64` | Links the Windows test program on Linux without running it |
| `:assembleAndroidMain` | Packages the KMP Android artifact `build/outputs/aar/ffmpeg.aar` |
| `:jni-android:assembleRelease` | Packages the Android JNI AAR `jni-android/build/outputs/aar/jni-android-release.aar` |
| `:jni-android:verifyNativeLibraries` | Checks that the JNI libraries for all four ABIs were produced |
| `:verifyJvmNativeResources` | Checks that the JNI libraries for both platforms are present in the JVM resources |
| `:publishAllPublicationsToStagingRepository` | Publishes every publication to the local staging repository |

`:linuxX64Test` and `:linkDebugTestMingwX64` need the static libraries under `build/native/<target>/lib`, which are built with CMake for FFmpeg and the bridge first; `scripts/ci/ffmpeg-native.sh linuxX64` performs that step and `scripts/ci/build.sh linuxX64` runs it as part of the flow.

Build switches:

| Property | Default | Effect |
| --- | --- | --- |
| `-PffmpegVersion=` | `1.0.0-alpha01` | Overrides the release version |
| `-PffmpegAndroid=` | `true` | Enables or disables the Android target |
| `-PffmpegNative=` | `true` | Enables or disables `linuxX64` and `mingwX64` |
| `-PffmpegNativeTarget=` | `all` | Builds a single native target: `all`, `linuxX64` or `mingwX64` |
| `-PffmpegNativeDir=` | unset | Uses JNI libraries from an external directory instead of the packaged resources during tests |
| `-PstagingRepoUrl=` | `build/maven-staging` | Overrides the staging repository URL |
| `-PpublishRepoUrl=` | `https://maven.cnb.cool/zxhhyj.com/maven/-/packages/` | Overrides the publishing repository URL |

The CI scripts wrap these flows per target:

```bash
bash scripts/ci/build.sh jvm        # :jvmTest and :compileKotlinWasmJs
bash scripts/ci/build.sh linuxX64   # builds the FFmpeg static libraries and the C bridge test, then runs :linuxX64Test
bash scripts/ci/build.sh android    # builds the JNI libraries for four ABIs, then :assembleAndroidMain and the AAR checks
bash scripts/ci/windows.sh          # links the Windows JNI and native test program
bash scripts/ci/ohos.sh             # builds the OpenHarmony native libraries and links the tests
bash scripts/ci/release.sh stage 1.0.0-alpha01   # stages into a local Maven repository
```

`tests/native/ffmpeg_bridge_test.c` is a C-level bridge test that `scripts/ci/build.sh linuxX64` compiles and runs to verify the bridge's C interface independently of Kotlin.

### What `verification/` is for

`verification/` holds three independent consumer builds that verify the published Maven artifacts themselves, not the source tree. They are pointed at the repository under test with `-PverificationRepo=<repository URL>` and `-PffmpegVersion=<version>`.

- `verification/consumer`: a Kotlin Multiplatform consumer covering JVM, Linux x86_64, Windows x86_64 and Wasm through `:jvmTest`, `:linuxX64Test`, `:linkDebugTestMingwX64` and `:compileKotlinWasmJs`. It asserts that the JVM side loads the native library shipped in the jar without any extra `ffmpegNativeDir`.
- `verification/android`: an Android application consumer. Its `verifyNativePackaging` task checks that the dependency graph contains only `ffmpeg`, `ffmpeg-android` and `ffmpeg-jni-android`, that the APK ships only the four target ABIs' `libffmpeg_bridge_jni.so`, and that the JNI binding class name survives R8 minification.
- `verification/ohos`: an OpenHarmony consumer whose `:linkDebugTestOhosArm64` confirms that the `ffmpeg-ohos` variant links.

## Third-party components and licenses

**The wrapper itself is released under the MIT license**; see [LICENSE](LICENSE) for the full text. The native artifacts shipped with it, however, embed third-party components that keep their own licenses. That distinction matters for compliance: the whole artifact is not plain MIT.

The third-party license texts ship inside the artifacts under `META-INF/licenses/`, which corresponds to `src/commonMain/resources/META-INF/licenses/` and `src/jvmMain/resources/META-INF/licenses/` in the source tree:

| Component | License | License files |
| --- | --- | --- |
| FFmpeg 9.1 | LGPL-2.1-or-later | `licenses/ffmpeg/COPYING.LGPLv2.1`, `licenses/ffmpeg/UPSTREAM-LICENSE`, `licenses/ffmpeg/NOTICE` |
| GCC runtime library | GPLv3 with the GCC Runtime Library Exception | `licenses/gcc-runtime/COPYING3`, `licenses/gcc-runtime/COPYING.RUNTIME` |

`licenses/ffmpeg/NOTICE` records the FFmpeg version shipped in the artifacts and the scope of the build: upstream is tag `n9.1` of `https://github.com/FFmpeg/FFmpeg`, commit `74e4393595cf2b5857f0da925c4e0dd74ea306e5`, with only local audio demuxing, decoding and resampling enabled and GPL, nonfree, networking, external codec libraries, encoders and filters disabled.

What this means in practice:

- JVM and Android load FFmpeg dynamically through JNI; the `.so` and `.dll` files ship inside the artifacts and can be replaced wholesale with a rebuilt version.
- `linuxX64` and `mingwX64` link FFmpeg statically, so consumers must keep the ability to replace and relink FFmpeg as LGPL requires and provide the corresponding sources when needed; `NOTICE` documents how to rebuild the JNI and static libraries from a modified FFmpeg.

## License

The wrapper code and its build scripts are released under the MIT license; see [LICENSE](LICENSE) for the full text.

Third-party components are not covered by MIT; their licenses and the compliance notes are described in the previous section.
