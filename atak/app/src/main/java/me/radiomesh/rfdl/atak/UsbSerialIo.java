// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl.atak;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbManager;
import android.os.Build;

import com.hoho.android.usbserial.driver.UsbSerialDriver;
import com.hoho.android.usbserial.driver.UsbSerialPort;
import com.hoho.android.usbserial.driver.UsbSerialProber;

import java.io.IOException;
import java.util.List;

import me.radiomesh.rfdl.Datalink;

/**
 * The radio's programming cable (a USB-serial adapter on the radio's K1 jack, UART0 at 115200 8N1) through
 * usb-serial-for-android, which drives CH340, CP210x, FTDI, PL2303 and CDC-ACM adapters without root.
 */
public final class UsbSerialIo implements Datalink.SerialIo {
    public static final String ACTION_PERMISSION = "me.radiomesh.rfdl.atak.USB_PERMISSION";
    public static final int BAUD = 115200;

    private final UsbSerialPort port;
    private final UsbDeviceConnection connection;
    private volatile boolean closed;

    private UsbSerialIo(UsbSerialPort port, UsbDeviceConnection connection) {
        this.port = port;
        this.connection = connection;
    }

    public interface Callback {
        void opened(UsbSerialIo io, String description);

        void failed(String why);
    }

    public static UsbSerialDriver findDriver(Context appContext) {
        UsbManager manager = (UsbManager) appContext.getSystemService(Context.USB_SERVICE);
        if (manager == null) {
            return null;
        }
        List<UsbSerialDriver> drivers = UsbSerialProber.getDefaultProber().findAllDrivers(manager);
        return drivers.isEmpty() ? null : drivers.get(0);
    }

    public static String describe(UsbDevice d) {
        String name = Build.VERSION.SDK_INT >= 21 && d.getProductName() != null ? d.getProductName() : d.getDeviceName();
        return name + String.format(" (%04X:%04X)", d.getVendorId(), d.getProductId());
    }

    /** Find the cable, ask for permission if needed, open it. The callback comes on the main thread. */
    public static void open(final Context appContext, final Callback cb) {
        final UsbManager manager = (UsbManager) appContext.getSystemService(Context.USB_SERVICE);
        final UsbSerialDriver driver = findDriver(appContext);
        if (manager == null || driver == null) {
            cb.failed("no USB serial cable found: plug the radio's programming cable into the phone (USB OTG)");
            return;
        }
        final UsbDevice device = driver.getDevice();
        if (manager.hasPermission(device)) {
            openNow(manager, driver, cb);
            return;
        }
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                try {
                    appContext.unregisterReceiver(this);
                } catch (IllegalArgumentException ignored) {
                    // already gone
                }
                if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                    openNow(manager, driver, cb);
                } else {
                    cb.failed("USB permission for " + describe(device) + " was refused");
                }
            }
        };
        IntentFilter f = new IntentFilter(ACTION_PERMISSION);
        if (Build.VERSION.SDK_INT >= 33) {
            appContext.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            appContext.registerReceiver(r, f);
        }
        Intent i = new Intent(ACTION_PERMISSION).setPackage(appContext.getPackageName());
        int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        manager.requestPermission(device, PendingIntent.getBroadcast(appContext, 0, i, flags));
    }

    private static void openNow(UsbManager manager, UsbSerialDriver driver, Callback cb) {
        UsbDeviceConnection conn = manager.openDevice(driver.getDevice());
        if (conn == null) {
            cb.failed("couldn't open " + describe(driver.getDevice()));
            return;
        }
        UsbSerialPort p = driver.getPorts().get(0);
        try {
            p.open(conn);
            p.setParameters(BAUD, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE);
            try {
                p.setDTR(true);
                p.setRTS(true);
            } catch (IOException | UnsupportedOperationException ignored) {
                // the cable has no modem lines: fine (pppd runs it with "local nocrtscts")
            }
        } catch (IOException e) {
            try {
                p.close();
            } catch (IOException ignored) {
                // closing anyway
            }
            cb.failed("couldn't set up " + describe(driver.getDevice()) + ": " + e.getMessage());
            return;
        }
        cb.opened(new UsbSerialIo(p, conn), describe(driver.getDevice()) + ", " + BAUD + " baud");
    }

    @Override
    public int read(byte[] buf, int timeoutMs) throws IOException {
        if (closed) {
            throw new IOException("closed");
        }
        return port.read(buf, timeoutMs);
    }

    @Override
    public void write(byte[] data) throws IOException {
        if (closed) {
            throw new IOException("closed");
        }
        port.write(data, 2000);
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            port.close();
        } catch (IOException ignored) {
            // gone
        }
        connection.close();
    }
}
