using System;
using System.Drawing;
using System.IO;
using System.Threading.Tasks;
using System.Runtime.InteropServices;
using System.Web.Script.Serialization;
using System.Collections.Generic;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;
using Map=System.Collections.Generic.Dictionary<string,object>;

sealed partial class Studio : Form {
    [DllImport("user32")] static extern bool SetProcessDpiAwarenessContext(IntPtr dpi);
    [DllImport("user32")] static extern bool ReleaseCapture();
    [DllImport("user32")] static extern IntPtr SendMessage(IntPtr w,int msg,int hit,int l);
    [DllImport("dwmapi")] static extern int DwmSetWindowAttribute(IntPtr w,int attr,ref int val,int size);
    [DllImport("user32")] static extern bool SetForegroundWindow(IntPtr w);
    [DllImport("user32")] static extern bool ShowWindow(IntPtr w,int n);
    static readonly string Root=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),"AKG N5 Control");
    static readonly JavaScriptSerializer Json=new JavaScriptSerializer();
    static string Settings;
    static bool demo,inspect;
    static string WindowName{get{return "AKG N5 Control 3.2"+(demo?" · Demo":"");}}
    [DllImport("user32",CharSet=CharSet.Unicode)] static extern IntPtr FindWindow(string cls,string title);
    [DllImport("user32")] static extern bool PostMessage(IntPtr w,int id,IntPtr a,IntPtr b);
    protected override void WndProc(ref Message msg){
        if(msg.Msg==0x80a5&&!daily){Restore(false);return;}
        base.WndProc(ref msg);
    }
    static Studio popup;
    static Map prefs=new Map();
    readonly WebView2 web=new WebView2();
    readonly NotifyIcon tray=new NotifyIcon();
    readonly bool daily;
    readonly Map state=new Map();
    bool ready,mini;
    Rectangle saved;
    int dpi;
    public static string Resource(string name) {
        using(var r=new StreamReader(typeof(Studio).Assembly.GetManifestResourceStream(name)))return r.ReadToEnd();
    }
    [STAThread] static void Main(string[] args){
        Directory.CreateDirectory(Root);
        if(Array.IndexOf(args,"--selftest")>=0){OfflineTests.Run();return;}
        inspect=Array.IndexOf(args,"--inspect")>=0;
        demo=inspect||Array.IndexOf(args,"--demo")>=0;
        Settings=Path.Combine(Root,demo?"demo.json":"settings.json");
        try{if(File.Exists(Settings)&&!inspect)prefs=Json.Deserialize<Map>(File.ReadAllText(Settings))??new Map();}catch{}
        bool first;
        using(var instance=new System.Threading.Mutex(true,"Local\\N5Control3"+(demo?"Demo":""),out first)){
            if(!first){
                IntPtr h=FindWindow(null,WindowName);
                if(h!=IntPtr.Zero){PostMessage(h,0x80a5,IntPtr.Zero,IntPtr.Zero);SetForegroundWindow(h);}
                else if(!demo)MessageBox.Show("已有旧版 N5 Control 在运行（会占用单实例锁和 USB 通道）。\n请先在桌面右下角系统托盘右键退出旧版，再打开新版。","AKG N5 Control 3.2");
                return;}
            try{SetProcessDpiAwarenessContext((IntPtr)(-4));}catch{}
            Application.EnableVisualStyles();
            Application.Run(new Studio(false));
        }
    }
    int D(int size){return (int)(size*dpi/96.0);}
    Studio(bool isDaily){
        daily=isDaily;
        Text=daily?"AKG N5 Hybrid":WindowName;
        FormBorderStyle=FormBorderStyle.None;
        BackColor=Color.FromArgb(244,246,250);
        StartPosition=FormStartPosition.Manual;
        using(var g=Graphics.FromHwnd(IntPtr.Zero))dpi=(int)g.DpiX;
        var area=Screen.FromPoint(Cursor.Position).WorkingArea;
        if(daily){
            Size=new Size(D(414),D(465));Location=new Point(area.Right-Width-D(20),area.Bottom-Height-D(16));
            TopMost=true;ShowInTaskbar=false;
        }else{
            Size=new Size(Math.Min(D(1160),area.Width),Math.Min(D(808),area.Height));
            MinimumSize=new Size(Math.Min(area.Width,D(754)),Math.Min(area.Height,D(558)));
            Location=new Point(area.Left+(area.Width-Width)/2,area.Top+(area.Height-Height)/2);
            MaximizedBounds=area;
            tray.Text=Text;tray.Icon=Icon=Icon.ExtractAssociatedIcon(Application.ExecutablePath);
            var menu=tray.ContextMenuStrip=BuildTrayMenu();
            tray.DoubleClick+=(s,e)=>Restore(false);tray.Visible=!inspect;
        }
        web.Dock=DockStyle.Fill;Controls.Add(web);
        resizeTimer.Tick+=(s,e)=>{
            if(!mini||IsDisposed){resizeTimer.Stop();return;}
            int diff=targetMiniH-Height;
            if(Math.Abs(diff)<=2){Height=targetMiniH;resizeTimer.Stop();}
            else Height+=Math.Sign(diff)*Math.Max(2,(int)Math.Ceiling(Math.Abs(diff)*0.32));
        };
        Shown+=Start;
        Activated+=(s,e)=>{if(!daily)OnWindowFocus(true);};
        Deactivate+=(s,e)=>{if(!daily)OnWindowFocus(false);};
        FormClosed+=(s,e)=>{resizeTimer.Dispose();tray.Visible=false;tray.Dispose();if(daily){if(popup==this)popup=null;}else{if(popup!=null&&!popup.IsDisposed)popup.Close();Shutdown();}};
    }
    protected override bool ShowWithoutActivation {get{return daily;}}
    protected override void OnHandleCreated(EventArgs e){
        base.OnHandleCreated(e);try{int corner=2;DwmSetWindowAttribute(Handle,33,ref corner,4);}catch{}
    }
    readonly Timer resizeTimer=new Timer{Interval=14};
    int targetMiniH;
    void SetMiniHeight(int cssPx){
        if(!mini||daily||IsDisposed)return;
        int want=Math.Max(D(250),Math.Min(D(470),D(cssPx)));
        targetMiniH=want;
        if(!resizeTimer.Enabled)resizeTimer.Start();
    }
    static bool IsDarkPref(){object v;return prefs!=null&&prefs.TryGetValue("dark",out v)&&v is bool&&(bool)v;}
    ContextMenuStrip BuildTrayMenu(){
        var m=new ContextMenuStrip{ShowImageMargin=false,ShowCheckMargin=false,AutoSize=true,Padding=new Padding(6,6,6,6),Font=new Font("Microsoft YaHei UI",9.5f)};
        m.Renderer=new TrayMenuRenderer(()=>IsDarkPref());
        m.HandleCreated+=(s,e)=>{try{int c=2;DwmSetWindowAttribute(m.Handle,33,ref c,4);}catch{}};
        m.Opening+=(s,e)=>{
            bool dk=IsDarkPref();
            m.BackColor=dk?Color.FromArgb(30,35,48):Color.White;
            m.ForeColor=dk?Color.FromArgb(241,243,255):Color.FromArgb(23,30,48);
            foreach(ToolStripItem it in m.Items)it.ForeColor=m.ForeColor;
        };
        Func<string,EventHandler,ToolStripMenuItem> add=(txt,act)=>{
            var it=new ToolStripMenuItem(txt,null,act){Padding=new Padding(10,6,18,6),AutoSize=true};
            return it;
        };
        m.Items.Add(add("打开控制中心",(s,e)=>Restore(false)));
        m.Items.Add(add("迷你卡片",(s,e)=>Restore(true)));
        m.Items.Add(new ToolStripSeparator{Margin=new Padding(4,4,4,4)});
        var quit=add("退出 N5 Control",(s,e)=>Close());quit.Tag="danger";
        m.Items.Add(quit);
        return m;
    }
    sealed class TrayMenuRenderer : ToolStripProfessionalRenderer {
        readonly Func<bool> dark;
        public TrayMenuRenderer(Func<bool> isDark){dark=isDark;RoundedEdges=true;}
        protected override void OnRenderToolStripBackground(ToolStripRenderEventArgs e){
            using(var br=new SolidBrush(dark()?Color.FromArgb(30,35,48):Color.White))
                e.Graphics.FillRectangle(br,e.AffectedBounds);
        }
        protected override void OnRenderToolStripBorder(ToolStripRenderEventArgs e){
            using(var pen=new Pen(dark()?Color.FromArgb(52,60,78):Color.FromArgb(228,232,242)))
                e.Graphics.DrawRectangle(pen,0,0,e.AffectedBounds.Width-1,e.AffectedBounds.Height-1);
        }
        protected override void OnRenderMenuItemBackground(ToolStripItemRenderEventArgs e){
            if(!e.Item.Selected)return;
            bool dk=dark(),danger="danger".Equals(e.Item.Tag);
            Color fill=danger?(dk?Color.FromArgb(72,32,38):Color.FromArgb(254,226,226))
                             :(dk?Color.FromArgb(49,54,91):Color.FromArgb(238,240,255));
            var r=new Rectangle(2,1,e.Item.Width-4,e.Item.Height-2);
            e.Graphics.SmoothingMode=System.Drawing.Drawing2D.SmoothingMode.AntiAlias;
            using(var path=RoundRect(r,8))using(var br=new SolidBrush(fill))e.Graphics.FillPath(br,path);
        }
        protected override void OnRenderItemText(ToolStripItemTextRenderEventArgs e){
            bool dk=dark(),danger="danger".Equals(e.Item.Tag);
            if(danger&&e.Item.Selected)e.TextColor=dk?Color.FromArgb(252,165,165):Color.FromArgb(220,38,38);
            else if(e.Item.Selected)e.TextColor=dk?Color.FromArgb(163,170,255):Color.FromArgb(73,89,226);
            else e.TextColor=dk?Color.FromArgb(241,243,255):Color.FromArgb(23,30,48);
            base.OnRenderItemText(e);
        }
        protected override void OnRenderSeparator(ToolStripSeparatorRenderEventArgs e){
            int y=e.Item.Height/2;
            using(var pen=new Pen(dark()?Color.FromArgb(48,55,72):Color.FromArgb(232,235,242)))
                e.Graphics.DrawLine(pen,8,y,e.Item.Width-8,y);
        }
        static System.Drawing.Drawing2D.GraphicsPath RoundRect(Rectangle r,int rad){
            var p=new System.Drawing.Drawing2D.GraphicsPath();int d=rad*2;
            p.AddArc(r.X,r.Y,d,d,180,90);p.AddArc(r.Right-d,r.Y,d,d,270,90);
            p.AddArc(r.Right-d,r.Bottom-d,d,d,0,90);p.AddArc(r.X,r.Bottom-d,d,d,90,90);
            p.CloseFigure();return p;
        }
    }
    void Restore(bool small){
        if(WindowState!=FormWindowState.Normal)WindowState=FormWindowState.Normal;
        if(small!=mini){
            resizeTimer.Stop();
            if(small){saved=Bounds;MinimumSize=Size.Empty;Size=new Size(D(430),D(340));targetMiniH=Height;}
            else {Bounds=saved;MinimumSize=new Size(Math.Min(saved.Width,D(754)),Math.Min(saved.Height,D(558)));}
            mini=small;TopMost=small;Post(new{compact=small});
        }
        Show();Activate();
        ResumeFromTray();
    }
    void HideToTray(){
        Hide();
        ReleaseBluetoothForTray();
    }
    async void Start(object sender,EventArgs args){
        try{
            var env=await CoreWebView2Environment.CreateAsync(null,Path.Combine(Root,"WebView"));
            if(IsDisposed)return;
            await web.EnsureCoreWebView2Async(env);
            if(IsDisposed)return;
            var c=web.CoreWebView2;
            c.Settings.AreDevToolsEnabled=inspect;c.Settings.AreDefaultContextMenusEnabled=false;
            c.Settings.IsZoomControlEnabled=false;c.Settings.AreBrowserAcceleratorKeysEnabled=false;
            c.Settings.IsStatusBarEnabled=false;c.Settings.AreHostObjectsAllowed=false;
            c.NewWindowRequested+=(o,e)=>e.Handled=true;
            c.NavigationStarting+=(o,e)=>{if(e.Uri!="about:blank"&&!e.Uri.StartsWith("data:text/html"))e.Cancel=true;};
            c.WebMessageReceived+=(o,e)=>{try{Receive(Json.Deserialize<string>(e.WebMessageAsJson).Split('|'));}catch(Exception x){Toast(x.Message);}};
            c.NavigateToString(Resource("index.html").Replace("/*CSS*/",Resource("ui.css")).Replace("/*MODEL*/",Resource("model.js")).Replace("/*APP*/",Resource("ui.js")));
        }catch(Exception x){if(!IsDisposed){MessageBox.Show("请检查 Microsoft Edge WebView2 运行库。\n"+x.Message);Close();}}
    }
    void Post(object message){if(!IsDisposed&&ready)web.CoreWebView2.PostWebMessageAsJson(Json.Serialize(message));}
    void Toast(string text){Post(new{toast=text});}
    void SendState(){Post(new{state=state});}
    void Receive(string[] a){
        switch(a[0]){
        case "ready":
            ready=true;Post(new{init=prefs,demo,daily});
            if(daily){
                if(warmed){Hide();Opacity=1;return;}
                SendState();Post(new{pose=new{mask=3,worn=false}});StartAutoClose();return;
            }
            if(demo){Demo();if(inspect)Screens();}else{Init();BeginInvoke(new Action(WarmPopup));}
            break;
        case "error":File.AppendAllText(Path.Combine(Root,"render.log"),a[1]+"\n");break;
        case "drag":case "resize":ReleaseCapture();SendMessage(Handle,0xA1,a[0]=="drag"?2:17,0);break;
        case "min":WindowState=FormWindowState.Minimized;break;
        case "max":if(mini)Restore(false);else WindowState=WindowState==FormWindowState.Maximized?FormWindowState.Normal:FormWindowState.Maximized;break;
        case "compact":Restore(true);break;
        case "miniHeight":if(a.Length>1){int h;if(int.TryParse(a[1],out h))SetMiniHeight(h);}break;
        case "close":if(daily)DismissDaily();else HideToTray();break;
        case "dismiss":if(daily)DismissDaily();break;
        case "preview":Preview(true);break;
        case "openBtSettings":try{System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo("ms-settings:bluetooth"){UseShellExecute=true});}catch(Exception x){Toast(x.Message);}break;
        case "prefs":prefs=Json.Deserialize<Map>(a[1]);if(!inspect)File.WriteAllText(Settings,a[1]);break;
        default:if(!daily){if(demo)Simulate(a);else Command(a);}break;
        }
    }
    bool preview,warmed;
    System.Threading.CancellationTokenSource autoCloseCts;
    void PlaceDaily(){
        var area=Screen.FromPoint(Cursor.Position).WorkingArea;
        Size=new Size(D(414),D(465));
        Location=new Point(area.Right-Width-D(20),area.Bottom-Height-D(16));
    }
    void WarmPopup(){
        if(daily||inspect||popup!=null)return;
        popup=new Studio(true);
        popup.warmed=true;
        popup.Opacity=0;
        popup.Location=new Point(-32000,-32000);
        popup.Show();
    }
    void Preview(bool manual){
        if(popup!=null&&!popup.IsDisposed&&popup.Visible&&!popup.warmed){
            if(!manual&&popup.preview)popup.DismissDaily();
            else return;
        }
        if(popup==null||popup.IsDisposed){
            popup=new Studio(true);
            popup.preview=manual;
            foreach(var p in state)popup.state[p.Key]=p.Value;
            popup.PlaceDaily();
            popup.Show();
            return;
        }
        popup.preview=manual;
        popup.warmed=false;
        popup.state.Clear();
        foreach(var p in state)popup.state[p.Key]=p.Value;
        popup.PlaceDaily();
        popup.Opacity=1;
        popup.Show();
        if(popup.ready){
            popup.Post(new{resetDaily=true,state=popup.state,pose=new{mask=3,worn=false}});
            popup.StartAutoClose();
        }
    }
    void DismissDaily(){
        if(autoCloseCts!=null){autoCloseCts.Cancel();autoCloseCts.Dispose();autoCloseCts=null;}
        if(inspect){Close();return;}
        warmed=true;
        Hide();
    }
    async void StartAutoClose(){
        if(autoCloseCts!=null){autoCloseCts.Cancel();autoCloseCts.Dispose();}
        var cts=autoCloseCts=new System.Threading.CancellationTokenSource();
        var token=cts.Token;
        try{
            if(preview){
                await Task.Delay(1250,token);Post(new{pose=new{mask=0,worn=true}});
                await Task.Delay(3250,token);Post(new{pose=new{mask=3,worn=false}});
                await Task.Delay(2550,token);Post(new{pose="close"});
            }else{
                await Task.Delay(16000,token);if(!IsDisposed&&Visible)DismissDaily();
            }
        }catch(TaskCanceledException){}
    }
    void Demo(){
        foreach(var p in Json.Deserialize<Map>(@"{'online':true,'transport':'USB 适配器','l':81,'r':83,'box':72,'lChg':false,'rChg':false,'lWorn':true,'rWorn':true,'mode':1,'level':5,'volume':42,'endpoint':'扬声器 · AKG N5 Hybrid','spatial':1,'spaceType':1,'talk':0,'talkTime':15,'low':1,'person':0,'hires':0,'adaptive':0,'comp':1,'balance':0,'balanceOn':1,'audio':8,'av':1,'silent':0,'aware':1,'awareLevel':2,'callSound':5,'callVoice':1,'private':0,'volLimit':1,'pause':1,'power':1,'minutes':30,'standby':1,'limit':1,'prompt':1,'source':1,'dongle':true,'fw':'4.9.0','findState':0,'btMac':'4C:87:5D:AA:12:34','btConnected':true,'btLastSeen':'01-01 20:45','btService':'Airoha 私有 SPP','queueMs':2,'ioMs':64,'lastMs':66,'lastReply':'已切换','rssi':-58,'gesture0':769,'gesture1':2}".Replace((char)39,(char)34)))state[p.Key]=p.Value;
        state["peers"]=new object[]{
            new{id="AA:BB:CC:11:22:33",name="Windows PC",on=true,active=true,canDisc=true,isLe=false,needPwd=false},
            new{id="DD:EE:FF:44:55:66",name="OnePlus 13T",on=true,active=false,canDisc=true,isLe=true,needPwd=false}
        };
        state["audioList"]=new object[]{
            new{id="demo-usb",name="扬声器 · AKG N5 Hybrid (2.4 GHz)",active=true},
            new{id="demo-bt",name="耳机 · AKG N5 Hybrid Stereo",active=false}
        };
        SendState();
    }
    void Simulate(string[] a){
        if(a[0]=="route"){Post(new{route=a[1]});state["transport"]=a[1]=="蓝牙"||a[1]=="SPP"?"蓝牙":a[1]=="BLE"?"蓝牙兼容模式":"USB 适配器";state["spp"]=a[1]=="蓝牙"||a[1]=="SPP";state["btService"]=a[1]=="BLE"?"GATT Airoha BLE":"Airoha 私有 SPP";SendState();return;}
        if(a[0]=="pickEndpoint"){state["endpoint"]=a[1]=="demo-bt"?"耳机 · AKG N5 Hybrid Stereo":"扬声器 · AKG N5 Hybrid (2.4 GHz)";state["audioList"]=new object[]{new{id="demo-usb",name="扬声器 · AKG N5 Hybrid (2.4 GHz)",active=a[1]!="demo-bt"},new{id="demo-bt",name="耳机 · AKG N5 Hybrid Stereo",active=a[1]=="demo-bt"}};SendState();return;}
        if(a[0]=="probeRssi"){state["rssi"]=-54;Toast("演示 · LE 信号强度：-54 dBm");SendState();return;}
        if(a[0]=="checkUsb"){state["transport"]="USB 适配器";Toast("演示 · USB 适配器在线");SendState();return;}
        if(a[0]=="set"){
            int v=int.Parse(a[2]);int seq=a.Length>3?int.Parse(a[3]):0;
            state[a[1]]=v;
            if(a[1]!="volume"){state["queueMs"]=1;state["ioMs"]=18;state["lastMs"]=19;state["lastReply"]="演示确认";Post(new{settled=new{key=a[1],ok=true,value=v,seq}});}
        }
        else if(a[0]=="mute")state["muted"]=!state.ContainsKey("muted")||!(bool)state["muted"];
        else if(a[0]!="page")Toast("离线演示，未操作耳机");
        SendState();
    }
    async Task Snap(string name){
        await Task.Delay(530);
        using(var f=File.Create(Path.Combine(Root,name+".png"))){
            var capture=web.CoreWebView2.CapturePreviewAsync(CoreWebView2CapturePreviewImageFormat.Png,f);
            if(await Task.WhenAny(capture,Task.Delay(3000))!=capture)throw new TimeoutException(name);
            await capture;
        }
    }
    async void Screens(){
        try{
            await web.ExecuteScriptAsync("window.addEventListener('error',e=>send('error',e.message));window.stamps=[];requestAnimationFrame(function sample(t){stamps.push(t);if(t-stamps[0]<2600)requestAnimationFrame(sample)})");
            await Task.Delay(3100);await Snap("home");
            File.WriteAllText(Path.Combine(Root,"frames.json"),await web.ExecuteScriptAsync("window.stamps"));
            var size=Size;Size=MinimumSize;await Snap("small");Size=size;
            await web.ExecuteScriptAsync("load({online:false,disconnected:true});if(data.l!=null||data.mode!=null||data.endpoint!=null)send('error','stale state')");SendState();
            for(int i=1;i<=6;i++){await web.ExecuteScriptAsync("go("+i+")");await Snap("page"+i);
                if(i==4)await web.ExecuteScriptAsync("document.querySelector('.tap-tile')?.click()");
                if(i==2)await web.ExecuteScriptAsync("pick(2);document.querySelector('[data-band]').value=3;document.querySelector('[data-band]').dispatchEvent(new Event('input',{bubbles:true}));if(gains[0]!==3)send('error','slider');pick(0)");}
            await web.ExecuteScriptAsync("go(0);handle('theme')");await Snap("night");
            Restore(true);await Task.Delay(350);await Snap("mini");
            await web.ExecuteScriptAsync("change('mode',0)");await Task.Delay(420);await Snap("mini-off");
            await web.ExecuteScriptAsync("change('mode',2)");await Task.Delay(420);await Snap("mini-ambient");
            await web.ExecuteScriptAsync("change('mode',1)");await Task.Delay(300);
            Restore(false);Preview(true);
            await Task.Delay(555);await popup.Snap("popup");
            await Task.Delay(2770);await popup.Snap("pair");
            await Task.Delay(1700);await popup.Snap("return");
            await Task.Delay(2700);if(popup!=null)throw new InvalidOperationException("Preview did not close");
        }catch(Exception x){File.WriteAllText(Path.Combine(Root,"inspect.log"),x.ToString());}
        Close();
    }
}