// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl.atak.plugin;

import android.content.Context;

import com.atak.plugins.impl.AbstractPluginLifecycle;

import me.radiomesh.rfdl.atak.RfDatalinkMapComponent;

/** The plugin's entry point for ATAK before 5.x's IPlugin API (assets/plugin.xml of src/legacy). */
public class RfDatalinkLifecycle extends AbstractPluginLifecycle {
    public RfDatalinkLifecycle(Context ctx) {
        super(ctx, new RfDatalinkMapComponent());
        PluginNativeLoader.init(ctx);
    }
}
