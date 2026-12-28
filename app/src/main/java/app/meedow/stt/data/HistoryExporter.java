package app.meedow.stt.data;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Formats saved transcripts as clean UTF-8 Markdown for local SAF export.
 */
public final class HistoryExporter {

    private HistoryExporter() {
    }

    public static String toMarkdown(List<HistoryStore.Entry> entries) {
        StringBuilder out = new StringBuilder("# Meedow Speak History\n");
        if (entries == null || entries.isEmpty()) {
            out.append("\n_No transcripts._\n");
            return out.toString();
        }
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
        for (HistoryStore.Entry entry : entries) {
            if (entry == null) continue;
            out.append("\n## ");
            if (entry.pinned) out.append("★ ");
            out.append(format.format(new Date(entry.createdAt)));
            if (entry.language != null && !entry.language.isEmpty()) {
                out.append(" · ").append(entry.language);
            }
            out.append("\n\n");
            out.append(entry.clean == null ? "" : entry.clean.trim());
            out.append('\n');
        }
        return out.toString();
    }
}
