// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl.takx;

import java.util.prefs.Preferences;

/** The plugin's settings, kept with Java's preferences (the Windows registry, ~/.java on Linux). */
final class Settings {
    private final Preferences p = Preferences.userRoot().node("me/radiomesh/rfdl/takx");

    String port() { return p.get("port", ""); }
    void port(String v) { p.put("port", v); }
    boolean destGroup() { return p.getBoolean("destGroup", true); }
    void destGroup(boolean v) { p.putBoolean("destGroup", v); }
    int destId() { return p.getInt("destId", 9); }
    void destId(int v) { p.putInt("destId", v); }
    boolean allGroups() { return p.getBoolean("allGroups", true); }
    void allGroups(boolean v) { p.putBoolean("allGroups", v); }
    boolean sendPli() { return p.getBoolean("sendPli", true); }
    void sendPli(boolean v) { p.putBoolean("sendPli", v); }
    int pliIntervalS() { return Math.max(15, p.getInt("pliIntervalS", 120)); }
    void pliIntervalS(int v) { p.putInt("pliIntervalS", Math.max(15, v)); }
    boolean sendChat() { return p.getBoolean("sendChat", true); }
    void sendChat(boolean v) { p.putBoolean("sendChat", v); }
    boolean sendOther() { return p.getBoolean("sendOther", true); }
    void sendOther(boolean v) { p.putBoolean("sendOther", v); }
    boolean relay() { return p.getBoolean("relay", false); }
    void relay(boolean v) { p.putBoolean("relay", v); }
    boolean autoConnect() { return p.getBoolean("autoConnect", true); }
    void autoConnect(boolean v) { p.putBoolean("autoConnect", v); }
    boolean autoplay() { return p.getBoolean("autoplay", true); }
    void autoplay(boolean v) { p.putBoolean("autoplay", v); }
    int codecMode() { return p.getInt("codecMode", 5); }
    void codecMode(int v) { p.putInt("codecMode", v); }
    /** The local TCP port TAKX listens on for what the radio hears (loopback use only). */
    int inputPort() { return p.getInt("inputPort", 48117); }
}
