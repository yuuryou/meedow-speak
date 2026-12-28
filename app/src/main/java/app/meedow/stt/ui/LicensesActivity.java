package app.meedow.stt.ui;

import android.app.AlertDialog;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.HorizontalScrollView;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import app.meedow.stt.R;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Shows every third-party license bundled in the APK.
 *
 * The spec requires the licenses to be in the app and reachable from Settings, so Android
 * does not treat the app as high-risk. The files live in assets/licenses and are read
 * from the APK itself, which means the list cannot drift from what was actually shipped.
 */
public final class LicensesActivity extends BaseActivity {

    private static final String DIRECTORY = "licenses";

    private final List<String> names = new ArrayList<>();
    private LicenseAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_licenses);

        try {
            String[] files = getAssets().list(DIRECTORY);
            if (files != null) {
                Arrays.sort(files);
                for (String file : files) {
                    // Only plain text license files are listed; anything else is not a license.
                    if (file.endsWith(".txt")) names.add(file);
                }
            }
        } catch (IOException failure) {
            names.clear();
        }

        adapter = new LicenseAdapter();
        ListView list = findViewById(R.id.license_list);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> show(names.get(position)));
    }

    private void show(String name) {
        String body = read(name);
        TextView text = new TextView(this);
        text.setText(body);
        // License files are hard-wrapped at ~76 columns and indented with spaces. On a
        // phone-width dialog those lines re-wrap and the indentation turns into a ragged,
        // centre-looking column. Monospace plus horizontal scrolling keeps the text
        // exactly as the upstream project published it, which is what the license
        // actually requires.
        text.setTypeface(Typeface.MONOSPACE);
        text.setTextSize(11f);
        text.setTextIsSelectable(true);
        text.setHorizontallyScrolling(true);
        text.setPadding(48, 32, 48, 32);
        HorizontalScrollView horizontal = new HorizontalScrollView(this);
        horizontal.addView(text, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(horizontal);
        new AlertDialog.Builder(this)
                .setTitle(displayName(name))
                .setView(scroll)
                .setPositiveButton(R.string.action_ok, null)
                .show();
    }

    private String read(String name) {
        // The name comes from the APK's own asset list, but it is still constrained to the
        // licenses directory so a malformed entry cannot read an arbitrary asset.
        if (name.contains("/") || name.contains("..")) return "";
        try (InputStream input = getAssets().open(DIRECTORY + "/" + name)) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int count;
            while ((count = input.read(chunk)) != -1) buffer.write(chunk, 0, count);
            return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            return "";
        }
    }

    static String displayName(String file) {
        String base = file.endsWith(".txt") ? file.substring(0, file.length() - 4) : file;
        return base.replace('-', ' ');
    }

    private final class LicenseAdapter extends BaseAdapter {
        @Override public int getCount() { return names.size(); }

        @Override public Object getItem(int position) { return names.get(position); }

        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View view = convertView;
            if (view == null) {
                view = LayoutInflater.from(LicensesActivity.this)
                        .inflate(R.layout.item_license, parent, false);
            }
            ((TextView) view.findViewById(R.id.item_license))
                    .setText(displayName(names.get(position)));
            return view;
        }
    }
}
