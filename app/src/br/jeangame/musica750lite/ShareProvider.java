package br.jeangame.musica750lite;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Minimal read-only provider so a song can be shared/sent to other apps
 * without androidx FileProvider and without storage permissions.
 * Only files inside filesDir/tracks are exposed, only via per-URI grants.
 */
public class ShareProvider extends ContentProvider {
    static final String AUTHORITY = "br.jeangame.musica750lite.share";

    static Uri uriFor(String fileName) {
        return new Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath("tracks")
                .appendPath(fileName)
                .build();
    }

    private File resolve(Uri uri) throws FileNotFoundException {
        try {
            String name = uri.getLastPathSegment();
            if (name == null || name.contains("/") || name.contains("..")) {
                throw new FileNotFoundException("bad name");
            }
            File dir = new File(getContext().getFilesDir(), "tracks");
            File f = new File(dir, name);
            String dirPath = dir.getCanonicalPath();
            if (!f.getCanonicalPath().startsWith(dirPath + File.separator) || !f.isFile()) {
                throw new FileNotFoundException("not found");
            }
            return f;
        } catch (FileNotFoundException e) {
            throw e;
        } catch (Exception e) {
            throw new FileNotFoundException("error");
        }
    }

    @Override public boolean onCreate() { return true; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (mode != null && mode.contains("w")) throw new FileNotFoundException("read only");
        return ParcelFileDescriptor.open(resolve(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public String getType(Uri uri) {
        String name = uri.getLastPathSegment();
        if (name == null) return "audio/*";
        String n = name.toLowerCase(Locale.ROOT);
        if (n.endsWith(".mp3")) return "audio/mpeg";
        if (n.endsWith(".m4a") || n.endsWith(".aac")) return "audio/mp4";
        if (n.endsWith(".wav")) return "audio/wav";
        if (n.endsWith(".ogg") || n.endsWith(".opus")) return "audio/ogg";
        if (n.endsWith(".flac")) return "audio/flac";
        return "audio/*";
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                  String[] selectionArgs, String sortOrder) {
        MatrixCursor cursor = new MatrixCursor(
                new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        try {
            File f = resolve(uri);
            cursor.addRow(new Object[]{displayName(f), f.length()});
        } catch (Exception ignored) {}
        return cursor;
    }

    /** Friendly "Title.mp3" instead of the internal t_<uuid>.mp3 name. */
    private String displayName(File f) {
        try {
            File lib = new File(getContext().getFilesDir(), "library.json");
            if (lib.exists()) {
                FileInputStream in = new FileInputStream(lib);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                in.close();
                JSONObject root = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
                JSONArray arr = root.optJSONArray("tracks");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.getJSONObject(i);
                        if (f.getName().equals(o.optString("fileName"))) {
                            String title = o.optString("title", "").trim()
                                    .replaceAll("[\\\\/:*?\"<>|]", "_");
                            String name = f.getName();
                            int dot = name.lastIndexOf('.');
                            String ext = dot >= 0 ? name.substring(dot) : ".mp3";
                            if (!title.isEmpty()) return title + ext;
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        return f.getName();
    }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { return 0; }
}
