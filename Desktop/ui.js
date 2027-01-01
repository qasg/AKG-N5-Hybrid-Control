'use strict';
const $=s=>document.querySelector(s),$$=s=>document.querySelectorAll(s),bridge=window.chrome?.webview;
const send=(op,...args)=>bridge?.postMessage([op,...args].join('|'));
const icons={
 home:'M3 4h7v7H3zM14 4h7v7h-7zM3 15h7v6H3zM14 15h7v6h-7z',
 wave:'M3 10v4m4-8v12m5-15v18m5-14v10m4-7v4',
 eq:'M4 4v7m0 4v5m8-16v2m0 4v10m8-16v9m0 4v3M1 11h6v4H1zM9 6h6v4H9zM17 13h6v4h-6z',
 phone:'M7 3H4Q2 3 3 8Q5 18 16 21Q21 22 21 19V16L16 14L14 16Q10 14 8 10L10 8Z M14 3Q20 4 21 10M14 7Q17 7 17 10',
 hand:'M8 13V5a1.6 1.6 0 013.2 0v6-8a1.6 1.6 0 013.2 0v8-6a1.6 1.6 0 013.2 0v7-4a1.6 1.6 0 013.2 0v6q0 8-8 8-3 0-6-4l-4-6q0-3 3-1Z',
 settings:'M9 3h6l1 3 3 1 2 4-2 2v3l-3 3-3 0-2 2-4-2-1-3-3-2v-4l3-2 1-3z M16 12a4 4 0 11-8 0 4 4 0 118 0',
 card:'M3 4h18v16H3z M12 12h6v5h-6z',moon:'M19 16A9 9 0 018 4a9 9 0 1011 12Z',
 sun:'M17 12a5 5 0 11-10 0 5 5 0 1110 0M12 1v2m0 18v2M1 12h2m18 0h2M4 4l1 1m14 14 1 1m0-16-1 1M5 19l-1 1',
 bt:'M5 6l13 11-6 5V2l6 5L5 18',usb:'M8 3h8v6H8zM6 9h12v8a2 2 0 01-2 2h-3v3h-2v-3H8a2 2 0 01-2-2z',
 refresh:'M20 5v6h-6M20 11A8 8 0 104 14M5 16a8 8 0 0014 0',min:'M5 12h14',max:'M5 5h14v14H5z',close:'M5 5l14 14M5 19L19 5',
 down:'M6 9l6 6 6-6',box:'M3 12q0-6 6-6h6q6 0 6 6t-6 6H9q-6 0-6-6M3 11h18m-10 3h2',
 play:'M8 4v16l12-8Z',anc:'M3 11v-1a9 9 0 0118 0v5M3 11h4v8H5q-2 0-2-2zM21 11h-4v8h2q2 0 2-2zM10 9l4 7M10 16l4-7',
 off:'M12 2v9 M7 5a9 9 0 1010 0',ambient:'M4 7q-4 5 0 10M20 7q4 5 0 10M7 9q-2 3 0 6M17 9q2 3 0 6M12 9v6',
 chat:'M12 3Q2 3 2 11q0 5 5 7l-1 4 6-3q10 0 10-8T12 3 M8 11h.1m3.9 0h.1m3.9 0h.1',
 loud:'M3 9h4l5-5v16l-5-5H3zM16 8q4 4 0 8M19 5q7 7 0 14',mute:'M3 9h4l5-5v16l-5-5H3zM16 9l6 6m0-6-6 6',
 space:'M12 3a9 9 0 110 18 9 9 0 010-18M12 3q-9 9 0 18 9-9 0-18M3 12h18',find:'M10 3a7 7 0 110 14 7 7 0 010-14m5 12 6 6',
 link:'M9 14l6-6m-5 0 3-3a4 4 0 016 6l-3 3m-2 2-3 3a4 4 0 01-6-6l3-3',
 info:'M12 3a9 9 0 110 18 9 9 0 010-18M12 11v6m0-10v.5'
};
const icon=(n,s=19)=>'<svg aria-hidden="true" width="'+s+'" height="'+s+'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"><path d="'+icons[n]+'"/></svg>';
const titles=['设备概览','声音设置','均衡器','通话设置','触控手势','连接管理','设备设置'],glyph=['home','wave','eq','phone','hand','link','settings'];
const esc=x=>String(x??'').replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;').replaceAll('"','&quot;');
const label=(x,t='')=>'<div>'+esc(x)+(t?'<div class="sub">'+esc(t)+'</div>':'')+'</div>';

let data={},page=0,scene,compact=false,daily=false,demo=false,busy=false,linkMode='自动',dark=false,store={},pose=null;
let opt={},hold={},optSeq=0,renderedKey='',volTimer=null,lastVolSend=0,draggingRange=false,refreshOnRelease=false,lastMiniH=0;
const val=k=>{
 if(k in opt)return opt[k].val;
 const h=hold[k];
 if(h&&Date.now()<h.until)return h.val;
 return data[k];
};
const isSync=k=>!!opt[k]?.sync;

function clearOpt(k){if(opt[k]?.timer)clearTimeout(opt[k].timer);delete opt[k]}
function clearAllOpt(){Object.keys(opt).forEach(clearOpt);hold={}}
function startOpt(k,v,prev){
 clearOpt(k);delete hold[k];
 const seq=++optSeq;
 const entry={val:v,prev,seq,sync:false,timer:null};
 entry.timer=setTimeout(()=>{
  if(opt[k]&&opt[k].seq===seq){opt[k].sync=true;patchUI()}
 },900);
 opt[k]=entry;
 return seq;
}
function settleOpt(s){
 if(!s||typeof s!=='object')return;
 const k=s.key,e=opt[k];
 if(!e||s.seq&&e.seq!==s.seq)return;
 clearOpt(k);
 if(s.ok){
  const confirmed=s.value!=null?s.value:e.val;
  data[k]=confirmed;
  hold[k]={val:confirmed,until:Date.now()+2400};
 }else{
  if(s.value!=null)data[k]=s.value;
  else if(e.prev!=null)data[k]=e.prev;
 }
 patchUI();
}

