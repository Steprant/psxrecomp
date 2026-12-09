package io.github.psxrecomp.android;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Copies the files chosen in the Android file picker into the app's disc
 * folder and returns the image the runtime should open: a .chd, or a .cue
 * whose FILE entries are all present.
 */
final class DiscImport {
    /** A missing companion file or an unusable selection, shown to the player. */
    static final class SelectionException extends Exception {
        final String missing;

        SelectionException(String missing) {
            super(missing == null ? "no disc image selected" : "missing " + missing);
            this.missing = missing;
        }
    }

    private static final Pattern CUE_FILE =
            Pattern.compile("^\\s*FILE\\s+(?:\"([^\"]+)\"|(\\S+))\\s+\\S+\\s*$", Pattern.CASE_INSENSITIVE);

    private DiscImport() {}

    static File directory(Context context) {
        return new File(context.getFilesDir(), "discs");
    }

    static File importSelection(Context context, List<Uri> uris) throws IOException, SelectionException {
        File dir = directory(context);
        clear(dir);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        List<File> copied = new ArrayList<>();
        ContentResolver resolver = context.getContentResolver();
        for (Uri uri : uris) {
            File target = new File(dir, safeName(displayName(resolver, uri)));
            try (InputStream in = resolver.openInputStream(uri);
                 OutputStream out = new FileOutputStream(target)) {
                if (in == null) throw new IOException("cannot open " + uri);
                byte[] buffer = new byte[1 << 20];
                int n;
                while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
            }
            copied.add(target);
        }
        return chooseImage(dir, copied);
    }

    static File chooseImage(File dir, List<File> files) throws IOException, SelectionException {
        for (File file : files) {
            if (extension(file).equals("chd")) return file;
        }
        for (File file : files) {
            if (!extension(file).equals("cue")) continue;
            for (String referenced : cueFiles(file)) {
                File expected = new File(dir, referenced);
                if (expected.isFile()) continue;
                File sameName = caseInsensitive(dir, referenced);
                if (sameName == null || !sameName.renameTo(expected)) {
                    throw new SelectionException(referenced);
                }
            }
            return file;
        }
        throw new SelectionException(null);
    }

    private static List<String> cueFiles(File cue) throws IOException {
        List<String> names = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new FileReader(cue))) {
            String line;
            while ((line = reader.readLine()) != null) {
                Matcher m = CUE_FILE.matcher(line);
                if (m.matches()) {
                    String name = m.group(1) != null ? m.group(1) : m.group(2);
                    names.add(new File(name).getName());
                }
            }
        }
        return names;
    }

    private static File caseInsensitive(File dir, String name) {
        File[] entries = dir.listFiles();
        if (entries == null) return null;
        for (File entry : entries) {
            if (entry.getName().equalsIgnoreCase(name)) return entry;
        }
        return null;
    }

    private static String displayName(ContentResolver resolver, Uri uri) {
        try (Cursor cursor = resolver.query(uri, new String[] {OpenableColumns.DISPLAY_NAME},
                null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null && !name.isEmpty()) return name;
            }
        }
        String last = uri.getLastPathSegment();
        return last != null ? last : "disc";
    }

    private static String safeName(String name) {
        String base = new File(name).getName().replace('\0', '_');
        return base.isEmpty() || base.equals(".") || base.equals("..") ? "disc" : base;
    }

    private static String extension(File file) {
        String name = file.getName();
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static void clear(File dir) throws IOException {
        File[] entries = dir.listFiles();
        if (entries == null) return;
        for (File entry : entries) {
            if (entry.isDirectory()) clear(entry);
            if (!entry.delete()) throw new IOException("cannot remove " + entry);
        }
    }
}
