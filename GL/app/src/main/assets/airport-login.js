(function(){
'use strict';
if(window.__airportDiagInstalled)return;window.__airportDiagInstalled=true;
const diagManual=window.__airportManualDiag===true;delete window.__airportManualDiag;
const diagAuto=window.__airportCopy===true;
function diagText(e){const t=(e.innerText||e.textContent||'').trim();return /^(公告|通知|一键订阅|复制订阅地址|个人中心|订阅访问凭证|启用|关闭|×|✕|×|X|☰|≡|Notice|Announcement|Close)$/i.test(t)?t:''}
function diagNode(e){
 if(!e||e.nodeType!==1)return '';
 const tag=/^(div|section|article|dialog|main|aside|nav|header|footer|button|a|span|i|svg|path|li|ul|h[1-6]|input|form|body|html)$/i.test(e.tagName)?e.tagName.toLowerCase():'element';
 if(tag==='input'||tag==='form')return '<'+tag+'>';
 const classes=(e.getAttribute('class')||'').split(/\s+/).filter(c=>/^(?:(?:ant|adm|am|van|el|swal2|layui|modal|dialog|popup|overlay|backdrop|notice|announcement|btn|icon|fa|mdi|nav|sidebar|theme|close|header|menu|offcanvas|drawer|mask)(?:[-_]+(?:modal|dialog|popup|overlay|backdrop|notice|announcement|btn|button|icon|nav|sidebar|theme|close|header|menu|offcanvas|drawer|mask|body|content|wrapper|wrap|title|toggle|bars|sun|moon|fade|show|in|out|open|container|panel|primary|active|hidden|dialogue))*)$/i.test(c)).slice(0,6);
 const attrs=[];const role=e.getAttribute('role');if(/^(dialog|alertdialog|button|navigation|menu|menuitem|banner|presentation)$/.test(role||''))attrs.push('role="'+role+'"');
 if(e.getAttribute('aria-modal')==='true')attrs.push('aria-modal="true"');if(e.getAttribute('aria-hidden')==='true')attrs.push('aria-hidden="true"');if(e.disabled)attrs.push('disabled');
 for(const k of ['aria-label','title']){const v=e.getAttribute(k);if(/^(关闭|公告|通知|菜单|主题|切换主题|关闭公告|Close|Close dialog|Menu|Theme|Toggle theme|Announcement|Notice)$/i.test(v||''))attrs.push(k+'="'+v+'"')}
 if(classes.length)attrs.push('class="'+classes.join(' ')+'"');
 const r=e.getBoundingClientRect(),s=getComputedStyle(e);return '<'+tag+(attrs.length?' '+attrs.join(' '):'')+'>'+diagText(e)+' ['+[r.left,r.top,r.width,r.height].map(Math.round).join(',')+' '+s.position+' '+s.visibility+' '+s.pointerEvents+']';
}
function diagPath(e){const out=[];for(let n=e;n&&n.nodeType===1&&out.length<5&&n!==document.body;n=n.parentElement)out.push(diagNode(n));return out.join(' ← ')}
let diagCount=0;
function diagSend(kind,detail){if((!diagManual&&!diagAuto)||diagCount>=100)return;diagCount++;try{AirportResult.deliver('__DIAG__'+JSON.stringify({t:Date.now(),kind,detail:String(detail||'').slice(0,1200)}))}catch(e){}}
// Debug-only network response diagnostics; credentials and full URLs are redacted before native delivery.\nfunction installNetworkDiagnostics(){
 if(window.__airportNetworkDiagInstalled)return;window.__airportNetworkDiagInstalled=true;
 const relevant=/(?:subscribe|subscription|credential|auth|login|token|user.?info|userinfo)/i;
 function safePath(raw){
  try{
   const u=new URL(String(raw||''),location.href);
   let p=u.pathname||'/';
   p=p.replace(/\b[A-Z0-9._~-]{24,}\b/gi,'[segment-hidden]').replace(/[\w.+-]+@[\w.-]+\.[A-Z]{2,}/gi,'[email-hidden]');
   return p.slice(0,220);
  }catch(e){return String(raw||'').split('?')[0].slice(0,220)}
 }
 function safeBody(raw){
  let s=String(raw==null?'':raw);
  s=s.replace(/(["']?(?:auth_data|password|passwd|subscribe_url|token|access_token|refresh_token|authorization|cookie|set-cookie)["']?\s*[:=]\s*)(?:"[^"]*"|'[^']*'|[^,\s}&]+)/gi,'$1"[已隐藏]"');
  s=s.replace(/\bBearer\s+[A-Za-z0-9._~+/=-]+/gi,'Bearer [已隐藏]');
  s=s.replace(/https?:\/\/[^\s"'<>]+/gi,'[链接已隐藏]');
  s=s.replace(/[\w.+-]+@[\w.-]+\.[A-Z]{2,}/gi,'[邮箱已隐藏]');
  return s.slice(0,800);
 }
 function record(method,url,status,body){
  const path=safePath(url);if(!relevant.test(path))return;
  diagSend('接口响应',JSON.stringify({method:String(method||'GET').toUpperCase(),path,status:Number(status)||0,responsePreview:safeBody(body)}));
 }
 if(typeof window.fetch==='function'){
  const originalFetch=window.fetch;
  window.fetch=function(){
   const args=arguments,req=args[0],init=args[1]||{};
   let url='';try{url=typeof req==='string'?req:(req&&req.url)||''}catch(e){}
   const method=init.method||(req&&req.method)||'GET';
   return originalFetch.apply(this,args).then(function(response){
    try{const copy=response.clone();copy.text().then(body=>record(method,url,response.status,body)).catch(()=>record(method,url,response.status,''))}
    catch(e){record(method,url,response.status,'[响应体不可读取]')}
    return response;
   },function(error){record(method,url,0,'请求失败：'+(error&&error.message||'网络错误'));throw error});
  };
 }
 if(window.XMLHttpRequest&&XMLHttpRequest.prototype){
  const proto=XMLHttpRequest.prototype,originalOpen=proto.open,originalSend=proto.send;
  proto.open=function(method,url){this.__airportDiagMethod=method;this.__airportDiagUrl=url;return originalOpen.apply(this,arguments)};
  proto.send=function(){
   if(!this.__airportDiagListener){
    this.__airportDiagListener=true;
    this.addEventListener('loadend',function(){
     let body='';try{body=this.responseType===''||this.responseType==='text'?this.responseText:(typeof this.response==='string'?this.response:JSON.stringify(this.response))}catch(e){body='[响应体不可读取]'}
     record(this.__airportDiagMethod,this.__airportDiagUrl,this.status,body);
    });
   }
   return originalSend.apply(this,arguments);
  };
 }
}
if(diagManual||diagAuto)installNetworkDiagnostics();
let diagPrev='';
function diagSnapshot(){
 const rows=[];
 for(const e of document.querySelectorAll('dialog,[role="dialog"],[role="alertdialog"],[aria-modal="true"],[class*="modal"],[class*="dialog"],[class*="popup"],[class*="overlay"],[class*="mask"],button,[role="button"]')){
  if(e.closest('input,form')||e.getClientRects().length===0)continue;
  const s=getComputedStyle(e);if(s.visibility!=='visible'||s.display==='none')continue;
  const marker=diagText(e)||/^(关闭|Close|Close dialog)$/i.test(e.getAttribute('aria-label')||'');
  if(marker||e.matches('dialog,[role="dialog"],[role="alertdialog"],[aria-modal="true"]')||/fixed|absolute/.test(s.position))rows.push(diagNode(e));
  if(rows.length>=8)break;
 }
 const data=rows.join('\n')||'无可见候选';if(diagPrev!==data){diagPrev=data;diagSend('页面候选',data)}
}
if(diagManual||diagAuto){
 diagSend('页面载入',diagManual?'手动':'自动');
 document.addEventListener('click',e=>{let n=e.target;if(!n||!n.closest||n.closest('input,textarea,select,[contenteditable]'))return;diagSend(e.isTrusted?'实际点击':'脚本点击',diagPath(n));setTimeout(diagSnapshot,400)},true);
 addEventListener('hashchange',()=>{diagSend('页面切换','');setTimeout(diagSnapshot,350)});
 setInterval(diagSnapshot,850);
}
if(diagManual)return;

const cfg=window.__airportCredentials;if(!cfg||window.__airportRunning)return;window.__airportRunning=true;delete window.__airportCredentials;
let resumed=false;try{resumed=sessionStorage.getItem('__airportSubmitted')==='1'}catch(e){}
let done=false,busy=false,submitted=resumed,closed=false,arrived=0,captchaAsked=false,captchaAt=0,captchaRetried=false;const singleSync=!!window.__airportSingleSync;delete window.__airportSingleSync;const moneyMode=!!window.__airportMoney;delete window.__airportMoney;const batchMode=!!window.__airportBatch;delete window.__airportBatch;const copyMode=!!window.__airportCopy;delete window.__airportCopy;let opened=false,clicked=false,infoSaved=false,infoOk=false;let copied=false,subUrl='',subPhase='',subAt=0,copyTries=0,menuAt=0,menuTries=0,credAt=0,credClicked=0,navAt=0,navHash=false,navMenu=false,hamAt=0,annTries=0;function accept(v){if(done||!clicked)return false;try{v=String(v||'').trim();if(!/^https?:\/\/[^\s]+$/i.test(v))return false;if(window.AirportResult&&AirportResult.copySubscription(v)){copied=true;subUrl=v;subPhase='verify';subAt=Date.now();status('订阅地址已写入剪贴板');return true}}catch(e){}return false}if(copyMode){try{Object.defineProperty(navigator,'clipboard',{configurable:true,value:{writeText:v=>accept(v)?Promise.resolve():Promise.reject(new Error('复制失败'))}})}catch(e){}document.addEventListener('copy',e=>{try{const v=String(getSelection()||'')||(document.activeElement&&document.activeElement.value)||'';if(accept(v)){e.clipboardData&&e.clipboardData.setData('text/plain',v);e.preventDefault()}}catch(x){}},true);const orig=document.execCommand.bind(document);document.execCommand=function(cmd,...args){if(String(cmd).toLowerCase()==='copy'){const v=String(getSelection()||'')||(document.activeElement&&document.activeElement.value)||'';if(accept(v))return true}return orig(cmd,...args)};}const start=Date.now();
const banner=document.createElement('div');banner.style.cssText='position:fixed;bottom:0;left:0;right:0;z-index:2147483647;background:#111;color:#90ee90;padding:8px;font:13px sans-serif;white-space:pre-wrap';document.documentElement.append(banner);
let lastStatus='';function status(s,error){banner.textContent='机场登录：'+s;banner.style.color=error?'#ff7777':'#90ee90';const k=(error?'E':'N')+s;if(k!==lastStatus){lastStatus=k;diagSend('自动状态',String(s).replace(/^(失败[：:]).*$/,'$1流程终止'));try{AirportResult.deliver('__STATUS__'+JSON.stringify({text:s,error:!!error}))}catch(e){}}}
function stop(s,error){if(done)return;done=true;try{sessionStorage.removeItem('__airportSubmitted')}catch(e){}clearInterval(timer);cfg.a='';cfg.p='';status(s,error)}
function visible(e){const r=e.getBoundingClientRect();return r.width>0&&r.height>0&&!e.disabled}
function setVal(el,value){const set=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set;set.call(el,value);el.dispatchEvent(new Event('input',{bubbles:true}));el.dispatchEvent(new Event('change',{bubbles:true}))}
function parse(text){
 const unitRe='([\\d,.]+)\\s*(TB|GB|MB|KB|B)';
 const pick=(labels)=>{const m=text.match(new RegExp('(?:'+labels+')\\s*[：:]?\\s*'+unitRe,'i'));return m?[Number(m[1].replace(/,/g,'')),m[2].toUpperCase()]:null};
 const factors={B:1,KB:1024,MB:1024**2,GB:1024**3,TB:1024**4};
 const rem=pick('剩余流量|可用流量|剩余'),totalFound=pick('总流量|流量总计|总量|套餐流量'),usedFound=pick('已使用流量|已用流量|已使用|已用');
 const date=text.match(/(?:到期时间|到期日期|过期时间|过期日期|有效期至|有效期|到期|过期)\s*[：:]?\s*(\d{4}[-\/.年]\d{1,2}[-\/.月]\d{1,2}日?|长期有效|永久有效|已过期)/);
 if(rem&&!totalFound){const bytes=rem[0]*factors[rem[1]],exp=(text.match(/(\d{4}[-/]\d{1,2}[-/]\d{1,2})\s*(?:到期|过期)/)||[])[1]||(date?date[1]:'—'),today=text.match(/今日已用\s*[：:]?\s*([\d,.]+)\s*(TB|GB|MB|KB|B)/i);if(Number.isFinite(bytes)){const data={remaining:bytes,expiry:exp};if(today)data.today=Number(today[1].replace(/,/g,''))*factors[today[2].toUpperCase()];return '__REMAINING__'+JSON.stringify(data)}}
 if(totalFound&&(usedFound||rem)){const t=totalFound[0]*factors[totalFound[1]],u=usedFound?usedFound[0]*factors[usedFound[1]]:Math.max(0,t-rem[0]*factors[rem[1]]);if(Number.isFinite(t)&&Number.isFinite(u)&&t>0){const expiry=date?date[1].replace(/[年月.]/g,'/').replace(/日$/,''): '—';return '到期：'+expiry+'\n剩余：'+(Math.max(0,t-u)/1024**3).toFixed(2)+' GB · 已用：'+(u/1024**3).toFixed(2)+' GB / 总量：'+(t/1024**3).toFixed(2)+' GB'}}const d=text.match(/(?:于\s*)?(\d{4}[\/-]\d{1,2}[\/-]\d{1,2})\s*到期/);const v=text.match(/已用\s*([\d,.]+)\s*(B|KB|MB|GB|TB)\s*[/／]\s*总(?:计|量)\s*([\d,.]+)\s*(B|KB|MB|GB|TB)/i);const known=text.match(/(?:流量已用[完尽]|流量已耗尽|流量用完|流量已用完|剩余流量不足|套餐已过期|订阅已过期)/);const expiry=d?d[1]:/长期有效/.test(text)?'长期有效':/已过期/.test(text)?'已过期':'—';if(!v)return known?'__QUOTA_SITE__'+known[0]:null;const unit={B:1/1024,KB:1,MB:1024,GB:1048576,TB:1073741824},used=Number(v[1].replace(/,/g,''))*unit[v[2].toUpperCase()],total=Number(v[3].replace(/,/g,''))*unit[v[4].toUpperCase()];if(!Number.isFinite(used)||!Number.isFinite(total))return null;const snippet=v[0];if(used>=total&&total>0)return '__QUOTA_SITE__'+(known?known[0]+' · ':'')+snippet;return '到期：'+expiry+'\n剩余：'+(Math.max(0,total-used)/1048576).toFixed(2)+' GB · 已用：'+v[1]+' '+v[2]+' / 总量：'+v[3]+' '+v[4]}
let trafficAt=0,quota='',lastRows='',stable=0,ordersAt=0,orderLast='',orderStable=0;
function trafficStep(){const now=Date.now();if(!/^#\/traffic(?:[/?]|$)/.test(location.hash)&&now-trafficAt<8000)return;const counts={};let observed=false;for(const tr of document.querySelectorAll('table tbody tr')){const td=tr.querySelectorAll('td');if(td.length<5)continue;const d=td[0].textContent.trim().match(/^(\d{4})[/-](\d{1,2})[/-](\d{1,2})$/),v=td[4].textContent.trim().match(/^([\d,.]+)\s*(B|KB|MB|GB|TB)$/i);if(!d||!v)continue;const n=Number(v[1].replace(/,/g,''))*1024**['B','KB','MB','GB','TB'].indexOf(v[2].toUpperCase());if(!Number.isFinite(n))continue;const day=d[1]+'-'+d[2].padStart(2,'0')+'-'+d[3].padStart(2,'0');counts[day]=(counts[day]||0)+n;observed=true}const packed=JSON.stringify(Object.fromEntries(Object.entries(counts).sort().slice(-45)));if(observed){if(lastRows===packed)stable++;else stable=0;lastRows=packed}if(stable<2&&now-trafficAt<10000)return;if(observed)AirportResult.deliver('__TRAFFIC__'+packed);else status('未读取到流量明细，保留原统计',true);if(singleSync)return beginOrders();AirportResult.deliver(quota);return stop('套餐信息已读取',false)}
function beginOrders(){ordersAt=Date.now();status('正在读取已完成订单…');location.hash='/order'}
function orderStep(){const now=Date.now();if(!/^#\/order(?:[/?]|$)/.test(location.hash)&&now-ordersAt<9000)return;const rows=[];function add(text,id,amountCell){if(!/已完成/.test(text))return;const dm=text.match(/(\d{4})[-/](\d{2})[-/](\d{2})\s+(\d{2}:\d{2}(?::\d{2})?)/),am=amountCell.match(/(?:[¥￥]\s*)?(\d[\d,]*\.\d{2})/);if(!dm||!am)return;const cents=Math.round(Number(am[1].replace(/,/g,''))*100);if(!Number.isSafeInteger(cents)||cents<0)return;const day=dm[1]+'-'+dm[2]+'-'+dm[3];rows.push({id:id||day+' '+dm[4]+' '+cents,date:day,time:dm[4],cents,kind:'order',basis:'created',status:'已完成'})}for(const tr of document.querySelectorAll('table tbody tr')){const td=tr.querySelectorAll('td');if(td.length>=5)add(tr.innerText||tr.textContent,td[0].textContent.trim(),td[2].textContent.trim())}for(const el of document.querySelectorAll('.am-list-item')){const a=el.querySelector('a[href*="/order/"]'),extra=el.querySelector('.am-list-extra');add(el.innerText||el.textContent,a?a.getAttribute('href'):'',extra?extra.textContent:'')}const unique=[...new Map(rows.map(x=>[x.id,x])).values()];const packed=JSON.stringify(unique);if(packed===orderLast)orderStable++;else orderStable=0;orderLast=packed;const empty=!!document.querySelector('.ant-empty-description')||/暂无(?:订单|数据)|No data/i.test(document.body.innerText||'');if((!unique.length&&!empty||orderStable<2)&&now-ordersAt<11000)return;if(unique.length||empty)AirportResult.deliver('__ORDERS__'+JSON.stringify({rows:unique,at:Date.now(),partial:true}));else if(!singleSync)return stop('失败：订单同步未确认，保留旧金额记录',true);else status('订单同步未确认，保留旧金额记录',true);if(singleSync){AirportResult.deliver(quota);return stop('套餐同步结束',false)}return stop('已完成订单同步',false)}

function readClip(){try{if(window.AirportResult&&AirportResult.readClipboard){const v=AirportResult.readClipboard();return v?String(v):''}}catch(e){}return ''}
function isDisabled(el){try{if(!el)return true;if(el.disabled)return true;if(((el.getAttribute&&el.getAttribute('aria-disabled'))||'')==='true')return true;const c=((el.getAttribute&&el.getAttribute('class'))||'')+'';if(/disabled/i.test(c))return true;const st=getComputedStyle(el);if(st.pointerEvents==='none'||parseFloat(st.opacity)<0.5||st.cursor==='not-allowed')return true}catch(e){}return false}
function onscreen(e){try{const r=e.getBoundingClientRect();return r.width>0&&r.height>0&&r.right>-2&&r.left<innerWidth+2&&r.bottom>-2&&r.top<innerHeight+2}catch(x){return false}}
function findEl(rx,scope,onlyOn){const root=scope||document;return [...root.querySelectorAll('button,a,[role=button],li,div,span')].filter(visible).filter(e=>onlyOn?onscreen(e):true).filter(e=>{const t=(e.innerText||e.textContent||'').trim();return rx.test(t)&&t.length<40}).sort((a,b)=>{const pa=(a.tagName==='BUTTON'||a.tagName==='A'||(a.getAttribute&&a.getAttribute('role')==='button'))?0:1;const pb=(b.tagName==='BUTTON'||b.tagName==='A'||(b.getAttribute&&b.getAttribute('role')==='button'))?0:1;if(pa!==pb)return pa-pb;const ra=a.getBoundingClientRect(),rb=b.getBoundingClientRect();return ra.width*ra.height-rb.width*rb.height})[0]||null}
function hitTest(x,y){try{return document.elementFromPoint(x,y)}catch(e){return null}}
function overlayRoot(node){try{let e=node,best=null;while(e&&e!==document.documentElement){const r=e.getBoundingClientRect();if(r.width>innerWidth*0.45&&r.height>innerHeight*0.25)best=e;e=e.parentElement}return best||(node&&node.parentElement)||null}catch(e){return null}}
function pickClose(root){try{const r=root.getBoundingClientRect();const out=[];for(const el of root.querySelectorAll('*')){if(!visible(el))continue;const b=el.getBoundingClientRect();if(b.width<=0||b.height<=0)continue;if(b.width>r.width*0.6||b.height>r.height*0.6)continue;const t=(el.innerText||el.textContent||'').trim();const meta=((el.getAttribute('class'))||'')+' '+((el.getAttribute('aria-label'))||'')+' '+((el.getAttribute('title'))||'')+' '+((el.getAttribute('data-testid'))||'');let sc=0;if(/^[×✕✖xX✗✘]$/.test(t))sc+=10;if(/close|dismiss|cancel|关闭|取消/i.test(meta))sc+=8;if(b.width<=64&&b.height<=64)sc+=3;const cx=b.left+b.width/2,cy=b.top+b.height/2;if(cx>r.left+r.width*0.55&&cy<r.top+Math.max(180,r.height*0.45))sc+=6;if(sc>=9)out.push({el:el,s:sc,cx:cx,cy:cy})}out.sort((a,b)=>b.s-a.s);return out[0]||null}catch(e){return null}}
function announcement(){try{const vw=innerWidth,vh=innerHeight;let best=null;for(const el of document.querySelectorAll('div,section,article,dialog,aside,main,ul,form')){const t=el.innerText||el.textContent||'';if(!t||t.length>6000)continue;if(!/公告|通知|Announcement|Notice/i.test(t))continue;if(!visible(el))continue;const r=el.getBoundingClientRect();const area=r.width*r.height;if(area<vw*vh*0.1)continue;const c=pickClose(el);if(!c)continue;if(!best||area<best.area)best={el:el,c:c,area:area}}if(best)return best;let mk=null;for(const el of document.querySelectorAll('div,section')){if(!visible(el))continue;const st=getComputedStyle(el);if(!/fixed|absolute/.test(st.position))continue;const r=el.getBoundingClientRect();const z=parseInt(st.zIndex||'0',10)||0;if(r.width<vw*0.85||r.height<vh*0.7||z<5)continue;const area=r.width*r.height;if(!mk||area>mk.area)mk={el:el,c:null,area:area}}return mk}catch(e){return null}}
function closeAnn(){try{for(const el of document.querySelectorAll('.ant-modal-wrap[role="dialog"]')){if(!copyVisible(el))continue;const mask=el.parentElement&&el.parentElement.querySelector(':scope > .ant-modal-mask');if(!mask||!copyVisible(mask))continue;const close=el.querySelector('.ant-modal-content button.ant-modal-close[aria-label="Close"]');if(close&&copyVisible(close)&&!isDisabled(close)){close.click();return true}}const ov=announcement();if(!ov)return false;if(ov.c&&ov.c.el){try{AirportResult.touch(ov.c.cx,ov.c.cy);return true}catch(e){}}const r=ov.el.getBoundingClientRect();const pts=[[innerWidth/2,Math.max(6,r.top-16)],[innerWidth/2,Math.min(innerHeight-6,r.bottom+16)],[Math.max(6,r.left-16),innerHeight/2],[6,Math.max(6,r.top-16)]];for(const pt of pts){const inside=pt[0]>r.left-2&&pt[0]<r.right+2&&pt[1]>r.top-2&&pt[1]<r.bottom+2;if(inside)continue;if(pt[0]<3||pt[0]>innerWidth-3||pt[1]<3||pt[1]>innerHeight-3)continue;try{AirportResult.touch(pt[0],pt[1]);return true}catch(e){}}try{document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',code:'Escape',keyCode:27,which:27,bubbles:true}));return true}catch(e){}return false}catch(e){return false}}
const copyDialogSelector='dialog[open],[role="dialog"],[role="alertdialog"],[aria-modal="true"],.modal.show,.modal.in,.modal-dialog,.ant-modal,.am-modal,.adm-modal,.van-dialog,.el-dialog,.swal2-popup,.layui-layer-dialog';
const copyCloseSelector='button,a,[role="button"],[data-dismiss="modal"],[data-bs-dismiss="modal"],.btn-close,.modal-close,.ant-modal-close,.am-modal-close,.adm-modal-close,.van-dialog__close-icon,.el-dialog__headerbtn,.swal2-close,.layui-layer-close';
function copyVisible(el){
 if(!el.isConnected||!onscreen(el))return false;
 for(let n=el;n;n=n.parentElement){const st=getComputedStyle(n);if(n.hidden||n.getAttribute('aria-hidden')==='true'||st.display==='none'||st.visibility==='hidden'||st.visibility==='collapse'||Number(st.opacity)===0&&st.opacity!=='')return false}
 return true;
}
function copyAnnouncement(){
 // The dashboard's Ant modal can be untitled or have its text inside an iframe.
 for(const el of document.querySelectorAll('.ant-modal-wrap[role="dialog"]')){
  if(!copyVisible(el))continue;
  const mask=el.parentElement.querySelector(':scope > .ant-modal-mask');
  if(!mask||!copyVisible(mask))continue;
  const close=el.querySelector('.ant-modal-content button.ant-modal-close[aria-label="Close"]');
  if(!close)return {el,close:null};
  const r=close.getBoundingClientRect(),hit=hitTest(r.left+r.width/2,r.top+r.height/2);
  return {el,close:copyVisible(close)&&!isDisabled(close)&&hit&&(hit===close||close.contains(hit))?close:null};
 }

 for(const el of document.querySelectorAll(copyDialogSelector)){
  if(!copyVisible(el)||el.contains(banner)||el.closest('header,nav,[role="banner"],[role="navigation"]')||!/公告|通知|\b(?:announcement|notice)\b/i.test((el.innerText||el.textContent||'')+' '+(el.getAttribute('aria-label')||'')))continue;
  const close=[...el.querySelectorAll(copyCloseSelector)].find(b=>{
   if(!copyVisible(b)||isDisabled(b))return false;
   const meta=['aria-label','title','class','data-testid'].map(k=>b.getAttribute(k)||'').join(' ');
   if(/theme|dark.mode|light.mode|sun|moon|主题|深色|浅色/i.test(meta))return false;
   return /^[×✕✖xX]$/.test((b.innerText||b.textContent||'').trim())||/关闭|\b(?:close|dismiss)\b/i.test(meta)||b.matches('[data-dismiss="modal"],[data-bs-dismiss="modal"],.el-dialog__headerbtn');
  });
  return {el,close};
 }
 return null;
}
let copyAnnSince=0,copyAnnClick=0,lastAnnDiag='';
function waitCopyAnnouncement(){
 const ov=copyAnnouncement(),now=Date.now();
 const next=ov?(diagNode(ov.el)+' | '+(ov.close?diagNode(ov.close):'未匹配关闭按钮')):'未匹配公告弹层';
 if(next!==lastAnnDiag){lastAnnDiag=next;diagSend('公告匹配',next)}
 if(!ov){if(copyAnnSince)status('公告遮罩已消失');copyAnnSince=0;copyAnnClick=0;return false}
 if(!copyAnnSince)copyAnnSince=now;
 if(now-copyAnnSince>10000){stop('失败：公告弹窗仍显示，未能自动关闭',true);return true}
 status('正在关闭公告弹窗…');
 if(ov.close&&now-copyAnnClick>=800){copyAnnClick=now;ov.close.click()}
 return true;
}
function clickTarget(el){
 if(!el)return null;
 if(el.tagName==='BUTTON'||el.tagName==='A'||el.tagName==='INPUT'||el.tagName==='LABEL'||el.getAttribute('role')==='button')return el;
 let n=el;
 for(let i=0;n&&i<5;i++,n=n.parentElement){
  if(n.tagName==='BUTTON'||n.tagName==='A'||n.getAttribute('role')==='button')return n;
 }
 n=el;
 for(let i=0;n&&i<5;i++,n=n.parentElement){
  try{if(getComputedStyle(n).cursor==='pointer')return n;}catch(e){}
 }
 return el;
}
function tapEl(el){
 if(!el||done||waitCopyAnnouncement())return false;
 if(!onscreen(el))el.scrollIntoView({block:'center',behavior:'instant'});
 if(!copyVisible(el))return false;
 const t=clickTarget(el);
 if(!t||isDisabled(t))return false;
 const r=t.getBoundingClientRect(),hit=hitTest(r.left+r.width/2,r.top+r.height/2);
 diagSend('自动目标与命中','目标 '+diagNode(t)+' | 命中 '+diagPath(hit));
 if(!hit||!(t===hit||t.contains(hit)||hit.contains(t)))return false;
 try{
  const o={bubbles:true,cancelable:true,view:window};
  t.dispatchEvent(new MouseEvent('mousedown',o));
  t.dispatchEvent(new MouseEvent('mouseup',o));
  t.dispatchEvent(new MouseEvent('click',o));
 }catch(e){try{t.click()}catch(e2){}}
 return true;
}
function finishCred(error){
 if(error)return stop('失败：'+error,true);
 stop('订阅凭证检查完成',false);
 status('15秒后自动关闭机场浏览器');
 setTimeout(()=>{try{AirportResult.cleanAirport()}catch(e){status('清空机场浏览器失败',true)}},15000);
}
function drawerItem(){
 const body=document.querySelector('.ant-drawer-open .ant-drawer-body');if(!body)return null;
 const item=findEl(/^复制订阅地址$/,body);if(!item)return null;
 let row=item;while(row.parentElement&&row.parentElement!==body&&(row.parentElement.innerText||'').trim()==='复制订阅地址')row=row.parentElement;
 return row;
}
function verifyClip(){
 const raw=readClip().trim();
 if(subUrl&&raw===subUrl&&/^https?:\/\/[^\s/]+(?:\/\S*)?$/i.test(raw)){
  subPhase='credential';credAt=Date.now();status('已校验剪贴板订阅链接，正在打开个人中心…');
  // Reuse the current authenticated WebView; only change its SPA route.
  location.hash='/profile';return;
 }
 if(Date.now()-subAt>10000)return finishCred('剪贴板未确认订阅地址');
}
function credCard(){
 const candidates=[...document.querySelectorAll('article,section,div')].filter(el=>{const t=el.innerText||'';return t.length<3000&&/订阅访问凭证/.test(t)&&/一键订阅/.test(t)&&/(启用|启动)/.test(t)});
 return candidates.find(el=>!candidates.some(child=>child!==el&&el.contains(child)))||null;
}
let credScrollAt=0;
function scrollBottom(){
 window.scrollTo(0,Math.max(document.body.scrollHeight,document.documentElement.scrollHeight));
}
function credStep(){
 const now=Date.now();if(waitCopyAnnouncement())return;
 if(now-credAt>30000)return finishCred(credClicked?'点击启用后未确认凭证恢复可用':'未确认个人中心订阅访问凭证状态');
 if(!/^#\/profile(?:[/?]|$)/.test(location.hash))return;
 if(now-credScrollAt>700){credScrollAt=now;scrollBottom();}
 const card=credCard();if(!card)return;
 if(!onscreen(card))card.scrollIntoView({block:'center',behavior:'instant'});
 const txt=card.innerText||'';
 const buttons=[...card.querySelectorAll('button,a,[role=button]')];
 const label=e=>(e.innerText||e.textContent||'').trim();
 const sub=buttons.find(e=>label(e)==='一键订阅'),en=buttons.find(e=>/^(启用|启动)$/.test(label(e)));
 if(!sub)return;
 if(!onscreen(sub)){card.scrollIntoView({block:'center',behavior:'instant'});return;}
 const subCls=(sub.getAttribute&&sub.getAttribute('class'))||'';
 const subDisabled=isDisabled(sub);
 const subBlue=/ant-btn-primary|btn-primary|primary/.test(subCls);
 const expired=/已到期|已过期|未启用/.test(txt);
 diagSend('凭证按钮','一键订阅 class='+subCls+' disabled='+subDisabled+' blue='+subBlue+' | 状态='+(expired?'已到期':'未知')+(en?' | 启用 class='+((en.getAttribute&&en.getAttribute('class'))||'')+' disabled='+isDisabled(en):' | 无启用按钮'));
 if(!expired&&!subDisabled&&subBlue){status('订阅访问凭证已启用，订阅链接有效');return finishCred('')}
 if(en&&!isDisabled(en)&&(!credClicked||now-credClicked>6000)&&tapEl(en)){credClicked=now;status('凭证不可用，已点击启用，等待恢复…')}
}
function copyDashboard(){
 if(waitCopyAnnouncement())return;
 if(!infoSaved){const info=parse(document.body.innerText||'');if(info){infoSaved=true;infoOk=true;AirportResult.deliver(info)}}
 const now=Date.now(),target=drawerItem();
 if(target){
  if(copyTries<3&&(!clicked||now-subAt>=800)){
   const prev=clicked,at=subAt;clicked=true;subAt=now;
   if(tapEl(target)){copyTries++;if(subPhase!=='verify')status('已点击复制订阅地址，等待剪贴板…')}
   else{clicked=prev;subAt=at}
  }
  if(clicked&&now-subAt>6500)return finishCred('复制订阅地址后未检测到剪贴板写入');
  return;
 }
 if(document.querySelector('.ant-drawer-open'))return;
 if(clicked){if(now-subAt>6500)return finishCred('复制订阅地址后未检测到剪贴板写入');return}
 if(menuTries>=4){if(now-menuAt>3500)return finishCred('点击一键订阅后未出现复制菜单');return}
 const one=findEl(/^一键订阅$/);if(!one||now-menuAt<800)return;
 // Logs show a full-width action row around the label. Use the row, not viewport coordinates.
 const row=one.parentElement,st=row&&getComputedStyle(row),r=row&&row.getBoundingClientRect();
 const action=r&&st.position==='relative'&&r.width>=innerWidth*.65&&r.height>=30&&r.height<=140&&!one.matches('button,a,[role=button]')?row:one;
 if(tapEl(action)){menuAt=now;menuTries++;status('已点击一键订阅，等待复制菜单…')}
}

function step(){if(done)return;if(!banner.isConnected)document.documentElement.append(banner);if(ordersAt)return orderStep();if(trafficAt)return trafficStep();if(Date.now()-start>(captchaAsked?300000:60000))return stop('失败：超时，卡在 '+lastStatus.slice(1),true);
if(batchMode&&!moneyMode&&submitted&&!/dashboard/i.test(location.hash)){const msg=parse(document.body.innerText||'');if(msg&&msg.startsWith('__QUOTA_SITE__')){if(singleSync){quota=msg;trafficAt=Date.now();location.hash='/traffic';return}AirportResult.deliver(msg);return stop('已保存网站显示',false)}}
const pageText=(document.body&&document.body.innerText)||'';const home=/(?:^|\s)首页(?:\s|$)/.test(pageText)&&/每日签到|会员时长|余额/.test(pageText);if((copyMode&&(subPhase||copied))||/dashboard/i.test(location.hash+' '+location.pathname)||(submitted&&![...document.querySelectorAll('input[type=password]')].some(visible)&&(home||!!parse(pageText)))){
 if(batchMode&&!submitted)return stop('失败：检测到旧登录会话，未读取套餐以免串号',true);
 if(!arrived){arrived=Date.now();status('已登录');}
 if(!copyMode&&!closed){const ov=announcement();if(ov){annTries++;if(annTries<=8){status(annTries<3?'登录成功，正在关闭公告弹窗…':'正在关闭公告弹窗…');closeAnn();return}try{ov.el.style.display='none'}catch(e){}const mk=announcement();if(mk&&mk.el){try{mk.el.style.display='none'}catch(e){}}status('已强制关闭公告遮罩');}closed=true}
 if(moneyMode){ordersAt=Date.now();status('正在读取已完成订单…');location.hash='/order';return}
 if(copyMode){if(subPhase==='credential')return credStep();if(subPhase==='verify')return verifyClip();return copyDashboard()} status('正在获取套餐信息…');const t=document.body.innerText||'',result=parse(t);if(result){if(result.startsWith('__REMAINING__')){AirportResult.deliver(result);return stop('剩余流量已读取',false)}quota=result;trafficAt=Date.now();status('正在读取流量明细…');location.hash='/traffic';return};return}
const challenge=[...document.querySelectorAll('input,iframe,[class*=captcha],[id*=captcha],[class*=geetest],[class*=turnstile]')].some(e=>visible(e)&&/captcha|verify|verification|验证码|人机验证|geetest|turnstile|recaptcha/i.test([e.name,e.id,e.placeholder,e.className,e.src,e.title,e.getAttribute('aria-label')].join(' ')));if(challenge&&!captchaAsked){captchaAsked=true;captchaAt=Date.now();status('需要验证码，请选择验证或关闭',true);try{AirportResult.deliver('__CAPTCHA__')}catch(e){}}
if(captchaAsked&&!captchaRetried&&(/验证通过/.test(document.body.innerText||'')||Date.now()-captchaAt>=10000)){captchaRetried=true;submitted=false;status('验证后尝试继续登录…')}
if(busy||submitted)return;
const pw=[...document.querySelectorAll('input[type=password]')].find(visible),em=[...document.querySelectorAll('input')].find(e=>visible(e)&&/^(email|text)$/.test(e.type)&&e!==pw);
if(!pw||!em){status('等待登录表单…');return}
const button=[...document.querySelectorAll('button,input[type=submit]')].find(e=>visible(e)&&/登录|登入|sign in|log in/i.test(e.innerText||e.value||''));if(!button){status('等待登录按钮…');return}
busy=true;status('正在输入账户…');setVal(em,cfg.a);setTimeout(()=>{if(done)return;status('正在输入密码…');setVal(pw,cfg.p);setTimeout(()=>{if(done)return;status('已提交，等待登录结果…');submitted=true;try{sessionStorage.setItem('__airportSubmitted','1')}catch(e){}button.click();busy=false},100)},100)
}
status('等待页面…');const safeStep=()=>{try{step()}catch(e){stop('失败：'+(e&&e.message||e)+'，卡在 '+lastStatus.slice(1),true)}};const timer=setInterval(safeStep,copyMode?120:250);safeStep();
})();
