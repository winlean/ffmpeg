#include "ffmpeg_bridge.h"

#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define SOURCE_RATE 48000
#define SOURCE_FRAMES 48000
#define SOURCE_CHANNELS 2
#define RESAMPLED_RATE 44100
#define RESAMPLED_FRAMES 44100
#define AUDIO_OFFSET 70
#define WAVE_SIZE (AUDIO_OFFSET + SOURCE_FRAMES * SOURCE_CHANNELS * 2)

#define CHECK(condition) do { \
    if (!(condition)) { \
        fprintf(stderr, "Check failed at line %d: %s\n", __LINE__, #condition); \
        exit(1); \
    } \
} while (0)

static void put16(uint8_t *p, uint16_t value) {
    p[0] = (uint8_t)value;
    p[1] = (uint8_t)(value >> 8);
}

static void put32(uint8_t *p, uint32_t value) {
    put16(p, (uint16_t)value);
    put16(p + 2, (uint16_t)(value >> 16));
}

static void make_wave(uint8_t *wave) {
    memcpy(wave, "RIFF", 4);
    put32(wave + 4, WAVE_SIZE - 8);
    memcpy(wave + 8, "WAVEfmt ", 8);
    put32(wave + 16, 16);
    put16(wave + 20, 1);
    put16(wave + 22, SOURCE_CHANNELS);
    put32(wave + 24, SOURCE_RATE);
    put32(wave + 28, SOURCE_RATE * SOURCE_CHANNELS * 2);
    put16(wave + 32, SOURCE_CHANNELS * 2);
    put16(wave + 34, 16);
    memcpy(wave + 36, "LIST", 4);
    put32(wave + 40, 18);
    memcpy(wave + 44, "INFOINAM", 8);
    put32(wave + 52, 6);
    memcpy(wave + 56, "Title", 6);
    memcpy(wave + 62, "data", 4);
    put32(wave + 66, WAVE_SIZE - AUDIO_OFFSET);
    for (int i = 0; i < SOURCE_FRAMES; ++i) {
        put16(wave + AUDIO_OFFSET + i * 4, 16384);
        put16(wave + AUDIO_OFFSET + i * 4 + 2, (uint16_t)-8192);
    }
}

static int check_metadata(ffmpeg_context *ctx) {
    CHECK(strcmp(ffmpeg_format_name(ctx), "wav") == 0);
    CHECK(ffmpeg_stream_count(ctx) == 1);
    int stream = ffmpeg_find_best_audio_stream(ctx);
    CHECK(stream == 0);
    CHECK(ffmpeg_stream_type(ctx, stream) == 1);
    CHECK(strcmp(ffmpeg_stream_codec_name(ctx, stream), "pcm_s16le") == 0);
    CHECK(ffmpeg_duration_us(ctx, -1) == 1000000);
    CHECK(ffmpeg_duration_us(ctx, stream) == 1000000);
    CHECK(ffmpeg_bit_rate(ctx, -1) > 0);
    CHECK(ffmpeg_bit_rate(ctx, stream) == SOURCE_RATE * SOURCE_CHANNELS * 16);
    CHECK(ffmpeg_stream_sample_rate(ctx, stream) == SOURCE_RATE);
    CHECK(ffmpeg_stream_channels(ctx, stream) == SOURCE_CHANNELS);
    CHECK(ffmpeg_stream_bits_per_sample(ctx, stream) == 16);

    int found_title = 0;
    for (int i = 0; i < ffmpeg_metadata_count(ctx, -1); ++i) {
        const char *key = ffmpeg_metadata_key(ctx, -1, i);
        const char *value = ffmpeg_metadata_value(ctx, -1, i);
        CHECK(key && value);
        if (strcmp(key, "title") == 0 && strcmp(value, "Title") == 0)
            found_title = 1;
    }
    CHECK(found_title);
    CHECK(ffmpeg_metadata_key(ctx, -1, -1) == NULL);
    CHECK(ffmpeg_metadata_value(ctx, -1, ffmpeg_metadata_count(ctx, -1)) == NULL);
    CHECK(ffmpeg_attached_picture_size(ctx, stream) == 0);
    CHECK(ffmpeg_attached_picture_data(ctx, stream) == NULL);
    CHECK(ffmpeg_attached_picture_mime(ctx, stream) == NULL);
    CHECK(ffmpeg_stream_type(ctx, 2) == -1);
    CHECK(ffmpeg_stream_codec_name(ctx, 2) == NULL);
    CHECK(ffmpeg_duration_us(ctx, 2) == INT64_MIN);
    return stream;
}

