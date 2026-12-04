#!/usr/bin/env bash
source "$(dirname -- "${BASH_SOURCE[0]}")/common.sh"

prepare() {
    local -a packages=(ca-certificates git curl tar gzip make gcc libc6-dev perl binutils libstdc++6 zlib1g)
    case "${1:-}" in
        jvm|mingwX64) ;;
        linuxX64) packages+=(libcrypt1) ;;
        ohosArm64) packages+=(libatomic1) ;;
        android) packages+=(unzip) ;;
        release) packages+=(unzip libatomic1 libcrypt1) ;;
        *) printf 'Unknown build target: %s\n' "${1:-}" >&2; return 2 ;;
    esac
    apt-get update
    DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends "${packages[@]}"
    git --version
    java -version
    git submodule sync --recursive
    git submodule update --init --recursive --depth=1
    local status
    status=$(git submodule status --recursive)
    printf '%s\n' "$status"
    if grep -Eq '^[+U-]' <<< "$status"; then
        printf 'Submodule checkout does not match recorded commit\n' >&2
        return 1
    fi
}

verify_jvm() {
    bash scripts/ci/ffmpeg-native.sh linuxX64
    gradle -PffmpegAndroid=false -PffmpegNative=false :jvmTest
}

verify_linux() {
    provision_native_toolchain linuxX64
    KOTLIN_NATIVE_HOME="$compiler_home" bash scripts/ci/ffmpeg-native.sh linuxX64
    verify_c_bridge
    gradle "${native_args[@]}" :linuxX64Test
}

verify_c_bridge() {
    local library_dir="$root/build/native/linuxX64/lib"
    gcc -std=c11 -O2 -Wall -Wextra -Werror -I"$root/src/nativeInterop/c" \
        "$root/tests/native/ffmpeg_bridge_test.c" "$library_dir/libffmpeg_bridge_core.a" \
        "$library_dir/libavformat.a" "$library_dir/libavcodec.a" "$library_dir/libswresample.a" "$library_dir/libavutil.a" \
        -lm -lpthread -ldl -o "$scratch/ffmpeg_bridge_test"
    "$scratch/ffmpeg_bridge_test" "$scratch/fixture.wav"
}

verify_windows() {
    provision_native_toolchain mingwX64
    KOTLIN_NATIVE_HOME="$compiler_home" bash scripts/ci/ffmpeg-native.sh mingwX64
    gradle "${native_args[@]}" :linkDebugTestMingwX64
    objdump -f "$root/build/bin/mingwX64/debugTest/test.exe" | grep -F 'file format pei-x86-64'
    printf 'Linked Windows x64 Native test program (not run on Linux)\n'
}

install_android_sdk() {
    local sdkmanager archive
    export ANDROID_HOME="$scratch/android-sdk"
    export ANDROID_SDK_ROOT="$ANDROID_HOME"
    archive="$scratch/android-command-line-tools.zip"
    printf '\n==> Install Android SDK command-line tools\n'
    download 'https://dl.google.com/android/repository/commandlinetools-linux-17093898_latest.zip' "$archive"
    printf '%s  %s\n' 004febf4fc1c08a429c3a8bb9811ce5b48c69652 "$archive" | sha1sum --check --strict
    mkdir -p "$ANDROID_HOME/cmdline-tools"
    unzip -q "$archive" -d "$ANDROID_HOME/cmdline-tools"
    mv -- "$ANDROID_HOME/cmdline-tools/cmdline-tools" "$ANDROID_HOME/cmdline-tools/latest"
    sdkmanager="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"
    (set +o pipefail; yes | "$sdkmanager" --sdk_root="$ANDROID_HOME" --licenses)
    "$sdkmanager" --sdk_root="$ANDROID_HOME" --install \
        "platforms;android-$(version androidCompileSdk).0" \
        "build-tools;$(version androidBuildTools)" "ndk;$(version androidNdk)"
}

verify_android() {
    install_android_sdk
    bash scripts/ci/ffmpeg-native.sh android
    gradle -PffmpegAndroid=true -PffmpegNative=false :assembleAndroidMain :jni-android:assembleRelease
    local aar="$root/jni-android/build/outputs/aar/jni-android-release.aar" entries abi
    test -s "$root/build/outputs/aar/ffmpeg.aar"
    entries=$(unzip -Z1 "$aar")
    for abi in armeabi-v7a arm64-v8a x86 x86_64; do
        grep -Fxq "jni/$abi/libffmpeg_bridge_jni.so" <<< "$entries"
    done
    printf 'Verified Android AARs and all four JNI ABIs\n'
}

if [[ "${BASH_SOURCE[0]}" == "$0" ]]; then
    case "${1:-}" in
        prepare) prepare "${2:-}" ;;
        jvm) verify_jvm ;;
        linuxX64|mingwX64|android)
            scratch=$(mktemp -d /tmp/ffmpeg-ci.XXXXXXXX)
            trap 'rm -rf -- "${scratch:?}"' EXIT
            case "$1" in
                linuxX64) verify_linux ;;
                mingwX64) verify_windows ;;
                android) verify_android ;;
            esac
            ;;
        *) printf 'Usage: %s prepare {jvm|linuxX64|mingwX64|ohosArm64|android|release} | {jvm|linuxX64|mingwX64|android}\n' "$0" >&2; exit 2 ;;
    esac
fi
