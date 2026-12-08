// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl.takx;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.List;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import me.radiomesh.rfdl.Datalink;
import me.radiomesh.rfdl.Rfdl;
import me.radiomesh.rfdl.VoiceMessage;
import me.radiomesh.rfdl.codec.Codec2;

/** The RF Datalink panel: connection, voice messages, where things go, DMR text, the log. */
final class RfDatalinkPanel extends JPanel {
    private static final int MAX_LOG = 120;
    private static final int MAX_VOICE = 30;
    private static final String[] KINDS = {"Talkgroup", "Radio ID"};
    private static final String[] CODECS = {"Codec2 1200 (default)", "Codec2 700C (lowest air time)",
            "Codec2 1600 (clearer)", "Codec2 2400"};
    private static final int[] CODEC_MODES = {5, 8, 2, 1};
    private static final String RECORD = "Hold to record a voice message";

    private final RfDatalinkPlugin plugin;
    private final JLabel stateDot = new JLabel("●");
    private final JLabel state = new JLabel("Disconnected");
    private final JLabel queue = new JLabel(" ");
    private final JComboBox<String> ports = new JComboBox<>();
    private final JButton connect = new JButton("Connect");
    private final JButton record = new JButton(RECORD);
    private final JPanel voices = new JPanel();
    private final JTextArea log = new JTextArea(8, 30);
    private final ArrayDeque<String> logLines = new ArrayDeque<>();
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm:ss");
    private DesktopVoice.Recording recording;
    private Timer recordTimer;

