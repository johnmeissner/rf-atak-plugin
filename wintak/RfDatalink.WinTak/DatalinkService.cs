// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
using System;
using System.Collections.Concurrent;
using System.ComponentModel.Composition;
using System.IO.Ports;
using System.Linq;
using System.Threading.Tasks;
using System.Windows;
using System.Xml;
using RfDatalink.Core;
using WinTak.Common.CoT;
using WinTak.Common.Services;
using WinTak.CursorOnTarget.Services;

namespace RfDatalink.Plugin
{
    /// <summary>
    /// The datalink inside WinTAK: what WinTAK broadcasts (its position, chat, markers) is offered to the radio;
    /// what the radio hears is processed by WinTAK as if it came from the network.
    /// </summary>
    [Export(typeof(DatalinkService))]
    [PartCreationPolicy(CreationPolicy.Shared)]
    public sealed class DatalinkService : IDatalinkListener
    {
        private readonly ICotMessageSender _sender;
        private readonly ICommunicationService _comms;
        private readonly ConcurrentDictionary<int, string> _callsigns = new ConcurrentDictionary<int, string>();
        private volatile string _selfUid = "";
        private volatile string _selfCallsign = "";
        private bool _started;

        public Datalink Link { get; }
        public Settings Settings { get; } = Settings.Load();

        public event Action<LinkState, string> StateChanged;
        public event Action<string> LogLine;
        public event Action<VoiceMessage, string> VoiceArrived;
        public event Action<string> IncomingProgress;

        [ImportingConstructor]
        public DatalinkService(ICotMessageSender sender, ICommunicationService comms)
        {
            _sender = sender;
            _comms = comms;
            Link = new Datalink(this);
            ApplySettings();
            _comms.PreviewCotBroadcast += OnBroadcast;
        }

        public string SelfUid => _selfUid;
        public string SelfCallsign => _selfCallsign;

        public void Start()
        {
            if (_started)
            {
                return;
            }
            _started = true;
            if (!Codec2Native.Available)
            {
                Log("libcodec2.dll missing: voice messages are off");
            }
            if (Settings.AutoConnect && !string.IsNullOrEmpty(Settings.ComPort)
                && SerialPort.GetPortNames().Contains(Settings.ComPort, StringComparer.OrdinalIgnoreCase))
            {
                Connect(Settings.ComPort);
            }
        }

        public void ApplySettings()
        {
            Link.Destination = new Destination(Settings.DestGroup, Settings.DestId);
            Link.AcceptAllGroups = Settings.AllGroups;
            Link.Policy.SendPli = Settings.SendPli;
            Link.Policy.PliIntervalS = Math.Max(15, Settings.PliIntervalS);
            Link.Policy.SendChat = Settings.SendChat;
            Link.Policy.SendOther = Settings.SendOther;
            Settings.Save();
        }

        public void Connect(string port)
        {
            Task.Run(() =>
            {
                try
                {
                    var io = new SerialPortIo(port);
                    Settings.ComPort = port;
                    Settings.Save();
                    Log("cable: " + port + ", " + SerialPortIo.Baud + " baud");
                    Link.Connect(io);
                }
                catch (Exception e)
                {
                    Log("can't open " + port + ": " + e.Message);
                    StateChanged?.Invoke(LinkState.Disconnected, "can't open " + port);
                }
            });
        }

        public void Disconnect() => Task.Run(() => Link.Disconnect());

        // ── WinTAK to radio ──

        private void OnBroadcast(object s, CoTMessageArgument e)
        {
            try
            {
                var doc = e?.Message;
                if (doc == null || Link.State != LinkState.Connected)
                {
                    LearnSelf(doc);
                    return;
                }
                LearnSelf(doc);
                Link.SendCot(doc.OuterXml, _selfUid);
            }
            catch (Exception ex)
            {
                Log("offer: " + ex.Message);
            }
        }

