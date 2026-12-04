#include <jni.h>
#include <errno.h>
#include <limits.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#include "ffmpeg_bridge.h"

static ffmpeg_context *context(jlong handle) {
    return (ffmpeg_context *)(intptr_t)handle;
}

static jbyteArray byte_array(JNIEnv *env, const void *data, size_t length) {
    if (!data || length > INT_MAX) {
        return NULL;
    }
    jbyteArray result = (*env)->NewByteArray(env, (jsize)length);
    if (result && length > 0) {
        (*env)->SetByteArrayRegion(env, result, 0, (jsize)length, data);
    }
    return result;
}

static jbyteArray utf8(JNIEnv *env, const char *value) {
    return value ? byte_array(env, value, strlen(value)) : NULL;
}

static int prepare_open(JNIEnv *env, jlongArray out) {
    if (!out || (*env)->GetArrayLength(env, out) < 1) {
        return -EINVAL;
    }
    jlong empty = 0;
    (*env)->SetLongArrayRegion(env, out, 0, 1, &empty);
    return (*env)->ExceptionCheck(env) ? -ENOMEM : 0;
}

static jint finish_open(JNIEnv *env, jlongArray out, ffmpeg_context *ctx, int status) {
    if (status < 0) {
        return status;
    }
    jlong handle = (jlong)(intptr_t)ctx;
    (*env)->SetLongArrayRegion(env, out, 0, 1, &handle);
    if ((*env)->ExceptionCheck(env)) {
        ffmpeg_close(ctx);
        return -ENOMEM;
    }
    return status;
}

JNIEXPORT jbyteArray JNICALL Java_com_zxhhyj_ffmpeg_NativeFfmpegBindings_versionNative(
        JNIEnv *env, jclass type) {
    (void)type;
    return utf8(env, ffmpeg_version());
}

JNIEXPORT jint JNICALL Java_com_zxhhyj_ffmpeg_NativeFfmpegBindings_openPathNative(
        JNIEnv *env, jclass type, jbyteArray bytes, jlongArray out) {
    (void)type;
    int status = prepare_open(env, out);
    if (status < 0) {
        return status;
    }
    if (!bytes) {
        return -EINVAL;
    }
    jsize length = (*env)->GetArrayLength(env, bytes);
    char *path = malloc((size_t)length + 1);
    if (!path) {
        return -ENOMEM;
    }
    (*env)->GetByteArrayRegion(env, bytes, 0, length, (jbyte *)path);
    if ((*env)->ExceptionCheck(env)) {
        free(path);
        return -ENOMEM;
    }
    if (memchr(path, 0, (size_t)length)) {
        free(path);
        return -EINVAL;
    }
    path[length] = '\0';
    ffmpeg_context *ctx = NULL;
    status = ffmpeg_open_path(path, &ctx);
    free(path);
    return finish_open(env, out, ctx, status);
}

JNIEXPORT jint JNICALL Java_com_zxhhyj_ffmpeg_NativeFfmpegBindings_openMemoryNative(
        JNIEnv *env, jclass type, jbyteArray bytes, jlongArray out) {
    (void)type;
    int status = prepare_open(env, out);
    if (status < 0) {
        return status;
    }
    if (!bytes) {
        return -EINVAL;
    }
    jsize length = (*env)->GetArrayLength(env, bytes);
    if (length == 0) {
        return -EINVAL;
    }
    jbyte *data = (*env)->GetByteArrayElements(env, bytes, NULL);
    if (!data) {
        return -ENOMEM;
    }
    ffmpeg_context *ctx = NULL;
    status = ffmpeg_open_memory((const uint8_t *)data, length, &ctx);
    (*env)->ReleaseByteArrayElements(env, bytes, data, JNI_ABORT);
    return finish_open(env, out, ctx, status);
}

JNIEXPORT void JNICALL Java_com_zxhhyj_ffmpeg_NativeFfmpegBindings_closeNative(
        JNIEnv *env, jclass type, jlong handle) {
    (void)env;
    (void)type;
    ffmpeg_close(context(handle));
}

