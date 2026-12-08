package app.soundcircle.android;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.net.Uri;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Holds local document references, not copies of tracks or room data. */
final class PlaylistStore {
    private static final String PREFS = "sound-circle-playlists";
    private static final int MAX_TITLE = 100;
    private static final int MAX_TRACKS = 50;
    private static final int MAX_NAME = 48;
    private final SharedPreferences prefs;
    private final ContentResolver documents;

    static final class Entry {
        /** A null URI is the built-in Night Drive sample. */
        final Uri uri;
        final String title;

        Entry(Uri uri, String title) {
            this.uri = uri;
            String label = title == null ? "" : title.trim();
            this.title = label.isEmpty() ? (uri == null ? "Night Drive" : "Local audio")
                    : label.substring(0, Math.min(label.length(), MAX_TITLE));
        }
    }

    PlaylistStore(Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        documents = context.getContentResolver();
    }

    List<String> names() {
        List<String> names = new ArrayList<>(prefs.getAll().keySet());
        names.sort(String.CASE_INSENSITIVE_ORDER.thenComparing(Comparator.naturalOrder()));
        return names;
    }

    List<Entry> load(String name) {
        if (name == null) return Collections.emptyList();
        String value = prefs.getString(name.trim(), null);
        if (value == null) return Collections.emptyList();
        List<Entry> entries = new ArrayList<>();
        try {
            JSONArray saved = new JSONArray(value);
            for (int i = 0; i < Math.min(saved.length(), MAX_TRACKS); i++) {
                JSONObject row = saved.optJSONObject(i);
                if (row == null || !row.has("uri")) continue;
                Uri uri = row.isNull("uri") ? null : Uri.parse(row.getString("uri"));
                if (uri == null || ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
                    entries.add(new Entry(uri, row.optString("title", null)));
                }
            }
        } catch (JSONException e) {
            return Collections.emptyList();
        }
        return entries;
    }

    void save(String name, List<Entry> entries) throws IOException {
        String key = checkedName(name);
        if (entries == null || entries.isEmpty()) throw new IOException("Add a track before saving.");
        if (entries.size() > MAX_TRACKS) throw new IOException("Save up to 50 tracks per playlist.");
        JSONArray saved = new JSONArray();
        Set<Uri> toKeep = new HashSet<>();
        for (Entry e : entries) {
            if (e == null) throw new IOException("This playlist contains an invalid track.");
            if (e.uri != null) {
                if (!ContentResolver.SCHEME_CONTENT.equals(e.uri.getScheme())) {
                    throw new IOException("Only tracks chosen through Android’s file picker can be saved.");
                }
                toKeep.add(e.uri);
            }
            try {
                saved.put(new JSONObject().put("title", e.title)
                        .put("uri", e.uri == null ? JSONObject.NULL : e.uri.toString()));
            } catch (JSONException e2) {
                throw new IOException("Could not save the playlist.", e2);
            }
        }
        try {
            for (UriPermission grant : documents.getPersistedUriPermissions()) {
                if (grant.isReadPermission()) toKeep.remove(grant.getUri());
            }
            for (Uri uri : toKeep) {
                documents.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
        } catch (SecurityException e) {
            throw new IOException("One or more tracks can’t be saved for later. Pick them again from Files.", e);
        }
        if (!prefs.edit().putString(key, saved.toString()).commit()) {
            throw new IOException("Could not write the playlist to this phone.");
        }
    }

    void delete(String name) throws IOException {
        if (!prefs.edit().remove(checkedName(name)).commit()) {
            throw new IOException("Could not delete the playlist.");
        }
        // Keep grants: an open room or another playlist may still use these documents.
    }

    private static String checkedName(String name) throws IOException {
        String key = name == null ? "" : name.trim();
        if (key.isEmpty() || key.length() > MAX_NAME) {
            throw new IOException("Enter a playlist name from 1 to 48 characters.");
        }
        return key;
    }
}