const routeName=r=>({'自动':'自动 · 适配器优先','USB':'USB 适配器','蓝牙':'蓝牙（自动）','SPP':'经典蓝牙 SPP','BLE':'低功耗 BLE'})[r]||r;
const btn=(cmd,name,cls='secondary',off=false)=>'<button class="'+cls+'" data-x="'+cmd+'" '+(off?'disabled':'')+'>'+name+'</button>';
const card=(i,t,html,wide=false)=>'<section class="card '+(wide?'wide':'')+'"><h3>'+icon(i)+t+'</h3>'+html+'</section>';
const row=(a,b,c)=>'<div class="row">'+label(a,c)+b+'</div>';
const rowHtml=(html,b,c,txtKey='')=>'<div class="row"><div>'+html+(c?'<div class="sub"'+(txtKey?' data-txt="'+txtKey+'"':'')+'>'+esc(c)+'</div>':'')+'</div>'+b+'</div>';
const swBtn=(k,title,block=false)=>{
 const v=val(k),off=block||v==null;
 return '<button aria-label="'+title+'" role="switch" data-sw="'+k+'" aria-checked="'+(v==1)+'" class="switch'+(isSync(k)?' syncing':'')+'" '+(off?'disabled':'')+'></button>';
};
const sw=(k,title,hint='',block=false)=>'<div class="row" data-row="'+k+'"><div>'+esc(title)+'<div class="sub" data-hint="'+k+'">'+esc(hint)+'</div></div>'+swBtn(k,title,block)+'</div>';
const choices=(k,items,vals,block=false,inline=false)=>{
 const cur=val(k);
 return '<div class="segments'+(inline?' inline':'')+'" data-seg="'+k+'"><i class="seg-pill" aria-hidden="true"></i>'+items.map((n,i)=>'<button data-seg-val="'+vals[i]+'" data-x="set:'+k+':'+vals[i]+'" class="'+(cur===vals[i]?'chosen':'')+'" '+(block||cur==null?'disabled':'')+'>'+n+'</button>').join('')+'</div>';
};
const sel=(k,items,vals)=>{
 const cur=val(k);
 return '<select data-key="'+k+'" '+(cur==null?'disabled':'')+'>'+(!vals.includes(cur)?'<option value="" selected disabled>未读取</option>':'')+items.map((v,i)=>'<option value="'+vals[i]+'" '+(vals[i]===cur?'selected':'')+'>'+v+'</option>').join('')+'</select>';
};
function range(k,t,min,max,unit='',off=false){
 const raw=val(k),v=raw??min;
 return '<div class="range" data-range-wrap="'+k+'">'+t+'<input type="range" aria-label="'+k+'" data-key="'+k+'" min="'+min+'" max="'+max+'" value="'+v+'" style="--v:'+100*(v-min)/(max-min)+'%" '+(off||raw==null?'disabled':'')+'><span data-unit="'+unit+'">'+(raw==null?'—':v+unit)+'</span></div>'
}
function budState(prefix){
 const chg=data[prefix+'Chg'],worn=data[prefix+'Worn'];
 if(chg===true)return '充电中';
 if(worn===true)return '佩戴中';
 if(chg===false&&worn===false)return '在盒外';
 return '';
}
function cycleMask(v){
 if(v===769)return [1,0,1];
 if(v===1281)return [1,1,0];
 if(v===1537)return [0,1,1];
 return [1,1,1];
}
function maskToGesture(m){
 const [a,c,o]=m;
 if(a&&o&&!c)return 769;
 if(a&&c&&!o)return 1281;
 if(o&&c&&!a)return 1537;
 return 1793;
}
function silentHint(){
 if(val('silent')!==1)return '开启后蓝牙可能断开';
 const parts=[];
 if(data.silentDelay>0)parts.push('延迟 '+data.silentDelay+' 分钟');
 if(data.silentDur>0)parts.push('持续 '+data.silentDur+' 分钟');
 if(data.silentAlarm===1)parts.push('含结束提示音');
 return parts.length?'已启用 · '+parts.join(' · '):'正在静噪模式';
}
function latencySub(){
 if(data.lastMs==null)return '含排队等待与设备回读';
 const q=data.queueMs!=null?'排队 '+data.queueMs+' ms · ':'';
 const io=data.ioMs!=null?'通信 '+data.ioMs+' ms · ':'';
 return q+io+(data.lastReply||'已完成');
}
function peerTags(x){
 let s='';
 if(x.active)s+='<span class="tag good">播放中</span>';
 else if(x.on)s+='<span class="tag">已连接</span>';
 if(x.isLe)s+='<span class="tag muted">BLE</span>';
 return s;
}
function earSummary(){
 const fmt=(n,p)=>{const st=budState(p);return n+' '+(st||'未知')};
 return fmt('左耳','l')+' · '+fmt('右耳','r');
}
const modeList=[[1,'anc','降噪'],[0,'off','关闭'],[2,'ambient','通透'],[3,'chat','对话']];
const gestureActions={
 0:['未分配','未分配','未分配','未分配'],
 1:['切换环境声音','对话模式','语音助手','语音助手'],
 2:['播放 / 暂停','下一首','上一首','语音助手'],
 3:['音量增加','音量降低','未分配','语音助手']
};
const tapNames=['单击','双击','三击','长按'];

function miniView(){
 const mode=val('mode'),adaptive=val('adaptive');
 const modes='<div class="modes" data-modes><i class="mode-pill" aria-hidden="true"></i>'+modeList.map(([m,ic,n])=>'<button data-mode="'+m+'" data-x="set:mode:'+m+'" class="'+(mode===m?'chosen':'')+(isSync('mode')&&mode===m?' syncing':'')+'" '+(mode==null?'disabled':'')+'>'+icon(ic,16)+n+'</button>').join('')+'</div>';
 const ancOpen=mode===1,ambOpen=mode===2,chatOpen=mode===3;
 const ancDrawer='<div class="drawer'+(ancOpen?' open':'')+'" data-mini-drawer="1"><div><div class="mini-panel">'+
  '<div class="level-slot'+(adaptive===1?' is-locked':'')+'" data-mini-anc-slot>'+range('level','降噪强度',1,7,'',adaptive===1)+'</div>'+
  '<div class="mini-toggles"><div class="mini-trow"><span>自适应降噪</span>'+swBtn('adaptive','自适应降噪',mode!==1)+'</div><div class="mini-trow"><span>漏音补偿</span>'+swBtn('comp','漏音补偿')+'</div></div>'+
  '</div></div></div>';
 const ambDrawer='<div class="drawer'+(ambOpen?' open':'')+'" data-mini-drawer="2"><div><div class="mini-panel">'+
  range('level','通透强度',1,7,'',false)+
  '<div class="mini-toggles single"><div class="mini-trow"><span>智能对话</span>'+swBtn('talk','智能对话')+'</div></div>'+
  '</div></div></div>';
 const chatDrawer='<div class="drawer'+(chatOpen?' open':'')+'" data-mini-drawer="3"><div><div class="mini-panel">'+
  '<div class="mini-toggles single"><div class="mini-trow"><span>智能对话</span>'+swBtn('talk','智能对话')+'</div></div>'+
  '</div></div></div>';
 const volume='<div class="mini-vol">'+range('volume',btn('mute',icon(data.muted?'mute':'loud'),'',data.volume==null),0,100,'%')+'</div>';
 return '<section class="card wide">'+modes+ancDrawer+ambDrawer+chatDrawer+volume+'</section>';
}

