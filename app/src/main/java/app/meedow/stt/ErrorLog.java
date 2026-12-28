package app.meedow.stt;

import android.content.Context;
import android.content.SharedPreferences;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Fixed event codes only. No exception messages, editor identities or user content. */
public final class ErrorLog {
    public enum Code { OVERLAY_BIND, EDITOR_UNAVAILABLE, AI_FAILED, APP_CRASH }
    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("diagnostic_events", Context.MODE_PRIVATE);
    }
    static String append(String previous, String event) {
        String[] lines = previous.split("\n");
        StringBuilder out = new StringBuilder();
        for (int i=Math.max(0,lines.length-29); i<lines.length; i++)
            if (!lines[i].isEmpty()) out.append(lines[i]).append('\n');
        return out.append(event).toString();
    }
    public static synchronized void record(Context c, Enum<?> code) {
        SharedPreferences p = prefs(c);
        String time = new SimpleDateFormat("MM-dd HH:mm",Locale.US).format(new Date());
        SharedPreferences.Editor edit = p.edit().putString("events",
                append(p.getString("events",""), time+" "+code.name()));
        if (code == Code.APP_CRASH) edit.commit();
        else edit.apply();
    }
    public static synchronized void clear(Context c) { prefs(c).edit().clear().apply(); }
    public static int count(Context c) {
        String events = prefs(c).getString("events", "");
        if (events == null || events.trim().isEmpty()) return 0;
        int n = 0;
        for (String line : events.split("\n")) {
            if (!line.trim().isEmpty()) n++;
        }
        return n;
    }
    public static String report(Context c) {
        String version;
        try { version = c.getPackageManager().getPackageInfo(c.getPackageName(),0).versionName; }
        catch (android.content.pm.PackageManager.NameNotFoundException missing) { version = "?"; }
        return "Meedow "+version+" · Android API "+android.os.Build.VERSION.SDK_INT+
                "\n"+prefs(c).getString("events","—");
    }
}
