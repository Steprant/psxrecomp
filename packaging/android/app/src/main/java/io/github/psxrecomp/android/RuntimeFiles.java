package io.github.psxrecomp.android;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Copies the runtime files packed under assets/runtime (game.toml, BIOS, mods,
 * assets) to <internal storage>/runtime, where the native runtime looks for
 * them. Files written by the runtime itself (settings, saves) are left alone.
 * The copy is repeated only when the installed APK changes.
 */
final class RuntimeFiles {
    private static final String ASSET_ROOT = "runtime";
    private static final String STAMP = ".apk-stamp";

    private RuntimeFiles() {}

    static File directory(Context context) {
        return new File(context.getFilesDir(), ASSET_ROOT);
    }

    static void prepare(Context context) throws IOException {
        File root = directory(context);
        String stamp = installStamp(context);
        File stampFile = new File(root, STAMP);
        if (stampFile.isFile()) {
            String current = new String(Files.readAllBytes(stampFile.toPath()), StandardCharsets.UTF_8);
            if (current.equals(stamp)) return;
        }
        copyTree(context.getAssets(), ASSET_ROOT, root);
        try (OutputStream out = new FileOutputStream(stampFile)) {
            out.write(stamp.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static String installStamp(Context context) throws IOException {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return info.getLongVersionCode() + ":" + info.lastUpdateTime;
        } catch (PackageManager.NameNotFoundException e) {
            throw new IOException("package information unavailable", e);
        }
    }

    private static void copyTree(AssetManager assets, String path, File target) throws IOException {
        String[] children = assets.list(path);
        if (children == null || children.length == 0) {
            copyFile(assets, path, target);
            return;
        }
        if (!target.isDirectory() && !target.mkdirs()) {
            throw new IOException("cannot create " + target);
        }
        for (String child : children) {
            copyTree(assets, path + "/" + child, new File(target, child));
        }
    }

    private static void copyFile(AssetManager assets, String path, File target) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("cannot create " + parent);
        }
        File partial = new File(target.getPath() + ".part");
        try (InputStream in = assets.open(path); OutputStream out = new FileOutputStream(partial)) {
            byte[] buffer = new byte[1 << 16];
            int n;
            while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
        }
        if (!partial.renameTo(target)) {
            throw new IOException("cannot write " + target);
        }
    }
}