function gestureCard(t,i){
 const k='gesture'+i,v=val(k),md=v==null?-1:(v&255);
 const cm=cycleMask(v),lines=gestureActions[md]||gestureActions[0];
 const modeBar='<div class="segments" data-gseg="'+i+'"><i class="seg-pill" aria-hidden="true"></i>'+
  [['环境声',1],['播放',2],['音量',3],['关闭',0]].map(([nm,m])=>'<button data-gmode="'+m+'" data-x="gmode:'+i+':'+m+'" class="'+(md===m?'chosen':'')+'" '+(v==null?'disabled':'')+'>'+nm+'</button>').join('')+'</div>';
 const cycleDrawer='<div class="drawer'+(md===1?' open':'')+'" data-gcycle="'+i+'"><div><div class="cycle-bar"><span>单击循环（≥2项）</span><div class="chips">'+
  ['降噪','关闭','通透'].map((nm,idx)=>'<button class="chip'+(cm[idx]?' chosen':'')+'" data-x="cycle:'+i+':'+idx+'" '+(v==null?'disabled':'')+'>'+nm+'</button>').join('')+
  '</div></div></div></div>';
 const grid='<div class="tap-grid" data-ggrid="'+i+'">'+tapNames.map((tn,j)=>{
  const act=lines[j]||'未分配',empty=act==='未分配';
  const dots=Array.from({length:j===3?1:j+1},(_,n)=>'<i class="'+(j===3?'hold':'')+'" style="--delay:'+n*190+'ms"></i>').join('');
  return '<button class="tap-tile'+(empty?' is-empty':'')+'" data-gtile="'+i+':'+j+'" title="点击演示触控节奏"><div class="tap-head"><span>'+tn+'</span><div class="tap-dots">'+dots+'</div></div><b>'+act+'</b></button>';
 }).join('')+'</div>';
 return card('hand',t+'触控',modeBar+cycleDrawer+grid);
}

const pages=[
 ()=>{
  if(compact)return miniView();
  const mode=val('mode'),adaptive=val('adaptive'),hires=val('hires');
  const showSlider=mode===2||(mode===1&&adaptive!==1);
  const modes='<div class="modes" data-modes><i class="mode-pill" aria-hidden="true"></i>'+modeList.map(([m,ic,n])=>'<button data-mode="'+m+'" data-x="set:mode:'+m+'" class="'+(mode===m?'chosen':'')+(isSync('mode')&&mode===m?' syncing':'')+'" '+(mode==null?'disabled':'')+'>'+icon(ic,20)+n+'</button>').join('')+'</div>';
  const hint=mode===1&&adaptive===1?'自适应降噪已开启，强度随环境自动调节':mode==null?'连接耳机后可切换声音模式':'';
  const sound='<div class="space"><h3>'+icon('wave')+'环境声音</h3>'+btn('page:1','声音设置  ›','sub')+'</div>'+modes+
   '<div class="drawer'+(showSlider?' open':'')+'" data-home-slider><div>'+range('level',mode===2?'通透强度':'降噪强度',1,7,'',!showSlider)+'</div></div>'+
   '<div class="level-hint" data-level-hint style="'+(hint?'':'display:none')+'">'+esc(hint)+'</div>';
  const volume=range('volume',btn('mute',icon(data.muted?'mute':'loud'),'',data.volume==null),0,100,'%');
  return '<section class="card wide">'+sound+'</section>'+card('loud','播放音量',volume+'<div class="sub" data-endpoint>'+esc(data.endpoint||'等待 Windows 识别 N5 播放设备')+'</div>')+
   card('space','快捷控制',sw('spatial','空间音效','',hires===1)+sw('talk','智能对话'));
 },
 ()=>{
  const ancOff=val('mode')!==1,hiOn=val('hires')===1,dongleAudio=val('source')===1;
  return card('anc','降噪与通透',
    sw('adaptive','自适应降噪',ancOff?'需先开启降噪模式':'随环境自动调整强度',ancOff)+
    sw('comp','漏音补偿',ancOff?'需先开启降噪模式':'佩戴松动时自动补偿降噪',ancOff)+
    sw('talk','智能对话')+
    row('恢复时间',choices('talkTime',['5 秒','15 秒','20 秒'],[5,15,20],false,true)))+
   card('wave','声音模式',sw('hires','Hi-Res 模式','切换时可能短暂断开')+sw('low','低音量 EQ',hiOn?'高保真模式下不可用':'',hiOn)+sw('person','Personi-Fi',hiOn?'高保真模式下不可用':'使用耳机内已有听力配置',hiOn)+row('音频模式',choices('audio',['娱乐','通话'],[8,9],false,true)))+
   card('space','空间与影音',sw('spatial','空间音效',hiOn?'高保真模式下不可用':'',hiOn)+choices('spaceType',['音乐','电影','游戏'],[1,2,3],hiOn)+rowHtml('智能音视频',choices('av',['关闭','音频','视频'],[0,1,2],dongleAudio,true),dongleAudio?'适配器模式下不可用（仅调节蓝牙音画同步）':'调节蓝牙音频码率缓冲与视频低延迟','avHint'))+
   card('eq','声道平衡',sw('balanceOn','左右平衡')+range('balance','左',-16,16,'',!val('balanceOn'))+'<div class="space"><span class="sub">0 为居中，正值偏右</span>'+btn('set:balance:0','重置','secondary',data.balance==null)+'</div>')+
   card('moon','SilentNow',rowHtml('定时静噪','<button class="secondary" data-silent-btn data-x="'+(val('silent')?'set:silent:0':'silent')+'" '+(data.silent==null?'disabled':'')+'>'+(val('silent')?'停止':'设置计时')+'</button>',silentHint(),'silentHint'),true);
 },
 ()=>eqView(),
 ()=>card('phone','通话体验',sw('aware','通话监听','通话时听见自己的声音')+choices('awareLevel',['低','中','高'],[1,2,3],!val('aware'))+sw('private','私密通话')+sw('volLimit','声压级优化','调整通话声压限制')+row('麦克风测试',btn('mic','开始测试','secondary',!data.online),'15 秒后自动结束'))+
  card('wave','声音优化',row('对方的声音',choices('callSound',['关闭','自然','高音','低音'],[4,5,6,7],false,true))+row('我的声音',choices('callVoice',['关闭','自然','强劲','明亮'],[0,1,2,3],false,true))),
 ()=>gestureCard('左耳',0)+gestureCard('右耳',1)+card('info','设置说明','<p class="sub">'+(data.spp?'当前已连接经典蓝牙 SPP，可直接读写双耳手势。':data.transport==='USB 适配器'?'当前使用 USB 适配器分片协议读写双耳手势'+(data.btConnected?'（失败时自动协同经典蓝牙 SPP）。':'。'):'手势配置需通过 USB 适配器或经典蓝牙 SPP 读取和应用。')+'</p>'+rowHtml('控制连接'+(data.transport==='USB 适配器'?'<span class="tag good">适配器已直连</span>':''),btn('route:SPP',data.spp?'已连接 SPP':'切换到经典蓝牙 SPP','secondary',data.spp)),true),
 ()=>card('link','控制连接',
   row('PC 控制通道',btn('links',routeName(linkMode)+'  ›'),data.transport||'未连接')+
   row('连接策略',label(linkMode==='自动'?'适配器优先':routeName(linkMode)),linkMode==='自动'?'适配器无响应时回退蓝牙（SPP → BLE）':'手动指定仅在本次运行生效')+
   rowHtml('上次设置耗时','<div data-txt="lastMs">'+(data.lastMs==null?'—':data.lastMs+' ms')+'</div>',latencySub(),'lastSub')+
   '<div class="row"><div>快速操作<div class="sub">不改变 Windows 默认音频输出</div></div><div class="actions">'+btn('checkUsb','探测 USB')+btn('dongle','配对适配器','secondary',!data.online)+'</div></div>')+
  card('bt','Windows 蓝牙与音源',
   '<div class="kv-grid">'+
   '<div class="kv"><span>蓝牙 MAC</span><b data-txt="btMac">'+esc(data.btMac||'未配对')+'</b></div>'+
   '<div class="kv"><span>系统状态</span><b data-txt="btConn">'+(data.btConnected?'已连接':'未连接')+'</b></div>'+
   '<div class="kv"><span>协议通道</span><b data-txt="btSvc">'+esc(data.btService||(data.transport||'—'))+'</b></div>'+
   '<div class="kv"><span>LE 信号</span><b data-txt="rssi">'+(data.rssi!=null?data.rssi+' dBm':'—')+'</b></div></div>'+
   row('当前音源',choices('source',data.aux?['蓝牙','2.4 GHz','AUX']:['蓝牙','2.4 GHz'],data.aux?[0,1,2]:[0,1],false,true))+
   '<div class="row"><div>蓝牙工具<div class="sub">'+(data.btLastSeen?'最近活跃 '+esc(data.btLastSeen):'通过系统蓝牙管理配对')+'</div></div><div class="actions">'+btn('probeRssi','探测信号')+btn('pairBt','进入配对','secondary',!data.online)+btn('openBtSettings','系统蓝牙')+'</div></div>')+
  (data.audioList?.length?card('loud','播放音量端点','<div class="sub" style="margin-bottom:6px">仅切换本程序控制的音量滑块目标</div>'+data.audioList.map(ep=>row(ep.name,btn('pickEndpoint:'+ep.id,ep.active?'当前控制':'选用',ep.active?'primary':'secondary',ep.active))).join(''),true):'')+
  card('link','耳机已配对的设备',!data.peers?.length?'<p class="sub">暂未读取到设备列表</p>':data.peers.map((x,i)=>rowHtml(esc(x.name)+peerTags(x),'<div class="actions">'+btn('connect:'+i,x.on?'已连接':'连接','secondary',x.on)+btn('forget:'+i,'移除','danger')+'</div>',x.id+(x.canDisc?' · 可断开':''))).join(''),true),
 ()=>{
  const dongleAudio=val('source')===1;
  return card('settings','佩戴与电源',
    rowHtml('实时佩戴','<div data-txt="earSummary">'+esc(earSummary())+'</div>',data.online?'来自 0x0009 / 0x000C 实时查询':'连接耳机后显示')+
    sw('pause','摘下暂停',dongleAudio?'适配器模式下不可用':'',dongleAudio)+sw('standby','自动待机')+sw('power','自动关机')+
    row('关机倒计时',sel('minutes',[5,10,15,30,60,90,120].map(n=>n+' 分钟'),[5,10,15,30,60,90,120]))+sw('limit','音量限制','保护听力最高音量'))+
   card('find','耳机工具',
    sw('popup','开盖弹窗','2.4G 或蓝牙检测到开盖时自动弹出（默认开启）')+
    row('动画预览',btn('preview','预览开盖弹窗'))+
    row('佩戴贴合度',btn('fit','开始检测','secondary',!data.online),'请戴好双耳')+
    rowHtml('查找耳机'+(data.findState>0?'<span class="tag warn">响铃中</span>':''),'<div class="actions">'+(data.findState>0?btn('stop','立即停止','danger'):'')+btn('find','播放提示音','secondary',!data.online)+'</div>','请摘下双耳后再播放')+
    row('语音提示',choices('prompt',['关闭','语音','提示音'],[0,1,2],false,true)))+
   card('info','关于设备',row('耳机固件',label(data.fw||'—'))+row('接收器固件',label(data.dfw||'—'))+row('序列号',label(data.sn||'—')),true);
 }
];

