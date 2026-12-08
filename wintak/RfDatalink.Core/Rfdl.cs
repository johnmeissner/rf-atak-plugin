// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
using System;
using System.Collections.Generic;
using System.Linq;

namespace RfDatalink.Core
{
    /// <summary>The RF Datalink protocol: fragmentation, reassembly, repair (port of core-java Rfdl; PROTOCOL.md).</summary>
    public static class Rfdl
    {
        public const int Port = 17400;
        public const int Magic = 0xD1;
        public const int Header = 6;
        public const int MaxDatagram = 540;
        public const int MaxFragment = MaxDatagram - Header;
        public const int MaxFragments = 255;
        public const int MaxMessage = MaxFragment * MaxFragments;

        public const int TypeCot = 1;
        public const int TypeVoice = 2;
        public const int TypeRepair = 3;
        public const int FlagResent = 0x1;

        public sealed class Datagram
        {
            public readonly int Type, Flags, MsgId, Index, Count;
            public readonly byte[] Data;

            public Datagram(int type, int flags, int msgId, int index, int count, byte[] data)
            {
                Type = type;
                Flags = flags;
                MsgId = msgId;
                Index = index;
                Count = count;
                Data = data;
            }

            public byte[] Encode()
            {
                var b = new byte[Header + Data.Length];
                b[0] = Magic;
                b[1] = (byte)((Flags << 4) | (Type & 0x0F));
                b[2] = (byte)(MsgId >> 8);
                b[3] = (byte)MsgId;
                b[4] = (byte)Index;
                b[5] = (byte)Count;
                Buffer.BlockCopy(Data, 0, b, Header, Data.Length);
                return b;
            }

            public static Datagram Decode(byte[] b)
            {
                if (b.Length < Header || b[0] != Magic)
                {
                    return null;
                }
                int count = b[5], index = b[4];
                if (count == 0 || index >= count)
                {
                    return null;
                }
                var d = new byte[b.Length - Header];
                Buffer.BlockCopy(b, Header, d, 0, d.Length);
                return new Datagram(b[1] & 0x0F, (b[1] & 0xF0) >> 4, (b[2] << 8) | b[3], index, count, d);
            }
        }

        public static List<Datagram> Fragment(int type, int msgId, byte[] message)
        {
            if (message.Length > MaxMessage)
            {
                throw new ArgumentException("message of " + message.Length + " bytes is over " + MaxMessage);
            }
            int count = Math.Max(1, (message.Length + MaxFragment - 1) / MaxFragment);
            int baseLen = message.Length / count, extra = message.Length % count;
            var output = new List<Datagram>(count);
            int off = 0;
            for (int i = 0; i < count; i++)
            {
                int n = baseLen + (i < extra ? 1 : 0);
                var d = new byte[n];
                Buffer.BlockCopy(message, off, d, 0, n);
                off += n;
                output.Add(new Datagram(type, 0, msgId & 0xFFFF, i, count, d));
            }
            return output;
        }

        public static byte[] RepairRequest(int senderId, int msgId, IList<int> missing)
        {
            int n = Math.Min(missing.Count, 200);
            var b = new byte[6 + n];
            b[0] = (byte)(senderId >> 16);
            b[1] = (byte)(senderId >> 8);
            b[2] = (byte)senderId;
            b[3] = (byte)(msgId >> 8);
            b[4] = (byte)msgId;
            b[5] = (byte)n;
            for (int i = 0; i < n; i++)
            {
                b[6 + i] = (byte)missing[i];
            }
            return b;
        }

        public sealed class Repair
        {
            public int SenderId, MsgId;
            public List<int> Missing;

            public static Repair Decode(byte[] b)
            {
                if (b.Length < 6 || b.Length < 6 + b[5])
                {
                    return null;
                }
                var m = new List<int>();
                for (int i = 0; i < b[5]; i++)
                {
                    m.Add(b[6 + i]);
                }
                return new Repair { SenderId = (b[0] << 16) | (b[1] << 8) | b[2], MsgId = (b[3] << 8) | b[4], Missing = m };
            }
        }

        public sealed class Complete
        {
            public int SenderId, Type, MsgId;
            public byte[] Message;
        }

        public sealed class Gap
        {
            public int SenderId, MsgId;
            public List<int> Missing;
        }

        public sealed class Reassembler
        {
            private sealed class Partial
            {
                public int Type, Count, Have, Asked;
                public byte[][] Parts;
                public long LastHeard, LastAsked;
                public bool Done;
            }

            private readonly Dictionary<long, Partial> _partials = new Dictionary<long, Partial>();
            private readonly long _quietMs, _expireMs;
            private readonly int _maxAsks;

            public Reassembler(long quietMs, long expireMs, int maxAsks)
            {
                _quietMs = quietMs;
                _expireMs = expireMs;
                _maxAsks = maxAsks;
            }

            private static long Key(int senderId, int msgId) => ((long)(senderId & 0xFFFFFF) << 16) | (uint)(msgId & 0xFFFF);

            public Complete Add(int senderId, Datagram d, long now)
            {
                long k = Key(senderId, d.MsgId);
                _partials.TryGetValue(k, out var p);
                if (p != null && (p.Count != d.Count || p.Type != d.Type))
                {
                    if (!p.Done && p.Have > 0 && now - p.LastHeard < _quietMs)
                    {
                        return null;
                    }
                    p = null;
                }
                if (p == null)
                {
                    p = new Partial { Type = d.Type, Count = d.Count, Parts = new byte[d.Count][] };
                    _partials[k] = p;
                }
                p.LastHeard = now;
                if (p.Done || p.Parts[d.Index] != null)
                {
                    return null;
                }
                p.Parts[d.Index] = d.Data;
                p.Have++;
                if (p.Have < p.Count)
                {
                    return null;
                }
                p.Done = true;
                int total = p.Parts.Sum(x => x.Length);
                var m = new byte[total];
                int off = 0;
                for (int i = 0; i < p.Count; i++)
                {
                    Buffer.BlockCopy(p.Parts[i], 0, m, off, p.Parts[i].Length);
                    off += p.Parts[i].Length;
                    p.Parts[i] = new byte[0];
                }
                return new Complete { SenderId = senderId, Type = p.Type, MsgId = d.MsgId, Message = m };
            }

            public List<Gap> Gaps(long now)
            {
                var output = new List<Gap>();
                foreach (var k in _partials.Keys.ToList())
                {
                    var p = _partials[k];
                    if (now - p.LastHeard > _expireMs)
                    {
                        _partials.Remove(k);
                        continue;
                    }
                    if (p.Done || p.Asked >= _maxAsks || now - p.LastHeard < _quietMs
                        || (p.Asked > 0 && now - p.LastAsked < _quietMs * 2))
                    {
                        continue;
                    }
                    var missing = new List<int>();
                    for (int i = 0; i < p.Count; i++)
                    {
                        if (p.Parts[i] == null)
                        {
                            missing.Add(i);
                        }
                    }
                    p.Asked++;
                    p.LastAsked = now;
                    output.Add(new Gap { SenderId = (int)(k >> 16), MsgId = (int)(k & 0xFFFF), Missing = missing });
                }
                return output;
            }

            public int[] Progress(int senderId, int msgId)
            {
                return _partials.TryGetValue(Key(senderId, msgId), out var p) ? new[] { p.Have, p.Count } : null;
            }
        }
    }
}
