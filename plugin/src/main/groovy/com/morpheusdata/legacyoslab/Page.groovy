package com.morpheusdata.legacyoslab

/**
 * Page markup. Morpheus serves plugin routes as bare HTML (PluginManagerController renders the
 * HTMLResponse text with no layout), so the page links Morpheus's own theme stylesheet
 * (/assets/themes/<theme>/app.css) and uses its classic-page markup: page-title, nav-tabs, card,
 * table table-hover, btn btn-primary/default, label-*. The theme is read from the user's own
 * Morpheus pages (html data-theme), so dark themes and Morpheus Themes custom themes follow.
 * CSS/JS are triple-single-quoted (no Groovy interpolation) and use no backslashes or regex literals.
 */
class Page {

    static String html(String nonce) {
        String n = nonce ? ' nonce="' + nonce + '"' : ''
        return '<!doctype html><html lang="en" data-theme="hpe"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">' +
               '<title>Legacy OS Lab | HPE Morpheus</title><link rel="icon" href="/assets/themes/hpe/favicons/favicon.ico">' +
               '<script' + n + '>' + THEME_JS + '</script>' +
               '<style' + n + '>' + CSS + '</style></head><body class="lol">' + BODY +
               '<script' + n + '>' + JS + '</script></body></html>'
    }

    /** Runs in <head>: link the theme stylesheet before first paint (cached choice), then confirm it. */
    static final String THEME_JS = '''
(function(){
  var KEY='legacyOsLab.theme',ok=function(t){return t&&t.length<41&&t.split('').every(function(c){return 'abcdefghijklmnopqrstuvwxyz0123456789-'.indexOf(c)>=0})};
  var t=null;try{t=localStorage.getItem(KEY)}catch(e){}
  if(!ok(t))t='hpe';
  function use(th){document.documentElement.setAttribute('data-theme',th);var l=document.getElementById('lol-theme');
    if(!l){l=document.createElement('link');l.id='lol-theme';l.rel='stylesheet';document.head.appendChild(l)}
    var href='/assets/themes/'+th+'/app.css';l.onload=detect;if(l.getAttribute('href')!==href)l.setAttribute('href',href)}
  /* dark or light: measured from the theme's own page background, so custom themes work too */
  function detect(){var b=document.body;if(!b)return;var c=getComputedStyle(b).backgroundColor||'';var p=c.substring(c.indexOf('(')+1,c.indexOf(')')).split(',');
    if(p.length<3)return;var lum=(0.2126*+p[0]+0.7152*+p[1]+0.0722*+p[2])/255;var a=p.length>3?+p[3]:1;
    document.documentElement.classList.toggle('lol-dark',a>0.5&&lum<0.45)}
  document.addEventListener('DOMContentLoaded',detect);
  use(t);
  fetch('/dashboard',{credentials:'same-origin',cache:'no-store'}).then(function(r){return r.ok?r.text():''}).then(function(h){
    var i=h.indexOf('data-theme="');if(i<0)return;var th=h.substring(i+12,h.indexOf('"',i+12));
    if(ok(th)&&th!==t){try{localStorage.setItem(KEY,th)}catch(e){}use(th)}}).catch(function(){});
})();
'''

