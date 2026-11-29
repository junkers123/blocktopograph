package com.mithrilmania.blocktopograph.shizuku;

import android.os.ParcelFileDescriptor;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Runs in a separate process with the Shizuku server's privileges (adb shell
 * or root), so it can read Android/data/com.mojang.minecraftpe, which is
 * off-limits to normal apps since Android 13.
 */
public class ShizukuWorldService extends IShizukuWorldService.Stub {

    // Bedrock keeps worlds in a folder named "minecraftWorlds". The
    // Android/data location is used when Minecraft's storage setting is
    // "External"; the legacy location predates the Android/data move.
    // /data/media/0 is the same storage seen without the FUSE layer:
    // through /storage/emulated/0 the shell can read other apps'
    // Android/data but cannot write there on Android 13+, while the
    // /data/media path stays writable, so it comes first.
    private static final String[] WORLDS_DIRS = {
            "/data/media/0/Android/data/com.mojang.minecraftpe/files/games/com.mojang/minecraftWorlds",
            "/mnt/pass_through/0/emulated/0/Android/data/com.mojang.minecraftpe/files/games/com.mojang/minecraftWorlds",
            "/storage/emulated/0/Android/data/com.mojang.minecraftpe/files/games/com.mojang/minecraftWorlds",
            "/storage/emulated/0/games/com.mojang/minecraftWorlds",
    };

    /** One-line access report for every candidate root, for diagnostics. */
    private static String rootsReport() {
        StringBuilder sb = new StringBuilder();
        for (String rootPath : WORLDS_DIRS) {
            File root = new File(rootPath);
            File parent = root.getParentFile();
            sb.append('\n').append(rootPath)
                    .append(" exists=").append(root.isDirectory())
                    .append(" parentWrite=").append(parent != null && parent.canWrite());
        }
        return sb.toString();
    }

    public ShizukuWorldService() {
    }

    @Override
    public void destroy() {
        System.exit(0);
    }

