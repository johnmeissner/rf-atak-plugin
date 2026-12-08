// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
using System;

namespace RfDatalink.Core
{
    /// <summary>
    /// A minimal PPP peer for a RadioFoundry radio's serial host port (port of core-java Ppp): no LCP options of
    /// ours, all of the radio's taken; IPCP asks for 0.0.0.0 and takes the host address the radio Naks to.
    /// Not thread safe: the caller serializes every call.
    /// </summary>
    public sealed class Ppp
    {
        public const int ProtoLcp = 0xC021;
        public const int ProtoIpcp = 0x8021;
        public const int ProtoIp = 0x0021;

        internal const int ConfReq = 1, ConfAck = 2, ConfNak = 3, ConfRej = 4, TermReq = 5, TermAck = 6,
            CodeRej = 7, ProtoRej = 8, EchoReq = 9, EchoRep = 10, DiscardReq = 11;
        internal const int LcpOptMru = 1;
        internal const int IpcpOptAddress = 3;

        public const int DefaultPeerMru = 584;
        internal const long RestartMs = 1000;
        internal const long EchoIntervalMs = 10_000;
        internal const long DeadMs = 35_000;

        public enum LinkState { Closed, Lcp, Ipcp, Open, Terminating }

        public interface IListener
        {
            void Up(uint localIp, uint peerIp, int peerMru);
            void Down(string reason);
            void Ip(byte[] packet);
        }

        private readonly Action<byte[]> _writer;
        private readonly IListener _listener;
        private readonly Hdlc.Decoder _decoder;
        private readonly uint _magic;
        private int _ident;
        private bool _lcpOurs, _lcpTheirs, _ipcpOurs, _ipcpTheirs;
        private long _lastSend, _lastRx, _lastEcho, _stateSince, _now;
        private int _termTries;

        public LinkState State { get; private set; } = LinkState.Closed;
        public bool IsUp => State == LinkState.Open;
        public uint LocalIp { get; private set; }
        public uint PeerIp { get; private set; }
        public int PeerMru { get; private set; } = DefaultPeerMru;
        public int BadFrames => _decoder.BadFrames;
        public int FramesIn { get; private set; }
        public int FramesOut { get; private set; }

        public Ppp(Action<byte[]> writer, IListener listener, Random random)
        {
            _writer = writer;
            _listener = listener;
            var m = (uint)random.Next() ^ ((uint)random.Next() << 16);
            _magic = m == 0 ? 0x52464431u : m;
            _ident = random.Next(256);
            _decoder = new Hdlc.Decoder(1600, Frame);
        }

        public void Open(long nowMs)
        {
            _now = nowMs;
            Enter(LinkState.Lcp);
            _lastRx = nowMs;
            LcpRequest();
        }

        public void Close(long nowMs)
        {
            _now = nowMs;
            if (State == LinkState.Closed)
            {
                return;
            }
            bool wasUp = State == LinkState.Open;
            Enter(LinkState.Terminating);
            _termTries = 1;
            Send(ProtoLcp, Control(TermReq, NextIdent(), new byte[0]));
            if (wasUp)
            {
                _listener.Down("closed");
            }
        }

        public void Input(byte[] data, int off, int len, long nowMs)
        {
            _now = nowMs;
            _decoder.Input(data, off, len);
        }

        public void Tick(long nowMs)
        {
            _now = nowMs;
            switch (State)
            {
                case LinkState.Lcp:
                    if (_now - _lastSend >= RestartMs)
                    {
                        LcpRequest();
                    }
                    break;
                case LinkState.Ipcp:
                    if (_now - _lastSend >= RestartMs)
                    {
                        IpcpRequest();
                    }
                    if (_now - _stateSince > 20_000)
                    {
                        Restart("IPCP didn't open");
                    }
                    break;
                case LinkState.Open:
                    if (_now - _lastRx > DeadMs)
                    {
                        Restart("no answer from the radio for " + (DeadMs / 1000) + " s");
                    }
                    else if (_now - _lastRx > EchoIntervalMs && _now - _lastEcho > EchoIntervalMs)
                    {
                        _lastEcho = _now;
                        var d = new byte[4];
                        PutUInt(d, 0, _magic);
                        Send(ProtoLcp, Control(EchoReq, NextIdent(), d));
                    }
                    break;
                case LinkState.Terminating:
                    if (_now - _lastSend >= RestartMs)
                    {
                        if (_termTries >= 2)
                        {
                            Enter(LinkState.Closed);
                        }
                        else
                        {
                            _termTries++;
                            Send(ProtoLcp, Control(TermReq, NextIdent(), new byte[0]));
                        }
                    }
                    break;
            }
        }