    static final String CSS = '''
body.lol{margin:0;padding:0}
.lol .lol-top{display:flex;align-items:center;gap:14px;padding:10px 24px;background:#000;color:#fff}
.lol .lol-top a{color:#fff;text-decoration:none;opacity:.85}.lol .lol-top a:hover{opacity:1}
.lol .lol-top .lol-brand{font-weight:600;letter-spacing:.2px;opacity:1}
.lol .lol-top .lol-sep{opacity:.4}
.lol .page-body{padding:18px 24px 40px;max-width:1500px;margin:0 auto}
.lol .page-title{margin:4px 0 14px}.lol .page-title h1{margin:0 0 4px;font-size:24px}
.lol .nav-tabs{margin:0 0 16px}
.lol .card{margin:0 0 18px}.lol .card h2{font-size:16px;margin:0 0 8px}.lol .card h3{font-size:14px;margin:18px 0 6px}
.lol .lol-bar{display:flex;gap:10px;align-items:center;flex-wrap:wrap;margin:10px 0}
.lol .lol-bar .form-control{width:auto;display:inline-block}
.lol .lol-grid{display:grid;grid-template-columns:180px minmax(240px,420px);gap:10px 16px;align-items:center}
.lol .lol-grid label{margin:0;font-weight:600}
.lol pre.lol-log{max-height:320px;overflow:auto;white-space:pre-wrap;font-size:12px}
/* status badges: own colours so they stay readable on every Morpheus theme (Morpheus .label is tiny and low-contrast) */
.lol{--b-ok-bg:#e3f5ec;--b-ok-fg:#0b6b45;--b-ok-bd:#8fd1b2;--b-info-bg:#e5effb;--b-info-fg:#0b4a85;--b-info-bd:#94bde6;
  --b-warn-bg:#fdf0dc;--b-warn-fg:#8a4600;--b-warn-bd:#e9b66f;--b-bad-bg:#fbe5e7;--b-bad-fg:#9b1c2b;--b-bad-bd:#e7a0a8;
  --b-neutral-bg:#eef0f2;--b-neutral-fg:#3d4650;--b-neutral-bd:#c5ccd3}
html.lol-dark .lol{--b-ok-bg:rgba(23,208,166,.14);--b-ok-fg:#5fe3bf;--b-ok-bd:rgba(23,208,166,.55);--b-info-bg:rgba(96,165,250,.16);--b-info-fg:#a9cfff;--b-info-bd:rgba(120,175,255,.6);
  --b-warn-bg:rgba(245,158,11,.15);--b-warn-fg:#ffc46b;--b-warn-bd:rgba(245,158,11,.55);--b-bad-bg:rgba(248,113,113,.15);--b-bad-fg:#ffa3a3;--b-bad-bd:rgba(248,113,113,.55);
  --b-neutral-bg:rgba(255,255,255,.08);--b-neutral-fg:#d5dbe1;--b-neutral-bd:rgba(255,255,255,.25)}
.lol .lol-badge{display:inline-block;margin:0 4px 3px 0;padding:2px 9px;border-radius:999px;border:1px solid;font-size:12px;font-weight:600;line-height:1.5;white-space:nowrap}
.lol .lol-ok{background:var(--b-ok-bg);color:var(--b-ok-fg);border-color:var(--b-ok-bd)}
.lol .lol-info{background:var(--b-info-bg);color:var(--b-info-fg);border-color:var(--b-info-bd)}
.lol .lol-warn{background:var(--b-warn-bg);color:var(--b-warn-fg);border-color:var(--b-warn-bd)}
.lol .lol-bad{background:var(--b-bad-bg);color:var(--b-bad-fg);border-color:var(--b-bad-bd)}
.lol .lol-neutral{background:var(--b-neutral-bg);color:var(--b-neutral-fg);border-color:var(--b-neutral-bd)}
.lol .table td{vertical-align:top}
'''

