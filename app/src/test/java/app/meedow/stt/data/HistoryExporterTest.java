package app.meedow.stt.data;

import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.Locale;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class HistoryExporterTest {

    @Test
    public void formatsEmptyOrNullList() {
        assertEquals("# Meedow Speak History\n\n_No transcripts._\n",
                HistoryExporter.toMarkdown(Collections.<HistoryStore.Entry>emptyList()));
        assertEquals("# Meedow Speak History\n\n_No transcripts._\n",
                HistoryExporter.toMarkdown(null));
    }

    @Test
    public void formatsEntriesWithPinMarkerAndLanguage() {
        long t1 = 1735689600000L; // 2025-01-01 00:00 UTC
        long t2 = 1735693200000L;
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
        HistoryStore.Entry pinned = new HistoryStore.Entry(1L, t1, "uh raw", "  Pinned clean note.  ", "en", true);
        HistoryStore.Entry regular = new HistoryStore.Entry(2L, t2, "raw", "普通筆記。", "zh", false);

        String md = HistoryExporter.toMarkdown(Arrays.asList(pinned, null, regular));
        assertTrue(md.startsWith("# Meedow Speak History\n"));
        assertTrue(md.contains("## ★ " + fmt.format(new Date(t1)) + " · en\n\nPinned clean note.\n"));
        assertTrue(md.contains("## " + fmt.format(new Date(t2)) + " · zh\n\n普通筆記。\n"));
        assertFalse(md.contains("## ★ " + fmt.format(new Date(t2))));
    }
}
