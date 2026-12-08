// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl;

import java.io.ByteArrayOutputStream;

/**
 * RFC 1662 HDLC-like framing for PPP: flag 0x7E, control escape 0x7D, FCS-16.
 * Every control character is escaped on send (we never narrow the ACCM), which the radio
 * accepts whatever it asked for (docs/spec/ppp.md 1 in RadioFoundry).
 */
public final class Hdlc {
    public static final int FLAG = 0x7E;
    public static final int ESC = 0x7D;
    /** Good-frame FCS residue (RFC 1662 C.2). */
    public static final int FCS_GOOD = 0xF0B8;

    private Hdlc() {}

    public static int fcs16(byte[] data, int off, int len, int fcs) {
        for (int i = off; i < off + len; i++) {
            fcs ^= data[i] & 0xFF;
            for (int b = 0; b < 8; b++) {
                fcs = (fcs & 1) != 0 ? (fcs >>> 1) ^ 0x8408 : fcs >>> 1;
            }
        }
        return fcs & 0xFFFF;
    }

    /** One frame: flag, FF 03, protocol, information, FCS, flag; control characters escaped. */
    public static byte[] encode(int protocol, byte[] info, int off, int len) {
        byte[] body = new byte[4 + len + 2];
        body[0] = (byte) 0xFF;
        body[1] = 0x03;
        body[2] = (byte) (protocol >>> 8);
        body[3] = (byte) protocol;
        System.arraycopy(info, off, body, 4, len);
        int fcs = fcs16(body, 0, 4 + len, 0xFFFF) ^ 0xFFFF;
        body[4 + len] = (byte) fcs;
        body[5 + len] = (byte) (fcs >>> 8);
        ByteArrayOutputStream out = new ByteArrayOutputStream(body.length * 2 + 2);
        out.write(FLAG);
        for (byte value : body) {
            int b = value & 0xFF;
            if (b < 0x20 || b == FLAG || b == ESC) {
                out.write(ESC);
                out.write(b ^ 0x20);
            } else {
                out.write(b);
            }
        }
        out.write(FLAG);
        return out.toByteArray();
    }

    public static byte[] encode(int protocol, byte[] info) {
        return encode(protocol, info, 0, info.length);
    }

    /** Receives a byte stream and hands out good frames. Not thread safe. */
    public static final class Decoder {
        public interface FrameSink {
            /** A frame with a good FCS and FF 03: its protocol and information field. */
            void frame(int protocol, byte[] info);
        }

        private final byte[] buf;
        private int len;
        private boolean esc;
        private boolean overflow;
        private int badFrames;
        private final FrameSink sink;

        public Decoder(int maxFrame, FrameSink sink) {
            this.buf = new byte[maxFrame + 8];
            this.sink = sink;
        }

        public int badFrames() {
            return badFrames;
        }

        public void input(byte[] data, int off, int n) {
            for (int i = off; i < off + n; i++) {
                int b = data[i] & 0xFF;
                if (b == FLAG) {
                    finish();
                } else if (b == ESC) {
                    esc = true;
                } else {
                    if (esc) {
                        b ^= 0x20;
                        esc = false;
                    }
                    if (len < buf.length) {
                        buf[len++] = (byte) b;
                    } else {
                        overflow = true;
                    }
                }
            }
        }

        private void finish() {
            if (overflow) {
                badFrames++;
            } else if (len >= 6) {
                if (fcs16(buf, 0, len, 0xFFFF) == FCS_GOOD && (buf[0] & 0xFF) == 0xFF && buf[1] == 0x03) {
                    int proto = ((buf[2] & 0xFF) << 8) | (buf[3] & 0xFF);
                    byte[] info = new byte[len - 6];
                    System.arraycopy(buf, 4, info, 0, info.length);
                    sink.frame(proto, info);
                } else {
                    badFrames++;
                }
            } else if (len > 0) {
                badFrames++;
            }
            len = 0;
            esc = false;
            overflow = false;
        }
    }
}