    RfDatalinkPanel(RfDatalinkPlugin plugin) {
        this.plugin = plugin;
        Settings s = plugin.settings;
        setLayout(new BorderLayout());
        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        // Connection
        stateDot.setForeground(Color.GRAY);
        stateDot.setFont(stateDot.getFont().deriveFont(16f));
        body.add(row(stateDot, state));
        JButton refresh = new JButton("↻");
        refresh.setToolTipText("Look for serial ports again");
        refresh.addActionListener(e -> refreshPorts());
        connect.addActionListener(e -> {
            if (plugin.link().state() == Datalink.State.DISCONNECTED) {
                String p = (String) ports.getSelectedItem();
                if (p == null || p.isEmpty()) {
                    appendLog("pick the radio's serial port (the programming cable)");
                    return;
                }
                plugin.connect(p.split(" ")[0]);
            } else {
                plugin.disconnect();
            }
        });
        body.add(row(new JLabel("Port"), ports, refresh, connect));
        queue.setForeground(Color.GRAY);
        body.add(row(queue));

        // Voice
        body.add(header("Voice messages"));
        record.setFont(record.getFont().deriveFont(Font.BOLD, 14f));
        record.setAlignmentX(Component.LEFT_ALIGNMENT);
        record.setMaximumSize(new Dimension(Integer.MAX_VALUE, 56));
        record.setPreferredSize(new Dimension(300, 56));
        record.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                startRecording();
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                stopRecording(false);
            }
        });
        body.add(record);
        body.add(check("Play voice messages as they arrive", s.autoplay(), s::autoplay));
        voices.setLayout(new BoxLayout(voices, BoxLayout.Y_AXIS));
        voices.setAlignmentX(Component.LEFT_ALIGNMENT);
        body.add(voices);

        // Where it goes
        body.add(header("Send to"));
        JComboBox<String> kind = new JComboBox<>(KINDS);
        kind.setSelectedIndex(s.destGroup() ? 0 : 1);
        JTextField dest = new JTextField(String.valueOf(s.destId()), 9);
        JTextField interval = new JTextField(String.valueOf(s.pliIntervalS()), 5);
        JButton apply = new JButton("Apply");
        apply.addActionListener(e -> {
            int id = number(dest.getText(), -1);
            if (id < 1 || id > 0xFFFFFF) {
                appendLog("enter a talkgroup or radio ID from 1 to 16777215");
                return;
            }
            s.destGroup(kind.getSelectedIndex() == 0);
            s.destId(id);
            s.pliIntervalS(number(interval.getText(), 120));
            interval.setText(String.valueOf(s.pliIntervalS()));
            plugin.applySettings();
            appendLog("sending to " + plugin.link().destination());
        });
        body.add(row(kind, dest, apply));
        body.add(check("Hear every talkgroup", s.allGroups(), s::allGroups));
        body.add(row(check("Send my position, at most every (s)", s.sendPli(), s::sendPli), interval));
        body.add(check("Send chat", s.sendChat(), s::sendChat));
        body.add(check("Send markers and other CoT", s.sendOther(), s::sendOther));
        body.add(check("Pass what the radio hears on to my TAK network", s.relay(), s::relay));
        body.add(check("Connect to the last port when TAKX starts", s.autoConnect(), s::autoConnect));
        JComboBox<String> codec = new JComboBox<>(CODECS);
        for (int i = 0; i < CODEC_MODES.length; i++) {
            if (CODEC_MODES[i] == s.codecMode()) {
                codec.setSelectedIndex(i);
            }
        }
        codec.addActionListener(e -> s.codecMode(CODEC_MODES[codec.getSelectedIndex()]));
        body.add(row(new JLabel("Voice quality"), codec));

        // DMR text
        body.add(header("DMR text message (any DMR radio)"));
        JTextField text = new JTextField(30);
        body.add(row(text));
        JComboBox<String> textKind = new JComboBox<>(KINDS);
        textKind.setSelectedIndex(1);
        JTextField textTo = new JTextField(9);
        JCheckBox tms = new JCheckBox("TMS");
        JButton send = new JButton("Send");
        send.addActionListener(e -> {
            String t = text.getText().trim();
            int to = number(textTo.getText(), -1);
            if (t.isEmpty() || to < 1 || to > 0xFFFFFF) {
                appendLog("enter a text and a talkgroup or radio ID");
                return;
            }
            if (t.length() > 140) {
                t = t.substring(0, 140);
            }
            boolean group = textKind.getSelectedIndex() == 0;
            if (plugin.link().sendText(t, new Datalink.Destination(group, to), tms.isSelected())) {
                appendLog("DMR text to " + (group ? "TG " : "ID ") + to + ": " + t);
                text.setText("");
            } else {
                appendLog("not connected to the radio");
            }
        });
        body.add(row(textKind, textTo, tms, send));

        // Log
        body.add(header("Log"));
        log.setEditable(false);
        log.setLineWrap(true);
        log.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        JScrollPane logScroll = new JScrollPane(log);
        logScroll.setAlignmentX(Component.LEFT_ALIGNMENT);
        body.add(logScroll);

        add(new JScrollPane(body), BorderLayout.CENTER);
        refreshPorts();
        showState(plugin.link().state(), "");
        new Timer(1000, e -> refreshQueue()).start();
    }

    private static JLabel header(String text) {
        JLabel l = new JLabel(text);
        l.setFont(l.getFont().deriveFont(Font.BOLD, 13f));
        l.setBorder(BorderFactory.createEmptyBorder(12, 0, 4, 0));
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        return l;
    }

    private static JPanel row(JComponent... cs) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        for (JComponent c : cs) {
            p.add(c);
        }
        p.setMaximumSize(new Dimension(Integer.MAX_VALUE, p.getPreferredSize().height));
        return p;
    }

    private JCheckBox check(String label, boolean on, java.util.function.Consumer<Boolean> save) {
        JCheckBox c = new JCheckBox(label, on);
        c.setAlignmentX(Component.LEFT_ALIGNMENT);
        c.addActionListener(e -> {
            save.accept(c.isSelected());
            plugin.applySettings();
        });
        return c;
    }

    private static int number(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private void refreshPorts() {
        Object keep = ports.getSelectedItem();
        String last = plugin.settings.port();
        ports.removeAllItems();
        List<String[]> found = SerialPortIo.ports();
        for (String[] p : found) {
            String item = p[0] + " " + (p[1] == null ? "" : "(" + p[1] + ")");
            ports.addItem(item.trim());
            if (keep == null && p[0].equalsIgnoreCase(last)) {
                keep = item.trim();
            }
        }
        if (keep != null) {
            ports.setSelectedItem(keep);
        }
    }

    // ── voice ──

    private void startRecording() {
        if (recording != null) {
            return;
        }
        if (!Codec2.available()) {
            appendLog("the Codec2 library didn't load: " + Codec2.loadError());
            return;
        }
        if (plugin.link().state() != Datalink.State.CONNECTED) {
            appendLog("connect to the radio first");
            return;
        }
        try {
            recording = new DesktopVoice.Recording(plugin.settings.codecMode());
            record.setBackground(new Color(0xC6, 0x28, 0x28));
            record.setText("Recording… release to send");
            recordTimer = new Timer(250, e -> {
                DesktopVoice.Recording r = recording;
                if (r == null) {
                    return;
                }
                if (r.done()) {
                    stopRecording(false);
                    return;
                }
                record.setText("Recording… release to send  " + r.elapsedMs() / 1000 + " s / "
                        + DesktopVoice.MAX_SECONDS + " s");
            });
            recordTimer.start();
        } catch (Exception e) {
            recording = null;
            appendLog("can't record: " + e.getMessage());
        }
    }

    private void stopRecording(boolean cancel) {
        DesktopVoice.Recording r = recording;
        recording = null;
        if (recordTimer != null) {
            recordTimer.stop();
        }
        record.setBackground(null);
        record.setText(RECORD);
        if (r == null) {
            return;
        }
        try {
            long ms = r.elapsedMs();
            byte[] frames = r.stop();
            if (cancel || ms < 600 || frames.length == 0) {
                appendLog("voice message too short: not sent");
                return;
            }
            VoiceMessage m = new VoiceMessage(r.mode, r.bytesPerFrame, System.currentTimeMillis() / 1000,
                    plugin.selfCallsign(), plugin.selfUid(), plugin.link().destination().toString(), frames);
            if (plugin.link().sendVoice(m)) {
                long air = Datalink.estimateAirtimeMs(m.encode().length);
                appendLog(String.format("voice message %.1f s queued, about %d s on air", m.durationMs() / 1000.0, air / 1000));
                addVoice(m, "me");
            } else {
                appendLog("not connected to the radio");
            }
        } catch (Exception e) {
            appendLog("recording failed: " + e.getMessage());
        }
    }

    void addVoice(VoiceMessage m, String who) {
        SwingUtilities.invokeLater(() -> {
            JButton play = new JButton("Play");
            play.addActionListener(e -> plugin.play(m));
            JLabel label = new JLabel(clock.format(new Date(m.unixTime * 1000L)) + "  " + who + "  "
                    + String.format("%.1f s", m.durationMs() / 1000.0));
            voices.add(row(play, label), 0);
            while (voices.getComponentCount() > MAX_VOICE) {
                voices.remove(voices.getComponentCount() - 1);
            }
            voices.revalidate();
            voices.repaint();
        });
    }

    // ── status ──

    void showState(Datalink.State s, String detail) {
        SwingUtilities.invokeLater(() -> {
            switch (s) {
                case CONNECTED:
                    stateDot.setForeground(new Color(0x43, 0xA0, 0x47));
                    state.setText("Connected: " + detail);
                    connect.setText("Disconnect");
                    break;
                case NEGOTIATING:
                    stateDot.setForeground(new Color(0xFF, 0xB3, 0x00));
                    state.setText("Talking to the radio… " + detail);
                    connect.setText("Disconnect");
                    break;
                default:
                    stateDot.setForeground(Color.GRAY);
                    state.setText("Disconnected" + (detail == null || detail.isEmpty() || detail.equals("disconnected")
                            ? "" : ": " + detail));
                    connect.setText("Connect");
                    break;
            }
        });
    }

    void showIncoming(String who, int type, int have, int count) {
        SwingUtilities.invokeLater(() -> queue.setText("receiving " + (type == Rfdl.TYPE_VOICE ? "a voice message"
                : "a message") + " from " + who + ": " + have + " of " + count + " pieces"));
    }

    private void refreshQueue() {
        Datalink l = plugin.link();
        if (l == null) {
            return;
        }
        long ms = l.backlogMs();
        if (ms > 0) {
            queue.setText("on its way: about " + ms / 1000 + " s of air time");
        } else if (queue.getText().startsWith("on its way")) {
            queue.setText(" ");
        }
    }

    void appendLog(String line) {
        SwingUtilities.invokeLater(() -> {
            logLines.addFirst(clock.format(new Date()) + " " + line);
            while (logLines.size() > MAX_LOG) {
                logLines.removeLast();
            }
            log.setText(String.join("\n", logLines));
            log.setCaretPosition(0);
        });
    }
}
