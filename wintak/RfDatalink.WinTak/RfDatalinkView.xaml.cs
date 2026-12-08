// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
using System.Windows.Controls;
using System.Windows.Input;

namespace RfDatalink.Plugin
{
    public partial class RfDatalinkView : UserControl
    {
        private bool _holding;

        public RfDatalinkView()
        {
            InitializeComponent();
        }

        private RfDatalinkDockPane Pane => DataContext as RfDatalinkDockPane;

        private void RecordDown(object sender, MouseButtonEventArgs e)
        {
            _holding = true;
            RecordButton.CaptureMouse();
            Pane?.StartRecording();
            e.Handled = true;
        }

        private void RecordUp(object sender, MouseButtonEventArgs e)
        {
            if (!_holding)
            {
                return;
            }
            _holding = false;
            RecordButton.ReleaseMouseCapture();
            Pane?.StopRecording(false);
            e.Handled = true;
        }

        private void RecordLeave(object sender, MouseEventArgs e)
        {
            // with the mouse captured, leaving doesn't happen while held; this catches a lost capture
            if (_holding && e.LeftButton != MouseButtonState.Pressed)
            {
                _holding = false;
                Pane?.StopRecording(false);
            }
        }
    }
}
