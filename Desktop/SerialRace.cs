using System;
using System.IO;
using System.Linq;
using System.Collections.Generic;
using System.Runtime.InteropServices;
using System.Diagnostics;
using System.Threading.Tasks;

// WinSock SOCKADDR_BTH is packed with byte alignment. Only target the bonded N5.
sealed class SerialRace : IDisposable {
    const string Lib="ws2_32.dll";
    [DllImport(Lib)] static extern IntPtr socket(int family,int type,int protocol);
    [DllImport(Lib)] static extern int connect(IntPtr s,byte[] address,int length);
    [DllImport(Lib)] static extern int send(IntPtr s,byte[] data,int length,int flags);
    [DllImport(Lib)] static extern int recv(IntPtr s,byte[] data,int length,int flags);
    [DllImport(Lib)] static extern int setsockopt(IntPtr s,int level,int opt,ref int value,int length);
    [DllImport(Lib)] static extern int closesocket(IntPtr s);
    [DllImport(Lib)] static extern int WSAGetLastError();
    IntPtr handle=new IntPtr(-1);
    readonly List<byte> pending=new List<byte>();
    public string ServiceUuid { get; private set; }
    public string ServiceName { get; private set; }
    static string DescribeService(string id){
        if(id=="00000000-0000-0000-0099-aabbccddeeff")return "Airoha 私有 SPP";
        if(id=="5052494d-2dab-0341-6972-6f6861424c45")return "Airoha 兼容 SPP";
        if(id=="00001101-0000-1000-8000-00805f9b34fb")return "标准串口 SPP";
        return id??"未知";
    }
    static string preferred;
    static Task<SerialRace> pendingOpen;
    public static SerialRace Open(){
        if(pendingOpen!=null&&!pendingOpen.IsCompleted)return null;
        var attempt=pendingOpen=Task.Run(()=>OpenSocket());
        if(Task.WhenAny(attempt,Task.Delay(2400)).GetAwaiter().GetResult()==attempt)
            return attempt.GetAwaiter().GetResult();
        attempt.ContinueWith(t=>{
            if(t.Status==TaskStatus.RanToCompletion){if(t.Result!=null)t.Result.Dispose();}
            else GC.KeepAlive(t.Exception);
        });
        return null;
    }
    static SerialRace OpenSocket(){
        ulong address=BluetoothDevices.FindPairedAddress(true);
        if(address==0)return null;
        // Initialize WinSock through the framework before opening an RFCOMM stream.
        using(var startup=new System.Net.Sockets.Socket(System.Net.Sockets.AddressFamily.InterNetwork,System.Net.Sockets.SocketType.Stream,System.Net.Sockets.ProtocolType.Tcp)){}
        foreach(string service in new[]{"00000000-0000-0000-0099-aabbccddeeff","5052494d-2dab-0341-6972-6f6861424c45","00001101-0000-1000-8000-00805f9b34fb"}.OrderByDescending(id=>id==preferred)){
            var a=new byte[30];a[0]=32;BitConverter.GetBytes(address).CopyTo(a,2);new Guid(service).ToByteArray().CopyTo(a,10);
            var s=socket(32,1,3);if(s.ToInt64()==-1)return null;
            int timeout=2000;
            if(setsockopt(s,65535,0x1005,ref timeout,4)==0&&connect(s,a,a.Length)==0){preferred=service;return new SerialRace{handle=s,ServiceUuid=service,ServiceName=DescribeService(service)};}
            closesocket(s);
        }
        return null;
    }
    public static byte[] Packet(int cmd,byte[] bytes){
        int n=bytes.Length+2;
        return new byte[]{5,90,(byte)n,(byte)(n>>8),(byte)cmd,(byte)(cmd>>8)}.Concat(bytes).ToArray();
    }
    internal static byte[] Parse(List<byte> data,int cmd,Predicate<List<byte>> match){
        while(data.Count>=6){
            int n=data[2]+256*data[3]+4;
            if(data[0]!=5||n<6||n>4096){data.RemoveAt(0);continue;}
            if(data.Count<n)break;
            var msg=data.GetRange(0,n);data.RemoveRange(0,n);
            if(msg[4]+256*msg[5]==cmd&&match(msg))return msg.ToArray();
        }
        return null;
    }
    public byte[] Exchange(ushort cmd,byte[] bytes,Predicate<List<byte>> match){
        var packet=Packet(cmd,bytes);
        if(send(handle,packet,packet.Length,0)!=packet.Length)throw new IOException("经典蓝牙发送失败");
        var b=new byte[4096];var timer=Stopwatch.StartNew();
        int timeout=cmd==0xe13&&bytes[0]==0?15000:cmd==0xe03?2100:950;
        while(timer.ElapsedMilliseconds<timeout){
            int ms=Math.Max(1,timeout-(int)timer.ElapsedMilliseconds);
            if(setsockopt(handle,65535,0x1006,ref ms,4)!=0)throw new IOException("无法配置蓝牙超时");
            int n=recv(handle,b,b.Length,0);
            if(n<0&&WSAGetLastError()==10060){pending.Clear();return null;}
            if(n<=0)throw new IOException("经典蓝牙已断开");
            pending.AddRange(b.Take(n));var reply=Parse(pending,cmd,match);if(reply!=null)return reply;
        }
        return null;
    }
    public void Dispose(){if(handle.ToInt64()!=-1){closesocket(handle);handle=new IntPtr(-1);}}
}