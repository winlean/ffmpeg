#include "ffmpeg_bridge.h"

#include <errno.h>
#include <limits.h>
#include <stddef.h>
#include <stdio.h>
#include <string.h>

#include <libavcodec/avcodec.h>
#include <libavcodec/codec_desc.h>
#include <libavformat/avformat.h>
#include <libavutil/avstring.h>
#include <libavutil/avutil.h>
#include <libavutil/channel_layout.h>
#include <libavutil/dict.h>
#include <libavutil/error.h>
#include <libavutil/mathematics.h>
#include <libavutil/mem.h>
#include <libavutil/samplefmt.h>
#include <libswresample/swresample.h>

#define MEMORY_IO_BUFFER_SIZE 32768

typedef struct decoder_state {
    int stream;
    AVCodecContext *codec;
    AVPacket *packet;
    AVFrame *frame;
    SwrContext *resampler;
    AVChannelLayout output_layout;
    AVChannelLayout input_layout;
    int output_rate;
    int input_rate;
    enum AVSampleFormat input_format;
    uint8_t *pcm;
    unsigned int pcm_size;
    int pcm_frames;
    int pcm_offset;
    int packet_pending;
    int frame_pending;
    int demux_eof;
    int flush_sent;
    int codec_eof;
    int terminal_error;
} decoder_state;

typedef struct stream_state {
    ffmpeg_stream_read_cb read_cb;
    ffmpeg_stream_size_cb size_cb;
    ffmpeg_stream_close_cb close_cb;
    int seekable;
    void *opaque;
    int64_t position;
    int64_t size;
} stream_state;

struct ffmpeg_context {
    AVFormatContext *format;
    AVIOContext *io;
    uint8_t *memory;
    int64_t memory_length;
    int64_t memory_position;
    stream_state *stream;
    decoder_state *decoder;
};

const char *ffmpeg_version(void) {
    return av_version_info();
}

static int memory_read(void *opaque, uint8_t *buffer, int buffer_size) {
    ffmpeg_context *ctx = opaque;
    int64_t remaining = ctx->memory_length - ctx->memory_position;
    if (buffer_size <= 0)
        return AVERROR(EINVAL);
    if (remaining == 0)
        return AVERROR_EOF;
    if (buffer_size > remaining)
        buffer_size = (int)remaining;
    memcpy(buffer, ctx->memory + ctx->memory_position, (size_t)buffer_size);
    ctx->memory_position += buffer_size;
    return buffer_size;
}

static int64_t memory_seek(void *opaque, int64_t offset, int whence) {
    ffmpeg_context *ctx = opaque;
    int64_t base;
    switch (whence & ~AVSEEK_FORCE) {
        case AVSEEK_SIZE: return ctx->memory_length;
        case SEEK_SET: base = 0; break;
        case SEEK_CUR: base = ctx->memory_position; break;
        case SEEK_END: base = ctx->memory_length; break;
        default: return AVERROR(EINVAL);
    }
    if (offset < -base || offset > ctx->memory_length - base)
        return AVERROR(EINVAL);
    ctx->memory_position = base + offset;
    return ctx->memory_position;
}

static int stream_read(void *opaque, uint8_t *buffer, int buffer_size) {
    ffmpeg_context *ctx = opaque;
    stream_state *s = ctx->stream;
    if (!s || buffer_size <= 0)
        return AVERROR(EINVAL);
    int ret = s->read_cb(s->opaque, s->position, buffer, buffer_size);
    if (ret > 0) {
        if (ret > buffer_size)
            return AVERROR(EIO);
        s->position += ret;
        return ret;
    }
    if (ret == 0)
        return AVERROR_EOF;
    return ret;
}

