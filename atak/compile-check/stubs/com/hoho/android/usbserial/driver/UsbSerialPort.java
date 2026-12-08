package com.hoho.android.usbserial.driver; import java.io.IOException;
public interface UsbSerialPort extends java.io.Closeable { int STOPBITS_1=1; int PARITY_NONE=0;
 void open(android.hardware.usb.UsbDeviceConnection c) throws IOException; void close() throws IOException;
 int read(byte[] dest, int timeout) throws IOException; void write(byte[] src, int timeout) throws IOException;
 void setParameters(int baudRate, int dataBits, int stopBits, int parity) throws IOException;
 void setDTR(boolean v) throws IOException; void setRTS(boolean v) throws IOException; }
