package app.meedow.stt.ui;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import app.meedow.stt.MeedowApp;
import app.meedow.stt.R;
import app.meedow.stt.audio.RecordingController;
import app.meedow.stt.dictation.DictationService;


public final class SetupActivity extends BaseActivity {

    static final String EXTRA_SHOW_DICTATION_ACCESS = "app.meedow.stt.SHOW_DICTATION_ACCESS";

    private static final int REQUEST_MICROPHONE = 3001;
    private static final int REQUEST_OVERLAY = 3002;
    private static final int REQUEST_NOTIFICATIONS = 3003;

    private enum Step { MICROPHONE, OVERLAY, ACCESSIBILITY, BATTERY, NOTIFICATIONS,
        VOICEPRINT, TEST }

    private final class StepViews {
        final Step step;
        final TextView title;
        final TextView body;
        final TextView state;
        final Button action;
        final LinearLayout extra;

        StepViews(Step step, View view) {
            this.step = step;
            title = view.findViewById(R.id.step_title);
            body = view.findViewById(R.id.step_body);
            state = view.findViewById(R.id.step_state);
            action = view.findViewById(R.id.step_action);
            extra = view.findViewById(R.id.step_extra);
        }
    }

    private RecordingController controller;
    private app.meedow.stt.Settings settings;
    private LinearLayout container;
    private TextView summary;
    private Button finish;
    private StepViews microphone;
    private StepViews overlay;
    private StepViews accessibility;
    private TextView accessibilityError;
    private StepViews battery;
    private StepViews notifications;
    private StepViews voiceprint;
    private StepViews test;
    private boolean enrolled;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_setup);

        controller = MeedowApp.of(this).controller();
        settings = app.meedow.stt.Settings.get(this);
        container = findViewById(R.id.setup_steps);
        summary = findViewById(R.id.setup_summary);
        finish = findViewById(R.id.setup_finish);

        microphone = addStep(Step.MICROPHONE, R.string.setup_step_mic_title,
                R.string.setup_step_mic_body, view -> requestMicrophone());

        overlay = addStep(Step.OVERLAY, R.string.setup_step_overlay_title,
                R.string.setup_step_overlay_body, view -> requestOverlay());

        accessibility = addStep(Step.ACCESSIBILITY, R.string.setup_step_accessibility_title,
                R.string.setup_step_accessibility_body, view -> requestAccessibility());
        accessibility.action.setText(R.string.setup_accessibility_open);
        addNote(accessibility.extra, R.string.setup_restricted_title, R.string.setup_restricted_body);
        accessibilityError = new TextView(this);
        accessibilityError.setText(R.string.setup_accessibility_unavailable);
        accessibilityError.setTextColor(getColor(R.color.meedow_error));
        accessibilityError.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        accessibilityError.setVisibility(View.GONE);
        accessibility.extra.addView(accessibilityError);

        battery = addStep(Step.BATTERY, R.string.setup_step_battery_title,
                R.string.setup_step_battery_body, view -> openAppInfo());

        notifications = addStep(Step.NOTIFICATIONS, R.string.setup_step_notifications_title,
                R.string.setup_step_notifications_body, view -> requestNotifications());

        voiceprint = addStep(Step.VOICEPRINT, R.string.setup_step_voiceprint_title,
                R.string.setup_step_voiceprint_body, view ->
                        startActivity(new Intent(this, EnrollmentActivity.class)));

        test = addStep(Step.TEST, R.string.setup_step_test_title, R.string.setup_step_test_body,
                view -> {});
        test.action.setVisibility(View.GONE);
        EditText practice = new EditText(this);
        practice.setHint(R.string.setup_test_field_hint);
        practice.setMinLines(3);
        practice.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        test.extra.addView(practice);
        test.extra.setVisibility(View.VISIBLE);

        finish.setOnClickListener(view -> {
            settings.setSetupDone();
            finish();
        });

        if (savedInstanceState == null
                && getIntent().getBooleanExtra(EXTRA_SHOW_DICTATION_ACCESS, false)) {
            ScrollView scroll = findViewById(R.id.setup_scroll);
            scroll.post(() -> {
                Rect titleBounds = new Rect();
                accessibility.title.getDrawingRect(titleBounds);
                scroll.offsetDescendantRectToMyCoords(accessibility.title, titleBounds);
                scroll.scrollTo(0, titleBounds.top);
            });
        }

        controller.prepare();

        if (!settings.disclosureShown()) {
            Disclosure.show(this, settings::setDisclosureShown);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        DictationService.refreshBubble();
        controller.checkEnrolled(result -> {
            if (isDestroyed() || isFinishing()) return;
            enrolled = result;
            refresh();
        });
        refresh();
    }

    // --- steps ---

    private StepViews addStep(Step step, int title, int body, View.OnClickListener onAction) {
        View view = LayoutInflater.from(this).inflate(R.layout.item_setup_step, container, false);
        StepViews views = new StepViews(step, view);
        views.title.setText(title);
        views.body.setText(body);
        views.action.setOnClickListener(onAction);
        container.addView(view);
        return views;
    }

    private void addNote(LinearLayout parent, int title, int body) {
        TextView heading = new TextView(this);
        heading.setText(title);
        heading.setTextSize(14f);
        heading.setTextColor(getColor(R.color.meedow_error));
        heading.setPadding(0, 8, 0, 2);
        TextView text = new TextView(this);
        text.setText(body);
        text.setTextSize(14f);
        text.setTextColor(getColor(R.color.meedow_text));
        parent.addView(heading);
        parent.addView(text);
        parent.setVisibility(View.VISIBLE);
    }

    private void requestMicrophone() {
        if (Permissions.hasMicrophone(this)) return;
        Disclosure.explainMicrophone(this, () -> requestPermissions(
                new String[]{Manifest.permission.RECORD_AUDIO}, REQUEST_MICROPHONE));
    }

    private void requestOverlay() {
        if (Permissions.hasOverlay(this)) return;
        Disclosure.explainOverlay(this, () -> {
            try {
                startActivityForResult(new Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:" + getPackageName())),
                        REQUEST_OVERLAY);
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                openAppInfo();
            }
        });
    }

    private void requestAccessibility() {
        if (DictationService.isEnabled(this)) {
            openAccessibilitySettings();
        } else {
            Disclosure.explainAccessibility(this, this::openAccessibilitySettings);
        }
    }

    private void openAccessibilitySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            accessibilityError.setVisibility(View.GONE);
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            accessibilityError.setVisibility(View.VISIBLE);
            accessibilityError.post(() -> {
                Rect bounds = new Rect();
                accessibilityError.getDrawingRect(bounds);
                accessibilityError.requestRectangleOnScreen(bounds, false);
            });
        }
    }

    private void openAppInfo() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            android.widget.Toast.makeText(this, R.string.failed24,
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private void requestNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        if (Permissions.hasNotifications(this)) return;
        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                REQUEST_NOTIFICATIONS);
    }

    // --- state ---

    private void refresh() {
        setState(microphone, Permissions.hasMicrophone(this), true);
        setState(overlay, Permissions.hasOverlay(this), true);
        setState(accessibility, DictationService.isEnabled(this), true);
        accessibility.action.setVisibility(View.VISIBLE);
        setState(battery, Permissions.isBatteryUnrestricted(this), false);
        setState(notifications, Permissions.hasNotifications(this), false);
        // Enrollment is offered, never required. With the gate off, not having enrolled
        // is a valid state, so it must not be shown as a red blocker.
        setState(voiceprint, enrolled || !settings.voiceprintEnabled(), false);
        if (!settings.voiceprintEnabled() && !enrolled) {
            voiceprint.state.setText(R.string.setup_state_optional);
        }
        test.state.setText("");

        boolean ready = Permissions.hasMicrophone(this)
                && Permissions.hasOverlay(this)
                && DictationService.isEnabled(this);
        finish.setEnabled(ready);
        summary.setText(ready ? R.string.setup_all_done : R.string.setup_not_ready);
        summary.setTextColor(getColor(ready ? R.color.meedow_accent : R.color.meedow_error));
    }

    private void setState(StepViews views, boolean done, boolean required) {
        views.state.setText(done ? R.string.setup_state_done : R.string.setup_state_todo);
        views.state.setTextColor(getColor(done
                ? R.color.meedow_accent
                : (required ? R.color.meedow_error : R.color.meedow_text_muted)));
        views.action.setVisibility(done ? View.GONE : View.VISIBLE);
    }
}
