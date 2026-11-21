package com.mithrilmania.blocktopograph.worldlist;

import android.content.Context;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.documentfile.provider.DocumentFile;

import com.mithrilmania.blocktopograph.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Imports worlds picked through the Storage Access Framework into the app's
 * internal storage. Since Android 11 the Minecraft world folders can no
 * longer be read through plain file paths, while the rest of the app (the
 * LevelDB engine included) works on real files; copying the picked folder
 * bridges the two.
 */
public final class WorldImporter {

    private WorldImporter() {
    }

    @NonNull
    public static File getImportedWorldsDir(@NonNull Context context) {
        return new File(context.getFilesDir(), "imported_worlds");
    }

    /**
     * Copies every world found in the picked tree into destRoot.
     * The picked tree may be a single world folder (containing level.dat) or
     * a folder containing world folders (e.g. minecraftWorlds itself).
     *
     * @return the number of worlds imported
     */
    public static int importWorlds(@NonNull Context context, @NonNull DocumentFile root,
                                   @NonNull File destRoot) {
        int count = 0;
        try {
            if (!destRoot.exists() && !destRoot.mkdirs()) return 0;
            if (root.isDirectory() && root.findFile("level.dat") != null) {
                File target = uniqueChild(destRoot, root.getName(), "world");
                if (copyTree(context, root, target)) count++;
            } else if (root.isDirectory()) {
                DocumentFile[] children = root.listFiles();
                for (DocumentFile child : children) {
                    if (child.isDirectory() && child.findFile("level.dat") != null) {
                        File target = uniqueChild(destRoot, child.getName(), "world");
                        if (copyTree(context, child, target)) count++;
                    }
                }
            }
        } catch (Exception e) {
            Log.d(WorldImporter.class, e);
        }
        return count;
    }

    @NonNull
    private static File uniqueChild(@NonNull File parent, @Nullable String name,
                                    @NonNull String fallback) {
        String base = name;
        if (base == null || base.trim().isEmpty()) base = fallback;
        base = base.replaceAll("[\\\\/:*?\"<>|]", "_");
        File candidate = new File(parent, base);
        int i = 1;
        while (candidate.exists()) {
            candidate = new File(parent, base + "_" + i);
            i++;
        }
        return candidate;
    }

    private static boolean copyTree(@NonNull Context context, @NonNull DocumentFile src,
                                    @NonNull File dst) throws IOException {
        if (src.isDirectory()) {
            if (!dst.exists() && !dst.mkdirs()) return false;
            boolean ok = true;
            for (DocumentFile child : src.listFiles()) {
                String childName = child.getName();
                if (childName == null) continue;
                if (!copyTree(context, child, new File(dst, childName))) ok = false;
            }
            return ok;
        } else if (src.isFile()) {
            Uri uri = src.getUri();
            try (InputStream in = context.getContentResolver().openInputStream(uri);
                 OutputStream out = new FileOutputStream(dst)) {
                if (in == null) return false;
                byte[] buf = new byte[64 * 1024];
                int len;
                while ((len = in.read(buf)) != -1) {
                    out.write(buf, 0, len);
                }
                return true;
            }
        }
        return false;
    }
}
