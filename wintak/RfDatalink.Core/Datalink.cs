// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Threading;

namespace RfDatalink.Core
{
    public enum LinkState { Disconnected, Negotiating, Connected }

    public interface ISerialIo
    {
        /// <summary>Up to buf.Length bytes; 0 after timeoutMs with nothing. IOException when the port is gone.</summary>
        int Read(byte[] buf, int timeoutMs);

        void Write(byte[] data);

        void Close();
    }

    public interface IDatalinkListener
    {
        void State(LinkState state, string detail);
        void Cot(string xml, int senderId);
        void Voice(VoiceMessage message, int senderId);
        void Text(string text, int senderId, uint dstIp, bool tms);
        void Incoming(int senderId, int type, int have, int count);
        void Log(string line);
    }

    public sealed class Destination
    {
        public bool Group { get; }
        public int Id { get; }

        public Destination(bool group, int id)
        {
            Group = group;
            Id = id & 0xFFFFFF;
        }

        public uint Ip => Group ? Ipv4.GroupIp(Id) : Ipv4.RadioIp(Id);

        public override string ToString() => (Group ? "TG " : "ID ") + Id;
    }

    /// <summary>The radio datalink (port of core-java Datalink). Listener calls come on one thread of their own.</summary>
    public sealed class Datalink : IDisposable
    {
        private const long SentKeepMs = 180_000;

        private sealed class Sent
        {
            public int Type;
            public uint DstIp;
            public List<Rfdl.Datagram> Parts;
            public long At;
            public int Repairs;
        }

        private readonly IDatalinkListener _listener;
        private readonly object _lock = new object();
        private readonly Random _random = new Random();
        private readonly AirScheduler _air;
        private readonly Rfdl.Reassembler _reassembler = new Rfdl.Reassembler(6_000, 300_000, 2);
        private readonly BlockingCollection<Action> _events = new BlockingCollection<Action>();
        private readonly Thread _eventThread;
        private readonly Dictionary<int, Sent> _sent = new Dictionary<int, Sent>();

        public readonly CotPolicy Policy = new CotPolicy();

        private volatile Destination _destination = new Destination(true, 9);
        private volatile bool _acceptAllGroups = true;
        private volatile bool _running;
        private volatile ISerialIo _io;
        private volatile int _radioId;
        private volatile LinkState _state = LinkState.Disconnected;
        private Ppp _ppp;
        private Thread _reader, _ticker;
        private int _msgId, _ipId, _tmsSeq;
        private long _datagramsIn, _datagramsOut;

        public Datalink(IDatalinkListener listener) : this(listener, 1.0) { }

        internal Datalink(IDatalinkListener listener, double airSpeed)
        {
            _listener = listener;
            _air = new AirScheduler(airSpeed);
            _msgId = _random.Next(0x10000);
            _ipId = _random.Next(0x10000);
            _tmsSeq = _random.Next(32);
            _eventThread = new Thread(() =>
            {
                foreach (var a in _events.GetConsumingEnumerable())
                {
                    try { a(); } catch (Exception) { /* a listener's problem must not stop the link */ }
                }
            })
            { IsBackground = true, Name = "rfdl-events" };
            _eventThread.Start();
        }

        public static long Now() => DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();

        public Destination Destination
        {
            get => _destination;
            set => _destination = value;
        }

        public bool AcceptAllGroups
        {
            get => _acceptAllGroups;
            set => _acceptAllGroups = value;
        }

        public LinkState State => _state;

        public int RadioId => _radioId;

        public long BacklogMs => _air.BacklogMsAt(Now());

        public string Stats()
        {
            lock (_lock)
            {
                return "in " + _datagramsIn + ", out " + _datagramsOut + ", queued " + _air.Size + ", dropped " + _air.Dropped
                    + (_ppp != null ? ", PPP frames in " + _ppp.FramesIn + " out " + _ppp.FramesOut + " bad " + _ppp.BadFrames : "");
            }
        }

