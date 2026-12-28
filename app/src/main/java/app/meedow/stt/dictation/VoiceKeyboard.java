package app.meedow.stt.dictation;

import android.inputmethodservice.InputMethodService;
import android.view.View;
import android.view.inputmethod.*;
import android.widget.*;
import app.meedow.stt.*;
import app.meedow.stt.audio.RecordingController;
import app.meedow.stt.ui.Permissions;

/** Optional voice IME. Use composing text in the active editor until final delivery. */
public final class VoiceKeyboard extends InputMethodService {
    private RecordingController controller;
    private Button speak, confirm, undo, script;
    private TextView draft;
    private app.meedow.stt.ui.WaveformView waveform;
    private long epoch;
    private boolean active;
    private String pending, selection, previous;
    private int end = -1, cursor = -1;
    private InputConnection origin;
    private String composing = "";
    private int anchor;
    private boolean dispute;

    private boolean ownsDraft() {
        return origin == getCurrentInputConnection() && eligible() && !dispute
                && cursor == anchor + composing.length()
                && value(origin.getSelectedText(0)).isEmpty()
                && (composing.isEmpty() || composing.equals(value(origin.getTextBeforeCursor(composing.length(),0))));
    }

    private void removeDraft() {
        if (!composing.isEmpty() && ownsDraft()) {
            origin.setComposingText("",1);
            origin.finishComposingText();
            cursor = anchor;
        }
        composing = "";
    }

