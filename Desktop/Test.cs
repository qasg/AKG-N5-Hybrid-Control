using System;
using System.Linq;
using System.IO;
using System.Collections.Generic;
static class OfflineTests {
    static void Check(bool v){if(!v)throw new InvalidDataException("test failed");}
    public static void Run(){
        try{
            Check(Studio.Routes("自动",true,true).SequenceEqual(new[]{"USB","经典蓝牙","蓝牙 LE"}));
            Check(Studio.Routes("自动",false,true).First()=="经典蓝牙");
            Check(Studio.Routes("自动",true,false).SequenceEqual(new[]{"USB"}));
            Check(Studio.Routes("蓝牙",true,true).First()=="经典蓝牙");
            Check(Studio.Routes("SPP",true,true).SequenceEqual(new[]{"经典蓝牙"}));
            Check(Studio.Routes("BLE",true,true).SequenceEqual(new[]{"蓝牙 LE"}));
            Check(Studio.Routes("USB",false,true).Length==0);
            Check(Studio.Routes("SPP",true,false).Length==0);
            var peers=Battery.Device.ParsePeers(new byte[]{5,91,20,0,0x66,0,0,1,0x33,0x22,0x11,0xCC,0xBB,0xAA,4,(byte)'T',(byte)'e',(byte)'s',(byte)'t',1,1,1,0,0});
            Check(peers.Count==1);
            var p0=peers[0];
            Check((bool)p0.GetType().GetProperty("on").GetValue(p0,null)&&(bool)p0.GetType().GetProperty("active").GetValue(p0,null));
            var junkName=Battery.Device.DecodePeerName(new byte[]{(byte)'O',(byte)'P',0,0xB3,0xFE,0x99,0},0,7,"AA:BB:CC:11:22:33");
            Check(junkName=="OP");
            // Verify multi-report USB HID chunking and 16-bit length encoding for EQ (845B) and gestures (58B)
            var eqPay=Filters.Stock(1);
            var chunks=Battery.BuildHidChunks(62,0x0e03,eqPay);
            Check(chunks.Count==15&&chunks[0][0]==6&&chunks[0][1]==59&&chunks[0][2]==0x80);
            var rebuilt=new List<byte>();
            foreach(var c in chunks){Check(c.Length==62);rebuilt.AddRange(c.Skip(3).Take(c[1]));}
            Check(rebuilt.SequenceEqual(SerialRace.Packet(0x0e03,eqPay)));
            var gChunks=Battery.BuildHidChunks(62,0x0a01,new byte[58]);
            Check(gChunks.Count==2&&gChunks[0][1]==59&&gChunks[1][1]==5);
            var mockFind=new Battery.Device((cmd,bytes,match)=>{
                Check(cmd==0x2c00);
                var r=new List<byte>{5,91,4,0,0,0x2c,0,1};
                return match(r)?r.ToArray():null;
            });
            Check(mockFind.ReadFindMeState()==1);
            Check(Studio.PreferUsb("自动",false,true,false,5000,4500));
            Check(!Studio.PreferUsb("自动",true,true,true,0,0));
            Check(!Studio.PreferUsb("蓝牙",false,true,true,0,0));
            Check(Audio.Rank("AKG N5 USB",true)>Audio.Rank("AKG N5",true));
            Check(Audio.Rank("AKG N5 USB",false)<Audio.Rank("AKG N5",false));
            int reads=0,sets=0;
            var mock=new Battery.Device((cmd,bytes,match)=>{
                if(cmd==0xe06){sets++;return null;} // missing ACK with a valid readback
                Check(cmd==0x901);reads++;
                var reply=new List<byte>{5,91,8,0,1,9,5,0,0,10,3,0};
                return match(reply)?reply.ToArray():null;
            });
            var state=new Dictionary<string,object>();
            Check(Studio.UsbControl(new Battery.Device((cmd,bytes,match)=>{Check(cmd==0x901);return null;}))==null);
            Check(mock.Core(state,true)&&reads==1);
            Check(mock.Write(state,"mode",2,false)=="已切换"&&sets==1&&reads==2);
            Check(mock.Write(state,"mode",1,false,()=>true)==""&&sets==1);
            bool yielded=false;
            try{mock.Background(()=>true).Page(state,0,false);}catch(OperationCanceledException){yielded=true;}
            Check(yielded&&reads==2);
            var test=new CasePose();test.beginOpening(1,0,100);
            test.observe(1,0,1000);test.observe(-1,-1,1200);
            Check(test.docked==3&&test.canDismiss(1700));
            for(int t=0;t<3;t++)test.observe(1,3,2000+t*600);
            Check(test.docked==0&&test.bothWorn&&!test.canDismiss(3700));
            // Normal desktop polling gap (~3.2s) and brief wear timeout must NOT drop bothWorn.
            test.observe(0,3,6400);Check(test.bothWorn&&test.docked==0);
            test.observe(0,-1,9500);Check(test.bothWorn&&test.docked==0);
            test.observe(3,-1,9800);test.observe(0,0,10100);Check(test.docked==3);
            Check(!CasePose.openCandidate(1,3)&&!CasePose.openCandidate(0,0));
            var frames=new List<byte>{19,5,93,5,0,9,0,0};
            Check(SerialRace.Parse(frames,9,f=>true)==null);frames.AddRange(new byte[]{0,1});
            Check(SerialRace.Parse(frames,9,f=>f.Count==9)[8]==1);
            int writes=0;
            var dev=new Battery.Device((cmd,bytes,tester)=>{
                if(cmd==0x2c01)writes++;
                var r=new List<byte>{5,93,5,0,(byte)cmd,(byte)(cmd>>8),0,0,0};
                if(cmd==0xcd4){r[1]=91;r[7]=1;}
                if(cmd==9||cmd==12||cmd==0xcd6){r[7]=bytes[0];r[8]=(byte)(cmd==0xcd6?60+bytes[0]:bytes[0]==0?1:0);}
                return tester(r)?r.ToArray():null;
            });
            var m=new Dictionary<string,object>();
            dev.Power(m);Check((int)m["l"]==61&&(int)m["r"]==60);
            Check(dev.Pose().SequenceEqual(new[]{2,2}));
            try{dev.Extra(m,new[]{"ring","0"},false);}catch(InvalidOperationException){}
            Check(writes==0);
            for(int i=0;i<7;i++)Check(Filters.Stock(i).Length==(i==6?125:845));
            var packet=SerialRace.Packet(0xe03,Filters.Stock(1));Check(packet.Length==851&&packet[3]==3);
            var eq=Filters.Generate(new[]{-4,-2,-2,-1,0,0,0,0,0,0});
            Check(eq.Length==845);
            File.WriteAllBytes("peq-test.bin",eq);
            File.WriteAllText("offline.txt","PASS: USB chunking (16-bit len + 845B EQ + 58B gesture), USB priority, Bluetooth fallback order, SPP/BLE direct routes, peer NUL-term + flags, FindMe 0x2C00, read cancellation, missing ACK, superseded mode, pose stability, masks, role map, frame parsing, wear interlock, presets and custom PEQ.");
        }catch(Exception ex){File.WriteAllText("offline.txt",ex.ToString());Environment.ExitCode=1;}
    }
}