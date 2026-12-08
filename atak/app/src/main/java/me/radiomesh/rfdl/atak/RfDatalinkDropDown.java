// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl.atak;

import me.radiomesh.rfdl.codec.Codec2;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.Spinner;
import android.widget.TextView;

import com.atakmap.android.dropdown.DropDownReceiver;
import com.atakmap.android.maps.MapView;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

import me.radiomesh.rfdl.Datalink;
import me.radiomesh.rfdl.Rfdl;
import me.radiomesh.rfdl.VoiceMessage;

/** The plugin's drop-down: connection, voice messages, where things go, DMR text, the log. */
public class RfDatalinkDropDown extends DropDownReceiver {
    public static final String SHOW = "me.radiomesh.rfdl.atak.SHOW";
    private static final int MAX_LOG = 80;
    private static final int MAX_VOICE = 30;

    private final RfDatalinkMapComponent owner;
    private final Context pluginContext;
    private final View root;
    private final TextView state, queue, log;
    private final View stateDot;
    private final Button connect, record;
    private final LinearLayout voiceList;
    private final ArrayDeque<String> logLines = new ArrayDeque<>();
    private final int[] codecModes;
    private Voice.Recording recording;
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm:ss", Locale.US);

    RfDatalinkDropDown(MapView mapView, Context pluginContext, RfDatalinkMapComponent owner) {
        super(mapView);
        this.owner = owner;
        this.pluginContext = pluginContext;
        root = LayoutInflater.from(pluginContext).inflate(R.layout.rfdl_main, null);
        state = root.findViewById(R.id.rfdl_state);
        stateDot = root.findViewById(R.id.rfdl_state_dot);
        queue = root.findViewById(R.id.rfdl_queue);
        log = root.findViewById(R.id.rfdl_log);
        connect = root.findViewById(R.id.rfdl_connect);
        record = root.findViewById(R.id.rfdl_record);
        voiceList = root.findViewById(R.id.rfdl_voice_list);
        codecModes = pluginContext.getResources().getIntArray(R.array.codec_modes);
        bind();
        showState(owner.link().state(), "");
    }

    private SharedPreferences prefs() {
        return owner.prefs();
    }

