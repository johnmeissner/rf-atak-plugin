// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The core's tests, with no test framework so they run anywhere a JDK is: {@code java CoreTests [vectors.txt]}.
 * With a file argument it also writes the cross-language test vectors the C# tests check.
 */
public final class CoreTests {
    static int passed, failed;

    static final String PLI = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<event version=\"2.0\" uid=\"ANDROID-1a2b3c4d5e6f7a8b\" type=\"a-f-G-U-C\" time=\"2026-12-07T19:30:01.123Z\" "
            + "start=\"2026-12-07T19:30:01.123Z\" stale=\"2026-12-07T19:36:16.123Z\" how=\"h-e\">"
            + "<point lat=\"44.8113371\" lon=\"-88.0471452\" hae=\"221.4\" ce=\"9.9\" le=\"9999999.0\"/>"
            + "<detail><takv device=\"SAMSUNG SM-G736U1\" platform=\"ATAK-CIV\" os=\"34\" version=\"5.6.0.12 (6a0bd8c5)[playstore].1736447112-CIV\"/>"
            + "<contact endpoint=\"*:-1:stcp\" callsign=\"KD9XYZ\"/><uid Droid=\"KD9XYZ\"/>"
            + "<precisionlocation altsrc=\"GPS\" geopointsrc=\"GPS\"/><__group role=\"Team Member\" name=\"Cyan\"/>"
            + "<status battery=\"87\"/><track course=\"231.6\" speed=\"0.4\"/></detail></event>";

    static final String CHAT = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<event version=\"2.0\" uid=\"GeoChat.ANDROID-1a2b3c4d5e6f7a8b.All Chat Rooms.4f0b3c9e-1d2a-4c55-9a8e-0b7c6d5e4f3a\" "
            + "type=\"b-t-f\" time=\"2026-12-07T19:31:00.000Z\" start=\"2026-12-07T19:31:00.000Z\" stale=\"2026-12-08T19:31:00.000Z\" how=\"h-g-i-g-o\">"
            + "<point lat=\"44.8113371\" lon=\"-88.0471452\" hae=\"221.4\" ce=\"9.9\" le=\"9999999.0\"/><detail>"
            + "<__chat parent=\"RootContactGroup\" groupOwner=\"false\" messageId=\"4f0b3c9e-1d2a-4c55-9a8e-0b7c6d5e4f3a\" "
            + "chatroom=\"All Chat Rooms\" id=\"All Chat Rooms\" senderCallsign=\"KD9XYZ\">"
            + "<chatgrp uid0=\"ANDROID-1a2b3c4d5e6f7a8b\" uid1=\"All Chat Rooms\" id=\"All Chat Rooms\"/></__chat>"
            + "<link uid=\"ANDROID-1a2b3c4d5e6f7a8b\" type=\"a-f-G-U-C\" relation=\"p-p\"/>"
            + "<remarks source=\"BAO.F.ATAK.ANDROID-1a2b3c4d5e6f7a8b\" to=\"All Chat Rooms\" time=\"2026-12-07T19:31:00.000Z\">"
            + "Moving to the north ridge, ETA 15 min</remarks><__serverdestination destinations=\"0.0.0.0:4242:tcp:ANDROID-1a2b3c4d5e6f7a8b\"/>"
            + "<marti><dest callsign=\"All Chat Rooms\"/></marti></detail></event>";

