// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl;

import java.io.IOException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/**
 * The radio's side of the serial port for tests, as RadioFoundry's docs/spec/ppp.md describes it: LCP with
 * MRU 584, ACCM 0 and a magic number, IPCP giving the host 13.ID and being 12.ID, then the IP gateway:
 * UDP to 225.x.y.z / 12.x.y.z goes to the "air", which hands it to the other radios.
 */
public final class FakeRadio implements Datalink.SerialIo {
    public interface Air {
        void transmit(FakeRadio from, int dstIp, int srcPort, int dstPort, byte[] payload);
    }

    public final int dmrId;
    private final Air air;
    private final LinkedBlockingQueue<byte[]> toHost = new LinkedBlockingQueue<>();
    private final Hdlc.Decoder decoder;
    private boolean lcpOpen, ipcpOpen, lcpAckedOurs, lcpAckedTheirs, ipcpAckedOurs, ipcpAckedTheirs;
    private int ident = 40;
    private byte[] pending = new byte[0];
    private int pendingOff;
    volatile boolean closed;
    volatile Predicate<byte[]> dropToAir = p -> false;
    int udpFromHost;

    public FakeRadio(int dmrId, Air air) {
        this.dmrId = dmrId;
        this.air = air;
        this.decoder = new Hdlc.Decoder(700, this::frame);
    }

    int radioIp() {
        return Ipv4.radioIp(dmrId);
    }

    int hostIp() {
        return (Ipv4.NET_HOST << 24) | dmrId;
    }

    // ── host side of the port ──

    @Override
    public synchronized int read(byte[] buf, int timeoutMs) throws IOException {
        if (closed) {
            throw new IOException("closed");
        }
        if (pendingOff >= pending.length) {
            try {
                byte[] next = toHost.poll(timeoutMs, TimeUnit.MILLISECONDS);
                if (next == null) {
                    return 0;
                }
                pending = next;
                pendingOff = 0;
            } catch (InterruptedException e) {
                throw new IOException("interrupted");
            }
        }
        int n = Math.min(buf.length, pending.length - pendingOff);
        System.arraycopy(pending, pendingOff, buf, 0, n);
        pendingOff += n;
        return n;
    }

    @Override
    public void write(byte[] data) {
        synchronized (decoder) {
            decoder.input(data, 0, data.length);
        }
    }

    @Override
    public void close() {
        closed = true;
    }

    public boolean up() {
        return lcpOpen && ipcpOpen;
    }

    // ── radio ──

    private void send(int proto, byte[] info) {
        toHost.add(Hdlc.encode(proto, info));
    }

    private void frame(int proto, byte[] info) {
        if (proto == Ppp.PROTO_LCP) {
            int code = info[0] & 0xFF, id = info[1] & 0xFF;
            int len = ((info[2] & 0xFF) << 8) | (info[3] & 0xFF);
            byte[] data = new byte[len - 4];
            System.arraycopy(info, 4, data, 0, data.length);
            switch (code) {
                case Ppp.CONF_REQ:
                    send(Ppp.PROTO_LCP, Ppp.control(Ppp.CONF_ACK, id, data));
                    lcpAckedTheirs = true;
                    if (!lcpAckedOurs) {
                        byte[] opts = {1, 4, 0x02, 0x48, 2, 6, 0, 0, 0, 0, 5, 6, 0x12, 0x34, 0x56, 0x78};
                        send(Ppp.PROTO_LCP, Ppp.control(Ppp.CONF_REQ, ++ident, opts));
                    }
                    break;
                case Ppp.CONF_ACK:
                    lcpAckedOurs = true;
                    break;
                case Ppp.TERM_REQ:
                    send(Ppp.PROTO_LCP, Ppp.control(Ppp.TERM_ACK, id, new byte[0]));
                    lcpOpen = ipcpOpen = lcpAckedOurs = lcpAckedTheirs = ipcpAckedOurs = ipcpAckedTheirs = false;
                    return;
                default:
                    break;
            }
            boolean was = lcpOpen;
            lcpOpen = lcpAckedOurs && lcpAckedTheirs;
            if (lcpOpen && !was) {
                byte[] opt = new byte[6];
                opt[0] = 3;
                opt[1] = 6;
                Ppp.putInt(opt, 2, radioIp());
                send(Ppp.PROTO_IPCP, Ppp.control(Ppp.CONF_REQ, ++ident, opt));
            }
        } else if (proto == Ppp.PROTO_IPCP && lcpOpen) {
            int code = info[0] & 0xFF, id = info[1] & 0xFF;
            int len = ((info[2] & 0xFF) << 8) | (info[3] & 0xFF);
            byte[] data = new byte[len - 4];
            System.arraycopy(info, 4, data, 0, data.length);
            if (code == Ppp.CONF_REQ) {
                int asked = data.length >= 6 ? Ipv4.getInt(data, 2) : 0;
                if (asked == hostIp()) {
                    send(Ppp.PROTO_IPCP, Ppp.control(Ppp.CONF_ACK, id, data));
                    ipcpAckedTheirs = true;
                } else {
                    byte[] opt = new byte[6];
                    opt[0] = 3;
                    opt[1] = 6;
                    Ppp.putInt(opt, 2, hostIp());
                    send(Ppp.PROTO_IPCP, Ppp.control(Ppp.CONF_NAK, id, opt));
                }
            } else if (code == Ppp.CONF_ACK) {
                ipcpAckedOurs = true;
            }
            ipcpOpen = ipcpAckedOurs && ipcpAckedTheirs;
        } else if (proto == Ppp.PROTO_IP && up()) {
            Ipv4.Udp u = Ipv4.parseUdp(info);
            if (u == null) {
                throw new AssertionError("the host sent a bad IPv4/UDP packet");
            }
            if (u.src != hostIp()) {
                throw new AssertionError("source " + Ipv4.str(u.src) + " isn't the host's " + Ipv4.str(hostIp()));
            }
            if (info.length > 584) {
                throw new AssertionError("packet of " + info.length + " bytes is over the MRU");
            }
            udpFromHost++;
            if (!dropToAir.test(u.payload)) {
                air.transmit(this, u.dst, u.srcPort, u.dstPort, u.payload);
            }
        }
    }

    /** A datagram heard on the air from radio fromId (sent by its host): give it to our host. */
    public void heard(int fromId, int dstIp, int srcPort, int dstPort, byte[] payload) {
        if (!up()) {
            return;
        }
        int src = (Ipv4.NET_HOST << 24) | fromId;
        int dst = Ipv4.isGroup(dstIp) ? dstIp : (dstIp == radioIp() ? hostIp() : dstIp);
        send(Ppp.PROTO_IP, Ipv4.udp(src, dst, srcPort, dstPort, payload, 7));
    }
}
