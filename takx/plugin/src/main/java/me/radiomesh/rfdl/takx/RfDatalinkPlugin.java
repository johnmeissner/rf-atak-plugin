// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl.takx;

import gov.tak.api.comms.commo.ICommonCommoManager;
import gov.tak.api.comms.commo.ICotSendListener;
import gov.takx.api.plugin.annotations.AppPlugin;
import gov.takx.api.plugin.annotations.PluginDescriptor;
import gov.takx.api.plugin.annotations.PluginSpecification;
import gov.takx.api.plugin.app.AAppPlugin;
import gov.takx.api.plugin.app.IAppPluginManager.AutoStartMode;
import gov.takx.api.ui.ComponentPosition;
import gov.takx.api.ui.IUISpaceManager;
import gov.takx.platform.ui.ComponentDescriptorBuilder;
import jakarta.inject.Inject;

import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;

import javax.swing.SwingUtilities;

import me.radiomesh.rfdl.CotBuilder;
import me.radiomesh.rfdl.CotPolicy;
import me.radiomesh.rfdl.Datalink;
import me.radiomesh.rfdl.Ipv4;
import me.radiomesh.rfdl.VoiceMessage;
import me.radiomesh.rfdl.codec.Codec2;

/**
 * RF Datalink for TAKX: what TAKX sends (its position, chat, markers) is offered to the radio; what the radio hears
 * goes into TAKX through a TCP input on the loopback, so it is handled exactly like CoT from the network (map, chat).
 */
@AppPlugin(
        descriptor = @PluginDescriptor(
                name = "RF Datalink",
                description = "CoT, chat, voice messages and DMR text over a RadioFoundry DMR radio (DM-32UV) on its USB programming cable",
                vendor = "johnmeissner",
                copyright = "MIT licence; Codec2 LGPL 2.1"),
        spec = @PluginSpecification(
                family = "RF Datalink",
                type = "RF Datalink",
                version = BuildInfo.VERSION,
                iconPath = "me/radiomesh/rfdl/takx/rfdl.png"),
        autoStartMode = AutoStartMode.start)
public class RfDatalinkPlugin extends AAppPlugin implements Datalink.Listener {
    private static final Logger LOG = Logger.getLogger("RfDatalink");

    @Inject
    ICommonCommoManager commo;

    @Inject
    IUISpaceManager ui;

