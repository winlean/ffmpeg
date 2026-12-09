# ffmpeg

基于 Kotlin Multiplatform 的 FFmpeg 封装：通过官方 FFmpeg 9.1 原生库（`FFmpeg.CORE_VERSION`）做音频解复用、解码与重采样，覆盖 Android、JVM、Linux x86_64、Windows x86_64 与 OpenHarmony arm64；Wasm 目标保留同一套 API 契约并明确报告后端缺失。

原生后端是只做音频的裁剪构建：只启用本地音频解复用、解码与重采样，GPL 组件、nonfree 组件、网络、外部编解码库、编码器与滤波器全部关闭。

## 平台支持

| 平台 | 状态 | 说明 |
| --- | --- | --- |
| Android | 支持 | Gradle 目标 `android`（`com.android.kotlin.multiplatform.library`）；`minSdk` 为 29、JVM target 为 17、`namespace` 为 `com.zxhhyj.ffmpeg`；四个 ABI 的 `.so` 由 `ffmpeg-jni-android` 的 AAR 提供。见 `build.gradle.kts` 与 `jni-android/build.gradle.kts` |
| JVM | 支持 | Gradle 目标 `jvm()`；JVM target 为 17，jar 内打包 `natives/linux-x86_64/libffmpeg_bridge_jni.so` 与 `natives/windows-x86_64/ffmpeg_bridge_jni.dll`，只能运行在 Linux 或 Windows 的 x86_64 主机 |
| Linux x86_64 | 支持 | Gradle 目标 `linuxX64()`；Cinterop 静态链接 `libffmpeg_bridge_core.a`、`libavformat.a`、`libavcodec.a`、`libswresample.a`、`libavutil.a` |
| Windows x86_64 | 部分支持 | Gradle 目标 `mingwX64()`；MinGW 静态链接，在非 Windows 主机上只能链接，不能运行测试 |
| WebAssembly | 部分支持 | Gradle 目标 `wasmJs { browser() }`；API 契约保留，原生后端缺失，`FFmpeg.available` 为 `false` 并明确失败 |
| OpenHarmony arm64 | 支持 | `ohos/` 子构建的 `ohosArm64()`；Cinterop 静态链接，需要 OpenHarmony 的 Kotlin/Native 发行版，由 `scripts/ci/ohos.sh` 按校验和下载 |

Android 目标默认启用，可用 `-PffmpegAndroid=false` 关闭，以便在缺少 Android SDK 的主机上做纯 JVM 验证。

## 导入

先确定要用的模块，再声明仓库、依赖坐标与版本。

### 模块与坐标

| 模块 | artifactId | 用途 |
| --- | --- | --- |
| 根 KMP 模块 | `com.zxhhyj:ffmpeg` | 公共 API 与 `commonMain`，KMP 工程通常只声明这一个坐标 |
| JVM 变体 | `com.zxhhyj:ffmpeg-jvm` | JVM 目标，jar 内含 Linux 与 Windows 的 JNI 库资源 |
| Android 变体 | `com.zxhhyj:ffmpeg-android` | Android 目标 |
| Android JNI | `com.zxhhyj:ffmpeg-jni-android` | 含四个 ABI `.so` 的 AAR，被 `ffmpeg-android` 传递依赖 |
| Linux x86_64 变体 | `com.zxhhyj:ffmpeg-linuxx64` | `linuxX64` 目标，静态链接 |
| Windows x86_64 变体 | `com.zxhhyj:ffmpeg-mingwx64` | `mingwX64` 目标，MinGW 静态链接 |
| Wasm 变体 | `com.zxhhyj:ffmpeg-wasm-js` | `wasmJs` 目标，后端缺失 |
| OHOS 根模块 | `com.zxhhyj:ffmpeg-ohos` | `ohos/` 子构建（`rootProject.name` 为 `ffmpeg-ohos`） |
| OHOS arm64 变体 | `com.zxhhyj:ffmpeg-ohos-ohosarm64` | `ohosArm64` 目标 |

groupId 一律为 `com.zxhhyj`，版本由根工程的 `-PffmpegVersion` 决定。

