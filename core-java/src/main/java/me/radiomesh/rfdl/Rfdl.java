// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * The RF Datalink protocol (PROTOCOL.md): messages of any size cut into UDP datagrams that each fit one
 * DMR data transmission, put back together at the other end, with missing pieces asked for again.
 *
 * <pre>
 * datagram = magic 0xD1 | flags&lt;&lt;4 | type | msgId (2) | index | count | data
 * </pre>
 * The sender is the DMR ID in the datagram's IPv4 source address.
 */
public final class Rfdl {
    /** Outside 4000-4099, so RadioFoundry sends it with the compressed UDP/IP header (SAP 3). */
    public static final int PORT = 17400;
    public static final int MAGIC = 0xD1;
    public static final int HEADER = 6;
    /** UDP payload per datagram: under the 556 bytes one DMR transmission carries over PPP. */
    public static final int MAX_DATAGRAM = 540;
    public static final int MAX_FRAGMENT = MAX_DATAGRAM - HEADER;
    public static final int MAX_FRAGMENTS = 255;
    public static final int MAX_MESSAGE = MAX_FRAGMENT * MAX_FRAGMENTS;

    public static final int TYPE_COT = 1;
    public static final int TYPE_VOICE = 2;
    public static final int TYPE_REPAIR = 3;

    /** A fragment sent again on request. */
    public static final int FLAG_RESENT = 0x1;

    private Rfdl() {}

    public static final class Datagram {
        public final int type, flags, msgId, index, count;
        public final byte[] data;

        public Datagram(int type, int flags, int msgId, int index, int count, byte[] data) {
            this.type = type;
            this.flags = flags;
            this.msgId = msgId;
            this.index = index;
            this.count = count;
            this.data = data;
        }

        public byte[] encode() {
            byte[] b = new byte[HEADER + data.length];
            b[0] = (byte) MAGIC;
            b[1] = (byte) ((flags << 4) | (type & 0x0F));
            b[2] = (byte) (msgId >>> 8);
            b[3] = (byte) msgId;
            b[4] = (byte) index;
            b[5] = (byte) count;
            System.arraycopy(data, 0, b, HEADER, data.length);
            return b;
        }

        public static Datagram decode(byte[] b) {
            if (b.length < HEADER || (b[0] & 0xFF) != MAGIC) {
                return null;
            }
            int count = b[5] & 0xFF, index = b[4] & 0xFF;
            if (count == 0 || index >= count) {
                return null;
            }
            byte[] d = new byte[b.length - HEADER];
            System.arraycopy(b, HEADER, d, 0, d.length);
            return new Datagram(b[1] & 0x0F, (b[1] & 0xF0) >>> 4, ((b[2] & 0xFF) << 8) | (b[3] & 0xFF), index, count, d);
        }
    }

    /** A message cut into datagrams; fragments are as even as possible so the last one isn't tiny. */
    public static List<Datagram> fragment(int type, int msgId, byte[] message) {
        if (message.length > MAX_MESSAGE) {
            throw new IllegalArgumentException("message of " + message.length + " bytes is over " + MAX_MESSAGE);
        }
        int count = Math.max(1, (message.length + MAX_FRAGMENT - 1) / MAX_FRAGMENT);
        int base = message.length / count, extra = message.length % count;
        List<Datagram> out = new ArrayList<>(count);
        int off = 0;
        for (int i = 0; i < count; i++) {
            int n = base + (i < extra ? 1 : 0);
            byte[] d = new byte[n];
            System.arraycopy(message, off, d, 0, n);
            off += n;
            out.add(new Datagram(type, 0, msgId & 0xFFFF, i, count, d));
        }
        return out;
    }

    /** A request for the fragments of sender's message msgId that are missing. */
    public static byte[] repairRequest(int senderId, int msgId, List<Integer> missing) {
        int n = Math.min(missing.size(), 200);
        byte[] b = new byte[6 + n];
        b[0] = (byte) (senderId >>> 16);
        b[1] = (byte) (senderId >>> 8);
        b[2] = (byte) senderId;
        b[3] = (byte) (msgId >>> 8);
        b[4] = (byte) msgId;
        b[5] = (byte) n;
        for (int i = 0; i < n; i++) {
            b[6 + i] = (byte) (int) missing.get(i);
        }
        return b;
    }

    public static final class Repair {
        public final int senderId, msgId;
        public final List<Integer> missing;

        Repair(int senderId, int msgId, List<Integer> missing) {
            this.senderId = senderId;
            this.msgId = msgId;
            this.missing = missing;
        }

