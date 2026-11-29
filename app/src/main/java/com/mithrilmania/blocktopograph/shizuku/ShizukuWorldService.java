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
    private static final String[] WORLDS_DIRS = {
            "/storage/emulated/0/Android/data/com.mojang.minecraftpe/files/games/com.mojang/minecraftWorlds",
            "/storage/emulated/0/games/com.mojang/minecraftWorlds",
    };

    public ShizukuWorldService() {
    }

    @Override
    public void destroy() {
        System.exit(0);
    }

    @Override
    public String[] listWorlds() {
        List<String> out = new ArrayList<>();
        for (String rootPath : WORLDS_DIRS) {
            File root = new File(rootPath);
            File[] dirs = root.listFiles(File::isDirectory);
            if (dirs == null) continue;
            for (File dir : dirs) {
                if (!new File(dir, "level.dat").isFile()) continue;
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