        public bool SendIp(byte[] packet)
        {
            if (State != LinkState.Open || packet.Length > PeerMru)
            {
                return false;
            }
            Send(ProtoIp, packet);
            return true;
        }

        private void Frame(int proto, byte[] info)
        {
            FramesIn++;
            _lastRx = _now;
            if (proto == ProtoLcp)
            {
                Lcp(info);
            }
            else if (proto == ProtoIpcp)
            {
                if (State == LinkState.Ipcp || State == LinkState.Open)
                {
                    Ipcp(info);
                }
            }
            else if (proto == ProtoIp)
            {
                if (State == LinkState.Open)
                {
                    _listener.Ip(info);
                }
            }
            else if (State == LinkState.Ipcp || State == LinkState.Open)
            {
                var d = new byte[2 + Math.Min(info.Length, 64)];
                d[0] = (byte)(proto >> 8);
                d[1] = (byte)proto;
                Buffer.BlockCopy(info, 0, d, 2, d.Length - 2);
                Send(ProtoLcp, Control(ProtoRej, NextIdent(), d));
            }
        }

        private static byte[] Data(byte[] info, out int code, out int id)
        {
            code = info[0];
            id = info[1];
            int length = Math.Min((info[2] << 8) | info[3], info.Length);
            if (length < 4)
            {
                return null;
            }
            var data = new byte[length - 4];
            Buffer.BlockCopy(info, 4, data, 0, data.Length);
            return data;
        }

        private void Lcp(byte[] info)
        {
            if (info.Length < 4)
            {
                return;
            }
            var data = Data(info, out int code, out int id);
            if (data == null)
            {
                return;
            }
            switch (code)
            {
                case ConfReq:
                    if (State == LinkState.Closed || State == LinkState.Terminating)
                    {
                        Send(ProtoLcp, Control(TermAck, id, new byte[0]));
                        return;
                    }
                    if (State == LinkState.Open || State == LinkState.Ipcp)
                    {
                        if (State == LinkState.Open)
                        {
                            _listener.Down("the radio renegotiated");
                        }
                        Enter(LinkState.Lcp);
                        LcpRequest();
                    }
                    int mru = Option16(data, LcpOptMru);
                    PeerMru = mru >= 68 ? Math.Min(mru, 1500) : DefaultPeerMru;
                    Send(ProtoLcp, Control(ConfAck, id, data));
                    _lcpTheirs = true;
                    LcpMaybeOpen();
                    break;
                case ConfAck:
                    if (State == LinkState.Lcp)
                    {
                        _lcpOurs = true;
                        LcpMaybeOpen();
                    }
                    break;
                case ConfNak:
                case ConfRej:
                    if (State == LinkState.Lcp)
                    {
                        LcpRequest();
                    }
                    break;
                case TermReq:
                    Send(ProtoLcp, Control(TermAck, id, new byte[0]));
                    if (State == LinkState.Terminating || State == LinkState.Closed)
                    {
                        Enter(LinkState.Closed);
                    }
                    else
                    {
                        Restart("the radio ended the link");
                    }
                    break;
                case TermAck:
                    if (State == LinkState.Terminating)
                    {
                        Enter(LinkState.Closed);
                    }
                    break;
                case EchoReq:
                    if (State == LinkState.Ipcp || State == LinkState.Open)
                    {
                        var d = new byte[Math.Max(4, data.Length)];
                        Buffer.BlockCopy(data, 0, d, 0, data.Length);
                        PutUInt(d, 0, _magic);
                        Send(ProtoLcp, Control(EchoRep, id, d));
                    }
                    break;
                case ProtoRej:
                    if (data.Length >= 2 && ((data[0] << 8) | data[1]) == ProtoIpcp)
                    {
                        Restart("the radio rejected IPCP");
                    }
                    break;
                case EchoRep:
                case DiscardReq:
                case CodeRej:
                    break;
                default:
                    var rej = new byte[Math.Min(info.Length, 64)];
                    Buffer.BlockCopy(info, 0, rej, 0, rej.Length);
                    Send(ProtoLcp, Control(CodeRej, NextIdent(), rej));
                    break;
            }
        }

