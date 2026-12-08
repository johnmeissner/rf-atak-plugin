// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl.atak.plugin;

import android.content.Context;

import java.io.File;

/**
 * Loads the plugin's own native libraries. A plugin runs in ATAK's process, so System.loadLibrary would look
 * in ATAK's library directory: load by absolute path from the plugin's nativeLibraryDir instead (TAK's guidance).
 */
public final class PluginNativeLoader {
    private static String dir;

    private PluginNativeLoader() {}

    public static synchronized void init(Context pluginContext) {
        me.radiomesh.rfdl.codec.Codec2.setLoader(() -> load("rfdlcodec2"));
        if (dir == null) {
            try {
                dir = pluginContext.getPackageManager()
                        .getApplicationInfo(pluginContext.getPackageName(), 0).nativeLibraryDir;
            } catch (Exception e) {
                throw new IllegalArgumentException("can't find the plugin's nativeLibraryDir", e);
            }
        }
    }

    /** True when the library was there and loaded. */
    public static synchronized boolean load(String name) {
        if (dir == null) {
            return false;
        }
        File lib = new File(dir, System.mapLibraryName(name));
        if (!lib.exists()) {
            return false;
        }
        System.load(lib.getAbsolutePath());
        return true;
    }
}
