package app.meedow.stt.data;

import android.content.Context;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;


public final class LexiconStore {

    /** Matches the engine's own cap; more entries would only slow the polish pass. */
    public static final int MAX_ENTRIES = 512;
    public static final int MAX_ENTRY_LENGTH = 64;

    private final AtomicFile file;
    private final List<String> entries = new ArrayList<>();

    public LexiconStore(Context context) {
        file = new AtomicFile(new File(context.getNoBackupFilesDir(), "lexicon-v1.json"));
        load();
    }

    /** Entries in insertion order, deduplicated. */
    public synchronized List<String> entries() {
        return new ArrayList<>(entries);
    }

    public synchronized int size() {
        return entries.size();
    }

    /**
     * Adds an entry. Returns false when the entry is blank, already present, or the
     * lexicon is full, so the UI can explain why nothing changed.
     */
    public synchronized boolean merge(List<String> words) {
        LinkedHashSet<String> merged = new LinkedHashSet<>(entries);
        for (String word : words) {
            if (word.isEmpty() || !sanitize(word).equals(word)) return false;
            merged.add(word);
        }
        if (merged.size() > MAX_ENTRIES) return false;
        List<String> before = entries();
        entries.clear();
        entries.addAll(merged);
        if (persist()) return true;
        entries.clear();
        entries.addAll(before);
        return false;
    }

    public synchronized boolean add(String raw) {
        String entry = sanitize(raw);
        if (entry.isEmpty() || entries.size() >= MAX_ENTRIES) return false;
        LinkedHashSet<String> unique = new LinkedHashSet<>(entries);
        if (!unique.add(entry)) return false;
        entries.clear();
        entries.addAll(unique);
        return persist();
    }

    /** Replaces an existing entry, keeping its position. */
    public synchronized boolean update(int index, String raw) {
        if (index < 0 || index >= entries.size()) return false;
        String entry = sanitize(raw);
        if (entry.isEmpty()) return false;
        if (entry.equals(entries.get(index))) return true;
        LinkedHashSet<String> unique = new LinkedHashSet<>(entries);
        unique.remove(entries.get(index));
        if (!unique.add(entry)) return false;
        List<String> reordered = new ArrayList<>(unique);
        entries.clear();
        entries.addAll(reordered);
        return persist();
    }

    public synchronized boolean remove(int index) {
        if (index < 0 || index >= entries.size()) return false;
        entries.remove(index);
        return persist();
    }

    /**
     * Trims, drops control characters, and caps the length. A lexicon entry is a phrase a
     * person says, so newlines and other control characters have no legitimate use and are
     * removed rather than rejected.
     */
    static String sanitize(String raw) {
        if (raw == null) return "";
        StringBuilder clean = new StringBuilder();
        for (int i = 0; i < raw.length() && clean.length() < MAX_ENTRY_LENGTH; i++) {
            char character = raw.charAt(i);
            if (Character.isISOControl(character)) {
                if (character == '\t') clean.append(' ');
                continue;
            }
            clean.append(character);
        }
        return clean.toString().trim();
    }

    private void load() {
        if (!file.getBaseFile().exists()) return;
        try (InputStream input = file.openRead()) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int count;
            while ((count = input.read(chunk)) != -1) buffer.write(chunk, 0, count);
            JSONArray array = new JSONArray(new String(buffer.toByteArray(), StandardCharsets.UTF_8));
            LinkedHashSet<String> unique = new LinkedHashSet<>();
            for (int i = 0; i < array.length() && unique.size() < MAX_ENTRIES; i++) {
                String entry = sanitize(array.optString(i, ""));
                if (!entry.isEmpty()) unique.add(entry);
            }
            entries.addAll(unique);
        } catch (IOException | JSONException | RuntimeException failure) {
            // A damaged lexicon must not brick the app. Start empty; the user can re-add.
            entries.clear();
        }
    }

    private boolean persist() {
        JSONArray array = new JSONArray();
        for (String entry : entries) array.put(entry);
        byte[] bytes = array.toString().getBytes(StandardCharsets.UTF_8);
        FileOutputStream stream = null;
        try {
            stream = file.startWrite();
            stream.write(bytes);
            stream.flush();
            file.finishWrite(stream);
            return true;
        } catch (IOException | RuntimeException failure) {
            if (stream != null) file.failWrite(stream);
            return false;
        }
    }
}
