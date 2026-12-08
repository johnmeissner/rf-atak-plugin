// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl.atak;

import me.radiomesh.rfdl.codec.Codec2;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.preference.PreferenceManager;
import android.widget.Toast;

import com.atakmap.android.cot.CotMapComponent;
import com.atakmap.android.dropdown.DropDownMapComponent;
import com.atakmap.android.ipc.AtakBroadcast;
import com.atakmap.android.maps.MapView;
import com.atakmap.comms.CommsLogger;
import com.atakmap.comms.CommsMapComponent;
import com.atakmap.coremap.cot.event.CotEvent;
import com.atakmap.coremap.log.Log;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import me.radiomesh.rfdl.CotBuilder;
import me.radiomesh.rfdl.CotPolicy;
import me.radiomesh.rfdl.Datalink;
import me.radiomesh.rfdl.Ipv4;
import me.radiomesh.rfdl.VoiceMessage;

/**
 * Ties the datalink into ATAK: every CoT event ATAK sends (our position, chat, markers) is offered to the radio
 * through a CommsLogger; what the radio hears is dispatched into ATAK as if it came from the network.
 */
public class RfDatalinkMapComponent extends DropDownMapComponent implements Datalink.Listener {
    private static final String TAG = "RfDatalink";

    static final String PREF_DEST_GROUP = "rfdl_dest_group";
    static final String PREF_DEST_ID = "rfdl_dest_id";
    static final String PREF_ALL_GROUPS = "rfdl_all_groups";
    static final String PREF_PLI = "rfdl_pli";
    static final String PREF_PLI_INTERVAL = "rfdl_pli_interval";
    static final String PREF_CHAT = "rfdl_chat";
    static final String PREF_OTHER = "rfdl_other";
    static final String PREF_RELAY = "rfdl_relay";
    static final String PREF_AUTO = "rfdl_auto_connect";
    static final String PREF_AUTOPLAY = "rfdl_autoplay";
    static final String PREF_CODEC = "rfdl_codec_mode";

    private Context pluginContext;
    private MapView mapView;
    private SharedPreferences prefs;
    private Datalink link;
    private RfDatalinkDropDown dropDown;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Map<Integer, String> callsigns = new ConcurrentHashMap<>();
    private volatile boolean destroyed;

    private final CommsLogger commsLogger = new CommsLogger() {
        @Override
        public void logSend(CotEvent msg, String destination) {
            offer(msg);
        }

        @Override
        public void logSend(CotEvent msg, String[] toUIDs) {
            offer(msg);
        }

        @Override
        public void logReceive(CotEvent msg, String rxid, String server) {
        }

        @Override
        public void dispose() {
        }
    };

