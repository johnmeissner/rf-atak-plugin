// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
using System;
using System.IO;
using System.IO.Ports;
using RfDatalink.Core;

namespace RfDatalink.Plugin
{
    /// <summary>The radio's programming cable as a COM port: 115200 8N1, no handshake.</summary>
    public sealed class SerialPortIo : ISerialIo
    {
        public const int Baud = 115200;
        private readonly SerialPort _port;
        private volatile bool _closed;

        public SerialPortIo(string name)
        {
            _port = new SerialPort(name, Baud, Parity.None, 8, StopBits.One)
            {
                Handshake = Handshake.None,
                ReadBufferSize = 16384,
                WriteBufferSize = 8192,
                WriteTimeout = 2000,
            };
            _port.Open();
            try
            {
                _port.DtrEnable = true;
                _port.RtsEnable = true;
            }
            catch (IOException)
            {
                // no modem lines on the cable: fine
            }
        }

        public int Read(byte[] buf, int timeoutMs)
        {
            if (_closed)
            {
                throw new IOException("closed");
            }
            try
            {
                _port.ReadTimeout = timeoutMs;
                return _port.Read(buf, 0, buf.Length);
            }
            catch (TimeoutException)
            {
                return 0;
            }
        }

        public void Write(byte[] data)
        {
            if (_closed)
            {
                throw new IOException("closed");
            }
            _port.Write(data, 0, data.Length);
        }

        public void Close()
        {
            if (_closed)
            {
                return;
            }
            _closed = true;
            try
            {
                _port.Close();
            }
            catch (IOException)
            {
                // gone already
            }
        }
    }
}