    static final String BODY = '''
<div class="lol-top"><a class="lol-brand" href="/">HPE Morpheus</a><span class="lol-sep">/</span><a href="/admin/integrations/plugins">Plugins</a><span class="lol-sep">/</span><span>Legacy OS Lab</span></div>
<div class="page-body">
<div class="page-title"><h1>Legacy OS Lab</h1><div class="text-muted" id="hdr">Loading...</div></div>
<ul class="nav nav-tabs">
  <li class="active"><a href="#" data-tab="catalog">Catalog</a></li>
  <li><a href="#" data-tab="provision">Provision</a></li>
  <li><a href="#" data-tab="vms">Lab VMs</a></li>
  <li><a href="#" data-tab="media">Media</a></li>
  <li><a href="#" data-tab="hosts">Host Helper</a></li>
  <li><a href="#" data-tab="setup">Setup</a></li>
</ul>

<div class="card tab" id="t-catalog"><h2>Which legacy OS runs on HVM, and how</h2>
  <p class="text-muted">Each profile sets what Morpheus can set natively (i440fx, IDE disk, NIC type) and an overlay the host helper keeps on the VM (IDE CD-ROM, floppy, old NIC/video/sound, old CPU model, no Hyper-V/HPET). Media: <b>free</b> = official free download linked; <b>bring your own</b> = your own licensed ISO or floppies. This plugin never ships or downloads an OS.</p>
  <div class="lol-bar"><select id="fam" class="form-control input-sm"><option value="">All families</option></select> <select id="vtf" class="form-control input-sm"><option value="">Any VirtIO support</option><option value="works">VirtIO works</option><option value="partial">VirtIO partly works</option><option value="none">No VirtIO drivers</option><option value="untested">VirtIO not tested</option></select></div>
  <div id="catalog" class="text-muted">Loading...</div>
  <h3>Not possible on HVM/KVM (x86 only)</h3><div id="unsupported" class="text-muted"></div></div>

<div class="card tab" id="t-provision" style="display:none"><h2>Provision a legacy VM</h2>
  <div class="lol-grid">
    <label>Profile</label><select id="pProfile" class="form-control"></select>
    <label>Name</label><input type="text" id="pName" class="form-control" placeholder="legacy-dos-01">
    <label>HVM cluster</label><select id="pCluster" class="form-control"></select>
    <label>Host</label><select id="pHost" class="form-control"></select>
    <label>Network</label><select id="pNet" class="form-control"></select>
    <label>Boot media</label><select id="pImage" class="form-control"></select>
    <label>Memory (MB)</label><input type="number" id="pMem" class="form-control" min="4" step="1">
    <label>Disk (GB)</label><input type="number" id="pDisk" class="form-control" min="1" step="1">
    <label>Morpheus NIC type</label><select id="pNic" class="form-control"><option value="rtl8139">rtl8139</option><option value="e1000">e1000</option></select>
  </div>
  <p id="pInfo" class="text-muted" style="margin:12px 0"></p>
  <div class="lol-bar"><button class="btn btn-primary" id="pGo">Provision</button><span id="pMsg" class="text-muted"></span></div>
  <pre id="pLog" class="lol-log" style="display:none"></pre></div>

<div class="card tab" id="t-vms" style="display:none"><h2>Lab VMs <button class="btn btn-default btn-sm" id="vReload">Reload</button></h2>
  <p class="text-muted">VMs with a Legacy OS Lab overlay, read from every HVM host through the Morpheus agent. Re-apply writes the overlay again; a running VM picks up hardware changes at its next power off and on. Floppy disks swap live once the drive exists. Type into VM sends text as key presses (US layout, about 7 keys a second) to the VM, for product keys and commands; click the field you want inside the VM console first.</p>
  <div id="vms" class="text-muted">Press Reload.</div></div>

<div class="card tab" id="t-media" style="display:none"><h2>Register your own media as a virtual image</h2>
  <div class="lol-bar"><label style="font-weight:normal"><input type="checkbox" id="mUefi"> Boot disk needs UEFI (for example the OpenVMS x86 system disk). Disk images (qcow2, vmdk) become the VM's root volume; ISOs attach as a CD.</label></div>
  <h3>From your NAS (through a host)</h3>
  <p class="text-muted">Lists ISO, floppy and disk images on the "Media datastore" from the plugin settings: a NAS share added in Morpheus under your HVM cluster's Storage > Data Stores. Import serves just that file from the host for up to 30 minutes so Morpheus can copy it into Virtual Images.</p>
  <div class="lol-bar"><select id="nHost" class="form-control input-sm"></select><button class="btn btn-default btn-sm" id="nList">List files</button><span id="nMsg" class="text-muted"></span></div>
  <div id="nFiles"></div>
  <h3>From a URL</h3>
  <p class="text-muted">A URL the appliance can reach: your own web server, or an official free download from the catalog.</p>
  <div class="lol-bar"><input type="text" id="uUrl" class="form-control input-sm" placeholder="https://..." style="width:420px"><input type="text" id="uName" class="form-control input-sm" placeholder="image name"><select id="uOs" class="form-control input-sm"></select><button class="btn btn-primary btn-sm" id="uGo">Import</button><span id="uMsg" class="text-muted"></span></div>
  <h3>Imports in progress</h3><div id="jobs" class="text-muted">None.</div></div>

<div class="card tab" id="t-hosts" style="display:none"><h2>Host helper (legacy-os-overlayd) <button class="btn btn-default btn-sm" id="hReload">Check hosts</button></h2>
  <p class="text-muted">Morpheus rebuilds a VM's definition on some Reconfigures and drops the legacy hardware. The helper re-applies the overlay within milliseconds. It is installed and updated only through the Morpheus agent (execution requests), never SSH. Needs python3-libvirt on the host.</p>
  <div id="hosts" class="text-muted">Press Check hosts.</div>
  <div class="lol-bar"><button class="btn btn-primary" id="hAll">Install / update on every HVM host</button><span id="hMsg" class="text-muted"></span></div>
  <pre id="hOut" class="lol-log" style="display:none"></pre></div>

<div class="card tab" id="t-setup" style="display:none"><h2>Setup checklist <button class="btn btn-default btn-sm" id="sReload">Check</button></h2>
  <p class="text-muted">One-time items for this appliance. Each one only adds Legacy OS Lab objects; nothing existing is changed.</p>
  <table class="table"><tbody>
    <tr><td style="width:34px" id="s1"></td><td><b>Media datastore</b><div class="text-muted">Your NAS share, added in Morpheus under the HVM cluster's Storage &gt; Data Stores, then named in the plugin settings.</div></td><td id="s1x"></td></tr>
    <tr><td id="s2"></td><td><b>Host helper on every HVM host</b><div class="text-muted">Keeps the legacy hardware on each VM. See the Host Helper tab.</div></td><td><a href="#" id="s2go">Open Host Helper</a></td></tr>
    <tr><td id="s3"></td><td><b>"Legacy OS Lab" service plan</b><div class="text-muted">A KVM plan just for lab VMs (16 MB to 4 GB RAM, 1-2 cores, 1-64 GB disk, custom sizes), so small old-OS sizes are allowed and lab VMs don't use your normal plans. Provisioning here uses it when it exists. The plan holds sizes only; the legacy hardware comes from the host helper.</div></td><td id="s3x"></td></tr>
  </tbody></table><span id="sMsg" class="text-muted"></span></div>
</div>
'''

