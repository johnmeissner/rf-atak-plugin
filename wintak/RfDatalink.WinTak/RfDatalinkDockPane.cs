// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
using System;
using System.Collections.ObjectModel;
using System.ComponentModel.Composition;
using System.IO.Ports;
using System.Linq;
using System.Windows;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Threading;
using RfDatalink.Core;
using WinTak.Framework.Docking;

namespace RfDatalink.Plugin
{
    /// <summary>A voice message in the pane's list.</summary>
    public sealed class VoiceItem
    {
        public VoiceMessage Message { get; set; }
        public string Label { get; set; }
    }

    /// <summary>A command that runs an action.</summary>
    public sealed class RelayCommand : ICommand
    {
        private readonly Action<object> _run;

        public RelayCommand(Action<object> run) { _run = run; }

        public event EventHandler CanExecuteChanged { add { } remove { } }

        public bool CanExecute(object parameter) => true;

        public void Execute(object parameter) => _run(parameter);
    }

    /// <summary>The RF Datalink pane: connection, voice messages, where things go, DMR text, the log.</summary>
    [WinTak.Framework.Docking.Attributes.DockPane(Id, "RF Datalink", Content = typeof(RfDatalinkView))]
    internal sealed class RfDatalinkDockPane : DockPane
    {
        internal const string Id = "RfDatalink_DockPane";
        private const int MaxLog = 120;

        private readonly DatalinkService _svc;
        private readonly Dispatcher _ui;
        private VoiceAudio.Recording _recording;
        private DispatcherTimer _recTimer;

        private string _stateText = "Disconnected";
        private Brush _stateBrush = Brushes.Gray;
        private string _connectText = "Connect";
        private string _selectedPort;
        private string _queueText = "";
        private string _logText = "";
        private string _recordText = "Hold to record a voice message";
        private string _destId;
        private bool _destGroup;
        private string _text = "";
        private string _textTo = "";
        private bool _textGroup;
        private bool _textTms;
        private string _pliInterval;

        public ObservableCollection<string> Ports { get; } = new ObservableCollection<string>();
        public ObservableCollection<VoiceItem> Voices { get; } = new ObservableCollection<VoiceItem>();
        public ObservableCollection<string> Codecs { get; } = new ObservableCollection<string>
        {
            "Codec2 1200 (default)", "Codec2 700C (lowest air time)", "Codec2 1600 (clearer)", "Codec2 2400",
        };
        private static readonly int[] CodecModes = { 5, 8, 2, 1 };

        public ICommand ConnectCommand { get; }
        public ICommand RefreshPortsCommand { get; }
        public ICommand ApplyCommand { get; }
        public ICommand SendTextCommand { get; }
        public ICommand PlayCommand { get; }

        [ImportingConstructor]
        public RfDatalinkDockPane(DatalinkService svc)
        {
            _svc = svc;
            _ui = Application.Current?.Dispatcher ?? Dispatcher.CurrentDispatcher;
            var s = svc.Settings;
            _destGroup = s.DestGroup;
            _destId = s.DestId.ToString();
            _pliInterval = s.PliIntervalS.ToString();
            ConnectCommand = new RelayCommand(_ => ToggleConnect());
            RefreshPortsCommand = new RelayCommand(_ => RefreshPorts());
            ApplyCommand = new RelayCommand(_ => Apply());
            SendTextCommand = new RelayCommand(_ => SendText());
            PlayCommand = new RelayCommand(p => { if (p is VoiceItem v) { _svc.Play(v.Message); } });
            svc.StateChanged += (st, d) => Ui(() => ShowState(st, d));
            svc.LogLine += l => Ui(() => AddLog(l));
            svc.VoiceArrived += (m, who) => Ui(() => AddVoice(m, who));
            svc.IncomingProgress += t => Ui(() => QueueText = t);
            RefreshPorts();
            ShowState(svc.Link.State, "");
            var timer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(1) };
            timer.Tick += (o, e) => RefreshQueue();
            timer.Start();
        }

        private void Ui(Action a) => _ui.BeginInvoke(a);

        // ── bound properties ──