static int64_t stream_seek(void *opaque, int64_t offset, int whence) {
    ffmpeg_context *ctx = opaque;
    stream_state *s = ctx->stream;
    if (!s)
        return AVERROR(EINVAL);
    int raw_whence = whence & ~AVSEEK_FORCE;
    if (raw_whence == AVSEEK_SIZE) {
        int64_t size = s->size_cb ? s->size_cb(s->opaque) : s->size;
        if (size >= 0) {
            s->size = size;
            return size;
        }
        return AVERROR(ENOSYS);
    }
    if (!s->seekable)
        return AVERROR(ENOSYS);
    int64_t base;
    switch (raw_whence) {
        case SEEK_SET: base = 0; break;
        case SEEK_CUR: base = s->position; break;
        case SEEK_END: {
            int64_t size = s->size_cb ? s->size_cb(s->opaque) : s->size;
            if (size < 0)
                return AVERROR(ENOSYS);
            s->size = size;
            base = size;
            break;
        }
        default: return AVERROR(EINVAL);
    }
    if (offset < -base)
        return AVERROR(EINVAL);
    int64_t target = base + offset;
    if (s->size >= 0 && target > s->size)
        return AVERROR(EINVAL);
    s->position = target;
    return target;
}

static int deny_secondary_io(AVFormatContext *format, AVIOContext **io, const char *url,
                             int flags, AVDictionary **options) {
    (void)format;
    (void)io;
    (void)url;
    (void)flags;
    (void)options;
    return AVERROR(EACCES);
}

static int finish_open(ffmpeg_context *ctx, const char *path, ffmpeg_context **out) {
    int ret;
    ctx->format = avformat_alloc_context();
    if (!ctx->format) {
        ret = AVERROR(ENOMEM);
        goto fail;
    }
    ctx->format->pb = ctx->io;
    ctx->format->flags |= AVFMT_FLAG_CUSTOM_IO;
    ctx->format->io_open = deny_secondary_io;
    ctx->format->protocol_whitelist = av_strdup("file");
    if (!ctx->format->protocol_whitelist) {
        ret = AVERROR(ENOMEM);
        goto fail;
    }
    ret = avformat_open_input(&ctx->format, path, NULL, NULL);
    if (ret < 0)
        goto fail;
    ret = avformat_find_stream_info(ctx->format, NULL);
    if (ret < 0)
        goto fail;
    if (ctx->io->error < 0) {
        ret = ctx->io->error;
        goto fail;
    }
    *out = ctx;
    return 0;

fail:
    ffmpeg_close(ctx);
    return ret;
}

int ffmpeg_open_path(const char *path, ffmpeg_context **out) {
    if (!out)
        return AVERROR(EINVAL);
    *out = NULL;
    if (!path || !*path)
        return AVERROR(EINVAL);

    ffmpeg_context *ctx = av_mallocz(sizeof(*ctx));
    if (!ctx)
        return AVERROR(ENOMEM);
    char *url = av_asprintf("file:%s", path);
    if (!url) {
        ffmpeg_close(ctx);
        return AVERROR(ENOMEM);
    }
    AVDictionary *options = NULL;
    int ret = av_dict_set(&options, "protocol_whitelist", "file", 0);
    if (ret >= 0)
        ret = avio_open2(&ctx->io, url, AVIO_FLAG_READ, NULL, &options);
    av_dict_free(&options);
    av_free(url);
    if (ret < 0) {
        ffmpeg_close(ctx);
        return ret;
    }
    return finish_open(ctx, path, out);
}

int ffmpeg_open_memory(const uint8_t *data, int length, ffmpeg_context **out) {
    if (!out)
        return AVERROR(EINVAL);
    *out = NULL;
    if (!data || length <= 0)
        return AVERROR(EINVAL);

    ffmpeg_context *ctx = av_mallocz(sizeof(*ctx));
    if (!ctx)
        return AVERROR(ENOMEM);
    ctx->memory = av_memdup(data, (size_t)length);
    if (!ctx->memory) {
        ffmpeg_close(ctx);
        return AVERROR(ENOMEM);
    }
    ctx->memory_length = length;
    uint8_t *buffer = av_malloc(MEMORY_IO_BUFFER_SIZE);
    if (!buffer) {
        ffmpeg_close(ctx);
        return AVERROR(ENOMEM);
    }
    ctx->io = avio_alloc_context(buffer, MEMORY_IO_BUFFER_SIZE, 0, ctx, memory_read, NULL, memory_seek);
    if (!ctx->io) {
        av_free(buffer);
        ffmpeg_close(ctx);
        return AVERROR(ENOMEM);
    }
    return finish_open(ctx, NULL, out);
}

