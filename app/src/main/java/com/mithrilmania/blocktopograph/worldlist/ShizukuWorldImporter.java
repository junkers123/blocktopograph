package com.mithrilmania.blocktopograph.worldlist;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;

import com.mithrilmania.blocktopograph.BuildConfig;
import com.mithrilmania.blocktopograph.Log;
import com.mithrilmania.blocktopograph.R;
import com.mithrilmania.blocktopograph.shizuku.IShizukuWorldService;
import com.mithrilmania.blocktopograph.shizuku.ShizukuWorldService;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import rikka.shizuku.Shizuku;

/**
 * Imports Minecraft worlds through Shizuku. The Shizuku user service runs
 * with shell privileges and can read Android/data/com.mojang.minecraftpe,
 * which the app itself cannot open on Android 13+; it streams a world back
 * as a zip, which is extracted into the imported-worlds folder.
 */
public final class ShizukuWorldImporter {

    public interface Callback {
        void onImported(int count);

        void onError(String message);
    }

    private final Context context;
    private final Callback callback;
    private final Shizuku.UserServiceArgs args;
    private IShizukuWorldService service;
    private boolean finished;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            service = IShizukuWorldService.Stub.asInterface(binder);
            listWorlds();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            service = null;
        }
    };

    private ShizukuWorldImporter(@NonNull Context context, @NonNull Callback callback) {
        this.context = context;
        this.callback = callback;
        this.args = new Shizuku.UserServiceArgs(
                new ComponentName(context.getPackageName(), ShizukuWorldService.class.getName()))
                .daemon(false)
                .processNameSuffix("shizuku")
                .debuggable(BuildConfig.DEBUG)
                .version(6);
    }

    public static void start(@NonNull Context context, @NonNull Callback callback) {
        new ShizukuWorldImporter(context, callback).bind();
    }

    private void bind() {
        try {
            Shizuku.bindUserService(args, connection);
        } catch (Exception e) {
            Log.d(this, e);
            finishError(context.getString(R.string.shizuku_not_running));
        }
    }

    private void listWorlds() {
        new Thread(() -> {
            String[] worlds;
            try {
                worlds = service == null ? null : service.listWorlds();
            } catch (Exception e) {
                Log.d(this, e);
                worlds = null;
            }
            String[] result = worlds;
            post(() -> {
                if (result == null) {
                    finishError(context.getString(R.string.shizuku_error));
                } else if (result.length == 0) {
                    finishError(context.getString(R.string.shizuku_no_worlds));
                } else {
                    showPicker(result);
                }
            });
        }).start();
    }

    private void showPicker(@NonNull String[] worlds) {
        String[] folderNames = new String[worlds.length];
        String[] displayNames = new String[worlds.length];
        for (int i = 0; i < worlds.length; i++) {
            int tab = worlds[i].indexOf('\t');
            folderNames[i] = tab >= 0 ? worlds[i].substring(0, tab) : worlds[i];
            displayNames[i] = tab >= 0 ? worlds[i].substring(tab + 1) : worlds[i];
        }
        new AlertDialog.Builder(context)
                .setTitle(R.string.shizuku_pick_world)
                .setItems(displayNames, (dialog, which) -> importWorld(folderNames[which]))
                .setNegativeButton(android.R.string.cancel, (dialog, which) -> finish(0))
                .setOnCancelListener(dialog -> finish(0))
                .show();
    }

    private void importWorld(@NonNull String folderName) {
        File destRoot = WorldImporter.getImportedWorldsDir(context);
        File target = new File(destRoot, sanitize(folderName));
        if (target.isDirectory()) {
            // Already imported once: let the user choose between
            // overwriting the old copy and keeping both.
            new AlertDialog.Builder(context)
                    .setTitle(R.string.shizuku_import_exists_title)
                    .setMessage(R.string.shizuku_import_exists_msg)
                    .setPositiveButton(R.string.shizuku_import_overwrite,
                            (dialog, which) -> doImport(folderName, target, true))
                    .setNeutralButton(R.string.shizuku_import_copy,
                            (dialog, which) -> doImport(folderName,
                                    uniqueChild(destRoot, folderName), false))
                    .setNegativeButton(android.R.string.cancel,
                            (dialog, which) -> finish(0))
                    .setOnCancelListener(dialog -> finish(0))
                    .show();
        } else {
            doImport(folderName, target, false);
        }
    }

    private void doImport(@NonNull String folderName, @NonNull File target, boolean overwrite) {
        new Thread(() -> {
            boolean ok = false;
            try {
                ParcelFileDescriptor pfd = service == null ? null : service.openWorldZip(folderName);
                if (pfd != null) {
                    File destRoot = WorldImporter.getImportedWorldsDir(context);
                    if (!destRoot.exists() && !destRoot.mkdirs()) throw new IOException("mkdir failed");
                    if (overwrite) deleteTree(target);
                    try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pfd)) {
                        extractZip(in, target);
                    }
                    ok = new File(target, "level.dat").isFile();
                    if (!ok) deleteTree(target);
                }
            } catch (Exception e) {
                Log.d(this, e);
            }
            boolean success = ok;
            post(() -> {
                if (success) finish(1);
                else finishError(context.getString(R.string.shizuku_error));
            });
        }).start();
    }

    private static void extractZip(@NonNull InputStream in, @NonNull File target) throws IOException {
        if (!target.exists() && !target.mkdirs()) throw new IOException("mkdir failed");
        String rootPath = target.getCanonicalPath();
        byte[] buf = new byte[64 * 1024];
        try (ZipInputStream zin = new ZipInputStream(in)) {
            ZipEntry entry;
            while ((entry = zin.getNextEntry()) != null) {
                File out = new File(target, entry.getName());
                String outPath = out.getCanonicalPath();
                if (!outPath.startsWith(rootPath + File.separator) && !outPath.equals(rootPath)) {
                    throw new IOException("bad zip entry: " + entry.getName());
                }
                if (entry.isDirectory()) {
                    if (!out.exists() && !out.mkdirs()) throw new IOException("mkdir failed");
                } else {
                    File parent = out.getParentFile();
                    if (parent != null && !parent.exists() && !parent.mkdirs()) {
                        throw new IOException("mkdir failed");
                    }
                    try (OutputStream os = new FileOutputStream(out)) {
                        int len;
                        while ((len = zin.read(buf)) != -1) {
                            os.write(buf, 0, len);
                        }
                    }
                }
                zin.closeEntry();
            }
        }
    }

    @NonNull
    private static String sanitize(@NonNull String name) {
        String base = name.replaceAll("[\\\\/:*?\"<>|]", "_");
        return base.trim().isEmpty() ? "world" : base;
    }

    @NonNull
    private static File uniqueChild(@NonNull File parent, @NonNull String name) {
        String base = sanitize(name);
        File candidate = new File(parent, base);
        int i = 1;
        while (candidate.exists()) {
            candidate = new File(parent, base + "_" + i);
            i++;
        }
        return candidate;
    }

    private static void deleteTree(@NonNull File f) {
        File[] children = f.listFiles();
        if (children != null) {
            for (File child : children) deleteTree(child);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private void post(@NonNull Runnable r) {
        android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        main.post(r);
    }

    private void finish(int count) {
        if (finished) return;
        finished = true;
        unbind();
        callback.onImported(count);
    }

    private void finishError(@NonNull String message) {
        if (finished) return;
        finished = true;
        unbind();
        callback.onError(message);
    }

    private void unbind() {
        try {
            Shizuku.unbindUserService(args, connection, true);
        } catch (Exception ignored) {
        }
    }
}
