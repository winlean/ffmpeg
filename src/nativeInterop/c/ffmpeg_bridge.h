#ifndef FFMPEG_BRIDGE_H
#define FFMPEG_BRIDGE_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct ffmpeg_context ffmpeg_context;

typedef int (*ffmpeg_stream_read_cb)(void *opaque, int64_t offset, uint8_t *buffer, int buffer_size);
/* Returns total byte length (>= 0), or -1 if unknown. */
typedef int64_t (*ffmpeg_stream_size_cb)(void *opaque);
typedef void (*ffmpeg_stream_close_cb)(void *opaque);

const char *ffmpeg_version(void);
int ffmpeg_open_path(const char *path, ffmpeg_context **out);
/* Copies the supplied bytes; the caller may dispose of its buffer immediately. */
int ffmpeg_open_memory(const uint8_t *data, int length, ffmpeg_context **out);
/* Opens a pull-based stream. Takes ownership of opaque; close_cb is always invoked on close or open failure. */
int ffmpeg_open_stream(
    ffmpeg_stream_read_cb read_cb,
    ffmpeg_stream_size_cb size_cb,
    ffmpeg_stream_close_cb close_cb,
    int seekable,
    void *opaque,
    const char *hint,
    ffmpeg_context **out
);
void ffmpeg_close(ffmpeg_context *ctx);

/* Strings and attached picture data are borrowed; copy before further operations or close. */
const char *ffmpeg_format_name(ffmpeg_context *ctx);
int ffmpeg_stream_count(ffmpeg_context *ctx);
int ffmpeg_find_best_audio_stream(ffmpeg_context *ctx);
/* stream == -1 selects the container; unknown duration is INT64_MIN. */
int64_t ffmpeg_duration_us(ffmpeg_context *ctx, int stream);
int64_t ffmpeg_bit_rate(ffmpeg_context *ctx, int stream);
int ffmpeg_stream_type(ffmpeg_context *ctx, int stream);
const char *ffmpeg_stream_codec_name(ffmpeg_context *ctx, int stream);
int ffmpeg_stream_sample_rate(ffmpeg_context *ctx, int stream);
int ffmpeg_stream_channels(ffmpeg_context *ctx, int stream);
int ffmpeg_stream_bits_per_sample(ffmpeg_context *ctx, int stream);
/* stream == -1 selects container metadata. */
int ffmpeg_metadata_count(ffmpeg_context *ctx, int stream);
const char *ffmpeg_metadata_key(ffmpeg_context *ctx, int stream, int item);
const char *ffmpeg_metadata_value(ffmpeg_context *ctx, int stream, int item);

int ffmpeg_attached_picture_size(ffmpeg_context *ctx, int stream);
const uint8_t *ffmpeg_attached_picture_data(ffmpeg_context *ctx, int stream);
const char *ffmpeg_attached_picture_mime(ffmpeg_context *ctx, int stream);

/* One decoder per context; zero output rate or channels selects the source value. */
int ffmpeg_decoder_open(ffmpeg_context *ctx, int stream, int output_sample_rate, int output_channels);
int ffmpeg_decoder_output_sample_rate(ffmpeg_context *ctx);
int ffmpeg_decoder_output_channels(ffmpeg_context *ctx);
/* Interleaved float PCM: returns frames read, 0 at EOF, or a negative AVERROR. */
int ffmpeg_decoder_read(ffmpeg_context *ctx, float *out, int max_frames);
/* Approximate backward seek relative to media start; decoder and resampler are reset. */
int ffmpeg_decoder_seek(ffmpeg_context *ctx, int64_t position_us);
/* Closing a decoder leaves the demux cursor at its current position. */
void ffmpeg_decoder_close(ffmpeg_context *ctx);

int ffmpeg_error_message(int error, char *buffer, int length);

#ifdef __cplusplus
}
#endif

#endif
