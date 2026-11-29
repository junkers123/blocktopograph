package com.mithrilmania.blocktopograph.worldlist;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.documentfile.provider.DocumentFile;

import com.mithrilmania.blocktopograph.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Copies a world folder out to a user-picked folder (Storage Access
 * Framework), so the user can copy their worlds wherever they like with
 * a file manager afterwards.
 */
public final class WorldExporter {

    private WorldExporter() {
    }

    /**
     * Copies srcDir into destRoot as a new subfolder named after srcDir.
     * Returns true when every file was copied.
     */
    public static boolean exportWorld(@NonNull Context context, @NonNull File srcDir,
                                      @NonNull DocumentFile destRoot) {
        DocumentFile destDir = destRoot.findFile(srcDir.getName());
        if (destDir == null) destDir = destRoot.createDirectory(srcDir.getName());
        if (destDir == null || !destDir.isDirectory()) return false;
        return copyTree(context, srcDir, destDir);
    }

    /** Zips the contents of srcDir (level.dat at the zip root) to out. */
    public static void zipFolderTo(@NonNull File srcDir, @NonNull java.io.OutputStream out)
            throws java.io.IOException {
        try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(
                new java.io.BufferedOutputStream(out))) {
            zipDir(srcDir, srcDir, zos);
        }
    }

    private static void zipDir(@NonNull File root, @NonNull File dir,
                               @NonNull java.util.zip.ZipOutputStream zos)
            throws java.io.IOException {
        File[] files = dir.listFiles();
        if (files == null) return;
        byte[] buf = new byte[64 * 1024];
        for (File f : files) {
            if (f.isDirectory()) {
                zipDir(root, f, zos);
            } else if (f.isFile()) {
                String rel = root.toURI().relativize(f.toURI()).getPath();
                zos.putNextEntry(new java.util.zip.ZipEntry(rel));
                try (InputStream in = new FileInputStream(f)) {
                    int len;
                    while ((len = in.read(buf)) != -1) {
                        zos.write(buf, 0, len);
                    }
                }
                zos.closeEntry();
            }
        }
    }

    private static boolean copyTree(@NonNull Context context, @NonNull File src,
                                    @NonNull DocumentFile dest) {
        File[] children = src.listFiles();
        if (children == null) return false;
        byte[] buf = new byte[64 * 1024];
        for (File child : children) {
            try {
                if (child.isDirectory()) {
                    DocumentFile sub = dest.findFile(child.getName());
                    if (sub == null) sub = dest.createDirectory(child.getName());
                    if (sub == null || !sub.isDirectory()) return false;
                    if (!copyTree(context, child, sub)) return false;
                } else if (child.isFile()) {
                    DocumentFile existing = dest.findFile(child.getName());
                    if (existing != null) existing.delete();
                    DocumentFile out = dest.createFile("application/octet-stream", child.getName());
                    if (out == null) return false;
                    try (InputStream in = new FileInputStream(child);
                         OutputStream os = context.getContentResolver()
                                 .openOutputStream(out.getUri(), "w")) {
                        if (os == null) return false;
                        int len;
                        while ((len = in.read(buf)) != -1) {
                            os.write(buf, 0, len);
                        }
                    }
                }
            } catch (Exception e) {
                Log.d(WorldExporter.class.getSimpleName(), e);
                return false;
            }
        }
        return true;
    }
}