    public static void main(String[] args) throws Exception {
        test("HDLC FCS check value", CoreTests::fcs);
        test("HDLC frame round trip with escapes", CoreTests::hdlcRoundTrip);
        test("IPv4/UDP build and parse", CoreTests::udp);
        test("DMR addresses", CoreTests::addresses);
        test("fragment and reassemble", CoreTests::fragments);
        test("reassembler reports a gap once the sender is quiet", CoreTests::gaps);
        test("CoT compression with the dictionary", CoreTests::cot);
        test("CoT slim and mark", CoreTests::slimMark);
        test("CoT policy", CoreTests::policy);
        test("voice message container", CoreTests::voice);
        test("GeoChat builder", CoreTests::geoChat);
        test("DMR text formats", CoreTests::text);
        test("air time estimate and pacing", CoreTests::pacing);
        test("PPP negotiates with a radio", CoreTests::pppNegotiates);
        test("two datalinks over the air: CoT, voice, text", CoreTests::endToEnd);
        test("a lost piece is asked for again and arrives", CoreTests::repairEndToEnd);
        if (args.length > 0) {
            writeVectors(new File(args[0]));
            System.out.println("vectors written to " + args[0]);
        }
        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) {
            System.exit(1);
        }
    }

    interface Body {
        void run() throws Exception;
    }

    static void test(String name, Body b) {
        try {
            b.run();
            passed++;
            System.out.println("ok   " + name);
        } catch (Throwable t) {
            failed++;
            System.out.println("FAIL " + name + ": " + t);
            t.printStackTrace(System.out);
        }
    }

    static void check(boolean c, String what) {
        if (!c) {
            throw new AssertionError(what);
        }
    }

    static void eq(Object a, Object b, String what) {
        if (a == null ? b != null : !a.equals(b)) {
            throw new AssertionError(what + ": expected <" + b + "> got <" + a + ">");
        }
    }

    // ── units ──

    static void fcs() {
        byte[] s = "123456789".getBytes(StandardCharsets.US_ASCII);
        // RFC 1662's FCS-16 (CRC-16/X-25) check value: 0x906E after the final complement.
        eq(Hdlc.fcs16(s, 0, s.length, 0xFFFF) ^ 0xFFFF, 0x906E, "check value");
    }

    static void hdlcRoundTrip() {
        byte[] info = new byte[300];
        for (int i = 0; i < info.length; i++) {
            info[i] = (byte) i;
        }
        byte[] f = Hdlc.encode(Ppp.PROTO_IP, info);
        for (int i = 1; i < f.length - 1; i++) {
            check((f[i] & 0xFF) >= 0x20 && f[i] != 0x7E, "control or flag byte inside the frame at " + i);
        }
        List<byte[]> got = new ArrayList<>();
        Hdlc.Decoder d = new Hdlc.Decoder(700, (p, data) -> {
            eq(p, Ppp.PROTO_IP, "protocol");
            got.add(data);
        });
        byte[] two = new byte[f.length * 2 + 3];
        System.arraycopy(f, 0, two, 0, f.length);
        System.arraycopy(f, 0, two, f.length, f.length);
        two[two.length - 3] = 0x31;   // noise between frames
        two[two.length - 2] = 0x32;
        two[two.length - 1] = 0x7E;
        for (int i = 0; i < two.length; i += 7) {
            d.input(two, i, Math.min(7, two.length - i));
        }
        eq(got.size(), 2, "frames");
        check(Arrays.equals(got.get(0), info), "info round trip");
        eq(d.badFrames(), 1, "the noise counts as one bad frame");
        byte[] bad = f.clone();
        bad[10] ^= 1;
        d.input(bad, 0, bad.length);
        eq(got.size(), 2, "a bad FCS isn't delivered");
    }

    static void udp() {
        byte[] payload = "hello radio".getBytes(StandardCharsets.US_ASCII);
        byte[] p = Ipv4.udp(Ipv4.radioIp(3100001) + (1 << 24), Ipv4.groupIp(91), 17400, 17400, payload, 0x1234);
        eq(Ipv4.checksum(p, 0, 20, 0), 0xFFFF, "header checksum");
        Ipv4.Udp u = Ipv4.parseUdp(p);
        check(u != null, "parses");
        eq(Ipv4.str(u.src), "13.47.77.97", "source");
        eq(Ipv4.str(u.dst), "225.0.0.91", "destination");
        eq(u.dstPort, 17400, "port");
        check(Arrays.equals(u.payload, payload), "payload");
        p[30] ^= 1;
        check(Ipv4.parseUdp(p) != null, "UDP checksum isn't checked (the radio did)");
        p[11] ^= 1;
        check(Ipv4.parseUdp(p) == null, "a bad header checksum is dropped");
    }

    static void addresses() {
        eq(Ipv4.str(Ipv4.radioIp(9991234)), "12.152.116.66", "radio address as in usb-network.md");
        eq(Ipv4.str(Ipv4.groupIp(3100)), "225.0.12.28", "talkgroup");
        eq(Ipv4.idOf(Ipv4.radioIp(9991234)), 9991234, "ID back");
    }

    static void fragments() {
        Random r = new Random(1);
        for (int len : new int[] {0, 1, 533, 534, 535, 1068, 5000, Rfdl.MAX_MESSAGE}) {
            byte[] m = new byte[len];
            r.nextBytes(m);
            List<Rfdl.Datagram> parts = Rfdl.fragment(Rfdl.TYPE_VOICE, 77, m);
            for (Rfdl.Datagram d : parts) {
                check(d.encode().length <= Rfdl.MAX_DATAGRAM, "datagram over the limit");
            }
            List<Rfdl.Datagram> shuffled = new ArrayList<>(parts);
            Collections.shuffle(shuffled, r);
            Rfdl.Reassembler ra = new Rfdl.Reassembler(5000, 60000, 2);
            Rfdl.Reassembler.Complete c = null;
            for (Rfdl.Datagram d : shuffled) {
                Rfdl.Datagram back = Rfdl.Datagram.decode(d.encode());
                Rfdl.Reassembler.Complete x = ra.add(42, back, 0);
                if (x != null) {
                    check(c == null, "completed twice");
                    c = x;
                }
            }
            check(c != null, "complete (" + len + ")");
            check(Arrays.equals(c.message, m), "same bytes (" + len + ")");
            eq(c.type, Rfdl.TYPE_VOICE, "type");
            check(ra.add(42, parts.get(0), 1) == null, "a duplicate after completion is dropped");
        }
        boolean threw = false;
        try {
            Rfdl.fragment(1, 1, new byte[Rfdl.MAX_MESSAGE + 1]);
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check(threw, "a message over the limit is refused");
    }

    static void gaps() {
        byte[] m = new byte[2000];
        List<Rfdl.Datagram> parts = Rfdl.fragment(Rfdl.TYPE_VOICE, 5, m);
        Rfdl.Reassembler ra = new Rfdl.Reassembler(5000, 60000, 2);
        ra.add(7, parts.get(0), 0);
        ra.add(7, parts.get(2), 100);
        check(ra.gaps(3000).isEmpty(), "no gap while the sender talks");
        List<Rfdl.Reassembler.Gap> g = ra.gaps(5200);
        eq(g.size(), 1, "one gap");
        eq(g.get(0).missing, Arrays.asList(1, 3), "missing pieces");
        eq(g.get(0).senderId, 7, "sender");
        check(ra.gaps(6000).isEmpty(), "not asked again at once");
        eq(ra.gaps(16000).size(), 1, "asked again later");
        check(ra.gaps(40000).isEmpty(), "at most twice");
        byte[] req = Rfdl.repairRequest(7, 5, Arrays.asList(1, 3));
        Rfdl.Repair rr = Rfdl.Repair.decode(req);
        eq(rr.senderId, 7, "repair sender");
        eq(rr.msgId, 5, "repair message");
        eq(rr.missing, Arrays.asList(1, 3), "repair pieces");
        ra.add(7, parts.get(1), 41000);
        check(ra.add(7, parts.get(3), 41100) != null, "completes after the repair");
    }

    static void cot() throws Exception {
        for (String xml : new String[] {PLI, CHAT}) {
            String slim = CotCodec.slim(xml);
            byte[] z = CotCodec.encode(slim);
            eq(CotCodec.decode(z), slim, "round trip");
            check(z.length < slim.length() / 2, "compressed to " + z.length + " of " + slim.length());
            System.out.println("     " + CotPolicy.type(xml) + ": " + xml.length() + " -> slim " + slim.length() + " -> "
                    + z.length + " bytes, " + Datalink.estimateAirtimeMs(z.length) + " ms on air");
        }
        byte[] tiny = CotCodec.encode("<e/>");
        eq(CotCodec.decode(tiny), "<e/>", "tiny round trip");
        eq(CotCodec.dictionaryAdler32(), DICT_ADLER, "dictionary Adler-32 (PROTOCOL.md)");
    }

    static final long DICT_ADLER = 1914340622L;

    static void slimMark() {
        String s = CotCodec.slim(PLI);
        check(!s.contains("<?xml"), "declaration gone");
        check(!s.contains("<takv"), "takv gone");
        check(!s.contains("<precisionlocation"), "precisionlocation gone");
        check(s.contains("<contact"), "contact kept");
        String m = CotPolicy.mark(s, 3100001);
        check(m.contains("<detail><__rfdl id=\"3100001\"/>"), "marker added: " + m);
        check(CotPolicy.fromRadio(m), "marked");
        String noDetail = "<event uid=\"a\" type=\"t\"><point lat=\"1\" lon=\"2\"/></event>";
        check(CotPolicy.mark(noDetail, 1).contains("<detail><__rfdl id=\"1\"/></detail></event>"), "detail added");
        check(CotPolicy.mark("<event uid=\"a\"><detail/></event>", 2).contains("<detail><__rfdl id=\"2\"/></detail>"),
                "empty detail");
    }

    static void policy() {
        CotPolicy p = new CotPolicy();
        String self = "ANDROID-1a2b3c4d5e6f7a8b";
        check(p.shouldSend(PLI, self, 0), "first PLI");
        check(!p.shouldSend(PLI, self, 30_000), "PLI rate limited");
        check(p.shouldSend(PLI, self, 121_000), "PLI after the interval");
        String moved = PLI.replace("44.8113371", "44.8133371");
        check(p.shouldSend(moved, self, 140_000), "PLI after a move");
        check(p.shouldSend(CHAT, self, 0), "chat");
        check(!p.shouldSend(CHAT, self, 1000), "the same chat twice");
        check(!p.shouldSend(CotPolicy.mark(CHAT.replace("4f0b", "5f0b"), 9), self, 0), "from the radio: never back");
        check(!p.shouldSend("<event uid=\"x\" type=\"t-x-c-t\"/>", self, 0), "pings aren't sent");
        check(p.shouldSend("<event uid=\"marker-1\" type=\"a-h-G\"><point lat=\"1\" lon=\"2\"/></event>", self, 0), "marker");
        eq(CotPolicy.uid(CHAT), "GeoChat.ANDROID-1a2b3c4d5e6f7a8b.All Chat Rooms.4f0b3c9e-1d2a-4c55-9a8e-0b7c6d5e4f3a", "uid");
    }

    static void geoChat() {
        String g = CotBuilder.geoChat(CotBuilder.dmrUid(3100002), "DMR 3100002", "a < b & \"c\"", 1796700000000L, 3100002);
        check(g.contains("type=\"b-t-f\""), "chat type");
        check(g.contains(">a &lt; b &amp; &quot;c&quot;</remarks>"), "escaped text");
        check(g.contains("time=\"2026-12-08T"), "time: " + g);
        check(CotPolicy.fromRadio(g), "marked");
        eq(CotPolicy.uid(g).startsWith("GeoChat.DMR-3100002.All Chat Rooms."), true, "uid");
        eq(CotBuilder.callsign(PLI), "KD9XYZ", "callsign");
        eq(CotBuilder.callsign("<event><detail><contact endpoint=\"x\"/></detail></event>"), null, "no callsign");
    }

    static void voice() {
        byte[] frames = new byte[6 * 250];
        new Random(3).nextBytes(frames);
        VoiceMessage v = new VoiceMessage(VoiceMessage.MODE_1200, 6, 1796700000L, "KD9XYZ", "ANDROID-1", "TG 9", frames);
        eq(v.durationMs(), 10_000L, "250 frames of 1200 are 10 s");
        VoiceMessage b = VoiceMessage.decode(v.encode());
        eq(b.callsign, "KD9XYZ", "callsign");
        eq(b.uid, "ANDROID-1", "uid");
        eq(b.to, "TG 9", "to");
        eq(b.unixTime, 1796700000L, "time");
        eq(b.mode, VoiceMessage.MODE_1200, "mode");
        check(Arrays.equals(b.frames, frames), "frames");
        System.out.println("     10 s of Codec2 1200: " + v.encode().length + " bytes, "
                + Datalink.estimateAirtimeMs(v.encode().length) / 1000.0 + " s on air");
    }

    static void text() {
        byte[] e = DmrText.encodeEtsi("Hi 73");
        check(Arrays.equals(e, new byte[] {0, 'H', 0, 'i', 0, ' ', 0, '7', 0, '3'}), "ETSI UTF-16BE");
        eq(DmrText.decodeEtsi(e), "Hi 73", "ETSI back");
        eq(DmrText.decodeEtsi(new byte[] {(byte) 0xFF, (byte) 0xFE, 'O', 0, 'K', 0}), "OK", "ETSI with a little-endian BOM");
        byte[] t = DmrText.encodeTms("Test", 10);
        check(Arrays.equals(Arrays.copyOf(t, 6), new byte[] {0, 12, (byte) 0xA0, 0, (byte) 0x8A, 4}), "TMS header");
        eq(DmrText.decodeTms(t), "Test", "TMS back");
        eq(DmrText.decodeTms(new byte[] {0, 3, (byte) 0xBF, 0, 0x0A}), null, "a TMS ACK isn't text");
        byte[] crlf = DmrText.encodeTms("\r\nX", 1);
        eq(DmrText.decodeTms(crlf), "X", "leading CR LF dropped");
        eq(DmrText.encodeEtsi(new String(new char[200]).replace('\0', 'a')).length, 280, "140 characters at most");
    }

    static void pacing() {
        eq(AirScheduler.airtimeMs(540), (16 + 1 + 46) * 60L + 250, "full datagram");
        check(AirScheduler.airtimeMs(50) < 2000, "short datagram: 16 preambles dominate");
        AirScheduler a = new AirScheduler();
        for (int i = 0; i < 5; i++) {
            a.add(new AirScheduler.Item(1, 1, 1, new byte[540], AirScheduler.PRIO_VOICE, 0, 600_000));
        }
        a.add(new AirScheduler.Item(1, 1, 1, new byte[100], AirScheduler.PRIO_TEXT, 0, 600_000));
        List<AirScheduler.Item> first = a.due(0);
        eq(first.size(), 2, "the text and one long datagram fit the radio's queue");
        eq(first.get(0).payload.length, 100, "text before voice");
        check(a.due(100).isEmpty(), "then wait for air time");
        long t = 100;
        int sent = 2;
        while (a.size() > 0 && t < 60_000) {
            t += 100;
            sent += a.due(t).size();
        }
        eq(sent, 6, "all went");
        check(t > 12_000 && t < 20_000, "paced by air time, about 5 s ahead of the air: " + t);
        a.add(new AirScheduler.Item(1, 1, 1, new byte[10], AirScheduler.PRIO_TEXT, t, 600_000));
        a.heardAir(t + 50_000);
        check(a.due(t + 50_100).isEmpty(), "held while the channel is busy");
        eq(a.due(t + 52_000).size(), 1, "sent once it's quiet");
        a.add(new AirScheduler.Item(1, 1, 1, new byte[10], AirScheduler.PRIO_TEXT, 0, 1000));
        a.heardAir(t + 60_000);
        a.due(t + 60_100);
        eq(a.dropped(), 1, "too old: dropped");
    }

    // ── link ──

    static final class Recorder implements Datalink.Listener {
        final List<String> cot = new CopyOnWriteArrayList<>();
        final List<VoiceMessage> voice = new CopyOnWriteArrayList<>();
        final List<String> text = new CopyOnWriteArrayList<>();
        final List<String> logs = new CopyOnWriteArrayList<>();
        volatile Datalink.State state = Datalink.State.DISCONNECTED;
        volatile int lastSender;

        @Override
        public void state(Datalink.State s, String detail) {
            state = s;
            logs.add("state " + s + " " + detail);
        }

        @Override
        public void cot(String xml, int senderId) {
            cot.add(xml);
            lastSender = senderId;
        }

        @Override
        public void voice(VoiceMessage m, int senderId) {
            voice.add(m);
            lastSender = senderId;
        }

        @Override
        public void text(String t, int senderId, int dstIp, boolean tms) {
            text.add(senderId + ">" + Ipv4.str(dstIp) + (tms ? " tms " : " etsi ") + t);
        }

        @Override
        public void incoming(int senderId, int type, int have, int count) {
            logs.add("incoming " + have + "/" + count);
        }

        @Override
        public void log(String line) {
            logs.add(line);
        }
    }

    static void await(String what, long ms, java.util.function.BooleanSupplier c) throws InterruptedException {
        long end = System.currentTimeMillis() + ms;
        while (!c.getAsBoolean()) {
            if (System.currentTimeMillis() > end) {
                throw new AssertionError("timed out waiting for " + what);
            }
            Thread.sleep(20);
        }
    }

    static final class World implements FakeRadio.Air {
        final List<FakeRadio> radios = new CopyOnWriteArrayList<>();

        @Override
        public void transmit(FakeRadio from, int dstIp, int srcPort, int dstPort, byte[] payload) {
            for (FakeRadio r : radios) {
                if (r != from) {
                    r.heard(from.dmrId, dstIp, srcPort, dstPort, payload);
                }
            }
        }
    }

    static void pppNegotiates() throws Exception {
        World w = new World();
        FakeRadio radio = new FakeRadio(3100001, w);
        w.radios.add(radio);
        Recorder rec = new Recorder();
        Datalink dl = new Datalink(rec, 50);
        dl.connect(radio);
        await("connected", 5000, () -> rec.state == Datalink.State.CONNECTED);
        eq(dl.radioId(), 3100001, "radio ID from IPCP");
        check(radio.up(), "the radio has the link up");
        dl.disconnect();
        await("disconnected", 2000, () -> rec.state == Datalink.State.DISCONNECTED);
        dl.shutdown();
    }

    static void endToEnd() throws Exception {
        World w = new World();
        FakeRadio ra = new FakeRadio(3100001, w), rb = new FakeRadio(3100002, w);
        w.radios.add(ra);
        w.radios.add(rb);
        Recorder a = new Recorder(), b = new Recorder();
        Datalink da = new Datalink(a, 50), db = new Datalink(b, 50);
        da.setDestination(new Datalink.Destination(true, 31337));
        db.setDestination(new Datalink.Destination(true, 31337));
        da.connect(ra);
        db.connect(rb);
        await("both connected", 5000, () -> a.state == Datalink.State.CONNECTED && b.state == Datalink.State.CONNECTED);

        check(da.sendCot(PLI, "ANDROID-1a2b3c4d5e6f7a8b"), "PLI accepted");
        await("PLI at B", 5000, () -> b.cot.size() == 1);
        eq(b.cot.get(0), CotCodec.slim(PLI), "PLI as sent, slimmed");
        eq(b.lastSender, 3100001, "sender is A's radio");
        check(!da.sendCot(PLI, "ANDROID-1a2b3c4d5e6f7a8b"), "second PLI held by the policy");

        byte[] frames = new byte[6 * 400];
        new Random(5).nextBytes(frames);
        VoiceMessage v = new VoiceMessage(VoiceMessage.MODE_1200, 6, 1796700000L, "KD9XYZ", "ANDROID-1", "TG 31337", frames);
        check(db.sendVoice(v), "voice accepted");
        await("voice at A", 20000, () -> a.voice.size() == 1);
        check(Arrays.equals(a.voice.get(0).frames, frames), "voice frames");
        check(a.logs.stream().anyMatch(s -> s.startsWith("incoming")), "progress reported");

        check(da.sendText("Hello from A", new Datalink.Destination(false, 3100002), false), "text accepted");
        await("text at B", 5000, () -> b.text.size() == 1);
        eq(b.text.get(0), "3100001>13.47.77.98 etsi Hello from A", "ETSI text to B's ID");
        check(db.sendText("TMS to the group", new Datalink.Destination(true, 31337), true), "TMS accepted");
        await("TMS at A", 5000, () -> a.text.size() == 1);
        eq(a.text.get(0), "3100002>225.0.122.105 tms TMS to the group", "TMS");
        System.out.println("     A: " + da.stats() + "; B: " + db.stats());
        da.shutdown();
        db.shutdown();
    }

    static void repairEndToEnd() throws Exception {
        World w = new World();
        FakeRadio ra = new FakeRadio(3100001, w), rb = new FakeRadio(3100002, w);
        w.radios.add(ra);
        w.radios.add(rb);
        Recorder a = new Recorder(), b = new Recorder();
        Datalink da = new Datalink(a, 50), db = new Datalink(b, 50);
        da.connect(ra);
        db.connect(rb);
        await("both connected", 5000, () -> a.state == Datalink.State.CONNECTED && b.state == Datalink.State.CONNECTED);
        // Lose piece 1 of A's message the first time it goes out.
        boolean[] lost = {false};
        ra.dropToAir = p -> {
            Rfdl.Datagram d = Rfdl.Datagram.decode(p);
            if (d != null && d.type == Rfdl.TYPE_VOICE && d.index == 1 && !lost[0]) {
                lost[0] = true;
                return true;
            }
            return false;
        };
        byte[] frames = new byte[6 * 300];
        new Random(9).nextBytes(frames);
        da.sendVoice(new VoiceMessage(VoiceMessage.MODE_1200, 6, 1L, "A", "a", "", frames));
        await("voice at B after the repair", 30000, () -> b.voice.size() == 1);
        check(lost[0], "a piece was lost");
        check(Arrays.equals(b.voice.get(0).frames, frames), "frames whole");
        check(b.logs.stream().anyMatch(s -> s.startsWith("asking 3100001 again")), "B asked");
        check(a.logs.stream().anyMatch(s -> s.contains("asked for 1 piece")), "A resent");
        da.shutdown();
        db.shutdown();
    }

    // ── vectors for the C# port ──

    static void writeVectors(File f) throws Exception {
        try (PrintWriter w = new PrintWriter(new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8))) {
            w.println("# Generated by core-java CoreTests. name<TAB>hex (or text)");
            w.println("dict_adler32\t" + CotCodec.dictionaryAdler32());
            w.println("fcs_123456789\t" + Integer.toHexString(Hdlc.fcs16("123456789".getBytes(StandardCharsets.US_ASCII), 0, 9, 0xFFFF) ^ 0xFFFF));
            byte[] info = new byte[64];
            for (int i = 0; i < info.length; i++) {
                info[i] = (byte) (i * 5);
            }
            w.println("hdlc_ip_info\t" + hex(info));
            w.println("hdlc_ip_frame\t" + hex(Hdlc.encode(Ppp.PROTO_IP, info)));
            w.println("udp_packet\t" + hex(Ipv4.udp(0x0D2F4D61, Ipv4.groupIp(91), 17400, 17400, "hello radio".getBytes(StandardCharsets.US_ASCII), 0x1234)));
            w.println("cot_pli_slim\t" + CotCodec.slim(PLI));
            w.println("cot_pli_body\t" + hex(CotCodec.encode(CotCodec.slim(PLI))));
            w.println("cot_chat_slim\t" + CotCodec.slim(CHAT));
            w.println("cot_chat_body\t" + hex(CotCodec.encode(CotCodec.slim(CHAT))));
            w.println("cot_chat_marked\t" + CotPolicy.mark(CotCodec.slim(CHAT), 3100001));
            byte[] frames = new byte[6 * 20];
            for (int i = 0; i < frames.length; i++) {
                frames[i] = (byte) (i * 7 + 1);
            }
            VoiceMessage v = new VoiceMessage(VoiceMessage.MODE_1200, 6, 1796700000L, "KD9XYZ", "ANDROID-1", "TG 9", frames);
            w.println("voice_message\t" + hex(v.encode()));
            byte[] msg = new byte[1200];
            for (int i = 0; i < msg.length; i++) {
                msg[i] = (byte) (i * 13);
            }
            List<Rfdl.Datagram> parts = Rfdl.fragment(Rfdl.TYPE_VOICE, 0xBEEF, msg);
            w.println("frag_message\t" + hex(msg));
            for (int i = 0; i < parts.size(); i++) {
                w.println("frag_" + i + "\t" + hex(parts.get(i).encode()));
            }
            w.println("repair\t" + hex(Rfdl.repairRequest(3100001, 0xBEEF, Arrays.asList(0, 2))));
            w.println("etsi_text\t" + hex(DmrText.encodeEtsi("Hi 73")));
            w.println("tms_text\t" + hex(DmrText.encodeTms("Test", 10)));
            w.println("airtime_540\t" + AirScheduler.airtimeMs(540));
            w.println("airtime_50\t" + AirScheduler.airtimeMs(50));
        }
    }

    static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) {
            sb.append(String.format("%02x", x & 0xFF));
        }
        return sb.toString();
    }
}
