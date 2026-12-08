// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The radio datalink: PPP on the radio's serial port, then CoT, voice messages and DMR text over UDP
 * through RadioFoundry's IP gateway. One instance per radio. Listener calls come on one thread of their own.
 */
public final class Datalink {
    public enum State { DISCONNECTED, NEGOTIATING, CONNECTED }

    public interface SerialIo {
        /** Up to buf.length bytes; 0 after timeoutMs with nothing. IOException when the port is gone. */
        int read(byte[] buf, int timeoutMs) throws IOException;

        void write(byte[] data) throws IOException;

        void close();
    }

    public interface Listener {
        void state(State state, String detail);

        void cot(String xml, int senderId);

        void voice(VoiceMessage message, int senderId);

        /** A DMR text message. dstIp: 12.x.y.z (to a radio) or 225.x.y.z (a talkgroup). */
        void text(String text, int senderId, int dstIp, boolean tms);

        /** Pieces of a message from senderId arriving (have of count). */
        void incoming(int senderId, int type, int have, int count);

        void log(String line);
    }

    /** Where our messages go. */
    public static final class Destination {
        public final boolean group;
        public final int id;

        public Destination(boolean group, int id) {
            this.group = group;
            this.id = id & 0xFFFFFF;
        }

        public int ip() {
            return group ? Ipv4.groupIp(id) : Ipv4.radioIp(id);
        }

        @Override
        public String toString() {
            return (group ? "TG " : "ID ") + id;
        }
    }

    private static final long SENT_KEEP_MS = 180_000;

