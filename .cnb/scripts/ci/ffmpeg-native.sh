#!/usr/bin/env bash
set -euo pipefail
export LC_ALL=C TMPDIR=/tmp

source "$(dirname -- "${BASH_SOURCE[0]}")/common.sh"
target=${1:-}
case "$target" in
    linuxX64|mingwX64|android|ohosArm64) ;;
    *) printf 'Usage: %s linuxX64|mingwX64|android|ohosArm64\n' "$0" >&2; exit 2 ;;
esac
jobs=${FFMPEG_BUILD_JOBS:-4}
[[ "$jobs" =~ ^[1-9][0-9]*$ ]] || { printf 'Invalid FFMPEG_BUILD_JOBS\n' >&2; exit 2; }
upstream="$root/upstream/ffmpeg"
test -x "$upstream/configure" || { printf 'Initialize the upstream/ffmpeg submodule first\n' >&2; exit 1; }
[[ $(git -C "$upstream" rev-parse HEAD) == 74e4393595cf2b5857f0da925c4e0dd74ea306e5 ]] || {
    printf 'Unexpected upstream FFmpeg revision\n' >&2; exit 1;
}
# Upstream version.sh accepts revision; shallow submodule clones may not fetch the release tag.
export revision=n9.1

scratch=$(mktemp -d /tmp/ffmpeg-native.XXXXXXXX)
trap 'status=$?; if (( status == 0 )); then rm -rf -- "${scratch:?}"; else printf "Build failed; scratch kept at %s\n" "$scratch" >&2; fi' EXIT
printf 'FFmpeg %s scratch: %s\n' "$target" "$scratch"
logs="$root/build/native/logs/$target"
mkdir -p "$logs"
bridge="$root/src/nativeInterop/c/ffmpeg_bridge.c"
jni="$root/src/androidMain/jni/jni.c"
archives=(libffmpeg_bridge_core.a libavformat.a libavcodec.a libswresample.a libavutil.a)

run_logged() {
    local log=$1; shift
    if ! "$@" >"$log" 2>&1; then
        tail -n 80 "$log" >&2
        return 1
    fi
}

konan_property() {
    awk -F '=' -v key="$1" '{gsub(/[[:space:]]/, "", $1); if ($1 == key) {gsub(/[[:space:]]/, "", $2); print $2}}' \
        "$compiler_home/konan/konan.properties"
}

if [[ "$target" == linuxX64 || "$target" == mingwX64 ]]; then
    if [[ -n "${KOTLIN_NATIVE_HOME:-}" && -n "${KONAN_DATA_DIR:-}" ]]; then
        compiler_home=$(realpath -- "$KOTLIN_NATIVE_HOME")
    else
        provision_native_toolchain "$target"
    fi
    test -x "$compiler_home/bin/cinterop"
    konan_deps="$(realpath -- "$KONAN_DATA_DIR")/dependencies"
    JAVA_HOME=${JAVA_HOME:-$(dirname -- "$(dirname -- "$(readlink -f "$(command -v javac)")")")}
    test -s "$JAVA_HOME/include/jni.h"
fi

# Hidden FFmpeg symbols also allow AArch64 assembly to link into downstream shared libraries.
configure_args=(
    --enable-cross-compile --disable-autodetect --disable-everything
    --disable-programs --disable-doc --disable-network --disable-avdevice
    --disable-avfilter --disable-swscale --disable-encoders --disable-muxers
    --disable-hwaccels --disable-iconv --disable-gpl --disable-nonfree
    --enable-avcodec --enable-avformat --enable-avutil --enable-swresample
    --enable-static --disable-shared --enable-pic --disable-debug --disable-symver
    --disable-x86asm --extra-cflags=-fvisibility=hidden
    --enable-decoder=flac,mp3,mp3float,aac,alac,vorbis,opus
    --enable-decoder=pcm_alaw,pcm_mulaw,pcm_bluray,pcm_dvd,pcm_dvda,pcm_f16le,pcm_f24le,pcm_f32be,pcm_f32le,pcm_f64be,pcm_f64le,pcm_lxf
    --enable-decoder=pcm_s8,pcm_s8_planar,pcm_s16be,pcm_s16be_planar,pcm_s16le,pcm_s16le_planar,pcm_s24be,pcm_s24daud,pcm_s24le,pcm_s24le_planar
    --enable-decoder=pcm_s32be,pcm_s32le,pcm_s32le_planar,pcm_s64be,pcm_s64le,pcm_u8,pcm_u16be,pcm_u16le,pcm_u24be,pcm_u24le,pcm_u32be,pcm_u32le,pcm_sga,pcm_vidc
    --enable-demuxer=flac,mp3,aac,mov,ogg,wav,matroska,aiff,au
    --enable-parser=flac,mpegaudio,aac,vorbis,opus
    --enable-protocol=file
)

