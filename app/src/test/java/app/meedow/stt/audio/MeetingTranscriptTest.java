package app.meedow.stt.audio;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class MeetingTranscriptTest {

    @Test
    public void clustersSimilarVectorsAndSeparatesOrthogonalSpeakers() {
        MeetingTranscript.SpeakerClusterer clusterer = new MeetingTranscript.SpeakerClusterer();
        assertEquals(1, clusterer.assign(new float[]{1f, 0f, 0f}));
        assertEquals(1, clusterer.assign(new float[]{0.95f, 0.1f, 0f}));
        assertEquals(2, clusterer.assign(new float[]{0f, 1f, 0f}));
        assertEquals(2, clusterer.assign(new float[]{0.05f, 0.99f, 0f}));
        assertEquals(2, clusterer.clusterCount());
        assertEquals(0, clusterer.assign(new float[]{0f, 0f, 0f}));
        assertEquals(0, clusterer.assign(null));
    }

    @Test
    public void formatsPlainMarkdownSrtVttAndJson() {
        MeetingTranscript transcript = new MeetingTranscript(Arrays.asList(
                new MeetingTranscript.Segment(0L, 2500L, 1, "Hello \"team\"\nnext"),
                new MeetingTranscript.Segment(65_000L, 68_200L, 2, "謝謝大家。")));

        String plain = transcript.toPlainText();
        assertTrue(plain.contains("[00:00] #1 Hello \"team\"\nnext\n"));
        assertTrue(plain.contains("[01:05] #2 謝謝大家。\n"));

        String md = transcript.toMarkdown();
        assertTrue(md.startsWith("# Meedow Speak Transcript"));
        assertTrue(md.contains("**[00:00] · Speaker 1**"));
        assertTrue(md.contains("**[01:05] · Speaker 2**"));

        String srt = transcript.toSrt();
        assertTrue(srt.contains("1\n00:00:00,000 --> 00:00:02,500\nSpeaker 1: "));
        assertTrue(srt.contains("2\n00:01:05,000 --> 00:01:08,200\nSpeaker 2: 謝謝大家。"));

        String vtt = transcript.toVtt();
        assertTrue(vtt.startsWith("WEBVTT\n\n"));
        assertTrue(vtt.contains("00:00:00.000 --> 00:00:02.500\n<v Speaker 1>"));

        String json = transcript.toJson();
        assertTrue(json.contains("\"startMs\":0,\"endMs\":2500,\"speaker\":1"));
        assertTrue(json.contains("Hello \\\"team\\\"\\nnext"));
        assertTrue(json.contains("\"startMs\":65000,\"endMs\":68200,\"speaker\":2,\"text\":\"謝謝大家。\""));
    }
}
