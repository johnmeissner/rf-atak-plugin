// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl;

import java.util.Random;

/**
 * A minimal PPP peer (RFC 1661 LCP, RFC 1662 framing, RFC 1332 IPCP) for a RadioFoundry radio's
 * serial host port, written to match RadioFoundry's docs/spec/ppp.md and its tests/hil/ppp_client.py.
 *
 * We ask for no LCP options and take all of the radio's (MRU 584, ACCM 0, its magic number), ask IPCP
 * for 0.0.0.0 and take the host address the radio Naks to (13.&lt;DMR ID&gt;). The radio's own address
 * (12.&lt;DMR ID&gt;) comes in its IPCP request. Not thread safe: the caller serializes every call.
 */
public final class Ppp {
    public static final int PROTO_LCP = 0xC021;
    public static final int PROTO_IPCP = 0x8021;
    public static final int PROTO_IP = 0x0021;

    static final int CONF_REQ = 1, CONF_ACK = 2, CONF_NAK = 3, CONF_REJ = 4, TERM_REQ = 5, TERM_ACK = 6,
            CODE_REJ = 7, PROTO_REJ = 8, ECHO_REQ = 9, ECHO_REP = 10, DISCARD_REQ = 11;
    static final int LCP_OPT_MRU = 1;
    static final int IPCP_OPT_ADDRESS = 3;

    /** The frame the radio takes at most (its MRU, docs/spec/ppp.md 2). */
    public static final int DEFAULT_PEER_MRU = 584;
    static final long RESTART_MS = 1000;
    static final long ECHO_INTERVAL_MS = 10_000;
    static final long DEAD_MS = 35_000;

    public interface Listener {
        /** IPCP opened. Addresses as 32-bit ints. */
        void up(int localIp, int peerIp, int peerMru);

        void down(String reason);

        /** An IPv4 packet from the radio. */
        void ip(byte[] packet);
    }

    public interface Writer {
        void write(byte[] bytes);
    }

    public enum State { CLOSED, LCP, IPCP, OPEN, TERMINATING }

    private final Writer writer;
    private final Listener listener;
    private final Hdlc.Decoder decoder;
    private final int magic;
    private int ident;
    private State state = State.CLOSED;
    private boolean lcpOurs, lcpTheirs, ipcpOurs, ipcpTheirs;
    private int localIp, peerIp;
    private int peerMru = DEFAULT_PEER_MRU;
    private long lastSend, lastRx, lastEcho, stateSince;
    private long now;
    private int lcpTries, termTries;
    private int framesIn, framesOut;

    public Ppp(Writer writer, Listener listener, Random random) {
        this.writer = writer;
        this.listener = listener;
        int m = random.nextInt();
        this.magic = m == 0 ? 0x52464431 : m;
        this.ident = random.nextInt(256);
        this.decoder = new Hdlc.Decoder(1600, this::frame);
    }

    public State state() {
        return state;
    }

    public boolean isUp() {
        return state == State.OPEN;
    }

    public int localIp() {
        return localIp;
    }

    public int peerIp() {
        return peerIp;
    }

    public int peerMru() {
        return peerMru;
    }

    public int badFrames() {
        return decoder.badFrames();
    }

    public int framesIn() {
        return framesIn;
    }

    public int framesOut() {
        return framesOut;
    }

    /** Start (or restart) negotiation. */
    public void open(long nowMs) {
        now = nowMs;
        enter(State.LCP);
        lcpTries = 0;
        lastRx = nowMs;
        lcpRequest();
    }

    /** LCP Terminate-Request; the link is down at once on our side. */
    public void close(long nowMs) {
        now = nowMs;
        if (state == State.CLOSED) {
            return;
        }
        boolean wasUp = state == State.OPEN;
        enter(State.TERMINATING);
        termTries = 0;
        send(PROTO_LCP, control(TERM_REQ, nextIdent(), new byte[0]));
        termTries++;
        if (wasUp) {
            listener.down("closed");
        }
    }

    public void input(byte[] data, int off, int len, long nowMs) {
        now = nowMs;
        decoder.input(data, off, len);
    }

    public void tick(long nowMs) {
        now = nowMs;
        switch (state) {
            case LCP:
                if (now - lastSend >= RESTART_MS) {
                    lcpTries++;
                    lcpRequest();
                }
                break;
            case IPCP:
                if (now - lastSend >= RESTART_MS) {
                    ipcpRequest();
                }
                if (now - stateSince > 20_000) {
                    restart("IPCP didn't open");
                }
                break;
            case OPEN:
                if (now - lastRx > DEAD_MS) {
                    restart("no answer from the radio for " + (DEAD_MS / 1000) + " s");
                } else if (now - lastRx > ECHO_INTERVAL_MS && now - lastEcho > ECHO_INTERVAL_MS) {
                    lastEcho = now;
                    byte[] d = new byte[4];
                    putInt(d, 0, magic);
                    send(PROTO_LCP, control(ECHO_REQ, nextIdent(), d));
                }
                break;
            case TERMINATING:
                if (now - lastSend >= RESTART_MS) {
                    if (termTries >= 2) {
                        enter(State.CLOSED);
                    } else {
                        termTries++;
                        send(PROTO_LCP, control(TERM_REQ, nextIdent(), new byte[0]));
                    }
                }
                break;
            default:
                break;
        }
    }