        public string StateText { get => _stateText; set => SetProperty(ref _stateText, value); }
        public Brush StateBrush { get => _stateBrush; set => SetProperty(ref _stateBrush, value); }
        public string ConnectText { get => _connectText; set => SetProperty(ref _connectText, value); }
        public string SelectedPort { get => _selectedPort; set => SetProperty(ref _selectedPort, value); }
        public string QueueText { get => _queueText; set => SetProperty(ref _queueText, value); }
        public string LogText { get => _logText; set => SetProperty(ref _logText, value); }
        public string RecordText { get => _recordText; set => SetProperty(ref _recordText, value); }
        public string DestId { get => _destId; set => SetProperty(ref _destId, value); }
        public bool DestGroup { get => _destGroup; set => SetProperty(ref _destGroup, value); }
        /// <summary>0: a talkgroup, 1: a radio ID.</summary>
        public int DestKind { get => _destGroup ? 0 : 1; set => DestGroup = value == 0; }
        public int TextKind { get => _textGroup ? 0 : 1; set => TextGroup = value == 0; }
        public ObservableCollection<string> Kinds { get; } = new ObservableCollection<string> { "Talkgroup", "Radio ID" };
        public string Text { get => _text; set => SetProperty(ref _text, value); }
        public string TextTo { get => _textTo; set => SetProperty(ref _textTo, value); }
        public bool TextGroup { get => _textGroup; set => SetProperty(ref _textGroup, value); }
        public bool TextTms { get => _textTms; set => SetProperty(ref _textTms, value); }
        public string PliInterval { get => _pliInterval; set => SetProperty(ref _pliInterval, value); }

        public bool AllGroups { get => _svc.Settings.AllGroups; set { _svc.Settings.AllGroups = value; _svc.ApplySettings(); } }
        public bool SendPli { get => _svc.Settings.SendPli; set { _svc.Settings.SendPli = value; _svc.ApplySettings(); } }
        public bool SendChat { get => _svc.Settings.SendChat; set { _svc.Settings.SendChat = value; _svc.ApplySettings(); } }
        public bool SendOther { get => _svc.Settings.SendOther; set { _svc.Settings.SendOther = value; _svc.ApplySettings(); } }
        public bool Relay { get => _svc.Settings.Relay; set { _svc.Settings.Relay = value; _svc.ApplySettings(); } }
        public bool AutoConnect { get => _svc.Settings.AutoConnect; set { _svc.Settings.AutoConnect = value; _svc.ApplySettings(); } }
        public bool Autoplay { get => _svc.Settings.Autoplay; set { _svc.Settings.Autoplay = value; _svc.ApplySettings(); } }

        public int CodecIndex
        {
            get => Math.Max(0, Array.IndexOf(CodecModes, _svc.Settings.CodecMode));
            set
            {
                if (value >= 0 && value < CodecModes.Length)
                {
                    _svc.Settings.CodecMode = CodecModes[value];
                    _svc.ApplySettings();
                }
            }
        }

        // ── actions ──

        private void RefreshPorts()
        {
            string keep = SelectedPort ?? _svc.Settings.ComPort;
            Ports.Clear();
            foreach (var p in SerialPort.GetPortNames().Distinct().OrderBy(x => x.Length).ThenBy(x => x))
            {
                Ports.Add(p);
            }
            SelectedPort = Ports.Contains(keep) ? keep : Ports.FirstOrDefault();
        }

        private void ToggleConnect()
        {
            if (_svc.Link.State == LinkState.Disconnected)
            {
                if (string.IsNullOrEmpty(SelectedPort))
                {
                    AddLog("pick the radio's COM port (the programming cable)");
                    return;
                }
                _svc.Connect(SelectedPort);
            }
            else
            {
                _svc.Disconnect();
            }
        }

        private void Apply()
        {
            if (!int.TryParse(DestId, out int id) || id < 1 || id > 0xFFFFFF)
            {
                AddLog("enter a talkgroup or radio ID from 1 to 16777215");
                return;
            }
            _svc.Settings.DestGroup = DestGroup;
            _svc.Settings.DestId = id;
            if (int.TryParse(PliInterval, out int s))
            {
                _svc.Settings.PliIntervalS = Math.Max(15, s);
                PliInterval = _svc.Settings.PliIntervalS.ToString();
            }
            _svc.ApplySettings();
            AddLog("sending to " + _svc.Link.Destination);
        }