    private final Listener listener;
    private final Object lock = new Object();
    private final Random random = new SecureRandom();
    private final AirScheduler air;
    private final Rfdl.Reassembler reassembler = new Rfdl.Reassembler(6_000, 300_000, 2);
    private final ExecutorService events = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "rfdl-events");
        t.setDaemon(true);
        return t;
    });
    private final Map<Integer, Sent> sent = new LinkedHashMap<>();
    public final CotPolicy policy = new CotPolicy();

    private volatile Destination destination = new Destination(true, 9);
    private volatile boolean acceptAllGroups = true;
    private volatile State state = State.DISCONNECTED;
    private volatile SerialIo io;
    private volatile boolean running;
    private Ppp ppp;
    private Thread reader, ticker;
    private int msgId;
    private int ipId;
    private int tmsSeq;
    private int radioId;
    private long datagramsIn, datagramsOut;

    private static final class Sent {
        final int type, dstIp;
        final List<Rfdl.Datagram> parts;
        final long at;
        int repairs;

        Sent(int type, int dstIp, List<Rfdl.Datagram> parts, long at) {
            this.type = type;
            this.dstIp = dstIp;
            this.parts = parts;
            this.at = at;
        }
    }

    public Datalink(Listener listener) {
        this(listener, 1.0);
    }

    Datalink(Listener listener, double airSpeed) {
        this.listener = listener;
        this.air = new AirScheduler(airSpeed);
        this.msgId = random.nextInt(0x10000);
        this.ipId = random.nextInt(0x10000);
        this.tmsSeq = random.nextInt(32);
    }

    public void setDestination(Destination d) {
        destination = d;
    }

    public Destination destination() {
        return destination;
    }

    /** False: only datagrams to our talkgroup or our own ID. */
    public void setAcceptAllGroups(boolean all) {
        acceptAllGroups = all;
    }

    public State state() {
        return state;
    }

    /** Our radio's DMR ID once connected, else 0. */
    public int radioId() {
        return radioId;
    }

    public long backlogMs() {
        return air.backlogMs(System.currentTimeMillis());
    }

    public String stats() {
        synchronized (lock) {
            return "in " + datagramsIn + ", out " + datagramsOut + ", queued " + air.size() + ", dropped " + air.dropped()
                    + (ppp != null ? ", PPP frames in " + ppp.framesIn() + " out " + ppp.framesOut()
                    + " bad " + ppp.badFrames() : "");
        }
    }

    // ── connection ──

    public void connect(SerialIo port) {
        disconnect();
        synchronized (lock) {
            io = port;
            running = true;
            ppp = new Ppp(this::writeSerial, new Ppp.Listener() {
                @Override
                public void up(int localIp, int peerIp, int peerMru) {
                    radioId = Ipv4.idOf(peerIp);
                    setState(State.CONNECTED, "radio " + radioId + " (" + Ipv4.str(peerIp) + "), us "
                            + Ipv4.str(localIp));
                }

                @Override
                public void down(String reason) {
                    setState(State.NEGOTIATING, reason);
                }

                @Override
                public void ip(byte[] packet) {
                    ipIn(packet);
                }
            }, random);
            setState(State.NEGOTIATING, "starting PPP");
            ppp.open(System.currentTimeMillis());
        }
        reader = new Thread(this::readLoop, "rfdl-serial");
        reader.setDaemon(true);
        reader.start();
        ticker = new Thread(this::tickLoop, "rfdl-tick");
        ticker.setDaemon(true);
        ticker.start();
    }

    public void disconnect() {
        SerialIo port;
        synchronized (lock) {
            if (!running) {
                return;
            }
            if (ppp != null && ppp.isUp()) {
                ppp.close(System.currentTimeMillis());
            }
            running = false;
            port = io;
            io = null;
            air.clear();
        }
        try {
            Thread.sleep(150);   // let the Terminate-Request go out
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        if (port != null) {
            port.close();
        }
        radioId = 0;
        setState(State.DISCONNECTED, "disconnected");
    }

    private void readLoop() {
        byte[] buf = new byte[1024];
        SerialIo port = io;
        while (running && port == io) {
            try {
                int n = port.read(buf, 200);
                if (n > 0) {
                    synchronized (lock) {
                        if (ppp != null) {
                            ppp.input(buf, 0, n, System.currentTimeMillis());
                        }
                    }
                }
            } catch (IOException e) {
                if (running && port == io) {
                    log("serial port: " + e.getMessage());
                    running = false;
                    port.close();
                    radioId = 0;
                    setState(State.DISCONNECTED, "serial port lost: " + e.getMessage());
                }
                return;
            }
        }
    }

    private void tickLoop() {
        while (running) {
            long now = System.currentTimeMillis();
            List<Rfdl.Reassembler.Gap> gaps;
            synchronized (lock) {
                if (ppp == null) {
                    return;
                }
                ppp.tick(now);
                if (ppp.isUp()) {
                    for (AirScheduler.Item it : air.due(now)) {
                        byte[] pkt = Ipv4.udp(ppp.localIp(), it.dstIp, it.srcPort, it.dstPort, it.payload,
                                ipId = (ipId + 1) & 0xFFFF);
                        if (ppp.sendIp(pkt)) {
                            datagramsOut++;
                        }
                    }
                }
                gaps = reassembler.gaps(now);
                Iterator<Map.Entry<Integer, Sent>> it = sent.entrySet().iterator();
                while (it.hasNext()) {
                    if (now - it.next().getValue().at > SENT_KEEP_MS) {
                        it.remove();
                    }
                }
            }
            for (Rfdl.Reassembler.Gap g : gaps) {
                if (g.missing.isEmpty()) {
                    continue;
                }
                log("asking " + g.senderId + " again for " + g.missing.size() + " piece(s) of message " + g.msgId);
                byte[] req = Rfdl.repairRequest(g.senderId, g.msgId, g.missing);
                enqueue(Rfdl.TYPE_REPAIR, req, Ipv4.radioIp(g.senderId), AirScheduler.PRIO_CONTROL, 30_000, false);
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private void writeSerial(byte[] bytes) {
        SerialIo port = io;
        if (port == null) {
            return;
        }
        try {
            port.write(bytes);
        } catch (IOException e) {
            log("serial write: " + e.getMessage());
        }
    }

    // ── send ──

    /** Send a CoT event (XML) to the destination. False when it isn't connected or the policy says no. */
    public boolean sendCot(String xml, String selfUid) {
        if (state != State.CONNECTED || !policy.shouldSend(xml, selfUid, System.currentTimeMillis())) {
            return false;
        }
        byte[] body = CotCodec.encode(CotCodec.slim(xml));
        enqueue(Rfdl.TYPE_COT, body, destination.ip(),
                CotPolicy.isChat(CotPolicy.type(xml)) ? AirScheduler.PRIO_TEXT : AirScheduler.PRIO_COT, 120_000, true);
        return true;
    }

    /** Send a CoT event whatever the policy says (a user's explicit send). */
    public boolean sendCotNow(String xml) {
        if (state != State.CONNECTED) {
            return false;
        }
        enqueue(Rfdl.TYPE_COT, CotCodec.encode(CotCodec.slim(xml)), destination.ip(), AirScheduler.PRIO_TEXT, 120_000, true);
        return true;
    }

    public boolean sendVoice(VoiceMessage m) {
        if (state != State.CONNECTED) {
            return false;
        }
        enqueue(Rfdl.TYPE_VOICE, m.encode(), destination.ip(), AirScheduler.PRIO_VOICE, 600_000, true);
        return true;
    }

    /** A text message any DMR radio shows: ETSI IP text (or Motorola TMS) to a radio or talkgroup. */
    public boolean sendText(String text, Destination to, boolean tms) {
        if (state != State.CONNECTED) {
            return false;
        }
        int port = tms ? DmrText.PORT_TMS : DmrText.PORT_ETSI;
        byte[] payload;
        synchronized (lock) {
            payload = tms ? DmrText.encodeTms(text, tmsSeq = (tmsSeq + 1) & 0x1F) : DmrText.encodeEtsi(text);
        }
        air.add(new AirScheduler.Item(to.ip(), port, port, payload, AirScheduler.PRIO_TEXT,
                System.currentTimeMillis(), 120_000));
        return true;
    }

    /** Air time (ms) a message of this many bytes takes. */
    public static long estimateAirtimeMs(int messageBytes) {
        int count = Math.max(1, (messageBytes + Rfdl.MAX_FRAGMENT - 1) / Rfdl.MAX_FRAGMENT);
        long t = 0;
        int left = messageBytes;
        for (int i = 0; i < count; i++) {
            int n = Math.min(left, (messageBytes + count - 1) / count);
            left -= n;
            t += AirScheduler.airtimeMs(n + Rfdl.HEADER);
        }
        return t;
    }

    private void enqueue(int type, byte[] message, int dstIp, int prio, long maxAgeMs, boolean keep) {
        long now = System.currentTimeMillis();
        List<Rfdl.Datagram> parts;
        synchronized (lock) {
            msgId = (msgId + 1) & 0xFFFF;
            parts = Rfdl.fragment(type, msgId, message);
            if (keep) {
                sent.put(msgId, new Sent(type, dstIp, parts, now));
            }
        }
        for (Rfdl.Datagram d : parts) {
            air.add(new AirScheduler.Item(dstIp, Rfdl.PORT, Rfdl.PORT, d.encode(), prio, now, maxAgeMs));
        }
        if (parts.size() > 1) {
            log("queued " + typeName(type) + " of " + message.length + " bytes in " + parts.size() + " datagrams, about "
                    + (estimateAirtimeMs(message.length) / 1000) + " s on air");
        }
    }

    // ── receive ──

    private void ipIn(byte[] packet) {
        Ipv4.Udp u = Ipv4.parseUdp(packet);
        if (u == null) {
            return;
        }
        int sender = Ipv4.idOf(u.src);
        if (sender == radioId) {
            return;
        }
        long now = System.currentTimeMillis();
        datagramsIn++;
        air.heardAir(now);
        if (u.dstPort == DmrText.PORT_ETSI || u.srcPort == DmrText.PORT_ETSI) {
            String t = DmrText.decodeEtsi(u.payload);
            post(() -> listener.text(t, sender, u.dst, false));
            return;
        }
        if (u.dstPort == DmrText.PORT_TMS) {
            String t = DmrText.decodeTms(u.payload);
            if (t != null) {
                post(() -> listener.text(t, sender, u.dst, true));
            }
            return;
        }
        if (u.dstPort != Rfdl.PORT) {
            return;
        }
        Rfdl.Datagram d = Rfdl.Datagram.decode(u.payload);
        if (d == null) {
            return;
        }
        boolean toUs = Ipv4.netOf(u.dst) == Ipv4.NET_RADIO && Ipv4.idOf(u.dst) == radioId
                || Ipv4.netOf(u.dst) == Ipv4.NET_HOST && Ipv4.idOf(u.dst) == radioId;
        if (d.type == Rfdl.TYPE_REPAIR) {
            Rfdl.Repair r = Rfdl.Repair.decode(d.data);
            if (r != null && r.senderId == radioId) {
                repair(r, sender);
            }
            return;
        }
        if (!acceptAllGroups && !toUs && !(Ipv4.isGroup(u.dst) && destination.group && Ipv4.idOf(u.dst) == destination.id)) {
            return;
        }
        Rfdl.Reassembler.Complete c = reassembler.add(sender, d, now);
        if (c == null) {
            if (d.count > 1) {
                int[] p = reassembler.progress(sender, d.msgId);
                if (p != null && p[0] < p[1]) {
                    post(() -> listener.incoming(sender, d.type, p[0], p[1]));
                }
            }
            return;
        }
        deliver(c);
    }

    private void deliver(Rfdl.Reassembler.Complete c) {
        try {
            if (c.type == Rfdl.TYPE_COT) {
                String xml = CotCodec.decode(c.message);
                post(() -> listener.cot(xml, c.senderId));
            } else if (c.type == Rfdl.TYPE_VOICE) {
                VoiceMessage v = VoiceMessage.decode(c.message);
                post(() -> listener.voice(v, c.senderId));
            }
        } catch (Exception e) {
            log("bad message " + c.msgId + " from " + c.senderId + ": " + e.getMessage());
        }
    }

    private void repair(Rfdl.Repair r, int asker) {
        Sent s;
        synchronized (lock) {
            s = sent.get(r.msgId);
        }
        if (s == null || s.repairs >= 3) {
            return;
        }
        s.repairs++;
        long now = System.currentTimeMillis();
        int n = 0;
        for (int i : r.missing) {
            if (i < s.parts.size()) {
                Rfdl.Datagram p = s.parts.get(i);
                Rfdl.Datagram again = new Rfdl.Datagram(p.type, Rfdl.FLAG_RESENT, p.msgId, p.index, p.count, p.data);
                air.add(new AirScheduler.Item(s.dstIp, Rfdl.PORT, Rfdl.PORT, again.encode(), AirScheduler.PRIO_COT, now, 120_000));
                n++;
            }
        }
        log(asker + " asked for " + n + " piece(s) of our message " + r.msgId + " again");
    }

    // ── helpers ──

    private void setState(State s, String detail) {
        state = s;
        post(() -> listener.state(s, detail));
    }

    private void log(String line) {
        post(() -> listener.log(line));
    }

    private void post(Runnable r) {
        try {
            events.execute(() -> {
                try {
                    r.run();
                } catch (RuntimeException e) {
                    // a listener's problem must not stop the link
                }
            });
        } catch (RuntimeException ignored) {
            // shut down
        }
    }

    public void shutdown() {
        disconnect();
        events.shutdown();
    }

    static String typeName(int type) {
        switch (type) {
            case Rfdl.TYPE_COT: return "CoT";
            case Rfdl.TYPE_VOICE: return "voice message";
            case Rfdl.TYPE_REPAIR: return "repair request";
            default: return "type " + type;
        }
    }

    /** For tests: a datagram as the radio would hand it to us. */
    void injectForTest(byte[] ipPacket) {
        synchronized (lock) {
            ipIn(ipPacket);
        }
    }

    static List<Integer> range(int n) {
        List<Integer> l = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            l.add(i);
        }
        return l;
    }
}