    /** Send an IPv4 packet. False when the link isn't open or the packet is longer than the radio takes. */
    public boolean sendIp(byte[] packet) {
        if (state != State.OPEN || packet.length > peerMru) {
            return false;
        }
        send(PROTO_IP, packet);
        return true;
    }

    // ── receive ──

    private void frame(int proto, byte[] info) {
        framesIn++;
        lastRx = now;
        if (proto == PROTO_LCP) {
            lcp(info);
        } else if (proto == PROTO_IPCP) {
            if (state == State.IPCP || state == State.OPEN) {
                ipcp(info);
            }
        } else if (proto == PROTO_IP) {
            if (state == State.OPEN) {
                listener.ip(info);
            }
        } else if (state == State.IPCP || state == State.OPEN) {
            // Protocol-Reject anything else (we never ask for IPv6CP, CCP).
            byte[] d = new byte[2 + Math.min(info.length, 64)];
            d[0] = (byte) (proto >>> 8);
            d[1] = (byte) proto;
            System.arraycopy(info, 0, d, 2, d.length - 2);
            send(PROTO_LCP, control(PROTO_REJ, nextIdent(), d));
        }
    }

    private void lcp(byte[] info) {
        if (info.length < 4) {
            return;
        }
        int code = info[0] & 0xFF;
        int id = info[1] & 0xFF;
        int length = Math.min(((info[2] & 0xFF) << 8) | (info[3] & 0xFF), info.length);
        if (length < 4) {
            return;
        }
        byte[] data = new byte[length - 4];
        System.arraycopy(info, 4, data, 0, data.length);
        switch (code) {
            case CONF_REQ:
                if (state == State.CLOSED || state == State.TERMINATING) {
                    // The radio wants a link we don't: tell it so.
                    send(PROTO_LCP, control(TERM_ACK, id, new byte[0]));
                    return;
                }
                if (state == State.OPEN || state == State.IPCP) {
                    // Renegotiation (RFC 1661: This-Layer-Down, our request again).
                    if (state == State.OPEN) {
                        listener.down("the radio renegotiated");
                    }
                    enter(State.LCP);
                    lcpRequest();
                }
                int mru = option16(data, LCP_OPT_MRU);
                peerMru = mru >= 68 ? Math.min(mru, 1500) : DEFAULT_PEER_MRU;
                send(PROTO_LCP, control(CONF_ACK, id, data));
                lcpTheirs = true;
                lcpMaybeOpen();
                break;
            case CONF_ACK:
                if (state == State.LCP) {
                    lcpOurs = true;
                    lcpMaybeOpen();
                }
                break;
            case CONF_NAK:
            case CONF_REJ:
                if (state == State.LCP) {
                    lcpRequest();
                }
                break;
            case TERM_REQ:
                send(PROTO_LCP, control(TERM_ACK, id, new byte[0]));
                if (state == State.TERMINATING || state == State.CLOSED) {
                    enter(State.CLOSED);
                } else {
                    restart("the radio ended the link");
                }
                break;
            case TERM_ACK:
                if (state == State.TERMINATING) {
                    enter(State.CLOSED);
                }
                break;
            case ECHO_REQ:
                if (state == State.IPCP || state == State.OPEN) {
                    byte[] d = new byte[Math.max(4, data.length)];
                    System.arraycopy(data, 0, d, 0, data.length);
                    putInt(d, 0, magic);
                    send(PROTO_LCP, control(ECHO_REP, id, d));
                }
                break;
            case PROTO_REJ:
                if (data.length >= 2 && (((data[0] & 0xFF) << 8) | (data[1] & 0xFF)) == PROTO_IPCP) {
                    restart("the radio rejected IPCP");
                }
                break;
            case ECHO_REP:
            case DISCARD_REQ:
            case CODE_REJ:
                break;
            default:
                byte[] rej = new byte[Math.min(info.length, 64)];
                System.arraycopy(info, 0, rej, 0, rej.length);
                send(PROTO_LCP, control(CODE_REJ, nextIdent(), rej));
                break;
        }
    }