JNIEXPORT jbyteArray JNICALL Java_com_zxhhyj_ffmpeg_NativeFfmpegBindings_formatNameNative(
        JNIEnv *env, jclass type, jlong handle) {
    (void)type;
    return utf8(env, ffmpeg_format_name(context(handle)));
}

JNIEXPORT jint JNICALL Java_com_zxhhyj_ffmpeg_NativeFfmpegBindings_streamCountNative(
        JNIEnv *env, jclass type, jlong handle) {
    (void)env;
    (void)type;
    return ffmpeg_stream_count(context(handle));
}

JNIEXPORT jint JNICALL Java_com_zxhhyj_ffmpeg_NativeFfmpegBindings_bestAudioStreamNative(
        JNIEnv *env, jclass type, jlong handle) {
    (void)env;
    (void)type;
    return ffmpeg_find_best_audio_stream(context(handle));
}

JNIEXPORT jlong JNICALL Java_com_zxhhyj_ffmpeg_NativeFfmpegBindings_durationUsNative(
        JNIEnv *env, jclass type, jlong handle, jint stream) {
    (void)env;
    (void)type;
    return ffmpeg_duration_us(context(handle), stream);
}

JNIEXPORT jlong JNICALL Java_com_zxhhyj_ffmpeg_NativeFfmpegBindings_bitRateNative(
        JNIEnv *env, jclass type, jlong handle, jint stream) {
    (void)env;
    (void)type;
    return ffmpeg_bit_rate(context(handle), stream);
}

JNIEXPORT jint JNICALL Java_com_zxhhyj_ffmpeg_NativeFfmpegBindings_streamTypeNative(
        JNIEnv *env, jclass type, jlong handle, jint stream) {
    (void)env;
    (void)type;
    return ffmpeg_stream_type(context(handle), stream);
}

JNIEXPORT jbyteArray JNICALL Java_com_zxhhyj_ffmpeg_NativeFfmpegBindings_codecNameNative(
        JNIEnv *env, jclass type, jlong handle, jint stream) {
    (void)type;
    return utf8(env, ffmpeg_stream_codec_name(context(handle), stream));
}

JNIEXPORT jint JNICALL Java_com_zxhhyj_ffmpeg_NativeFfmpegBindings_sampleRateNative(
        JNIEnv *env, jclass type, jlong handle, jint stream) {
    (void)env;
    (void)type;
    return ffmpeg_stream_sample_rate(context(handle), stream);
}

JNIEXPORT jint JNICALL Java_com_zxhhyj_ffmpeg_NativeFfmpegBindings_channelsNative(
        JNIEnv *env, jclass type, jlong handle, jint stream) {
    (void)env;
    (void)type;
    return ffmpeg_stream_channels(context(handle), stream);
}

JNIEXPORT jint JNICALL Java_com_zxhhyj_ffmpeg_NativeFfmpegBindings_bitsPerSampleNative(
        JNIEnv *env, jclass type, jlong handle, jint stream) {
    (void)env;
    (void)type;
    return ffmpeg_stream_bits_per_sample(context(handle), stream);
}

JNIEXPORT jint JNICALL Java_com_zxhhyj_ffmpeg_NativeFfmpegBindings_metadataCountNative(
        JNIEnv *env, jclass type, jlong handle, jint stream) {
    (void)env;
    (void)type;
    return ffmpeg_metadata_count(context(handle), stream);
}

JNIEXPORT jbyteArray JNICALL Java_com_zxhhyj_ffmpeg_NativeFfmpegBindings_metadataKeyNative(
        JNIEnv *env, jclass type, jlong handle, jint stream, jint index) {
    (void)type;
    return utf8(env, ffmpeg_metadata_key(context(handle), stream, index));
}

