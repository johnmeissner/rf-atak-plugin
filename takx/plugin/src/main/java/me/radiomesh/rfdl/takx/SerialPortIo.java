// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl.takx;

import com.fazecast.jSerialComm.SerialPort;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import me.radiomesh.rfdl.Datalink;

/** The radio's programming cable (a USB-serial adapter): 115200 8N1, no flow control, through jSerialComm. */
final class SerialPortIo implements Datalink.SerialIo {
    static final int BAUD = 115200;
    private final SerialPort port;
    private volatile boolean closed;

    SerialPortIo(String name) throws IOException {
        port = SerialPort.getCommPort(name);
        port.setComPortParameters(BAUD, 8, SerialPort.ONE_STOP_BIT, SerialPort.NO_PARITY);
        port.setFlowControl(SerialPort.FLOW_CONTROL_DISABLED);
        port.setComPortTimeouts(SerialPort.TIMEOUT_READ_SEMI_BLOCKING | SerialPort.TIMEOUT_WRITE_BLOCKING, 200, 2000);
        if (!port.openPort()) {
            throw new IOException("can't open " + name + " (in use, or not there)");
        }
    }

    /** Serial ports on this computer, as "COM3" or "/dev/ttyUSB0" with a description. */
    static List<String[]> ports() {
        List<String[]> out = new ArrayList<>();
        for (SerialPort p : SerialPort.getCommPorts()) {
            String name = p.getSystemPortPath() != null && p.getSystemPortPath().startsWith("/") ? p.getSystemPortPath()
                    : p.getSystemPortName();
            out.add(new String[] {name, p.getPortDescription()});
        }
        return out;
    }

    @Override
    public int read(byte[] buf, int timeoutMs) throws IOException {
        if (closed) {
            throw new IOException("closed");
        }
        int n = port.readBytes(buf, buf.length);
        if (n < 0) {
            throw new IOException("the port went away");
        }
        return n;
    }

    @Override
    public void write(byte[] data) throws IOException {
        if (closed) {
            throw new IOException("closed");
        }
        int n = port.writeBytes(data, data.length);
        if (n < 0) {
            throw new IOException("write failed");
        }
    }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            port.closePort();
        }
    }
}
