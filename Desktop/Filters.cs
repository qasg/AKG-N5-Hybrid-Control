using System;
using System.Runtime.InteropServices;
using System.IO;
using System.IO.Compression;
using System.Collections.Generic;
using System.Linq;

// Run the same arm64 PEQ generator used by N5EqProfiles in an isolated
// in-memory CPU. Only the bundled image and fixed math / buffer calls are used.
sealed class Filters : IDisposable {
 const string U="unicorn.dll";
 [DllImport(U)] static extern int uc_open(int arch,int mode,out IntPtr engine);
 [DllImport(U)] static extern int uc_close(IntPtr e);
 [DllImport(U)] static extern int uc_mem_map(IntPtr e,ulong addr,ulong size,int prot);
 [DllImport(U)] static extern int uc_mem_read(IntPtr e,ulong addr,[Out]byte[] data,ulong n);
 [DllImport(U)] static extern int uc_mem_write(IntPtr e,ulong addr,byte[] data,ulong n);
 [DllImport(U)] static extern int uc_reg_read(IntPtr e,int reg,out long val);
 [DllImport(U)] static extern int uc_reg_write(IntPtr e,int reg,ref long val);
 [DllImport(U)] static extern int uc_emu_start(IntPtr e,ulong pc,ulong end,ulong timeout,ulong count);
 [DllImport(U)] static extern int uc_emu_stop(IntPtr e);
 delegate void Function(IntPtr engine,ulong pc,uint size,IntPtr arg);
 [DllImport(U)] static extern int uc_hook_add(IntPtr e,out IntPtr hh,int type,Function callback,IntPtr user,ulong first,ulong last);
 readonly Dictionary<ulong,string> api=new Dictionary<ulong,string>();
 readonly Function callback;
 IntPtr cpu;int heap;Exception failure;
 static void Ok(int ret){if(ret!=0)throw new InvalidDataException("PEQ 运算错误 "+ret);}
 long Read(int reg){long v;Ok(uc_reg_read(cpu,reg,out v));return v;}
 void Set(int reg,long n){Ok(uc_reg_write(cpu,reg,ref n));}
 byte[] Block(long addr,int n){if(n<0||n>0x400000)throw new InvalidDataException();var b=new byte[n];Ok(uc_mem_read(cpu,(ulong)addr,b,(ulong)n));return b;}
 void Put(long addr,byte[] b){Ok(uc_mem_write(cpu,(ulong)addr,b,(ulong)b.Length));}
 Filters(){
    callback=External;
    using(var stream=typeof(Studio).Assembly.GetManifestResourceStream("filters.dat"))
    using(var r=new BinaryReader(new GZipStream(stream,CompressionMode.Decompress))){
        byte[] code=r.ReadBytes(0xec000);
        int count=r.ReadInt32();
        for(int i=0;i<count;i++)api.Add(r.ReadUInt32(),r.ReadString());
        Ok(uc_open(2,0,out cpu));
        try{
            Ok(uc_mem_map(cpu,0,0x3000000,7));Put(0,code);
            foreach(var p in api.Keys)Put((long)p,new byte[]{192,3,95,214});
            Set(262,0x2180000);
            IntPtr hook;Ok(uc_hook_add(cpu,out hook,4,callback,IntPtr.Zero,0x2000000,0x2100000));
        }catch{Dispose();throw;}
    }
 }
 public void Dispose(){if(cpu!=IntPtr.Zero)uc_close(cpu);cpu=IntPtr.Zero;GC.KeepAlive(callback);}
 void External(IntPtr engine,ulong pc,uint size,IntPtr arg){
    try{
        string op=api[pc];
        if(op=="__android_log_print"||op=="free")return;
        long x=Read(199),y=Read(200);int z=(int)Read(201);
        double a=BitConverter.Int64BitsToDouble(Read(40)),b=BitConverter.Int64BitsToDouble(Read(41)),v;
        switch(op){
          case "memcpy":case "__memcpy_chk":case "memmove":Put(x,Block(y,z));return;
          case "memset":case "__memset_chk":Put(x,Enumerable.Repeat((byte)y,z).ToArray());return;
          case "malloc":case "calloc":
            int n=checked((int)(op=="malloc"?x:x*y));Set(199,heap);Put(heap,new byte[n]);heap+=(n+15)&~15;return;
          case "sincos":Put(x,BitConverter.GetBytes(Math.Sin(a)));Put(y,BitConverter.GetBytes(Math.Cos(a)));return;
          case "atan2":v=Math.Atan2(a,b);break;
          case "hypot":v=Math.Sqrt(a*a+b*b);break;
          case "log10":v=Math.Log10(a);break;
          case "log":v=Math.Log(a);break;
          case "exp":v=Math.Exp(a);break;
          case "pow":v=Math.Pow(a,b);break;
          case "sqrt":v=Math.Sqrt(a);break;
          case "qsort":
            if(z!=16||y>10)throw new InvalidDataException();
            var items=Enumerable.Range(0,(int)y).Select(i=>Block(x+i*16,16)).ToList();
            long comparator=Read(202);
            for(int i=1;i<items.Count;i++){
                for(int j=i;j>0;j--){
                    var l=items[j-1];var r=items[j];
                    int d=comparator==0x69670?(int)(BitConverter.ToDouble(r,8)-BitConverter.ToDouble(l,8)):BitConverter.ToInt32(l,0)-BitConverter.ToInt32(r,0);
                    if(d<=0)break;items[j-1]=r;items[j]=l;
                }
            }
            Put(x,items.SelectMany(i=>i).ToArray());return;
          default:throw new InvalidDataException("未知 PEQ 调用 "+op);
        }
        Set(40,BitConverter.DoubleToInt64Bits(v));
    }catch(Exception ex){failure=ex;uc_emu_stop(engine);}
 }
 long Run(ulong entry,int[] args,params double[] values){
    Set(199,0);if(args!=null)for(int i=0;i<args.Length;i++)Set(200+i,args[i]);
    for(int i=0;i<values.Length;i++)Set(40+i,BitConverter.DoubleToInt64Bits(values[i]));
    Set(2,0x2100000);Set(4,0x2fff000);
    Ok(uc_emu_start(cpu,entry,0x2100000,6000000,0));
    if(failure!=null)throw failure;
    if(Read(260)!=0x2100000)throw new TimeoutException("PEQ 计算超时");
    return Read(199);
 }
 public static byte[] Stock(int i){return Convert.FromBase64String(Studio.Resource("profiles.dat").Split('\n')[i]);}
 public static byte[] Generate(int[] gain){
    if(gain.Length!=10||gain.Any(g=>g< -12||g>12))throw new InvalidDataException();
    int[] rates={32000,44100,48000,16000,8000,88200,96000},freq={32,64,125,250,500,1000,2000,4000,8000,16000};
    var data=Stock(0);
    using(var f=new Filters()){
        int offset=5;
        for(int i=0;i<4;i++){
            int rate=rates[BitConverter.ToUInt16(data,offset)],count=BitConverter.ToUInt16(data,offset+2);
            offset+=4;f.heap=0x2200000;
            f.Run(0x68438,new[]{10,0,0,1},rate);
            for(int j=0;j<10;j++)f.Run(0x693b0,new[]{j},freq[j],gain[j]*0.5,freq[j]);
            if(f.Run(0x69bdc,null)!=0||f.Run(0x6b4c8,null,-gain.Sum(x=>Math.Max(0,x))*0.5)!=0||f.Run(0x6bfd0,null)!=count)
                throw new InvalidDataException("均衡器系数不匹配");
            f.Block(f.Run(0x6c01c,null),count*2).CopyTo(data,offset);offset+=count*2;
        }
        if(offset!=data.Length)throw new InvalidDataException();
    }
    return data;
 }
}