const baseNames=['Studio','Bass','Club','Extreme Bass','Vocal','Jazz','关闭'];
const originals=[[-4,-2,-2,-1,0,0,0,0,0,0],[8,8,6,5,1,0,0,0,0,0],[4,3,2,0,0,0,0,2,2,4],[8,9,9,7,-2,0,0,4,4,0],[-3,-6,-6,2,7,7,6,3,0,-3],[8,6,2,5,-3,-3,0,2,6,8],Array(10).fill(0)];
let selected=0,gains=[...originals[0]],profiles=[],dirty=false;
function pick(n){
 const wasCustom=selected>=7,nowCustom=n>=7,wasOff=selected===6,nowOff=n===6;
 selected=n;gains=[...(n<7?originals[n]:profiles[n-7].g)];dirty=false;
 if(page===2&&wasCustom===nowCustom&&wasOff===nowOff){
  const seg=$('.segments[data-seg="eqPreset"]');
  if(seg){
   seg.querySelectorAll('button').forEach((b,i)=>b.classList.toggle('chosen',i===selected));
   $$('[data-band]').forEach((el,i)=>{el.value=gains[i];el.previousSibling.textContent=gains[i]/2+' dB'});
   const c=$('#curve');if(c)c.innerHTML=curve();
   requestAnimationFrame(updatePills);
   return;
  }
 }
 render(false,true);
}
function save(){send('prefs',JSON.stringify({dark,profiles,popup:data.popup}))}
function curve(){
 const points=gains.map((g,i)=>[50+i*100,75-g*5]);
 const p=points.map(([x,y],i)=>i?' C'+(x-55)+' '+points[i-1][1]+' '+(x-45)+' '+y+' '+x+' '+y:'M'+x+' '+y).join('');
 return '<defs><linearGradient id="fade" x1="0" y1="0" x2="0" y2="1"><stop stop-color="#5369ef" stop-opacity=".25"/><stop offset="1" stop-color="#5369ef" stop-opacity=".01"/></linearGradient></defs><path d="M0 75H1000" stroke="var(--track)" stroke-dasharray="5 5"/><path fill="url(#fade)" d="'+p+' V150H50Z"/><path d="'+p+'" stroke="var(--accent)" stroke-width="4" fill="none"/>'+points.map(([x,y])=>'<circle cx="'+x+'" cy="'+y+'" r="6" fill="var(--card)" stroke="var(--accent)" stroke-width="3"/>').join('')
}
function eqView(){
 const names=baseNames.concat(profiles.map(x=>x.name));
 return card('eq','声音预设','<div class="segments" data-seg="eqPreset"><i class="seg-pill" aria-hidden="true"></i>'+names.map((n,i)=>'<button data-seg-val="'+i+'" data-x="pick:'+i+'" class="'+(i===selected?'chosen':'')+'">'+esc(n)+'</button>').join('')+'</div>',true)+
  card('wave','十段均衡器','<svg id="curve" viewBox="0 0 1000 150" preserveAspectRatio="none">'+curve()+'</svg><div class="bands">'+['32','64','125','250','500','1k','2k','4k','8k','16k'].map((s,i)=>'<div><b>'+gains[i]/2+' dB</b><input type="range" aria-label="'+s+' Hz" data-band="'+i+'" min="-12" max="12" value="'+gains[i]+'" '+(selected===6?'disabled':'')+'><span>'+s+'</span></div>').join('')+'</div><div class="actions">'+btn('reset','还原')+btn('saveEq','另存为','secondary',selected===6)+(selected>=7?btn('rename','重命名')+btn('remove','删除','danger')+btn('overwrite','保存'):'')+btn('applyEq','应用到耳机','primary',!data.online||val('hires')===1)+'</div><p class="sub" style="margin-top:12px">范围 ±6 dB · '+(val('hires')===1?'当前已开启 Hi-Res 模式，请先在「声音设置」关闭后应用。':data.spp?'当前经典蓝牙 SPP 直连可用。':data.transport==='USB 适配器'?'通过 USB 适配器分片直连发送'+(data.btConnected?'（未确认时自动回退蓝牙协同）。':'。'):'需连接 USB 适配器或经典蓝牙 SPP。')+(data.eq?('本次连接已确认 '+esc(data.eq)):'本地编辑不会自动修改耳机。')+'</p>',true)
}