        private void LcpMaybeOpen()
        {
            if (State == LinkState.Lcp && _lcpOurs && _lcpTheirs)
            {
                Enter(LinkState.Ipcp);
                _ipcpOurs = _ipcpTheirs = false;
                LocalIp = 0;
                IpcpRequest();
            }
        }

        private void Ipcp(byte[] info)
        {
            if (info.Length < 4)
            {
                return;
            }
            var data = Data(info, out int code, out int id);
            if (data == null)
            {
                return;
            }
            uint addr = Option32(data, IpcpOptAddress);
            switch (code)
            {
                case ConfReq:
                    if (addr != 0)
                    {
                        PeerIp = addr;
                    }
                    Send(ProtoIpcp, Control(ConfAck, id, data));
                    _ipcpTheirs = true;
                    if (State == LinkState.Open)
                    {
                        _listener.Down("the radio renegotiated IPCP");
                        Enter(LinkState.Ipcp);
                        _ipcpOurs = false;
                        IpcpRequest();
                    }
                    IpcpMaybeOpen();
                    break;
                case ConfAck:
                    if (State == LinkState.Ipcp)
                    {
                        _ipcpOurs = true;
                        IpcpMaybeOpen();
                    }
                    break;
                case ConfNak:
                    if (State == LinkState.Ipcp && addr != 0)
                    {
                        LocalIp = addr;
                        IpcpRequest();
                    }
                    break;
                case ConfRej:
                    Restart("the radio has no address to give (is its DMR ID set?)");
                    break;
                case TermReq:
                    Send(ProtoIpcp, Control(TermAck, id, new byte[0]));
                    break;
            }
        }

        private void IpcpMaybeOpen()
        {
            if (State == LinkState.Ipcp && _ipcpOurs && _ipcpTheirs && LocalIp != 0 && PeerIp != 0)
            {
                Enter(LinkState.Open);
                _lastEcho = _now;
                _listener.Up(LocalIp, PeerIp, PeerMru);
            }
        }

        private void Restart(string reason)
        {
            bool wasUp = State == LinkState.Open;
            Enter(LinkState.Lcp);
            LcpRequest();
            if (wasUp)
            {
                _listener.Down(reason);
            }
        }

        private void Enter(LinkState s)
        {
            State = s;
            _stateSince = _now;
            if (s == LinkState.Lcp || s == LinkState.Closed || s == LinkState.Terminating)
            {
                _lcpOurs = _lcpTheirs = _ipcpOurs = _ipcpTheirs = false;
            }
        }

        private void LcpRequest() => Send(ProtoLcp, Control(ConfReq, NextIdent(), new byte[0]));

        private void IpcpRequest()
        {
            var opt = new byte[6];
            opt[0] = IpcpOptAddress;
            opt[1] = 6;
            PutUInt(opt, 2, LocalIp);
            Send(ProtoIpcp, Control(ConfReq, NextIdent(), opt));
        }

        private void Send(int proto, byte[] info)
        {
            _lastSend = _now;
            FramesOut++;
            _writer(Hdlc.Encode(proto, info));
        }

        private int NextIdent()
        {
            _ident = (_ident + 1) & 0xFF;
            return _ident;
        }

        internal static byte[] Control(int code, int id, byte[] data)
        {
            var p = new byte[4 + data.Length];
            p[0] = (byte)code;
            p[1] = (byte)id;
            p[2] = (byte)(p.Length >> 8);
            p[3] = (byte)p.Length;
            Buffer.BlockCopy(data, 0, p, 4, data.Length);
            return p;
        }

        private static int Option16(byte[] data, int type)
        {
            for (int i = 0; i + 2 <= data.Length;)
            {
                int t = data[i], n = data[i + 1];
                if (n < 2 || i + n > data.Length)
                {
                    break;
                }
                if (t == type && n == 4)
                {
                    return (data[i + 2] << 8) | data[i + 3];
                }
                i += n;
            }
            return -1;
        }

        private static uint Option32(byte[] data, int type)
        {
            for (int i = 0; i + 2 <= data.Length;)
            {
                int t = data[i], n = data[i + 1];
                if (n < 2 || i + n > data.Length)
                {
                    break;
                }
                if (t == type && n == 6)
                {
                    return Ipv4.GetUInt(data, i + 2);
                }
                i += n;
            }
            return 0;
        }

        internal static void PutUInt(byte[] b, int off, uint v)
        {
            b[off] = (byte)(v >> 24);
            b[off + 1] = (byte)(v >> 16);
            b[off + 2] = (byte)(v >> 8);
            b[off + 3] = (byte)v;
        }
    }
}