int ffmpeg_open_stream(
    ffmpeg_stream_read_cb read_cb,
    ffmpeg_stream_size_cb size_cb,
    ffmpeg_stream_close_cb close_cb,
    int seekable,
    void *opaque,
    const char *hint,
    ffmpeg_context **out
) {
    if (!out) {
        if (close_cb)
            close_cb(opaque);
        return AVERROR(EINVAL);
    }
    *out = NULL;
    if (!read_cb) {
        if (close_cb)
            close_cb(opaque);
        return AVERROR(EINVAL);
    }

    ffmpeg_context *ctx = av_mallocz(sizeof(*ctx));
    if (!ctx) {
        if (close_cb)
            close_cb(opaque);
        return AVERROR(ENOMEM);
    }
    stream_state *state = av_mallocz(sizeof(*state));
    if (!state) {
        if (close_cb)
            close_cb(opaque);
        ffmpeg_close(ctx);
        return AVERROR(ENOMEM);
    }
    state->read_cb = read_cb;
    state->size_cb = size_cb;
    state->close_cb = close_cb;
    state->seekable = seekable ? 1 : 0;
    state->opaque = opaque;
    state->position = 0;
    state->size = size_cb ? size_cb(opaque) : -1;
    ctx->stream = state;

    uint8_t *buffer = av_malloc(MEMORY_IO_BUFFER_SIZE);
    if (!buffer) {
        ffmpeg_close(ctx);
        return AVERROR(ENOMEM);
    }
    ctx->io = avio_alloc_context(
        buffer,
        MEMORY_IO_BUFFER_SIZE,
        0,
        ctx,
        stream_read,
        NULL,
        seekable ? stream_seek : NULL
    );
    if (!ctx->io) {
        av_free(buffer);
        ffmpeg_close(ctx);
        return AVERROR(ENOMEM);
    }
    ctx->io->seekable = seekable ? AVIO_SEEKABLE_NORMAL : 0;
    return finish_open(ctx, (hint && *hint) ? hint : NULL, out);
}

void ffmpeg_close(ffmpeg_context *ctx) {
    if (!ctx)
        return;
    ffmpeg_decoder_close(ctx);
    avformat_close_input(&ctx->format);
    if (ctx->stream) {
        if (ctx->io) {
            av_freep(&ctx->io->buffer);
            avio_context_free(&ctx->io);
        }
        if (ctx->stream->close_cb)
            ctx->stream->close_cb(ctx->stream->opaque);
        av_free(ctx->stream);
        ctx->stream = NULL;
    } else if (ctx->memory) {
        if (ctx->io) {
            av_freep(&ctx->io->buffer);
            avio_context_free(&ctx->io);
        }
        av_free(ctx->memory);
    } else if (ctx->io) {
        avio_closep(&ctx->io);
    }
    av_free(ctx);
}

static AVStream *get_stream(ffmpeg_context *ctx, int stream) {
    if (!ctx || !ctx->format || stream < 0 || (unsigned int)stream >= ctx->format->nb_streams)
        return NULL;
    return ctx->format->streams[stream];
}

static AVCodecParameters *get_codec_parameters(ffmpeg_context *ctx, int stream) {
    AVStream *st = get_stream(ctx, stream);
    return st ? st->codecpar : NULL;
}

const char *ffmpeg_format_name(ffmpeg_context *ctx) {
    return ctx ? ctx->format->iformat->name : NULL;
}

