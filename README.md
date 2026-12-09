[English](README_EN.md)

# ffmpeg

基于 Kotlin Multiplatform 的 FFmpeg 封装：通过官方 FFmpeg 9.1 原生库做音频解复用、解码与重采样，覆盖 Android、JVM、Linux x86_64、Windows x86_64 与 OpenHarmony arm64；Wasm 目标保留同一套 API 契约并明确报告后端缺失。

## 特性

- **只做音频的裁剪构建**：原生后端固定为 FFmpeg 9.1（`FFmpeg.CORE_VERSION`），构建时只启用本地音频解复用、解码与重采样；GPL 组件、nonfree 组件、网络、外部编解码库、编码器与滤波器全部关闭。
- **两种输入**：`FFmpeg.openInput(path)` 从文件读取，`FFmpeg.openInput(bytes)` 直接把内存字节交给原生层，打开后修改原数组不影响已打开的上下文。
- **容器与流信息**：`AVFormatContext` 提供 `formatName`、`durationUs`、`bitRate`、`metadata`、`streamCount`、`streams`、`bestAudioStream` 与 `stream(index)`。
- **逐流编解码参数**：`AVStream` 给出 `AVCodecParameters`（流类型、编解码器名、采样率、声道数、位深、码率）、流时长、该流的 metadata，以及内嵌图片 `AVAttachedPicture`（原始字节与 MIME）。
- **浮点 PCM 解码**：`openAudioDecoder` 返回交织的 `FloatArray` 输出，`read` 返回本次解出的帧数，输入结束时返回 0。
- **可选重采样**：`openAudioDecoder` 的 `sampleRate` 与 `channels` 传 0 时沿用输入流的值，传其它值时由 FFmpeg 侧重采样到目标参数。
- **可回退的定位**：`AudioDecoder.seek(positionUs)` 向后定位到最近的解复用器定位点，位置相对输入起点。
- **明确的失败语义**：原生错误统一包装为携带 FFmpeg 错误码的 `FFmpegException`；空字节、含 NUL 的路径直接抛 `IllegalArgumentException`；关闭后的上下文与解码器再使用会抛 `IllegalStateException`，重复 `close()` 是幂等的。
- **随制品分发的原生库**：JVM 侧把 Linux 与 Windows 的 JNI 库作为 `natives/` 资源打进 jar，加载时复制到临时目录再 `System.load`；Android 侧由 `ffmpeg-jni-android` 的 AAR 提供四个 ABI 的 `.so`。

## 支持的平台

| 目标 | Gradle 目标 | 原生后端 | 说明 |
| --- | --- | --- | --- |
| Android | `android`（`com.android.kotlin.multiplatform.library`） | JNI，`ffmpeg-jni-android` 的 AAR 内含 `armeabi-v7a`、`arm64-v8a`、`x86`、`x86_64` | `namespace` 为 `com.zxhhyj.ffmpeg`，`minSdk` 为 29，JVM target 为 17 |
| JVM | `jvm()` | JNI，jar 内打包 `natives/linux-x86_64/libffmpeg_bridge_jni.so` 与 `natives/windows-x86_64/ffmpeg_bridge_jni.dll` | JVM target 为 17，仅支持 Linux 与 Windows 的 x86_64 主机 |
| Linux x86_64 | `linuxX64()` | Cinterop 静态库 `libffmpeg_bridge_core.a`、`libavformat.a`、`libavcodec.a`、`libswresample.a`、`libavutil.a` | 静态链接 |
| Windows x86_64 | `mingwX64()` | 同上的 MinGW 静态库 | 在非 Windows 主机上只能链接，不能运行测试 |
| WebAssembly | `wasmJs { browser() }` | 无 | 保留 API 契约，`available` 为 `false` 并明确失败 |
| OpenHarmony arm64 | `ohosArm64()`，由 `ohos/` 子构建提供 | Cinterop 静态库 | 需要 OpenHarmony 的 `Kotlin/Native` 发行版 |

Android 目标默认启用，可用 `-PffmpegAndroid=false` 关闭，以便在缺少 Android SDK 的主机上做纯 JVM 验证。

## 依赖坐标

- group：`com.zxhhyj`
- 版本：`1.0.0-alpha01`，构建时可用 `-PffmpegVersion=<version>` 覆盖
- 仓库：`https://maven.cnb.cool/zxhhyj.com/maven/-/packages/`

