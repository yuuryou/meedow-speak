package app.meedow.stt.audio;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Pure-Java structured meeting transcript with running L2-normalized centroid speaker
 * clustering and TXT / Markdown / SRT / WebVTT / JSON export formatters.
 */
public final class MeetingTranscript {

    public static final class Segment {
        public final long startMs;
        public final long endMs;
        public final int speaker; // 0 = unlabeled, 1..12 = speaker cluster
        public final String text;

        public Segment(long startMs, long endMs, int speaker, String text) {
            this.startMs = Math.max(0L, startMs);
            this.endMs = Math.max(this.startMs, endMs);
            this.speaker = Math.max(0, speaker);
            this.text = text == null ? "" : text.trim();
        }
    }

    /** Online L2-normalized centroid speaker clustering scoped to one audio file. */
    public static final class SpeakerClusterer {
        private static final int MAX_SPEAKERS = 12;
        private static final double DEFAULT_THRESHOLD = 0.62;

        private final double threshold;
        private final List<double[]> sums = new ArrayList<>();
        private final List<float[]> centroids = new ArrayList<>();

        public SpeakerClusterer() {
            this(DEFAULT_THRESHOLD);
        }

        public SpeakerClusterer(double threshold) {
            this.threshold = threshold;
        }

        public int assign(float[] vector) {
            if (vector == null || vector.length == 0) return 0;
            float[] unit = normalizeCopy(vector);
            if (unit == null) return 0;

            int bestIndex = -1;
            double bestScore = threshold;
            for (int i = 0; i < centroids.size(); i++) {
                float[] centroid = centroids.get(i);
                if (centroid.length != unit.length) continue;
                double sim = cosine(unit, centroid);
                if (sim > bestScore) {
                    bestScore = sim;
                    bestIndex = i;
                }
            }
            if (bestIndex >= 0) {
                double[] sum = sums.get(bestIndex);
                float[] centroid = centroids.get(bestIndex);
                double normSq = 0.0;
                for (int j = 0; j < unit.length; j++) {
                    sum[j] += unit[j];
                    normSq += sum[j] * sum[j];
                }
                double norm = Math.sqrt(normSq);
                if (Double.isFinite(norm) && norm > 1e-8) {
                    for (int j = 0; j < unit.length; j++) {
                        centroid[j] = (float) (sum[j] / norm);
                    }
                }
                return bestIndex + 1;
            }
            if (centroids.size() >= MAX_SPEAKERS) return 0;
            double[] sum = new double[unit.length];
            for (int j = 0; j < unit.length; j++) sum[j] = unit[j];
            sums.add(sum);
            centroids.add(unit);
            return centroids.size();
        }

        public int clusterCount() {
            return centroids.size();
        }

        private static float[] normalizeCopy(float[] v) {
            double normSq = 0.0;
            for (float x : v) normSq += (double) x * x;
            double norm = Math.sqrt(normSq);
            if (!Double.isFinite(norm) || norm < 1e-8) return null;
            float[] out = new float[v.length];
            for (int i = 0; i < v.length; i++) out[i] = (float) (v[i] / norm);
            return out;
        }

        private static double cosine(float[] a, float[] b) {
            double sum = 0.0;
            for (int i = 0; i < a.length; i++) sum += (double) a[i] * b[i];
            return sum;
        }
    }

    private final List<Segment> segments;

    public MeetingTranscript(List<Segment> segments) {
        this.segments = segments == null
                ? Collections.<Segment>emptyList()
                : Collections.unmodifiableList(new ArrayList<>(segments));
    }

    public List<Segment> segments() {
        return segments;
    }

    public boolean isEmpty() {
        return segments.isEmpty();
    }

