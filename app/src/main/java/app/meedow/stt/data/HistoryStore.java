package app.meedow.stt.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * Transcript history, stored only on the device in the app's private database.
 *
 * Security notes:
 * - The database lives in private app storage; it is never in shared storage and is
 *   excluded from every backup domain (see xml/data_extraction_rules.xml).
 * - No transcript text is ever written to logcat.
 * - Rows are only read by this app; there is no ContentProvider exposing them.
 */
public final class HistoryStore extends SQLiteOpenHelper {

    private static final String DATABASE = "meedow-history.db";
    private static final int VERSION = 3;

    private static final String TABLE = "history";
    private static final String COL_ID = "_id";
    private static final String COL_CREATED = "created_at";
    private static final String COL_RAW = "raw";
    private static final String COL_CLEAN = "clean";
    private static final String COL_LANGUAGE = "language";
    private static final String COL_PINNED = "pinned";

    /** One saved transcript. Both texts are kept so the raw/clean toggle needs no recompute. */
    public static final class Entry {
        public final long id;
        public final long createdAt;
        public final String raw;
        public final String clean;
        public final String language;
        public String status;
        public boolean pinned;

        Entry(long id, long createdAt, String raw, String clean, String language) {
            this(id, createdAt, raw, clean, language, false);
        }

        public Entry(long id, long createdAt, String raw, String clean, String language, boolean pinned) {
            this.id = id;
            this.createdAt = createdAt;
            this.raw = raw;
            this.clean = clean;
            this.language = language;
            this.pinned = pinned;
        }
    }

