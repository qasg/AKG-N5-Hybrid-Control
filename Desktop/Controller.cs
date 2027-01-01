using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using System.Diagnostics;
using Map=System.Collections.Generic.Dictionary<string,object>;

sealed partial class Studio {
    readonly SemaphoreSlim gate=new SemaphoreSlim(1,1);
    readonly HashSet<int> loaded=new HashSet<int>();
    readonly Stopwatch clock=Stopwatch.StartNew();
    CasePose pose=new CasePose();
    SerialRace serial,bridgeSpp;
    BleRace ble;
    string route="自动",path="";
    volatile bool exiting;
    bool active,firstScan=true,wasBt,wasUsb,connecting,sessionLocked;
    int page,unanswered,actions;
    long nextPower,lastRing,lastMic,failedAt,nextPose;
    long nextUsbCheck,nextBridgeRetry,nextNoise,nextPageSync,lastInteract;
    volatile int actionsWaiting,noiseVersion,levelVersion,screen,writeGen;
    volatile bool hiddenInTray,btStandby,isForeground;
    readonly object versionLock=new object();
    readonly Dictionary<string,int> keyVersions=new Dictionary<string,int>();
    bool readingPage;
    string preferredAudioId;
    static string Label(string p){return p=="USB"?"USB 适配器":p=="蓝牙 LE"?"蓝牙兼容模式":"蓝牙";}
    internal static string[] Routes(string choice,bool usb,bool bt){
        var result=new List<string>();
        if(choice=="SPP"){if(bt)result.Add("经典蓝牙");return result.ToArray();}
        if(choice=="BLE"){if(bt)result.Add("蓝牙 LE");return result.ToArray();}
        if(usb&&choice!="蓝牙")result.Add("USB");
        if(bt&&choice!="USB"){result.Add("经典蓝牙");result.Add("蓝牙 LE");}
        return result.ToArray();
    }
    internal static bool PreferUsb(string choice,bool activeUsb,bool available,bool plugged,long now,long next){
        return choice=="自动"&&!activeUsb&&available&&(plugged||now>=next);
    }
    int NextKeyVersion(string key){
        lock(versionLock){
            int v;keyVersions.TryGetValue(key,out v);v++;keyVersions[key]=v;return v;
        }
    }
    int CurrentKeyVersion(string key){
        lock(versionLock){int v;keyVersions.TryGetValue(key,out v);return v;}
    }
    void UpdatePose(int[] p,long now,bool opening){
        if(p==null)return;
        int before=pose.docked;bool worn=pose.bothWorn,initial=pose.known==0;
        bool start=opening&&CasePose.openCandidate(p[0],p[1]);
        if(start){pose=new CasePose();pose.beginOpening(p[0],p[1],now);}
        else pose.observe(p[0],p[1],now);
        var liveFlags=new Map();
        if(p[0]>=0){liveFlags["lChg"]=(p[0]&1)!=0;liveFlags["rChg"]=(p[0]&2)!=0;}
        if(p[1]>=0){liveFlags["lWorn"]=(p[1]&1)!=0;liveFlags["rWorn"]=(p[1]&2)!=0;}
        else if(p[0]==3){liveFlags["lWorn"]=false;liveFlags["rWorn"]=false;}
        bool flagsChanged=liveFlags.Any(k=>!state.ContainsKey(k.Key)||!object.Equals(state[k.Key],k.Value));
        if(flagsChanged)Apply(liveFlags);
        if(start||initial&&pose.known!=0||before!=pose.docked||worn!=pose.bothWorn){
            var message=new{pose=new{mask=pose.docked,worn=pose.bothWorn}};
            Post(message);
            if(start&&AutoPopup&&!exiting)Preview(false);
            else if(popup!=null&&popup.Visible&&!popup.warmed&&!popup.preview)popup.Post(message);
        }
    }
    