        /// <summary>Our own position report is the event with a takv detail: its UID and callsign are ours.</summary>
        private void LearnSelf(XmlDocument doc)
        {
            if (doc == null)
            {
                return;
            }
            string xml = doc.OuterXml;
            if (xml.Contains("<takv") && CotPolicy.Type(xml).StartsWith("a-", StringComparison.Ordinal))
            {
                _selfUid = CotPolicy.Uid(xml);
                _selfCallsign = CotBuilder.Callsign(xml) ?? _selfCallsign;
            }
        }

        // ── radio to WinTAK ──

        private void Dispatch(string xml)
        {
            var app = Application.Current;
            Action a = () =>
            {
                try
                {
                    var doc = new XmlDocument();
                    doc.LoadXml(xml);
                    _sender.Process(new CoTMessageArgument(doc));
                    if (Settings.Relay)
                    {
                        _comms.BroadcastCot(doc);
                    }
                }
                catch (Exception e)
                {
                    Log("WinTAK didn't take an event: " + e.Message);
                }
            };
            if (app != null)
            {
                app.Dispatcher.BeginInvoke(a);
            }
            else
            {
                a();
            }
        }

        public string NameOf(int dmrId) => _callsigns.TryGetValue(dmrId, out var c) ? c : "DMR " + dmrId;

        void IDatalinkListener.State(LinkState state, string detail)
        {
            Log(state + ": " + detail);
            StateChanged?.Invoke(state, detail);
        }

        void IDatalinkListener.Cot(string xml, int senderId)
        {
            string cs = CotBuilder.Callsign(xml);
            if (!string.IsNullOrEmpty(cs))
            {
                _callsigns[senderId] = cs;
            }
            string type = CotPolicy.Type(xml);
            Log("from " + NameOf(senderId) + ": " + (CotPolicy.IsChat(type) ? "chat" : type));
            Dispatch(CotPolicy.Mark(xml, senderId));
        }

        void IDatalinkListener.Voice(VoiceMessage m, int senderId)
        {
            if (m.Callsign.Length > 0)
            {
                _callsigns[senderId] = m.Callsign;
            }
            string who = m.Callsign.Length > 0 ? m.Callsign : NameOf(senderId);
            Log("voice message from " + who + ", " + (m.DurationMs / 1000.0).ToString("0.0") + " s");
            VoiceArrived?.Invoke(m, who);
            string uid = m.Uid.Length > 0 ? m.Uid : CotBuilder.DmrUid(senderId);
            Dispatch(CotBuilder.GeoChat(uid, who, "[voice message, " + Math.Round(m.DurationMs / 1000.0)
                + " s: play it in RF Datalink]", Datalink.Now(), senderId));
            if (Settings.Autoplay && Codec2Native.Available)
            {
                Play(m);
            }
        }

        void IDatalinkListener.Text(string text, int senderId, uint dstIp, bool tms)
        {
            string to = Ipv4.IsGroup(dstIp) ? "TG " + Ipv4.IdOf(dstIp) : "me";
            Log("DMR text from " + NameOf(senderId) + " to " + to + ": " + text);
            Dispatch(CotBuilder.GeoChat(CotBuilder.DmrUid(senderId), NameOf(senderId),
                (Ipv4.IsGroup(dstIp) ? "[TG " + Ipv4.IdOf(dstIp) + "] " : "") + text, Datalink.Now(), senderId));
        }

        void IDatalinkListener.Incoming(int senderId, int type, int have, int count)
        {
            IncomingProgress?.Invoke("receiving " + (type == Rfdl.TypeVoice ? "a voice message" : "a message") + " from "
                + NameOf(senderId) + ": " + have + " of " + count + " pieces");
        }

        void IDatalinkListener.Log(string line) => Log(line);

        public void Log(string line) => LogLine?.Invoke(line);

        public void Play(VoiceMessage m)
        {
            Task.Run(() =>
            {
                try
                {
                    VoiceAudio.Play(m);
                }
                catch (Exception e)
                {
                    Log("can't play: " + e.Message);
                }
            });
        }
    }
}