    private void bind() {
        final SharedPreferences p = prefs();
        connect.setOnClickListener(v -> {
            if (owner.link().state() == Datalink.State.DISCONNECTED) {
                owner.connect();
            } else {
                owner.disconnect();
            }
        });

        // Destination
        final RadioButton tg = root.findViewById(R.id.rfdl_dest_tg);
        final RadioButton id = root.findViewById(R.id.rfdl_dest_id);
        final EditText dest = root.findViewById(R.id.rfdl_dest);
        boolean group = p.getBoolean(RfDatalinkMapComponent.PREF_DEST_GROUP, true);
        tg.setChecked(group);
        id.setChecked(!group);
        dest.setText(String.valueOf(p.getInt(RfDatalinkMapComponent.PREF_DEST_ID, 9)));
        root.findViewById(R.id.rfdl_dest_apply).setOnClickListener(v -> {
            int n = number(dest.getText().toString(), -1);
            if (n < 1 || n > 0xFFFFFF) {
                owner.toast("enter a talkgroup or radio ID from 1 to 16777215");
                return;
            }
            p.edit().putBoolean(RfDatalinkMapComponent.PREF_DEST_GROUP, tg.isChecked())
                    .putInt(RfDatalinkMapComponent.PREF_DEST_ID, n).apply();
            owner.applySettings();
            appendLog("sending to " + owner.link().destination());
        });

        check(R.id.rfdl_all_groups, RfDatalinkMapComponent.PREF_ALL_GROUPS, true);
        check(R.id.rfdl_pli, RfDatalinkMapComponent.PREF_PLI, true);
        check(R.id.rfdl_chat, RfDatalinkMapComponent.PREF_CHAT, true);
        check(R.id.rfdl_other, RfDatalinkMapComponent.PREF_OTHER, true);
        check(R.id.rfdl_relay, RfDatalinkMapComponent.PREF_RELAY, false);
        check(R.id.rfdl_auto, RfDatalinkMapComponent.PREF_AUTO, true);
        check(R.id.rfdl_autoplay, RfDatalinkMapComponent.PREF_AUTOPLAY, true);

        final EditText interval = root.findViewById(R.id.rfdl_pli_interval);
        interval.setText(String.valueOf(p.getInt(RfDatalinkMapComponent.PREF_PLI_INTERVAL, 120)));
        interval.setOnFocusChangeListener((v, has) -> {
            if (!has) {
                int s = Math.max(15, number(interval.getText().toString(), 120));
                interval.setText(String.valueOf(s));
                p.edit().putInt(RfDatalinkMapComponent.PREF_PLI_INTERVAL, s).apply();
                owner.applySettings();
            }
        });

        Spinner codec = root.findViewById(R.id.rfdl_codec);
        ArrayAdapter<CharSequence> a = ArrayAdapter.createFromResource(pluginContext, R.array.codec_names,
                android.R.layout.simple_spinner_item);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        codec.setAdapter(a);
        int mode = p.getInt(RfDatalinkMapComponent.PREF_CODEC, VoiceMessage.MODE_1200);
        for (int i = 0; i < codecModes.length; i++) {
            if (codecModes[i] == mode) {
                codec.setSelection(i);
            }
        }
        codec.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long rowId) {
                p.edit().putInt(RfDatalinkMapComponent.PREF_CODEC, codecModes[pos]).apply();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        record.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                startRecording();
                return true;
            }
            if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL) {
                stopRecording(e.getAction() == MotionEvent.ACTION_CANCEL);
                return true;
            }
            return false;
        });

        // DMR text
        final EditText text = root.findViewById(R.id.rfdl_text);
        final EditText textTo = root.findViewById(R.id.rfdl_text_to);
        final RadioButton textTg = root.findViewById(R.id.rfdl_text_tg);
        final CheckBox tms = root.findViewById(R.id.rfdl_text_tms);
        root.findViewById(R.id.rfdl_text_send).setOnClickListener(v -> {
            String t = text.getText().toString().trim();
            int to = number(textTo.getText().toString(), -1);
            if (TextUtils.isEmpty(t) || to < 1 || to > 0xFFFFFF) {
                owner.toast("enter a text and a talkgroup or radio ID");
                return;
            }
            if (owner.link().sendText(t, new Datalink.Destination(textTg.isChecked(), to), tms.isChecked())) {
                appendLog("DMR text to " + (textTg.isChecked() ? "TG " : "ID ") + to + ": " + t);
                text.setText("");
            } else {
                owner.toast("not connected to the radio");
            }
        });
    }

    private void check(int viewId, final String key, boolean def) {
        CheckBox c = root.findViewById(viewId);
        c.setChecked(prefs().getBoolean(key, def));
        c.setOnCheckedChangeListener((b, on) -> {
            prefs().edit().putBoolean(key, on).apply();
            owner.applySettings();
        });
    }

    private static int number(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    // ── voice ──

    private void startRecording() {
        if (recording != null) {
            return;
        }
        if (!Codec2.available()) {
            owner.toast("the Codec2 library is missing from this build");
            return;
        }
        if (owner.link().state() != Datalink.State.CONNECTED) {
            owner.toast("connect to the radio first");
            return;
        }
        Context app = getMapView().getContext();
        if (Build.VERSION.SDK_INT >= 23
                && app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            if (app instanceof Activity) {
                ((Activity) app).requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, 7400);
            }
            owner.toast("allow ATAK to use the microphone, then try again");
            return;
        }
        try {
            recording = Voice.record(prefs().getInt(RfDatalinkMapComponent.PREF_CODEC, VoiceMessage.MODE_1200));
            record.setText(R.string.recording);
            record.setBackgroundColor(0xFFC62828);
            tickRecording();
        } catch (RuntimeException e) {
            recording = null;
            owner.toast(e.getMessage());
        }
    }

    private void tickRecording() {
        final Voice.Recording r = recording;
        if (r == null) {
            return;
        }
        if (r.done()) {
            stopRecording(false);   // hit the time limit
            return;
        }
        record.setText(pluginContext.getString(R.string.recording) + "  " + (r.elapsedMs() / 1000) + " s / "
                + Voice.MAX_SECONDS + " s");
        getMapView().postDelayed(this::tickRecording, 250);
    }

    private void stopRecording(boolean cancel) {
        final Voice.Recording r = recording;
        recording = null;
        record.setText(R.string.hold_to_record);
        record.setBackgroundResource(android.R.drawable.btn_default);
        if (r == null) {
            return;
        }
        try {
            byte[] frames = r.stop();
            if (cancel || r.elapsedMs() < 600 || frames.length == 0) {
                appendLog("voice message too short: not sent");
                return;
            }
            VoiceMessage m = new VoiceMessage(r.mode, r.bytesPerFrame, System.currentTimeMillis() / 1000,
                    owner.selfCallsign(), owner.selfUid(), owner.link().destination().toString(), frames);
            if (owner.link().sendVoice(m)) {
                long air = Datalink.estimateAirtimeMs(m.encode().length);
                appendLog("voice message " + (m.durationMs() / 1000.0) + " s queued, about " + (air / 1000) + " s on air");
                addVoice(m, "me");
            } else {
                owner.toast("not connected to the radio");
            }
        } catch (Exception e) {
            owner.toast("recording failed: " + e.getMessage());
        }
    }

    void addVoice(final VoiceMessage m, final String who) {
        getMapView().post(() -> {
            LinearLayout row = new LinearLayout(pluginContext);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView label = new TextView(pluginContext);
            label.setTextColor(0xFFFFFFFF);
            label.setText(clock.format(new Date(m.unixTime * 1000L)) + "  " + who + "  "
                    + String.format(Locale.US, "%.1f s", m.durationMs() / 1000.0));
            row.addView(label, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            Button play = new Button(pluginContext);
            play.setText(R.string.play);
            play.setOnClickListener(v -> owner.play(m));
            row.addView(play);
            voiceList.addView(row, 0);
            while (voiceList.getChildCount() > MAX_VOICE) {
                voiceList.removeViewAt(voiceList.getChildCount() - 1);
            }
        });
    }

    // ── status ──

    void showState(final Datalink.State s, final String detail) {
        getMapView().post(() -> {
            int color;
            switch (s) {
                case CONNECTED:
                    color = 0xFF43A047;
                    state.setText("Connected: " + detail);
                    connect.setText(R.string.disconnect);
                    break;
                case NEGOTIATING:
                    color = 0xFFFFB300;
                    state.setText("Talking to the radio… " + detail);
                    connect.setText(R.string.disconnect);
                    break;
                default:
                    color = 0xFF9E9E9E;
                    state.setText("Disconnected");
                    connect.setText(R.string.connect);
                    break;
            }
            stateDot.setBackgroundColor(color);
            refreshQueue();
        });
    }

    void showIncoming(final String who, final int type, final int have, final int count) {
        getMapView().post(() -> queue.setText("receiving " + (type == Rfdl.TYPE_VOICE ? "a voice message" : "a message")
                + " from " + who + ": " + have + " of " + count + " pieces"));
    }

    private void refreshQueue() {
        long ms = owner.link().backlogMs();
        queue.setText(ms > 0 ? "on its way: about " + (ms / 1000) + " s of air time" : "");
        if (ms > 0 && isVisible()) {
            getMapView().postDelayed(this::refreshQueue, 1000);
        }
    }

    void appendLog(final String line) {
        getMapView().post(() -> {
            logLines.addFirst(clock.format(new Date()) + " " + line);
            while (logLines.size() > MAX_LOG) {
                logLines.removeLast();
            }
            log.setText(TextUtils.join("\n", logLines));
            refreshQueue();
        });
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (SHOW.equals(intent.getAction())) {
            showDropDown(root, THREE_EIGHTHS_WIDTH, FULL_HEIGHT, FULL_WIDTH, HALF_HEIGHT);
            refreshQueue();
        }
    }

    @Override
    protected void disposeImpl() {
        if (recording != null) {
            try {
                recording.stop();
            } catch (Exception ignored) {
                // closing
            }
            recording = null;
        }
    }
}
