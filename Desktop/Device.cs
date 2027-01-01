using System;
using System.Drawing;
using System.Windows.Forms;
using System.Runtime.InteropServices;
using System.Threading.Tasks;
using Microsoft.Win32.SafeHandles;

sealed class Audio : IDisposable
{
    IVolume volume;
    public string Id;
    public string Name;
    public void Dispose() { Marshal.ReleaseComObject(volume); }

    public int Level
    {
        get { float v; volume.GetScalar(out v); return Math.Max(0, Math.Min(100, (int)Math.Round(v * 100))); }
        set { volume.SetScalar(value / 100f, IntPtr.Zero); }
    }

    public bool Muted
    {
        get { bool v; volume.GetMute(out v); return v; }
        set { volume.SetMute(value, IntPtr.Zero); }
    }

    internal static int Rank(string name,bool usb){
        string text=name.ToLowerInvariant();
        bool receiver=text.Contains("2.4")||text.Contains("dongle")||text.Contains("usb")||text.Contains("接收器");
        bool speaker=text.Contains("扬声器")||text.Contains("speaker");
        bool handsFree=text.Contains("hands-free")||text.Contains("免提");
        if(handsFree)return 0;
        return usb?(receiver?4:speaker?3:2):(receiver?1:speaker?2:3);
    }

    public sealed class EndpointInfo
    {
        public string Id;
        public string Name;
        public int Rank;
        public bool Active;
    }

    public static System.Collections.Generic.List<EndpointInfo> ListAll(bool usb, string activeId)
    {
        var result = new System.Collections.Generic.List<EndpointInfo>();
        var enumerator = (IEnum)new Enumerator();
        IList list = null;
        try
        {
            enumerator.List(0, 1, out list);
            uint count;
            list.Count(out count);
            for (uint i = 0; i < count; i++)
            {
                IDevice endpoint; list.Item(i, out endpoint);
                try
                {
                    string name = NameOf(endpoint);
                    if (name.IndexOf("AKG N5", StringComparison.OrdinalIgnoreCase) < 0) continue;
                    string id; endpoint.Id(out id);
                    result.Add(new EndpointInfo { Id = id, Name = name, Rank = Rank(name, usb), Active = id == activeId });
                }
                finally { Marshal.ReleaseComObject(endpoint); }
            }
            result.Sort((a, b) => b.Rank.CompareTo(a.Rank));
            return result;
        }
        finally
        {
            if (list != null) Marshal.ReleaseComObject(list);
            Marshal.ReleaseComObject(enumerator);
        }
    }

    public static Audio OpenById(string targetId)
    {
        if (string.IsNullOrEmpty(targetId)) return null;
        var enumerator = (IEnum)new Enumerator();
        IList list = null;
        try
        {
            enumerator.List(0, 1, out list);
            uint count;
            list.Count(out count);
            for (uint i = 0; i < count; i++)
            {
                IDevice device; list.Item(i, out device);
                try
                {
                    string id; device.Id(out id);
                    if (id != targetId) continue;
                    string name = NameOf(device);
                    var guid = typeof(IVolume).GUID;
                    object value;
                    device.Activate(ref guid, 23, IntPtr.Zero, out value);
                    return new Audio { Id = id, Name = name, volume = (IVolume)value };
                }
                finally { Marshal.ReleaseComObject(device); }
            }
            return null;
        }
        finally
        {
            if (list != null) Marshal.ReleaseComObject(list);
            Marshal.ReleaseComObject(enumerator);
        }
    }

    public static Audio Find(bool usb=true)
    {
        var enumerator = (IEnum)new Enumerator();
        IList list = null;
        try
        {
            enumerator.List(0, 1, out list);
            uint count;
            list.Count(out count);
            int best=-1;
            uint selected=count;
            for(uint i=0;i<count;i++){
                IDevice endpoint;list.Item(i,out endpoint);
                try{
                    string name=NameOf(endpoint);
                    if(name.IndexOf("AKG N5",StringComparison.OrdinalIgnoreCase)<0)continue;
                    int rank=Rank(name,usb);
                    if(rank>best){best=rank;selected=i;}
                }finally{Marshal.ReleaseComObject(endpoint);}
            }
            for (uint index = selected; index < count; index++)
            {
                IDevice device;
                list.Item(index, out device);
                try
                {
                    string name = NameOf(device);
                    if (name.IndexOf("AKG N5", StringComparison.OrdinalIgnoreCase) < 0) continue;
                    string id;
                    device.Id(out id);
                    var guid = typeof(IVolume).GUID;
                    object value;
                    device.Activate(ref guid, 23, IntPtr.Zero, out value);
                    return new Audio { Id = id, Name = name, volume = (IVolume)value };
                }
                finally { Marshal.ReleaseComObject(device); }
            }
            return null;
        }
        finally
        {
            if (list != null) Marshal.ReleaseComObject(list);
            Marshal.ReleaseComObject(enumerator);
        }
    }