        // ── connection ──

        private sealed class PppEvents : Ppp.IListener
        {
            private readonly Datalink _d;
            public PppEvents(Datalink d) { _d = d; }

            public void Up(uint localIp, uint peerIp, int peerMru)
            {
                _d._radioId = Ipv4.IdOf(peerIp);
                _d.SetState(LinkState.Connected, "radio " + _d._radioId + " (" + Ipv4.Str(peerIp) + "), us " + Ipv4.Str(localIp));
            }

            public void Down(string reason) => _d.SetState(LinkState.Negotiating, reason);

            public void Ip(byte[] packet) => _d.IpIn(packet);
        }

        public void Connect(ISerialIo port)
        {
            Disconnect();
            lock (_lock)
            {
                _io = port;
                _running = true;
                _ppp = new Ppp(WriteSerial, new PppEvents(this), _random);
                SetState(LinkState.Negotiating, "starting PPP");
                _ppp.Open(Now());
            }
            _reader = new Thread(ReadLoop) { IsBackground = true, Name = "rfdl-serial" };
            _reader.Start();
            _ticker = new Thread(TickLoop) { IsBackground = true, Name = "rfdl-tick" };
            _ticker.Start();
        }

        public void Disconnect()
        {
            ISerialIo port;
            lock (_lock)
            {
                if (!_running)
                {
                    return;
                }
                if (_ppp != null && _ppp.IsUp)
                {
                    _ppp.Close(Now());
                }
                _running = false;
                port = _io;
                _io = null;
                _air.Clear();
            }
            Thread.Sleep(150);
            port?.Close();
            _radioId = 0;
            SetState(LinkState.Disconnected, "disconnected");
        }

        private void ReadLoop()
        {
            var buf = new byte[1024];
            var port = _io;
            while (_running && port == _io)
            {
                try
                {
                    int n = port.Read(buf, 200);
                    if (n > 0)
                    {
                        lock (_lock)
                        {
                            _ppp?.Input(buf, 0, n, Now());
                        }
                    }
                }
                catch (Exception e) when (e is IOException || e is InvalidOperationException || e is UnauthorizedAccessException)
                {
                    if (_running && port == _io)
                    {
                        Log("serial port: " + e.Message);
                        _running = false;
                        port.Close();
                        _radioId = 0;
                        SetState(LinkState.Disconnected, "serial port lost: " + e.Message);
                    }
                    return;
                }
            }
        }

        private void TickLoop()
        {
            while (_running)
            {
                long now = Now();
                List<Rfdl.Gap> gaps;
                lock (_lock)
                {
                    if (_ppp == null)
                    {
                        return;
                    }
                    _ppp.Tick(now);
                    if (_ppp.IsUp)
                    {
                        foreach (var it in _air.Due(now))
                        {
                            _ipId = (_ipId + 1) & 0xFFFF;
                            var pkt = Ipv4.Udp(_ppp.LocalIp, it.DstIp, it.SrcPort, it.DstPort, it.Payload, _ipId);
                            if (_ppp.SendIp(pkt))
                            {
                                _datagramsOut++;
                            }
                        }
                    }
                    gaps = _reassembler.Gaps(now);
                    foreach (var k in _sent.Where(e => now - e.Value.At > SentKeepMs).Select(e => e.Key).ToList())
                    {
                        _sent.Remove(k);
                    }
                }
                foreach (var g in gaps)
                {
                    if (g.Missing.Count == 0)
                    {
                        continue;
                    }
                    Log("asking " + g.SenderId + " again for " + g.Missing.Count + " piece(s) of message " + g.MsgId);
                    Enqueue(Rfdl.TypeRepair, Rfdl.RepairRequest(g.SenderId, g.MsgId, g.Missing), Ipv4.RadioIp(g.SenderId),
                        AirScheduler.PrioControl, 30_000, false);
                }
                Thread.Sleep(50);
            }
        }