    public String toPlainText() {
        StringBuilder out = new StringBuilder();
        for (Segment seg : segments) {
            if (seg.text.isEmpty()) continue;
            long seconds = seg.startMs / 1000L;
            out.append(String.format(Locale.ROOT, "[%02d:%02d] ", seconds / 60L, seconds % 60L));
            if (seg.speaker > 0) out.append('#').append(seg.speaker).append(' ');
            out.append(seg.text).append('\n');
        }
        return out.toString();
    }

    public String toMarkdown() {
        StringBuilder out = new StringBuilder("# Meedow Speak Transcript\n");
        for (Segment seg : segments) {
            if (seg.text.isEmpty()) continue;
            out.append("\n**[").append(formatClock(seg.startMs)).append("]");
            if (seg.speaker > 0) out.append(" · Speaker ").append(seg.speaker);
            out.append("**\n\n").append(seg.text).append('\n');
        }
        return out.toString();
    }

    public String toSrt() {
        StringBuilder out = new StringBuilder();
        int index = 1;
        for (Segment seg : segments) {
            if (seg.text.isEmpty()) continue;
            long end = seg.endMs > seg.startMs ? seg.endMs : seg.startMs + 1000L;
            out.append(index++).append('\n')
                    .append(formatTimestamp(seg.startMs, ',')).append(" --> ")
                    .append(formatTimestamp(end, ',')).append('\n');
            if (seg.speaker > 0) out.append("Speaker ").append(seg.speaker).append(": ");
            out.append(seg.text).append("\n\n");
        }
        return out.toString();
    }

    public String toVtt() {
        StringBuilder out = new StringBuilder("WEBVTT\n\n");
        for (Segment seg : segments) {
            if (seg.text.isEmpty()) continue;
            long end = seg.endMs > seg.startMs ? seg.endMs : seg.startMs + 1000L;
            out.append(formatTimestamp(seg.startMs, '.')).append(" --> ")
                    .append(formatTimestamp(end, '.')).append('\n');
            if (seg.speaker > 0) out.append("<v Speaker ").append(seg.speaker).append('>');
            out.append(seg.text).append("\n\n");
        }
        return out.toString();
    }

    public String toJson() {
        StringBuilder out = new StringBuilder("[\n");
        boolean first = true;
        for (Segment seg : segments) {
            if (seg.text.isEmpty()) continue;
            if (!first) out.append(",\n");
            first = false;
            out.append("  {\"startMs\":").append(seg.startMs)
                    .append(",\"endMs\":").append(seg.endMs > seg.startMs ? seg.endMs : seg.startMs + 1000L)
                    .append(",\"speaker\":").append(seg.speaker)
                    .append(",\"text\":\"").append(escapeJson(seg.text)).append("\"}");
        }
        out.append("\n]\n");
        return out.toString();
    }

    private static String formatClock(long ms) {
        long totalSec = ms / 1000L;
        long h = totalSec / 3600L;
        long m = (totalSec % 3600L) / 60L;
        long s = totalSec % 60L;
        if (h > 0) return String.format(Locale.ROOT, "%02d:%02d:%02d", h, m, s);
        return String.format(Locale.ROOT, "%02d:%02d", m, s);
    }

    private static String formatTimestamp(long ms, char decimalSep) {
        long h = ms / 3_600_000L;
        long m = (ms % 3_600_000L) / 60_000L;
        long s = (ms % 60_000L) / 1000L;
        long rem = ms % 1000L;
        return String.format(Locale.ROOT, "%02d:%02d:%02d%c%03d", h, m, s, decimalSep, rem);
    }

    private static String escapeJson(String s) {
        StringBuilder out = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\': out.append("\\\\"); break;
                case '"': out.append("\\\""); break;
                case '\b': out.append("\\b"); break;
                case '\f': out.append("\\f"); break;
                case '\n': out.append("\\n"); break;
                case '\r': out.append("\\r"); break;
                case '\t': out.append("\\t"); break;
                default:
                    if (c < 0x20) out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    else out.append(c);
            }
        }
        return out.toString();
    }
}