const dialog=$('dialog');let accept;
function modal(title,body,action,fn){
 dialog.innerHTML='<h3>'+title+'</h3>'+body+'<div class="actions">'+btn('cancel','取消')+(action?btn('ok',action,'primary'):'')+'</div>';accept=fn;if(!dialog.open)dialog.showModal();
}
let timer;function toast(msg){clearTimeout(timer);$('#toast').textContent=msg;$('#toast').classList.add('show');timer=setTimeout(()=>$('#toast').classList.remove('show'),3200)}

function syncMiniHeight(){
 if(!compact||daily)return;
 const m=val('mode');
 const h=m===1?384:m===2?372:m===3?326:270;
 if(h!==lastMiniH){lastMiniH=h;send('miniHeight',h);}
}

function updatePills(){
 const modes=$('[data-modes]');
 if(modes){
  const pill=modes.querySelector('.mode-pill'),active=modes.querySelector('button.chosen');
  if(pill&&active&&active.offsetWidth>0){
   const pad=compact?4:5;
   modes.classList.add('gliding');
   pill.style.width=active.offsetWidth+'px';
   pill.style.transform='translateX('+(active.offsetLeft-pad)+'px)';
  }else if(pill)modes.classList.remove('gliding');
 }
 $$('.segments[data-seg],.segments[data-gseg]').forEach(seg=>{
  const pill=seg.querySelector('.seg-pill'),active=seg.querySelector('button.chosen');
  if(!pill||!active||active.offsetWidth===0){seg.classList.remove('gliding');return;}
  const first=seg.querySelector('button');
  const wrapped=first&&Math.abs(active.offsetTop-first.offsetTop)>8;
  if(wrapped){seg.classList.remove('gliding');return;}
  seg.classList.add('gliding');
  pill.style.width=active.offsetWidth+'px';
  pill.style.height=active.offsetHeight+'px';
  pill.style.transform='translate('+(active.offsetLeft-4)+'px,'+(active.offsetTop-4)+'px)';
 });
}
window.addEventListener('resize',()=>requestAnimationFrame(updatePills));

function battery(){
 $('#status').innerHTML='<i class="dot '+(data.online?'live':'')+'"></i>'+esc(demo?'演示模式 · 离线':data.online?data.transport+' 已连接':busy?'正在连接耳机…':'未连接');
 const items=[['L',data.l,'左耳',budState('l')],['R',data.r,'右耳',budState('r')],[icon('box',15),data.box,'充电盒','']];
 const existing=$$('#battery .bat');
 if(existing.length===3){
  items.forEach(([lbl,v,title,meta],i)=>{
   const el=existing[i];
   el.querySelector('.ring').style.setProperty('--v',(v??0)+'%');
   el.querySelector('.bat-pct').textContent=v==null?'—':v+'%';
   const em=el.querySelector('em');if(em)em.textContent=meta;
  });
  return;
 }
 $('#battery').innerHTML=items.map(([lbl,v,title,meta])=>'<div class="bat" title="'+title+'"><div class="ring" style="--v:'+(v??0)+'%"><b>'+lbl+'</b></div><div class="bat-meta"><span class="bat-pct">'+(v==null?'—':v+'%')+'</span><em>'+meta+'</em></div></div>').join('');
}

// Keep layoutKey minimal so normal clicks & polls NEVER rebuild the DOM!
function layoutKey(){
 const base=[page,daily?1:0,compact?1:0,data.online?1:0,data.aux?1:0,data.findState>0?1:0,selected>=7?1:0,selected===6?1:0,profiles.length,linkMode];
 if(page===5)base.push((data.peers||[]).map(p=>p.id+p.name+(p.on?1:0)+(p.active?1:0)).join(','),(data.audioList||[]).map(e=>e.id+(e.active?1:0)).join(','));
 if(page===6)base.push(data.fw||'',data.dfw||'',data.sn||'');
 return base.join('|');
}

function updateChrome(){
 document.documentElement.className=(dark?'dark ':'')+(busy?'busy ':'')+(daily?'daily':compact?'compact':'');
 const navBtns=$$('nav button');
 if(navBtns.length===titles.length){
  navBtns.forEach((b,i)=>b.classList.toggle('active',page===i));
 }else{
  $('nav').innerHTML=titles.map((n,i)=>'<button title="'+n+'" data-x="page:'+i+'" class="'+(page===i?'active':'')+'">'+icon(glyph[i])+n+'</button>').join('');
 }
 $('h1').textContent=compact?'AKG N5 Hybrid':titles[page];
 $('#link').innerHTML=icon((data.transport||linkMode).startsWith('USB')?'usb':'bt',16)+esc(linkMode==='自动'?(data.transport||'自动连接'):routeName(linkMode))+icon('down',14);
 $('[data-x=theme]').innerHTML=icon(dark?'sun':'moon')+(dark?'浅色模式':'深色模式');
 $('#hero').hidden=page!==0;
 battery();
}