    @Override
    public String[] listWorlds() {
        List<String> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String rootPath : WORLDS_DIRS) {
            File root = new File(rootPath);
            File[] dirs = root.listFiles(File::isDirectory);
            if (dirs == null) continue;
            for (File dir : dirs) {
                if (!new File(dir, "level.dat").isFile()) continue;
                // The /data/media and /storage roots are the same place;
                // list each world once.
                if (!seen.add(dir.getName())) continue;
                String display = dir.getName();
                File nameFile = new File(dir, "levelname.txt");
                try {
                    String text = new String(Files.readAllBytes(nameFile.toPath()),
                            StandardCharsets.UTF_8).trim();
                    if (!text.isEmpty()) display = text;
                } catch (Exception ignored) {
                }
                out.add(dir.getName() + "\t" + display);
            }
        }
        return out.toArray(new String[0]);
    }

    @Override
    public ParcelFileDescriptor openWorldZip(String folderName) {
        // Guard against path traversal: only plain folder names are allowed.
        if (folderName == null || folderName.contains("/") || folderName.contains("..")) {
            return null;
        }
        File found = null;
        for (String rootPath : WORLDS_DIRS) {
            File candidate = new File(rootPath, folderName);
            if (candidate.isDirectory() && new File(candidate, "level.dat").isFile()) {
                found = candidate;
                break;
            }
        }
        if (found == null) return null;
        final File world = found;
        try {
            ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
            ParcelFileDescriptor readSide = pipe[0];
            ParcelFileDescriptor writeSide = pipe[1];
            Thread writer = new Thread(() -> {
                try (ZipOutputStream zos = new ZipOutputStream(
                        new BufferedOutputStream(new FileOutputStream(writeSide.getFileDescriptor())))) {
                    zipDir(world, world, zos);
                } catch (Exception ignored) {
                    // The reader sees a truncated archive and reports failure.
                }
            });
            writer.start();
            return readSide;
        } catch (IOException e) {
            return null;
        }
    }

    @Override
    public String writeWorld(String folderName, ParcelFileDescriptor zipIn) {
        if (zipIn == null) return "no stream";
        if (folderName == null || folderName.contains("/") || folderName.contains("..")) {
            closeQuietly(zipIn);
            return "bad folder name";
        }

        // Target root: prefer one that already holds this world and is
        // writable; then any root holding it; else the primary location.
        File root = null;
        File firstExisting = null;
        for (String rootPath : WORLDS_DIRS) {
            File candidate = new File(rootPath);
            if (new File(candidate, folderName).isDirectory()) {
                if (firstExisting == null) firstExisting = candidate;
                File parent = candidate.getParentFile();
                if (parent != null && parent.canWrite()) {
                    root = candidate;
                    break;
                }
            }
        }
        if (root == null) root = firstExisting;
        if (root == null) root = new File(WORLDS_DIRS[0]);
        File mojangDir = root.getParentFile();
        if (mojangDir == null) {
            closeQuietly(zipIn);
            return "no parent dir";
        }
        File target = new File(root, folderName);
        File tmp = new File(mojangDir, ".btg_tmp_" + folderName);
        File backup = null;
        boolean swapped = false;
        try {
            deleteTree(tmp);
            if (!tmp.mkdirs()) {
                closeQuietly(zipIn);
                return "cannot create temp dir " + tmp.getPath()
                        + " (canWrite=" + mojangDir.canWrite() + ")" + rootsReport();
            }
            try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(zipIn)) {
                extractZip(in, tmp);
            } catch (Exception e) {
                return "unzip failed: " + e;
            }
            if (!new File(tmp, "level.dat").isFile()) return "no level.dat in received world";

            if (!root.exists() && !root.mkdirs()) return "cannot create worlds dir";
            if (target.isDirectory()) {
                String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss",
                        java.util.Locale.US).format(new java.util.Date());
                File backupDir = new File(mojangDir, "btg_backups");
                backup = new File(backupDir, folderName + "-" + stamp);
                if (!backupDir.exists() && !backupDir.mkdirs()) {
                    return "cannot create backup dir " + backupDir.getPath();
                }
                if (!target.renameTo(backup)) {
                    try {
                        copyTree(target, backup);
                        deleteTree(target);
                    } catch (Exception e) {
                        return "backup failed: " + e;
                    }
                }
            }
            if (!tmp.renameTo(target)) {
                try {
                    copyTree(tmp, target);
                    deleteTree(tmp);
                } catch (Exception e) {
                    return "install failed: " + e;
                }
            }
            swapped = new File(target, "level.dat").isFile();
            return swapped ? null : "installed but level.dat missing";
        } catch (Exception e) {
            // Best effort: put the backup back if the swap did not finish.
            if (!swapped && backup != null && backup.isDirectory() && !target.isDirectory()) {
                //noinspection ResultOfMethodCallIgnored
                backup.renameTo(target);
            }
            return "error: " + e;
        } finally {
            deleteTree(tmp);
        }
    }

    private static void closeQuietly(ParcelFileDescriptor pfd) {
        try {
            pfd.close();
        } catch (Exception ignored) {
        }
    }

    private static void extractZip(InputStream in, File target) throws IOException {
        String rootPath = target.getCanonicalPath();
        byte[] buf = new byte[64 * 1024];
        try (java.util.zip.ZipInputStream zin = new java.util.zip.ZipInputStream(in)) {
            java.util.zip.ZipEntry entry;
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
                    try (FileOutputStream os = new FileOutputStream(out)) {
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

    private static void copyTree(File from, File to) throws IOException {
        if (from.isDirectory()) {
            if (!to.exists() && !to.mkdirs()) throw new IOException("mkdir failed");
            File[] children = from.listFiles();
            if (children != null) {
                for (File child : children) {
                    copyTree(child, new File(to, child.getName()));
                }
            }
        } else {
            try (InputStream in = new BufferedInputStream(new FileInputStream(from));
                 FileOutputStream out = new FileOutputStream(to)) {
                byte[] buf = new byte[64 * 1024];
                int len;
                while ((len = in.read(buf)) != -1) {
                    out.write(buf, 0, len);
                }
            }
        }
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] children = f.listFiles();
        if (children != null) {
            for (File child : children) deleteTree(child);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static void zipDir(File root, File dir, ZipOutputStream zos) throws IOException {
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
}