| artifact | 内容 |
| --- | --- |
| `com.zxhhyj:ffmpeg` | 根 KMP 模块，其余变体由下列 artifact 提供 |
| `com.zxhhyj:ffmpeg-jvm` | JVM 变体，含 Linux 与 Windows 的 JNI 库资源 |
| `com.zxhhyj:ffmpeg-android` | Android 变体 |
| `com.zxhhyj:ffmpeg-jni-android` | Android JNI 绑定的 AAR，被 `ffmpeg-android` 传递依赖 |
| `com.zxhhyj:ffmpeg-linuxx64` | Linux x86_64 变体 |
| `com.zxhhyj:ffmpeg-mingwx64` | Windows x86_64 变体 |
| `com.zxhhyj:ffmpeg-wasm-js` | Wasm 变体 |
| `com.zxhhyj:ffmpeg-ohos` | OpenHarmony 根 KMP 模块 |
| `com.zxhhyj:ffmpeg-ohos-ohosarm64` | OpenHarmony arm64 变体 |

Kotlin Multiplatform 项目通常只需要声明根坐标：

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

Android 端同样只需要这一个坐标，`ffmpeg-jni-android` 会随 `ffmpeg-android` 自动带入。

## 快速开始

公开 API 都在 `com.zxhhyj.ffmpeg` 包下。`AVFormatContext` 与 `AudioDecoder` 都实现了 `AutoCloseable`，建议用 `use` 管理生命周期；同一实例在同一时刻只能由一个调用方使用，与 FFmpeg 自身的格式上下文和编解码上下文一致。

### 读取容器与流信息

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

从文件读取时把路径交给 `openInput`：

```kotlin
val format = FFmpeg.openInput("/music/song.flac")
```

### 解码成浮点 PCM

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

需要固定采样率或声道数时显式传入目标值，由 FFmpeg 侧完成重采样：

```kotlin
format.openAudioDecoder(sampleRate = 44_100, channels = 2).use { decoder ->
    println("${decoder.sampleRate} Hz, ${decoder.channels} ch")
}
```

`AudioDecoder.seek(positionUs)` 把读取位置回退到最近的解复用器定位点，位置相对输入起点。

## 构建与验证

需要 JDK 17 或更高版本、Gradle 9.7.1（仓库自带 wrapper）；构建 Android 目标还需要 Android SDK、NDK 与 CMake，构建原生目标需要 C 工具链。

常用任务：

| 任务 | 作用 |
| --- | --- |
| `:jvmTest` | 运行 JVM 测试，共 10 条 |
| `:compileKotlinWasmJs` | 编译 Wasm 目标，验证 API 契约保持可用 |
| `:linuxX64Test` | 生成 cinterop 绑定、链接并运行 Linux 原生测试 |
| `:linkDebugTestMingwX64` | 在 Linux 上链接 Windows 测试程序，只链接不运行 |
| `:assembleAndroidMain` | 打包 KMP 的 Android 产物 `build/outputs/aar/ffmpeg.aar` |
| `:jni-android:assembleRelease` | 打包 Android JNI 的 AAR `jni-android/build/outputs/aar/jni-android-release.aar` |
| `:jni-android:verifyNativeLibraries` | 校验四个 ABI 的 JNI 库都已生成 |
| `:verifyJvmNativeResources` | 校验 JVM 资源内两个平台的 JNI 库都已就位 |
| `:publishAllPublicationsToStagingRepository` | 把全部发布变体发布到本地暂存仓库 |

`:linuxX64Test` 与 `:linkDebugTestMingwX64` 依赖 `build/native/<target>/lib` 下的静态库，需要先用 CMake 构建 FFmpeg 与 bridge；`scripts/ci/ffmpeg-native.sh linuxX64` 负责这一步，`scripts/ci/build.sh linuxX64` 会连带运行。

构建开关：

| 属性 | 默认值 | 作用 |
| --- | --- | --- |
| `-PffmpegVersion=` | `1.0.0-alpha01` | 覆盖发布版本 |
| `-PffmpegAndroid=` | `true` | 是否启用 Android 目标 |
| `-PffmpegNative=` | `true` | 是否启用 `linuxX64` 与 `mingwX64` |
| `-PffmpegNativeTarget=` | `all` | 只构建单个原生目标，取值为 `all`、`linuxX64`、`mingwX64` |
| `-PffmpegNativeDir=` | 未设置 | 测试时改用外部目录的 JNI 库，而不是 jar 内资源 |
| `-PstagingRepoUrl=` | `build/maven-staging` | 覆盖暂存仓库地址 |
| `-PpublishRepoUrl=` | `https://maven.cnb.cool/zxhhyj.com/maven/-/packages/` | 覆盖发布仓库地址 |

