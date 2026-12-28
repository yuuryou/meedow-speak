package app.meedow.stt.dictation;

import org.junit.Test;

import app.meedow.stt.engine.LocalCleanup;

import static org.junit.Assert.assertEquals;

public final class AppStyleResolverTest {

    @Test
    public void disabledReturnsFallback() {
        assertEquals(LocalCleanup.Style.NATURAL,
                AppStyleResolver.resolve("com.google.android.gm", LocalCleanup.Style.NATURAL, false, ""));
        assertEquals(LocalCleanup.Style.BULLETS,
                AppStyleResolver.resolve("com.whatsapp", LocalCleanup.Style.BULLETS, false,
                        "com.whatsapp => CASUAL"));
    }

    @Test
    public void appliesCuratedPresetsAndCustomOverrides() {
        assertEquals(LocalCleanup.Style.PROFESSIONAL,
                AppStyleResolver.resolve("com.google.android.gm", LocalCleanup.Style.NATURAL, true, ""));
        assertEquals(LocalCleanup.Style.CASUAL,
                AppStyleResolver.resolve("org.telegram.messenger", LocalCleanup.Style.NATURAL, true, ""));
        assertEquals(LocalCleanup.Style.CONCISE,
                AppStyleResolver.resolve("md.obsidian", LocalCleanup.Style.NATURAL, true, ""));
        assertEquals(LocalCleanup.Style.NATURAL,
                AppStyleResolver.resolve("com.example.unknown", LocalCleanup.Style.NATURAL, true, ""));

        String rules = "# comment\ncom.google.android.gm => CONCISE\ncom.example.notes => BULLETS";
        assertEquals(LocalCleanup.Style.CONCISE,
                AppStyleResolver.resolve("com.google.android.gm", LocalCleanup.Style.NATURAL, true, rules));
        assertEquals(LocalCleanup.Style.BULLETS,
                AppStyleResolver.resolve("COM.EXAMPLE.NOTES", LocalCleanup.Style.NATURAL, true, rules));
    }

    @Test
    public void validatesRuleSyntax() {
        assertEquals(0, AppStyleResolver.countValidRules(""));
        assertEquals(0, AppStyleResolver.countValidRules("# comment only\n  "));
        assertEquals(2, AppStyleResolver.countValidRules(
                "com.google.android.gm => PROFESSIONAL\nmd.obsidian => bullets"));
        assertEquals(-1, AppStyleResolver.countValidRules("badline"));
        assertEquals(-1, AppStyleResolver.countValidRules("nopackage => CONCISE"));
        assertEquals(-1, AppStyleResolver.countValidRules("com.example.app => UNKNOWN_STYLE"));
    }
}