static void check_source_decoder(ffmpeg_context *ctx, int stream) {
    CHECK(ffmpeg_decoder_output_sample_rate(ctx) == 0);
    CHECK(ffmpeg_decoder_output_channels(ctx) == 0);
    CHECK(ffmpeg_decoder_open(ctx, stream, 0, 0) == 0);
    CHECK(ffmpeg_decoder_open(ctx, stream, 0, 0) < 0);
    CHECK(ffmpeg_decoder_output_sample_rate(ctx) == SOURCE_RATE);
    CHECK(ffmpeg_decoder_output_channels(ctx) == SOURCE_CHANNELS);
    CHECK(ffmpeg_decoder_read(ctx, NULL, 0) == 0);
    CHECK(ffmpeg_decoder_read(ctx, NULL, 1) < 0);
    CHECK(ffmpeg_decoder_seek(ctx, -1) < 0);
    float buffer[4];
    buffer[2] = buffer[3] = -42.0f;
    int frames = 0;
    int ret;
    while ((ret = ffmpeg_decoder_read(ctx, buffer, 1)) > 0) {
        CHECK(ret == 1);
        CHECK(buffer[0] == 0.5f && buffer[1] == -0.25f);
        CHECK(buffer[2] == -42.0f && buffer[3] == -42.0f);
        ++frames;
    }
    CHECK(ret == 0);
    CHECK(frames == SOURCE_FRAMES);
    CHECK(ffmpeg_decoder_read(ctx, buffer, 1) == 0);
    CHECK(ffmpeg_decoder_seek(ctx, 0) == 0);
    CHECK(ffmpeg_decoder_read(ctx, buffer, 1) == 1);
    CHECK(buffer[0] == 0.5f && buffer[1] == -0.25f);
    CHECK(ffmpeg_decoder_seek(ctx, 500000) == 0);
    CHECK(ffmpeg_decoder_read(ctx, buffer, 1) == 1);
    CHECK(buffer[0] == 0.5f && buffer[1] == -0.25f);
    ffmpeg_decoder_close(ctx);
    CHECK(ffmpeg_decoder_read(ctx, buffer, 1) < 0);
}

static void read_resampled(ffmpeg_context *ctx, int stream, float *out, int block) {
    CHECK(ffmpeg_decoder_open(ctx, stream, RESAMPLED_RATE, 1) == 0);
    CHECK(ffmpeg_decoder_output_sample_rate(ctx) == RESAMPLED_RATE);
    CHECK(ffmpeg_decoder_output_channels(ctx) == 1);
    CHECK(ffmpeg_decoder_seek(ctx, 0) == 0);
    int frames = 0;
    int ret;
    while (frames < RESAMPLED_FRAMES) {
        int remaining = RESAMPLED_FRAMES - frames;
        ret = ffmpeg_decoder_read(ctx, out + frames, block < remaining ? block : remaining);
        CHECK(ret > 0);
        frames += ret;
    }
    float extra;
    CHECK(ffmpeg_decoder_read(ctx, &extra, 1) == 0);
    CHECK(ffmpeg_decoder_read(ctx, &extra, 1) == 0);
    ffmpeg_decoder_close(ctx);
}

typedef struct test_stream {
    const uint8_t *data;
    int64_t length;
    int fail_at;
    int close_count;
} test_stream;

static int test_stream_read(void *opaque, int64_t offset, uint8_t *buffer, int buffer_size) {
    test_stream *stream = opaque;
    if (stream->fail_at >= 0 && offset >= stream->fail_at)
        return -5;
    if (offset < 0 || offset >= stream->length)
        return 0;
    int64_t remaining = stream->length - offset;
    int count = remaining < buffer_size ? (int)remaining : buffer_size;
    memcpy(buffer, stream->data + offset, (size_t)count);
    return count;
}