build_archives() {
    local name=$1 arch=$2 os=$3
    local build_dir="$scratch/$name" library
    mkdir -p "$build_dir"
    printf '\n==> Configure %s (%s/%s)\n' "$name" "$arch" "$os"
    (
        cd -- "$build_dir"
        if ! run_logged "$logs/$name-configure.log" "$upstream/configure" \
                "${configure_args[@]}" "--arch=$arch" "--target-os=$os" \
                "--cc=${cc[*]}" "--ld=${cc[*]}" "--ar=$ar" "--ranlib=$ranlib" \
                "--nm=$nm" "--strip=$strip" "${target_configure_args[@]}"; then
            if [[ -f ffbuild/config.log ]]; then cp -- ffbuild/config.log "$logs/$name-config.log"; fi
            exit 1
        fi
        cp -- ffbuild/config.log "$logs/$name-config.log"
        cp -- ffbuild/config.mak "$logs/$name-config.mak"
        cat "$logs/$name-configure.log"
        grep -Fxq 'License: LGPL version 2.1 or later' "$logs/$name-configure.log"
        printf '\n==> Compile FFmpeg static libraries (%s jobs)\n' "$jobs"
        run_logged "$logs/$name-make.log" make "REVISION=$revision" -j"$jobs" \
            libavformat/libavformat.a libavcodec/libavcodec.a \
            libswresample/libswresample.a libavutil/libavutil.a
        printf '\n==> Compile C bridge\n'
        "${cc[@]}" -std=c11 -O2 -fPIC -fvisibility=hidden \
            -I"$build_dir" -I"$upstream" -c "$bridge" -o ffmpeg_bridge.o
        "$ar" rcs libffmpeg_bridge_core.a ffmpeg_bridge.o
    )
    local library_dir="$build_dir/lib"
    mkdir -p "$library_dir"
    cp -- "$build_dir/libffmpeg_bridge_core.a" "$library_dir/"
    for library in "${archives[@]:1}"; do
        cp -- "$build_dir/${library%.a}/$library" "$library_dir/"
    done
    built_archives=()
    for library in "${archives[@]}"; do
        built_archives+=("$library_dir/$library")
        test -s "$library_dir/$library"
    done
}

verify_exports() {
    local exports=$1 symbols symbol
    symbols=$(grep -oE 'Java_[[:alnum:]_]+' "$jni" | sort -u)
    while IFS= read -r symbol; do
        grep -E "[[:space:]]${symbol}$" <<< "$exports"
    done <<< "$symbols"
}

verify_elf() {
    local lib=$1 class=$2 machine=$3 header dynamic
    header=$("$readelf" -hW "$lib")
    grep -E "Class:[[:space:]]+$class" <<< "$header"
    grep -E 'Type:[[:space:]]+DYN' <<< "$header"
    grep -E "Machine:[[:space:]]+$machine" <<< "$header"
    verify_exports "$("$readelf" --dyn-syms -W "$lib" | awk '$4 == "FUNC" && $5 == "GLOBAL" && $6 == "DEFAULT" && $7 ~ /^[0-9]+$/')"
    dynamic=$("$readelf" -dW "$lib")
    if grep -Eq '\((RPATH|RUNPATH|TEXTREL)\)' <<< "$dynamic"; then
        printf 'JNI contains a runtime search path or text relocation\n' >&2; return 1
    fi
    printf '%s\n' "$dynamic"
}

publish_archives() {
    local dir=$1 machine=$2 library formats
    mkdir -p "$dir"
    for library in "${built_archives[@]}"; do
        if [[ "$target" == mingwX64 ]]; then
            formats=$("$objdump" -f "$library" | awk '/file format/ {print $NF}' | sort -u)
            [[ "$formats" == pe-x86-64 ]] || { printf 'Unexpected archive format: %s: %s\n' "$library" "$formats" >&2; return 1; }
        else
            formats=$("$readelf" -hW "$library" | awk -F ':' '/Machine:/ {sub(/^[[:space:]]+/, "", $2); print $2}' | sort -u)
            [[ "$formats" == "$machine" ]] || { printf 'Unexpected archive architecture: %s: %s\n' "$library" "$formats" >&2; return 1; }
        fi
    done
    cp -- "${built_archives[@]}" "$dir/"
}

