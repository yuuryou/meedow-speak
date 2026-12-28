package app.meedow.stt.ui;

import android.app.AlertDialog;
import android.app.StatusBarManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SearchView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.meedow.stt.DictationStats;
import app.meedow.stt.ErrorLog;
import app.meedow.stt.LocaleOverride;
import app.meedow.stt.MeedowApp;
import app.meedow.stt.R;
import app.meedow.stt.Settings;
import app.meedow.stt.ThemeOverride;
import app.meedow.stt.audio.AudioCapture;
import app.meedow.stt.audio.RecordingController;
import app.meedow.stt.bubble.BubbleAppearance;
import app.meedow.stt.data.HistoryExporter;
import app.meedow.stt.data.HistoryStore;
import app.meedow.stt.dictation.AppStyleResolver;
import app.meedow.stt.dictation.DictationService;
import app.meedow.stt.dictation.VoiceKeyboard;
import app.meedow.stt.engine.DictationRules;
import app.meedow.stt.engine.LocalCleanup;
import app.meedow.stt.engine.SpeechEngine;
import app.meedow.stt.system.QuickDictationTileService;

/**
 * Grouped, searchable Settings with Light/Dark theme, category filter chips, status overview,
 * live bubble preview stage, writing styles, Quick Settings tile helper, history retention,
 * Markdown history export, and backward-compatible JSON backup/restore.
 */
public final class SettingsActivity extends BaseActivity {

    private static final int BACKUP = 1;
    private static final int RESTORE = 2;
    private static final int EXPORT_HISTORY = 3;
    private static final int PICK_REPORT_ACCOUNT = 26;
    private static final String[] OPTIONS = {"cn", "literal", "case", "punct", "smart"};

    private static final class SearchEntry {
        final View row;
        final View card;
        final String extraKeywords;

        SearchEntry(View row, View card, String extraKeywords) {
            this.row = row;
            this.card = card;
            this.extraKeywords = extraKeywords == null ? "" : extraKeywords.toLowerCase(Locale.ROOT);
        }
    }

    private Settings settings;
    private ExecutorService ioExecutor;
    private Switch continuousListeningSwitch;
    private SearchView searchView;
    private ScrollView scrollView;
    private View overviewCard;
    private TextView searchSummary;
    private View noResultsCard;
    private View diagPanel;
    private boolean diagExpanded;
    private boolean voiceprintEnrolled;

    private int activeChipId = R.id.chip_all;
    private String currentQuery = "";
    private final List<SearchEntry> searchEntries = new ArrayList<>();
    private final List<View> cards = new ArrayList<>();
    private final Map<Integer, View> chipToCard = new HashMap<>();

    @Override
    protected boolean usesLightHeader() {
        return true;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        settings = Settings.get(this);
        ioExecutor = Executors.newSingleThreadExecutor();
        scrollView = findViewById(R.id.pref_scroll);
        overviewCard = findViewById(R.id.overview_card);
        searchSummary = findViewById(R.id.search_summary);
        noResultsCard = findViewById(R.id.no_results_card);
        diagPanel = findViewById(R.id.diag_panel);

        findViewById(R.id.pref_back).setOnClickListener(v -> finish());
        findViewById(R.id.clear_search_button).setOnClickListener(v -> {
            if (searchView != null) {
                searchView.setQuery("", false);
                searchView.setIconified(true);
            }
            currentQuery = "";
            applyFilter();
        });

        setupCardsAndSearch();
        bindChips();
        bindSearch();
        bindOverview();
        bindDictationCard();
        bindBubbleCard();
        bindTextCard();
        bindSystemCard();
        bindPrivacyCard();
        bindEngineCard();
        bindAppCard();
        bindVersionFooter();

        applyFilter();
    }

    @Override
    protected void onDestroy() {
        if (ioExecutor != null) ioExecutor.shutdownNow();
        super.onDestroy();
    }

    private void setupCardsAndSearch() {
        View speech = findViewById(R.id.group_speech);
        View bubble = findViewById(R.id.group_bubble);
        View text = findViewById(R.id.group_text);
        View system = findViewById(R.id.group_system);
        View priv = findViewById(R.id.group_private_section);
        View engine = findViewById(R.id.group_engine);
        View app = findViewById(R.id.group_app);

        cards.add(speech);
        cards.add(bubble);
        cards.add(text);
        cards.add(system);
        cards.add(priv);
        cards.add(engine);
        cards.add(app);

        chipToCard.put(R.id.chip_speech, speech);
        chipToCard.put(R.id.chip_bubble, bubble);
        chipToCard.put(R.id.chip_text, text);
        chipToCard.put(R.id.chip_system, system);
        chipToCard.put(R.id.chip_private, priv);
        chipToCard.put(R.id.chip_engine, engine);
        chipToCard.put(R.id.chip_app, app);

        registerSearch(R.id.row_dictation_lang, speech, "language english mandarin auto bilingual");
        registerSearch(R.id.row_script, speech, "traditional simplified chinese tw cn 繁 簡");
        registerSearch(R.id.row_continuous, speech, "hands free automatic continuous");
        registerSearch(R.id.row_haptics, speech, "vibration vibrate haptic feedback");
        registerSearch(R.id.row_sounds, speech, "tone beep chime audio cue sound");
        registerSearch(R.id.row_mic_pref, speech, "microphone routing bluetooth wired headset built in phone");
        registerSearch(R.id.row_media_ducking, speech, "music podcast audio focus duck pause mute");

        registerSearch(R.id.row_bubble_size, bubble, "size dp scale floating mic");
        registerSearch(R.id.row_bubble_alpha, bubble, "opacity transparency alpha");
        registerSearch(R.id.row_bubble_idle, bubble, "shrink collapse dot auto idle timer");

        registerSearch(R.id.row_literal, text, "raw verbatim skip format");
        registerSearch(R.id.row_cleanup, text, "qwen ai proofread llm download model");
        registerSearch(R.id.row_writing_style, text, "tone style concise professional casual bullets");
        registerSearch(R.id.row_app_style_toggle, text, "per app package auto style email chat notes");
        registerSearch(R.id.row_app_style_rules, text, "per app custom package style rules override");
        registerSearch(R.id.row_smart, text, "email units paragraph bullet line");
        registerSearch(R.id.row_case, text, "uppercase lowercase capitalization");
        registerSearch(R.id.row_punct, text, "punctuation period comma");
        registerSearch(R.id.row_emoji, text, "emoji tone");
        registerSearch(R.id.row_lexicon, text, "dictionary vocabulary names words phonetic biasing");
        registerSearch(R.id.row_rules, text, "snippets replacements corrections");

        registerSearch(R.id.row_qs_tile, system, "quick settings tile notification shade");
        registerSearch(R.id.row_auto_copy, system, "clipboard auto copy quick dictate");
        registerSearch(R.id.row_process_text, system, "select text rewrite translate menu");
        registerSearch(R.id.row_share_audio, system, "share audio file mp3 m4a wav transcribe");
        registerSearch(R.id.row_voice_kb, system, "ime keyboard input method");
        registerSearch(R.id.row_recognition_service, system, "recognition service voice input default assistant speech intent");
        registerSearch(R.id.row_tools, system, "live reading audio transcribe tools srt vtt markdown json");

        registerSearch(R.id.row_private, priv, "incognito private history");
        registerSearch(R.id.row_voiceprint_gate, priv, "voice verification speaker gate");
        registerSearch(R.id.row_voiceprint_enroll, priv, "enroll record voiceprint");
        registerSearch(R.id.row_retry, priv, "memory re-decode retry audio");
        registerSearch(R.id.row_retention, priv, "auto delete retention days expire cleanup");
        registerSearch(R.id.row_export_history, priv, "export markdown history backup");
        registerSearch(R.id.row_clear_unpinned, priv, "delete clear history unpinned");
        registerSearch(R.id.row_export_settings, priv, "export json settings backup");
        registerSearch(R.id.row_import_settings, priv, "import restore json settings");

        registerSearch(R.id.row_model, engine, "whisper turbo model");
        registerSearch(R.id.row_provider, engine, "provider runtime cpu npu hexagon qnn");
        registerSearch(R.id.row_backend, engine, "acceleration npu hexagon performance cpu");
        registerSearch(R.id.row_vad_engine, engine, "vad silero ten-vad 16ms endpoint pause");
        registerSearch(R.id.row_denoiser, engine, "denoise noise reduction gtcrn dpdfnet enhancement");
        registerSearch(R.id.row_diag_toggle, engine, "diagnostics latency thermal route ms");

        registerSearch(R.id.row_theme, app, "dark light theme appearance night");
        registerSearch(R.id.row_ui_lang, app, "app interface language english chinese");
        registerSearch(R.id.row_setup, app, "permissions accessibility overlay mic battery");
        registerSearch(R.id.row_errors, app, "error log crash diagnostics email");
        registerSearch(R.id.row_licenses, app, "open source licenses notice");
    }