function patchUI(){
 updateChrome();
 if(daily)return;
 const key=layoutKey();
 if(key!==renderedKey){render(false,false);return;}

 // Patch switches in place — CSS transitions ALWAYS glide smoothly
 const ancOff=val('mode')!==1,hiOn=val('hires')===1,dongleAudio=val('source')===1;
 $$('button[data-sw]').forEach(el=>{
  const k=el.dataset.sw,v=val(k);
  el.setAttribute('aria-checked',v==1?'true':'false');
  el.classList.toggle('syncing',isSync(k));
  const block=(k==='spatial'||k==='low'||k==='person')&&hiOn||(k==='adaptive'||k==='comp')&&ancOff||k==='pause'&&dongleAudio;
  el.disabled=block||v==null;
  const h=$('[data-hint="'+k+'"]');
  if(h){
   if(k==='adaptive')h.textContent=ancOff?'需先开启降噪模式':'随环境自动调整强度';
   else if(k==='comp')h.textContent=ancOff?'需先开启降噪模式':'佩戴松动时自动补偿降噪';
   else if(k==='low'||k==='spatial')h.textContent=hiOn?'高保真模式下不可用':'';
   else if(k==='person')h.textContent=hiOn?'高保真模式下不可用':'使用耳机内已有听力配置';
   else if(k==='pause')h.textContent=dongleAudio?'适配器模式下不可用':'';
  }
 });

 // Patch mode bar + sliding pill + Mini Card drawers
 const modesEl=$('[data-modes]');
 if(modesEl){
  const m=val('mode'),adaptive=val('adaptive');
  modesEl.querySelectorAll('button[data-mode]').forEach(b=>{
   const bm=+b.dataset.mode;
   b.classList.toggle('chosen',m===bm);
   b.classList.toggle('syncing',isSync('mode')&&m===bm);
   b.disabled=m==null;
  });
  if(compact){
   $$('[data-mini-drawer]').forEach(d=>d.classList.toggle('open',+d.dataset.miniDrawer===m));
   const ancSlot=$('[data-mini-anc-slot]');
   if(ancSlot)ancSlot.classList.toggle('is-locked',adaptive===1);
   if(!draggingRange){
    $$('input[data-key="level"]').forEach(r=>{
     const lv=val('level')??1;
     const isAnc=!!r.closest('[data-mini-anc-slot]');
     r.value=lv;r.style.setProperty('--v',100*(lv-1)/6+'%');
     r.disabled=(isAnc&&adaptive===1)||val('level')==null;
     const sp=r.nextSibling;if(sp)sp.textContent=val('level')==null?'—':lv;
    });
   }
   syncMiniHeight();
  }else{
   const dr=$('[data-home-slider]'),hintEl=$('[data-level-hint]');
   const showSlider=m===2||(m===1&&adaptive!==1);
   if(dr){
    dr.classList.toggle('open',showSlider);
    const r=dr.querySelector('input[data-key="level"]');
    if(r&&!draggingRange){
     const lv=val('level')??1;
     r.value=lv;r.style.setProperty('--v',100*(lv-1)/6+'%');r.disabled=!showSlider||val('level')==null;
     const sp=r.nextSibling;if(sp)sp.textContent=val('level')==null?'—':lv;
    }
    const lbl=dr.querySelector('.range');
    if(lbl&&lbl.firstChild&&lbl.firstChild.nodeType===3)lbl.firstChild.textContent=m===2?'通透强度':'降噪强度';
   }
   const hint=m===1&&adaptive===1?'自适应降噪已开启，强度随环境自动调节':m==null?'连接耳机后可切换声音模式':'';
   if(hintEl){hintEl.textContent=hint;hintEl.style.display=hint?'':'none';}
  }
 }

 // Patch segmented controls + sliding pills
 $$('.segments[data-seg]').forEach(seg=>{
  const k=seg.dataset.seg;
  if(k==='eqPreset')return;
  const cur=val(k);
  const block=k==='spaceType'&&hiOn||k==='awareLevel'&&!val('aware')||k==='av'&&dongleAudio;
  seg.querySelectorAll('button[data-seg-val]').forEach(b=>{
   b.classList.toggle('chosen',+b.dataset.segVal===cur);
   b.disabled=block||cur==null;
  });
 });
 const avHint=$('[data-txt="avHint"]');
 if(avHint)avHint.textContent=dongleAudio?'适配器模式下不可用（仅调节蓝牙音画同步）':'调节蓝牙音频码率缓冲与视频低延迟';

 // Patch redesigned Gestures page in place (sliding pill + smooth drawer + 2x2 grid)
 if(page===4){
  [0,1].forEach(i=>{
   const v=val('gesture'+i),md=v==null?-1:(v&255);
   const seg=$('.segments[data-gseg="'+i+'"]');
   if(seg)seg.querySelectorAll('button[data-gmode]').forEach(b=>{b.classList.toggle('chosen',+b.dataset.gmode===md);b.disabled=v==null});
   const dr=$('[data-gcycle="'+i+'"]');
   if(dr)dr.classList.toggle('open',md===1);
   const cm=cycleMask(v);
   $$('[data-x^="cycle:'+i+':"]').forEach(c=>{const idx=+c.dataset.x.split(':')[2];c.classList.toggle('chosen',!!cm[idx]);c.disabled=v==null});
   const lines=gestureActions[md]||gestureActions[0];
   for(let j=0;j<4;j++){
    const tile=$('[data-gtile="'+i+':'+j+'"]');
    if(tile){const act=lines[j]||'未分配';tile.classList.toggle('is-empty',act==='未分配');const b=tile.querySelector('b');if(b)b.textContent=act;}
   }
  });
 }

 // Patch ranges (skip active drag)
 if(!draggingRange){
  $$('input[type=range][data-key]').forEach(r=>{
   const k=r.dataset.key;if(k==='level')return;
   const raw=val(k),v=raw??+r.min;
   const min=+r.min,max=+r.max;
   r.value=v;r.style.setProperty('--v',100*(v-min)/(max-min)+'%');
   const sp=r.nextSibling;if(sp)sp.textContent=raw==null?'—':v+(sp.dataset.unit||'');
   if(k==='balance')r.disabled=!val('balanceOn')||raw==null;
   else r.disabled=raw==null;
  });
 }

 // Patch remaining selects
 $$('select[data-key]').forEach(s=>{
  const k=s.dataset.key,cur=val(k);
  s.disabled=cur==null;
  if(cur!=null&&[...s.options].some(o=>o.value===String(cur)))s.value=String(cur);
 });

 // Patch live text fields in place (zero rebuild!)
 const setTxt=(k,t)=>{const el=$('[data-txt="'+k+'"]');if(el)el.textContent=t;};
 setTxt('silentHint',silentHint());
 setTxt('lastMs',data.lastMs==null?'—':data.lastMs+' ms');
 setTxt('lastSub',latencySub());
 setTxt('btMac',data.btMac||'未配对');
 setTxt('btConn',data.btConnected?'已连接':'未连接');
 setTxt('btSvc',data.btService||(data.transport||'—'));
 setTxt('rssi',data.rssi!=null?data.rssi+' dBm':'—');
 setTxt('earSummary',earSummary());
 const sb=$('[data-silent-btn]');
 if(sb){const on=val('silent')===1;sb.dataset.x=on?'set:silent:0':'silent';sb.textContent=on?'停止':'设置计时';sb.disabled=data.silent==null;}

 const ep=$('[data-endpoint]');
 if(ep)ep.textContent=data.endpoint||'等待 Windows 识别 N5 播放设备';
 const mb=$('[data-x=mute]');
 if(mb){mb.innerHTML=icon(data.muted?'mute':'loud');mb.disabled=data.volume==null;}
 const eqBtn=$('[data-x=applyEq]');
 if(eqBtn)eqBtn.disabled=!data.online||val('hires')===1;
 const balReset=$('[data-x="set:balance:0"]');
 if(balReset)balReset.disabled=data.balance==null;
 if(dialog.open){
  const stopBtn=dialog.querySelector('[data-x=stop]');
  if(stopBtn)stopBtn.disabled=!data.findState;
  const worn=data.lWorn===true||data.rWorn===true;
  dialog.querySelectorAll('[data-x^="ring:"]').forEach(b=>b.disabled=worn);
 }

 requestAnimationFrame(updatePills);
}