        public static Repair decode(byte[] b) {
            if (b.length < 6 || b.length < 6 + (b[5] & 0xFF)) {
                return null;
            }
            List<Integer> m = new ArrayList<>();
            for (int i = 0; i < (b[5] & 0xFF); i++) {
                m.add(b[6 + i] & 0xFF);
            }
            return new Repair(((b[0] & 0xFF) << 16) | ((b[1] & 0xFF) << 8) | (b[2] & 0xFF),
                    ((b[3] & 0xFF) << 8) | (b[4] & 0xFF), m);
        }
    }

    /**
     * Puts messages back together. Keyed by sender DMR ID and message ID. A message with pieces missing
     * is reported once its sender has gone quiet for a while, so the caller can ask for them; it is
     * forgotten after {@code expireMs}.
     */
    public static final class Reassembler {
        public static final class Complete {
            public final int senderId, type, msgId;
            public final byte[] message;

            Complete(int senderId, int type, int msgId, byte[] message) {
                this.senderId = senderId;
                this.type = type;
                this.msgId = msgId;
                this.message = message;
            }
        }

        public static final class Gap {
            public final int senderId, msgId;
            public final List<Integer> missing;

            Gap(int senderId, int msgId, List<Integer> missing) {
                this.senderId = senderId;
                this.msgId = msgId;
                this.missing = missing;
            }
        }

        private static final class Partial {
            final int type, count;
            final byte[][] parts;
            int have;
            long lastHeard;
            long lastAsked;
            int asked;
            boolean done;

            Partial(int type, int count) {
                this.type = type;
                this.count = count;
                this.parts = new byte[count][];
            }
        }

        private final Map<Long, Partial> partials = new HashMap<>();
        private final long quietMs, expireMs;
        private final int maxAsks;

        public Reassembler(long quietMs, long expireMs, int maxAsks) {
            this.quietMs = quietMs;
            this.expireMs = expireMs;
            this.maxAsks = maxAsks;
        }

        private static long key(int senderId, int msgId) {
            return ((long) (senderId & 0xFFFFFF) << 16) | (msgId & 0xFFFF);
        }

        /** A datagram from senderId. The whole message when this was its last missing piece, else null. */
        public Complete add(int senderId, Datagram d, long now) {
            long k = key(senderId, d.msgId);
            Partial p = partials.get(k);
            if (p != null && (p.count != d.count || p.type != d.type)) {
                if (!p.done && p.have > 0 && now - p.lastHeard < quietMs) {
                    return null;   // a different message reusing the ID while this one is still arriving: drop
                }
                p = null;          // an old message's leftovers: start over
            }
            if (p == null) {
                p = new Partial(d.type, d.count);
                partials.put(k, p);
            }
            p.lastHeard = now;
            if (p.done || p.parts[d.index] != null) {
                return null;       // a duplicate (a repair someone else asked for, or our own retry)
            }
            p.parts[d.index] = d.data;
            p.have++;
            if (p.have < p.count) {
                return null;
            }
            p.done = true;
            int total = 0;
            for (byte[] part : p.parts) {
                total += part.length;
            }
            byte[] m = new byte[total];
            int off = 0;
            for (int i = 0; i < p.count; i++) {
                System.arraycopy(p.parts[i], 0, m, off, p.parts[i].length);
                off += p.parts[i].length;
                p.parts[i] = new byte[0];   // keep the slot filled for duplicates, drop the data
            }
            return new Complete(senderId, p.type, d.msgId, m);
        }

        /** Messages with missing pieces whose sender went quiet: ask for them. Also drops expired ones. */
        public List<Gap> gaps(long now) {
            List<Gap> out = new ArrayList<>();
            Iterator<Map.Entry<Long, Partial>> it = partials.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<Long, Partial> e = it.next();
                Partial p = e.getValue();
                if (now - p.lastHeard > expireMs) {
                    it.remove();
                    continue;
                }
                if (p.done || p.asked >= maxAsks || now - p.lastHeard < quietMs
                        || (p.asked > 0 && now - p.lastAsked < quietMs * 2)) {
                    continue;
                }
                List<Integer> missing = new ArrayList<>();
                for (int i = 0; i < p.count; i++) {
                    if (p.parts[i] == null) {
                        missing.add(i);
                    }
                }
                p.asked++;
                p.lastAsked = now;
                long k = e.getKey();
                out.add(new Gap((int) (k >>> 16), (int) (k & 0xFFFF), Collections.unmodifiableList(missing)));
            }
            return out;
        }

        public int pending() {
            int n = 0;
            for (Partial p : partials.values()) {
                if (!p.done) {
                    n++;
                }
            }
            return n;
        }

        /** Progress of a message still arriving, as received/total, or null. */
        public int[] progress(int senderId, int msgId) {
            Partial p = partials.get(key(senderId, msgId));
            return p == null ? null : new int[] {p.have, p.count};
        }
    }
}