int ffmpeg_stream_count(ffmpeg_context *ctx) {
    return ctx ? (int)ctx->format->nb_streams : 0;
}

int ffmpeg_find_best_audio_stream(ffmpeg_context *ctx) {
    const AVCodec *codec;
    return ctx ? av_find_best_stream(ctx->format, AVMEDIA_TYPE_AUDIO, -1, -1, &codec, 0)
               : AVERROR(EINVAL);
}

int64_t ffmpeg_duration_us(ffmpeg_context *ctx, int stream) {
    if (ctx && stream == -1)
        return ctx->format->duration;
    AVStream *st = get_stream(ctx, stream);
    if (!st || st->duration == AV_NOPTS_VALUE || st->time_base.num <= 0 || st->time_base.den <= 0)
        return AV_NOPTS_VALUE;
    return av_rescale_q(st->duration, st->time_base, AV_TIME_BASE_Q);
}

int64_t ffmpeg_bit_rate(ffmpeg_context *ctx, int stream) {
    if (ctx && stream == -1)
        return ctx->format->bit_rate;
    AVCodecParameters *par = get_codec_parameters(ctx, stream);
    return par ? par->bit_rate : 0;
}

int ffmpeg_stream_type(ffmpeg_context *ctx, int stream) {
    AVCodecParameters *par = get_codec_parameters(ctx, stream);
    return par ? par->codec_type : AVMEDIA_TYPE_UNKNOWN;
}

const char *ffmpeg_stream_codec_name(ffmpeg_context *ctx, int stream) {
    AVCodecParameters *par = get_codec_parameters(ctx, stream);
    return par ? avcodec_get_name(par->codec_id) : NULL;
}

int ffmpeg_stream_sample_rate(ffmpeg_context *ctx, int stream) {
    AVCodecParameters *par = get_codec_parameters(ctx, stream);
    return par ? par->sample_rate : 0;
}

int ffmpeg_stream_channels(ffmpeg_context *ctx, int stream) {
    AVCodecParameters *par = get_codec_parameters(ctx, stream);
    return par ? par->ch_layout.nb_channels : 0;
}

int ffmpeg_stream_bits_per_sample(ffmpeg_context *ctx, int stream) {
    AVCodecParameters *par = get_codec_parameters(ctx, stream);
    if (!par)
        return 0;
    if (par->bits_per_raw_sample > 0)
        return par->bits_per_raw_sample;
    if (par->bits_per_coded_sample > 0)
        return par->bits_per_coded_sample;
    return av_get_bits_per_sample(par->codec_id);
}

static const AVDictionary *get_metadata(ffmpeg_context *ctx, int stream) {
    if (ctx && stream == -1)
        return ctx->format->metadata;
    AVStream *st = get_stream(ctx, stream);
    return st ? st->metadata : NULL;
}

static const AVDictionaryEntry *get_metadata_item(ffmpeg_context *ctx, int stream, int item) {
    const AVDictionary *metadata = get_metadata(ctx, stream);
    if (item < 0 || item >= av_dict_count(metadata))
        return NULL;
    const AVDictionaryEntry *entry = NULL;
    do {
        entry = av_dict_iterate(metadata, entry);
    } while (item-- > 0 && entry);
    return entry;
}

int ffmpeg_metadata_count(ffmpeg_context *ctx, int stream) {
    return av_dict_count(get_metadata(ctx, stream));
}

const char *ffmpeg_metadata_key(ffmpeg_context *ctx, int stream, int item) {
    const AVDictionaryEntry *entry = get_metadata_item(ctx, stream, item);
    return entry ? entry->key : NULL;
}

const char *ffmpeg_metadata_value(ffmpeg_context *ctx, int stream, int item) {
    const AVDictionaryEntry *entry = get_metadata_item(ctx, stream, item);
    return entry ? entry->value : NULL;
}