    @Override public void onCreate() {
        super.onCreate();
        controller = MeedowApp.of(this).controller();
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    private Button button(LinearLayout row, int text, Runnable action, boolean primary) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(13);
        b.setBackgroundResource(primary ? R.drawable.bg_pill_primary : R.drawable.bg_pill_outline);
        b.setTextColor(getColor(primary ? R.color.meedow_on_primary : R.color.meedow_text));
        b.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(42), primary ? 1.5f : 1f);
        lp.setMargins(dp(3), 0, dp(3), 0);
        row.addView(b, lp);
        return b;
    }

    private void refreshScript() {
        if (script == null) return;
        boolean cn = Settings.get(this).flag("cn");
        script.setText(cn ? "簡" : "繁");
        script.setContentDescription(getString(cn ? R.string.cn_mode : R.string.tw_mode));
    }

    private void deleteBeforeCursor() {
        if (active || !eligible()) return;
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        CharSequence selected = ic.getSelectedText(0);
        if (selected != null && selected.length() > 0) ic.commitText("", 1);
        else ic.deleteSurroundingText(1, 0);
    }

    private void sendEnterOrNewline() {
        if (active || !eligible()) return;
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) ic.commitText("\n", 1);
    }

    @Override public View onCreateInputView() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setBackgroundColor(getColor(R.color.meedow_surface));
        column.setPadding(dp(10), dp(10), dp(10), dp(12));

        LinearLayout previewCard = new LinearLayout(this);
        previewCard.setOrientation(LinearLayout.VERTICAL);
        previewCard.setBackgroundResource(R.drawable.bg_preview_stage);
        previewCard.setPadding(dp(12), dp(8), dp(12), dp(8));

        draft = new TextView(this);
        draft.setTextSize(16);
        draft.setTextColor(getColor(R.color.meedow_text));
        draft.setHint(R.string.kb_hint);
        draft.setHintTextColor(getColor(R.color.meedow_text_muted));
        draft.setMaxLines(3);
        draft.setMinLines(1);
        previewCard.addView(draft);

        waveform = new app.meedow.stt.ui.WaveformView(this);
        waveform.setVisibility(View.GONE);
        LinearLayout.LayoutParams waveLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(28));
        waveLp.topMargin = dp(6);
        previewCard.addView(waveform, waveLp);

        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cardLp.bottomMargin = dp(8);
        column.addView(previewCard, cardLp);

        android.view.GestureDetector taps = new android.view.GestureDetector(this,
                new android.view.GestureDetector.SimpleOnGestureListener() {
                    @Override public boolean onDown(android.view.MotionEvent event) { return true; }
                    @Override public boolean onDoubleTap(android.view.MotionEvent event) { undo(); return true; }
                });
        draft.setOnTouchListener((v,event) -> taps.onTouchEvent(event));

        LinearLayout primaryRow = new LinearLayout(this);
        speak = button(primaryRow, R.string.listen24, this::toggle, true);
        confirm = button(primaryRow, R.string.replace24, () -> commit(pending), false);
        confirm.setVisibility(View.GONE);
        script = button(primaryRow, R.string.tw_mode, () -> {
            Settings s = Settings.get(this);
            s.flag("cn", !s.flag("cn"));
            refreshScript();
        }, false);
        refreshScript();
        undo = button(primaryRow, R.string.undo24, this::undo, false);
        undo.setEnabled(false);
        column.addView(primaryRow);

        LinearLayout utilityRow = new LinearLayout(this);
        LinearLayout.LayoutParams utilLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        utilLp.topMargin = dp(6);
        Button backspace = new Button(this);
        backspace.setText("⌫");
        backspace.setAllCaps(false);
        backspace.setContentDescription(getString(R.string.kb_backspace));
        backspace.setBackgroundResource(R.drawable.bg_pill_outline);
        backspace.setTextColor(getColor(R.color.meedow_text));
        backspace.setOnClickListener(v -> deleteBeforeCursor());
        LinearLayout.LayoutParams keyLp = new LinearLayout.LayoutParams(0, dp(38), 1f);
        keyLp.setMargins(dp(3), 0, dp(3), 0);
        utilityRow.addView(backspace, keyLp);

        Button newline = new Button(this);
        newline.setText("↵");
        newline.setAllCaps(false);
        newline.setContentDescription(getString(R.string.kb_newline));
        newline.setBackgroundResource(R.drawable.bg_pill_outline);
        newline.setTextColor(getColor(R.color.meedow_text));
        newline.setOnClickListener(v -> sendEnterOrNewline());
        LinearLayout.LayoutParams enterLp = new LinearLayout.LayoutParams(0, dp(38), 1f);
        enterLp.setMargins(dp(3), 0, dp(3), 0);
        utilityRow.addView(newline, enterLp);

        button(utilityRow, R.string.other24, () -> {
            InputMethodManager imm = getSystemService(InputMethodManager.class);
            if (imm != null) imm.showInputMethodPicker();
        }, false);
        column.addView(utilityRow, utilLp);
        return column;
    }

    private boolean eligible() {
        EditorInfo info = getCurrentInputEditorInfo();
        return info != null && FieldGuard.classifyInput(info.inputType,info.packageName)==FieldGuard.Verdict.ELIGIBLE
                && getCurrentInputConnection() != null && isInputViewShown();
    }

    private void clear() {
        epoch++;
        if (active) controller.cancel();
        removeDraft();
        active = false;
        previous = pending = selection = null;
        origin = null;
        end = cursor = -1;
        if (waveform != null) {
            waveform.reset();
            waveform.setVisibility(View.GONE);
        }
        if (speak != null) {
            speak.setText(R.string.listen24);
            speak.setEnabled(true);
            confirm.setVisibility(View.GONE);
            undo.setEnabled(false);
            draft.setText("");
            refreshScript();
        }
    }

    @Override public void onStartInput(EditorInfo info, boolean restarting) {
        clear();
        super.onStartInput(info,restarting);
        if (info != null && info.initialSelStart == info.initialSelEnd) cursor = info.initialSelEnd;
        if (controller != null) controller.prepare();
    }
    @Override public void onFinishInputView(boolean finishing) { clear(); super.onFinishInputView(finishing); }
    @Override public void onFinishInput() { clear(); super.onFinishInput(); }
    @Override public void onUpdateSelection(int a,int b,int start,int stop,int c,int d) {
        super.onUpdateSelection(a,b,start,stop,c,d);
        cursor = start == stop ? stop : -1;
    }

    private void toggle() {
        if (active) { controller.stop(); speak.setEnabled(false); return; }
        if (!eligible() || !Permissions.hasMicrophone(this) || controller.state()!=RecordingController.State.READY) {
            draft.setText(R.string.failed24);
            controller.prepare();
            return;
        }
        origin = getCurrentInputConnection();
        if (origin == null) {
            draft.setText(R.string.failed24);
            return;
        }
        selection = value(origin.getSelectedText(0));
        if (selection.length() > 2048) { selection = null; draft.setText(R.string.review_status); return; }
        pending = null;
        anchor = cursor;
        composing = "";
        dispute = false;
        confirm.setVisibility(View.GONE);
        active = true;
        long token = ++epoch;
        speak.setText(R.string.stop24);
        draft.setText(R.string.status_recording);
        if (waveform != null) {
            waveform.reset();
            waveform.setVisibility(View.VISIBLE);
        }
        EditorInfo editorInfo = getCurrentInputEditorInfo();
        String targetPkg = editorInfo == null ? "" : editorInfo.packageName;
        controller.startFor(new RecordingController.Listener() {
            public void onState(RecordingController.State state) {}
            public void onAudioLevel(float level) {
                if (token == epoch && active && waveform != null) waveform.pushLevel(level);
            }
            public void onPartial(String raw,String clean) {
                String safeRaw = raw == null ? "" : raw;
                if (token != epoch || selection == null || !selection.isEmpty() || safeRaw.isEmpty()) return;
                if (!ownsDraft() || !origin.setComposingText(safeRaw,1)) { dispute = true; return; }
                composing = safeRaw;
                cursor = anchor + safeRaw.length();
            }
            public void onFailure(RecordingController.Failure failure) {
                if (token==epoch) { removeDraft(); reset(); draft.setText(R.string.failed24); }
            }
            public void onFinished(String raw,String clean,long id) {
                if (token!=epoch) return;
                reset();
                String safeRaw = raw == null ? "" : raw;
                String safeClean = clean == null ? "" : clean;
                draft.setText(safeClean);
                if (safeClean.isEmpty() || !eligible()) { removeDraft(); return; }
                if (Settings.get(VoiceKeyboard.this).flag("smart")
                        && safeRaw.matches("(?i)(undo last insertion|復原上次輸入|撤销上次输入)[.。]?")) {
                    removeDraft();
                    undo();
                    return;
                }
                if (selection != null && selection.isEmpty() && safeClean.length() <= safeRaw.length() + 40) commit(safeClean);
                else { removeDraft(); pending = safeClean; confirm.setVisibility(View.VISIBLE); }
            }
        }, false, targetPkg);
    }

    private static String value(CharSequence text) { return text == null ? "" : text.toString(); }
    private void reset() {
        active = false;
        if (waveform != null) {
            waveform.reset();
            waveform.setVisibility(View.GONE);
        }
        speak.setEnabled(true);
        speak.setText(R.string.listen24);
    }

    private void commit(String text) {
        pending = null;
        confirm.setVisibility(View.GONE);
        if (text == null || !eligible() || origin != getCurrentInputConnection()
                || !selection.equals(value(origin.getSelectedText(0))) || selection.isEmpty() && cursor < 0) {
            draft.setText(R.string.review_status);
            return;
        }
        if (selection.isEmpty() && !ownsDraft()) {
            draft.setText(R.string.review_status);
            return;
        }
        int start = composing.isEmpty() ? cursor : anchor;
        composing = "";
        previous = null;
        undo.setEnabled(false);
        if (!origin.commitText(text,1)) { draft.setText(R.string.review_status); return; }
        if (selection.isEmpty() && text.length() <= 2048) {
            previous = text;
            end = start + text.length();
            undo.setEnabled(true);
        }
    }

    private void undo() {
        if (active || previous == null || !eligible() || origin != getCurrentInputConnection()
                || end != cursor || !value(origin.getSelectedText(0)).isEmpty()
                || !previous.equals(value(origin.getTextBeforeCursor(previous.length(),0)))) {
            draft.setText(R.string.review_status);
            return;
        }
        int count = previous.length();
        previous = null;
        undo.setEnabled(false);
        if (origin.deleteSurroundingText(count,0)) draft.setText("");
        else draft.setText(R.string.review_status);
    }
}
