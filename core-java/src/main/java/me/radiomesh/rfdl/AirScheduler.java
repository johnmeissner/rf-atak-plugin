// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Paces datagrams to the radio. RadioFoundry queues at most about 2 KB for the air and drops a packet
 * it couldn't start within 2 s or that waited 10 s (docs/spec/dmr-data.md 12.6.1), so we hand it only
 * what it can send soon, by an estimate of each packet's air time, and hold back while the channel is
 * busy with someone else's data. Higher priorities (lower numbers) go first; order is kept within one.
 */
public final class AirScheduler {
    public static final int PRIO_CONTROL = 0;
    public static final int PRIO_TEXT = 1;
    public static final int PRIO_COT = 2;
    public static final int PRIO_VOICE = 3;

    /**
     * How long a datagram may wait in the radio's queue before its turn. The radio drops one that waited
     * 10 s (and one it couldn't start within 2 s of reaching the head of its queue), so keep well under.
     */
    static final long BACKLOG_MS = 5000;
    /** Bytes we let wait in the radio's queue (it has 2048, with 36 bytes of overhead each). */
    static final int BACKLOG_BYTES = 1400;
    /** After a packet heard from someone else, give the channel this long. */
    static final long RX_HOLDOFF_MS = 1500;
    static final long BURST_MS = 60;
    static final long GUARD_MS = 250;

    public static final class Item {
        public final int dstIp, srcPort, dstPort, priority;
        public final byte[] payload;
        final long queued, maxAgeMs;

        public Item(int dstIp, int srcPort, int dstPort, byte[] payload, int priority, long queued, long maxAgeMs) {
            this.dstIp = dstIp;
            this.srcPort = srcPort;
            this.dstPort = dstPort;
            this.payload = payload;
            this.priority = priority;
            this.queued = queued;
            this.maxAgeMs = maxAgeMs;
        }
    }

    private final List<Item> queue = new ArrayList<>();
    private long busyUntil;
    private int bytesInRadio;
    private long lastRxAir = Long.MIN_VALUE / 2;
    private final List<long[]> inRadio = new ArrayList<>();   // {doneAt, bytes}
    private int dropped;
    private final double speed;

    public AirScheduler() {
        this(1.0);
    }

    /** speed above 1 runs the pacing faster than real air (tests). */
    public AirScheduler(double speed) {
        this.speed = speed;
    }

    private long cost(int len) {
        return (long) (airtimeMs(len) / speed);
    }

    /** Estimated air time of one UDP datagram: preambles, data header, rate 1/2 blocks, the guard. */
    public static long airtimeMs(int udpPayload) {
        int octets = udpPayload + 8 + 4;           // compressed UDP/IP header and the packet CRC, roughly
        int blocks = (octets + 11) / 12;           // rate 1/2: 12 octets a block
        int preambles = Math.max(2, Math.min(16, 64 - 1 - blocks));
        return (preambles + 1 + blocks) * BURST_MS + GUARD_MS;
    }

    public synchronized void add(Item item) {
        int i = queue.size();
        while (i > 0 && queue.get(i - 1).priority > item.priority) {
            i--;
        }
        queue.add(i, item);
    }

    public synchronized void heardAir(long now) {
        lastRxAir = now;
    }

    public synchronized int size() {
        return queue.size();
    }

    public synchronized int dropped() {
        return dropped;
    }

    /** Queued air time in ms, ours not yet handed over plus what the radio still has. */
    public synchronized long backlogMs(long now) {
        long t = Math.max(0, busyUntil - now);
        for (Item it : queue) {
            t += cost(it.payload.length);
        }
        return t;
    }

    public synchronized void clear() {
        queue.clear();
        inRadio.clear();
        bytesInRadio = 0;
        busyUntil = 0;
    }

    /** The datagrams to hand to the radio now. */
    public synchronized List<Item> due(long now) {
        List<Item> out = new ArrayList<>();
        Iterator<long[]> r = inRadio.iterator();
        while (r.hasNext()) {
            long[] e = r.next();
            if (e[0] <= now) {
                bytesInRadio -= (int) e[1];
                r.remove();
            }
        }
        Iterator<Item> it = queue.iterator();
        while (it.hasNext()) {
            Item i = it.next();
            if (now - i.queued > i.maxAgeMs) {
                it.remove();
                dropped++;
            }
        }
        if (now - lastRxAir < (long) (RX_HOLDOFF_MS / speed)) {
            return out;
        }
        while (!queue.isEmpty()) {
            Item i = queue.get(0);
            long air = cost(i.payload.length);
            long start = Math.max(busyUntil, now);
            if (start - now > (long) (BACKLOG_MS / speed) && bytesInRadio > 0) {
                break;
            }
            if (bytesInRadio + i.payload.length + 36 > BACKLOG_BYTES && bytesInRadio > 0) {
                break;
            }
            queue.remove(0);
            busyUntil = start + air;
            bytesInRadio += i.payload.length + 36;
            inRadio.add(new long[] {busyUntil, i.payload.length + 36});
            out.add(i);
        }
        return out;
    }
}