static AVStream *get_picture(ffmpeg_context *ctx, int stream) {
    AVStream *st = get_stream(ctx, stream);
    return st && (st->disposition & AV_DISPOSITION_ATTACHED_PIC) &&
           st->attached_pic.data && st->attached_pic.size > 0 ? st : NULL;
}

int ffmpeg_attached_picture_size(ffmpeg_context *ctx, int stream) {
    AVStream *st = get_picture(ctx, stream);
    return st ? st->attached_pic.size : 0;
}

const uint8_t *ffmpeg_attached_picture_data(ffmpeg_context *ctx, int stream) {
    AVStream *st = get_picture(ctx, stream);
    return st ? st->attached_pic.data : NULL;
}

const char *ffmpeg_attached_picture_mime(ffmpeg_context *ctx, int stream) {
    AVStream *st = get_picture(ctx, stream);
    if (!st)
        return NULL;
    const AVCodecDescriptor *desc = avcodec_descriptor_get(st->codecpar->codec_id);
    return desc && desc->mime_types ? desc->mime_types[0] : NULL;
}

static void decoder_reset(decoder_state *d) {
    avcodec_flush_buffers(d->codec);
    av_packet_unref(d->packet);
    av_frame_unref(d->frame);
    swr_free(&d->resampler);
    av_channel_layout_uninit(&d->input_layout);
    d->pcm_frames = d->pcm_offset = 0;
    d->packet_pending = d->frame_pending = 0;
    d->demux_eof = d->flush_sent = d->codec_eof = 0;
    d->terminal_error = 0;
}

static void free_decoder(decoder_state *d) {
    if (!d)
        return;
    avcodec_free_context(&d->codec);
    av_packet_free(&d->packet);
    av_frame_free(&d->frame);
    swr_free(&d->resampler);
    av_channel_layout_uninit(&d->input_layout);
    av_channel_layout_uninit(&d->output_layout);
    av_free(d->pcm);
    av_free(d);
}

int ffmpeg_decoder_open(ffmpeg_context *ctx, int stream, int output_sample_rate, int output_channels) {
    AVStream *st = get_stream(ctx, stream);
    if (!st || st->codecpar->codec_type != AVMEDIA_TYPE_AUDIO || output_sample_rate < 0 ||
        output_channels < 0 || output_channels > 64)
        return AVERROR(EINVAL);
    if (ctx->decoder)
        return AVERROR(EBUSY);
    const AVCodec *codec = avcodec_find_decoder(st->codecpar->codec_id);
    if (!codec)
        return AVERROR_DECODER_NOT_FOUND;

    decoder_state *d = av_mallocz(sizeof(*d));
    if (!d)
        return AVERROR(ENOMEM);
    d->stream = stream;
    d->codec = avcodec_alloc_context3(codec);
    d->packet = av_packet_alloc();
    d->frame = av_frame_alloc();
    int ret;
    if (!d->codec || !d->packet || !d->frame) {
        ret = AVERROR(ENOMEM);
        goto fail;
    }
    ret = avcodec_parameters_to_context(d->codec, st->codecpar);
    if (ret < 0)
        goto fail;
    d->codec->pkt_timebase = st->time_base;
    ret = avcodec_open2(d->codec, codec, NULL);
    if (ret < 0)
        goto fail;

    d->output_rate = output_sample_rate ? output_sample_rate : d->codec->sample_rate;
    int channels = output_channels ? output_channels : d->codec->ch_layout.nb_channels;
    if (d->output_rate <= 0 || channels <= 0 || channels > 64) {
        ret = AVERROR(EINVAL);
        goto fail;
    }
    if (channels == d->codec->ch_layout.nb_channels &&
        d->codec->ch_layout.order != AV_CHANNEL_ORDER_UNSPEC && av_channel_layout_check(&d->codec->ch_layout)) {
        ret = av_channel_layout_copy(&d->output_layout, &d->codec->ch_layout);
        if (ret < 0)
            goto fail;
    } else {
        av_channel_layout_default(&d->output_layout, channels);
    }
    ctx->decoder = d;
    return 0;

fail:
    free_decoder(d);
    return ret;
}

