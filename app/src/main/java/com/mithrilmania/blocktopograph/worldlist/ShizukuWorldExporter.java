package com.mithrilmania.blocktopograph.worldlist;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;

import androidx.annotation.NonNull;

import com.mithrilmania.blocktopograph.BuildConfig;
import com.mithrilmania.blocktopograph.Log;
import com.mithrilmania.blocktopograph.R;
import com.mithrilmania.blocktopograph.shizuku.IShizukuWorldService;
import com.mithrilmania.blocktopograph.shizuku.ShizukuWorldService;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import rikka.shizuku.Shizuku;

/**
 * Writes an (edited) imported world back into Minecraft's world folder
 * through Shizuku. The app zips the world into a pipe; the Shizuku user
 * service extracts it, backs the current game world up into
 * games/com.mojang/btg_backups, and swaps the new copy in.
 */
public final class ShizukuWorldExporter {

    public interface Callback {
        void onExported();

        void onError(String message);
    }

    private final Context context;
    private final Callback callback;
    private final File worldFolder;
    private final Shizuku.UserServiceArgs args;
    private IShizukuWorldService service;
    private boolean finished;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            service = IShizukuWorldService.Stub.asInterface(binder);
            export();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            service = null;
        }
    };

    private ShizukuWorldExporter(@NonNull Context context, @NonNull File worldFolder,
                                 @NonNull Callback callback) {
        this.context = context;
        this.worldFolder = worldFolder;
        this.callback = callback;
        this.args = new Shizuku.UserServiceArgs(
                new ComponentName(context.getPackageName(), ShizukuWorldService.class.getName()))
                .daemon(false)
                .processNameSuffix("shizuku")
                .debuggable(BuildConfig.DEBUG)
                .version(3);
    }

    public static void start(@NonNull Context context, @NonNull File worldFolder,
                             @NonNull Callback callback) {
        new ShizukuWorldExporter(context, worldFolder, callback).bind();
    }

    private void bind() {
        try {
            Shizuku.bindUserService(args, connection);
        } catch (Exception e) {
            Log.d(this, e);
            finishError(context.getString(R.string.shizuku_not_running));
        }
    }

    private void export() {
        new Thread(() -> {
            String error = null;
            try {
                ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
                ParcelFileDescriptor readSide = pipe[0];
                ParcelFileDescriptor writeSide = pipe[1];
                Thread writer = new Thread(() -> {
                    try (ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(
                            new FileOutputStream(writeSide.getFileDescriptor())))) {
                        zipDir(worldFolder, worldFolder, zos);
                    } catch (Exception e) {
                        Log.d(this, e);
                    }
                });
                writer.setDaemon(true);
                writer.start();
                if (service == null) {
                    error = "service unavailable";
                } else {
                    error = service.writeWorld(worldFolder.getName(), readSide);
                }
                // No join: if the service stopped reading early, the writer
                // unblocks when unbind() kills the service process.
                readSide.close();
            } catch (Exception e) {
                Log.d(this, e);
                error = String.valueOf(e);
            }
            String failure = error;
            post(() -> {
                if (failure == null) finish();
                else finishError(context.getString(R.string.shizuku_writeback_failed)
                        + ": " + failure);
            });
        }).start();
    }

    private static void zipDir(@NonNull File root, @NonNull File dir,
                               @NonNull ZipOutputStream zos) throws java.io.IOException {
        File[] files = dir.listFiles();
        if (files == null) return;
        byte[] buf = new byte[64 * 1024];
        for (File f : files) {
            if (f.isDirectory()) {
                zipDir(root, f, zos);
            } else if (f.isFile()) {
                String rel = root.toURI().relativize(f.toURI()).getPath();
                zos.putNextEntry(new ZipEntry(rel));
                try (InputStream in = new BufferedInputStream(new FileInputStream(f))) {
                    int len;
                    while ((len = in.read(buf)) != -1) {
                        zos.write(buf, 0, len);
                    }
                }
                zos.closeEntry();
            }
        }
    }

    private void post(@NonNull Runnable r) {
        new android.os.Handler(android.os.Looper.getMainLooper()).post(r);
    }

    private void finish() {
        if (finished) return;
        finished = true;
        unbind();
        callback.onExported();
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
