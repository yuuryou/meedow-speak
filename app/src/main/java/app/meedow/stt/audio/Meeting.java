package app.meedow.stt.audio;

import android.content.Context;
import android.media.*;
import android.net.Uri;
import app.meedow.stt.engine.SpeechEngine;
import java.io.IOException;
import java.nio.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Streaming local import with running centroid speaker clustering and progress reporting. */
public final class Meeting {
    public interface ProgressListener {
        void onProgress(int percent, MeetingTranscript partial);
    }

    private final SpeechEngine engine;
    private final AtomicBoolean cancel;
    private final ProgressListener progressListener;
    private final MeetingTranscript.SpeakerClusterer clusterer = new MeetingTranscript.SpeakerClusterer();
    private final List<MeetingTranscript.Segment> segments = new ArrayList<>();
    private final short[] chunk = new short[512];
    private final float[] voice = new float[48000];
    private final QuietInput quiet = new QuietInput(false);
    private int used, elapsed, phase, length;
    private long durationUs = -1L;
    private long lastSegmentEndMs = 0L;
    private int lastReportedPercent = -1;
    private int outputChars = 0;
    private boolean gated;

    Meeting(SpeechEngine engine, AtomicBoolean cancel) {
        this(engine, cancel, null);
    }

    Meeting(SpeechEngine engine, AtomicBoolean cancel, ProgressListener progressListener) {
        this.engine = engine;
        this.cancel = cancel;
        this.progressListener = progressListener;
    }

    String read(Context context, Uri file, boolean gated) throws IOException {
        return readTranscript(context, file, gated).toPlainText();
    }

    MeetingTranscript readTranscript(Context context, Uri file, boolean gated) throws IOException {
        this.gated = gated;
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(context, file, null);
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat format = extractor.getTrackFormat(i);
                String mime = format.getString(MediaFormat.KEY_MIME);
                if (mime == null || !mime.startsWith("audio/")) continue;
                if (format.containsKey(MediaFormat.KEY_DURATION)) {
                    durationUs = format.getLong(MediaFormat.KEY_DURATION);
                }
                extractor.selectTrack(i);
                MediaCodec codec = MediaCodec.createDecoderByType(mime);
                try {
                    codec.configure(format, null, null, 0);
                    codec.start();
                    engine.start(gated, true);
                    try {
                        decode(extractor, codec);
                        if (used > 0) append(engine.acceptPcm(chunk, used));
                    } catch (IOException | RuntimeException | LinkageError failure) {
                        engine.cancel();
                        throw failure;
                    }
                    append(engine.finish());
                    MeetingTranscript transcript = new MeetingTranscript(segments);
                    if (progressListener != null) progressListener.onProgress(100, transcript);
                    return transcript;
                } finally { codec.release(); }
            }
            throw new IOException();
        } finally { extractor.release(); }
    }

    private void decode(MediaExtractor extractor, MediaCodec codec) throws IOException {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean end = false;
        int idle = 0;
        while (!cancel.get() && elapsed < 16000 * 7200 && outputChars < 500000 && idle++ < 500) {
            int index = end ? -1 : codec.dequeueInputBuffer(10000);
            if (index >= 0) {
                java.nio.ByteBuffer inBuf = codec.getInputBuffer(index);
                if (inBuf == null) throw new IOException();
                int n = extractor.readSampleData(inBuf, 0);
                end = n < 0;
                long sampleTime = end ? 0 : extractor.getSampleTime();
                codec.queueInputBuffer(index, 0, Math.max(0, n), sampleTime,
                        end ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                if (!end) {
                    reportTimeProgress(sampleTime);
                    extractor.advance();
                }
            }
            int out = codec.dequeueOutputBuffer(info, 10000);
            if (out < 0) continue;
            idle = 0;
            try {
                if (info.size > 0) {
                    MediaFormat fmt = codec.getOutputFormat(out);
                    if (fmt.containsKey(MediaFormat.KEY_PCM_ENCODING)
                            && fmt.getInteger(MediaFormat.KEY_PCM_ENCODING) != AudioFormat.ENCODING_PCM_16BIT)
                        throw new IOException();
                    if (!fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                            || !fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT))
                        throw new IOException();
                    int rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    int channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    if (channels < 1 || channels > 16 || rate < 8000 || rate > 384000) throw new IOException();
                    java.nio.ByteBuffer outBuf = codec.getOutputBuffer(out);
                    if (outBuf == null) throw new IOException();
                    ShortBuffer pcm = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
                    while (pcm.remaining() >= channels) {
                        int sum = 0;
                        for (int c = 0; c < channels; c++) sum += pcm.get();
                        phase += 16000;
                        while (phase >= rate) {
                            phase -= rate;
                            chunk[used++] = (short) (sum / channels);
                            if (used == chunk.length) {
                                if (QuietInput.AVAILABLE) quiet.apply(chunk);
                                for (short sample : chunk) voice[length++ % voice.length] = sample / 32768f;
                                elapsed += used;
                                append(engine.acceptPcm(chunk, used));
                                used = 0;
                            }
                        }
                    }
                }
            } finally { codec.releaseOutputBuffer(out, false); }
            if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return;
        }
        throw new IOException();
    }

    private void reportTimeProgress(long sampleTimeUs) {
        if (progressListener == null || durationUs <= 0L || sampleTimeUs < 0L) return;
        int percent = (int) Math.min(99L, Math.max(0L, (sampleTimeUs * 100L) / durationUs));
        if (percent > lastReportedPercent) {
            lastReportedPercent = percent;
            progressListener.onProgress(percent, new MeetingTranscript(segments));
        }
    }

    private void append(SpeechEngine.Transcript result) {
        if (result == null || result.clean == null || result.clean.trim().isEmpty()) return;
        long endMs = elapsed * 1000L / 16000L;
        long estimatedSpanMs = Math.max(800L, Math.min(18000L, length * 1000L / 16000L));
        long startMs = Math.max(lastSegmentEndMs, endMs - estimatedSpanMs);
        if (endMs <= startMs) endMs = startMs + 1000L;
        lastSegmentEndMs = endMs;

        int speakerId = 0;
        if (!gated && length >= 16000) {
            int count = Math.min(length, voice.length);
            float[] sample = new float[count];
            for (int i = 0; i < count; i++) sample[i] = voice[(length - count + i) % voice.length];
            try {
                float[] vector = engine.meetingVoice(sample);
                if (vector != null) speakerId = clusterer.assign(vector);
            } catch (IOException | RuntimeException | LinkageError unavailable) { /* labels optional */ }
        }
        String text = result.clean.trim();
        segments.add(new MeetingTranscript.Segment(startMs, endMs, speakerId, text));
        outputChars += text.length() + 12;
        length = 0;
        if (progressListener != null) {
            int percent = durationUs > 0L ? Math.max(0, lastReportedPercent) : -1;
            progressListener.onProgress(percent, new MeetingTranscript(segments));
        }
    }
}
