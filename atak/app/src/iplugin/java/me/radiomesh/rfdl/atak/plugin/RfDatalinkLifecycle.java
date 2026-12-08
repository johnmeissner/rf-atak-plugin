// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl.atak.plugin;

import com.atak.plugins.impl.AbstractPlugin;
import com.atak.plugins.impl.PluginContextProvider;

import gov.tak.api.plugin.IServiceController;
import me.radiomesh.rfdl.atak.RfDatalinkMapComponent;

/** The plugin's entry point (assets/plugin.xml). */
public class RfDatalinkLifecycle extends AbstractPlugin {
    public RfDatalinkLifecycle(IServiceController serviceController) {
        super(serviceController,
                new RfDatalinkTool(serviceController.getService(PluginContextProvider.class).getPluginContext()),
                new RfDatalinkMapComponent());
    }
}
