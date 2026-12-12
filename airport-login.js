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
function closeAnn(){try{const ov=announcement();if(!ov)return false;if(ov.c&&ov.c.el){try{AirportResult.touch(ov.c.cx,ov.c.cy);return true}catch(e){}}const r=ov.el.getBoundingClientRect();const pts=[[innerWidth/2,Math.max(6,r.top-16)],[innerWidth/2,Math.min(innerHeight-6,r.bottom+16)],[Math.max(6,r.left-16),innerHeight/2],[6,Math.max(6,r.top-16)]];for(const pt of pts){const inside=pt[0]>r.left-2&&pt[0]<r.right+2&&pt[1]>r.top-2&&pt[1]<r.bottom+2;if(inside)continue;if(pt[0]<3||pt[0]>innerWidth-3||pt[1]<3||pt[1]>innerHeight-3)continue;try{AirportResult.touch(pt[0],pt[1]);return true}catch(e){}}try{document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',code:'Escape',keyCode:27,which:27,bubbles:true}));return true}catch(e){}return false}catch(e){return false}}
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
function tapEl(el,delay){
 if(!el||waitCopyAnnouncement())return;
 try{el.scrollIntoView({block:'center'})}catch(e){}
 setTimeout(()=>{
  if(done||!copyVisible(el)||isDisabled(el)||waitCopyAnnouncement())return;
  // Click the selected DOM node, never send screen coordinates to Android.
  const r=el.getBoundingClientRect(), hit=hitTest(r.left+r.width/2,r.top+r.height/2);
  diagSend('自动目标与命中','目标 '+diagNode(el)+' | 命中 '+diagPath(hit));
  if(!hit||!(hit===el||el.contains(hit))){status('目标被遮挡，等待页面可点击…');return}
  el.click();
 },delay||350);
}
function verifyClip(){const now=Date.now();const raw=readClip().trim();if(raw&&subUrl&&raw===subUrl&&/^https?:\/\/[^\s/]+(?:\/\S*)?$/i.test(raw)){subUrl=raw;subPhase='credential';credAt=now;navAt=now;status('已校验剪贴板订阅链接');return}if(now-subAt<1600)return;if(copyTries<3&&now-subAt<12000){const t=findEl(/^复制订阅地址$/);if(t){copyTries++;clicked=true;subAt=now;status('剪贴板未写入，重试复制订阅地址…');tapEl(t,500);return}}if(now-subAt<12000){status('等待剪贴板写入订阅链接…');return}status('未能获取订阅链接：剪贴板为空',true);return finishCred(true)}
function credCard(){try{return [...document.querySelectorAll('div,section,article,li,form,table,ul')].filter(el=>{const t=el.innerText||'';return t.length<800&&/订阅访问凭证/.test(t)&&/一键订阅/.test(t)&&/删除/.test(t)}).sort((a,b)=>(a.innerText||'').length-(b.innerText||'').length)[0]||null}catch(e){return null}}
function hamBtn(){
 for(const b of document.querySelectorAll('header .sidebar-toggle button,.sidebar-toggle > button')){
  const r=b.getBoundingClientRect();
  if(copyVisible(b)&&!isDisabled(b)&&r.left>=0&&r.top>=0&&r.right<=innerWidth*.28&&r.bottom<=Math.min(120,innerHeight*.22))return b;
 }
 const icons='button,a,[role="button"],[aria-label],[title],.fa-bars,.mdi-menu,.icon-menu,.ri-menu-line,[data-icon="bars"],[data-icon="menu"],[class*="hamburger"],[class*="sidebar-toggle"],[class*="nav-toggle"],[class*="toggle-sidebar"]';
 for(const e of document.querySelectorAll(icons)){
  const t=(e.innerText||e.textContent||'').trim();
  const meta=['aria-label','title','class','data-icon'].map(k=>e.getAttribute(k)||'').join(' ');
  if(!/^[☰≡]$/.test(t)&&!/菜单|侧边栏|\bmenu\b|fa-bars|\bbars\b|hamburger|sidebar-toggle|nav-toggle|toggle-sidebar/i.test(meta))continue;
  const btn=e.closest('button,a,[role="button"]')||e.closest('[class*="hamburger"],[class*="sidebar-toggle"],[class*="nav-toggle"],[class*="toggle-sidebar"]')||e;
  if(!copyVisible(btn)||isDisabled(btn))continue;
  const r=btn.getBoundingClientRect();
  if(r.left>=0&&r.top>=0&&r.right<=innerWidth*0.28&&r.bottom<=Math.min(120,innerHeight*0.22))return btn;
 }
 return null;
}
function finishCred(fail){if(subUrl&&infoSaved&&infoOk){status('订阅链接与凭证检查完成，5秒后清空机场浏览器');setTimeout(()=>{try{AirportResult.cleanAirport()}catch(e){status('清空机场浏览器失败：'+(e.message||e),true)}},5000)}return stop(fail?'订阅凭证检查未完成':'订阅凭证检查完成',!!fail)}
let drawerCloseAt=0;
function closeSubscriptionDrawer(now){
 const drawer=[...document.querySelectorAll('.ant-drawer.ant-drawer-open')].find(d=>[...d.querySelectorAll('.ant-drawer-body div,.ant-drawer-body button,.ant-drawer-body a')].some(e=>(e.innerText||e.textContent||'').trim()==='复制订阅地址'));
 if(!drawer)return false;
 const mask=drawer.querySelector('.ant-drawer-mask');
 if(!mask||!copyVisible(mask)||now-drawerCloseAt<900)return true;
 const r=mask.getBoundingClientRect();
 // Only dispatch to a point actually occupied by the drawer mask, never to the page below it.
 for(const f of [.15,.35,.65,.85]){
  if(hitTest(r.left+r.width*.5,r.top+r.height*f)!==mask)continue;
  drawerCloseAt=now;status('正在关闭一键订阅菜单…');mask.click();break;
 }
 return true;
}
function credStep(){
const now=Date.now();if(waitCopyAnnouncement())return;
if(closeSubscriptionDrawer(now)){if(now-credAt>12000){status('无法关闭一键订阅菜单',true);return finishCred(true)}return;}
const card=credCard();
if(card){
const txt=card.innerText||'';
const buttons=[...card.querySelectorAll('button,a,[role=button]')];const sub=buttons.find(e=>(e.innerText||e.textContent||'').trim()==='一键订阅'),en=buttons.find(e=>(e.innerText||e.textContent||'').trim()==='启用');
const subOn=!!sub&&!isDisabled(sub),enOn=!!en&&!isDisabled(en);
const active=/状态\s*[：:]\s*已启用/.test(txt);
if(active&&subOn){status('订阅访问凭证有效（已启用），无需操作');return finishCred(false)}
if(/状态\s*[：:]\s*已到期/.test(txt)&&!subOn){
if(enOn&&now-credClicked>4000){credClicked=now;status('订阅访问凭证已到期，正在点击启用…');tapEl(en,300);return}
if(now-credAt<15000){status('正在续期订阅访问凭证…');return}
status('未能自动启用订阅访问凭证，请手动启用',true);return finishCred(true)
}
if(now-credAt<15000){status('正在检查订阅访问凭证…');return}
status('订阅访问凭证状态未识别，请手动检查',true);return finishCred(true)
}
if(now-credAt>20000){status('未找到订阅访问凭证卡片，请手动检查',true);return finishCred(true)}
if(!navAt)navAt=now;
if(!navMenu){
const item=findEl(/^(个人中心|账户中心|用户中心)$/,null,true);
if(item){if(now-menuAt>1500){menuAt=now;status('正在进入个人中心…');tapEl(item,300)}return}
if(now-hamAt>2200){const h=hamBtn();if(h){hamAt=now;status('正在打开侧边栏菜单…');tapEl(h,350);return}}

status('正在打开个人中心…');return
}
status('正在等待订阅访问凭证卡片…');return
}

function step(){if(done)return;if(!banner.isConnected)document.documentElement.append(banner);if(ordersAt)return orderStep();if(trafficAt)return trafficStep();if(Date.now()-start>(captchaAsked?300000:60000))return stop('失败：超时，卡在 '+lastStatus.slice(1),true);
if(batchMode&&!moneyMode&&submitted&&!/dashboard/i.test(location.hash)){const msg=parse(document.body.innerText||'');if(msg&&msg.startsWith('__QUOTA_SITE__')){if(singleSync){quota=msg;trafficAt=Date.now();location.hash='/traffic';return}AirportResult.deliver(msg);return stop('已保存网站显示',false)}}
const pageText=(document.body&&document.body.innerText)||'';const home=/(?:^|\s)首页(?:\s|$)/.test(pageText)&&/每日签到|会员时长|余额/.test(pageText);if((copyMode&&(subPhase||copied))||/dashboard/i.test(location.hash+' '+location.pathname)||(submitted&&![...document.querySelectorAll('input[type=password]')].some(visible)&&(home||!!parse(pageText)))){
 if(batchMode&&!submitted)return stop('失败：检测到旧登录会话，未读取套餐以免串号',true);
 if(!arrived){arrived=Date.now();status('已登录');}
 if(!copyMode&&!closed){const ov=announcement();if(ov){annTries++;if(annTries<=8){status(annTries<3?'登录成功，正在关闭公告弹窗…':'正在关闭公告弹窗…');closeAnn();return}try{ov.el.style.display='none'}catch(e){}const mk=announcement();if(mk&&mk.el){try{mk.el.style.display='none'}catch(e){}}status('已强制关闭公告遮罩');}closed=true}
 if(moneyMode){ordersAt=Date.now();status('正在读取已完成订单…');location.hash='/order';return}
 if(copyMode){
if(copyMode&&subPhase==='credential')return credStep();
if(copyMode&&subPhase==='verify')return verifyClip();
if(waitCopyAnnouncement())return;
if(!infoSaved){const info=parse(document.body.innerText||'');if(info){infoSaved=true;infoOk=true;status('已获取套餐信息');AirportResult.deliver(info)}else if(Date.now()-arrived<12000){status('正在获取套餐信息…');return}else{infoSaved=true;status('未能获取套餐信息，继续获取订阅链接',true)}}
const target=opened&&findEl(/^复制订阅地址$/);if(target&&(!clicked||Date.now()-subAt>2500)&&copyTries<3){clicked=true;copyTries++;subAt=Date.now();status('正在点击复制订阅地址…');tapEl(target,500);return}
if(clicked){if(Date.now()-subAt>12000)return stop('复制订阅地址失败：未检测到剪贴板写入',true);status('等待剪贴板确认…');return}
const one=findEl(/^一键订阅$/);if(one){if(!opened||Date.now()-menuAt>7000){opened=true;menuAt=Date.now();menuTries++;status('正在打开一键订阅菜单…');tapEl(one,400)}else{status('等待一键订阅菜单…')}return}
status('正在获取订阅链接：等待一键订阅菜单…');return} status('正在获取套餐信息…');const t=document.body.innerText||'',result=parse(t);if(result){if(result.startsWith('__REMAINING__')){AirportResult.deliver(result);return stop('剩余流量已读取',false)}quota=result;trafficAt=Date.now();status('正在读取流量明细…');location.hash='/traffic';return};return}
const challenge=[...document.querySelectorAll('input,iframe,[class*=captcha],[id*=captcha],[class*=geetest],[class*=turnstile]')].some(e=>visible(e)&&/captcha|verify|verification|验证码|人机验证|geetest|turnstile|recaptcha/i.test([e.name,e.id,e.placeholder,e.className,e.src,e.title,e.getAttribute('aria-label')].join(' ')));if(challenge&&!captchaAsked){captchaAsked=true;captchaAt=Date.now();status('需要验证码，请选择验证或关闭',true);try{AirportResult.deliver('__CAPTCHA__')}catch(e){}}
if(captchaAsked&&!captchaRetried&&(/验证通过/.test(document.body.innerText||'')||Date.now()-captchaAt>=10000)){captchaRetried=true;submitted=false;status('验证后尝试继续登录…')}
if(busy||submitted)return;
const pw=[...document.querySelectorAll('input[type=password]')].find(visible),em=[...document.querySelectorAll('input')].find(e=>visible(e)&&/^(email|text)$/.test(e.type)&&e!==pw);
if(!pw||!em){status('等待登录表单…');return}
const button=[...document.querySelectorAll('button,input[type=submit]')].find(e=>visible(e)&&/登录|登入|sign in|log in/i.test(e.innerText||e.value||''));if(!button){status('等待登录按钮…');return}
busy=true;status('正在输入账户…');setVal(em,cfg.a);setTimeout(()=>{if(done)return;status('正在输入密码…');setVal(pw,cfg.p);setTimeout(()=>{if(done)return;status('已提交，等待登录结果…');submitted=true;try{sessionStorage.setItem('__airportSubmitted','1')}catch(e){}button.click();busy=false},100)},100)
}
status('等待页面…');const safeStep=()=>{try{step()}catch(e){stop('失败：'+(e&&e.message||e)+'，卡在 '+lastStatus.slice(1),true)}};const timer=setInterval(safeStep,250);safeStep();
})();
