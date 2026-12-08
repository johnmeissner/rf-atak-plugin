// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl.takx;

import com.atakmap.commoncommo.CommoException;
import gov.tak.api.comms.commo.ICommonCommoManager;
import gov.tak.api.comms.commo.ICotSendListener;
import gov.takx.api.toolbar.IToolbarButton;
import gov.takx.api.ui.IUISpaceManager;
import gov.takx.platform.ui.ComponentDescriptor;

import java.awt.Component;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

import me.radiomesh.rfdl.CotPolicy;
import me.radiomesh.rfdl.Datalink;
import me.radiomesh.rfdl.FakeRadio;
import me.radiomesh.rfdl.Ipv4;
import me.radiomesh.rfdl.Rfdl;

/**
 * The TAKX plugin's glue, headless: the real plugin class with fake TAKX services (a commo manager whose TCP input
 * is a real local socket, a UI space) and a simulated RadioFoundry radio. No test framework, like the core's tests.
 */
public final class PluginGlueTest {
    static int failed;

    static final class FakeCommo implements ICommonCommoManager {
        final List<ICotSendListener> listeners = new CopyOnWriteArrayList<>();
        final List<String> received = new CopyOnWriteArrayList<>();
        final List<String> broadcast = new CopyOnWriteArrayList<>();
        ServerSocket server;
        URI input;

        @Override
        public void addCotSendListener(ICotSendListener l) {
            listeners.add(l);
        }

        @Override
        public void removeCotSendListener(ICotSendListener l) {
            listeners.remove(l);
        }

        @Override
        public void addInput(URI uri, boolean generic) {
            input = uri;
            try {
                server = new ServerSocket(uri.getPort(), 10, InetAddress.getLoopbackAddress());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            Thread t = new Thread(() -> {
                while (!server.isClosed()) {
                    try (Socket s = server.accept(); InputStream in = s.getInputStream()) {
                        ByteArrayOutputStream b = new ByteArrayOutputStream();
                        in.transferTo(b);
                        received.add(b.toString(StandardCharsets.UTF_8));
                    } catch (Exception e) {
                        return;
                    }
                }
            });
            t.setDaemon(true);
            t.start();
        }

        @Override
        public void removeInput(URI uri) {
            try {
                server.close();
            } catch (Exception ignored) {
                // closing
            }
            input = null;
        }

        @Override
        public void broadcastCoT(String cot) throws CommoException {
            broadcast.add(cot);
            for (ICotSendListener l : listeners) {
                l.cotMessageSent(cot);   // TAKX tells send listeners about its own broadcasts too
            }
        }

        void takxSends(String xml) {
            for (ICotSendListener l : listeners) {
                l.cotMessageSent(xml);
            }
        }
    }

    static final class FakeUi implements IUISpaceManager {
        final List<Component> added = new CopyOnWriteArrayList<>();

        @Override
        public IToolbarButton addComponent(ComponentDescriptor d, Component c) {
            added.add(c);
            return null;
        }

        @Override
        public void removeComponent(Component c) {
            added.remove(c);
        }

        @Override
        public void showComponent(Component c) {
        }
    }

    static final String PLI = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><event version=\"2.0\" uid=\"TAKX-1234\" "
            + "type=\"a-f-G-U-C\" time=\"2026-12-08T20:00:00.000Z\" start=\"2026-12-08T20:00:00.000Z\" "
            + "stale=\"2026-12-08T20:06:00.000Z\" how=\"m-g\"><point lat=\"44.81\" lon=\"-88.04\" hae=\"200\" ce=\"10\" le=\"10\"/>"
            + "<detail><takv platform=\"TAKX\" version=\"5.8.1\"/><contact callsign=\"KD9TAKX\" endpoint=\"*:-1:stcp\"/>"
            + "<__group name=\"Cyan\" role=\"Team Member\"/></detail></event>";

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        java.util.prefs.Preferences.userRoot().node("me/radiomesh/rfdl/takx").putBoolean("autoplay", false);

        FakeCommo commo = new FakeCommo();
        FakeUi ui = new FakeUi();
        RfDatalinkPlugin plugin = new RfDatalinkPlugin();
        plugin.commo = commo;
        plugin.ui = ui;
        plugin.start();
        check(ui.added.size() == 1, "the panel is added to TAKX's UI");
        check(commo.listeners.size() == 1, "a send listener is registered");
        check(commo.input != null && commo.input.toString().startsWith("tcp://"), "a TCP input is added: " + commo.input);

