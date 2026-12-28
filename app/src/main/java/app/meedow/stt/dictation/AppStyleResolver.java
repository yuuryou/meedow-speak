package app.meedow.stt.dictation;

import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import app.meedow.stt.engine.LocalCleanup;

/**
 * Pure-Java per-app automatic writing style resolver using only the focused app's packageName.
 * Never reads screen contents or text from other apps.
 */
public final class AppStyleResolver {

    private static final Map<String, LocalCleanup.Style> DEFAULTS;

    static {
        Map<String, LocalCleanup.Style> map = new HashMap<>();
        // Email & workplace communication -> Professional
        map.put("com.google.android.gm", LocalCleanup.Style.PROFESSIONAL);
        map.put("com.microsoft.office.outlook", LocalCleanup.Style.PROFESSIONAL);
        map.put("com.slack", LocalCleanup.Style.PROFESSIONAL);
        map.put("com.microsoft.teams", LocalCleanup.Style.PROFESSIONAL);
        map.put("com.linkedin.android", LocalCleanup.Style.PROFESSIONAL);
        map.put("ch.protonmail.android", LocalCleanup.Style.PROFESSIONAL);
        map.put("com.fsck.k9", LocalCleanup.Style.PROFESSIONAL);
        map.put("com.yahoo.mobile.client.android.mail", LocalCleanup.Style.PROFESSIONAL);
        // Messaging & chat -> Casual
        map.put("com.whatsapp", LocalCleanup.Style.CASUAL);
        map.put("org.telegram.messenger", LocalCleanup.Style.CASUAL);
        map.put("jp.naver.line.android", LocalCleanup.Style.CASUAL);
        map.put("org.thoughtcrime.securesms", LocalCleanup.Style.CASUAL);
        map.put("com.discord", LocalCleanup.Style.CASUAL);
        map.put("com.google.android.apps.messaging", LocalCleanup.Style.CASUAL);
        map.put("com.tencent.mm", LocalCleanup.Style.CASUAL);
        map.put("com.facebook.orca", LocalCleanup.Style.CASUAL);
        // Notes & PKM -> Concise
        map.put("com.google.android.keep", LocalCleanup.Style.CONCISE);
        map.put("md.obsidian", LocalCleanup.Style.CONCISE);
        map.put("notion.id", LocalCleanup.Style.CONCISE);
        map.put("com.logseq.app", LocalCleanup.Style.CONCISE);
        map.put("com.evernote", LocalCleanup.Style.CONCISE);
        map.put("com.microsoft.office.onenote", LocalCleanup.Style.CONCISE);
        DEFAULTS = Collections.unmodifiableMap(map);
    }

    private AppStyleResolver() {
    }

    public static LocalCleanup.Style resolve(String packageName, LocalCleanup.Style fallback,
                                             boolean enabled, String customRules) {
        LocalCleanup.Style safeFallback = fallback == null ? LocalCleanup.Style.NATURAL : fallback;
        if (!enabled || packageName == null || packageName.trim().isEmpty()) {
            return safeFallback;
        }
        String key = packageName.trim().toLowerCase(Locale.ROOT);
        Map<String, LocalCleanup.Style> overrides = parseRules(customRules);
        LocalCleanup.Style custom = overrides.get(key);
        if (custom != null) return custom;
        LocalCleanup.Style preset = DEFAULTS.get(key);
        return preset != null ? preset : safeFallback;
    }

    public static Map<String, LocalCleanup.Style> parseRules(String raw) {
        if (raw == null || raw.trim().isEmpty()) return Collections.emptyMap();
        Map<String, LocalCleanup.Style> out = new HashMap<>();
        for (String line : raw.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
            String[] pair = trimmed.split("=>", 2);
            if (pair.length != 2) continue;
            String pkg = pair[0].trim().toLowerCase(Locale.ROOT);
            String styleName = pair[1].trim().toUpperCase(Locale.ROOT);
            if (pkg.isEmpty() || !pkg.contains(".")) continue;
            try {
                out.put(pkg, LocalCleanup.Style.valueOf(styleName));
            } catch (IllegalArgumentException ignored) {
                // Skip invalid style lines gracefully at runtime.
            }
        }
        return out;
    }

    /** Returns valid override count, or -1 if any non-empty line is syntactically invalid. */
    public static int countValidRules(String raw) {
        if (raw == null || raw.trim().isEmpty()) return 0;
        int count = 0;
        for (String line : raw.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
            String[] pair = trimmed.split("=>", 2);
            if (pair.length != 2) return -1;
            String pkg = pair[0].trim();
            String styleName = pair[1].trim().toUpperCase(Locale.ROOT);
            if (pkg.isEmpty() || !pkg.contains(".")) return -1;
            try {
                LocalCleanup.Style.valueOf(styleName);
                count++;
            } catch (IllegalArgumentException invalid) {
                return -1;
            }
        }
        return count;
    }
}
