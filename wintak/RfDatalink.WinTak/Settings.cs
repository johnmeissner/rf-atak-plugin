// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
using System;
using System.IO;
using System.Xml.Serialization;

namespace RfDatalink.Plugin
{
    /// <summary>The plugin's settings, in %APPDATA%\wintak\plugins\RfDatalink\settings.xml.</summary>
    public sealed class Settings
    {
        public string ComPort { get; set; } = "";
        public bool DestGroup { get; set; } = true;
        public int DestId { get; set; } = 9;
        public bool AllGroups { get; set; } = true;
        public bool SendPli { get; set; } = true;
        public int PliIntervalS { get; set; } = 120;
        public bool SendChat { get; set; } = true;
        public bool SendOther { get; set; } = true;
        public bool Relay { get; set; }
        public bool AutoConnect { get; set; } = true;
        public bool Autoplay { get; set; } = true;
        public int CodecMode { get; set; } = 5;

        public static string Dir => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData),
            "wintak", "plugins", "RfDatalink");

        private static string FilePath => Path.Combine(Dir, "settings.xml");

        public static Settings Load()
        {
            try
            {
                if (File.Exists(FilePath))
                {
                    using (var f = File.OpenRead(FilePath))
                    {
                        return (Settings)new XmlSerializer(typeof(Settings)).Deserialize(f) ?? new Settings();
                    }
                }
            }
            catch (Exception)
            {
                // a broken file: start from the defaults
            }
            return new Settings();
        }

        public void Save()
        {
            try
            {
                Directory.CreateDirectory(Dir);
                using (var f = File.Create(FilePath))
                {
                    new XmlSerializer(typeof(Settings)).Serialize(f, this);
                }
            }
            catch (Exception)
            {
                // not fatal
            }
        }
    }
}