        // Two radios on the air: the plugin's, and another station's (a bare datalink).
        List<FakeRadio> radios = new CopyOnWriteArrayList<>();
        FakeRadio.Air air = (from, dst, sp, dp, payload) -> {
            for (FakeRadio r : radios) {
                if (r != from) {
                    r.heard(from.dmrId, dst, sp, dp, payload);
                }
            }
        };
        FakeRadio mine = new FakeRadio(3100001, air), theirs = new FakeRadio(3100002, air);
        radios.add(mine);
        radios.add(theirs);
        List<String> heardThere = new CopyOnWriteArrayList<>();
        Datalink other = new Datalink(new Datalink.Listener() {
            @Override
            public void state(Datalink.State s, String d) {
            }

            @Override
            public void cot(String xml, int sender) {
                heardThere.add(xml);
            }

            @Override
            public void voice(me.radiomesh.rfdl.VoiceMessage m, int sender) {
            }

            @Override
            public void text(String t, int sender, int dst, boolean tms) {
            }

            @Override
            public void incoming(int s, int t, int h, int c) {
            }

            @Override
            public void log(String l) {
            }
        });
        plugin.link().connect(mine);
        other.connect(theirs);
        await("both linked", () -> plugin.link().state() == Datalink.State.CONNECTED
                && other.state() == Datalink.State.CONNECTED);

        // TAKX sends its position: it goes over the air, and the plugin learns our UID and callsign from it.
        commo.takxSends(PLI);
        await("TAKX's PLI on the other station", () -> heardThere.size() == 1);
        check(heardThere.get(0).contains("uid=\"TAKX-1234\""), "the PLI arrived whole");
        check(!heardThere.get(0).contains("<takv"), "slimmed for the air");
        check("TAKX-1234".equals(plugin.selfUid()) && "KD9TAKX".equals(plugin.selfCallsign()), "learned our identity");

        // The other station sends a chat: it arrives in TAKX through the TCP input, marked as from the radio.
        String chat = PLI.replace("TAKX-1234", "GeoChat.OTHER.All Chat Rooms.1").replace("a-f-G-U-C", "b-t-f")
                .replace("<takv platform=\"TAKX\" version=\"5.8.1\"/>", "<remarks>hello over RF</remarks>");
        other.sendCotNow(chat);
        await("the chat at TAKX's input", () -> commo.received.size() == 1);
        String in = commo.received.get(0);
        check(in.contains("hello over RF") && CotPolicy.fromRadio(in), "chat delivered and marked: " + in);

        // What came from the radio is never sent back to it when TAKX passes it on.
        int before = heardThere.size();
        commo.takxSends(in);
        Thread.sleep(500);
        check(heardThere.size() == before, "not echoed back over the radio");

        // A DMR text from a plain radio shows up as a chat line.
        plugin.text("RADIO CHECK", 3100002, Ipv4.groupIp(9), false);
        await("the DMR text as chat", () -> commo.received.size() == 2);
        check(commo.received.get(1).contains("[TG 9] RADIO CHECK") && commo.received.get(1).contains("b-t-f"),
                "GeoChat for the DMR text");

        check(Rfdl.PORT == 17400, "protocol port");
        plugin.shutdown();
        check(commo.listeners.isEmpty() && commo.input == null, "stop removes the listener and the input");
        check(ui.added.isEmpty() || waitEmpty(ui), "stop removes the panel");
        other.shutdown();
        System.out.println(failed == 0 ? "takx glue ok" : failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }

    static boolean waitEmpty(FakeUi ui) throws InterruptedException {
        for (int i = 0; i < 50 && !ui.added.isEmpty(); i++) {
            Thread.sleep(20);
        }
        return ui.added.isEmpty();
    }

    static void check(boolean c, String what) {
        System.out.println((c ? "ok   " : "FAIL ") + what);
        if (!c) {
            failed++;
        }
    }

    static void await(String what, BooleanSupplier c) throws InterruptedException {
        long end = System.currentTimeMillis() + 15_000;
        while (!c.getAsBoolean()) {
            if (System.currentTimeMillis() > end) {
                System.out.println("FAIL timed out waiting for " + what);
                System.exit(1);
            }
            Thread.sleep(20);
        }
        System.out.println("ok   " + what);
    }
}