    static final String JS = '''
(function(){
var base='/plugin/legacyOsLab/api', S={cat:null,ctx:null,jobs:{}};
function q(u,d){if(d){var qs=Object.keys(d).filter(function(k){return d[k]!=null&&d[k]!==''}).map(function(k){return encodeURIComponent(k)+'='+encodeURIComponent(d[k])}).join('&');if(qs)u+=(u.indexOf('?')<0?'?':'&')+qs}
  return fetch(base+u,{credentials:'same-origin',cache:'no-store'}).then(function(r){if(!r.ok)throw new Error('HTTP '+r.status);return r.json()}).catch(function(e){return {error:e.message}})}
function esc(s){return String(s==null?'':s).split('&').join('&amp;').split('<').join('&lt;').split('>').join('&gt;').split('"').join('&quot;')}
function el(id){return document.getElementById(id)}
function pill(t,c){return '<span class="lol-badge lol-'+(c||'neutral')+'">'+esc(t)+'</span>'}
function err(m){return '<span class="text-danger">'+esc(m)+'</span>'}
function opts(list,val,lab,sel){return list.map(function(o){var v=val(o);return '<option value="'+esc(v)+'"'+(String(v)===String(sel)?' selected':'')+'>'+esc(lab(o))+'</option>'}).join('')}
function each(sel,fn){Array.prototype.forEach.call(document.querySelectorAll(sel),fn)}

each('[data-tab]',function(b){b.onclick=function(ev){if(ev)ev.preventDefault();each('[data-tab]',function(x){x.parentNode.className=x===b?'active':''});each('.tab',function(t){t.style.display=t.id==='t-'+b.getAttribute('data-tab')?'':'none'});
  var t=b.getAttribute('data-tab');if((t==='provision'||t==='media')&&!S.ctx)loadCtx();if(t==='media'&&!S.mh)loadMediaHosts();}});
function show(tab){each('[data-tab]',function(b){if(b.getAttribute('data-tab')===tab)b.click()})}

function statusPill(s){return s==='measured'?pill('measured','ok'):s==='expected'?pill('expected','info'):s==='broken'?pill('broken','bad'):s==='partial'?pill('partial','info'):pill(s||'untested','warn')}
function vtCell(v){if(!v)return pill('not checked','warn');var st=v.state==='works'?pill('works','ok'):v.state==='partial'?pill('partial','info'):v.state==='none'?pill('none available','bad'):pill('not tested','warn');
  return st+(v.version?'<div><b>'+esc(v.version)+'</b></div>':'')+(v.detail?'<div class="text-muted small">'+esc(v.detail)+'</div>':'')}
function loadCatalog(){q('/catalog').then(function(r){
  if(r.error){el('catalog').innerHTML=err(r.error);return}
  S.cat=r;var t=r.token||{};
  el('hdr').innerHTML='Version '+esc(r.version)+' &middot; host helper '+esc(r.helper)+' &middot; Morpheus API: '+(r.api&&r.api.user?pill('connected as '+r.api.user,'ok')+' <span class="text-muted">via '+esc(t.source||'')+'</span>':pill(r.api&&r.api.error?'not connected':'no credential set','bad')+(r.api&&r.api.error?' '+err(r.api.error):''));
  var fams=[];r.profiles.forEach(function(p){if(fams.indexOf(p.family)<0)fams.push(p.family)});
  el('fam').innerHTML='<option value="">All families</option>'+fams.map(function(f){return '<option>'+esc(f)+'</option>'}).join('');
  el('pProfile').innerHTML=opts(r.profiles,function(p){return p.id},function(p){return p.name});
  el('uOs').innerHTML=osOptions();
  drawCatalog();profileInfo();
  el('unsupported').innerHTML=(r.unsupported||[]).map(function(u){return esc(u.name||u)+(u.why?' <span class="text-muted">('+esc(u.why)+')</span>':'')}).join(', ');
})}
function osOptions(){var seen={},o='';(S.cat?S.cat.profiles:[]).forEach(function(p){if(p.osType&&!seen[p.osType]){seen[p.osType]=1;o+='<option>'+esc(p.osType)+'</option>'}});return o}
function drawCatalog(){var f=el('fam').value,h='<table class="table table-hover"><thead><tr><th>OS</th><th>Media</th><th>Hardware</th><th>Status</th><th>VirtIO drivers</th><th></th></tr></thead><tbody>';
  S.cat.profiles.filter(function(p){var vf=el('vtf').value;return (!f||p.family===f)&&(!vf||((p.virtio||{}).state||'untested')===vf)}).forEach(function(p){
    var n=p.native||{},o=p.overlay||{};
    var hw=['RAM '+n.memoryMB+' MB','disk '+n.diskGB+' GB',(o.cpuModel?'CPU '+o.cpuModel:'CPU host default'),'NIC '+(o.nicModel||n.nicType),'video '+(o.videoModel||'std')].concat(o.soundModel?['sound '+o.soundModel]:[]).join(', ');
    h+='<tr><td><b>'+esc(p.name)+'</b><div class="text-muted small">'+esc(p.family)+'</div>'+(p.install?'<div class="text-muted small">'+esc(p.install)+'</div>':'')+(p.requires?'<div class="text-muted small">Needs: '+esc(p.requires)+'</div>':'')+(p.console?'<div class="text-muted small">Console: '+esc(p.console)+'</div>':'')+'</td>'+
      '<td>'+(p.media==='free'?pill('free','ok')+(p.mediaUrl?'<div><a href="'+esc(p.mediaUrl)+'" target="_blank" rel="noopener">official download</a></div>':''):pill('bring your own','info'))+'</td>'+
      '<td class="text-muted">'+esc(hw)+'</td><td>'+statusPill(p.status)+(p.measured?'<div class="text-muted small">'+esc(p.measured)+'</div>':'')+'</td>'+
      '<td>'+vtCell(p.virtio)+'</td>'+
      '<td class="text-right"><button class="btn btn-default btn-sm" data-prov="'+esc(p.id)+'">Provision</button></td></tr>'});
  el('catalog').innerHTML=h+'</tbody></table>';
  each('[data-prov]',function(b){b.onclick=function(){el('pProfile').value=b.getAttribute('data-prov');profileInfo();show('provision')}})}
el('fam').onchange=drawCatalog;el('vtf').onchange=drawCatalog;

function prof(){var id=el('pProfile').value;return (S.cat?S.cat.profiles:[]).filter(function(p){return p.id===id})[0]}
function profileInfo(){var p=prof();if(!p)return;var n=p.native||{};el('pMem').value=n.memoryMB||512;el('pDisk').value=n.diskGB||8;el('pNic').value=n.nicType||'rtl8139';
  var o=p.overlay||{};el('pInfo').innerHTML='Overlay: '+esc(Object.keys(o).map(function(k){return k+'='+(typeof o[k]==='object'?JSON.stringify(o[k]):o[k])}).join(', '))+(p.install?'<br>Install: '+esc(p.install):'')+(p.mediaNote?'<br>Media: '+esc(p.mediaNote):'')+(p.console?'<br>Console: '+esc(p.console):'')+((p.native||{}).uefi?'<br>Boots with UEFI (OVMF, Secure Boot off).':'');}
el('pProfile').onchange=profileInfo;

function loadCtx(){el('pMsg').textContent='Loading clouds, networks and images...';q('/context').then(function(r){
  if(r.error){el('pMsg').innerHTML=err(r.error);return}
  S.ctx=r;el('pMsg').textContent='';
  el('pCluster').innerHTML=opts(r.clusters,function(c){return c.id},function(c){return c.name});
  el('pImage').innerHTML='<option value="">(none, attach later)</option>'+opts(r.images.filter(function(i){return i.status==='Active'}),function(i){return i.id},function(i){return i.name+' ['+i.imageType+']'});
  var hs=[];r.clusters.forEach(function(c){c.hosts.forEach(function(h){hs.push({id:h.id,name:h.name+' ('+c.name+')'})})});
  el('nHost').innerHTML=opts(hs,function(h){return h.id},function(h){return h.name});
  clusterChanged()})}
function clusterChanged(){var c=S.ctx.clusters.filter(function(x){return String(x.id)===el('pCluster').value})[0];if(!c)return;
  el('pHost').innerHTML=opts(c.hosts,function(h){return h.id},function(h){return h.name});
  el('pNet').innerHTML=opts(S.ctx.networks[String(c.zoneId)]||[],function(n){return n.id},function(n){return n.name})}
el('pCluster').onchange=clusterChanged;

el('pGo').onclick=function(){var b=this;b.disabled=true;el('pMsg').textContent='Submitting...';
  q('/provision',{profile:el('pProfile').value,name:el('pName').value.trim(),clusterId:el('pCluster').value,hostId:el('pHost').value,networkId:el('pNet').value,imageId:el('pImage').value,memoryMB:el('pMem').value,diskGB:el('pDisk').value,nicType:el('pNic').value}).then(function(r){
    b.disabled=false;if(r.error){el('pMsg').innerHTML=err(r.error);return}
    el('pMsg').textContent='Instance '+r.job.instanceId+' created. Following it...';el('pLog').style.display='';follow(r.job.id,el('pLog'),el('pMsg'))})};

function follow(id,pre,msg){q('/jobs',{id:id}).then(function(j){
  if(j.error){msg.innerHTML=err(j.error);return}
  pre.textContent=(j.log||[]).join(String.fromCharCode(10));msg.innerHTML=pill(j.state,j.state==='done'?'ok':j.state==='failed'?'bad':'info');
  if(j.state!=='done'&&j.state!=='failed')setTimeout(function(){follow(id,pre,msg)},4000)})}

function floppyOpts(curFile){var imgs=(S.ctx?S.ctx.images:[]).filter(function(i){return i.imageType==='raw'&&i.status==='Active'});
  return imgs.map(function(i){var sel=curFile&&curFile.split('/').indexOf(String(i.id))>=0;return '<option value="'+i.id+'"'+(sel?' selected':'')+'>'+esc(i.name)+'</option>'}).join('')}
el('vReload').onclick=function(){el('vms').textContent='Reading hosts...';(S.ctx?Promise.resolve():q('/context').then(function(c){if(!c.error)S.ctx=c})).then(function(){return q('/vms')}).then(function(r){
  if(r.error){el('vms').innerHTML=err(r.error);return}
  if(!r.vms.length){el('vms').innerHTML='<span class="text-muted">No lab VMs yet.</span>';return}
  var h='<table class="table table-hover"><thead><tr><th>VM</th><th>Profile</th><th>Instance</th><th>Host</th><th>Overlay</th><th></th></tr></thead><tbody>';
  r.vms.forEach(function(v){var a=v.applied||{};
    h+='<tr><td><b>'+esc(v.name||v.uuid)+'</b><div class="text-muted small">'+esc(v.uuid)+'</div></td><td>'+esc(v.profile||'-')+'</td><td>'+(v.instanceId?'#'+esc(v.instanceId)+' '+esc(v.instanceStatus||''):'-')+'</td><td>'+esc(v.host||'not defined')+'</td>'+
      '<td>'+(a.error?err(a.error):(a.time||a.at)?pill('applied','ok')+'<div class="text-muted small">'+esc(a.time||a.at)+' '+esc((a.changes||[]).join(', '))+'</div>':pill('not applied yet','warn'))+'</td>'+
      '<td>'+(v.instanceId?'<button class="btn btn-default btn-sm" data-re="'+v.instanceId+'">Re-apply</button> <button class="btn btn-default btn-sm" data-fg="'+v.instanceId+'">Remove overlay</button>'+
        '<div class="lol-bar">Floppy A: <select class="form-control input-sm" style="display:inline-block;width:auto" id="fl'+v.instanceId+'"><option value="">(empty)</option>'+floppyOpts(v.overlay&&v.overlay.floppy&&v.overlay.floppy.file)+'</select>'+
        '<label><input type="checkbox" id="fb'+v.instanceId+'"'+(v.overlay&&v.overlay.floppy&&v.overlay.floppy.boot?' checked':'')+'> boot from it</label>'+
        '<button class="btn btn-default btn-sm" data-fl="'+v.instanceId+'">Set</button></div>'+
        '<div class="lol-bar">Type into VM: <input type="text" class="form-control input-sm" style="width:260px" autocomplete="off" spellcheck="false" id="tx'+v.instanceId+'" placeholder="product key, command...">'+
        '<label><input type="checkbox" id="te'+v.instanceId+'"> then Enter</label><button class="btn btn-default btn-sm" data-tx="'+v.instanceId+'">Type</button></div>':'')+'</td></tr>'});
  el('vms').innerHTML=h+'</tbody></table>';
  each('[data-re]',function(b){b.onclick=function(){b.disabled=true;q('/reapply',{instanceId:b.getAttribute('data-re')}).then(function(x){b.disabled=false;b.insertAdjacentHTML('afterend',' '+(x.error?err(x.error):pill('re-applied','ok')))})}});
  each('[data-fl]',function(b){b.onclick=function(){var id=b.getAttribute('data-fl');b.disabled=true;q('/floppy',{instanceId:id,imageId:el('fl'+id).value,boot:el('fb'+id).checked}).then(function(x){b.disabled=false;b.insertAdjacentHTML('afterend',' '+(x.error?err(x.error):pill('ok','ok')+' <span class="text-muted">'+esc(x.note||'')+'</span>'))})}});
  each('[data-tx]',function(b){b.onclick=function(){var id=b.getAttribute('data-tx'),t=el('tx'+id).value;if(!t&&!el('te'+id).checked)return;b.disabled=true;b.textContent='Typing...';
    q('/typeText',{instanceId:id,text:t,enter:el('te'+id).checked}).then(function(x){b.disabled=false;b.textContent='Type';
      b.insertAdjacentHTML('afterend',' '+(x.error?err(x.error):pill('typed '+x.typed+' keys','ok')+(x.skipped&&x.skipped.length?' <span class="text-muted">skipped: '+esc(x.skipped.join(' '))+'</span>':'')));if(!x.error)el('tx'+id).value=''})}});
  each('[data-fg]',function(b){b.onclick=function(){b.disabled=true;q('/forget',{instanceId:b.getAttribute('data-fg')}).then(function(x){b.insertAdjacentHTML('afterend',' '+(x.error?err(x.error):pill('removed','ok')))})}});
})};

function loadMediaHosts(){S.mh=1;el('nMsg').textContent='Checking which hosts can see the NAS folder...';q('/mediaHosts').then(function(r){
  if(r.error){el('nMsg').innerHTML=err(r.error);return}
  if(!r.nasPath){el('nMsg').innerHTML=err(r.error||'No media source set in the plugin settings.');return}
  var hs=r.hosts||[],ok=hs.filter(function(h){return h.nas});
  el('nHost').innerHTML=hs.map(function(h){return '<option value="'+h.id+'"'+(h.nas?'':' disabled')+'>'+esc(h.name)+(h.nas?'':' (no '+r.nasPath+')')+'</option>'}).join('');
  if(ok.length){el('nHost').value=String(ok[0].id);el('nMsg').textContent='Source: '+(r.source||r.nasPath)+' (mounted on '+ok.length+' of '+hs.length+' hosts).'}
  else el('nMsg').innerHTML=err('No HVM host has '+r.nasPath+'. Add the share in Morpheus (cluster > Storage > Data Stores > Add) and pick it as Media datastore.');
})}
el('nList').onclick=function(){el('nMsg').textContent='Listing...';q('/nasList',{hostId:el('nHost').value}).then(function(r){
  if(r.error){el('nMsg').innerHTML=err(r.error);el('nFiles').innerHTML='';return}
  el('nMsg').textContent=r.files.length+' files under '+r.root;
  var h='<table class="table table-hover"><thead><tr><th>File</th><th>Size</th><th>Image name</th><th>OS type</th><th></th></tr></thead><tbody>';
  r.files.forEach(function(f,i){var nm=f.path.split('/').pop().split('.').slice(0,-1).join('.').split(' ').join('-').slice(0,60);
    h+='<tr><td>'+esc(f.path)+'</td><td>'+esc(f.sizeMB)+' MB</td><td><input type="text" class="form-control input-sm" id="nn'+i+'" value="legacy-'+esc(nm)+'"></td><td><select class="form-control input-sm" id="no'+i+'">'+osOptions()+'</select></td><td><button class="btn btn-default btn-sm" data-imp="'+i+'">Import</button></td></tr>'});
  el('nFiles').innerHTML=h+'</tbody></table>';S.nas=r.files;
  each('[data-imp]',function(b){b.onclick=function(){var i=+b.getAttribute('data-imp');b.disabled=true;
    q('/importNas',{hostId:el('nHost').value,path:S.nas[i].path,name:el('nn'+i).value.trim(),osType:el('no'+i).value,uefi:el('mUefi').checked}).then(function(x){
      if(x.error){b.disabled=false;b.insertAdjacentHTML('afterend',' '+err(x.error));return}S.jobs[x.job.id]=1;drawJobs()})}});
})};
el('uGo').onclick=function(){el('uMsg').textContent='Submitting...';q('/importUrl',{url:el('uUrl').value.trim(),name:el('uName').value.trim(),osType:el('uOs').value,uefi:el('mUefi').checked}).then(function(r){
  el('uMsg').innerHTML=r.error?err(r.error):'Image '+esc(r.image.id)+' created; Morpheus is copying it. Check Library > Virtual Images.'})};
function drawJobs(){q('/jobs').then(function(r){if(r.error)return;var js=(r.jobs||[]).filter(function(j){return S.jobs[j.id]});
  el('jobs').innerHTML=js.length?js.map(function(j){return '<div>'+esc(j.name)+' '+pill(j.state,j.state==='done'?'ok':j.state==='failed'?'bad':'info')+' <span class="text-muted">'+esc((j.log||[]).slice(-1)[0]||'')+'</span></div>'}).join(''):'None.';
  if(js.some(function(j){return j.state!=='done'&&j.state!=='failed'}))setTimeout(drawJobs,5000)})}

el('hReload').onclick=function(){el('hosts').textContent='Asking each host through its agent...';q('/hosts').then(function(r){
  if(r.error){el('hosts').innerHTML=err(r.error);return}
  var h='<table class="table table-hover"><thead><tr><th>Host</th><th>Cluster</th><th>Helper</th><th>Service</th><th>Overlays</th><th></th></tr></thead><tbody>';
  r.hosts.forEach(function(x){var cur=x.version===r.bundled;
    h+='<tr><td>'+esc(x.name)+'</td><td>'+esc(x.cluster)+'</td><td>'+(x.error?err(x.error):x.version==='none'?pill('not installed','warn'):pill(x.version,cur?'ok':'warn')+(cur?'':' <span class="text-muted">bundled '+esc(r.bundled)+'</span>'))+'</td>'+
      '<td>'+(x.active?pill(x.active,x.active==='active'?'ok':'bad'):'')+'</td><td>'+esc(x.overlays==null?'':x.overlays)+'</td><td><button class="btn btn-default btn-sm" data-ih="'+x.id+'">Install / update</button></td></tr>'});
  el('hosts').innerHTML=h+'</tbody></table>';
  each('[data-ih]',function(b){b.onclick=function(){install(b.getAttribute('data-ih'),b)}})})};
function install(hostId,b){if(b)b.disabled=true;el('hMsg').textContent='Running through the Morpheus agent...';q('/installHelper',{hostId:hostId}).then(function(r){
  if(b)b.disabled=false;if(r.error){el('hMsg').innerHTML=err(r.error);return}
  el('hMsg').textContent='Done (helper '+r.version+').';el('hOut').style.display='';
  el('hOut').textContent=Object.keys(r.results).map(function(k){var x=r.results[k];return k+': '+(x.ok?'ok':'FAILED')+String.fromCharCode(10)+(x.out||'')+(x.err?String.fromCharCode(10)+x.err:'')}).join(String.fromCharCode(10,10));
  el('hReload').click()})}
el('hAll').onclick=function(){install(null,el('hAll'))};

function loadSetup(){el('sMsg').textContent='Checking...';q('/setup').then(function(r){el('sMsg').textContent='';if(r.error){el('sMsg').innerHTML=err(r.error);return}
  el('s1').innerHTML=r.mediaDatastore?pill('ok','ok'):pill('to do','warn');el('s1x').textContent=r.mediaDatastore||'not set in plugin settings';
  el('s2').innerHTML=pill('check','info');
  el('s3').innerHTML=r.plan?pill('ok','ok'):pill('to do','warn');
  el('s3x').innerHTML=r.plan?'Plan '+esc(r.plan.id)+' on '+esc((r.plan.zones||[]).join(', ')||'no cloud'):'<button class="btn btn-primary btn-sm" id="sPlan">Create Legacy OS Lab plan</button>';
  if(!r.plan)el('sPlan').onclick=function(){el('sPlan').disabled=true;el('sMsg').textContent='Creating the plan...';q('/createPlan').then(function(x){if(x.error){el('sMsg').innerHTML=err(x.error);el('sPlan').disabled=false;return}loadSetup()})}})}
el('sReload').onclick=loadSetup;el('s2go').onclick=function(e){e.preventDefault();var a=document.querySelector('[data-tab="hosts"]');if(a)a.click()};
loadSetup();
loadCatalog();
})();
'''
}