    private void lcpMaybeOpen() {
        if (state == State.LCP && lcpOurs && lcpTheirs) {
            enter(State.IPCP);
            ipcpOurs = ipcpTheirs = false;
            localIp = 0;
            ipcpRequest();
        }
    }

    private void ipcp(byte[] info) {
        if (info.length < 4) {
            return;
        }
        int code = info[0] & 0xFF;
        int id = info[1] & 0xFF;
        int length = Math.min(((info[2] & 0xFF) << 8) | (info[3] & 0xFF), info.length);
        if (length < 4) {
            return;
        }
        byte[] data = new byte[length - 4];
        System.arraycopy(info, 4, data, 0, data.length);
        int addr = option32(data, IPCP_OPT_ADDRESS);
        switch (code) {
            case CONF_REQ:
                if (addr != 0) {
                    peerIp = addr;
                }
                send(PROTO_IPCP, control(CONF_ACK, id, data));
                ipcpTheirs = true;
                if (state == State.OPEN) {
                    // The radio restarted IPCP: ours again too.
                    listener.down("the radio renegotiated IPCP");
                    enter(State.IPCP);
                    ipcpOurs = false;
                    ipcpRequest();
                }
                ipcpMaybeOpen();
                break;
            case CONF_ACK:
                if (state == State.IPCP) {
                    ipcpOurs = true;
                    ipcpMaybeOpen();
                }
                break;
            case CONF_NAK:
                if (state == State.IPCP && addr != 0) {
                    localIp = addr;
                    ipcpRequest();
                }
                break;
            case CONF_REJ:
                restart("the radio has no address to give (is its DMR ID set?)");
                break;
            case TERM_REQ:
                send(PROTO_IPCP, control(TERM_ACK, id, new byte[0]));
                break;
            default:
                break;
        }
    }

    private void ipcpMaybeOpen() {
        if (state == State.IPCP && ipcpOurs && ipcpTheirs && localIp != 0 && peerIp != 0) {
            enter(State.OPEN);
            lastEcho = now;
            listener.up(localIp, peerIp, peerMru);
        }
    }

    private void restart(String reason) {
        boolean wasUp = state == State.OPEN;
        enter(State.LCP);
        lcpRequest();
        if (wasUp) {
            listener.down(reason);
        }
    }

    private void enter(State s) {
        state = s;
        stateSince = now;
        if (s == State.LCP || s == State.CLOSED || s == State.TERMINATING) {
            lcpOurs = lcpTheirs = false;
            ipcpOurs = ipcpTheirs = false;
        }
    }

    private void lcpRequest() {
        send(PROTO_LCP, control(CONF_REQ, nextIdent(), new byte[0]));
    }

    private void ipcpRequest() {
        byte[] opt = new byte[6];
        opt[0] = IPCP_OPT_ADDRESS;
        opt[1] = 6;
        putInt(opt, 2, localIp);
        send(PROTO_IPCP, control(CONF_REQ, nextIdent(), opt));
    }

    // ── helpers ──

    private void send(int proto, byte[] info) {
        lastSend = now;
        framesOut++;
        writer.write(Hdlc.encode(proto, info));
    }

    private int nextIdent() {
        ident = (ident + 1) & 0xFF;
        return ident;
    }

    static byte[] control(int code, int id, byte[] data) {
        byte[] p = new byte[4 + data.length];
        p[0] = (byte) code;
        p[1] = (byte) id;
        p[2] = (byte) (p.length >>> 8);
        p[3] = (byte) p.length;
        System.arraycopy(data, 0, p, 4, data.length);
        return p;
    }

    private static int option16(byte[] data, int type) {
        for (int i = 0; i + 2 <= data.length; ) {
            int t = data[i] & 0xFF, n = data[i + 1] & 0xFF;
            if (n < 2 || i + n > data.length) {
                break;
            }
            if (t == type && n == 4) {
                return ((data[i + 2] & 0xFF) << 8) | (data[i + 3] & 0xFF);
            }
            i += n;
        }
        return -1;
    }

    private static int option32(byte[] data, int type) {
        for (int i = 0; i + 2 <= data.length; ) {
            int t = data[i] & 0xFF, n = data[i + 1] & 0xFF;
            if (n < 2 || i + n > data.length) {
                break;
            }
            if (t == type && n == 6) {
                return ((data[i + 2] & 0xFF) << 24) | ((data[i + 3] & 0xFF) << 16)
                        | ((data[i + 4] & 0xFF) << 8) | (data[i + 5] & 0xFF);
            }
            i += n;
        }
        return 0;
    }

    static void putInt(byte[] b, int off, int v) {
        b[off] = (byte) (v >>> 24);
        b[off + 1] = (byte) (v >>> 16);
        b[off + 2] = (byte) (v >>> 8);
        b[off + 3] = (byte) v;
    }
}