function render(anim=false,force=false){
 updateChrome();
 const article=$('article');
 const nextKey=layoutKey();
 if(!force&&!anim&&nextKey===renderedKey){patchUI();return;}
 renderedKey=nextKey;
 article.innerHTML=daily?btn('close','完成','primary'):pages[page]();
 requestAnimationFrame(()=>{updatePills();scene?.size?.();syncMiniHeight();});
 if(anim){$('.scroll').scrollTop=0;$('#view').classList.remove('enter');void $('#view').offsetWidth;$('#view').classList.add('enter')}
}

document.addEventListener('pointerdown',e=>{if(e.target.type==='range')draggingRange=true});
function releaseRange(){
 if(!draggingRange)return;
 draggingRange=false;
 if(refreshOnRelease){refreshOnRelease=false;requestAnimationFrame(()=>patchUI())}
}
window.addEventListener('pointerup',releaseRange);
window.addEventListener('pointercancel',releaseRange);
window.addEventListener('blur',releaseRange);

function load(snapshot){
 if(snapshot.disconnected){clearAllOpt();data={popup:data.popup};pose=null;$('#battery').classList.remove('worn');Object.assign(data,snapshot);render(false,true);return;}
 Object.assign(data,snapshot);
 if(draggingRange){refreshOnRelease=true;battery();return;}
 patchUI();
}

function change(k,v,skipConfirm=false){
 if(k==='popup'){data.popup=v;save();patchUI();return}
 if(!skipConfirm&&(k==='hires'||k==='limit'&&!v)){
  return modal('确认更改',k==='hires'?'<p>切换 Hi-Res 可能断开连接。部分音效将暂时不可用。</p>':'<p>关闭后耳机将不再限制最高音量。请先调低音量。</p>','继续',()=>change(k,v,true));
 }
 if(k==='volume'){
  data.volume=v;
  const now=Date.now();
  clearTimeout(volTimer);
  if(now-lastVolSend>55){lastVolSend=now;send('set','volume',v);}
  else volTimer=setTimeout(()=>{lastVolSend=Date.now();send('set','volume',v)},55);
  return;
 }
 // Visual-first optimistic update: flip immediately in 0ms!
 const prev=val(k);
 const seq=startOpt(k,v,prev);
 patchUI();
 send('set',k,v,seq);
}

function go(n){page=n;render(true,true);send('page',n)}