        private void SendText()
        {
            string t = (Text ?? "").Trim();
            if (t.Length == 0 || !int.TryParse(TextTo, out int to) || to < 1 || to > 0xFFFFFF)
            {
                AddLog("enter a text and a talkgroup or radio ID");
                return;
            }
            if (_svc.Link.SendText(t, new Destination(TextGroup, to), TextTms))
            {
                AddLog("DMR text to " + (TextGroup ? "TG " : "ID ") + to + ": " + t);
                Text = "";
            }
            else
            {
                AddLog("not connected to the radio");
            }
        }

        internal void StartRecording()
        {
            if (_recording != null)
            {
                return;
            }
            if (!Codec2Native.Available)
            {
                AddLog("libcodec2.dll is missing from the plugin folder");
                return;
            }
            if (_svc.Link.State != LinkState.Connected)
            {
                AddLog("connect to the radio first");
                return;
            }
            try
            {
                _recording = new VoiceAudio.Recording(_svc.Settings.CodecMode);
                _recTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(250) };
                _recTimer.Tick += (o, e) =>
                {
                    if (_recording == null)
                    {
                        return;
                    }
                    if (_recording.Full)
                    {
                        StopRecording(false);
                        return;
                    }
                    RecordText = "Recording… release to send  " + (int)_recording.ElapsedS + " s / " + VoiceAudio.MaxSeconds + " s";
                };
                _recTimer.Start();
                RecordText = "Recording… release to send";
            }
            catch (Exception e)
            {
                _recording = null;
                AddLog("can't record: " + e.Message);
            }
        }

        internal void StopRecording(bool cancel)
        {
            var r = _recording;
            _recording = null;
            _recTimer?.Stop();
            RecordText = "Hold to record a voice message";
            if (r == null)
            {
                return;
            }
            try
            {
                double secs = r.ElapsedS;
                byte[] frames = r.Stop();
                if (cancel || secs < 0.6 || frames.Length == 0)
                {
                    AddLog("voice message too short: not sent");
                    return;
                }
                var m = new VoiceMessage(r.Mode, r.BytesPerFrame, Datalink.Now() / 1000, _svc.SelfCallsign, _svc.SelfUid,
                    _svc.Link.Destination.ToString(), frames);
                if (_svc.Link.SendVoice(m))
                {
                    long air = Datalink.EstimateAirtimeMs(m.Encode().Length);
                    AddLog("voice message " + (m.DurationMs / 1000.0).ToString("0.0") + " s queued, about " + air / 1000 + " s on air");
                    AddVoice(m, "me");
                }
                else
                {
                    AddLog("not connected to the radio");
                }
            }
            catch (Exception e)
            {
                AddLog("recording failed: " + e.Message);
            }
            finally
            {
                r.Dispose();
            }
        }

        // ── display ──

        private void ShowState(LinkState s, string detail)
        {
            switch (s)
            {
                case LinkState.Connected:
                    StateText = "Connected: " + detail;
                    StateBrush = Brushes.LimeGreen;
                    ConnectText = "Disconnect";
                    break;
                case LinkState.Negotiating:
                    StateText = "Talking to the radio… " + detail;
                    StateBrush = Brushes.Orange;
                    ConnectText = "Disconnect";
                    break;
                default:
                    StateText = "Disconnected" + (string.IsNullOrEmpty(detail) || detail == "disconnected" ? "" : ": " + detail);
                    StateBrush = Brushes.Gray;
                    ConnectText = "Connect";
                    break;
            }
        }

        private void AddVoice(VoiceMessage m, string who)
        {
            var when = DateTimeOffset.FromUnixTimeSeconds(m.UnixTime).ToLocalTime().ToString("HH:mm:ss");
            Voices.Insert(0, new VoiceItem { Message = m, Label = when + "  " + who + "  " + (m.DurationMs / 1000.0).ToString("0.0") + " s" });
            while (Voices.Count > 30)
            {
                Voices.RemoveAt(Voices.Count - 1);
            }
        }

        private void AddLog(string line)
        {
            var lines = (DateTime.Now.ToString("HH:mm:ss") + " " + line + "\n" + LogText).Split('\n');
            LogText = string.Join("\n", lines.Take(MaxLog));
        }

        private void RefreshQueue()
        {
            long ms = _svc.Link.BacklogMs;
            if (ms > 0)
            {
                QueueText = "on its way: about " + ms / 1000 + " s of air time";
            }
            else if (QueueText.StartsWith("on its way", StringComparison.Ordinal))
            {
                QueueText = "";
            }
        }
    }
}