    final Settings settings = new Settings();
    private Datalink link;
    private RfDatalinkPanel panel;
    private URI input;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "rfdl-takx");
        t.setDaemon(true);
        return t;
    });
    private final Map<Integer, String> callsigns = new ConcurrentHashMap<>();
    private volatile String selfUid = "";
    private volatile String selfCallsign = "";

    private final ICotSendListener sendListener = this::offer;

    @Override
    public void start() throws Exception {
        NativeLoader.install();
        link = new Datalink(this);
        applySettings();
        commo.addCotSendListener(sendListener);
        input = URI.create("tcp://0.0.0.0:" + settings.inputPort());
        try {
            commo.addInput(input, false);
        } catch (RuntimeException e) {
            input = null;
            log("can't open TAKX's input on TCP " + settings.inputPort() + ": " + e.getMessage());
        }
        SwingUtilities.invokeAndWait(() -> {
            panel = new RfDatalinkPanel(this);
            ui.addComponent(new ComponentDescriptorBuilder(panel, "RF Datalink")
                    .setIcon(RfDatalinkPlugin.class.getResource("rfdl.png"))
                    .setTooltipText("RF Datalink: TAK over a DMR radio")
                    .setComponentPosition(ComponentPosition.RIGHT)
                    .setToolbarButtonVisible(true)
                    .build(), panel);
        });
        if (!Codec2.available()) {
            log("Codec2 library didn't load (" + Codec2.loadError() + "): voice messages are off");
        }
        String last = settings.port();
        if (settings.autoConnect() && !last.isEmpty()
                && SerialPortIo.ports().stream().anyMatch(p -> p[0].equalsIgnoreCase(last))) {
            connect(last);
        }
    }

    @Override
    public void stop() throws Exception {
        if (link == null) {
            return;
        }
        commo.removeCotSendListener(sendListener);
        if (input != null) {
            commo.removeInput(input);
            input = null;
        }
        Datalink l = link;
        worker.execute(l::shutdown);
        if (panel != null) {
            RfDatalinkPanel p = panel;
            SwingUtilities.invokeLater(() -> ui.removeComponent(p));
            panel = null;
        }
        link = null;
    }

    @Override
    public void shutdown() throws Exception {
        stop();
        worker.shutdown();
    }

    // ── settings and connection ──

    Datalink link() {
        return link;
    }

    void applySettings() {
        Settings s = settings;
        link.setDestination(new Datalink.Destination(s.destGroup(), s.destId()));
        link.setAcceptAllGroups(s.allGroups());
        link.policy.sendPli = s.sendPli();
        link.policy.pliIntervalS = s.pliIntervalS();
        link.policy.sendChat = s.sendChat();
        link.policy.sendOther = s.sendOther();
    }

    void connect(String port) {
        worker.execute(() -> {
            try {
                SerialPortIo io = new SerialPortIo(port);
                settings.port(port);
                log("cable: " + port + ", " + SerialPortIo.BAUD + " baud");
                link.connect(io);
            } catch (Exception e) {
                log("can't open " + port + ": " + e.getMessage());
                state(Datalink.State.DISCONNECTED, "can't open " + port);
            }
        });
    }

    void disconnect() {
        worker.execute(link::disconnect);
    }

    String selfUid() {
        return selfUid;
    }

    String selfCallsign() {
        return selfCallsign;
    }

    // ── TAKX to radio ──

    private void offer(String xml) {
        Datalink l = link;
        if (xml == null || l == null) {
            return;
        }
        // Our own position report is the event with a takv detail: its UID and callsign are ours.
        if (xml.contains("<takv") && CotPolicy.type(xml).startsWith("a-")) {
            selfUid = CotPolicy.uid(xml);
            String cs = CotBuilder.callsign(xml);
            if (cs != null) {
                selfCallsign = cs;
            }
        }
        if (l.state() == Datalink.State.CONNECTED) {
            try {
                l.sendCot(xml, selfUid);
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "offer", e);
            }
        }
    }

    // ── radio to TAKX ──

    /** Hand an event to TAKX: written to its loopback TCP input, as a network peer would. */
    private void dispatch(String xml) {
        worker.execute(() -> {
            if (input != null) {
                try (Socket s = new Socket()) {
                    s.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), settings.inputPort()), 2000);
                    OutputStream out = s.getOutputStream();
                    out.write(xml.getBytes(StandardCharsets.UTF_8));
                    out.flush();
                } catch (Exception e) {
                    log("TAKX didn't take an event: " + e.getMessage());
                }
            }
            if (settings.relay()) {
                try {
                    commo.broadcastCoT(xml);
                } catch (Exception e) {
                    log("relay: " + e.getMessage());
                }
            }
        });
    }

    String nameOf(int dmrId) {
        String c = callsigns.get(dmrId);
        return c != null ? c : "DMR " + dmrId;
    }

    @Override
    public void state(Datalink.State s, String detail) {
        log(s + ": " + detail);
        RfDatalinkPanel p = panel;
        if (p != null) {
            p.showState(s, detail);
        }
    }

    @Override
    public void cot(String xml, int senderId) {
        String cs = CotBuilder.callsign(xml);
        if (cs != null && !cs.isEmpty()) {
            callsigns.put(senderId, cs);
        }
        String type = CotPolicy.type(xml);
        log("from " + nameOf(senderId) + ": " + (CotPolicy.isChat(type) ? "chat" : type));
        dispatch(CotPolicy.mark(xml, senderId));
    }

    @Override
    public void voice(VoiceMessage m, int senderId) {
        if (!m.callsign.isEmpty()) {
            callsigns.put(senderId, m.callsign);
        }
        String who = m.callsign.isEmpty() ? nameOf(senderId) : m.callsign;
        log("voice message from " + who + ", " + m.durationMs() / 1000.0 + " s");
        RfDatalinkPanel p = panel;
        if (p != null) {
            p.addVoice(m, who);
        }
        String uid = m.uid.isEmpty() ? CotBuilder.dmrUid(senderId) : m.uid;
        dispatch(CotBuilder.geoChat(uid, who, "[voice message, " + Math.round(m.durationMs() / 1000.0)
                + " s: play it in RF Datalink]", System.currentTimeMillis(), senderId));
        if (settings.autoplay() && Codec2.available()) {
            play(m);
        }
    }

    void play(VoiceMessage m) {
        Thread t = new Thread(() -> {
            try {
                DesktopVoice.play(m);
            } catch (Exception e) {
                log("can't play: " + e.getMessage());
            }
        }, "rfdl-play");
        t.setDaemon(true);
        t.start();
    }

    @Override
    public void text(String text, int senderId, int dstIp, boolean tms) {
        String to = Ipv4.isGroup(dstIp) ? "TG " + Ipv4.idOf(dstIp) : "me";
        log("DMR text from " + nameOf(senderId) + " to " + to + ": " + text);
        dispatch(CotBuilder.geoChat(CotBuilder.dmrUid(senderId), nameOf(senderId),
                (Ipv4.isGroup(dstIp) ? "[TG " + Ipv4.idOf(dstIp) + "] " : "") + text, System.currentTimeMillis(), senderId));
    }

    @Override
    public void incoming(int senderId, int type, int have, int count) {
        RfDatalinkPanel p = panel;
        if (p != null) {
            p.showIncoming(nameOf(senderId), type, have, count);
        }
    }

    @Override
    public void log(String line) {
        LOG.info(line);
        RfDatalinkPanel p = panel;
        if (p != null) {
            p.appendLog(line);
        }
    }
}