int ffmpeg_decoder_output_sample_rate(ffmpeg_context *ctx) {
    return ctx && ctx->decoder ? ctx->decoder->output_rate : 0;
}

int ffmpeg_decoder_output_channels(ffmpeg_context *ctx) {
    return ctx && ctx->decoder ? ctx->decoder->output_layout.nb_channels : 0;
}

static int configure_resampler(decoder_state *d) {
    AVFrame *frame = d->frame;
    int ret = av_channel_layout_copy(&d->input_layout, &frame->ch_layout);
    if (ret < 0)
        return ret;
    d->input_rate = frame->sample_rate;
    d->input_format = frame->format;
    ret = swr_alloc_set_opts2(&d->resampler, &d->output_layout, AV_SAMPLE_FMT_FLT, d->output_rate,
                             &d->input_layout, d->input_format, d->input_rate, 0, NULL);
    if (ret < 0)
        return ret;
    return swr_init(d->resampler);
}

static int convert_samples(decoder_state *d, const uint8_t *const *input, int samples) {
    int capacity = swr_get_out_samples(d->resampler, samples);
    if (capacity < 0)
        return capacity;
    if (capacity == 0)
        capacity = 1;
    int bytes = av_samples_get_buffer_size(NULL, d->output_layout.nb_channels, capacity, AV_SAMPLE_FMT_FLT, 1);
    if (bytes < 0)
        return bytes;
    av_fast_malloc(&d->pcm, &d->pcm_size, (size_t)bytes);
    if (!d->pcm)
        return AVERROR(ENOMEM);
    uint8_t *output[] = {d->pcm};
    int ret = swr_convert(d->resampler, output, capacity, input, samples);
    if (ret < 0)
        return ret;
    d->pcm_frames = ret;
    d->pcm_offset = 0;
    return ret;
}

static int convert_pending_frame(decoder_state *d) {
    AVFrame *frame = d->frame;
    if (!av_channel_layout_check(&frame->ch_layout) || frame->sample_rate <= 0 || frame->nb_samples < 0)
        return AVERROR_INVALIDDATA;
    if (frame->nb_samples == 0) {
        d->frame_pending = 0;
        av_frame_unref(frame);
        return 0;
    }
    if (d->resampler && (d->input_rate != frame->sample_rate || d->input_format != frame->format ||
                         av_channel_layout_compare(&d->input_layout, &frame->ch_layout) != 0)) {
        /* Preserve old resampler output before switching to a newly decoded input format. */
        int ret = convert_samples(d, NULL, 0);
        if (ret != 0)
            return ret;
        swr_free(&d->resampler);
        av_channel_layout_uninit(&d->input_layout);
    }
    if (!d->resampler) {
        int ret = configure_resampler(d);
        if (ret < 0)
            return ret;
    }
    int ret = convert_samples(d, (const uint8_t *const *)frame->extended_data, frame->nb_samples);
    av_frame_unref(frame);
    d->frame_pending = 0;
    return ret;
}

