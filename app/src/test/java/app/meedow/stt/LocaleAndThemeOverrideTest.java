package app.meedow.stt;

import android.app.UiModeManager;

import org.junit.Test;

import java.util.Locale;

import static org.junit.Assert.assertEquals;

public class LocaleAndThemeOverrideTest {

    @Test
    public void localeMappingCoversAllUiLanguages() {
        assertEquals(Locale.TRADITIONAL_CHINESE, LocaleOverride.locale(Settings.UiLanguage.ZH));
        assertEquals(Locale.ENGLISH, LocaleOverride.locale(Settings.UiLanguage.EN));
        assertEquals(Locale.ENGLISH, LocaleOverride.locale(Settings.UiLanguage.SYSTEM));
        assertEquals("zh-TW", LocaleOverride.tag(Settings.UiLanguage.ZH));
        assertEquals("en", LocaleOverride.tag(Settings.UiLanguage.EN));
    }

    @Test
    public void nightModeMappingCoversAllThemeModesAndNull() {
        assertEquals(UiModeManager.MODE_NIGHT_YES, ThemeOverride.nightModeFor(Settings.ThemeMode.DARK));
        assertEquals(UiModeManager.MODE_NIGHT_NO, ThemeOverride.nightModeFor(Settings.ThemeMode.LIGHT));
        assertEquals(UiModeManager.MODE_NIGHT_AUTO, ThemeOverride.nightModeFor(Settings.ThemeMode.SYSTEM));
        assertEquals(UiModeManager.MODE_NIGHT_AUTO, ThemeOverride.nightModeFor(null));
    }
}
