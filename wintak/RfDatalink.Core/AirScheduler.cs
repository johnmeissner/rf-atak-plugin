// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
using System;
using System.Collections.Generic;

namespace RfDatalink.Core
{
    /// <summary>Paces datagrams to the radio by estimated air time (port of core-java AirScheduler).</summary>
    public sealed class AirScheduler
    {
        public const int PrioControl = 0, PrioText = 1, PrioCot = 2, PrioVoice = 3;
        internal const long BacklogMs = 5000;
        internal const int BacklogBytes = 1400;
        internal const long RxHoldoffMs = 1500;
        internal const long BurstMs = 60;
        internal const long GuardMs = 250;

        public sealed class Item
        {
            public readonly uint DstIp;
            public readonly int SrcPort, DstPort, Priority;
            public readonly byte[] Payload;
            internal readonly long Queued, MaxAgeMs;

            public Item(uint dstIp, int srcPort, int dstPort, byte[] payload, int priority, long queued, long maxAgeMs)
            {
                DstIp = dstIp;
                SrcPort = srcPort;
                DstPort = dstPort;
                Payload = payload;
                Priority = priority;
                Queued = queued;
                MaxAgeMs = maxAgeMs;
            }
        }

        private readonly object _lock = new object();
        private readonly List<Item> _queue = new List<Item>();
        private readonly List<long[]> _inRadio = new List<long[]>();
        private readonly double _speed;
        private long _busyUntil;
        private int _bytesInRadio;
        private long _lastRxAir = long.MinValue / 2;
        private int _dropped;

        public AirScheduler() : this(1.0) { }

        public AirScheduler(double speed) { _speed = speed; }

        public static long AirtimeMs(int udpPayload)
        {
            int octets = udpPayload + 8 + 4;
            int blocks = (octets + 11) / 12;
            int preambles = Math.Max(2, Math.Min(16, 64 - 1 - blocks));
            return (preambles + 1 + blocks) * BurstMs + GuardMs;
        }

        private long Cost(int len) => (long)(AirtimeMs(len) / _speed);

        public void Add(Item item)
        {
            lock (_lock)
            {
                int i = _queue.Count;
                while (i > 0 && _queue[i - 1].Priority > item.Priority)
                {
                    i--;
                }
                _queue.Insert(i, item);
            }
        }

        public void HeardAir(long now) { lock (_lock) { _lastRxAir = now; } }

        public int Size { get { lock (_lock) { return _queue.Count; } } }

        public int Dropped { get { lock (_lock) { return _dropped; } } }

        public long BacklogMsAt(long now)
        {
            lock (_lock)
            {
                long t = Math.Max(0, _busyUntil - now);
                foreach (var it in _queue)
                {
                    t += Cost(it.Payload.Length);
                }
                return t;
            }
        }

        public void Clear()
        {
            lock (_lock)
            {
                _queue.Clear();
                _inRadio.Clear();
                _bytesInRadio = 0;
                _busyUntil = 0;
            }
        }

        public List<Item> Due(long now)
        {
            lock (_lock)
            {
                var output = new List<Item>();
                _inRadio.RemoveAll(e =>
                {
                    if (e[0] <= now)
                    {
                        _bytesInRadio -= (int)e[1];
                        return true;
                    }
                    return false;
                });
                _dropped += _queue.RemoveAll(i => now - i.Queued > i.MaxAgeMs);
                if (now - _lastRxAir < (long)(RxHoldoffMs / _speed))
                {
                    return output;
                }
                while (_queue.Count > 0)
                {
                    var i = _queue[0];
                    long air = Cost(i.Payload.Length);
                    long start = Math.Max(_busyUntil, now);
                    if (start - now > (long)(BacklogMs / _speed) && _bytesInRadio > 0)
                    {
                        break;
                    }
                    if (_bytesInRadio + i.Payload.Length + 36 > BacklogBytes && _bytesInRadio > 0)
                    {
                        break;
                    }
                    _queue.RemoveAt(0);
                    _busyUntil = start + air;
                    _bytesInRadio += i.Payload.Length + 36;
                    _inRadio.Add(new[] { _busyUntil, (long)(i.Payload.Length + 36) });
                    output.Add(i);
                }
                return output;
            }
        }
    }
}
