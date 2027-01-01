using System;
using System.IO;
using System.Linq;
using System.Text;
using System.Collections.Generic;
using System.Threading;
using Map=System.Collections.Generic.Dictionary<string,object>;

static partial class Battery {
 public sealed partial class Device {
    readonly static string[] Feature={"low","spatial","talk","pause","volLimit","balanceOn","prompt","silent","aware","person","av","callSound","callVoice","private","","audio","power","standby","limit"};
    static readonly int[] Get={0x58,0x13,0x60,0x2c83,0x51,0x37,0x901,0x68,0x2c83,0x62,0x1101,0x2c83,0x2c83,0x32,0,0x2c83,0x2c83,0xa00,0x14};
    static readonly int[] Set={0x59,0x12,0x61,0x2c82,0x50,0x36,0x900,0x69,0x2c82,0x63,0x1101,0x2c82,0x2c82,0x33,0,0x2c82,0x2c82,0xa01,0x15};
    static readonly int[][] Av={new[]{197,46,280,400},new[]{256,60,280,400},new[]{256,70,50,81}};
    static byte[] Bytes(params int[] a){return a.Select(x=>(byte)x).ToArray();}
    byte[] Q(int cmd,int type,int min,params int[] p){
        return send((ushort)cmd,Bytes(p),r=>r.Count>=min&&(type==0||r[1]==type));
    }
    byte[] Sub(int id,int length){
        return send(0x2c83,Bytes(id,0),r=>r.Count>=length&&r[1]==91&&r[6]==0&&r[7]==id&&r[8]==0);
    }
    static void Need(bool ok,string msg="耳机未确认操作"){if(!ok)throw new InvalidOperationException(msg);}
    static void Bounds(int value,int min,int max){Need(value>=min&&value<=max,"数值超出范围");}
    int? channel;
    int Channel(){
        if(channel.HasValue)return channel.Value;
        var r=Q(0xcd4,91,8);
        if(r==null||r[6]!=0||r[7]>1)return -1;
        channel=r[7];return channel.Value;
    }
    public int Mask(int cmd,int channel){
        if(channel<0)return -1;
        int mask=0;
        for(int i=0;i<2;i++){
            var r=send((ushort)cmd,Bytes(i),x=>x.Count>=9&&x[1]==93&&x[6]==0&&x[7]==i&&x[8]<2);
            if(r==null)return -1;mask|=r[8]<<(channel^i);
        }
        return mask;
    }
    public int[] Pose(){
        int ch=Channel(),c=Mask(9,ch);return new[]{c,c==3||c<0?-1:Mask(12,ch)};
    }
    public void Power(Map m){
        int ch=Channel();
        m["l"]=ch>=0?ReadRole((byte)ch):null;m["r"]=ch>=0?ReadRole((byte)(1-ch)):null;
        byte[] b=Q(11,93,8);m["box"]=b!=null&&b[6]==0&&b[7]<=100?(object)b[7]:null;
    }
    void Anc(Map m){
        byte[] r=Q(0xe26,91,9,0,13,0,0);
        if(r==null||r[6]!=0||r[7]!=13)return;
        if(r[8]<=2)m["adaptive"]=r[8]==1?1:0;
        if(r.Length>14&&r[14]<=1)m["comp"]=1-r[14];
    }
    public bool Core(Map m,bool probe=false){
        var n=ReadNoise();
        m["mode"]=n==null?null:(object)n.Mode;m["level"]=n!=null&&n.Level>=1&&n.Level<=7?(object)n.Level:null;
        if(probe&&n!=null)return true;
        Power(m);
        return n!=null||m["l"]!=null||m["r"]!=null;
    }
    byte[] FeatureState(int f){
        if(f<6)return ReadToggle(f);
        byte[] r;
        switch(f){
        case 6:
            r=Q(0x901,91,10,1,0);
            if(r==null||r[6]!=1||r[7]!=0||r[8]!=0||r[9]>1)return null;
            var idx=Sub(9,10);return Bytes(r[9]==0?0:idx!=null&&idx[9]==255?2:1);
        case 7:
            r=Q(0x68,91,17);return r!=null&&r[6]==0&&r[7]<2?r.Skip(7).Take(10).ToArray():null;
        case 8:
            r=Sub(7,10);var level=Sub(6,11);return r!=null&&r[9]<2&&level!=null&&level[10]==0&&level[9]<=3?Bytes(r[9],level[9]):null;
        case 9:
            r=Q(0x62,91,11);return r!=null&&r[6]==0&&r[7]<2&&r[8]==0?r.Skip(7).Take(4).ToArray():null;
        case 10:
            r=Q(0x1101,91,21,169,0);if(r==null||r[7]!=0)return null;
            int a=Array.FindIndex(Av,x=>x[0]==BitConverter.ToUInt16(r,9)&&x[1]==BitConverter.ToUInt16(r,11)&&x[2]==BitConverter.ToInt32(r,13)&&x[3]==BitConverter.ToInt32(r,17));
            return a<0?null:Bytes(a);
        case 11:case 12:case 15:
            int pos=f==11?10:f==12?9:11;r=Sub(19,pos+1);return r==null?null:Bytes(r[pos]);
        case 16:r=Sub(1,13);return r!=null&&r[9]<2?Bytes(r[9],r[11],r[12]):null;
        case 17:r=Q(0xa00,91,9,24,245,2,0);return r!=null&&r[8]<2&&BitConverter.ToUInt16(r,6)>0?Bytes(r[8]):null;
        default:r=Q(Get[f],91,8);return r!=null&&r[6]==0&&r[7]<2?Bytes(r[7]):null;
        }
    }
    static readonly Dictionary<string,int> Parameters=new Dictionary<string,int>{{"spaceType",1},{"talkTime",2},{"balance",5},{"awareLevel",8},{"minutes",16}};
    public int ReadFindMeState(){
        var r=Q(0x2c00,91,8);
        return r!=null&&r[6]==0?r[7]:-1;
    }
    static void AddState(Map m,int f,byte[] s){
        m[Feature[f]]=s==null?null:(object)(int)s[0];
        if(f==7&&s!=null&&s.Length>=9){
            m["silentAlarm"]=s[2]!=0||s[3]!=0?1:0;
            m["silentDelay"]=BitConverter.ToUInt16(s,4);
            m["silentDur"]=BitConverter.ToUInt16(s,6);
        }
        foreach(var k in Parameters)if(k.Value==f)m[k.Key]=s==null?null:(object)(f==16?Math.Max(1,(BitConverter.ToUInt16(s,1)+30)/60):s[1]-(f==5?100:0));
    }
    public void Page(Map m,int page,bool spp){
        if(page==0||page==1||page==2)m["hires"]=GetHighResolution();
        if(page==0||page==1)Anc(m);
        if(page==1||page==6)SourceOnly(m);
        int[][] groups={new[]{1,2},new[]{1,2,0,5,9,10,15,7},new int[0],new[]{4,8,11,12,13},new int[0],new int[0],new[]{3,6,16,17,18}};
        foreach(int f in groups[page])AddState(m,f,FeatureState(f));
        if(page==4){
            int ch=Channel();if(ch>=0)for(int i=0;i<2;i++){int v=ReadGesture(i!=ch);m["gesture"+i]=v<0?null:(object)v;}
        }
        if(page==5)Sources(m);
        if(page==6){
            m["fw"]=GetFirmware();
            var r=Q(0xa0c,91,17,3,243,232,3);m["sn"]=r!=null&&r[15]+16<=r.Length?Encoding.ASCII.GetString(r,16,r[15]).TrimEnd('\0'):null;
            var h=Q(0x3100,91,8,4);
            int handleId=(h!=null&&h[6]==0)?(h.Length>=9?h[8]:h[7]):0;
            r=Q(0x3101,93,12,handleId,5);
            if(r!=null&&r[7]==5&&r[8]==0){
                int end=11;while(end<r.Length&&r[end]!=0)end++;
                string ver=Encoding.ASCII.GetString(r,11,end-11).Trim();
                if(ver.Length>0)m["dfw"]=ver;
            }
        }
    }
    public string Write(Map m,string key,int value,bool spp,Func<bool> obsolete=null){
        if(key=="mode"||key=="level")return ChangeNoise(key=="mode",value,m,obsolete??(()=>false));
        if(key=="adaptive"||key=="comp"){
            Bounds(value,0,1);
            Need(GetMode()==1,"请先开启降噪模式");
            byte[] ack=key=="adaptive"
                ?Q(0xe06,91,8,value==1?new[]{0,10,1,5,1,0,1,1,0,2,8,0,0,0,0}:new[]{0,10,1,0})
                :Q(0xe13,0,6,5,1-value);
            bool ancOk=WaitFor(()=>{
                if(obsolete!=null&&obsolete())return true;
                Anc(m);
                return m.ContainsKey(key)&&Convert.ToInt32(m[key])==value;
            },key=="adaptive"?14:12);
            var n=ReadNoise();if(n!=null){m["mode"]=n.Mode;m["level"]=n.Level>=1&&n.Level<=7?(object)n.Level:null;}
            if(!ancOk&&ack!=null&&ack.Length>=7&&ack[6]==0){m[key]=value;ancOk=true;}
            return ancOk?"已更新":"未确认，请刷新";
        }
        if(key=="hires"){Bounds(value,0,1);var status=SetHighResolution(value==1);m[key]=GetHighResolution();return status;}
        if(key=="source"){Bounds(value,0,2);Q(0x54,0,6,value);Thread.Sleep(400);Sources(m);Need(m.ContainsKey(key)&&Convert.ToInt32(m[key])==value,"音源切换未确认，请刷新");return "音源已切换";}
        if(key=="gesture0"||key=="gesture1"){
            int ch=Channel();Need(ch>=0,"未确认左右耳");bool peer=ch!=key[7]-'0';
            Need(ReadGesture(peer)>=0,"当前手势配置无法识别");WriteGesture(peer,value);
            int g=ReadGesture(peer);Need(g==value);m[key]=g;return "手势已更新";
        }
        int f;bool param=Parameters.TryGetValue(key,out f);
        if(!param)f=Array.IndexOf(Feature,key);
        Need(f>=0&&f!=14);
        if(f==0||f==1||f==9)Need(GetHighResolution()==0,"请确认 Hi-Res 已关闭");
        var s=FeatureState(f);Need(s!=null,"无法确认当前状态，请刷新");
        if(param){
            if(f==1||f==8)Bounds(value,1,3);
            if(f==2)Need(value==5||value==15||value==20);
            if(f==5)Bounds(value,-16,16);
            if(f==16)Bounds(value,1,240);
            s[0]=1;s[1]=(byte)(value+(f==5?100:0));
        }else{
            Bounds(value,f==11?4:f==15?8:0,f==6||f==10?2:f==11?7:f==12?3:f==15?9:1);s[0]=(byte)value;
        }
        byte[] p=s;
        switch(f){
        case 3:p=Bytes(2,0,value);break;
        case 6:if(value!=0)Q(0x2c82,91,9,9,0,value==2?255:0);p=Bytes(1,0,value==0?0:1);break;
        case 7:s[1]=s[0];break;
        case 8:
            Q(0x2c82,91,9,7,0,s[0]);
            if(s[0]==1)Q(0x2c82,91,9,6,0,s[1]==0?2:s[1],0);
            p=null;break;
        case 10:var av=Av[value];p=Bytes(168,0,av[0],av[0]>>8,av[1],av[1]>>8).Concat(BitConverter.GetBytes(av[2])).Concat(BitConverter.GetBytes(av[3])).ToArray();break;
        case 11:case 12:case 15:p=Bytes(19,0,value);break;
        case 16:int seconds=param?value*60:BitConverter.ToUInt16(s,1);if(seconds==0)seconds=1800;p=Bytes(1,0,s[0],0,seconds,seconds>>8);break;
        case 17:p=Bytes(24,245,value,0);break;
        }
        if(p!=null)send((ushort)Set[f],p,r=>r.Count>=7&&r[1]==91);
        if(f==17)Gesture(true,0xa01,p,7);
        bool ok=WaitFor(()=>{AddState(m,f,FeatureState(f));return m[key]!=null&&Convert.ToInt32(m[key])==value;},9);
        return ok?"已更新":"回读未确认，请刷新";
    }
    internal static string DecodePeerName(byte[] r,int pos,int len,string id){
        int actual=0;
        while(actual<len&&r[pos+actual]!=0)actual++;
        if(actual>0){
            try{
                string s=new UTF8Encoding(false,true).GetString(r,pos,actual);
                s=new string(s.Where(c=>!char.IsControl(c)).ToArray()).Trim();
                if(s.Length>0)return s;
            }catch(DecoderFallbackException){
                try{
                    string gbk=Encoding.GetEncoding(936).GetString(r,pos,actual);
                    gbk=new string(gbk.Where(c=>!char.IsControl(c)).ToArray()).Trim();
                    if(gbk.Length>0&&!gbk.Contains('\uFFFD'))return gbk;
                }catch{}
            }
            string fallback=new string(Encoding.UTF8.GetString(r,pos,actual).Where(c=>!char.IsControl(c)&&c!='\uFFFD').ToArray()).Trim();
            if(fallback.Length>0)return fallback;
        }
        return "蓝牙设备 "+id.Substring(Math.Max(0,id.Length-5));
    }
    internal static List<object> ParsePeers(byte[] r){
        var peers=new List<object>();
        if(r==null||r.Length<8||r[6]!=0)return peers;
        int pos=8;
        for(int i=0;i<r[7]&&pos+7<=r.Length;i++){
            string id=BitConverter.ToString(r.Skip(pos).Take(6).Reverse().ToArray()).Replace('-',':');
            int len=r[pos+6];pos+=7;if(pos+len+5>r.Length)break;
            string name=DecodePeerName(r,pos,len,id);pos+=len;
            peers.Add(new{id,name,on=r[pos]==1||r[pos+1]==1,active=r[pos+1]==1,canDisc=r[pos+2]==1,isLe=r[pos+3]==1,needPwd=r[pos+4]==1});pos+=5;
        }
        return peers;
    }
    void SourceOnly(Map m){
        var s=Q(0x55,91,8);
        if(s!=null&&s[6]==0){
            m["source"]=s[7];if(s.Length>=10){m["dongle"]=s[9]==1;m["aux"]=s[8]==1;}
        }
    }
    void Sources(Map m){
        SourceOnly(m);
        m["peers"]=ParsePeers(Q(0x66,91,8));
    }
    public string Extra(Map m,string[] a,bool spp){
        byte[] r;
        switch(a[0]){
        case "eq":
            Need(GetHighResolution()==0,"请先关闭 Hi-Res 模式");
            int id=int.Parse(a[1]);int[] values=a[2].Split(',').Select(int.Parse).ToArray();
            Need(values.Length==10&&values.All(v=>v>=-12&&v<=12)&&id>=0);
            var payload=a[3]=="1"?Filters.Generate(values):Filters.Stock(id);
            var ack=send(0x0e03,payload,b=>b.Count>=7&&b[1]==91);
            Need(ack!=null&&ack[6]==0,"均衡器未获耳机确认");m["eq"]=a[4];return "已应用 "+a[4];
        case "silent":
            int start=int.Parse(a[1]),duration=int.Parse(a[2]),alarm=int.Parse(a[3]);Bounds(start,0,1440);Bounds(duration,1,1440);Bounds(alarm,0,1);
            r=Q(0x69,91,7,1,1,alarm,alarm,start,start>>8,duration,duration>>8,0,0);
            Need(r!=null&&r[6]==0);m["silent"]=1;return "静噪已设置";
        case "ring":
            int target=int.Parse(a[1]);Bounds(target,-1,1);
            if(target==-1){
                var first=Q(0x2c01,0,6,0,0,0);var last=Q(0x2c01,0,6,0,0,1);
                Need(first!=null&&last!=null,"停止未确认，请立即将耳机放回仓内");
                m["findState"]=0;
                return "已发送停止指令";
            }
            int w=Mask(12,Channel());Need(w==0,"请摘下两只耳机，佩戴状态未确认时不播放");
            Need(Q(0x2c01,0,6,1,1,target)!=null);
            m["findState"]=1;
            return "已发送提示音指令";
        case "fit":
            int ch=Channel();Need(ch>=0,"无法确认左右耳");Need(Mask(12,ch)==3,"请先戴好双耳");
            r=Q(0xe13,93,21,0,1);Need(r!=null&&r[7]==0,"检测未完成，请调整耳塞后重试");
            Func<int,string> result=x=>x<=1?"贴合良好":x==2?"请调整耳塞":"未完成";
            return "左耳 "+result(r[19+ch])+"   右耳 "+result(r[20-ch]);
        case "mic":case "stopMic":
            r=Q(0x38,91,7,a[0]=="mic"?1:0);Need(r!=null&&r[6]==0);return a[0]=="mic"?"麦克风测试中":"麦克风测试已结束";
        case "connect":case "forget":
            var bytes=a[1].Split(':').Reverse().Select(x=>Convert.ToByte(x,16)).ToArray();Need(bytes.Length==6);
            r=send((ushort)(a[0]=="connect"?0x56:0x57),bytes,b=>b.Count>=7&&b[6]==0);Need(r!=null);Thread.Sleep(450);Sources(m);return "已收到耳机应答";
        case "pairBt":case "dongle":
            r=a[0]=="pairBt"?Q(0x1101,0,6,2,0):Q(0x30,0,6);
            Need(r!=null);return "已请求配对，请检查连接状态";
        default:throw new InvalidOperationException("未知操作");
        }
    }
    static int[] Actions(int v){
        switch(v){
        case 0:return new[]{0};
        case 2:return new[]{0x010053,0x010055,0x02005a,0x03005b,0x040020,0x010023,0x040023};
        case 3:return new[]{0x01000a,0x02000b,0x040020,0x010023,0x040023};
        default:
            int i=Array.IndexOf(new[]{0x301,0x501,0x601,0x701},v);Need(i>=0);
            return new[]{0x01f026+i,0x02f006,0x040020,0x010023,0x040023,0x030090};
        }
    }
    byte[] Gesture(bool peer,int cmd,byte[] p,int min){
        Predicate<List<byte>> valid=b=>b.Count>=min&&(b[1]==91||b[1]==93)&&b[4]+b[5]*256==cmd;
        if(!peer)return send((ushort)cmd,p,valid);
        var q=Bytes(5,6).Concat(SerialRace.Packet(cmd,p)).ToArray();
        var r=send(0xd01,q,b=>b.Count>=8+min&&b[1]==93&&b[6]==5&&b[7]==6);
        if(r==null)return null;
        var msg=r.Skip(8).ToList();return valid(msg)?msg.ToArray():null;
    }
    int ReadGesture(bool peer){
        var b=Gesture(peer,0xa00,Bytes(214,242,100,0),8);
        if(b==null||BitConverter.ToUInt16(b,6)!=b.Length-8||b.Length%8!=0)return -1;
        List<int> codes=new List<int>();
        for(int i=8;i<b.Length;i+=8){
            if(b[i+1]!=126||BitConverter.ToInt32(b,i+4)!=0)return -1;
            codes.Add((b[i]<<16)+BitConverter.ToUInt16(b,i+2));
        }
        codes.Sort();foreach(int v in new[]{0,2,3,769,1281,1537,1793})if(codes.SequenceEqual(Actions(v).OrderBy(x=>x)))return v;
        return -1;
    }
    void WriteGesture(bool peer,int v){
        var p=new List<byte>{214,242};
        foreach(int a in Actions(v))p.AddRange(Bytes(a>>16,126,a,a>>8,0,0,0,0));
        var w=Gesture(peer,0xa01,p.ToArray(),7);Need(w!=null&&w[6]==0);
        var r=Gesture(peer,0xa09,Bytes(214,242),7);Need(r!=null&&r[6]==0);
    }
 }
}