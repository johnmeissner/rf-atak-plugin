// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
using System.ComponentModel.Composition;
using Prism.Mef.Modularity;
using Prism.Modularity;

namespace RfDatalink.Plugin
{
    /// <summary>Starts the datalink with WinTAK (and connects to the last COM port if it's there).</summary>
    [ModuleExport(typeof(RfDatalinkModule), InitializationMode = InitializationMode.WhenAvailable)]
    public sealed class RfDatalinkModule : IModule
    {
        private readonly DatalinkService _service;

        [ImportingConstructor]
        public RfDatalinkModule(DatalinkService service)
        {
            _service = service;
        }

        public void Initialize()
        {
            _service.Start();
        }
    }
}