static int64_t test_stream_size(void *opaque) {
    test_stream *stream = opaque;
    return stream->length;
}

static void test_stream_close(void *opaque) {
    test_stream *stream = opaque;
    stream->close_count += 1;
}

int main(int argc, char **argv) {
    CHECK(argc == 2);
    printf("FFmpeg %s\n", ffmpeg_version());
    CHECK(strcmp(ffmpeg_version(), "n9.1") == 0 || strcmp(ffmpeg_version(), "9.1") == 0);
    uint8_t wave[WAVE_SIZE];
    make_wave(wave);
    FILE *file = fopen(argv[1], "wb");
    CHECK(file);
    CHECK(fwrite(wave, 1, sizeof(wave), file) == sizeof(wave));
    CHECK(fclose(file) == 0);

    ffmpeg_context *path = NULL;
    CHECK(ffmpeg_open_path(argv[1], &path) == 0 && path);
    ffmpeg_context *memory = NULL;
    CHECK(ffmpeg_open_memory(wave, sizeof(wave), &memory) == 0 && memory);
    memset(wave, 0, sizeof(wave));
    int path_stream = check_metadata(path);
    int memory_stream = check_metadata(memory);
    check_source_decoder(path, path_stream);
    check_source_decoder(memory, memory_stream);

    float small[RESAMPLED_FRAMES], large[RESAMPLED_FRAMES];
    read_resampled(path, path_stream, small, 1);
    read_resampled(memory, memory_stream, large, RESAMPLED_FRAMES);
    for (int i = 0; i < RESAMPLED_FRAMES; ++i) {
        CHECK(isfinite(small[i]));
        CHECK(fabsf(small[i] - large[i]) < 1e-6f);
    }
    CHECK(fabsf(small[RESAMPLED_FRAMES / 2]) > 0.01f);
    ffmpeg_close(path);
    ffmpeg_close(memory);
    ffmpeg_close(NULL);

    uint8_t stream_wave[WAVE_SIZE];
    make_wave(stream_wave);
    test_stream good_stream = {stream_wave, WAVE_SIZE, -1, 0};
    ffmpeg_context *stream_ctx = NULL;
    CHECK(ffmpeg_open_stream(
        test_stream_read,
        test_stream_size,
        test_stream_close,
        1,
        &good_stream,
        "fixture.wav",
        &stream_ctx
    ) == 0 && stream_ctx);
    int stream_index = check_metadata(stream_ctx);
    check_source_decoder(stream_ctx, stream_index);
    ffmpeg_close(stream_ctx);
    CHECK(good_stream.close_count == 1);

    test_stream failing_stream = {stream_wave, WAVE_SIZE, 0, 0};
    ffmpeg_context *failed_stream = (ffmpeg_context *)(uintptr_t)1;
    CHECK(ffmpeg_open_stream(
        test_stream_read,
        test_stream_size,
        test_stream_close,
        1,
        &failing_stream,
        "fixture.wav",
        &failed_stream
    ) < 0 && !failed_stream);
    CHECK(failing_stream.close_count == 1);

    test_stream null_cb_stream = {stream_wave, WAVE_SIZE, -1, 0};
    CHECK(ffmpeg_open_stream(NULL, NULL, test_stream_close, 1, &null_cb_stream, NULL, &failed_stream) < 0);
    CHECK(null_cb_stream.close_count == 1);

    ffmpeg_context *invalid = (ffmpeg_context *)(uintptr_t)1;
    int error = ffmpeg_open_memory(wave, sizeof(wave), &invalid);
    CHECK(error < 0 && !invalid);
    char message[128];
    CHECK(ffmpeg_error_message(error, message, sizeof(message)) == 0);
    CHECK(message[0] != '\0');
    CHECK(ffmpeg_error_message(error, NULL, 0) < 0);
    CHECK(ffmpeg_open_path(NULL, &invalid) < 0 && !invalid);
    puts("C bridge tests passed");
    return 0;
}
