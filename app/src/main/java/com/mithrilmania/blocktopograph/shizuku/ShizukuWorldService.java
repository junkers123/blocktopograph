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
        if (folderName == null || folderName.contains("/") || folderName.contains("..")
                || folderName.contains("'")) {
            closeQuietly(zipIn);
            return "bad folder name";
        }

        // Everything that mutates the filesystem goes through shell
        // commands (this process runs with Shizuku's privileges), and a
        // failure reports the command's exit code and stderr verbatim.
        // Java File checks are only used to look at what we staged, never
        // to decide whether the game folders are writable.
        String staging = "/data/local/tmp/btg_stage_" + folderName;
        try {
            runShell("rm -rf " + q(staging) + " && mkdir -p " + q(staging));
        } catch (Exception e) {
            closeQuietly(zipIn);
            return "cannot stage in /data/local/tmp: " + e + "\n" + probe();
        }
        try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(zipIn)) {
            File stageDir = new File(staging);
            extractZip(in, stageDir);
            if (!new File(stageDir, "level.dat").isFile()) {
                return "no level.dat in received world";
            }
        } catch (Exception e) {
            shellQuietly("rm -rf " + q(staging));
            return "unzip failed: " + e;
        }

        // Target root: the one already holding this world, else the
        // primary (Android/data) location. (Read-side lookups are fine:
        // reading is what already works.)
        File root = null;
        for (String rootPath : WORLDS_DIRS) {
            File candidate = new File(rootPath);
            if (new File(candidate, folderName).isDirectory()) {
                root = candidate;
                break;
            }
        }
        if (root == null) root = new File(WORLDS_DIRS[2]);
        File mojangDir = root.getParentFile();
        String target = new File(root, folderName).getPath();
        String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss",
                java.util.Locale.US).format(new java.util.Date());
        String backupDir = new File(mojangDir, "btg_backups").getPath();
        String backup = new File(backupDir, folderName + "-" + stamp).getPath();
        boolean backedUp = false;
        try {
            runShell("mkdir -p " + q(root.getPath()) + " " + q(backupDir));
            if (new File(target).isDirectory()) {
                runShell("mv " + q(target) + " " + q(backup));
                backedUp = true;
            }
            try {
                runShell("cp -r " + q(staging) + " " + q(target));
            } catch (Exception cpError) {
                if (backedUp) shellQuietly("mv " + q(backup) + " " + q(target));
                return "copy into Minecraft failed: " + cpError + "\n" + probe();
            }
            runShell("test -f " + q(target + "/level.dat"));
            return null;
        } catch (Exception e) {
            if (backedUp && !new File(target).isDirectory()) {
                shellQuietly("mv " + q(backup) + " " + q(target));
            }
            return "install failed: " + e + "\n" + probe();
        } finally {
            shellQuietly("rm -rf " + q(staging));
        }
    }

    // The one layer the shell cannot write into is "files/games" itself:
    // "files" is group-writable, so the shell can rename "games" aside and
    // recreate it as a shell-owned folder (setgid keeps the group, and the
    // group has write access). The experiment below does exactly that.
    private static final String MC_FILES =
            "/storage/emulated/0/Android/data/com.mojang.minecraftpe/files";
    private static final String GAMES_DIR = MC_FILES + "/games";
    private static final String GAMES_BACKUP = MC_FILES + "/games_bt_backup";

    @Override
    public String prepareWritableGames() {
        StringBuilder report = new StringBuilder();
        try {
            report.append("id: ").append(runShell("id").trim()).append('\n');
            if (new File(GAMES_BACKUP).exists()) {
                report.append("ALREADY PREPARED: ").append(GAMES_BACKUP).append(" exists\n");
                report.append(runShell("ls -ld " + q(GAMES_DIR) + " " + q(GAMES_BACKUP)));
                return report.toString();
            }
            if (!new File(GAMES_DIR).isDirectory()) {
                return report + "games folder not found: " + GAMES_DIR + "\n" + probe();
            }
            report.append("before:\n")
                    .append(runShell("ls -ld " + q(MC_FILES) + " " + q(GAMES_DIR)));
            try {
                report.append("size: ")
                        .append(runShell("du -sm " + q(GAMES_DIR)).trim()).append('\n');
            } catch (Exception ignored) {
            }
            runShell("mv " + q(GAMES_DIR) + " " + q(GAMES_BACKUP));
            try {
                runShell("mkdir " + q(GAMES_DIR));
                runShell("cp -r " + q(GAMES_BACKUP + "/.") + " " + q(GAMES_DIR));
                // cp keeps the source modes, which deny the group write
                // access; the copies are shell-owned, so grant it back.
                runShell("chmod -R g+w " + q(GAMES_DIR));
            } catch (Exception e) {
                shellQuietly("rm -rf " + q(GAMES_DIR));
                shellQuietly("mv " + q(GAMES_BACKUP) + " " + q(GAMES_DIR));
                return report + "FAILED while copying, rolled back: " + e + "\n";
            }
            report.append("after:\n").append(runShell("ls -ld " + q(GAMES_DIR)
                    + " " + q(GAMES_DIR + "/com.mojang")
                    + " " + q(GAMES_DIR + "/com.mojang/minecraftWorlds")));
            String worlds = runShell(
                    "ls " + q(GAMES_DIR + "/com.mojang/minecraftWorlds")).trim();
            report.append("worlds: ")
                    .append(worlds.isEmpty() ? "(none)" : worlds.replace('\n', ' '))
                    .append('\n');
            String testDir = GAMES_DIR + "/com.mojang/minecraftWorlds/.btg_write_test";
            runShell("mkdir " + q(testDir) + " && rmdir " + q(testDir));
            report.append("write test: OK\n");
            return report.toString();
        } catch (Exception e) {
            return report + "FAILED: " + e + "\n" + probe();
        }
    }

    @Override
    public String fixGroupWrite() {
        StringBuilder report = new StringBuilder();
        try {
            if (!new File(GAMES_BACKUP).isDirectory()) {
                return "not prepared: no backup at " + GAMES_BACKUP + "\n" + probe();
            }
            report.append("before:\n").append(runShell("ls -ld " + q(GAMES_DIR)
                    + " " + q(GAMES_DIR + "/com.mojang")
                    + " " + q(GAMES_DIR + "/com.mojang/minecraftWorlds")));
            runShell("chmod -R g+w " + q(GAMES_DIR));
            report.append("after:\n").append(runShell("ls -ld " + q(GAMES_DIR)
                    + " " + q(GAMES_DIR + "/com.mojang")
                    + " " + q(GAMES_DIR + "/com.mojang/minecraftWorlds")));
            return report.toString();
        } catch (Exception e) {
            return report + "FAILED: " + e + "\n" + probe();
        }
    }

    @Override
    public String restoreGamesBackup() {
        StringBuilder report = new StringBuilder();
        try {
            if (!new File(GAMES_BACKUP).isDirectory()) {
                return "no backup found: " + GAMES_BACKUP + "\n" + probe();
            }
            runShell("rm -rf " + q(GAMES_DIR));
            runShell("mv " + q(GAMES_BACKUP) + " " + q(GAMES_DIR));
            report.append("restored:\n").append(runShell("ls -ld " + q(GAMES_DIR)));
            return report.toString();
        } catch (Exception e) {
            return report + "FAILED: " + e + "\n" + probe();
        }
    }

    /** Single-quote a path for /system/bin/sh. */
    private static String q(String path) {
        return "'" + path.replace("'", "'\\''") + "'";
    }

    /** Runs a shell command; throws with exit code and output on failure. */
    private static String runShell(String cmd) throws Exception {
        Process process = new ProcessBuilder("/system/bin/sh", "-c", cmd)
                .redirectErrorStream(true)
                .start();
        StringBuilder out = new StringBuilder();
        try (java.io.BufferedReader reader = new java.io.BufferedReader(
                new java.io.InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                out.append(line).append('\n');
            }
        }
        int exit = process.waitFor();
        if (exit != 0) {
            throw new Exception("exit " + exit + ": " + out.toString().trim());
        }
        return out.toString();
    }

    private static void shellQuietly(String cmd) {
        try {
            runShell(cmd);
        } catch (Exception ignored) {
        }
    }

    /** Who this service process runs as, and what the roots look like. */
    private static String probe() {
        StringBuilder sb = new StringBuilder();
        try {
            sb.append("id: ").append(runShell("id").trim()).append('\n');
        } catch (Exception e) {
            sb.append("id failed: ").append(e).append('\n');
        }
        for (String rootPath : WORLDS_DIRS) {
            try {
                String listing = runShell("ls -ld " + q(rootPath)).trim();
                sb.append(listing).append('\n');
            } catch (Exception e) {
                sb.append(rootPath).append(" -> ").append(e.getMessage()).append('\n');
            }
        }
        return sb.toString().trim();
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
