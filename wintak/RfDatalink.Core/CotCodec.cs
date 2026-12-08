// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
using System;
using System.IO;
using System.Text;
using System.Text.RegularExpressions;
using ICSharpCode.SharpZipLib.Checksum;
using ICSharpCode.SharpZipLib.Zip.Compression;

namespace RfDatalink.Core
{
    /// <summary>CoT XML in a TypeCot message: zlib with the preset dictionary (port of core-java CotCodec).</summary>
    public static class CotCodec
    {
        public const int FormatXml = 0;
        public const int FormatZlibDict = 1;

        /// <summary>Version 1 of the dictionary, identical to core-java's (the tests check its Adler-32).</summary>
        public const string DictionaryV1 =
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<__serverdestination destinations=\"\"/><archive/><color argb=\"-1\"/>"
            + "<link uid=\"\" production_time=\"\" type=\"a-f-G-U-C\" parent_callsign=\"\" relation=\"p-p\"/>"
            + "<usericon iconsetpath=\"COT_MAPPING_2525B/a-f/a-f-G\"/>"
            + "<__chat parent=\"RootContactGroup\" groupOwner=\"false\" messageId=\"\" chatroom=\"All Chat Rooms\" "
            + "id=\"All Chat Rooms\" senderCallsign=\"\"><chatgrp uid0=\"\" uid1=\"All Chat Rooms\" id=\"All Chat Rooms\"/></__chat>"
            + "<remarks source=\"BAO.F.ATAK.\" to=\"All Chat Rooms\" time=\"\"></remarks>"
            + "<marti><dest callsign=\"\"/></marti>"
            + "type=\"b-t-f\" GeoChat.ANDROID-"
            + "<takv device=\"\" platform=\"ATAK-CIV\" os=\"\" version=\"\"/><takv platform=\"WinTAK-CIV\" "
            + "<precisionlocation geopointsrc=\"GPS\" altsrc=\"GPS\"/><precisionlocation altsrc=\"DTED0\"/>"
            + "<status battery=\"\"/><track course=\"\" speed=\"0.0\"/><uid Droid=\"\"/>"
            + "<__group name=\"Cyan\" role=\"Team Member\"/>"
            + "<contact endpoint=\"*:-1:stcp\" callsign=\"\"/>"
            + "</detail></event>"
            + "<event version=\"2.0\" uid=\"\" type=\"a-f-G-U-C\" time=\"2026-01-01T00:00:00.000Z\" "
            + "start=\"2026-01-01T00:00:00.000Z\" stale=\"2026-01-01T00:00:00.000Z\" how=\"h-g-i-g-o\">"
            + "<event version=\"2.0\" uid=\"\" type=\"a-f-G-U-C\" time=\"\" start=\"\" stale=\"\" how=\"m-g\">"
            + "<point lat=\"\" lon=\"\" hae=\"\" ce=\"9999999.0\" le=\"9999999.0\"/><detail>";

        private static readonly byte[] Dict = Encoding.ASCII.GetBytes(DictionaryV1);
        private static readonly Regex Noise = new Regex("<(takv|precisionlocation|__serverdestination)\\b[^>]*/>");
        private static readonly Regex Decl = new Regex("^\\s*<\\?xml[^>]*\\?>\\s*");

        public static long DictionaryAdler32()
        {
            var a = new Adler32();
            a.Update(new ArraySegment<byte>(Dict));
            return a.Value;
        }

        public static string Slim(string xml)
        {
            string s = Decl.Replace(xml, "", 1);
            return Noise.Replace(s, "").Trim();
        }

        public static byte[] Encode(string xml)
        {
            byte[] raw = Encoding.UTF8.GetBytes(xml);
            var d = new Deflater(Deflater.BEST_COMPRESSION, false);
            d.SetDictionary(Dict);
            d.SetInput(raw);
            d.Finish();
            var output = new MemoryStream(raw.Length / 2 + 16);
            output.WriteByte(FormatZlibDict);
            var buf = new byte[1024];
            while (!d.IsFinished)
            {
                int n = d.Deflate(buf);
                output.Write(buf, 0, n);
            }
            byte[] z = output.ToArray();
            if (z.Length >= raw.Length + 1)
            {
                var plain = new byte[raw.Length + 1];
                plain[0] = FormatXml;
                Buffer.BlockCopy(raw, 0, plain, 1, raw.Length);
                return plain;
            }
            return z;
        }

        public static string Decode(byte[] body)
        {
            if (body.Length < 1)
            {
                throw new InvalidDataException("empty");
            }
            if (body[0] == FormatXml)
            {
                return Encoding.UTF8.GetString(body, 1, body.Length - 1);
            }
            if (body[0] != FormatZlibDict)
            {
                throw new InvalidDataException("unknown CoT format " + body[0]);
            }
            var inf = new Inflater(false);
            inf.SetInput(body, 1, body.Length - 1);
            var output = new MemoryStream(body.Length * 4);
            var buf = new byte[2048];
            while (!inf.IsFinished)
            {
                int n = inf.Inflate(buf);
                if (n == 0)
                {
                    if (inf.IsNeedingDictionary)
                    {
                        inf.SetDictionary(Dict);
                    }
                    else if (inf.IsNeedingInput)
                    {
                        throw new InvalidDataException("truncated");
                    }
                }
                output.Write(buf, 0, n);
                if (output.Length > 256 * 1024)
                {
                    throw new InvalidDataException("too long");
                }
            }
            return Encoding.UTF8.GetString(output.ToArray());
        }
    }
}
