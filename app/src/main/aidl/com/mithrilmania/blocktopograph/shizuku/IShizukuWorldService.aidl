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
}
