// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl;

/**
 * IPv4 and UDP, just what the link needs, and the DMR addressing of RadioFoundry's IP gateway
 * (TS 102 361-3 5.1.1): 12.x.y.z a radio, 13.x.y.z a radio's computer, 225.x.y.z a talkgroup,
 * x.y.z the 24-bit DMR ID.
 */
public final class Ipv4 {
    public static final int PROTO_ICMP = 1;
    public static final int PROTO_UDP = 17;
    public static final int NET_RADIO = 12;
    public static final int NET_HOST = 13;
    public static final int NET_GROUP = 225;
    /** The all call (16777215) as a group address. */
    public static final int ALL_CALL_ID = 0xFFFFFF;

    private Ipv4() {}

    public static int radioIp(int dmrId) {
        return (NET_RADIO << 24) | (dmrId & 0xFFFFFF);
    }

    public static int groupIp(int talkgroup) {
        return (NET_GROUP << 24) | (talkgroup & 0xFFFFFF);
    }

    public static int idOf(int ip) {
        return ip & 0xFFFFFF;
    }

    public static int netOf(int ip) {
        return ip >>> 24;
    }

    public static boolean isGroup(int ip) {
        return netOf(ip) == NET_GROUP;
    }

    public static String str(int ip) {
        return (ip >>> 24) + "." + ((ip >>> 16) & 0xFF) + "." + ((ip >>> 8) & 0xFF) + "." + (ip & 0xFF);
    }

    public static int checksum(byte[] b, int off, int len, int sum) {
        int i = off;
        for (; i + 1 < off + len; i += 2) {
            sum += ((b[i] & 0xFF) << 8) | (b[i + 1] & 0xFF);
        }
        if (i < off + len) {
            sum += (b[i] & 0xFF) << 8;
        }
        while ((sum >>> 16) != 0) {
            sum = (sum & 0xFFFF) + (sum >>> 16);
        }
        return sum;
    }

    /** An IPv4 packet carrying one UDP datagram. TTL 64, DF clear. */
    public static byte[] udp(int src, int dst, int srcPort, int dstPort, byte[] payload, int ipId) {
        int udpLen = 8 + payload.length;
        byte[] p = new byte[20 + udpLen];
        p[0] = 0x45;
        p[2] = (byte) (p.length >>> 8);
        p[3] = (byte) p.length;
        p[4] = (byte) (ipId >>> 8);
        p[5] = (byte) ipId;
        p[8] = 64;
        p[9] = PROTO_UDP;
        Ppp.putInt(p, 12, src);
        Ppp.putInt(p, 16, dst);
        int ck = ~checksum(p, 0, 20, 0) & 0xFFFF;
        p[10] = (byte) (ck >>> 8);
        p[11] = (byte) ck;
        p[20] = (byte) (srcPort >>> 8);
        p[21] = (byte) srcPort;
        p[22] = (byte) (dstPort >>> 8);
        p[23] = (byte) dstPort;
        p[24] = (byte) (udpLen >>> 8);
        p[25] = (byte) udpLen;
        System.arraycopy(payload, 0, p, 28, payload.length);
        // Pseudo header: source, destination, zero, protocol, UDP length.
        int sum = checksum(p, 12, 8, 0);
        sum += PROTO_UDP + udpLen;
        sum = checksum(p, 20, udpLen, sum);
        int uck = ~sum & 0xFFFF;
        if (uck == 0) {
            uck = 0xFFFF;
        }
        p[26] = (byte) (uck >>> 8);
        p[27] = (byte) uck;
        return p;
    }

    /** A received UDP datagram. */
    public static final class Udp {
        public final int src, dst, srcPort, dstPort, ttl;
        public final byte[] payload;

        Udp(int src, int dst, int srcPort, int dstPort, int ttl, byte[] payload) {
            this.src = src;
            this.dst = dst;
            this.srcPort = srcPort;
            this.dstPort = dstPort;
            this.ttl = ttl;
            this.payload = payload;
        }
    }

    /** The UDP datagram in an IPv4 packet, or null (not UDP, a fragment, bad header checksum, short). */
    public static Udp parseUdp(byte[] p) {
        if (p.length < 28 || (p[0] & 0xF0) != 0x40) {
            return null;
        }
        int ihl = (p[0] & 0x0F) * 4;
        int total = ((p[2] & 0xFF) << 8) | (p[3] & 0xFF);
        if (ihl < 20 || total > p.length || total < ihl + 8) {
            return null;
        }
        if ((~checksum(p, 0, ihl, 0) & 0xFFFF) != 0) {
            return null;
        }
        int frag = ((p[6] & 0x3F) << 8) | (p[7] & 0xFF);
        if (frag != 0 || p[9] != PROTO_UDP) {
            return null;
        }
        int src = getInt(p, 12), dst = getInt(p, 16);
        int sport = ((p[ihl] & 0xFF) << 8) | (p[ihl + 1] & 0xFF);
        int dport = ((p[ihl + 2] & 0xFF) << 8) | (p[ihl + 3] & 0xFF);
        int ulen = ((p[ihl + 4] & 0xFF) << 8) | (p[ihl + 5] & 0xFF);
        if (ulen < 8 || ihl + ulen > total) {
            return null;
        }
        byte[] payload = new byte[ulen - 8];
        System.arraycopy(p, ihl + 8, payload, 0, payload.length);
        return new Udp(src, dst, sport, dport, p[8] & 0xFF, payload);
    }

    static int getInt(byte[] b, int off) {
        return ((b[off] & 0xFF) << 24) | ((b[off + 1] & 0xFF) << 16) | ((b[off + 2] & 0xFF) << 8) | (b[off + 3] & 0xFF);
    }
}