JNIEXPORT jbyteArray JNICALL Java_com_zxhhyj_ffmpeg_NativeFfmpegBindings_metadataValueNative(
        JNIEnv *env, jclass type, jlong handle, jint stream, jint index) {
    (void)type;
    return utf8(env, ffmpeg_metadata_value(context(handle), stream, index));
}

JNIEXPORT jbyteArray JNICALL Java_com_zxhhyj_ffmpeg_NativeFfmpegBindings_attachedPictureNative(
        JNIEnv *env, jclass type, jlong handle, jint stream) {
    (void)type;
    ffmpeg_context *ctx = context(handle);
    int length = ffmpeg_attached_picture_size(ctx, stream);
    if (length <= 0) {
        return NULL;
    }
    return byte_array(env, ffmpeg_attached_picture_data(ctx, stream), (size_t)length);
}

JNIEXPORT jbyteArray JNICALL Java_com_zxhhyj_ffmpeg_NativeFfmpegBindings_attachedPictureMimeNative(
        JNIEnv *env, jclass type, jlong handle, jint stream) {
    (void)type;
    return utf8(env, ffmpeg_attached_picture_mime(context(handle), stream));
}

JNIEXPORT jint JNICALL Java_com_zxhhyj_ffmpeg_NativeFfmpegBindings_decoderOpenNative(
        JNIEnv *env, jclass type, jlong handle, jint stream, jint sample_rate, jint channels) {
    (void)env;
    (void)type;
    return ffmpeg_decoder_open(context(handle), stream, sample_rate, channels);
}

JNIEXPORT jint JNICALL Java_com_zxhhyj_ffmpeg_NativeFfmpegBindings_decoderSampleRateNative(
        JNIEnv *env, jclass type, jlong handle) {
    (void)env;
    (void)type;
    return ffmpeg_decoder_output_sample_rate(context(handle));
}

JNIEXPORT jint JNICALL Java_com_zxhhyj_ffmpeg_NativeFfmpegBindings_decoderChannelsNative(
        JNIEnv *env, jclass type, jlong handle) {
    (void)env;
    (void)type;
    return ffmpeg_decoder_output_channels(context(handle));
}

JNIEXPORT jint JNICALL Java_com_zxhhyj_ffmpeg_NativeFfmpegBindings_decoderReadNative(
        JNIEnv *env, jclass type, jlong handle, jfloatArray output, jint max_frames) {
    (void)type;
    ffmpeg_context *ctx = context(handle);
    int channels = ffmpeg_decoder_output_channels(ctx);
    if (!output || channels <= 0 || max_frames < 0 || max_frames > (*env)->GetArrayLength(env, output) / channels) {
        return -EINVAL;
    }
    if (max_frames == 0) {
        return ffmpeg_decoder_read(ctx, NULL, 0);
    }
    jfloat *data = (*env)->GetFloatArrayElements(env, output, NULL);
    if (!data) {
        return -ENOMEM;
    }
    int result = ffmpeg_decoder_read(ctx, data, max_frames);
    (*env)->ReleaseFloatArrayElements(env, output, data, result > 0 ? 0 : JNI_ABORT);
    return result;
}

JNIEXPORT jint JNICALL Java_com_zxhhyj_ffmpeg_NativeFfmpegBindings_decoderSeekNative(
        JNIEnv *env, jclass type, jlong handle, jlong position_us) {
    (void)env;
    (void)type;
    return ffmpeg_decoder_seek(context(handle), position_us);
}

JNIEXPORT void JNICALL Java_com_zxhhyj_ffmpeg_NativeFfmpegBindings_decoderCloseNative(
        JNIEnv *env, jclass type, jlong handle) {
    (void)env;
    (void)type;
    ffmpeg_decoder_close(context(handle));
}

JNIEXPORT jbyteArray JNICALL Java_com_zxhhyj_ffmpeg_NativeFfmpegBindings_errorMessageNative(
        JNIEnv *env, jclass type, jint error) {
    (void)type;
    char message[256] = {0};
    ffmpeg_error_message(error, message, sizeof(message));
    return message[0] ? utf8(env, message) : NULL;
}