    static string NameOf(IDevice device)
    {
        IStore store;
        device.OpenStore(0, out store);
        try
        {
            var key = new Key { Format = new Guid("a45c254e-df1c-4efd-8020-67d146a850e0"), Id = 14 };
            Variant value;
            store.Get(ref key, out value);
            try { return value.Type == 31 ? Marshal.PtrToStringUni(value.Pointer) ?? "" : ""; }
            finally { PropVariantClear(ref value); }
        }
        finally { Marshal.ReleaseComObject(store); }
    }

    [DllImport("ole32.dll")] static extern int PropVariantClear(ref Variant value);
    [StructLayout(LayoutKind.Sequential)] struct Key { public Guid Format; public int Id; }
    [StructLayout(LayoutKind.Explicit, Size=24)] struct Variant
    {
        [FieldOffset(0)] public ushort Type;
        [FieldOffset(8)] public IntPtr Pointer;
    }

    [ComImport, Guid("BCDE0395-E52F-467C-8E3D-C4579291692E")] class Enumerator {}
    [ComImport, Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IEnum { void List(int flow, int state, out IList list); }
    [ComImport, Guid("0BD7A1BE-7A1A-44DB-8397-CC5392387B5E"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IList { void Count(out uint count); void Item(uint index, out IDevice device); }
    [ComImport, Guid("D666063F-1587-4E43-81F1-B948E807363F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IDevice
    {
        void Activate(ref Guid guid, int context, IntPtr parameters, [MarshalAs(UnmanagedType.IUnknown)] out object value);
        void OpenStore(int mode, out IStore store);
        void Id([MarshalAs(UnmanagedType.LPWStr)] out string id);
    }
    [ComImport, Guid("886D8EEB-8CF2-4446-8D02-CDBA1DBDCF99"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IStore { void Count(out uint count); void At(uint index, out Key key); void Get(ref Key key, out Variant value); }
    [ComImport, Guid("5CDF2C82-841E-4546-9722-0CF74078229A"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IVolume
    {
        void Register(IntPtr callback);
        void Unregister(IntPtr callback);
        void Channels(out uint count);
        void SetDb(float value, IntPtr context);
        void SetScalar(float value, IntPtr context);
        void GetDb(out float value);
        void GetScalar(out float value);
        void SetChannelDb(uint channel, float value, IntPtr context);
        void SetChannelScalar(uint channel, float value, IntPtr context);
        void GetChannelDb(uint channel, out float value);
        void GetChannelScalar(uint channel, out float value);
        void SetMute([MarshalAs(UnmanagedType.Bool)] bool value, IntPtr context);
        void GetMute([MarshalAs(UnmanagedType.Bool)] out bool value);
    }
}

static partial class Battery
{
    static readonly object receiverLock = new object();

    public static string Read()
    {
        return WithReceiver(link => link.ReadBattery()) ?? "未找到支持电量查询的 USB 接收器";
    }

    public static T WithReceiver<T>(Func<Device, T> operation) where T : class
    {
        lock (receiverLock) return OpenReceiver(operation);
    }

    public static bool ReceiverPresent(){
        return WithReceiver(d=>"connected")!=null;
    }

    static T OpenReceiver<T>(Func<Device, T> operation) where T : class
    {
        var hid = new Guid("4d1e55b2-f16f-11cf-88cb-001111000030");
        uint length;
        if (CM_Get_Device_Interface_List_SizeW(out length, ref hid, null, 0) != 0)
            return null;
        var paths = new char[length];
        if (CM_Get_Device_Interface_ListW(ref hid, null, paths, length, 0) != 0)
            return null;
        foreach (string path in new string(paths).Split('\0'))
        {
            if (path.IndexOf("hid#vid_0ecb&pid_20d5&mi_03", StringComparison.OrdinalIgnoreCase) < 0) continue;
            using (var handle = CreateFileW(path, 0xC0000000, 3, IntPtr.Zero, 3, 0, IntPtr.Zero))
            {
                IntPtr data;
                if (handle.IsInvalid || !HidD_GetPreparsedData(handle, out data)) continue;
                var caps = new ushort[32];
                try { if (HidP_GetCaps(data, caps) != 0x00110000) continue; }
                finally { HidD_FreePreparsedData(data); }

                // N9 community protocol, used only on the corresponding N5 vendor collection.
                if (caps[1] != 0xFF13 || caps[0] != 1 || caps[2] < 12 || caps[3] < 10) continue;
                return operation(new Device(handle, caps[2], caps[3]));
            }
        }
        return null;
    }

    public sealed partial class Device
    {
        public delegate byte[] Transport(ushort command, byte[] payload,
            Predicate<System.Collections.Generic.List<byte>> matches);

        readonly Transport send;
        // Yield between complete requests only. Never interrupt a HID report in flight.
        public Device Background(Func<bool> cancel){
            return new Device((cmd,bytes,match)=>{
                if(cancel())throw new OperationCanceledException();
                return send(cmd,bytes,match);
            });
        }
        static readonly ushort[] ReadCommands = { 0x0058, 0x0013, 0x0060, 0x2C83, 0x0051, 0x0037 };
        static readonly ushort[] WriteCommands = { 0x0059, 0x0012, 0x0061, 0x2C82, 0x0050, 0x0036 };

        public Device(SafeFileHandle handle, int inputLength, int outputLength)
        {
            send = (command, payload, matches) => Exchange(handle, inputLength, outputLength, command, payload, matches);
        }

        public Device(Transport transport) { send = transport; }

        public string ReadBattery()
        {
            int? main = ReadRole(0);
            int? secondary = ReadRole(1);
            byte[] box = Send(0x000B, new byte[0], 0x5D, 8);
            int? chargeCase = box != null && box[6] == 0 && box[7] <= 100 ? box[7] : (int?)null;
            return "主耳 " + Format(main) + "   ·   副耳 " + Format(secondary) + "   ·   充电盒 " + Format(chargeCase);
        }

        public sealed class NoiseState
        {
            public int Mode, Level;
        }

        public NoiseState ReadNoise()
        {
            byte[] state = send(0x0901, new byte[] { 5, 0 },
                frame => frame.Count >= 12 && frame[1] == 0x5B && frame[6] == 5 && frame[7] == 0);
            if (state == null || state[8] != 0) return null;
            int mode;
            switch (state[9])
            {
                case 0: mode = 0; break;
                case 1: case 2: case 3: case 4: mode = 1; break;
                case 10: mode = 2; break;
                case 9: mode = 3; break;
                default: return null;
            }
            return new NoiseState { Mode = mode, Level = BitConverter.ToInt16(state, 10) };
        }

        public int? GetMode()
        {
            var current = ReadNoise();
            return current == null ? (int?)null : current.Mode;
        }

        public string ChangeNoise(bool mode,int value,System.Collections.Generic.Dictionary<string,object> result,Func<bool> obsolete)
        {
            if (mode ? value<0||value>3 : value<1||value>7)throw new ArgumentOutOfRangeException();
            byte[][] commands = {
                new byte[] { 0, 11 }, new byte[] { 0, 10, 1, 0 },
                new byte[] { 0, 10, 10, 4 }, new byte[] { 0, 10, 9, 4 }
            };
            int expected=value;
            if(!mode){
                var n=ReadNoise();
                if(n==null||n.Mode!=1&&n.Mode!=2)return "请先切到降噪或通透";
                expected=n.Mode;
            }
            if(obsolete())return "";
            var payload=mode?commands[value]:new byte[]{0,30,(byte)value,0};
            send(0x0e06,payload,f=>f.Count>=8&&f[1]==91&&f[7]==payload[1]);
            bool ok=WaitFor(()=>{
                if(obsolete())return true;
                var n=ReadNoise();
                if(n==null)return false;
                result["mode"]=n.Mode;
                result["level"]=n.Level>=1&&n.Level<=7?(object)n.Level:null;
                return n.Mode==expected&&(mode||n.Level==value);
            },10);
            if(obsolete())return "";
            return ok?(mode?"已切换":"强度已更新"):"耳机未确认更改，已保留最近读数";
        }

        public byte[] ReadToggle(int feature)
        {
            byte type = feature == 1 ? (byte)0x5D : (byte)0x5B;
            bool hasParameter = feature == 1 || feature == 2 || feature == 5;
            byte[] payload = feature == 3 ? new byte[] { 2, 0 } : new byte[0];
            int size = feature == 3 ? 10 : hasParameter ? 9 : 8;
            int valueIndex = feature == 3 ? 9 : 7;
            {
                var reply = send(ReadCommands[feature], payload,
                    frame => frame.Count >= size && (frame[1] == type || (feature == 1 && frame[1] == 0x5B)) &&
                        frame[6] == 0 && frame[valueIndex] <= 1 &&
                        (feature != 3 || (frame[7] == 2 && frame[8] == 0)));
                if (reply != null)
                    return hasParameter ? new[] { reply[7], reply[8] } : new[] { reply[valueIndex] };
            }
            return null;
        }


        public int? GetHighResolution()
        {
            var reply = Send(0x0075, new byte[0], 0x5B, 8);
            return reply != null && reply[6] == 0 && reply[7] <= 1 ? (int?)reply[7] : null;
        }

        public string SetHighResolution(bool enable)
        {
            byte wanted = enable ? (byte)1 : (byte)0;
            if (!GetHighResolution().HasValue) return "当前无法读取高清音频状态";
            var acknowledgement = Send(0x0076, new[] { wanted }, 0x5B, 7);
            if (acknowledgement == null || acknowledgement[6] != 0)
                return "高清音频更改未获确认";
            return WaitFor(() => GetHighResolution() == wanted, 4)
                ? "高清音频已更新" : "耳机已应答，重连后可刷新确认高清音频状态";
        }

        public string GetFirmware()
        {
            byte[] reply = send(0x1C07, new byte[] { 0 }, frame => frame.Count >= 10 &&
                frame[1] == 0x5D && frame[6] == 0 && frame[7] == 0 && frame[8] == frame.Count - 9);
            if (reply == null) return null;
            string version = System.Text.Encoding.ASCII.GetString(reply, 9, reply.Length - 9).TrimEnd('\0');
            foreach (char value in version)
                if (!(char.IsLetterOrDigit(value) || value == '.' || value == '-' || value == '_')) return null;
            return version;
        }

        static bool WaitFor(Func<bool> matches, int attempts = 5)
        {
            var time=System.Diagnostics.Stopwatch.StartNew();
            int[] delays={60,110,160,210,240,250,250,260,260,260,260,260,260,260};
            for (int attempt = 0; attempt < attempts && time.ElapsedMilliseconds<3400; attempt++)
            {
                System.Threading.Thread.Sleep(delays[Math.Min(delays.Length-1,attempt)]);
                if (matches()) return true;
            }
            return false;
        }

        byte[] Send(ushort code, byte[] payload, byte type, int minLength)
        {
            return send(code, payload,
                frame => frame.Count >= minLength && frame[1] == type);
        }

        int? ReadRole(byte role)
        {
            byte[] response = send(0x0CD6, new byte[] { role },
                frame => frame.Count == 9 && frame[1] == 0x5D && frame[6] == 0 && frame[7] == role && frame[8] <= 100);
            return response == null ? (int?)null : response[8];
        }
    }

    static string Format(int? value) { return value.HasValue ? value.Value + "%" : "—"; }

    internal static System.Collections.Generic.List<byte[]> BuildHidChunks(int outputLength, ushort command, byte[] payload)
    {
        var chunks = new System.Collections.Generic.List<byte[]>();
        int maxChunk = outputLength - 3;
        if (maxChunk < 6) return chunks;
        int totalLen = payload.Length + 2;
        var stream = new byte[payload.Length + 6];
        stream[0] = 5;
        stream[1] = 0x5A;
        stream[2] = (byte)totalLen;
        stream[3] = (byte)(totalLen >> 8);
        stream[4] = (byte)command;
        stream[5] = (byte)(command >> 8);
        payload.CopyTo(stream, 6);
        for (int off = 0; off < stream.Length; off += maxChunk)
        {
            int n = Math.Min(maxChunk, stream.Length - off);
            var report = new byte[outputLength];
            report[0] = 6;
            report[1] = (byte)n;
            report[2] = 0x80;
            Buffer.BlockCopy(stream, off, report, 3, n);
            chunks.Add(report);
        }
        return chunks;
    }

    static byte[] Exchange(SafeFileHandle handle, int inputLength, int outputLength, ushort command,
        byte[] payload, Predicate<System.Collections.Generic.List<byte>> matches)
    {
        var chunks = BuildHidChunks(outputLength, command, payload);
        if (chunks.Count == 0) return null;
        int chunkGap = chunks.Count > 4 ? 25 : 10;
        for (int c = 0; c < chunks.Count; c++)
        {
            uint sent;
            var request = chunks[c];
            if (!WriteFile(handle, request, (uint)request.Length, out sent, IntPtr.Zero) || sent != request.Length) return null;
            if (c + 1 < chunks.Count) System.Threading.Thread.Sleep(chunkGap);
        }
        var pending = new System.Collections.Generic.List<byte>();
        // Poll early for a ready reply. Multi-packet and peer-forwarded commands get wider windows.
        var timer=System.Diagnostics.Stopwatch.StartNew();
        bool slowQuery=command==0x0066||command==0x0055||command==0x0056||command==0x0057||command==0x0030||
            command==0x0a0c||command==0x3100||command==0x3101||command==0x0e26||command==0x0068||command==0x0062||
            command==0x1101||command==0x1c07||command==0x2c00||command==0x2c83||command==0x0a00||command==0x0a01||command==0x0a09;
        int deadline=command==0xe13&&payload.Length>0&&payload[0]==0?15000:
            command==0x0e13?1600:
            command==0x0e03?2600:
            command==0x0d01?1200:
            command==0x3101?1100:
            command==0x0e06?(payload.Length>4?650:200):
            slowQuery?850:380;
        var reply = new byte[inputLength];
        for(int attempt=0;timer.ElapsedMilliseconds<deadline;attempt++)
        {
            System.Threading.Thread.Sleep(Math.Min(24,6+attempt*3));
            Array.Clear(reply,0,reply.Length);
            reply[0] = 7;
            if (!HidD_GetInputReport(handle, reply, reply.Length) || reply[0] != 7 || reply[2] != 0x80 || reply[1] > reply.Length - 3) continue;
            for (int i = 0; i < reply[1]; i++) pending.Add(reply[i + 3]);
            while (pending.Count >= 6)
            {
                int size = 4 + pending[2] + (pending[3] << 8);
                if (pending[0] != 5 || size < 6 || size > 4096) { pending.RemoveAt(0); continue; }
                if (pending.Count < size) break;
                if (pending[4] == (byte)command && pending[5] == (byte)(command >> 8))
                {
                    var frame = pending.GetRange(0, size);
                    if (matches(frame)) return frame.ToArray();
                }
                pending.RemoveRange(0, size);
            }
        }
        return null;
    }

    [DllImport("cfgmgr32.dll", CharSet=CharSet.Unicode)] static extern uint CM_Get_Device_Interface_List_SizeW(out uint length, ref Guid guid, string device, uint flags);
    [DllImport("cfgmgr32.dll", CharSet=CharSet.Unicode)] static extern uint CM_Get_Device_Interface_ListW(ref Guid guid, string device, [Out] char[] buffer, uint length, uint flags);
    [DllImport("kernel32.dll", CharSet=CharSet.Unicode)] static extern SafeFileHandle CreateFileW(string file, uint access, uint share, IntPtr security, uint creation, uint flags, IntPtr template);
    [DllImport("kernel32.dll")] static extern bool WriteFile(SafeFileHandle handle, byte[] buffer, uint length, out uint count, IntPtr overlapped);
    [DllImport("hid.dll")] [return: MarshalAs(UnmanagedType.U1)] static extern bool HidD_GetPreparsedData(SafeFileHandle handle, out IntPtr data);
    [DllImport("hid.dll")] [return: MarshalAs(UnmanagedType.U1)] static extern bool HidD_FreePreparsedData(IntPtr data);
    [DllImport("hid.dll")] static extern int HidP_GetCaps(IntPtr data, [Out] ushort[] caps);
    [DllImport("hid.dll")] [return: MarshalAs(UnmanagedType.U1)] static extern bool HidD_GetInputReport(SafeFileHandle handle, byte[] report, int length);
}