static int pump_decoder(ffmpeg_context *ctx, decoder_state *d) {
    for (;;) {
        int ret;
        if (d->frame_pending) {
            ret = convert_pending_frame(d);
            if (ret != 0)
                return ret;
            continue;
        }
        if (d->codec_eof) {
            if (!d->resampler)
                return 0;
            ret = convert_samples(d, NULL, 0);
            if (ret == 0)
                swr_free(&d->resampler);
            return ret;
        }

        ret = avcodec_receive_frame(d->codec, d->frame);
        if (ret == 0) {
            d->frame_pending = 1;
            continue;
        }
        if (ret == AVERROR_EOF) {
            d->codec_eof = 1;
            continue;
        }
        if (ret != AVERROR(EAGAIN))
            return ret;
        if (d->flush_sent)
            return AVERROR_BUG;

        if (!d->packet_pending && !d->demux_eof) {
            for (;;) {
                ret = av_read_frame(ctx->format, d->packet);
                if (ret < 0) {
                    if (ctx->io->error < 0)
                        return ctx->io->error;
                    if (ret != AVERROR_EOF)
                        return ret;
                    d->demux_eof = 1;
                    break;
                }
                if (d->packet->stream_index == d->stream &&
                    (d->packet->data || d->packet->side_data_elems)) {
                    d->packet_pending = 1;
                    break;
                }
                av_packet_unref(d->packet);
            }
        }
        ret = avcodec_send_packet(d->codec, d->packet_pending ? d->packet : NULL);
        /* The codec API guarantees send and receive cannot both return EAGAIN. */
        if (ret == AVERROR(EAGAIN))
            return AVERROR_BUG;
        if (ret < 0)
            return ret;
        if (d->packet_pending) {
            av_packet_unref(d->packet);
            d->packet_pending = 0;
        } else {
            d->flush_sent = 1;
        }
    }
}

int ffmpeg_decoder_read(ffmpeg_context *ctx, float *out, int max_frames) {
    if (!ctx || !ctx->decoder || max_frames < 0 || (max_frames > 0 && !out))
        return AVERROR(EINVAL);
    decoder_state *d = ctx->decoder;
    size_t bytes_per_frame = (size_t)d->output_layout.nb_channels * sizeof(float);
    if ((size_t)max_frames > PTRDIFF_MAX / bytes_per_frame)
        return AVERROR(EINVAL);
    if (max_frames == 0)
        return 0;
    if (d->terminal_error)
        return d->terminal_error;

    int copied = 0;
    while (copied < max_frames) {
        if (d->pcm_offset == d->pcm_frames) {
            int ret = pump_decoder(ctx, d);
            if (ret < 0) {
                d->terminal_error = ret;
                return copied ? copied : ret;
            }
            if (ret == 0)
                break;
        }
        int frames = d->pcm_frames - d->pcm_offset;
        if (frames > max_frames - copied)
            frames = max_frames - copied;
        memcpy((uint8_t *)out + (size_t)copied * bytes_per_frame,
               d->pcm + (size_t)d->pcm_offset * bytes_per_frame, (size_t)frames * bytes_per_frame);
        d->pcm_offset += frames;
        copied += frames;
    }
    return copied;
}

int ffmpeg_decoder_seek(ffmpeg_context *ctx, int64_t position_us) {
    if (!ctx || !ctx->decoder || position_us < 0)
        return AVERROR(EINVAL);
    decoder_state *d = ctx->decoder;
    AVStream *st = get_stream(ctx, d->stream);
    if (st->time_base.num <= 0 || st->time_base.den <= 0)
        return AVERROR(EINVAL);
    int64_t time = av_rescale_q(position_us, AV_TIME_BASE_Q, st->time_base);
    int64_t start = ctx->format->start_time != AV_NOPTS_VALUE
        ? av_rescale_q(ctx->format->start_time, AV_TIME_BASE_Q, st->time_base)
        : st->start_time != AV_NOPTS_VALUE ? st->start_time : 0;
    if (time == AV_NOPTS_VALUE || start == AV_NOPTS_VALUE || (start > 0 && time > INT64_MAX - start))
        return AVERROR(EINVAL);
    int ret = av_seek_frame(ctx->format, d->stream, start + time, AVSEEK_FLAG_BACKWARD);
    if (ret < 0)
        return ret;
    decoder_reset(d);
    return 0;
}

void ffmpeg_decoder_close(ffmpeg_context *ctx) {
    if (!ctx)
        return;
    free_decoder(ctx->decoder);
    ctx->decoder = NULL;
}

int ffmpeg_error_message(int error, char *buffer, int length) {
    if (!buffer || length <= 0)
        return AVERROR(EINVAL);
    return av_strerror(error, buffer, (size_t)length);
}