build_jni() {
    local output=$1
    printf '\n==> Link %s\n' "$output"
    "${cc[@]}" -std=c11 -O2 -fPIC -fvisibility=hidden -shared \
        -I"$(dirname -- "$bridge")" "${jni_includes[@]}" \
        "$jni" "${built_archives[@]}" "${jni_link_args[@]}" -o "$output"
    test -s "$output"
}

case "$target" in
    linuxX64)
        toolchain=$(konan_property toolchainDependency.linux_x64)
        [[ "$toolchain" == x86_64-unknown-linux-gnu-gcc-8.3.0-glibc-2.19-kernel-4.9-2 ]] || {
            printf 'Unexpected portable Linux toolchain: %s\n' "$toolchain" >&2; exit 1;
        }
        gcc_home="$konan_deps/$toolchain"
        cross="$gcc_home/bin/x86_64-unknown-linux-gnu"
        cc=("$cross-gcc" "--sysroot=$gcc_home/x86_64-unknown-linux-gnu/sysroot")
        ar="$cross-ar"; ranlib="$cross-ranlib"; nm="$cross-nm"; strip="$cross-strip"
        readelf="$cross-readelf"
        target_configure_args=()
        build_archives linuxX64 x86_64 linux
        library="$scratch/libffmpeg_bridge_jni.so"
        jni_includes=(-I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux")
        jni_link_args=(-static-libgcc -Wl,--exclude-libs,ALL -Wl,--no-undefined -lm -lpthread -ldl)
        build_jni "$library"
        verify_elf "$library" ELF64 'Advanced Micro Devices X86-64'
        dynamic=$("$readelf" -dW "$library")
        needed=$(awk '$2 == "(NEEDED)" {gsub(/[\[\]]/, "", $NF); print $NF}' <<< "$dynamic")
        while IFS= read -r dependency; do
            case "$dependency" in
                libc.so.6|libm.so.6|libpthread.so.0|libdl.so.2|librt.so.1|ld-linux-x86-64.so.2) ;;
                *) printf 'Unexpected Linux JNI dependency: %s\n' "$dependency" >&2; exit 1 ;;
            esac
        done <<< "$needed"
        versions=$("$readelf" -VW "$library")
        while IFS= read -r required; do
            if [[ ! "$required" =~ ^GLIBC_[0-9]+\.[0-9]+(\.[0-9]+)?$ || $(printf '%s\n' "$required" GLIBC_2.19 | sort -V | tail -n 1) != GLIBC_2.19 ]]; then
                printf 'Linux JNI requires an unsupported glibc version: %s\n' "$required" >&2; exit 1
            fi
        done < <(grep -oE 'GLIBC_[[:alnum:]_.]+' <<< "$versions" | sort -Vu)
        publish_archives "$root/build/native/linuxX64/lib" 'Advanced Micro Devices X86-64'
        mkdir -p "$root/build/native/jvm/linuxX64"
        cp -- "$library" "$root/build/native/jvm/linuxX64/"
        ;;
    mingwX64)
        mingw=$(konan_property toolchainDependency.mingw_x64)
        llvm=$(konan_property llvm.linux_x64.user)
        [[ "$mingw" =~ ^msys2-mingw-w64-x86_64-[0-9]+$ && "$llvm" =~ ^llvm-[0-9]+-x86_64-linux-essentials-[0-9]+$ ]] || {
            printf 'Unexpected Kotlin/Native MinGW or LLVM toolchain: %s / %s\n' "$mingw" "$llvm" >&2; exit 1;
        }
        mingw_home="$konan_deps/$mingw"
        llvm_home="$konan_deps/$llvm"
        cc=("$llvm_home/bin/clang" --target=x86_64-w64-mingw32 "--sysroot=$mingw_home" -femulated-tls -fuse-ld=lld)
        ar="$llvm_home/bin/llvm-ar"; ranlib=ranlib; nm=nm; strip=strip; objdump=objdump
        target_configure_args=(--disable-pthreads --enable-w32threads)
        build_archives mingwX64 x86_64 mingw32
        printf '\n==> Prepare verified OpenJDK Windows JNI headers\n'
        win_jni="${CI_WINDOWS_JNI_DIR:-$scratch/jni/win32}"
        if [[ -z "${CI_WINDOWS_JNI_DIR:-}" ]]; then
            mkdir -p "$win_jni"
            download 'https://raw.githubusercontent.com/openjdk/jdk21u/jdk-21.0.1%2B12/src/java.base/windows/native/include/jni_md.h' "$win_jni/jni_md.h"
        fi
        printf '%s  %s\n' dbf96659c4c840b15ef40237db0c65657eca7a70904225fc984deb38999df515 "$win_jni/jni_md.h" | sha256sum --check --strict
        library="$scratch/ffmpeg_bridge_jni.dll"
        jni_includes=(-I"$win_jni" -I"$JAVA_HOME/include")
        jni_link_args=(-static -Wl,--no-undefined -lbcrypt -luser32)
        build_jni "$library"
        "$objdump" -f "$library" | grep -F 'file format pei-x86-64'
        pe=$("$objdump" -p "$library")
        verify_exports "$pe"
        imports=$(grep -F 'DLL Name:' <<< "$pe")
        printf '%s\n' "$imports"
        if grep -Eiq 'DLL Name: (lib[^[:space:]]+|zlib[^[:space:]]*)\.dll' <<< "$imports"; then
            printf 'Unexpected Windows JNI dynamic runtime dependency\n' >&2; exit 1
        fi
        publish_archives "$root/build/native/mingwX64/lib" ''
        mkdir -p "$root/build/native/jvm/mingwX64"
        cp -- "$library" "$root/build/native/jvm/mingwX64/"
        ;;
    android)
        ndk="$ANDROID_HOME/ndk/$(version android-ndk)"
        api=$(version android-min-sdk)
        bin="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
        ar="$bin/llvm-ar"; ranlib="$bin/llvm-ranlib"; nm="$bin/llvm-nm"; strip="$bin/llvm-strip"
        readelf="$bin/llvm-readelf"
        target_configure_args=()
        jni_includes=()
        jni_link_args=(-Wl,--exclude-libs,ALL -Wl,--no-undefined -Wl,-z,max-page-size=16384 -lm -ldl -llog)
        for abi in arm64-v8a armeabi-v7a x86_64 x86; do
            case "$abi" in
                arm64-v8a) triple=aarch64-linux-android; arch=aarch64; class=ELF64; machine=AArch64 ;;
                armeabi-v7a) triple=armv7a-linux-androideabi; arch=arm; class=ELF32; machine=ARM ;;
                x86_64) triple=x86_64-linux-android; arch=x86_64; class=ELF64; machine='Advanced Micro Devices X86-64' ;;
                x86) triple=i686-linux-android; arch=x86; class=ELF32; machine='Intel 80386' ;;
            esac
            cc=("$bin/${triple}${api}-clang")
            build_archives "$abi" "$arch" android
            library="$scratch/$abi/libffmpeg_bridge_jni.so"
            build_jni "$library"
            verify_elf "$library" "$class" "$machine"
            needed=$("$readelf" -dW "$library" | awk '$2 == "(NEEDED)" {gsub(/[\[\]]/, "", $NF); print $NF}')
            while IFS= read -r dependency; do
                case "$dependency" in
                    libc.so|libm.so|libdl.so|liblog.so) ;;
                    *) printf 'Unexpected Android JNI dependency: %s\n' "$dependency" >&2; exit 1 ;;
                esac
            done <<< "$needed"
            alignments=$("$readelf" -lW "$library" | awk '$1 == "LOAD" {print $NF}' | sort -u)
            [[ "$alignments" == 0x4000 ]] || { printf 'Expected 16 KiB load alignment, got %s\n' "$alignments" >&2; exit 1; }
            dir="$root/jni-android/build/generated/ffmpeg-jni/$abi"
            mkdir -p "$dir"
            cp -- "$library" "$dir/"
        done
        ;;
    ohosArm64)
        : "${OHOS_LLVM:?Set OHOS_LLVM to the Kotlin/Native OHOS LLVM dependency}"
        : "${OHOS_SYSROOT:?Set OHOS_SYSROOT to the Kotlin/Native OHOS sysroot dependency}"
        bin="$OHOS_LLVM/bin"
        cc=("$bin/clang" --target=aarch64-linux-ohos "--sysroot=$OHOS_SYSROOT" "-L$OHOS_LLVM/lib/aarch64-linux-ohos" -fuse-ld=lld)
        ar="$bin/llvm-ar"; ranlib="$bin/llvm-ranlib"; nm="$bin/llvm-nm"; strip="$bin/llvm-strip"
        readelf="$bin/llvm-readelf"
        target_configure_args=()
        build_archives ohosArm64 aarch64 linux
        publish_archives "$root/ohos/build/native/ohosArm64/lib" AArch64
        ;;
esac
printf '\nVerified FFmpeg 9.1 %s build\n' "$target"