function handle(x){
 const [a,k,v]=x.split(':');
 if(a==='page')return go(+k);
 if(a==='theme'){dark=!dark;save();return patchUI()}
 if(a==='replay')return scene?.replay(pose?.worn??true,pose?.mask??0);
 if(a==='set')return change(k,+v);
 if(a==='gmode'){
  const ear=+k,m=+v,gk='gesture'+ear,cur=val(gk);
  const next=m===1?((cur&255)===1?cur:769):m;
  return change(gk,next);
 }
 if(a==='cycle'){
  const ear=+k,idx=+v,gk='gesture'+ear;
  const cm=[...cycleMask(val(gk))];
  cm[idx]=cm[idx]?0:1;
  if(cm[0]+cm[1]+cm[2]<2)return toast('单击循环至少需要保留两项');
  return change(gk,maskToGesture(cm));
 }
 if(a==='cancel')return dialog.close();
 if(a==='ok'){dialog.close();return accept?.()}
 if(a==='links'){
  const opts=[
   ['自动','适配器优先，无响应时回退蓝牙（SPP → BLE）'],
   ['USB','仅使用 2.4 GHz USB 适配器'],
   ['蓝牙','优先经典蓝牙 SPP，失败时尝试 BLE'],
   ['SPP','直接测试经典蓝牙 SPP'],
   ['BLE','直接测试低功耗兼容通道（GATT BLE）']
  ];
  return modal('连接方式','<p>手动选择仅在本次运行生效。适配器与经典蓝牙 SPP 均支持均衡器与触控手势。</p><div class="route-grid">'+
   opts.map(([id,desc])=>'<button class="route-btn'+(linkMode===id?' chosen':'')+'" data-x="route:'+id+'"><strong>'+routeName(id)+'</strong><span>'+desc+'</span></button>').join('')+'</div>');
 }
 if(a==='route'){if(dialog.open)dialog.close();return send('route',k)}
 if(a==='find'){
  const worn=data.lWorn===true||data.rWorn===true;
  const warn=worn?'<div class="warn-box">检测到耳机正在佩戴中，为保护听力请先摘下双耳后再播放提示音。</div>':'';
  return modal('查找耳机',warn+'<p>确认双耳未佩戴后点击左耳或右耳播放提示音，约 10 秒后尝试自动停止。请等声音停止后再佩戴。</p><div class="actions">'+btn('ring:0','响铃左耳','secondary',worn)+btn('ring:1','响铃右耳','secondary',worn)+btn('stop','停止提示音','danger',!data.findState)+'</div>');
 }
 if(a==='ring'||a==='stop')return send('ring',a==='stop'?-1:k);
 if(a==='silent')return modal('SilentNow','<p>静噪开始时可能断开蓝牙。</p>'+row('延迟（分钟）','<input id="delay" type="number" min="0" max="1440" value="0">')+row('持续（分钟）','<input id="dur" type="number" min="1" max="1440" value="60">')+row('结束提示音','<input id="alarm" type="checkbox">'),'启动',()=>send('silent',+$('#delay').value,+$('#dur').value,+$('#alarm').checked));
 if(a==='forget'||a==='connect'){let peer=data.peers[k];return modal(a==='forget'?'移除配对':'连接设备','<p>'+esc(peer.name)+' · '+esc(peer.id)+(a==='forget'?' 将从耳机配对列表中移除。':'')+'</p>','确认',()=>send(a,peer.id))}
 if(['pairBt','dongle','fit','mic'].includes(a))return modal('确认操作','<p>'+({pairBt:'让耳机进入蓝牙配对状态？',dongle:'将耳机与附近的 2.4 GHz 接收器配对？',fit:'戴好双耳后开始测试。请保持安静，最长等待 15 秒。',mic:'将开启麦克风测试模式，15 秒后尝试自动退出。'})[a]+'</p>','开始',()=>send(a));
 if(a==='pick')return pick(+k);
 if(a==='reset')return pick(selected);
 if(a==='overwrite'){profiles[selected-7].g=[...gains];save();return toast('已保存到电脑')}
 if(a==='remove')return modal('删除自定义预设','<p>仅移除电脑上的此项预设。</p>','删除',()=>{profiles.splice(selected-7,1);save();pick(0)});
 if(a==='saveEq'||a==='rename')return modal('预设名称','<p><input id="name" maxlength="18" value="'+esc(a==='rename'?profiles[selected-7].name:'我的预设 '+(profiles.length+1))+'"></p>','保存',()=>{
  const name=$('#name').value.trim();if(!name||name.includes('|'))return toast('请填写有效名称');
  if(a==='rename')profiles[selected-7].name=name;else{profiles.push({name,g:[...gains]});selected=profiles.length+6}save();render(false,true)});
 if(a==='applyEq'&&!demo&&!data.spp&&data.transport!=='USB 适配器'){
  if(data.transport==='蓝牙兼容模式')return toast('当前 BLE 连接不支持写入均衡器，请切换到 USB 适配器或经典蓝牙 SPP');
  return modal('应用均衡器','<p>当前未连接 USB 适配器或经典蓝牙 SPP。切换后再次点击应用。</p>','切换到 SPP',()=>send('route','SPP'))
 }
 if(a==='applyEq')return send('eq',selected,gains.join(','),+(dirty||selected>6),selected>6?profiles[selected-7].name:baseNames[selected]);
 if(a==='pickEndpoint')return send('pickEndpoint',x.slice(x.indexOf(':')+1));
 if(a==='mute'){data.muted=!data.muted;patchUI();return send('mute');}
 send(a);
}

document.addEventListener('click',e=>{
 const b=e.target.closest('button');if(!b||b.disabled)return;
 if(b.dataset.sw){
  const k=b.dataset.sw;
  return change(k,val(k)==1?0:1);
 }
 if(b.classList.contains('tap-tile')){
  if(!matchMedia('(prefers-reduced-motion:reduce)').matches)b.querySelectorAll('.tap-dots i').forEach((el,i)=>el.animate([{opacity:.35},{opacity:1,transform:'scale(1.45)'},{opacity:.55}],{duration:el.classList.contains('hold')?920:360,delay:i*210}));
  return;
 }
 if(b.dataset.x)handle(b.dataset.x);
});
document.onmousedown=e=>{if(e.button===0&&e.target.closest('[data-drag]')&&!e.target.closest('button'))send('drag');if(e.target.id==='sizer')send('resize')};
document.ondblclick=e=>{if(e.target.closest('header')&&!e.target.closest('button'))send('max')};
document.oninput=e=>{
 const a=e.target;if(a.type!=='range')return;
 if(a.dataset.band!=null){dirty=true;gains[+a.dataset.band]=+a.value;a.previousSibling.textContent=a.value/2+' dB';$('#curve').innerHTML=curve();return;}
 a.style.setProperty('--v',100*(a.value-a.min)/(a.max-a.min)+'%');
 a.nextSibling.textContent=a.value+a.nextSibling.dataset.unit;
 if(a.dataset.key==='volume')change('volume',+a.value);
};
document.onchange=e=>{const a=e.target;if(a.dataset.key&&a.dataset.key!=='volume')change(a.dataset.key,+a.value)};
document.onkeydown=e=>{if(e.key==='Escape'&&!dialog.open&&(compact||daily))send('close')};

bridge?.addEventListener('message',e=>{
 const m=e.data;
 if(m.init){store=m.init;dark=!!store.dark;profiles=store.profiles||[];linkMode='自动';data.popup=store.popup??1;demo=m.demo;daily=m.daily;render(true,true);if(!daily)scene?.show(0,true)}
 if(m.route){linkMode=m.route;patchUI()}
 if(m.settled){if(typeof m.settled==='object')settleOpt(m.settled);else{clearOpt('mode');patchUI()}}
 if(m.state)load(m.state);
 if(m.toast){if(dialog.open){let p=dialog.querySelector('p');if(p)p.textContent=m.toast}else toast(m.toast)}
 if('busy'in m){busy=m.busy;document.documentElement.classList.toggle('busy',busy);battery()}
 if('compact'in m){compact=m.compact;lastMiniH=0;go(0);setTimeout(()=>scene?.size?.(),120)}
 if(m.resetDaily){
  if(m.state)Object.assign(data,m.state);
  pose=null;$('#battery').classList.remove('worn');
  render(false,true);
  if(m.pose){pose=m.pose;scene?.resetToClosed?.();scene?.show(m.pose.mask,m.pose.worn);}
  return;
 }
 if(m.pose){if(m.pose==='close'){if(scene)scene.close(daily?()=>send('dismiss'):null);else if(daily)send('dismiss')}else {pose=m.pose;scene?.show(m.pose.mask,m.pose.worn);$('#battery').classList.toggle('worn',m.pose.worn)}}
});
$('#curves').innerHTML=Array.from({length:27},(_,i)=>'<path fill="none" stroke="white" stroke-width=".9" d="M 185 '+(365-i*2)+' C 450 '+(330-i*10)+' 503 '+(45+i*13)+' 950 '+(-48+i*6)+'"/>').join('');
for(let [k,n] of Object.entries({min:'min',max:'max',close:'close',refresh:'refresh',compact:'card',replay:'play'}))$('[data-x='+k+']').innerHTML=icon(n,17)+(k==='compact'?'迷你卡片':k==='replay'?'重播动画':'');
render(false,true);try{scene=setupN5($('canvas'))}catch(e){toast(e.message);send('error',e.message)}
send('ready');