### 1. 声明 CNB Maven 仓库

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        maven("https://maven.cnb.cool/zxhhyj.com/maven/-/packages/")
    }
}
```

### 2. 声明依赖坐标

```kotlin
// build.gradle.kts
kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation("com.zxhhyj:ffmpeg:<version>")
        }
    }
}
```

Android 端同样只声明这一个坐标，`ffmpeg-jni-android` 会随 `ffmpeg-android` 自动带入；OpenHarmony 消费方把坐标换成 `com.zxhhyj:ffmpeg-ohos:<version>`，它在 `ohos/` 子构建里发布。

### 3. 确认版本

`<version>` 由发布 tag `v<version>` 决定，本地构建可用 `-PffmpegVersion=<version>` 覆盖；已发布版本列在 [releases 页面](https://cnb.cool/zxhhyj.com/ffmpeg/-/releases)。

## 快速开始

公开 API 都在 `com.zxhhyj.ffmpeg` 包下。`AVFormatContext` 与 `AudioDecoder` 都实现了 `AutoCloseable`，建议用 `use` 管理生命周期；同一实例在同一时刻只能由一个调用方使用，与 FFmpeg 自身的格式上下文和编解码上下文一致。

### 读取容器与流信息

`FFmpeg.openInput(path)` 从文件读取，`FFmpeg.openInput(bytes)` 直接把内存字节交给原生层；打开后修改原数组不影响已打开的上下文。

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

`AVFormatContext` 提供 `formatName`、`durationUs`、`bitRate`、`metadata`、`streamCount`、`streams`、`bestAudioStream` 与 `stream(index)`；`AVStream` 给出 `AVCodecParameters`（流类型、编解码器名、采样率、声道数、位深、码率）、流时长、该流的 metadata，以及内嵌图片 `AVAttachedPicture`（原始字节与 MIME）。

从文件读取时把路径交给 `openInput`：

```kotlin
val format = FFmpeg.openInput("/music/song.flac")
```

### 解码成浮点 PCM

`openAudioDecoder` 返回交织的 `FloatArray` 输出，`read` 返回本次解出的帧数，输入结束时返回 0。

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

需要固定采样率或声道数时显式传入目标值，由 FFmpeg 侧完成重采样；两个参数传 0 时沿用输入流的值：

```kotlin
format.openAudioDecoder(sampleRate = 44_100, channels = 2).use { decoder ->
    println("${decoder.sampleRate} Hz, ${decoder.channels} ch")
}
```

`AudioDecoder.seek(positionUs)` 把读取位置回退到最近的解复用器定位点，位置相对输入起点。

### 失败语义

原生错误统一包装为携带 FFmpeg 错误码的 `FFmpegException`；空字节与含 NUL 的路径直接抛 `IllegalArgumentException`；关闭后的上下文与解码器再使用会抛 `IllegalStateException`，重复 `close()` 是幂等的。

## 构建与测试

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
| `-PffmpegVersion=` | 构建脚本内置版本 | 覆盖发布版本 |
| `-PffmpegAndroid=` | `true` | 是否启用 Android 目标 |
| `-PffmpegNative=` | `true` | 是否启用 `linuxX64` 与 `mingwX64` |
| `-PffmpegNativeTarget=` | `all` | 只构建单个原生目标，取值为 `all`、`linuxX64`、`mingwX64` |
| `-PffmpegNativeDir=` | 未设置 | 测试时改用外部目录的 JNI 库，而不是 jar 内资源 |
| `-PstagingRepoUrl=` | `build/maven-staging` | 覆盖暂存仓库地址 |
| `-PpublishRepoUrl=` | `https://maven.cnb.cool/zxhhyj.com/maven/-/packages/` | 覆盖发布仓库地址 |

CI 脚本把上述流程按目标封装，`scripts/ci/build.sh` 的可执行目标是 `jvm`、`linuxX64`、`mingwX64`、`android`，`prepare` 子命令接受 `jvm`、`linuxX64`、`mingwX64`、`ohosArm64`、`android`、`release` 用于安装系统依赖并同步 submodule：