CI 脚本把上述流程按目标封装：

```bash
bash scripts/ci/build.sh jvm        # :jvmTest 与 :compileKotlinWasmJs
bash scripts/ci/build.sh linuxX64   # 构建 FFmpeg 静态库、C bridge 测试，再运行 :linuxX64Test
bash scripts/ci/build.sh android    # 构建四个 ABI 的 JNI 库，再运行 :assembleAndroidMain 与 AAR 校验
bash scripts/ci/windows.sh          # 链接 Windows JNI 与原生测试程序
bash scripts/ci/ohos.sh             # 构建 OpenHarmony 原生库并链接测试
bash scripts/ci/release.sh stage 1.0.0-alpha01   # 暂存到本地 Maven 仓库
```

`tests/native/ffmpeg_bridge_test.c` 是 C 层的 bridge 测试，由 `scripts/ci/build.sh linuxX64` 编译并运行，用来在 Kotlin 之外单独验证 bridge 的 C 接口。

### `verification/` 的用途

`verification/` 下是三个独立的消费方构建，用来验证已发布的 Maven 制品本身（而不是源码树）可以正常使用。它们通过 `-PverificationRepo=<仓库地址>` 与 `-PffmpegVersion=<版本>` 指向待验证的仓库。

- `verification/consumer`：Kotlin Multiplatform 消费方，覆盖 JVM、Linux x86_64、Windows x86_64 与 Wasm，任务为 `:jvmTest`、`:linuxX64Test`、`:linkDebugTestMingwX64`、`:compileKotlinWasmJs`，并断言 JVM 侧在没有额外 `ffmpegNativeDir` 的前提下就能加载随 jar 分发的原生库。
- `verification/android`：Android 应用消费方，`verifyNativePackaging` 任务检查依赖图只包含 `ffmpeg`、`ffmpeg-android`、`ffmpeg-jni-android`，APK 内只有四个 ABI 的 `libffmpeg_bridge_jni.so`，并确认经 R8 混淆后 JNI 绑定类名仍然保留。
- `verification/ohos`：OpenHarmony 消费方，用 `:linkDebugTestOhosArm64` 确认 `ffmpeg-ohos` 变体可以链接。

## 第三方组件与许可证

**封装库自身以 MIT 许可证发布**，完整文本见 [LICENSE](LICENSE)。但随制品分发的原生产物包含第三方组件，它们各自保留原有许可证；这一区分对合规判断是必要的，整个制品不能简单当成纯 MIT。

第三方许可证文本随制品分发，位于 `META-INF/licenses/`；源码树中对应 `src/commonMain/resources/META-INF/licenses/` 与 `src/jvmMain/resources/META-INF/licenses/`：

| 组件 | 许可证 | 许可证文件 |
| --- | --- | --- |
| FFmpeg 9.1 | LGPL-2.1-or-later | `licenses/ffmpeg/COPYING.LGPLv2.1`、`licenses/ffmpeg/UPSTREAM-LICENSE`、`licenses/ffmpeg/NOTICE` |
| GCC runtime library | GPLv3 与 GCC Runtime Library Exception | `licenses/gcc-runtime/COPYING3`、`licenses/gcc-runtime/COPYING.RUNTIME` |

`licenses/ffmpeg/NOTICE` 记录了随制品分发的 FFmpeg 版本与构建裁剪范围：上游为 `https://github.com/FFmpeg/FFmpeg` 的 `n9.1` 标签、提交 `74e4393595cf2b5857f0da925c4e0dd74ea306e5`，只启用本地音频解复用、解码与重采样，GPL、nonfree、网络、外部编解码库、编码器与滤波器均被关闭。

使用时的实际约束：

- JVM 与 Android 通过 JNI 动态加载 FFmpeg，`.so` 与 `.dll` 随制品分发，可以整体替换为重新编译的版本。
- `linuxX64` 与 `mingwX64` 把 FFmpeg 静态链接进产物，使用方需要保留按 LGPL 替换与重新链接 FFmpeg 的能力，并按需提供相应源码；`NOTICE` 给出了用修改后的 FFmpeg 重建 JNI 与静态库的步骤。

## 许可证

封装库代码与构建脚本采用 MIT 许可证，完整文本见 [LICENSE](LICENSE)。

第三方组件不受 MIT 覆盖，各自的许可证与合规说明见上一节。
