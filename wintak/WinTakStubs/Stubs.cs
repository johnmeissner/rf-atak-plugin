// Compile-only stand-ins for WinTAK SDK types (see WinTakStubs.csproj). Not WinTAK's code.
using System;
using System.Collections.Generic;
using System.ComponentModel;
using System.Runtime.CompilerServices;
using System.Threading.Tasks;
using System.Xml;

namespace WinTak.Common.CoT
{
    public class CotEvent { }

    public class CoTMessageArgument : EventArgs
    {
        public CoTMessageArgument(XmlDocument message) { Message = message; }
        public CoTMessageArgument(CotEvent cotEvent) { }
        public XmlDocument Message { get; }
        public bool Handled { get; set; }
        public string RemoteEndpoint { get; set; }
    }
}

namespace WinTak.Common.Services
{
    public interface ICommunicationService
    {
        void BroadcastCot(XmlDocument cot);
        event EventHandler<WinTak.Common.CoT.CoTMessageArgument> PreviewCotBroadcast;
    }
}

namespace WinTak.CursorOnTarget.Services
{
    public interface ICotMessageSender
    {
        void Process(WinTak.Common.CoT.CoTMessageArgument messageArgs);
        void Send(XmlDocument cotMessage);
        void SendInternal(XmlDocument cotMessage);
        Task<bool> ProcessInternalAsync(XmlDocument cotMessage);
    }

    public interface ICotMessageReceiver
    {
        event EventHandler<WinTak.Common.CoT.CoTMessageArgument> MessageReceived;
    }
}

namespace WinTak.Framework.Docking
{
    public interface IDockPane
    {
        void Activate();
    }

    public interface IDockingManager
    {
        IDockPane GetDockPane(string id);
    }

    public abstract class DockPane : IDockPane, INotifyPropertyChanged
    {
        public event PropertyChangedEventHandler PropertyChanged;

        public void Activate() { }

        protected virtual bool SetProperty<T>(ref T storage, T value, [CallerMemberName] string propertyName = null)
        {
            if (EqualityComparer<T>.Default.Equals(storage, value))
            {
                return false;
            }
            storage = value;
            PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(propertyName));
            return true;
        }
    }
}

namespace WinTak.Framework.Docking.Attributes
{
    [AttributeUsage(AttributeTargets.Class)]
    public class DockPaneAttribute : System.ComponentModel.Composition.ExportAttribute
    {
        public DockPaneAttribute(string id, string header) : base(typeof(WinTak.Framework.Docking.DockPane)) { }
        public Type Content { get; set; }
    }
}

namespace WinTak.Framework.Tools
{
    public abstract class Button
    {
        protected virtual void OnClick() { }
    }
}

namespace WinTak.Framework.Tools.Attributes
{
    [AttributeUsage(AttributeTargets.Class)]
    public class ButtonAttribute : System.ComponentModel.Composition.ExportAttribute
    {
        public ButtonAttribute(string id, string text) : base(typeof(WinTak.Framework.Tools.Button)) { }
        public string LargeImage { get; set; }
        public string SmallImage { get; set; }
    }
}

namespace Prism.Modularity
{
    public enum InitializationMode { WhenAvailable, OnDemand }

    public interface IModule
    {
        void Initialize();
    }
}

namespace Prism.Mef.Modularity
{
    [AttributeUsage(AttributeTargets.Class)]
    public class ModuleExportAttribute : System.ComponentModel.Composition.ExportAttribute
    {
        public ModuleExportAttribute(Type moduleType) : base(typeof(Prism.Modularity.IModule)) { }
        public Prism.Modularity.InitializationMode InitializationMode { get; set; }
    }
}