    public HistoryStore(Context context) {
        super(context.getApplicationContext(), DATABASE, null, VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE + " ("
                + COL_ID + " INTEGER PRIMARY KEY AUTOINCREMENT, "
                + COL_CREATED + " INTEGER NOT NULL, "
                + COL_RAW + " TEXT NOT NULL, "
                + COL_CLEAN + " TEXT NOT NULL, "
                + COL_LANGUAGE + " TEXT NOT NULL)");
        db.execSQL("CREATE INDEX idx_history_created ON " + TABLE + " (" + COL_CREATED + " DESC)");
        addPreviewColumns(db);
        addV3Columns(db);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 1 || newVersion != VERSION) {
            throw new IllegalStateException("Unsupported history migration");
        }
        if (oldVersion < 2) addPreviewColumns(db);
        if (oldVersion < 3) addV3Columns(db);
    }

    private static void addPreviewColumns(SQLiteDatabase db) {
        // The Cohere preview shares this database. Preserve its nullable metadata and
        // create the same layout for upgrades from the older Whisper releases.
        db.execSQL("ALTER TABLE " + TABLE + " ADD COLUMN model_id TEXT");
        db.execSQL("ALTER TABLE " + TABLE + " ADD COLUMN model_revision TEXT");
        db.execSQL("ALTER TABLE " + TABLE + " ADD COLUMN native_clean TEXT");
        db.execSQL("ALTER TABLE " + TABLE + " ADD COLUMN delivery_state TEXT");
        db.execSQL("ALTER TABLE " + TABLE + " ADD COLUMN delivery_path TEXT");
    }

    private static void addV3Columns(SQLiteDatabase db) {
        db.execSQL("ALTER TABLE " + TABLE + " ADD COLUMN " + COL_PINNED + " INTEGER NOT NULL DEFAULT 0");
    }

    /** Returns the new row id. An empty transcript is not saved. */
    public long insert(String raw, String clean, String language) {
        if (clean == null || clean.trim().isEmpty()) return -1;
        ContentValues values = new ContentValues();
        values.put(COL_CREATED, System.currentTimeMillis());
        values.put(COL_RAW, raw == null ? "" : raw);
        values.put(COL_CLEAN, clean);
        values.put(COL_LANGUAGE, language == null ? "" : language);
        values.put(COL_PINNED, 0);
        return getWritableDatabase().insertOrThrow(TABLE, null, values);
    }

    public void status(long id, String state) {
        ContentValues values = new ContentValues();
        values.put("delivery_state", state);
        getWritableDatabase().update(TABLE, values, "_id=?", new String[]{String.valueOf(id)});
    }

    public void setPinned(long id, boolean pinned) {
        ContentValues values = new ContentValues();
        values.put(COL_PINNED, pinned ? 1 : 0);
        getWritableDatabase().update(TABLE, values, COL_ID + " = ?", new String[]{Long.toString(id)});
    }

    public boolean revise(Entry original, String clean) {
        ContentValues values = new ContentValues();
        values.put(COL_CLEAN, clean);
        return getWritableDatabase().update(TABLE, values, "_id=? AND clean=?",
                new String[]{String.valueOf(original.id), original.clean}) == 1;
    }

    public List<Entry> all() { return page("", false, 0, -1); }

    public List<Entry> page(String term, int start, int count) {
        return page(term, false, start, count);
    }

    public List<Entry> page(String term, boolean pinnedOnly, int start, int count) {
        List<Entry> entries = new ArrayList<>();
        String safeTerm = term == null ? "" : term;
        String selection = null;
        String[] args = null;
        if (pinnedOnly && !safeTerm.isEmpty()) {
            selection = COL_PINNED + " = 1 AND (instr(lower(raw),lower(?)) OR instr(lower(clean),lower(?)))";
            args = new String[]{safeTerm, safeTerm};
        } else if (pinnedOnly) {
            selection = COL_PINNED + " = 1";
        } else if (!safeTerm.isEmpty()) {
            selection = "instr(lower(raw),lower(?)) OR instr(lower(clean),lower(?))";
            args = new String[]{safeTerm, safeTerm};
        }
        try (Cursor cursor = getReadableDatabase().query(TABLE,
                new String[]{COL_ID, COL_CREATED, COL_RAW, COL_CLEAN, COL_LANGUAGE, "delivery_state", COL_PINNED},
                selection, args, null, null,
                COL_PINNED + " DESC, " + COL_CREATED + " DESC, _id DESC",
                count < 0 ? null : start + "," + count)) {
            while (cursor.moveToNext()) {
                Entry entry = new Entry(cursor.getLong(0), cursor.getLong(1),
                        cursor.getString(2), cursor.getString(3), cursor.getString(4),
                        cursor.getInt(6) != 0);
                entry.status = cursor.getString(5);
                entries.add(entry);
            }
        }
        return entries;
    }

    public Entry find(long id) {
        try (Cursor cursor = getReadableDatabase().query(TABLE,
                new String[]{COL_ID, COL_CREATED, COL_RAW, COL_CLEAN, COL_LANGUAGE, "delivery_state", COL_PINNED},
                COL_ID + " = ?", new String[]{Long.toString(id)},
                null, null, null)) {
            if (!cursor.moveToFirst()) return null;
            Entry entry = new Entry(cursor.getLong(0), cursor.getLong(1),
                    cursor.getString(2), cursor.getString(3), cursor.getString(4),
                    cursor.getInt(6) != 0);
            entry.status = cursor.getString(5);
            return entry;
        }
    }

    public int count() {
        return queryCount(null);
    }

    public int pinnedCount() {
        return queryCount(COL_PINNED + " = 1");
    }

    private int queryCount(String where) {
        String sql = "SELECT COUNT(*) FROM " + TABLE + (where == null ? "" : " WHERE " + where);
        try (Cursor cursor = getReadableDatabase().rawQuery(sql, null)) {
            return cursor.moveToFirst() ? cursor.getInt(0) : 0;
        }
    }

    public int deleteUnpinned() {
        return getWritableDatabase().delete(TABLE, COL_PINNED + " = 0", null);
    }

    public int pruneOlderThanDays(int days) {
        if (days <= 0) return 0;
        long cutoff = System.currentTimeMillis() - days * 86_400_000L;
        return getWritableDatabase().delete(TABLE,
                COL_PINNED + " = 0 AND " + COL_CREATED + " < ?",
                new String[]{Long.toString(cutoff)});
    }

    public void delete(long id) {
        getWritableDatabase().delete(TABLE, COL_ID + " = ?", new String[]{Long.toString(id)});
    }

    public void clear() {
        getWritableDatabase().delete(TABLE, null, null);
    }
}