    private void registerSearch(int rowId, View card, String keywords) {
        View row = findViewById(rowId);
        if (row != null && card != null) {
            searchEntries.add(new SearchEntry(row, card, keywords));
        }
    }

    private void bindChips() {
        int[] chipIds = {
                R.id.chip_all, R.id.chip_speech, R.id.chip_bubble, R.id.chip_text,
                R.id.chip_system, R.id.chip_private, R.id.chip_engine, R.id.chip_app
        };
        for (int id : chipIds) {
            View chip = findViewById(id);
            chip.setOnClickListener(v -> {
                activeChipId = id;
                updateChipSelection();
                applyFilter();
                scrollView.scrollTo(0, 0);
            });
        }
        updateChipSelection();
    }

    private void updateChipSelection() {
        int[] chipIds = {
                R.id.chip_all, R.id.chip_speech, R.id.chip_bubble, R.id.chip_text,
                R.id.chip_system, R.id.chip_private, R.id.chip_engine, R.id.chip_app
        };
        for (int id : chipIds) {
            findViewById(id).setSelected(id == activeChipId);
        }
    }

    private void bindSearch() {
        searchView = findViewById(R.id.pref_search);
        View title = findViewById(R.id.pref_title);
        searchView.setOnSearchClickListener(v -> title.setVisibility(View.GONE));
        searchView.setOnCloseListener(() -> {
            title.setVisibility(View.VISIBLE);
            currentQuery = "";
            applyFilter();
            return false;
        });
        searchView.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
            public boolean onQueryTextSubmit(String term) {
                searchView.clearFocus();
                return true;
            }
            public boolean onQueryTextChange(String term) {
                currentQuery = term == null ? "" : term.trim().toLowerCase(Locale.ROOT);
                applyFilter();
                scrollView.scrollTo(0, 0);
                return true;
            }
        });
    }

    private void applyFilter() {
        boolean searching = !currentQuery.isEmpty();
        View chipBar = findViewById(R.id.pref_chips_scroll);
        chipBar.setVisibility(searching ? View.GONE : View.VISIBLE);
        overviewCard.setVisibility(!searching && activeChipId == R.id.chip_all ? View.VISIBLE : View.GONE);

        if (!searching) {
            searchSummary.setVisibility(View.GONE);
            noResultsCard.setVisibility(View.GONE);
            for (SearchEntry entry : searchEntries) {
                entry.row.setVisibility(View.VISIBLE);
            }
            View selectedCard = chipToCard.get(activeChipId);
            for (View card : cards) {
                card.setVisibility(selectedCard == null || card == selectedCard ? View.VISIBLE : View.GONE);
            }
            updateAvailability();
            return;
        }

        Map<View, Boolean> cardHasMatch = new HashMap<>();
        int matchedRows = 0;
        for (SearchEntry entry : searchEntries) {
            boolean match = entry.extraKeywords.contains(currentQuery) || matches(entry.row, currentQuery);
            entry.row.setVisibility(match ? View.VISIBLE : View.GONE);
            if (match) {
                matchedRows++;
                cardHasMatch.put(entry.card, Boolean.TRUE);
                if (entry.row.getId() == R.id.row_diag_toggle && !diagExpanded) {
                    diagPanel.setVisibility(View.VISIBLE);
                    ((TextView) findViewById(R.id.diag_expand_label)).setText(R.string.action_hide);
                }
            }
        }
        for (View card : cards) {
            card.setVisibility(Boolean.TRUE.equals(cardHasMatch.get(card)) ? View.VISIBLE : View.GONE);
        }
        if (matchedRows == 0) {
            searchSummary.setVisibility(View.GONE);
            noResultsCard.setVisibility(View.VISIBLE);
        } else {
            noResultsCard.setVisibility(View.GONE);
            searchSummary.setText(getString(R.string.search_match_count, matchedRows));
            searchSummary.setVisibility(View.VISIBLE);
        }
    }

    private boolean matches(View view, String query) {
        if (view instanceof TextView) {
            return ((TextView) view).getText().toString().toLowerCase(Locale.ROOT).contains(query);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (matches(group.getChildAt(i), query)) return true;
            }
        }
        return false;
    }

    private void bindOverview() {
        findViewById(R.id.overview_permissions).setOnClickListener(v ->
                startActivity(new Intent(this, SetupActivity.class)
                        .putExtra(SetupActivity.EXTRA_SHOW_DICTATION_ACCESS, true)));
        findViewById(R.id.overview_stats).setOnClickListener(v -> showStatsDialog());
    }

    private void bindDictationCard() {
        RadioGroup dictationLanguage = findViewById(R.id.dictation_language_group);
        dictationLanguage.setSaveFromParentEnabled(false);
        switch (settings.dictationLanguage()) {
            case EN: dictationLanguage.check(R.id.dictation_language_en); break;
            case ZH_TW: dictationLanguage.check(R.id.dictation_language_zh); break;
            default: dictationLanguage.check(R.id.dictation_language_auto); break;
        }
        dictationLanguage.setOnCheckedChangeListener((group, checkedId) -> {
            if (checkedId == R.id.dictation_language_en) {
                settings.setDictationLanguage(SpeechEngine.Language.EN);
            } else if (checkedId == R.id.dictation_language_zh) {
                settings.setDictationLanguage(SpeechEngine.Language.ZH_TW);
            } else {
                settings.setDictationLanguage(SpeechEngine.Language.AUTO);
            }
            updateAvailability();
            updateBubblePreview();
            MeedowApp.of(this).controller().prepare();
        });

        RadioGroup script = findViewById(R.id.script_group);
        script.setSaveFromParentEnabled(false);
        script.check(settings.flag("cn") ? R.id.script_cn : R.id.script_tw);
        script.setOnCheckedChangeListener((group, id) -> {
            settings.flag("cn", id == R.id.script_cn);
            updateBubblePreview();
        });

        continuousListeningSwitch = findViewById(R.id.continuous_listening_switch);
        bindSwitchRow(R.id.row_continuous, continuousListeningSwitch,
                settings.continuousListening(), settings::setContinuousListening);

        Switch haptics = findViewById(R.id.haptics_switch);
        bindSwitchRow(R.id.row_haptics, haptics,
                settings.hapticFeedback(), settings::setHapticFeedback);

        Switch sounds = findViewById(R.id.sound_cues_switch);
        bindSwitchRow(R.id.row_sounds, sounds,
                settings.soundCues(), settings::setSoundCues);

        findViewById(R.id.row_mic_pref).setOnClickListener(v -> showMicDialog());
        updateMicLabel();
        findViewById(R.id.row_media_ducking).setOnClickListener(v -> showDuckingDialog());
        updateDuckingLabel();
    }

    private void showMicDialog() {
        AudioCapture.MicPreference[] modes = AudioCapture.MicPreference.values();
        CharSequence[] labels = {
                getString(R.string.mic_auto),
                getString(R.string.mic_built_in),
                getString(R.string.mic_bluetooth),
                getString(R.string.mic_wired)
        };
        int checked = settings.micPreference().ordinal();
        new AlertDialog.Builder(this)
                .setTitle(R.string.pref_mic_title)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    settings.setMicPreference(modes[which]);
                    updateMicLabel();
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void updateMicLabel() {
        int res;
        switch (settings.micPreference()) {
            case BUILT_IN: res = R.string.mic_built_in; break;
            case BLUETOOTH: res = R.string.mic_bluetooth; break;
            case WIRED: res = R.string.mic_wired; break;
            case AUTO:
            default: res = R.string.mic_auto; break;
        }
        ((TextView) findViewById(R.id.mic_pref_value)).setText(res);
    }

    private void showDuckingDialog() {
        AudioCapture.MediaDucking[] modes = AudioCapture.MediaDucking.values();
        CharSequence[] labels = {
                getString(R.string.ducking_off),
                getString(R.string.ducking_duck),
                getString(R.string.ducking_pause)
        };
        int checked = settings.mediaDucking().ordinal();
        new AlertDialog.Builder(this)
                .setTitle(R.string.pref_ducking_title)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    settings.setMediaDucking(modes[which]);
                    updateDuckingLabel();
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void updateDuckingLabel() {
        int res;
        switch (settings.mediaDucking()) {
            case DUCK: res = R.string.ducking_duck; break;
            case PAUSE: res = R.string.ducking_pause; break;
            case OFF:
            default: res = R.string.ducking_off; break;
        }
        ((TextView) findViewById(R.id.media_ducking_value)).setText(res);
    }

    private void bindBubbleCard() {
        findViewById(R.id.bubble_reset_button).setOnClickListener(v -> {
            settings.resetBubbleDefaults();
            syncBubbleSliders();
            updateBubblePreview();
            updateIdleLabel();
            Toast.makeText(this, R.string.bubble_reset_done, Toast.LENGTH_SHORT).show();
        });
        bindBubbleSize();
        bindBubbleOpacity();
        findViewById(R.id.row_bubble_idle).setOnClickListener(v -> showIdleDialog());
        updateIdleLabel();
        updateBubblePreview();
    }

    private void syncBubbleSliders() {
        SeekBar size = findViewById(R.id.bubble_size_seek);
        int dp = settings.bubbleSizeDp();
        size.setProgress(dp - BubbleAppearance.MIN_SIZE_DP);
        ((TextView) findViewById(R.id.bubble_size_value))
                .setText(getString(R.string.settings_bubble_size_value, dp));

        SeekBar alpha = findViewById(R.id.bubble_alpha_seek);
        int pct = settings.bubbleAlphaPercent();
        alpha.setProgress(pct - BubbleAppearance.MIN_ALPHA_PERCENT);
        ((TextView) findViewById(R.id.bubble_alpha_value))
                .setText(getString(R.string.settings_bubble_alpha_value, pct));
    }

    private void bindBubbleSize() {
        SeekBar seek = findViewById(R.id.bubble_size_seek);
        TextView value = findViewById(R.id.bubble_size_value);
        seek.setSaveFromParentEnabled(false);
        seek.setMax(BubbleAppearance.MAX_SIZE_DP - BubbleAppearance.MIN_SIZE_DP);
        int saved = settings.bubbleSizeDp();
        seek.setProgress(saved - BubbleAppearance.MIN_SIZE_DP);
        value.setText(getString(R.string.settings_bubble_size_value, saved));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser) return;
                int dp = BubbleAppearance.MIN_SIZE_DP + progress;
                settings.setBubbleSizeDp(dp);
                value.setText(getString(R.string.settings_bubble_size_value, dp));
                updateBubblePreview();
            }
            public void onStartTrackingTouch(SeekBar bar) { }
            public void onStopTrackingTouch(SeekBar bar) { }
        });
    }

    private void bindBubbleOpacity() {
        SeekBar seek = findViewById(R.id.bubble_alpha_seek);
        TextView value = findViewById(R.id.bubble_alpha_value);
        seek.setSaveFromParentEnabled(false);
        seek.setMax(BubbleAppearance.MAX_ALPHA_PERCENT - BubbleAppearance.MIN_ALPHA_PERCENT);
        int saved = settings.bubbleAlphaPercent();
        seek.setProgress(saved - BubbleAppearance.MIN_ALPHA_PERCENT);
        value.setText(getString(R.string.settings_bubble_alpha_value, saved));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser) return;
                int percent = BubbleAppearance.MIN_ALPHA_PERCENT + progress;
                settings.setBubbleAlphaPercent(percent);
                value.setText(getString(R.string.settings_bubble_alpha_value, percent));
                updateBubblePreview();
            }
            public void onStartTrackingTouch(SeekBar bar) { }
            public void onStopTrackingTouch(SeekBar bar) { }
        });
    }

    private void updateBubblePreview() {
        ImageView preview = findViewById(R.id.bubble_appearance_preview);
        int size = Math.round(settings.bubbleSizeDp() * getResources().getDisplayMetrics().density);
        ViewGroup.LayoutParams layout = preview.getLayoutParams();
        layout.width = size;
        layout.height = size;
        preview.setLayoutParams(layout);
        preview.setAlpha(settings.bubbleAlpha());

        TextView badge = findViewById(R.id.bubble_script_preview);
        badge.setText(settings.flag("cn") ? "簡" : "繁");
        badge.setAlpha(settings.bubbleAlpha());
        badge.setVisibility(settings.dictationLanguage() == SpeechEngine.Language.EN
                ? View.GONE : View.VISIBLE);
    }

    private void showIdleDialog() {
        int[] values = {0, 3, 5, 10};
        CharSequence[] labels = {
                getString(R.string.idle_never),
                getString(R.string.idle_seconds_fmt, 3),
                getString(R.string.idle_seconds_fmt, 5),
                getString(R.string.idle_seconds_fmt, 10)
        };
        int current = settings.bubbleIdleSeconds();
        int checked = 2;
        for (int i = 0; i < values.length; i++) if (values[i] == current) checked = i;
        new AlertDialog.Builder(this)
                .setTitle(R.string.pref_idle_title)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    settings.setBubbleIdleSeconds(values[which]);
                    updateIdleLabel();
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void updateIdleLabel() {
        int seconds = settings.bubbleIdleSeconds();
        ((TextView) findViewById(R.id.bubble_idle_value)).setText(seconds == 0
                ? getString(R.string.idle_never)
                : getString(R.string.idle_seconds_fmt, seconds));
    }

    private void bindTextCard() {
        bindFlagRow(R.id.row_literal, R.id.literal_switch, "literal");

        Switch cleanup = findViewById(R.id.cleanup_switch);
        bindSwitchRow(R.id.row_cleanup_toggle, cleanup, !settings.flag("disable_cleanup"), on -> {
            settings.flag("disable_cleanup", !on);
            if (on) MeedowApp.of(this).controller().prepareCleanup();
            cleanupStatus.run();
        });
        findViewById(R.id.cleanup_retry).setOnClickListener(v -> {
            MeedowApp.of(this).controller().prepareCleanup();
            cleanupStatus.run();
        });

        findViewById(R.id.row_writing_style).setOnClickListener(v -> showStyleDialog());
        updateStyleLabel();

        Switch appStyle = findViewById(R.id.app_style_switch);
        bindSwitchRow(R.id.row_app_style_toggle, appStyle, settings.appStyleEnabled(), checked -> {
            settings.setAppStyleEnabled(checked);
            updateLiveCounts();
        });
        findViewById(R.id.row_app_style_rules).setOnClickListener(v -> editAppStyleRules());

        bindFlagRow(R.id.row_smart, R.id.smart_switch, "smart");
        bindFlagRow(R.id.row_case, R.id.case_switch, "case");
        bindFlagRow(R.id.row_punct, R.id.punct_switch, "punct");

        Switch autoEmoji = findViewById(R.id.auto_emoji_switch);
        bindSwitchRow(R.id.row_emoji, autoEmoji, settings.autoEmoji(), checked -> {
            settings.setAutoEmoji(checked);
            MeedowApp.of(this).controller().prepare();
        });

        findViewById(R.id.row_lexicon).setOnClickListener(
                v -> startActivity(new Intent(this, LexiconActivity.class)));
        findViewById(R.id.row_rules).setOnClickListener(v -> editRules());
    }

    private void showStyleDialog() {
        LocalCleanup.Style[] styles = LocalCleanup.Style.values();
        CharSequence[] labels = {
                getString(R.string.style_natural_desc),
                getString(R.string.style_concise_desc),
                getString(R.string.style_professional_desc),
                getString(R.string.style_casual_desc),
                getString(R.string.style_bullets_desc)
        };
        int checked = settings.writingStyle().ordinal();
        new AlertDialog.Builder(this)
                .setTitle(R.string.pref_style_title)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    settings.setWritingStyle(styles[which]);
                    updateStyleLabel();
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void updateStyleLabel() {
        int res;
        switch (settings.writingStyle()) {
            case CONCISE: res = R.string.style_concise; break;
            case PROFESSIONAL: res = R.string.style_professional; break;
            case CASUAL: res = R.string.style_casual; break;
            case BULLETS: res = R.string.style_bullets; break;
            case NATURAL:
            default: res = R.string.style_natural; break;
        }
        ((TextView) findViewById(R.id.writing_style_value)).setText(res);
    }

    private void editAppStyleRules() {
        EditText editor = new EditText(this);
        editor.setText(settings.appStyleRules());
        editor.setHint(R.string.pref_app_style_rules_example);
        editor.setMinLines(4);
        editor.setMaxLines(10);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.pref_app_style_rules_title)
                .setMessage(R.string.pref_app_style_rules_hint)
                .setView(editor)
                .setNeutralButton(R.string.rules_add_example, null)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.save24, null)
                .show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            String existing = editor.getText().toString().trim();
            String example = getString(R.string.pref_app_style_rules_example);
            editor.setText(existing.isEmpty() ? example : existing + "\n" + example);
            editor.setSelection(editor.getText().length());
        });
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String raw = editor.getText().toString();
            if (AppStyleResolver.countValidRules(raw) < 0) {
                editor.setError(getString(R.string.pref_app_style_rules_hint));
                return;
            }
            settings.setAppStyleRules(raw);
            updateLiveCounts();
            dialog.dismiss();
        });
    }

    private void bindSystemCard() {
        findViewById(R.id.row_qs_tile).setOnClickListener(v -> requestQuickTile());
        Switch autoCopy = findViewById(R.id.auto_copy_switch);
        bindSwitchRow(R.id.row_auto_copy, autoCopy,
                settings.autoCopyQuickCapture(), settings::setAutoCopyQuickCapture);
        findViewById(R.id.row_voice_kb).setOnClickListener(v -> {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS));
            } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
                error();
            }
        });
        findViewById(R.id.row_recognition_service).setOnClickListener(v -> {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS));
            } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));
                } catch (android.content.ActivityNotFoundException | SecurityException fallback) {
                    error();
                }
            }
        });
        findViewById(R.id.row_tools).setOnClickListener(v -> startActivity(
                new Intent(this, ToolsActivity.class).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)));
    }

    private void requestQuickTile() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            StatusBarManager manager = getSystemService(StatusBarManager.class);
            if (manager != null) {
                manager.requestAddTileService(
                        new ComponentName(this, QuickDictationTileService.class),
                        getString(R.string.tile_dictate),
                        Icon.createWithResource(this, R.drawable.ic_qs_mic),
                        getMainExecutor(),
                        result -> {
                            int msg = result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED
                                    ? R.string.tile_added
                                    : result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED
                                    ? R.string.tile_already_added
                                    : R.string.tile_add_manual;
                            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
                        });
                return;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.pref_tile_title)
                .setMessage(R.string.tile_add_manual)
                .setPositiveButton(R.string.action_ok, null)
                .show();
    }

    private void bindPrivacyCard() {
        bindFlagRow(R.id.row_private, R.id.private_switch, "private");
        Switch voiceprint = findViewById(R.id.voiceprint_switch);
        bindSwitchRow(R.id.row_voiceprint_gate, voiceprint, settings.voiceprintEnabled(), checked -> {
            settings.setVoiceprintEnabled(checked);
            if (checked) MeedowApp.of(this).controller().forgetAudio();
            updateAvailability();
        });
        findViewById(R.id.row_voiceprint_enroll).setOnClickListener(
                v -> startActivity(new Intent(this, EnrollmentActivity.class)));
        bindFlagRow(R.id.row_retry, R.id.retry_switch, "retry");
        findViewById(R.id.row_retention).setOnClickListener(v -> showRetentionDialog());
        updateRetentionLabel();
        findViewById(R.id.row_export_history).setOnClickListener(v -> startExportHistory());
        findViewById(R.id.row_clear_unpinned).setOnClickListener(v -> confirmClearUnpinned());
        findViewById(R.id.row_export_settings).setOnClickListener(v -> transfer(BACKUP));
        findViewById(R.id.row_import_settings).setOnClickListener(v -> transfer(RESTORE));
    }

    private void showRetentionDialog() {
        int[] days = {0, 7, 30, 90};
        CharSequence[] labels = {
                getString(R.string.retention_never),
                getString(R.string.retention_days_fmt, 7),
                getString(R.string.retention_days_fmt, 30),
                getString(R.string.retention_days_fmt, 90)
        };
        int current = settings.historyRetentionDays();
        int checked = 0;
        for (int i = 0; i < days.length; i++) if (days[i] == current) checked = i;
        new AlertDialog.Builder(this)
                .setTitle(R.string.pref_retention_title)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    int selected = days[which];
                    settings.setHistoryRetentionDays(selected);
                    updateRetentionLabel();
                    if (selected > 0) {
                        HistoryStore store = MeedowApp.of(this).history();
                        ioExecutor.execute(() -> {
                            try { store.pruneOlderThanDays(selected); }
                            catch (RuntimeException ignored) { }
                        });
                    }
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void updateRetentionLabel() {
        int days = settings.historyRetentionDays();
        ((TextView) findViewById(R.id.retention_value)).setText(days == 0
                ? getString(R.string.retention_never)
                : getString(R.string.retention_days_fmt, days));
    }

    private void startExportHistory() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                .setType("text/markdown")
                .putExtra(Intent.EXTRA_TITLE, "Meedow-History.md");
        try {
            startActivityForResult(intent, EXPORT_HISTORY);
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            error();
        }
    }

    private void confirmClearUnpinned() {
        HistoryStore store = MeedowApp.of(this).history();
        ioExecutor.execute(() -> {
            int total = store.count();
            int pinned = store.pinnedCount();
            int removable = Math.max(0, total - pinned);
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                if (removable == 0) {
                    Toast.makeText(this, R.string.history_nothing_clear, Toast.LENGTH_SHORT).show();
                    return;
                }
                new AlertDialog.Builder(this)
                        .setTitle(R.string.pref_clear_history_title)
                        .setMessage(getString(R.string.history_clear_confirm, removable, pinned))
                        .setNegativeButton(R.string.action_cancel, null)
                        .setPositiveButton(R.string.action_delete, (d, i) -> ioExecutor.execute(() -> {
                            int deleted = store.deleteUnpinned();
                            runOnUiThread(() -> {
                                if (isDestroyed() || isFinishing()) return;
                                Toast.makeText(this,
                                        getString(R.string.history_cleared_fmt, deleted),
                                        Toast.LENGTH_SHORT).show();
                            });
                        }))
                        .show();
            });
        });
    }

    private void bindEngineCard() {
        RadioGroup backend = findViewById(R.id.backend_group);
        if (SpeechEngine.supportsHexagon()) {
            backend.setSaveFromParentEnabled(false);
            findViewById(R.id.cpu_hint).setVisibility(View.GONE);
            switch (settings.backend()) {
                case CPU: backend.check(R.id.backend_cpu); break;
                case PERFORMANCE: backend.check(R.id.backend_performance); break;
                default: backend.check(R.id.backend_auto); break;
            }
            backend.setOnCheckedChangeListener((group, id) -> {
                settings.setBackend(id == R.id.backend_cpu ? SpeechEngine.Backend.CPU
                        : id == R.id.backend_performance ? SpeechEngine.Backend.PERFORMANCE
                        : SpeechEngine.Backend.AUTO);
                MeedowApp.of(this).controller().prepare();
            });
        } else {
            backend.setVisibility(View.GONE);
        }

        findViewById(R.id.row_vad_engine).setOnClickListener(v -> showVadDialog());
        updateVadLabel();
        findViewById(R.id.row_denoiser).setOnClickListener(v -> showDenoiserDialog());
        updateDenoiserLabel();

        findViewById(R.id.row_diag_toggle).setOnClickListener(v -> {
            diagExpanded = !diagExpanded;
            diagPanel.setVisibility(diagExpanded ? View.VISIBLE : View.GONE);
            ((TextView) findViewById(R.id.diag_expand_label)).setText(
                    diagExpanded ? R.string.action_hide : R.string.action_show);
        });
    }

    private void showVadDialog() {
        SpeechEngine.VadEngine[] engines = SpeechEngine.VadEngine.values();
        CharSequence[] labels = {
                getString(R.string.vad_silero),
                getString(R.string.vad_ten)
        };
        int checked = settings.vadEngine().ordinal();
        new AlertDialog.Builder(this)
                .setTitle(R.string.pref_vad_title)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    settings.setVadEngine(engines[which]);
                    updateVadLabel();
                    MeedowApp.of(this).controller().prepare();
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void updateVadLabel() {
        ((TextView) findViewById(R.id.vad_engine_value)).setText(
                settings.vadEngine() == SpeechEngine.VadEngine.TEN
                        ? R.string.vad_ten : R.string.vad_silero);
    }

    private void showDenoiserDialog() {
        SpeechEngine.Denoiser[] modes = SpeechEngine.Denoiser.values();
        CharSequence[] labels = {
                getString(R.string.denoiser_off),
                getString(R.string.denoiser_gtcrn),
                getString(R.string.denoiser_dpdfnet)
        };
        int checked = settings.denoiser().ordinal();
        new AlertDialog.Builder(this)
                .setTitle(R.string.pref_denoiser_title)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    settings.setDenoiser(modes[which]);
                    updateDenoiserLabel();
                    MeedowApp.of(this).controller().prepare();
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void updateDenoiserLabel() {
        int res;
        switch (settings.denoiser()) {
            case GTCRN: res = R.string.denoiser_gtcrn; break;
            case DPDFNET: res = R.string.denoiser_dpdfnet; break;
            case OFF:
            default: res = R.string.denoiser_off; break;
        }
        ((TextView) findViewById(R.id.denoiser_value)).setText(res);
    }

    private void bindAppCard() {
        RadioGroup themeGroup = findViewById(R.id.theme_group);
        themeGroup.setSaveFromParentEnabled(false);
        switch (settings.themeMode()) {
            case LIGHT: themeGroup.check(R.id.theme_light); break;
            case DARK: themeGroup.check(R.id.theme_dark); break;
            default: themeGroup.check(R.id.theme_system); break;
        }
        themeGroup.setOnCheckedChangeListener((group, checkedId) -> {
            Settings.ThemeMode next = checkedId == R.id.theme_light ? Settings.ThemeMode.LIGHT
                    : checkedId == R.id.theme_dark ? Settings.ThemeMode.DARK
                    : Settings.ThemeMode.SYSTEM;
            if (next == settings.themeMode()) return;
            settings.setThemeMode(next);
            ThemeOverride.apply(this);
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                recreate();
            }
        });

        RadioGroup uiLanguage = findViewById(R.id.ui_language_group);
        uiLanguage.setSaveFromParentEnabled(false);
        switch (settings.uiLanguage()) {
            case EN: uiLanguage.check(R.id.ui_language_en); break;
            case ZH: uiLanguage.check(R.id.ui_language_zh); break;
            default: uiLanguage.check(R.id.ui_language_system); break;
        }
        uiLanguage.setOnCheckedChangeListener((group, checkedId) -> {
            if (checkedId == R.id.ui_language_en) settings.setUiLanguage(Settings.UiLanguage.EN);
            else if (checkedId == R.id.ui_language_zh) settings.setUiLanguage(Settings.UiLanguage.ZH);
            else settings.setUiLanguage(Settings.UiLanguage.SYSTEM);
            LocaleOverride.apply(this);
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                recreate();
            }
        });

        findViewById(R.id.row_setup).setOnClickListener(
                v -> startActivity(new Intent(this, SetupActivity.class)
                        .putExtra(SetupActivity.EXTRA_SHOW_DICTATION_ACCESS, true)));
        findViewById(R.id.row_errors).setOnClickListener(v -> showErrorLogDialog());
        findViewById(R.id.row_licenses).setOnClickListener(
                v -> startActivity(new Intent(this, LicensesActivity.class)));
    }

    private void showErrorLogDialog() {
        String body = ErrorLog.report(this);
        new AlertDialog.Builder(this)
                .setTitle(R.string.errors26)
                .setMessage(body)
                .setNeutralButton(R.string.clear26, (d, i) -> {
                    ErrorLog.clear(this);
                    updateLiveCounts();
                })
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.email26, (d, i) -> {
                    String to = getSharedPreferences("diagnostic_events", MODE_PRIVATE)
                            .getString("recipient", "");
                    if (!to.isEmpty()) {
                        composeReport(to, body);
                        return;
                    }
                    try {
                        startActivityForResult(android.accounts.AccountManager.newChooseAccountIntent(
                                null, null, new String[]{"com.google"}, null, null, null, null),
                                PICK_REPORT_ACCOUNT);
                    } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
                        composeReport("", body);
                    }
                })
                .show();
    }

    private void bindVersionFooter() {
        String versionName = "?";
        long versionCode = 0;
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            versionName = info.versionName;
            versionCode = info.getLongVersionCode();
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) { }
        ((TextView) findViewById(R.id.app_version_footer))
                .setText(getString(R.string.version_footer, versionName, versionCode));
    }

    private interface BoolConsumer { void accept(boolean value); }

    private void bindSwitchRow(int rowId, Switch toggle, boolean initial, BoolConsumer onChange) {
        toggle.setSaveFromParentEnabled(false);
        toggle.setChecked(initial);
        toggle.setOnCheckedChangeListener((view, checked) -> onChange.accept(checked));
        View row = findViewById(rowId);
        row.setOnClickListener(v -> {
            if (toggle.isEnabled()) toggle.setChecked(!toggle.isChecked());
        });
    }

    private void bindFlagRow(int rowId, int switchId, String key) {
        Switch control = findViewById(switchId);
        bindSwitchRow(rowId, control, settings.flag(key), checked -> {
            settings.flag(key, checked);
            if ("private".equals(key) && checked || "retry".equals(key) && !checked) {
                MeedowApp.of(this).controller().forgetAudio();
            }
            updateAvailability();
        });
    }

    private void available(int id, boolean enabled) {
        View view = findViewById(id);
        view.setEnabled(enabled);
        view.setAlpha(enabled ? 1f : .52f);
    }

    private void updateAvailability() {
        boolean mandarin = settings.dictationLanguage() != SpeechEngine.Language.EN;
        available(R.id.script_tw, mandarin);
        available(R.id.script_cn, mandarin);
        available(R.id.row_retry, !settings.flag("private") && !settings.voiceprintEnabled());
        available(R.id.retry_switch, !settings.flag("private") && !settings.voiceprintEnabled());

        boolean literal = settings.flag("literal");
        findViewById(R.id.literal_banner).setVisibility(literal ? View.VISIBLE : View.GONE);
        for (int id : new int[]{
                R.id.row_cleanup_toggle, R.id.cleanup_switch,
                R.id.row_writing_style, R.id.row_app_style_toggle, R.id.app_style_switch,
                R.id.row_app_style_rules, R.id.row_smart, R.id.smart_switch,
                R.id.row_case, R.id.case_switch, R.id.row_punct, R.id.punct_switch,
                R.id.row_emoji, R.id.auto_emoji_switch}) {
            available(id, !literal);
        }
    }

    private final RecordingController.Listener engineListener = new RecordingController.Listener() {
        @Override public void onState(RecordingController.State state) { if (!isDestroyed() && !isFinishing()) updateProviderStatus(); }
        @Override public void onProgress(int percent, String fileName) { if (!isDestroyed() && !isFinishing()) updateProviderStatus(); }
        @Override public void onPartial(String raw, String clean) { }
        @Override public void onFinished(String raw, String clean, long historyId) { if (!isDestroyed() && !isFinishing()) updateProviderStatus(); }
        @Override public void onFailure(RecordingController.Failure failure) { if (!isDestroyed() && !isFinishing()) updateProviderStatus(); }
    };

    @Override
    protected void onResume() {
        super.onResume();
        cleanupStatus.run();
        RadioGroup script = findViewById(R.id.script_group);
        script.check(settings.flag("cn") ? R.id.script_cn : R.id.script_tw);
        updateAvailability();
        updateBubblePreview();
        updateIdleLabel();
        updateStyleLabel();
        updateMicLabel();
        updateDuckingLabel();
        updateVadLabel();
        updateDenoiserLabel();
        updateRetentionLabel();
        updateLiveCounts();
        if (continuousListeningSwitch != null
                && continuousListeningSwitch.isChecked() != settings.continuousListening()) {
            continuousListeningSwitch.setChecked(settings.continuousListening());
        }
        RecordingController controller = MeedowApp.of(this).controller();
        controller.addListener(engineListener);
        controller.checkEnrolled(enrolled -> {
            if (isDestroyed() || isFinishing()) return;
            voiceprintEnrolled = enrolled;
            ((TextView) findViewById(R.id.voiceprint_status)).setText(
                    enrolled ? R.string.status_enrolled : R.string.setup_state_optional);
        });
        updateProviderStatus();
    }

    @Override
    protected void onPause() {
        MeedowApp.of(this).controller().removeListener(engineListener);
        findViewById(R.id.cleanup_status).removeCallbacks(cleanupStatus);
        super.onPause();
    }

    private void updateLiveCounts() {
        int wordCount = MeedowApp.of(this).lexicon().size();
        ((TextView) findViewById(R.id.lexicon_count_value)).setText(
                getString(wordCount > 0 ? R.string.lexicon_count_biasing_fmt : R.string.lexicon_count_fmt,
                        wordCount));

        int appRuleCount = AppStyleResolver.countValidRules(settings.appStyleRules());
        ((TextView) findViewById(R.id.app_style_rules_count)).setText(
                appRuleCount >= 0 ? getString(R.string.app_style_rules_count_fmt, appRuleCount)
                        : getString(R.string.pref_app_style_rules_hint));

        int ruleCount = DictationRules.countValid(settings.rules());
        ((TextView) findViewById(R.id.rules_count_value)).setText(
                ruleCount >= 0 ? getString(R.string.rules_count_fmt, ruleCount)
                        : getString(R.string.rule_hint25));

        int eventCount = ErrorLog.count(this);
        ((TextView) findViewById(R.id.errors_count_value)).setText(
                getString(R.string.errors_count_fmt, eventCount));

        boolean kbEnabled = isVoiceKeyboardEnabled();
        ((TextView) findViewById(R.id.voice_kb_status)).setText(
                kbEnabled ? R.string.diag_state_ok : R.string.diag_state_missing);

        boolean permsReady = Permissions.hasMicrophone(this)
                && Permissions.hasOverlay(this)
                && DictationService.isEnabled(this);
        TextView permPill = findViewById(R.id.overview_permissions);
        permPill.setText(permsReady ? R.string.pill_perms_ok : R.string.pill_perms_fix);
        permPill.setTextColor(getColor(permsReady ? R.color.meedow_accent : R.color.meedow_error));
        ((TextView) findViewById(R.id.setup_status_value)).setText(
                permsReady ? R.string.diag_state_ok : R.string.diag_state_missing);

        long sessions = settings.statSessions();
        long words = settings.statWords();
        int minutes = DictationStats.estimatedMinutesSaved(words);
        ((TextView) findViewById(R.id.overview_stats)).setText(
                getString(R.string.stats_compact, sessions, words, minutes));
    }

    private void showStatsDialog() {
        long sessions = settings.statSessions();
        long words = settings.statWords();
        int minutes = DictationStats.estimatedMinutesSaved(words);
        new AlertDialog.Builder(this)
                .setTitle(R.string.stats_title)
                .setMessage(getString(R.string.stats_detail_fmt, sessions, words, minutes))
                .setNegativeButton(R.string.action_ok, null)
                .setNeutralButton(R.string.action_reset, (d, i) -> {
                    settings.resetStats();
                    updateLiveCounts();
                })
                .show();
    }

    private boolean isVoiceKeyboardEnabled() {
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm == null) return false;
        String target = new ComponentName(this, VoiceKeyboard.class).flattenToShortString();
        for (InputMethodInfo info : imm.getEnabledInputMethodList()) {
            if (info.getId().equalsIgnoreCase(target)
                    || info.getPackageName().equals(getPackageName())) {
                return true;
            }
        }
        return false;
    }

    private void updateProviderStatus() {
        RecordingController controller = MeedowApp.of(this).controller();
        ((TextView) findViewById(R.id.diagnostics)).setText(controller.formattedDiagnostics());
        TextView view = findViewById(R.id.provider_value);
        TextView overviewEngine = findViewById(R.id.overview_engine);
        RecordingController.State state = controller.state();
        if (state == RecordingController.State.DOWNLOADING) {
            view.setText(getString(R.string.status_downloading, controller.downloadPercent()));
            overviewEngine.setText(controller.downloadPercent() + "%");
            return;
        }
        if (state == RecordingController.State.LOADING) {
            view.setText(getString(R.string.status_loading));
            overviewEngine.setText(R.string.pill_loading);
            return;
        }
        if (state == RecordingController.State.FAILED) {
            view.setText(getString(R.string.status_failed));
            overviewEngine.setText(R.string.diag_state_missing);
            overviewEngine.setTextColor(getColor(R.color.meedow_error));
            return;
        }
        overviewEngine.setTextColor(getColor(R.color.meedow_accent));
        String provider = controller.provider();
        long latency = controller.lastDecodeMillis();
        if (provider == null || provider.isEmpty()) {
            provider = getString(R.string.provider_unknown);
            overviewEngine.setText(provider);
        } else {
            overviewEngine.setText(provider.startsWith("QNN") ? "Hexagon NPU" : "CPU");
            if (latency >= 0) provider = getString(R.string.provider_last_segment, provider, latency);
        }
        view.setText(provider);
    }

    private final Runnable cleanupStatus = new Runnable() {
        @Override public void run() {
            if (isDestroyed() || isFinishing()) return;
            TextView label = findViewById(R.id.cleanup_status);
            TextView overviewAi = findViewById(R.id.overview_ai);
            ProgressBar bar = findViewById(R.id.cleanup_progress);
            label.removeCallbacks(this);
            int progress = MeedowApp.of(SettingsActivity.this).controller().cleanupProgress();
            boolean off = settings.flag("disable_cleanup");
            if (off) {
                label.setText(R.string.cleanup_off);
                overviewAi.setText(R.string.ai_pill_off);
                bar.setVisibility(View.GONE);
            } else if (progress < 0) {
                label.setText(R.string.cleanup_error);
                overviewAi.setText(R.string.ai_pill_error);
                bar.setVisibility(View.GONE);
            } else if (progress == 100) {
                label.setText(R.string.cleanup_ready);
                overviewAi.setText(R.string.ai_pill_ready);
                bar.setVisibility(View.GONE);
            } else {
                label.setText(getString(R.string.cleanup_loading, progress));
                overviewAi.setText("AI " + progress + "%");
                bar.setProgress(progress);
                bar.setVisibility(View.VISIBLE);
            }
            findViewById(R.id.cleanup_retry).setVisibility(!off && progress < 0 ? View.VISIBLE : View.GONE);
            if (!off && progress >= 0 && progress < 100) label.postDelayed(this, 2000);
        }
    };

    private void editRules() {
        EditText editor = new EditText(this);
        editor.setText(settings.rules());
        editor.setHint(R.string.rule_example25);
        editor.setMinLines(4);
        editor.setMaxLines(10);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.rules25)
                .setMessage(R.string.rule_hint25)
                .setView(editor)
                .setNeutralButton(R.string.rules_add_example, null)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.save24, null)
                .show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            String existing = editor.getText().toString().trim();
            String example = getString(R.string.rule_example25);
            editor.setText(existing.isEmpty() ? example : existing + "\n" + example);
            editor.setSelection(editor.getText().length());
        });
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String rules = editor.getText().toString();
            try {
                new DictationRules(rules);
                settings.rules(rules);
                updateLiveCounts();
                dialog.dismiss();
            } catch (IllegalArgumentException invalid) {
                editor.setError(getString(R.string.rule_hint25));
            }
        });
    }

    private void composeReport(String address, String body) {
        Intent mail = new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + Uri.encode(address, "@")))
                .putExtra(Intent.EXTRA_SUBJECT, "Meedow diagnostics")
                .putExtra(Intent.EXTRA_TEXT, body);
        if (!address.isEmpty()) mail.putExtra(Intent.EXTRA_EMAIL, new String[]{address});
        try {
            startActivity(mail);
        } catch (android.content.ActivityNotFoundException | SecurityException missing) {
            Toast.makeText(this, R.string.nomail26, Toast.LENGTH_LONG).show();
        }
    }

    private void transfer(int action) {
        Intent intent = new Intent(action == BACKUP ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                .setType("application/json");
        if (action == BACKUP) intent.putExtra(Intent.EXTRA_TITLE, "Meedow.json");
        try {
            startActivityForResult(intent, action);
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            error();
        }
    }

    private void error() {
        if (isDestroyed() || isFinishing()) return;
        Toast.makeText(this, R.string.failed24, Toast.LENGTH_LONG).show();
    }

    @Override
    protected void onActivityResult(int action, int result, Intent data) {
        super.onActivityResult(action, result, data);
        if (action == PICK_REPORT_ACCOUNT) {
            if (result != RESULT_OK || data == null) return;
            String address = data.getStringExtra(android.accounts.AccountManager.KEY_ACCOUNT_NAME);
            if (address == null || !android.util.Patterns.EMAIL_ADDRESS.matcher(address).matches()) return;
            getSharedPreferences("diagnostic_events", MODE_PRIVATE).edit().putString("recipient", address).apply();
            composeReport(address, ErrorLog.report(this));
            return;
        }
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        MeedowApp app = MeedowApp.of(this);
        ioExecutor.execute(() -> {
            try {
                if (action == EXPORT_HISTORY) {
                    String md = HistoryExporter.toMarkdown(app.history().all());
                    try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                        if (out == null) throw new IOException();
                        out.write(md.getBytes(StandardCharsets.UTF_8));
                    }
                    runOnUiThread(() -> {
                        if (!isDestroyed() && !isFinishing()) {
                            Toast.makeText(this, R.string.saved24, Toast.LENGTH_SHORT).show();
                        }
                    });
                    return;
                }
                if (action == RESTORE) {
                    preview(uri);
                    return;
                }
                JSONObject json = new JSONObject()
                        .put("version", 1)
                        .put("rules", settings.rules())
                        .put("words", new JSONArray(app.lexicon().entries()))
                        .put("emoji", settings.autoEmoji())
                        .put("size", settings.bubbleSizeDp())
                        .put("opacity", settings.bubbleAlphaPercent())
                        .put("language", settings.dictationLanguage().name())
                        .put("style", settings.writingStyle().name())
                        .put("idle", settings.bubbleIdleSeconds())
                        .put("retention", settings.historyRetentionDays())
                        .put("haptics", settings.hapticFeedback())
                        .put("sounds", settings.soundCues())
                        .put("auto_copy", settings.autoCopyQuickCapture())
                        .put("theme", settings.themeMode().name())
                        .put("vad", settings.vadEngine().name())
                        .put("denoiser", settings.denoiser().name())
                        .put("mic", settings.micPreference().name())
                        .put("ducking", settings.mediaDucking().name())
                        .put("app_style_enabled", settings.appStyleEnabled())
                        .put("app_style_rules", settings.appStyleRules());
                for (String key : OPTIONS) json.put(key, settings.flag(key));
                try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                    if (out == null) throw new IOException();
                    out.write(json.toString().getBytes(StandardCharsets.UTF_8));
                }
                runOnUiThread(() -> {
                    if (!isDestroyed() && !isFinishing()) {
                        Toast.makeText(this, R.string.saved24, Toast.LENGTH_SHORT).show();
                    }
                });
            } catch (Exception failure) {
                runOnUiThread(this::error);
            }
        });
    }

    private void preview(Uri uri) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException();
            byte[] buffer = new byte[4096];
            int count;
            while ((count = in.read(buffer)) > 0) {
                bytes.write(buffer, 0, count);
                if (bytes.size() > 1048576) throw new IOException();
            }
        }
        JSONObject json = new JSONObject(bytes.toString("UTF-8"));
        if (json.getInt("version") != 1) throw new IOException();
        String rules = json.getString("rules");
        new DictationRules(rules);
        List<String> words = new ArrayList<>();
        JSONArray array = json.getJSONArray("words");
        if (array.length() > 512) throw new IOException();
        for (int i = 0; i < array.length(); i++) words.add(array.getString(i));
        Map<String, Boolean> flags = new HashMap<>();
        for (String key : OPTIONS) flags.put(key, json.getBoolean(key));
        int size = json.getInt("size");
        int opacity = json.getInt("opacity");
        boolean emoji = json.getBoolean("emoji");
        SpeechEngine.Language language = Enum.valueOf(SpeechEngine.Language.class, json.getString("language"));

        // Optional v0.2.7+ fields (backward-compatible with older backups).
        final LocalCleanup.Style optStyle = parseEnum(json.optString("style", null), LocalCleanup.Style.class);
        final Settings.ThemeMode optTheme = parseEnum(json.optString("theme", null), Settings.ThemeMode.class);
        final Integer optIdle = json.has("idle") ? json.optInt("idle") : null;
        final Integer optRetention = json.has("retention") ? json.optInt("retention") : null;
        final Boolean optHaptics = json.has("haptics") ? json.optBoolean("haptics") : null;
        final Boolean optSounds = json.has("sounds") ? json.optBoolean("sounds") : null;
        final Boolean optAutoCopy = json.has("auto_copy") ? json.optBoolean("auto_copy") : null;
        final SpeechEngine.VadEngine optVad = parseEnum(json.optString("vad", null), SpeechEngine.VadEngine.class);
        final SpeechEngine.Denoiser optDenoiser = parseEnum(json.optString("denoiser", null), SpeechEngine.Denoiser.class);
        final AudioCapture.MicPreference optMic = parseEnum(json.optString("mic", null), AudioCapture.MicPreference.class);
        final AudioCapture.MediaDucking optDucking = parseEnum(json.optString("ducking", null), AudioCapture.MediaDucking.class);
        final Boolean optAppStyleEnabled = json.has("app_style_enabled") ? json.optBoolean("app_style_enabled") : null;
        final String optAppStyleRules = json.has("app_style_rules") ? json.optString("app_style_rules", "") : null;
        final boolean validAppStyleRules = optAppStyleRules != null
                && AppStyleResolver.countValidRules(optAppStyleRules) >= 0;

        runOnUiThread(() -> {
            if (isDestroyed() || isFinishing()) return;
            new AlertDialog.Builder(this)
                    .setTitle(R.string.merge24)
                    .setMessage(rules + "\n" + String.join(", ", words))
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(android.R.string.ok, (d, i) -> {
                        if (!MeedowApp.of(this).lexicon().merge(words)) {
                            error();
                            return;
                        }
                        settings.rules(rules);
                        flags.forEach(settings::flag);
                        settings.setAutoEmoji(emoji);
                        settings.setDictationLanguage(language);
                        settings.setBubbleSizeDp(size);
                        settings.setBubbleAlphaPercent(opacity);
                        if (optStyle != null) settings.setWritingStyle(optStyle);
                        if (optTheme != null) {
                            settings.setThemeMode(optTheme);
                            ThemeOverride.apply(this);
                        }
                        if (optIdle != null) settings.setBubbleIdleSeconds(optIdle);
                        if (optRetention != null) settings.setHistoryRetentionDays(optRetention);
                        if (optHaptics != null) settings.setHapticFeedback(optHaptics);
                        if (optSounds != null) settings.setSoundCues(optSounds);
                        if (optAutoCopy != null) settings.setAutoCopyQuickCapture(optAutoCopy);
                        if (optVad != null) settings.setVadEngine(optVad);
                        if (optDenoiser != null) settings.setDenoiser(optDenoiser);
                        if (optMic != null) settings.setMicPreference(optMic);
                        if (optDucking != null) settings.setMediaDucking(optDucking);
                        if (optAppStyleEnabled != null) settings.setAppStyleEnabled(optAppStyleEnabled);
                        if (validAppStyleRules) settings.setAppStyleRules(optAppStyleRules);
                        MeedowApp.of(this).controller().prepare();
                        recreate();
                    })
                    .show();
        });
    }

    private static <E extends Enum<E>> E parseEnum(String name, Class<E> type) {
        if (name == null || name.isEmpty()) return null;
        try {
            return Enum.valueOf(type, name);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
