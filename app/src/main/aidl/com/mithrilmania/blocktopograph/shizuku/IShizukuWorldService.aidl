package com.mithrilmania.blocktopograph.shizuku;

import android.os.ParcelFileDescriptor;

/**
 * Service that runs with Shizuku's shell/root privileges and reads the
 * Minecraft world folders under Android/data, which the app itself cannot
 * open on Android 13+.
 */
interface IShizukuWorldService {

    void destroy() = 16777114;

    /**
     * Lists the worlds in the Minecraft worlds folder.
     * Each entry is "folderName\tdisplayName".
     */
    String[] listWorlds() = 1;

    /**
     * Streams the given world folder as a zip archive. The caller owns the
     * returned descriptor and must close it.
     */
    ParcelFileDescriptor openWorldZip(String folderName) = 2;

    /**
     * Receives a zip archive of a world on the given descriptor (read end
     * of a pipe the caller writes to) and installs it as the named world
     * folder, after backing the current folder up next to the worlds
     * folder (btg_backups). Returns null on success, or a short error
     * description naming the step that failed.
     */
    String writeWorld(String folderName, in ParcelFileDescriptor zipIn) = 3;

    /**
     * Experiment: replaces the Minecraft "games" folder (which the shell
     * cannot write into) with a shell-owned copy, keeping the original as
     * "games_bt_backup" next to it. Returns a step-by-step report.
     */
    String prepareWritableGames() = 4;

    /**
     * Undoes prepareWritableGames(): discards the shell-owned games folder
     * and renames the backup back. Returns a report.
     */
    String restoreGamesBackup() = 5;

    /**
     * Adds group write permission (chmod -R g+w) to the prepared
     * shell-owned games folder. Returns a report.
     */
    String fixGroupWrite() = 6;
}
