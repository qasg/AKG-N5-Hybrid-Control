using System;
using System.Runtime.InteropServices;

static class BluetoothDevices
{
    public sealed class ClassicInfo
    {
        public ulong Address;
        public string Mac;
        public bool Connected;
        public bool Remembered;
        public string LastSeen;
        public string LastUsed;
    }

    public static ClassicInfo FindPairedInfo(bool connectedOnly=false)
    {
        var search = new DeviceSearch {
            Size = Marshal.SizeOf(typeof(DeviceSearch)),
            Authenticated = 1
        };
        var info = new DeviceInfo { Size = Marshal.SizeOf(typeof(DeviceInfo)) };
        IntPtr list = BluetoothFindFirstDevice(ref search, ref info);
        if (list == IntPtr.Zero) return null;
        ClassicInfo found = null;
        try
        {
            do
            {
                if ((!connectedOnly || info.Connected != 0) && info.Name != null && string.Equals(info.Name, "AKG N5 Hybrid", StringComparison.OrdinalIgnoreCase))
                {
                    if (found != null && found.Address != info.Address)
                        throw new InvalidOperationException("已配对多副 AKG N5，无法唯一确定控制设备");
                    found = new ClassicInfo
                    {
                        Address = info.Address,
                        Mac = FormatMac(info.Address),
                        Connected = info.Connected != 0,
                        Remembered = info.Remembered != 0,
                        LastSeen = FormatTime(info.LastSeen),
                        LastUsed = FormatTime(info.LastUsed)
                    };
                }
                info.Size = Marshal.SizeOf(typeof(DeviceInfo));
            }
            while (BluetoothFindNextDevice(list, ref info));
        }
        finally { BluetoothFindDeviceClose(list); }
        return found;
    }

    public static ulong FindPairedAddress(bool connectedOnly=false)
    {
        var info = FindPairedInfo(connectedOnly);
        return info == null ? 0 : info.Address;
    }

    static string FormatMac(ulong addr)
    {
        string hex = addr.ToString("X12");
        return string.Join(":", new[]{ hex.Substring(0,2), hex.Substring(2,2), hex.Substring(4,2), hex.Substring(6,2), hex.Substring(8,2), hex.Substring(10,2) });
    }

    static string FormatTime(SystemTime t)
    {
        if (t.Year < 2000 || t.Month < 1 || t.Month > 12 || t.Day < 1 || t.Day > 31) return "";
        try { return new DateTime(t.Year, t.Month, t.Day, t.Hour, t.Minute, t.Second, DateTimeKind.Utc).ToLocalTime().ToString("MM-dd HH:mm"); }
        catch { return ""; }
    }

    [StructLayout(LayoutKind.Sequential)]
    struct DeviceSearch
    {
        public int Size, Authenticated, Remembered, Unknown, Connected, IssueInquiry;
        public byte TimeoutMultiplier;
        public IntPtr Radio;
    }

    [StructLayout(LayoutKind.Sequential)]
    struct SystemTime
    {
        public ushort Year, Month, DayOfWeek, Day, Hour, Minute, Second, Milliseconds;
    }

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    struct DeviceInfo
    {
        public int Size;
        public ulong Address;
        public uint DeviceClass;
        public int Connected, Remembered, Authenticated;
        public SystemTime LastSeen, LastUsed;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 248)]
        public string Name;
    }

    [DllImport("bthprops.cpl", SetLastError = true)]
    static extern IntPtr BluetoothFindFirstDevice(ref DeviceSearch search, ref DeviceInfo info);
    [DllImport("bthprops.cpl", SetLastError = true)]
    static extern bool BluetoothFindNextDevice(IntPtr find, ref DeviceInfo info);
    [DllImport("bthprops.cpl")]
    static extern bool BluetoothFindDeviceClose(IntPtr find);
}
