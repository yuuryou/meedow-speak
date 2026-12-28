package app.meedow.stt.ui;

import android.Manifest;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import app.meedow.stt.MeedowApp;
import app.meedow.stt.R;
import app.meedow.stt.audio.RecordingController;

import java.util.ArrayList;
import java.util.List;


public final class EnrollmentActivity extends BaseActivity {

    private static final int SAMPLE_SECONDS = 5;
    private static final int REQUEST_MICROPHONE = 2001;

    private final List<float[]> samples = new ArrayList<>();
    private RecordingController controller;
    private TextView status;
    private TextView prompt;
    private WaveformView waveform;
    private String[] prompts;
    private Button record;
    private Button save;
    private boolean busy;
    private boolean enrolling;

    private final RecordingController.Listener levelListener = new RecordingController.Listener() {
        @Override public void onState(RecordingController.State state) { }
        @Override public void onPartial(String raw, String clean) { }
        @Override public void onFinished(String raw, String clean, long historyId) { }
        @Override public void onFailure(RecordingController.Failure failure) { }

        @Override
        public void onAudioLevel(float level) {
            if (busy && waveform != null) {
                waveform.pushLevel(level);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_enrollment);

        controller = MeedowApp.of(this).controller();
        status = findViewById(R.id.enrollment_status);
        prompt = findViewById(R.id.enrollment_prompt);
        waveform = findViewById(R.id.enrollment_waveform);
        prompts = getResources().getStringArray(R.array.enrollment_prompts);
        record = findViewById(R.id.enrollment_record);
        save = findViewById(R.id.enrollment_save);

        record.setOnClickListener(view -> recordSample());
        save.setOnClickListener(view -> saveVoiceprint());
        update();
    }

    @Override
    protected void onResume() {
        super.onResume();
        controller.addListener(levelListener);
    }

    @Override
    protected void onPause() {
        controller.removeListener(levelListener);
        super.onPause();
    }

    private void recordSample() {
        if (busy || enrolling || prompts == null || prompts.length == 0 || samples.size() >= prompts.length) return;
        if (!Permissions.hasMicrophone(this)) {
            Disclosure.explainMicrophone(this, () -> requestPermissions(
                    new String[]{Manifest.permission.RECORD_AUDIO}, REQUEST_MICROPHONE));
            return;
        }
        busy = true;
        status.setText(getString(R.string.enrollment_recording, samples.size() + 1));
        update();
        controller.recordEnrollmentSample(SAMPLE_SECONDS, new RecordingController.SampleCallback() {
            @Override
            public void onSample(float[] captured) {
                busy = false;
                if (isDestroyed() || isFinishing()) return;
                samples.add(captured);
                status.setText(getString(R.string.enrollment_sample_ok,
                        samples.size(), captured.length / 16000));
                update();
            }

            @Override
            public void onFailure(RecordingController.Failure failure) {
                busy = false;
                if (isDestroyed() || isFinishing()) return;
                reportFailure(failure);
            }
        });
    }

    private void saveVoiceprint() {
        if (busy || enrolling || prompts == null || prompts.length == 0) return;
        if (samples.size() < prompts.length) {
            toast(R.string.enrollment_need_three);
            return;
        }
        enrolling = true;
        status.setText(R.string.status_enrolling);
        update();
        controller.enroll(samples, new RecordingController.EnrollmentCallback() {
            @Override
            public void onEnrolled() {
                enrolling = false;
                if (isDestroyed() || isFinishing()) return;

                // can retry without recording all three again.
                samples.clear();
                status.setText(R.string.enrollment_done);
                toast(R.string.enrollment_done);
                update();
            }

            @Override
            public void onFailure(RecordingController.Failure failure) {
                enrolling = false;
                if (isDestroyed() || isFinishing()) return;
                reportFailure(failure);
            }
        });
    }

    private void reportFailure(RecordingController.Failure failure) {
        int message = failureMessage(failure);
        // Put the result on screen as well as in a toast. A toast vanishes; this screen
        // must say why the save did not work, not silently look like it did.
        status.setText(message);
        toast(message);
        update();
    }

    private int failureMessage(RecordingController.Failure failure) {
        switch (failure) {
            case ENROLLMENT_TOO_SHORT:
                return R.string.error_enrollment_short;
            case ENROLLMENT_FAILED:
                return R.string.error_enrollment_failed;
            case NOT_READY:
                return R.string.error_not_ready;
            case ALREADY_ACTIVE:
                return R.string.error_already_active;
            case MIC_UNSUPPORTED:
                return R.string.bubble_state_mic_unsupported;
            case MIC_UNAVAILABLE:
            default:
                return R.string.error_mic_unavailable;
        }
    }

    private void update() {
        int next = samples.size();
        if (next < prompts.length) {
            prompt.setText(prompts[next]);
            prompt.setVisibility(View.VISIBLE);
        } else {
            prompt.setVisibility(View.GONE);
        }
        if (busy) {
            waveform.setVisibility(View.VISIBLE);
        } else {
            waveform.reset();
            waveform.setVisibility(View.GONE);
        }
        record.setEnabled(!busy && !enrolling && next < prompts.length);
        record.setText(getString(R.string.enrollment_record,
                Math.min(samples.size() + 1, prompts.length)));
        save.setEnabled(!busy && !enrolling && samples.size() >= prompts.length);
    }

    private void toast(int message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