        private void WriteSerial(byte[] bytes)
        {
            var port = _io;
            if (port == null)
            {
                return;
            }
            try
            {
                port.Write(bytes);
            }
            catch (Exception e) when (e is IOException || e is InvalidOperationException || e is TimeoutException)
            {
                Log("serial write: " + e.Message);
            }
        }

        // ── send ──

        public bool SendCot(string xml, string selfUid)
        {
            if (_state != LinkState.Connected || !Policy.ShouldSend(xml, selfUid, Now()))
            {
                return false;
            }
            Enqueue(Rfdl.TypeCot, CotCodec.Encode(CotCodec.Slim(xml)), _destination.Ip,
                CotPolicy.IsChat(CotPolicy.Type(xml)) ? AirScheduler.PrioText : AirScheduler.PrioCot, 120_000, true);
            return true;
        }

        public bool SendCotNow(string xml)
        {
            if (_state != LinkState.Connected)
            {
                return false;
            }
            Enqueue(Rfdl.TypeCot, CotCodec.Encode(CotCodec.Slim(xml)), _destination.Ip, AirScheduler.PrioText, 120_000, true);
            return true;
        }

        public bool SendVoice(VoiceMessage m)
        {
            if (_state != LinkState.Connected)
            {
                return false;
            }
            Enqueue(Rfdl.TypeVoice, m.Encode(), _destination.Ip, AirScheduler.PrioVoice, 600_000, true);
            return true;
        }

        public bool SendText(string text, Destination to, bool tms)
        {
            if (_state != LinkState.Connected)
            {
                return false;
            }
            int port = tms ? DmrText.PortTms : DmrText.PortEtsi;
            byte[] payload;
            lock (_lock)
            {
                if (tms)
                {
                    _tmsSeq = (_tmsSeq + 1) & 0x1F;
                    payload = DmrText.EncodeTms(text, _tmsSeq);
                }
                else
                {
                    payload = DmrText.EncodeEtsi(text);
                }
            }
            _air.Add(new AirScheduler.Item(to.Ip, port, port, payload, AirScheduler.PrioText, Now(), 120_000));
            return true;
        }

        public static long EstimateAirtimeMs(int messageBytes)
        {
            int count = Math.Max(1, (messageBytes + Rfdl.MaxFragment - 1) / Rfdl.MaxFragment);
            long t = 0;
            int left = messageBytes;
            for (int i = 0; i < count; i++)
            {
                int n = Math.Min(left, (messageBytes + count - 1) / count);
                left -= n;
                t += AirScheduler.AirtimeMs(n + Rfdl.Header);
            }
            return t;
        }

        private void Enqueue(int type, byte[] message, uint dstIp, int prio, long maxAgeMs, bool keep)
        {
            long now = Now();
            List<Rfdl.Datagram> parts;
            lock (_lock)
            {
                _msgId = (_msgId + 1) & 0xFFFF;
                parts = Rfdl.Fragment(type, _msgId, message);
                if (keep)
                {
                    _sent[_msgId] = new Sent { Type = type, DstIp = dstIp, Parts = parts, At = now };
                }
            }
            foreach (var d in parts)
            {
                _air.Add(new AirScheduler.Item(dstIp, Rfdl.Port, Rfdl.Port, d.Encode(), prio, now, maxAgeMs));
            }
            if (parts.Count > 1)
            {
                Log("queued " + TypeName(type) + " of " + message.Length + " bytes in " + parts.Count + " datagrams, about "
                    + EstimateAirtimeMs(message.Length) / 1000 + " s on air");
            }
        }

        // ── receive ──