```bash
bash scripts/ci/build.sh jvm        # :jvmTest 与 :compileKotlinWasmJs
bash scripts/ci/build.sh linuxX64   # 构建 FFmpeg 静态库、C bridge 测试，再运行 :linuxX64Test
bash scripts/ci/build.sh mingwX64   # 构建 Windows JNI 与静态库，再链接 :linkDebugTestMingwX64
bash scripts/ci/build.sh android    # 构建四个 ABI 的 JNI 库，再运行 :assembleAndroidMain 与 AAR 校验
bash scripts/ci/ohos.sh             # 构建 OpenHarmony 原生库并链接测试
bash scripts/ci/release.sh stage <version>   # 暂存到本地 Maven 仓库
bash scripts/ci/release.sh publish  # CI tag 推送时校验并发布到 CNB Maven
```

`tests/native/ffmpeg_bridge_test.c` 是 C 层的 bridge 测试，由 `scripts/ci/build.sh linuxX64` 编译并运行，用来在 Kotlin 之外单独验证 bridge 的 C 接口。

### verification 的用途

`verification/` 下是三个独立的消费方构建，用来验证已发布的 Maven 制品本身（而不是源码树）可以正常使用。它们通过 `-PverificationRepo=<仓库地址>` 与 `-PffmpegVersion=<版本>` 指向待验证的仓库。

- `verification/consumer`：Kotlin Multiplatform 消费方，覆盖 JVM、Linux x86_64、Windows x86_64 与 Wasm，任务为 `:jvmTest`、`:linuxX64Test`、`:linkDebugTestMingwX64`、`:compileKotlinWasmJs`，并断言 JVM 侧在没有额外 `ffmpegNativeDir` 的前提下就能加载随 jar 分发的原生库。
- `verification/android`：Android 应用消费方，`verifyNativePackaging` 任务检查依赖图只包含 `ffmpeg`、`ffmpeg-android`、`ffmpeg-jni-android`，APK 内只有四个 ABI 的 `libffmpeg_bridge_jni.so`，并确认经 R8 混淆后 JNI 绑定类名仍然保留。
- `verification/ohos`：OpenHarmony 消费方，用 `:linkDebugTestOhosArm64` 确认 `ffmpeg-ohos` 变体可以链接。

## 许可证

本项目基于 [MIT 许可证](LICENSE)。封装库代码与构建脚本适用 MIT；但随制品分发的原生产物包含第三方组件，它们各自保留原有许可证，这一区分对合规判断是必要的，整个制品不能简单当成纯 MIT。

第三方许可证文本随制品分发，位于 `META-INF/licenses/`；源码树中对应 `src/commonMain/resources/META-INF/licenses/` 与 `src/jvmMain/resources/META-INF/licenses/`：

| 组件 | 许可证 | 许可证文件 |
| --- | --- | --- |
| FFmpeg 9.1 | LGPL-2.1-or-later | `licenses/ffmpeg/COPYING.LGPLv2.1`、`licenses/ffmpeg/UPSTREAM-LICENSE`、`licenses/ffmpeg/NOTICE` |
| GCC runtime library | GPLv3 与 GCC Runtime Library Exception | `licenses/gcc-runtime/COPYING3`、`licenses/gcc-runtime/COPYING.RUNTIME` |

`licenses/ffmpeg/NOTICE` 记录了随制品分发的 FFmpeg 版本与构建裁剪范围：上游为 `https://github.com/FFmpeg/FFmpeg` 的 `n9.1` 标签、提交 `74e4393595cf2b5857f0da925c4e0dd74ea306e5`，只启用本地音频解复用、解码与重采样，GPL、nonfree、网络、外部编解码库、编码器与滤波器均被关闭。

使用时的实际约束：

- JVM 与 Android 通过 JNI 动态加载 FFmpeg，`.so` 与 `.dll` 随制品分发，可以整体替换为重新编译的版本。
- `linuxX64` 与 `mingwX64` 把 FFmpeg 静态链接进产物，使用方需要保留按 LGPL 替换与重新链接 FFmpeg 的能力，并按需提供相应源码；`NOTICE` 给出了用修改后的 FFmpeg 重建 JNI 与静态库的步骤。

## 仓库与发布

- 仓库：https://cnb.cool/zxhhyj.com/ffmpeg
- 制品：https://maven.cnb.cool/zxhhyj.com/maven/-/packages/
- 问题反馈：https://cnb.cool/zxhhyj.com/ffmpeg/-/issues
