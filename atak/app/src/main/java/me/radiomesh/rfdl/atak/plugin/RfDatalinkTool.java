// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl.atak.plugin;

import android.content.Context;

import com.atak.plugins.impl.AbstractPluginTool;

import gov.tak.api.util.Disposable;
import me.radiomesh.rfdl.atak.R;
import me.radiomesh.rfdl.atak.RfDatalinkDropDown;

/** The toolbar button: opens the RF Datalink drop-down. */
public class RfDatalinkTool extends AbstractPluginTool implements Disposable {
    public RfDatalinkTool(Context context) {
        super(context,
                context.getString(R.string.app_name),
                context.getString(R.string.app_name),
                context.getResources().getDrawable(R.drawable.ic_rfdl, context.getTheme()),
                RfDatalinkDropDown.SHOW);
        PluginNativeLoader.init(context);
    }

    @Override
    public void dispose() {
    }
}