    private final BroadcastReceiver usbEvents = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent intent) {
            String a = intent.getAction();
            if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(a)) {
                if (prefs.getBoolean(PREF_AUTO, true) && link.state() == Datalink.State.DISCONNECTED) {
                    log("cable plugged in");
                    connect();
                }
            } else if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(a)) {
                if (link.state() != Datalink.State.DISCONNECTED && UsbSerialIo.findDriver(mapView.getContext()) == null) {
                    log("cable unplugged");
                    worker.execute(link::disconnect);
                }
            }
        }
    };

    @Override
    public void onCreate(final Context context, Intent intent, final MapView view) {
        context.setTheme(R.style.ATAKPluginTheme);
        super.onCreate(context, intent, view);
        pluginContext = context;
        mapView = view;
        prefs = PreferenceManager.getDefaultSharedPreferences(view.getContext());
        link = new Datalink(this);
        applySettings();

        dropDown = new RfDatalinkDropDown(view, context, this);
        AtakBroadcast.DocumentedIntentFilter f = new AtakBroadcast.DocumentedIntentFilter();
        f.addAction(RfDatalinkDropDown.SHOW, "Show the RF Datalink drop-down");
        registerDropDownReceiver(dropDown, f);

        CommsMapComponent.getInstance().registerCommsLogger(commsLogger);

        IntentFilter usb = new IntentFilter();
        usb.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        usb.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if (Build.VERSION.SDK_INT >= 33) {
            view.getContext().registerReceiver(usbEvents, usb, Context.RECEIVER_EXPORTED);
        } else {
            view.getContext().registerReceiver(usbEvents, usb);
        }

        if (!Codec2.available()) {
            log("Codec2 library missing: voice messages are off");
        }
        if (prefs.getBoolean(PREF_AUTO, true) && UsbSerialIo.findDriver(view.getContext()) != null) {
            connect();
        }
    }

    @Override
    protected void onDestroyImpl(Context context, MapView view) {
        destroyed = true;
        CommsMapComponent.getInstance().unregisterCommsLogger(commsLogger);
        try {
            view.getContext().unregisterReceiver(usbEvents);
        } catch (IllegalArgumentException ignored) {
            // not registered
        }
        worker.execute(link::shutdown);
        worker.shutdown();
        super.onDestroyImpl(context, view);
    }

    // ── settings ──

    SharedPreferences prefs() {
        return prefs;
    }

    Datalink link() {
        return link;
    }

    void applySettings() {
        link.setDestination(new Datalink.Destination(prefs.getBoolean(PREF_DEST_GROUP, true), prefs.getInt(PREF_DEST_ID, 9)));
        link.setAcceptAllGroups(prefs.getBoolean(PREF_ALL_GROUPS, true));
        CotPolicy p = link.policy;
        p.sendPli = prefs.getBoolean(PREF_PLI, true);
        p.pliIntervalS = Math.max(15, prefs.getInt(PREF_PLI_INTERVAL, 120));
        p.sendChat = prefs.getBoolean(PREF_CHAT, true);
        p.sendOther = prefs.getBoolean(PREF_OTHER, true);
    }

    // ── connection ──

    void connect() {
        if (destroyed) {
            return;
        }
        mapView.post(() -> UsbSerialIo.open(mapView.getContext(), new UsbSerialIo.Callback() {
            @Override
            public void opened(UsbSerialIo io, String description) {
                log("cable: " + description);
                worker.execute(() -> link.connect(io));
            }

            @Override
            public void failed(String why) {
                log(why);
                toast(why);
            }
        }));
    }

    void disconnect() {
        worker.execute(link::disconnect);
    }

    // ── ATAK to radio ──

    private void offer(CotEvent e) {
        if (destroyed || e == null || link.state() != Datalink.State.CONNECTED) {
            return;
        }
        try {
            String xml = e.toString();
            if (link.sendCot(xml, selfUid())) {
                Log.d(TAG, "to radio: " + e.getType() + " " + e.getUID());
            }
        } catch (RuntimeException ex) {
            Log.e(TAG, "offer", ex);
        }
    }

    String selfUid() {
        try {
            return mapView.getSelfMarker().getUID();
        } catch (RuntimeException e) {
            return "";
        }
    }

    String selfCallsign() {
        try {
            return mapView.getDeviceCallsign();
        } catch (RuntimeException e) {
            return "";
        }
    }

    // ── radio to ATAK ──

    private void dispatch(String xml) {
        CotEvent e = CotEvent.parse(xml);
        if (e == null || !e.isValid()) {
            log("dropped an event ATAK can't parse");
            return;
        }
        CotMapComponent.getInternalDispatcher().dispatch(e);
        if (prefs.getBoolean(PREF_RELAY, false)) {
            CotMapComponent.getExternalDispatcher().dispatch(e);
        }
    }

    String nameOf(int dmrId) {
        String c = callsigns.get(dmrId);
        return c != null ? c : "DMR " + dmrId;
    }

    @Override
    public void state(Datalink.State s, String detail) {
        log(s + ": " + detail);
        if (dropDown != null) {
            dropDown.showState(s, detail);
        }
    }

    @Override
    public void cot(String xml, int senderId) {
        String cs = CotBuilder.callsign(xml);
        if (cs != null && !cs.isEmpty()) {
            callsigns.put(senderId, cs);
        }
        String type = CotPolicy.type(xml);
        log("from " + nameOf(senderId) + ": " + (CotPolicy.isChat(type) ? "chat" : type));
        dispatch(CotPolicy.mark(xml, senderId));
    }

    @Override
    public void voice(VoiceMessage m, int senderId) {
        if (!m.callsign.isEmpty()) {
            callsigns.put(senderId, m.callsign);
        }
        String who = m.callsign.isEmpty() ? nameOf(senderId) : m.callsign;
        log("voice message from " + who + ", " + (m.durationMs() / 1000.0) + " s");
        if (dropDown != null) {
            dropDown.addVoice(m, who);
        }
        String uid = m.uid.isEmpty() ? CotBuilder.dmrUid(senderId) : m.uid;
        dispatch(CotBuilder.geoChat(uid, who, "[voice message, " + Math.round(m.durationMs() / 1000.0)
                + " s: play it in RF Datalink]", System.currentTimeMillis(), senderId));
        if (prefs.getBoolean(PREF_AUTOPLAY, true) && Codec2.available()) {
            play(m);
        }
    }

    void play(VoiceMessage m) {
        worker.execute(() -> {
            try {
                Voice.play(m);
            } catch (RuntimeException e) {
                log("can't play: " + e.getMessage());
            }
        });
    }

    @Override
    public void text(String text, int senderId, int dstIp, boolean tms) {
        String to = Ipv4.isGroup(dstIp) ? "TG " + Ipv4.idOf(dstIp) : "me";
        log("DMR text from " + nameOf(senderId) + " to " + to + ": " + text);
        dispatch(CotBuilder.geoChat(CotBuilder.dmrUid(senderId), nameOf(senderId),
                (Ipv4.isGroup(dstIp) ? "[TG " + Ipv4.idOf(dstIp) + "] " : "") + text, System.currentTimeMillis(), senderId));
    }

    @Override
    public void incoming(int senderId, int type, int have, int count) {
        if (dropDown != null) {
            dropDown.showIncoming(nameOf(senderId), type, have, count);
        }
    }

    @Override
    public void log(String line) {
        Log.i(TAG, line);
        if (dropDown != null) {
            dropDown.appendLog(line);
        }
    }

    void toast(String s) {
        mapView.post(() -> Toast.makeText(mapView.getContext(), "RF Datalink: " + s, Toast.LENGTH_LONG).show());
    }

    Context pluginContext() {
        return pluginContext;
    }
}