        private void IpIn(byte[] packet)
        {
            var u = Ipv4.ParseUdp(packet);
            if (u == null)
            {
                return;
            }
            int sender = Ipv4.IdOf(u.Src);
            if (sender == _radioId)
            {
                return;
            }
            long now = Now();
            _datagramsIn++;
            _air.HeardAir(now);
            if (u.DstPort == DmrText.PortEtsi || u.SrcPort == DmrText.PortEtsi)
            {
                string t = DmrText.DecodeEtsi(u.Payload);
                Post(() => _listener.Text(t, sender, u.Dst, false));
                return;
            }
            if (u.DstPort == DmrText.PortTms)
            {
                string t = DmrText.DecodeTms(u.Payload);
                if (t != null)
                {
                    Post(() => _listener.Text(t, sender, u.Dst, true));
                }
                return;
            }
            if (u.DstPort != Rfdl.Port)
            {
                return;
            }
            var d = Rfdl.Datagram.Decode(u.Payload);
            if (d == null)
            {
                return;
            }
            bool toUs = (Ipv4.NetOf(u.Dst) == Ipv4.NetRadio || Ipv4.NetOf(u.Dst) == Ipv4.NetHost) && Ipv4.IdOf(u.Dst) == _radioId;
            if (d.Type == Rfdl.TypeRepair)
            {
                var r = Rfdl.Repair.Decode(d.Data);
                if (r != null && r.SenderId == _radioId)
                {
                    DoRepair(r, sender);
                }
                return;
            }
            var dest = _destination;
            if (!_acceptAllGroups && !toUs && !(Ipv4.IsGroup(u.Dst) && dest.Group && Ipv4.IdOf(u.Dst) == dest.Id))
            {
                return;
            }
            var c = _reassembler.Add(sender, d, now);
            if (c == null)
            {
                if (d.Count > 1)
                {
                    var p = _reassembler.Progress(sender, d.MsgId);
                    if (p != null && p[0] < p[1])
                    {
                        Post(() => _listener.Incoming(sender, d.Type, p[0], p[1]));
                    }
                }
                return;
            }
            try
            {
                if (c.Type == Rfdl.TypeCot)
                {
                    string xml = CotCodec.Decode(c.Message);
                    Post(() => _listener.Cot(xml, c.SenderId));
                }
                else if (c.Type == Rfdl.TypeVoice)
                {
                    var v = VoiceMessage.Decode(c.Message);
                    Post(() => _listener.Voice(v, c.SenderId));
                }
            }
            catch (Exception e)
            {
                Log("bad message " + c.MsgId + " from " + c.SenderId + ": " + e.Message);
            }
        }

        private void DoRepair(Rfdl.Repair r, int asker)
        {
            if (!_sent.TryGetValue(r.MsgId, out var s) || s.Repairs >= 3)
            {
                return;
            }
            s.Repairs++;
            long now = Now();
            int n = 0;
            foreach (int i in r.Missing)
            {
                if (i < s.Parts.Count)
                {
                    var p = s.Parts[i];
                    var again = new Rfdl.Datagram(p.Type, Rfdl.FlagResent, p.MsgId, p.Index, p.Count, p.Data);
                    _air.Add(new AirScheduler.Item(s.DstIp, Rfdl.Port, Rfdl.Port, again.Encode(), AirScheduler.PrioCot, now, 120_000));
                    n++;
                }
            }
            Log(asker + " asked for " + n + " piece(s) of our message " + r.MsgId + " again");
        }

        // ── helpers ──

        private void SetState(LinkState s, string detail)
        {
            _state = s;
            Post(() => _listener.State(s, detail));
        }

        private void Log(string line) => Post(() => _listener.Log(line));

        private void Post(Action a)
        {
            try
            {
                _events.Add(a);
            }
            catch (InvalidOperationException)
            {
                // shut down
            }
        }

        public void Dispose()
        {
            Disconnect();
            _events.CompleteAdding();
        }

        internal static string TypeName(int type)
        {
            switch (type)
            {
                case Rfdl.TypeCot: return "CoT";
                case Rfdl.TypeVoice: return "voice message";
                case Rfdl.TypeRepair: return "repair request";
                default: return "type " + type;
            }
        }
    }
}
