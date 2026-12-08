// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
using System.ComponentModel.Composition;
using WinTak.Framework.Docking;

namespace RfDatalink.Plugin
{
    /// <summary>The ribbon button: opens the RF Datalink pane.</summary>
    [WinTak.Framework.Tools.Attributes.Button("RfDatalink_Button", "RF Datalink",
        LargeImage = "pack://application:,,,/RfDatalink.WinTak;component/Resources/rfdl.png",
        SmallImage = "pack://application:,,,/RfDatalink.WinTak;component/Resources/rfdl.png")]
    internal sealed class RfDatalinkButton : WinTak.Framework.Tools.Button
    {
        private readonly IDockingManager _docking;

        [ImportingConstructor]
        public RfDatalinkButton(IDockingManager docking)
        {
            _docking = docking;
        }

        protected override void OnClick()
        {
            base.OnClick();
            _docking.GetDockPane(RfDatalinkDockPane.Id)?.Activate();
        }
    }
}
