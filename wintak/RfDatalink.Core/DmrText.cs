// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
using System;
using System.Text;

namespace RfDatalink.Core
{
    /// <summary>ETSI IP text (UDP 5016) and Motorola TMS (UDP 4007), as RadioFoundry carries them.</summary>
    public static class DmrText
    {
        public const int PortEtsi = 5016;
        public const int PortTms = 4007;
        public const int MaxChars = 140;

        public static byte[] EncodeEtsi(string text) => Encoding.BigEndianUnicode.GetBytes(Clip(text));

        public static string DecodeEtsi(byte[] p)
        {
            int off = 0;
            bool le = false;
            if (p.Length >= 2)
            {
                int bom = (p[0] << 8) | p[1];
                if (bom == 0xFEFF)
                {
                    off = 2;
                }
                else if (bom == 0xFFFE)
                {
                    off = 2;
                    le = true;
                }
            }
            int n = (p.Length - off) / 2 * 2;
            string s = (le ? Encoding.Unicode : Encoding.BigEndianUnicode).GetString(p, off, n);
            int z = s.IndexOf('\0');
            return Trim(z >= 0 ? s.Substring(0, z) : s);
        }

        public static byte[] EncodeTms(string text, int seq)
        {
            byte[] u = Encoding.Unicode.GetBytes(Clip(text));
            var p = new byte[6 + u.Length];
            int len = p.Length - 2;
            p[0] = (byte)(len >> 8);
            p[1] = (byte)len;
            p[2] = 0xA0;
            p[3] = 0x00;
            p[4] = (byte)(0x80 | (seq & 0x1F));
            p[5] = 0x04;
            Buffer.BlockCopy(u, 0, p, 6, u.Length);
            return p;
        }

        public static string DecodeTms(byte[] p)
        {
            if (p.Length < 4)
            {
                return null;
            }
            int h = p[2];
            int end = Math.Min(((p[0] << 8) | p[1]) + 2, p.Length);
            int idx = 4 + p[3];
            if ((h & 0x1F) == 0x1F || (h & 0x10) != 0 || (h & 0x0F) != 0)
            {
                return null;
            }
            if ((h & 0x80) != 0)
            {
                while (idx < end)
                {
                    if ((p[idx++] & 0x80) == 0)
                    {
                        break;
                    }
                }
            }
            var sb = new StringBuilder();
            for (; idx + 1 < end; idx += 2)
            {
                char c = (char)(p[idx] | (p[idx + 1] << 8));
                if (c == 0)
                {
                    break;
                }
                sb.Append(c);
            }
            return Trim(sb.ToString());
        }

        private static string Clip(string text)
        {
            string t = text ?? "";
            return t.Length > MaxChars ? t.Substring(0, MaxChars) : t;
        }

        private static string Trim(string s) => s.Trim('\r', '\n');
    }
}
