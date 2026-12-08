// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
using System;
using System.IO;

namespace RfDatalink.Core
{
    /// <summary>RFC 1662 HDLC-like framing for PPP (port of core-java Hdlc).</summary>
    public static class Hdlc
    {
        public const int Flag = 0x7E;
        public const int Esc = 0x7D;
        public const int FcsGood = 0xF0B8;

        public static int Fcs16(byte[] data, int off, int len, int fcs)
        {
            for (int i = off; i < off + len; i++)
            {
                fcs ^= data[i];
                for (int b = 0; b < 8; b++)
                {
                    fcs = (fcs & 1) != 0 ? (fcs >> 1) ^ 0x8408 : fcs >> 1;
                }
            }
            return fcs & 0xFFFF;
        }

        public static byte[] Encode(int protocol, byte[] info) => Encode(protocol, info, 0, info.Length);

        public static byte[] Encode(int protocol, byte[] info, int off, int len)
        {
            var body = new byte[4 + len + 2];
            body[0] = 0xFF;
            body[1] = 0x03;
            body[2] = (byte)(protocol >> 8);
            body[3] = (byte)protocol;
            Buffer.BlockCopy(info, off, body, 4, len);
            int fcs = Fcs16(body, 0, 4 + len, 0xFFFF) ^ 0xFFFF;
            body[4 + len] = (byte)fcs;
            body[5 + len] = (byte)(fcs >> 8);
            var output = new MemoryStream(body.Length * 2 + 2);
            output.WriteByte(Flag);
            foreach (byte b in body)
            {
                if (b < 0x20 || b == Flag || b == Esc)
                {
                    output.WriteByte(Esc);
                    output.WriteByte((byte)(b ^ 0x20));
                }
                else
                {
                    output.WriteByte(b);
                }
            }
            output.WriteByte(Flag);
            return output.ToArray();
        }

        public sealed class Decoder
        {
            private readonly byte[] _buf;
            private readonly Action<int, byte[]> _sink;
            private int _len;
            private bool _esc, _overflow;

            public int BadFrames { get; private set; }

            public Decoder(int maxFrame, Action<int, byte[]> sink)
            {
                _buf = new byte[maxFrame + 8];
                _sink = sink;
            }

            public void Input(byte[] data, int off, int n)
            {
                for (int i = off; i < off + n; i++)
                {
                    int b = data[i];
                    if (b == Flag)
                    {
                        Finish();
                    }
                    else if (b == Esc)
                    {
                        _esc = true;
                    }
                    else
                    {
                        if (_esc)
                        {
                            b ^= 0x20;
                            _esc = false;
                        }
                        if (_len < _buf.Length)
                        {
                            _buf[_len++] = (byte)b;
                        }
                        else
                        {
                            _overflow = true;
                        }
                    }
                }
            }

            private void Finish()
            {
                if (_overflow)
                {
                    BadFrames++;
                }
                else if (_len >= 6)
                {
                    if (Fcs16(_buf, 0, _len, 0xFFFF) == FcsGood && _buf[0] == 0xFF && _buf[1] == 0x03)
                    {
                        int proto = (_buf[2] << 8) | _buf[3];
                        var info = new byte[_len - 6];
                        Buffer.BlockCopy(_buf, 4, info, 0, info.Length);
                        _sink(proto, info);
                    }
                    else
                    {
                        BadFrames++;
                    }
                }
                else if (_len > 0)
                {
                    BadFrames++;
                }
                _len = 0;
                _esc = false;
                _overflow = false;
            }
        }
    }
}