    string audioId;
    void Shutdown(){
        exiting=true;
        if(demo)return;
        Microsoft.Win32.SystemEvents.SessionSwitch-=LockChanged;
        if(popup!=null)popup.Close();
        if(gate.Wait(300)){
            try{EndSpecialModes();Drop();}catch{}finally{gate.Release();}
        }
    }
    void LockChanged(object o,Microsoft.Win32.SessionSwitchEventArgs e){
        if(e.Reason==Microsoft.Win32.SessionSwitchReason.SessionLock){
            sessionLocked=true;if(popup!=null)popup.Close();
        }else if(e.Reason==Microsoft.Win32.SessionSwitchReason.SessionUnlock)sessionLocked=false;
    }
    void Init(){
        Microsoft.Win32.SystemEvents.SessionSwitch+=LockChanged;
        Post(new{route});
        RefreshAudio();Monitor();
    }
    internal void OnWindowFocus(bool focused){
        isForeground=focused;
        if(focused){
            lastInteract=clock.ElapsedMilliseconds;
            if(btStandby)ResumeFromTray();
        }
    }
    async void ReleaseBluetoothIdle(bool toTray){
        if(toTray)hiddenInTray=true;
        if(demo||exiting)return;
        await gate.WaitAsync();
        try{
            if(exiting||(toTray&&!hiddenInTray)||(!toTray&&isForeground))return;
            if(popup!=null&&popup.Visible&&!popup.warmed&&!popup.preview||lastRing!=0||lastMic!=0)return;
            bool hadBt=serial!=null||ble!=null||bridgeSpp!=null;
            if(hadBt){
                await Task.Run(()=>{
                    if(path!="USB"){Drop();active=false;btStandby=true;}
                    else DropBridge();
                });
                if(!active&&btStandby){
                    state["transport"]="蓝牙空闲已让出（操作时自动回连）";
                    SendState();
                }
            }
        }finally{gate.Release();}
    }
    void ReleaseBluetoothForTray(){ReleaseBluetoothIdle(true);}
    async void ResumeFromTray(){
        hiddenInTray=false;
        lastInteract=clock.ElapsedMilliseconds;
        if(demo||exiting)return;
        if(!active&&!connecting){
            btStandby=false;
            bool usb=await Task.Run(()=>Battery.ReceiverPresent());
            bool bt=await Task.Run(()=>HasBluetooth());
            if(Routes(route,usb,bt).Length>0)await Connect(false,true,usb,bt);
        }else if(active){
            nextNoise=0;nextPageSync=0;
        }
    }
    void DropBridge(){
        var bs=bridgeSpp;bridgeSpp=null;
        if(bs!=null)bs.Dispose();
    }
    void Drop(){
        var s=serial;var b=ble;serial=null;ble=null;path="";
        if(s!=null)s.Dispose();if(b!=null)b.Dispose();DropBridge();
    }
    // Always open-and-close immediately so PC never hogs the single SPP channel from the phone!
    T WithSppBridge<T>(Func<Battery.Device,T> task,bool force=false) where T:class{
        if(serial!=null)return task(new Battery.Device(serial.Exchange));
        if(!HasBluetooth())return null;
        if(!force&&clock.ElapsedMilliseconds<nextBridgeRetry)return null;
        SerialRace temp=null;
        try{
            temp=SerialRace.Open();
            if(temp==null){nextBridgeRetry=clock.ElapsedMilliseconds+10000;return null;}
            return task(new Battery.Device(temp.Exchange));
        }catch{
            nextBridgeRetry=clock.ElapsedMilliseconds+10000;
            return null;
        }finally{
            if(temp!=null)temp.Dispose();
        }
    }
    T Use<T>(Func<Battery.Device,T> task) where T:class{
        if(serial!=null)return task(new Battery.Device(serial.Exchange));
        if(ble!=null)return task(new Battery.Device(ble.Exchange));
        if(path=="USB")return Battery.WithReceiver(task);
        return null;
    }
    void RefreshBtInfo(){
        try{
            var info=BluetoothDevices.FindPairedInfo(false);
            if(info!=null){
                state["btMac"]=info.Mac;
                state["btConnected"]=info.Connected;
                state["btLastSeen"]=info.LastSeen;
                state["btLastUsed"]=info.LastUsed;
            }else{
                state["btMac"]=null;state["btConnected"]=false;state["btLastSeen"]=null;state["btLastUsed"]=null;
            }
            state["btService"]=serial!=null?(serial.ServiceName??"经典蓝牙 SPP"):ble!=null?ble.ServiceInfo:null;
            state["btUuid"]=serial!=null?serial.ServiceUuid:null;
        }catch{state["btConnected"]=false;}
    }
    void RefreshAudio(){
        try{
            bool preferUsb=path=="USB"||!active&&route!="蓝牙"&&route!="SPP"&&route!="BLE";
            Audio dev=null;
            if(!string.IsNullOrEmpty(preferredAudioId))dev=Audio.OpenById(preferredAudioId);
            if(dev==null){preferredAudioId=null;dev=Audio.Find(preferUsb);}
            if(dev!=null){
                using(dev){
                    audioId=dev.Id;
                    state["volume"]=dev.Level;
                    state["muted"]=dev.Muted;state["endpoint"]=dev.Name;
                }
            }else{
                audioId=null;state["volume"]=null;state["muted"]=false;state["endpoint"]=null;
            }
            var all=Audio.ListAll(preferUsb,audioId);
            state["audioList"]=all.Select(x=>new{id=x.Id,name=x.Name,active=x.Active}).ToList();
        }catch{state["volume"]=null;state["endpoint"]=null;}
    }
    void AudioCommand(string[] args){
        try{
            bool preferUsb=path=="USB"||!active&&route!="蓝牙"&&route!="SPP"&&route!="BLE";
            Audio dev=null;
            if(!string.IsNullOrEmpty(audioId))dev=Audio.OpenById(audioId);
            if(dev==null)dev=Audio.Find(preferUsb);
            if(dev==null)throw new InvalidOperationException("未找到可用的 N5 播放设备");
            using(dev){
                if(args[0]=="mute")dev.Muted=!dev.Muted;
                else dev.Level=Math.Max(0,Math.Min(100,int.Parse(args[2])));
            }
        }catch(Exception ex){Toast(ex.Message);}
        RefreshAudio();SendState();
    }
    static Task<BleRace> fallback;
    static BleRace LowEnergy(){
        if(fallback==null||fallback.IsCompleted)fallback=BleRace.Connect(false,true);
        else return null;
        var request=fallback;
        if(Task.WhenAny(request,Task.Delay(2600)).GetAwaiter().GetResult()==request)return request.GetAwaiter().GetResult();
        request.ContinueWith(t=>{if(t.Status==TaskStatus.RanToCompletion)t.Result.Dispose();else GC.KeepAlive(t.Exception);});
        return null;
    }
    static Map Probe(Battery.Device d){
        var v=new Map();return d.Core(v,true)?v:null;
    }
    internal static Map UsbControl(Battery.Device d){
        var n=d.ReadNoise();
        return n==null?null:new Map{{"mode",n.Mode},{"level",n.Level>=1&&n.Level<=7?(object)n.Level:null}};
    }
    bool Detect(string selected,bool usb,bool bt,Map result){
        Drop();
        string problem="未连接 N5，请检查适配器或 Windows 蓝牙";
        foreach(string p in Routes(selected,usb,bt)){
            try{
                path=p;
                if(p=="经典蓝牙"){serial=SerialRace.Open();if(serial==null)continue;}
                if(p=="蓝牙 LE"){ble=LowEnergy();if(ble==null)continue;}
                Map m=p=="USB"&&bt&&selected=="自动"?Use(UsbControl):Use(Probe);
                if(m!=null){
                    foreach(var kv in m)result[kv.Key]=kv.Value;
                    result["transport"]=Label(p);result["spp"]=serial!=null;return true;
                }
                problem=Label(p)+" 未收到有效控制回包";
            }catch(Exception){problem=Label(p)+" 连接失败，请检查 Windows 蓝牙和适配器";}
            Drop();
        }
        Drop();throw new IOException(problem);
    }
    void Apply(Map m){foreach(var v in m)state[v.Key]=v.Value;SendState();}
    void ClearDevice(){
        active=false;pose=new CasePose();state.Clear();RefreshAudio();RefreshBtInfo();state["online"]=false;state["disconnected"]=true;
        loaded.Clear();SendState();state.Remove("disconnected");
    }
    bool AutoPopup{get{return !sessionLocked&&(!prefs.ContainsKey("popup")||Convert.ToInt32(prefs["popup"])==1);}}
    async Task Connect(bool fresh,bool automatic,bool usb,bool bt){
        if(connecting||exiting)return;
        connecting=true;Post(new{busy=true});
        await gate.WaitAsync();
        try{
            if(exiting)return;
            await Task.Run((Action)EndSpecialModes);
            if(active||!automatic)ClearDevice();
            var m=new Map();
            await Task.Run(()=>Detect(route,usb,bt,m));
            if(exiting)return;
            active=true;btStandby=false;state["online"]=true;unanswered=0;
            lastInteract=clock.ElapsedMilliseconds;
            RefreshAudio();RefreshBtInfo();Apply(m);
            long now=clock.ElapsedMilliseconds;
            nextUsbCheck=now+4500;
            nextPower=now+6000;nextPose=now+700;nextNoise=now+1500;nextPageSync=now+5000;
            await Sample(true,fresh,true);
        }catch(OperationCanceledException){}
        catch(Exception ex){
            if(active||!automatic)ClearDevice();
            if(!automatic)Toast(ex.Message);
            failedAt=clock.ElapsedMilliseconds;
        }finally{gate.Release();connecting=false;Post(new{busy=false});}
        if(active)LoadPage(page);
    }
    bool YieldRead(){return actionsWaiting!=0||exiting;}
    async void LoadPage(int selected){
        if(!active||exiting||connecting||readingPage||loaded.Contains(selected)||selected<0||selected>6||actions>0)return;
        readingPage=true;
        await gate.WaitAsync();
        bool restart=false;
        try{
            if(!active||exiting||connecting||page!=selected||loaded.Contains(selected)||actions>0)return;
            Post(new{busy=true});
            var values=await Task.Run(()=>{
                var m=Use(d=>{
                    var res=new Map();
                    d.Background(()=>YieldRead()||screen!=selected).Page(res,selected,serial!=null);
                    return res;
                })??new Map();
                // On USB, silently fill SPP-only or unanswered fields via Classic BT when connected.
                if(path=="USB"&&HasBluetooth()&&!YieldRead()&&screen==selected){
                    bool needGestures=selected==4&&(!m.ContainsKey("gesture0")||m["gesture0"]==null);
                    bool needMissing=m.Any(kv=>kv.Value==null)||(selected==5&&(!m.ContainsKey("peers")||((System.Collections.ICollection)m["peers"]).Count==0));
                    if(needGestures||needMissing){
                        WithSppBridge(bd=>{
                            var bm=new Map();
                            bd.Background(()=>YieldRead()||screen!=selected).Page(bm,selected,true);
                            foreach(var kv in bm){
                                if(kv.Value==null)continue;
                                if(!m.ContainsKey(kv.Key)||m[kv.Key]==null||
                                    (kv.Key=="peers"&&m[kv.Key] is System.Collections.ICollection&&((System.Collections.ICollection)m[kv.Key]).Count==0))
                                    m[kv.Key]=kv.Value;
                            }
                            return "ok";
                        });
                    }
                }
                return m;
            });
            if(values!=null){Apply(values);loaded.Add(selected);}
        }catch(OperationCanceledException){restart=true;}
        catch(Exception ex){Toast(ex.Message);}
        finally{
            gate.Release();readingPage=false;Post(new{busy=false});
            if((restart||page!=selected)&&!exiting)LoadPage(page);
        }
    }
    void EndSpecialModes(){
        if(active&&lastRing!=0)Use(d=>d.Extra(new Map(),new[]{"ring","-1"},serial!=null));
        if(active&&lastMic!=0)Use(d=>d.Extra(new Map(),new[]{"stopMic"},serial!=null));
        lastRing=lastMic=0;
    }
    async void Command(string[] a){
        if(exiting)return;
        lastInteract=clock.ElapsedMilliseconds;
        try{
            string op=a[0];
            if(op=="page"){screen=page=int.Parse(a[1]);if(btStandby)ResumeFromTray();else LoadPage(page);return;}
            if(op=="pickEndpoint"){preferredAudioId=a.Length>1?a[1]:null;RefreshAudio();SendState();return;}
            if(op=="probeRssi"){
                Toast("正在扫描 N5 蓝牙 LE 信号…");
                int? rssi=await BleRace.ProbeRssi(1400);
                if(rssi.HasValue){state["rssi"]=rssi.Value;SendState();Toast("LE 信号强度："+rssi.Value+" dBm");}
                else Toast("未检测到 N5 蓝牙 LE 广播（耳机可能未在广播）");
                return;
            }
            if(op=="checkUsb"){
                if(connecting||actions>0){Toast("请稍后重试");return;}
                bool usbPresent=await Task.Run(()=>Battery.ReceiverPresent());
                if(!usbPresent){Toast("未检测到 2.4 GHz USB 适配器");return;}
                if(path=="USB"){Toast("当前已通过 USB 适配器连接");return;}
                bool ok=await PromoteUsb();
                if(ok){Toast("已验证并切换到 USB 适配器");LoadPage(page);}
                else Toast("USB 适配器未返回有效控制应答");
                return;
            }
            if(op=="refresh"||op=="route"){
                if(connecting||actions>0||lastRing!=0||lastMic!=0){Post(new{route});Toast("请稍后重试");return;}
                if(op=="route"){
                    if(a[1]!="USB"&&a[1]!="蓝牙"&&a[1]!="自动"&&a[1]!="SPP"&&a[1]!="BLE")return;
                    route=a[1];Post(new{route});
                }
                bool usb=await Task.Run(()=>Battery.ReceiverPresent());
                bool bt=await Task.Run(()=>HasBluetooth());
                await Connect(false,false,usb,bt);return;
            }
            if(op=="mute"||op=="set"&&a[1]=="volume"){AudioCommand(a);return;}
            string setKey=op=="set"&&a.Length>1?a[1]:null;
            int setSeq=op=="set"&&a.Length>3?int.Parse(a[3]):0;
            if(!active&&btStandby&&!connecting){
                btStandby=false;
                bool usb=await Task.Run(()=>Battery.ReceiverPresent());
                bool bt=await Task.Run(()=>HasBluetooth());
                if(Routes(route,usb,bt).Length>0)await Connect(false,true,usb,bt);
            }
            if(!active){
                Toast("请先连接耳机");
                if(setKey!=null)Post(new{settled=new{key=setKey,ok=false,seq=setSeq}});
                SendState();return;
            }
            bool mode=setKey=="mode",level=setKey=="level",isSet=op=="set";
            bool stop=op=="ring"&&a[1]=="-1"||op=="stopMic";
            if((lastRing!=0||lastMic!=0)&&!stop){
                Toast("请先结束当前查找或麦克风测试");
                if(setKey!=null)Post(new{settled=new{key=setKey,ok=false,seq=setSeq}});
                SendState();return;
            }
            if(mode){noiseVersion++;levelVersion++;}
            if(level)levelVersion++;
            writeGen++;
            int keyVer=isSet?NextKeyVersion(setKey):0;
            long requested=clock.ElapsedMilliseconds;
            int version=mode?noiseVersion:levelVersion;
            Func<bool> obsolete=()=>exiting||mode&&version!=noiseVersion||level&&version!=levelVersion||isSet&&keyVer!=CurrentKeyVersion(setKey);
            bool settledOk=false;
            object settledVal=null;
            bool postedSettle=false;
            actions++;actionsWaiting++;
            await gate.WaitAsync();
            long ioStart=clock.ElapsedMilliseconds;
            try{
                if(!active||obsolete()||!stop&&(lastRing!=0||lastMic!=0)){SendState();return;}
                Post(new{busy=true});var m=new Map();
                if(op=="eq")Toast("正在计算并发送均衡器系数…");
                if(op=="fit")Toast("正在检测，请保持安静…");
                if(op=="ring"&&a[1]!="-1")lastRing=clock.ElapsedMilliseconds+10000;
                if(op=="mic")lastMic=clock.ElapsedMilliseconds+15000;
                bool needsSpp=op=="eq"||setKey=="gesture0"||setKey=="gesture1";
                bool viaBridge=false;
                var msg=await Task.Run(()=>{
                    if(needsSpp&&serial==null&&path=="USB"){
                        string usbErr=null;
                        try{
                            // Try chunked USB HID first (supports gestures 0x0A00/0x0D01 and EQ 0x0E03 directly).
                            string direct=Use(d=>op=="set"?d.Write(m,setKey,int.Parse(a[2]),false,obsolete):d.Extra(m,a,false));
                            if(direct!=null)return direct;
                        }catch(InvalidOperationException ex){
                            usbErr=ex.Message;
                            // Don't retry on SPP for Hi-Res interlock or wear/range validation errors.
                            if(usbErr.Contains("Hi-Res")||usbErr.Contains("范围"))throw;
                        }
                        if(HasBluetooth()){
                            string bridged=WithSppBridge(bd=>op=="set"?bd.Write(m,setKey,int.Parse(a[2]),true,obsolete):bd.Extra(m,a,true),true);
                            if(bridged!=null){viaBridge=true;return bridged;}
                        }
                        throw new InvalidOperationException(usbErr??"USB 适配器未获耳机确认，且未连接蓝牙");
                    }
                    if(needsSpp&&serial==null){
                        throw new InvalidOperationException("当前低功耗蓝牙通道不支持此操作，请切换到 USB 适配器或经典蓝牙 SPP");
                    }
                    return Use(d=>op=="set"?d.Write(m,setKey,int.Parse(a[2]),serial!=null,obsolete):d.Extra(m,a,serial!=null));
                });
                if(msg==null)throw new IOException("接收器已断开");
                if(viaBridge&&msg!="")msg+="（经蓝牙协同）";
                if(op=="ring"&&a[1]=="-1")lastRing=0;
                if(op=="stopMic")lastMic=0;
                if(!obsolete()){
                    long nowMs=clock.ElapsedMilliseconds;
                    if(isSet){
                        m["queueMs"]=ioStart-requested;
                        m["ioMs"]=nowMs-ioStart;
                        m["lastMs"]=nowMs-requested;
                        m["lastReply"]=msg;
                        settledOk=msg!="耳机未确认更改，已保留最近读数"&&msg!="未确认，请刷新"&&msg!="回读未确认，请刷新"&&!msg.StartsWith("当前无法")&&!msg.StartsWith("高清音频更改未获");
                        if(m.ContainsKey(setKey))settledVal=m[setKey];
                        if(settledVal==null&&settledOk)settledVal=int.Parse(a[2]);
                    }
                    if(mode||level){
                        if(!m.ContainsKey("mode")){nextPower=0;unanswered=1;}
                        if(mode&&page<=1&&a[2]=="1")loaded.Remove(page);
                    }
                    nextNoise=nowMs+3000;
                    nextPageSync=nowMs+6500;
                    Apply(m);
                    if(msg!=""&&!(isSet&&settledOk&&(msg=="已更新"||msg=="已切换"||msg=="强度已更新")))Toast(msg);
                    if(isSet){Post(new{settled=new{key=setKey,ok=settledOk,value=settledVal,seq=setSeq}});postedSettle=true;}
                }
            }catch(Exception err){
                if(op=="ring"&&err.Message.StartsWith("请摘下"))lastRing=0;
                if(isSet&&!obsolete()){
                    long nowMs=clock.ElapsedMilliseconds;
                    state["queueMs"]=ioStart-requested;
                    state["ioMs"]=nowMs-ioStart;
                    state["lastMs"]=nowMs-requested;
                    state["lastReply"]=err.Message;
                    object prevVal=state.ContainsKey(setKey)?state[setKey]:null;
                    Post(new{settled=new{key=setKey,ok=false,value=prevVal,seq=setSeq}});postedSettle=true;
                }
                throw;
            }
            finally{
                actions--;actionsWaiting--;gate.Release();
                if(isSet&&!postedSettle&&!obsolete()){
                    object prevVal=state.ContainsKey(setKey)?state[setKey]:null;
                    Post(new{settled=new{key=setKey,ok=false,value=prevVal,seq=setSeq}});
                }
                Post(new{busy=actions>0});
                if(actions==0)LoadPage(page);
            }
        }catch(Exception ex){if(active){nextPower=0;unanswered=1;}Toast(ex.Message);SendState();}
    }
    static bool HasBluetooth(){
        try{return BluetoothDevices.FindPairedAddress(true)!=0;}catch{return false;}
    }
    async Task<bool> Sample(bool power,bool opening,bool initial=false,bool quickNoise=false,bool syncPage=false,bool wantPose=true){
        int startGen=writeGen;
        var scan=new Map();
        bool live=popup!=null&&popup.Visible&&!popup.warmed&&!popup.preview;
        bool samplePose=wantPose&&(live||opening||initial||Visible&&page==0);
        bool needPower=initial&&!state.ContainsKey("l");
        bool checkControl=path=="USB"&&route=="自动"&&wasBt;
        int curPage=screen;
        var result=await Task.Run(()=>Use(device=>{
            var d=device.Background(YieldRead);
            if(initial){if(needPower)d.Power(scan);}
            else if(power&&checkControl){
                var control=UsbControl(d);
                if(control==null)return null;
                foreach(var item in control)scan[item.Key]=item.Value;
                d.Power(scan);
            }
            else if(power&&!d.Core(scan))return null;
            else if(quickNoise){
                var n=d.ReadNoise();
                if(n==null)return null;
                scan["mode"]=n.Mode;
                scan["level"]=n.Level>=1&&n.Level<=7?(object)n.Level:null;
            }
            if(syncPage&&curPage!=2&&!YieldRead()){
                d.Page(scan,curPage,serial!=null);
            }
            if(samplePose&&!YieldRead()){
                int[] p=d.Pose();
                if(!power&&!quickNoise&&p[0]<0&&d.ReadNoise()==null)return null;
                scan["pose"]=p;
            }
            return scan;
        }));
        long now=clock.ElapsedMilliseconds;
        if(power)nextPower=now+(live?2600:6200);
        if(power||quickNoise)nextNoise=now+1500;
        if(syncPage)nextPageSync=now+5500;
        if(samplePose)nextPose=now+(live?340:1550);
        if(result==null)return false;
        if(startGen!=writeGen)return true;
        var poseData=scan.ContainsKey("pose")?(int[])scan["pose"]:null;scan.Remove("pose");
        bool changed=scan.Any(k=>!state.ContainsKey(k.Key)||!object.Equals(state[k.Key],k.Value));
        if(changed){Apply(scan);if(live&&popup!=null)popup.Post(new{state=scan});}
        UpdatePose(poseData,now,opening);
        return true;
    }
    async Task<bool> PromoteUsb(){
        // Validate USB before retiring a working Bluetooth connection.
        var m=await Task.Run(()=>Battery.WithReceiver(UsbControl));
        nextUsbCheck=clock.ElapsedMilliseconds+4500;
        if(m==null||YieldRead()||connecting||route!="自动")return false;
        await Task.Run((Action)Drop);
        path="USB";unanswered=0;loaded.Clear();pose=new CasePose();
        state.Clear();RefreshAudio();RefreshBtInfo();
        m["transport"]=Label(path);m["spp"]=false;m["online"]=true;m["disconnected"]=true;
        Apply(m);state.Remove("disconnected");nextPower=nextPose=0;
        return true;
    }
    async void Monitor(){
        while(!exiting){
            try{
                long now=clock.ElapsedMilliseconds;
                if(active&&actions==0&&lastRing!=0&&now>lastRing){lastRing=now+4000;Command(new[]{"ring","-1"});}
                if(active&&actions==0&&lastRing==0&&state.ContainsKey("findState")&&Convert.ToInt32(state["findState"])!=0){state["findState"]=0;SendState();}
                if(active&&actions==0&&lastMic!=0&&now>lastMic){lastMic=now+4000;Command(new[]{"stopMic"});}
                if(!connecting&&actions==0&&lastRing==0&&lastMic==0){
                    bool usb=await Task.Run(()=>Battery.ReceiverPresent());
                    bool bt=await Task.Run(()=>HasBluetooth());
                    if(exiting)return;
                    if(!connecting&&actions==0&&gate.Wait(0)){
                        bool refresh=false,opening=false,promoted=false,ignoreUsb=false;
                        bool first=firstScan;
                        try{
                            now=clock.ElapsedMilliseconds;
                            bool live=popup!=null&&popup.Visible&&!popup.warmed&&!popup.preview;
                            bool newBt=!first&&bt&&!wasBt,newUsb=!first&&usb&&!wasUsb;
                            bool btStateChanged=!first&&bt!=wasBt;
                            firstScan=false;wasUsb=usb;wasBt=bt;
                            if(btStateChanged){
                                RefreshBtInfo();
                                if(!bt)DropBridge();
                                else if(active&&path=="USB"){loaded.Remove(4);loaded.Remove(5);}
                                SendState();
                            }
                            opening=(newBt&&route!="USB"&&path!="USB")||(newUsb&&route!="蓝牙");
                            bool lost=active&&((serial!=null&&!bt)||(ble!=null&&!bt&&route!="BLE")||(path=="USB"&&!usb));
                            if(active&&!lost&&PreferUsb(route,path=="USB",usb,newUsb,now,nextUsbCheck)){
                                promoted=await PromoteUsb();
                                if(!promoted&&newUsb)opening=false;
                            }
                            bool shown=Visible&&WindowState!=System.Windows.Forms.FormWindowState.Minimized;
                            if(active&&path!="USB"&&!live&&lastRing==0&&lastMic==0&&(!shown||(!isForeground&&now-lastInteract>12000))){
                                await Task.Run(()=>{Drop();active=false;btStandby=true;});
                                state["transport"]="蓝牙空闲已让出（操作时自动回连）";
                                SendState();
                                continue;
                            }
                            bool doPower=opening||now>=nextPower;
                            bool doNoise=shown&&now>=nextNoise;
                            bool doPage=shown&&!opening&&now>=nextPageSync&&loaded.Contains(page);
                            bool doPose=(shown&&page==0||live)&&now>=nextPose;
                            if(!lost&&active&&(doPower||doNoise||doPage||doPose)){
                                bool ok=false;
                                try{ok=await Sample(doPower,opening,promoted,doNoise&&!doPower,doPage,doPose||opening||promoted||live);}
                                catch(OperationCanceledException){throw;}
                                catch(Exception){unanswered=1;}
                                if(ok)unanswered=0;
                                else{
                                    nextPower=0;
                                    if(++unanswered>=2){lost=true;ignoreUsb=path=="USB";}
                                }
                            }
                            if(lost){
                                CloseCase(now);ClearDevice();await Task.Run((Action)Drop);
                                failedAt=clock.ElapsedMilliseconds;
                            }
                            bool allowUsbWatch=usb&&!ignoreUsb&&route!="蓝牙"&&route!="SPP"&&route!="BLE"&&(AutoPopup||!hiddenInTray);
                            long retryGap=allowUsbWatch?900:3000;
                            if(!active&&!btStandby&&(!hiddenInTray||opening||allowUsbWatch)&&Routes(route,usb&&!ignoreUsb,bt).Length>0&&
                                (first||lost||opening||now-failedAt>retryGap)){
                                refresh=true;opening=!first&&!lost;
                            }
                            if(shown){
                                object prev,muted,name;state.TryGetValue("volume",out prev);state.TryGetValue("muted",out muted);state.TryGetValue("endpoint",out name);
                                RefreshAudio();if(!object.Equals(prev,state["volume"])||!object.Equals(muted,state["muted"])||!object.Equals(name,state["endpoint"]))SendState();
                            }
                        }finally{gate.Release();}
                        if(refresh)await Connect(opening,true,usb&&!ignoreUsb,bt);
                        if(promoted)LoadPage(page);
                    }
                }
            }catch(OperationCanceledException){}
            catch(Exception ex){if(!exiting&&active){Toast(ex.Message);CloseCase(clock.ElapsedMilliseconds);ClearDevice();failedAt=clock.ElapsedMilliseconds;}}
            bool isVis=Visible&&WindowState!=System.Windows.Forms.FormWindowState.Minimized;
            bool watchingUsb=!active&&wasUsb&&AutoPopup&&route!="蓝牙"&&route!="SPP"&&route!="BLE";
            await Task.Delay(popup!=null&&popup.Visible&&!popup.warmed&&!popup.preview?390:unanswered!=0?400:watchingUsb?600:isVis?750:1300);
        }
    }
    void CloseCase(long now){
        if(pose.canDismiss(now)){
            Post(new{pose="close"});
            if(popup!=null&&popup.Visible&&!popup.warmed&&!popup.preview)popup.Post(new{pose="close"});
        }
    }
}