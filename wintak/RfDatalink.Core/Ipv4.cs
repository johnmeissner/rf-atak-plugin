// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
using System;

namespace RfDatalink.Core
{
    /// <summary>IPv4/UDP and RadioFoundry's DMR addressing (port of core-java Ipv4).</summary>
    public static class Ipv4
    {
        public const int ProtoUdp = 17;
        public const int NetRadio = 12;
        public const int NetHost = 13;
        public const int NetGroup = 225;

        public static uint RadioIp(int dmrId) => ((uint)NetRadio << 24) | ((uint)dmrId & 0xFFFFFF);
        public static uint GroupIp(int talkgroup) => ((uint)NetGroup << 24) | ((uint)talkgroup & 0xFFFFFF);
        public static int IdOf(uint ip) => (int)(ip & 0xFFFFFF);
        public static int NetOf(uint ip) => (int)(ip >> 24);
        public static bool IsGroup(uint ip) => NetOf(ip) == NetGroup;

        public static string Str(uint ip) => (ip >> 24) + "." + ((ip >> 16) & 0xFF) + "." + ((ip >> 8) & 0xFF) + "." + (ip & 0xFF);

        public static int Checksum(byte[] b, int off, int len, int sum)
        {
            int i = off;
            for (; i + 1 < off + len; i += 2)
            {
                sum += (b[i] << 8) | b[i + 1];
            }
            if (i < off + len)
            {
                sum += b[i] << 8;
            }
            while ((sum >> 16) != 0)
            {
                sum = (sum & 0xFFFF) + (sum >> 16);
            }
            return sum;
        }

        public static byte[] Udp(uint src, uint dst, int srcPort, int dstPort, byte[] payload, int ipId)
        {
            int udpLen = 8 + payload.Length;
            var p = new byte[20 + udpLen];
            p[0] = 0x45;
            p[2] = (byte)(p.Length >> 8);
            p[3] = (byte)p.Length;
            p[4] = (byte)(ipId >> 8);
            p[5] = (byte)ipId;
            p[8] = 64;
            p[9] = ProtoUdp;
            Ppp.PutUInt(p, 12, src);
            Ppp.PutUInt(p, 16, dst);
            int ck = ~Checksum(p, 0, 20, 0) & 0xFFFF;
            p[10] = (byte)(ck >> 8);
            p[11] = (byte)ck;
            p[20] = (byte)(srcPort >> 8);
            p[21] = (byte)srcPort;
            p[22] = (byte)(dstPort >> 8);
            p[23] = (byte)dstPort;
            p[24] = (byte)(udpLen >> 8);
            p[25] = (byte)udpLen;
            Buffer.BlockCopy(payload, 0, p, 28, payload.Length);
            int sum = Checksum(p, 12, 8, 0);
            sum += ProtoUdp + udpLen;
            sum = Checksum(p, 20, udpLen, sum);
            int uck = ~sum & 0xFFFF;
            if (uck == 0)
            {
                uck = 0xFFFF;
            }
            p[26] = (byte)(uck >> 8);
            p[27] = (byte)uck;
            return p;
        }

        public sealed class UdpDatagram
        {
            public uint Src, Dst;
            public int SrcPort, DstPort, Ttl;
            public byte[] Payload;
        }

        public static UdpDatagram ParseUdp(byte[] p)
        {
            if (p.Length < 28 || (p[0] & 0xF0) != 0x40)
            {
                return null;
            }
            int ihl = (p[0] & 0x0F) * 4;
            int total = (p[2] << 8) | p[3];
            if (ihl < 20 || total > p.Length || total < ihl + 8)
            {
                return null;
            }
            if ((~Checksum(p, 0, ihl, 0) & 0xFFFF) != 0)
            {
                return null;
            }
            int frag = ((p[6] & 0x3F) << 8) | p[7];
            if (frag != 0 || p[9] != ProtoUdp)
            {
                return null;
            }
            int ulen = (p[ihl + 4] << 8) | p[ihl + 5];
            if (ulen < 8 || ihl + ulen > total)
            {
                return null;
            }
            var payload = new byte[ulen - 8];
            Buffer.BlockCopy(p, ihl + 8, payload, 0, payload.Length);
            return new UdpDatagram
            {
                Src = GetUInt(p, 12),
                Dst = GetUInt(p, 16),
                SrcPort = (p[ihl] << 8) | p[ihl + 1],
                DstPort = (p[ihl + 2] << 8) | p[ihl + 3],
                Ttl = p[8],
                Payload = payload,
            };
        }

        public static uint GetUInt(byte[] b, int off) =>
            ((uint)b[off] << 24) | ((uint)b[off + 1] << 16) | ((uint)b[off + 2] << 8) | b[off + 3];
    }
}
