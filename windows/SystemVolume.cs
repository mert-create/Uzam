using System.Runtime.InteropServices;

namespace Nexora.Host;

internal static class SystemVolume
{
    private static readonly Guid EnumeratorId = new("BCDE0395-E52F-467C-8E3D-C4579291692E");

    internal static void Set(int percent)
    {
        var enumerator = (DeviceEnumerator)Activator.CreateInstance(Type.GetTypeFromCLSID(EnumeratorId, true)!)!;
        try
        {
            enumerator.GetDefaultAudioEndpoint(0, 1, out var device);
            try
            {
                var id = typeof(EndpointVolume).GUID;
                device.Activate(ref id, 23, IntPtr.Zero, out var volume);
                try { ((EndpointVolume)volume).SetMasterVolumeLevelScalar(percent / 100f, Guid.Empty); }
                finally { Marshal.ReleaseComObject(volume); }
            }
            finally { Marshal.ReleaseComObject(device); }
        }
        finally { Marshal.ReleaseComObject(enumerator); }
    }

    [ComImport, Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface DeviceEnumerator
    {
        void EnumAudioEndpoints(int flow, int stateMask, out IntPtr devices);
        void GetDefaultAudioEndpoint(int flow, int role, out Device device);
    }

    [ComImport, Guid("D666063F-1587-4E43-81F1-B948E807363F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface Device
    {
        void Activate(ref Guid iid, int context, IntPtr parameters, [MarshalAs(UnmanagedType.IUnknown)] out object instance);
    }

    [ComImport, Guid("5CDF2C82-841E-4546-9722-0CF74078229A"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface EndpointVolume
    {
        void RegisterControlChangeNotify(IntPtr callback);
        void UnregisterControlChangeNotify(IntPtr callback);
        void GetChannelCount(out uint count);
        void SetMasterVolumeLevel(float decibels, in Guid context);
        void SetMasterVolumeLevelScalar(float level, in Guid context);
    }
}
